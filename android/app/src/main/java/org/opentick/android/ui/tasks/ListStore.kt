package org.opentick.android.ui.tasks

import androidx.compose.runtime.getValue
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.opentick.android.data.AccountMode
import org.opentick.android.data.Api
import org.opentick.android.data.ApiProject
import org.opentick.android.data.Prefs
import org.opentick.android.data.ProjectAgentSettings
import org.opentick.android.data.ProjectEntity
import org.opentick.android.data.Repository
import org.opentick.android.data.archivedProjects
import org.opentick.android.data.deleteFilter
import org.opentick.android.data.filter
import org.opentick.android.data.projectAgentSettings
import org.opentick.android.data.saveFilter
import org.opentick.android.data.saveProjectAgentSettings
import org.opentick.android.data.setArchived
import org.opentick.android.data.setParentProject
import org.opentick.android.data.setProjectPosition

/**
 * What the server keeps about lists and the phone doesn't store: folders,
 * archived lists, their agents and context, and saved filters. The lists
 * themselves are offline first in [Repository]. Functions throw what went wrong.
 */
class ListStore(private val api: Api, private val repo: Repository, private val prefs: Prefs) {
    private val _agents = MutableStateFlow<Map<Long, ProjectAgentSettings>>(emptyMap())
    /** Server id of a list → its agent and context. */
    val agents: StateFlow<Map<Long, ProjectAgentSettings>> = _agents
    private val _archived = MutableStateFlow<List<ApiProject>>(emptyList())
    val archived: StateFlow<List<ApiProject>> = _archived

    private val online get() = prefs.mode.value == AccountMode.SERVER
    private suspend fun <T> server(block: (Api) -> T): T = withContext(Dispatchers.IO) { block(api) }

    /** Keeps what it had when the server can't be reached. */
    suspend fun refresh(withAgents: Boolean) {
        if (!online) {
            clear()
            return
        }
        try {
            _archived.value = server { it.archivedProjects() }.filter { it.id > 0 }
            _agents.value = if (withAgents) server { it.projectAgentSettings() }.associateBy { it.projectId } else emptyMap()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    fun clear() {
        _agents.value = emptyMap()
        _archived.value = emptyList()
    }

    /**
     * Saves a list ([id] null makes one) and returns its id on the phone. The
     * name and color work offline; a changed [folder] (server id, 0 for none)
     * or [agent] settings need the server.
     */
    suspend fun save(id: Long?, title: String, color: String, folder: Long, agent: ProjectAgentSettings?): Long {
        val before = id?.let { repo.getProject(it) }
        val local = if (id == null) repo.createProject(title, color) else id.also { if (before?.title != title || before.hexColor != color) repo.updateProject(id, title, color) }
        if (!online) return local
        val moved = folder != (before?.parentServerId ?: 0L)
        val had = before?.serverId?.let { _agents.value[it] } ?: ProjectAgentSettings()
        val rewired = agent != null && (agent.aiContext.trim() != had.aiContext || agent.agent != had.agent)
        if (!moved && !rewired) return local
        if (before?.serverId == null) repo.sync()
        val sid = repo.getProject(local)?.serverId ?: throw IOException("offline")
        if (moved) server { it.setParentProject(sid, folder) }
        if (rewired) {
            server { it.saveProjectAgentSettings(sid, agent!!.aiContext.trim(), agent.agent) }
            _agents.value += sid to agent!!.copy(projectId = sid, aiContext = agent.aiContext.trim())
        }
        if (moved) repo.sync()
        return local
    }

    /** Archives or restores a list, and on the server the lists in it. */
    suspend fun setArchived(serverId: Long, archived: Boolean) {
        server { it.setArchived(serverId, archived) }
        _archived.value = server { it.archivedProjects() }.filter { it.id > 0 }
        repo.sync()
    }

    suspend fun deleteArchived(serverId: Long) {
        server { it.deleteProject(serverId) }
        _archived.value = _archived.value.filter { it.id != serverId }
    }

    /** Moves a list one place up (-1) or down (1) among [siblings], its neighbours in the drawer. */
    suspend fun move(p: ProjectEntity, siblings: List<ProjectEntity>, by: Int) {
        val i = siblings.indexOfFirst { it.id == p.id }
        if (i < 0 || i + by !in siblings.indices) return
        val position = positionAt(siblings.filter { it.id != p.id }.map { it.position }, i + by)
        repo.placeProject(p.id, position)
        if (online && p.serverId != null) server { it.setProjectPosition(p.serverId, position) }
    }

    /** Saves a filter ([projectId] null makes one) and returns its pseudo list id. */
    suspend fun saveFilter(projectId: Long?, title: String, filter: String): Long {
        val saved = server { it.saveFilter(projectId?.let(::filterIdOf), title, filter) }
        repo.sync()
        return filterIdOf(saved.id)
    }

    suspend fun deleteFilter(projectId: Long) {
        server { it.deleteFilter(filterIdOf(projectId)) }
        repo.sync()
    }
}

private const val LIST_STEP = 65536.0

/** The position that puts something at [index] of [others] (their positions, in order). */
fun positionAt(others: List<Double>, index: Int): Double {
    val prev = others.getOrNull(index - 1)
    val next = others.getOrNull(index)
    return when {
        prev != null && next != null -> (prev + next) / 2
        prev != null -> prev + LIST_STEP
        next != null -> next / 2
        else -> LIST_STEP
    }
}
