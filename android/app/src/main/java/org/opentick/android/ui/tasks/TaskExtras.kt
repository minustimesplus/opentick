package org.opentick.android.ui.tasks

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opentick.android.data.AccountMode
import org.opentick.android.data.Api
import org.opentick.android.data.ApiAssignee
import org.opentick.android.data.ApiAttachment
import org.opentick.android.data.ApiComment
import org.opentick.android.data.ApiException
import org.opentick.android.data.Prefs
import org.opentick.android.data.Repository
import org.opentick.android.data.SavedFilter
import org.opentick.android.data.TaskEntity
import java.io.IOException

/**
 * The task features that live on the server only, like the kanban board:
 * the manual order (Custom sort), saved filters' tasks, comments, attachments
 * and assigning. Tasks themselves stay offline first in [Repository].
 */
class TaskExtras(
    private val api: Api,
    private val repo: Repository,
    private val prefs: Prefs,
    private val scope: CoroutineScope,
    /** MainViewModel.positions: per list (local id), task server id → position. */
    private val positions: MutableStateFlow<Map<Long, Map<Long, Double>>>,
    private val message: MutableStateFlow<String?>,
) {
    private val online get() = prefs.mode.value == AccountMode.SERVER

    private fun explain(e: Exception, what: String): String =
        if (e is IOException && e !is ApiException) "Connect to the internet to $what." else e.message ?: "Something went wrong"

    /** The server id of a task, syncing first if it was made offline. */
    private suspend fun serverIdOf(taskId: Long): Long? {
        val t = repo.getTask(taskId) ?: return null
        if (t.serverId != null) return t.serverId
        repo.sync()
        return repo.getTask(taskId)?.serverId
    }

    // ─── Manual order: drag and drop in a list (web TasksView onRowDrop) ──

    private val listViews = HashMap<Long, Long>()

    private fun listView(projectServerId: Long): Long? = listViews[projectServerId] ?: api.projectViews(projectServerId)
        .let { vs -> vs.firstOrNull { it.viewKind == "list" } ?: vs.firstOrNull() }?.id?.also { listViews[projectServerId] = it }

    /**
     * Drops [dragged] before or after [target]. [onScreen] is the list's open
     * tasks in the order shown; [custom] whether that is already the manual
     * order. Like the web, the dragged task takes the target's parent, and
     * dragging in another sort first turns the order on screen into the
     * manual order ([toCustom] switches the list to Custom).
     */
    fun drop(
        projectId: Long,
        projectServerId: Long?,
        onScreen: List<TaskEntity>,
        dragged: TaskEntity,
        target: TaskEntity,
        zone: DropZone,
        custom: Boolean,
        toCustom: () -> Unit,
    ) {
        val byId = onScreen.associateBy { it.id }
        if (dragged.id == target.id || isAncestorOrSelf(dragged.id, target.id) { byId[it]?.parentId }) return
        if (!online || projectServerId == null) {
            message.value = "Sign in to an OpenTick server to reorder tasks."
            return
        }
        scope.launch {
            try {
                val newParent = target.parentId
                if (dragged.parentId != newParent) repo.setParent(dragged.id, newParent)
                val draggedId = serverIdOf(dragged.id) ?: throw IOException("offline")
                val targetId = target.serverId ?: serverIdOf(target.id) ?: throw IOException("offline")
                withContext(Dispatchers.IO) {
                    val view = listView(projectServerId) ?: throw ApiException(404, "This list has no list view.")
                    var map = positions.value[projectId].orEmpty()
                    fun write(id: Long, pos: Double) {
                        api.setPosition(id, view, pos)
                        map = map + (id to pos)
                        positions.value = positions.value + (projectId to map)
                    }
                    if (!custom) {
                        // Dragging turns the order on screen into the manual order.
                        for ((id, pos) in renumber(nest(onScreen).mapNotNull { it.task.serverId }, map)) write(id, pos)
                        withContext(Dispatchers.Main) { toCustom() }
                    }
                    val siblings = onScreen
                        .filter { it.id != dragged.id && it.parentId == newParent && it.serverId != null }
                        .sortedWith(compareBy<TaskEntity> { map[it.serverId!!] ?: Double.MAX_VALUE }.thenBy { it.serverId })
                        .map { it.serverId!! }
                    val plan = planDrop(siblings, map, targetId, zone) ?: return@withContext
                    // One at a time, like the web (SQLite servers reject concurrent writes).
                    for ((id, pos) in plan.renumber) write(id, pos)
                    write(draggedId, plan.position)
                }
            } catch (e: Exception) {
                message.value = explain(e, "reorder tasks")
            }
        }
    }

    // ─── Saved filters (online: the server evaluates the filter) ────────

    sealed interface FilterTasks {
        data object Loading : FilterTasks
        data class Loaded(val serverIds: Set<Long>) : FilterTasks
        data class Failed(val message: String) : FilterTasks
    }

    val savedFilters: StateFlow<List<SavedFilter>> get() = repo.savedFilters

    private val _filterTasks = MutableStateFlow<Map<Long, FilterTasks>>(emptyMap())
    /** Saved filter (its pseudo list id) → the tasks it matches, by server id. */
    val filterTasks: StateFlow<Map<Long, FilterTasks>> = _filterTasks

    /** The server ids a saved filter matched, for [tasksFor]; null if [sel] is no filter or not loaded. */
    fun filterIds(sel: org.opentick.android.ui.ListSel): Set<Long>? =
        (sel as? org.opentick.android.ui.ListSel.Filter)?.let { (filterTasks.value[it.id] as? FilterTasks.Loaded)?.serverIds }

    fun loadFilter(projectId: Long) {
        val f = savedFilters.value.firstOrNull { it.projectId == projectId } ?: return
        if (!online) {
            _filterTasks.value = _filterTasks.value + (projectId to FilterTasks.Failed("Saved filters need an OpenTick server account."))
            return
        }
        if (_filterTasks.value[projectId] !is FilterTasks.Loaded) _filterTasks.value = _filterTasks.value + (projectId to FilterTasks.Loading)
        scope.launch {
            val r = try {
                FilterTasks.Loaded(withContext(Dispatchers.IO) { api.savedFilterTasks(f) }.map { it.id }.toSet())
            } catch (e: Exception) {
                // Keep what was loaded before, so the list stays usable offline.
                _filterTasks.value[projectId] as? FilterTasks.Loaded ?: FilterTasks.Failed(explain(e, "see this filter's tasks"))
            }
            _filterTasks.value = _filterTasks.value + (projectId to r)
        }
    }

    // ─── Comments, attachments and assignees of the open task ───────────

    data class Online<T>(val loading: Boolean = true, val items: List<T> = emptyList(), val error: String? = null)

    val comments = MutableStateFlow<Online<ApiComment>>(Online())
    val attachments = MutableStateFlow<Online<ApiAttachment>>(Online())
    /** People who can see the task's list, for assigning. */
    val members = MutableStateFlow<List<ApiAssignee>>(emptyList())

    /** Loads what the detail page shows from the server; offline it says so. */
    fun loadDetail(taskId: Long) {
        comments.value = Online()
        attachments.value = Online()
        if (!online) {
            val why = "Comments and attachments need an OpenTick server account."
            comments.value = Online(false, error = why)
            attachments.value = Online(false, error = why)
            return
        }
        scope.launch {
            val sid = repo.getTask(taskId)?.serverId
            if (sid == null) {
                comments.value = Online(false)
                attachments.value = Online(false)
                return@launch
            }
            comments.value = try {
                Online(false, withContext(Dispatchers.IO) { api.comments(sid) })
            } catch (e: Exception) {
                Online(false, error = explain(e, "see comments"))
            }
            attachments.value = try {
                Online(false, withContext(Dispatchers.IO) { api.attachments(sid) })
            } catch (e: Exception) {
                Online(false, error = explain(e, "see attachments"))
            }
        }
    }

    fun addComment(taskId: Long, text: String) {
        if (text.isBlank()) return
        scope.launch {
            try {
                val sid = serverIdOf(taskId) ?: throw IOException("offline")
                val c = withContext(Dispatchers.IO) { api.addComment(sid, text.trim()) }
                comments.value = comments.value.copy(items = comments.value.items + c)
            } catch (e: Exception) {
                message.value = explain(e, "comment")
            }
        }
    }

    fun deleteComment(taskId: Long, c: ApiComment) {
        scope.launch {
            try {
                val sid = serverIdOf(taskId) ?: throw IOException("offline")
                withContext(Dispatchers.IO) { api.deleteComment(sid, c.id) }
                comments.value = comments.value.copy(items = comments.value.items.filter { it.id != c.id })
            } catch (e: Exception) {
                message.value = explain(e, "delete the comment")
            }
        }
    }

    /** Downloads an attachment into the app's cache and hands it to [open]. */
    fun download(taskId: Long, a: ApiAttachment, dir: java.io.File, open: (java.io.File, String) -> Unit) {
        scope.launch {
            try {
                val sid = serverIdOf(taskId) ?: throw IOException("offline")
                val file = withContext(Dispatchers.IO) {
                    val bytes = api.attachment(sid, a.id)
                    val safe = (a.file?.name ?: "attachment").replace(Regex("[^A-Za-z0-9._ -]"), "_").take(80).ifBlank { "attachment" }
                    java.io.File(dir, "attachments/${a.id}").apply { mkdirs() }.resolve(safe).apply { writeBytes(bytes) }
                }
                open(file, a.file?.mime?.ifBlank { null } ?: "application/octet-stream")
            } catch (e: Exception) {
                message.value = explain(e, "open the attachment")
            }
        }
    }

    fun upload(taskId: Long, name: String, bytes: ByteArray, mime: String) {
        scope.launch {
            try {
                val sid = serverIdOf(taskId) ?: throw IOException("offline")
                withContext(Dispatchers.IO) { api.uploadAttachment(sid, name, bytes, mime) }
                attachments.value = Online(false, withContext(Dispatchers.IO) { api.attachments(sid) })
            } catch (e: Exception) {
                message.value = explain(e, "attach files")
            }
        }
    }

    fun deleteAttachment(taskId: Long, a: ApiAttachment) {
        scope.launch {
            try {
                val sid = serverIdOf(taskId) ?: throw IOException("offline")
                withContext(Dispatchers.IO) { api.deleteAttachment(sid, a.id) }
                attachments.value = attachments.value.copy(items = attachments.value.items.filter { it.id != a.id })
            } catch (e: Exception) {
                message.value = explain(e, "delete the attachment")
            }
        }
    }

    fun loadMembers(projectServerId: Long?) {
        members.value = emptyList()
        if (!online || projectServerId == null) return
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { api.projectUsers(projectServerId) } }.onSuccess { members.value = it }
        }
    }

    /** Assigns the people typed as @username (online); names the list doesn't know are left out. */
    suspend fun assignNames(taskId: Long, names: List<String>) {
        if (!online) return
        try {
            val sid = serverIdOf(taskId) ?: throw IOException("offline")
            withContext(Dispatchers.IO) {
                val people = api.projectUsers(api.task(sid).projectId)
                for (name in names) people.find { it.username.equals(name, true) }?.let { api.assign(sid, it.id) }
            }
            repo.refreshTask(taskId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            message.value = explain(e, "assign tasks")
        }
    }

    /** Assigns or unassigns a user (online), then syncs so the task's assignees update. */
    fun setAssigned(taskId: Long, user: ApiAssignee, on: Boolean) {
        scope.launch {
            try {
                val sid = serverIdOf(taskId) ?: throw IOException("offline")
                withContext(Dispatchers.IO) { if (on) api.assign(sid, user.id) else api.unassign(sid, user.id) }
                repo.refreshTask(taskId)
            } catch (e: Exception) {
                message.value = explain(e, "assign tasks")
            }
        }
    }
}
