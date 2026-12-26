package org.opentick.android

import android.app.Application
import android.content.ContextWrapper
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.opentick.android.data.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The requests in ServerApi.kt against a running OpenTick server with local accounts:
 *   OPENTICK_TEST_SERVER=http://localhost:3456 ./gradlew testDebugUnitTest
 * Skipped when the variable isn't set. The Hermes part also needs an agent the
 * server may talk to: OPENTICK_TEST_HERMES="http://127.0.0.1:8642 key".
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ServerFeaturesApiTest {
    private val server = System.getenv("OPENTICK_TEST_SERVER")
    private lateinit var api: Api
    private lateinit var me: String

    /** A new account, signed in. */
    private fun account(name: String): Pair<Api, String> {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        // Settings of its own for each account.
        val prefs = Prefs(object : ContextWrapper(ctx) {
            override fun getSharedPreferences(file: String, mode: Int) = super.getSharedPreferences("$file-$name", mode)
        })
        val api = Api(prefs)
        val user = name + System.nanoTime().toString().takeLast(9)
        api.register(server!!, user, "$user@example.com", "password12345")
        val (token, refresh) = api.login(server, user, "password12345", null)
        prefs.serverUrl = server
        prefs.accessToken = token
        prefs.refreshToken = refresh
        prefs.setMode(AccountMode.SERVER)
        return api to user
    }

    @Before
    fun setUp() {
        assumeTrue("OPENTICK_TEST_SERVER not set", !server.isNullOrBlank())
        account("droidfeat").let { api = it.first; me = it.second }
    }

    private fun status(block: () -> Unit): Int = try { block(); 0 } catch (e: ApiException) { e.status }

    @Test
    fun countdownsAndStatistics() {
        val c = api.saveCountdown(ApiCountdown(title = "Trip", date = "2030-05-04T00:00:00Z", icon = "✈️", hexColor = "12B886"))
        assertEquals("countdown", c.type)
        val edited = api.saveCountdown(c.copy(title = "Big trip", type = "anniversary", repeatYearly = true))
        assertEquals(c.id, edited.id)
        assertEquals(listOf("Big trip"), api.countdowns().map { it.title })
        assertTrue(api.countdowns()[0].repeatYearly)
        api.deleteCountdown(c.id)
        assertTrue(api.countdowns().isEmpty())

        val s = api.statistics("Europe/Paris", 1)
        assertEquals(30, s.daily!!.size)
        assertEquals(12, s.monthly!!.size)
        assertEquals(1, s.score.level)
    }

    @Test
    fun focusSessions() {
        val now = System.currentTimeMillis()
        fun iso(ms: Long) = (formatServerDate(ms) as JsonPrimitive).content
        val s = api.createFocusSession(FocusSession(type = "pomo", startTime = iso(now - 1_500_000), endTime = iso(now), duration = 1500))
        assertEquals("Read", api.setFocusNote(s.id, "Read").note)
        assertEquals(listOf(s.id), api.focusSessions(now - 86_400_000).map { it.id })
        val stats = api.focusStats(7, "UTC")
        assertEquals(1, stats.totalPomos)
        assertEquals(25, stats.totalFocusMinutes)
        api.deleteFocusSession(s.id)
        assertTrue(api.focusSessions(now - 86_400_000).isEmpty())
    }

    @Test
    fun filters() {
        val f = api.saveFilter(null, "Important", "done = false && priority >= 3")
        api.saveFilter(f.id, "Very important", "done = false && priority >= 4")
        assertEquals("done = false && priority >= 4", api.filter(f.id).filters.filter)
        assertEquals("Very important", api.filter(f.id).title)
        assertEquals(400, status { api.saveFilter(null, "Broken", "nonsense ===") })
        api.deleteFilter(f.id)
        assertEquals(404, status { api.filter(f.id) })
    }

    @Test
    fun sharingAListAndJoiningIt() {
        val (friend, friendName) = account("droidfriend")
        val list = api.createProject("Shared", "").id

        api.invite(list, "@$friendName", 1).also { assertEquals("user", it.kind) }
        if (friend.receivedInvitations().isNotEmpty()) {
            val got = friend.receivedInvitations().single()
            assertEquals("Shared", got.projectTitle)
            assertEquals(list, friend.acceptInvitation(got.id))
        }
        assertEquals(1, api.members(list).first { it.username == friendName }.permission)
        api.setMemberPermission(list, friendName, 0)
        assertEquals(0, api.members(list).first { it.username == friendName }.permission)
        try {
            api.invite(list, friendName, 1)
            throw AssertionError("The friend already has access")
        } catch (e: ApiException) {
            assertEquals(ERR_ALREADY_HAS_ACCESS, e.code)
        }
        assertEquals(403, status { friend.invite(list, "someone@example.com", 0) })
        api.removeMember(list, friendName)
        assertFalse(api.members(list).any { it.username == friendName })

        val link = api.invite(list, null, 0)
        val token = link.inviteUrl.substringAfterLast('/').substringAfterLast('=')
        assertEquals("Shared", friend.previewInvitation(token).projectTitle)
        assertEquals(list, friend.claimInvitation(token))
        api.revokeInvitation(list, link.id)
        assertTrue(api.invitations(list).none { it.kind == "link" })

        api.setArchived(list, true)
        assertEquals(listOf("Shared"), api.archivedProjects().map { it.title })
        assertFalse(api.projects().any { it.id == list })
        api.setArchived(list, false)
        assertTrue(api.projects().any { it.id == list })
    }

    @Test
    fun mcpTokensAndAgentSettings() {
        val info = api.mcpInfo()
        assertTrue(info.endpoint.endsWith("/mcp"))
        val permissions = info.permissions(info.presets.readOnly)
        assertTrue(permissions.getValue("tasks").none { it == "create" })
        val t = api.createToken("MCP", permissions, System.currentTimeMillis() + 30 * 86_400_000L)
        assertTrue(t.token.isNotEmpty())
        assertEquals(listOf("access"), api.tokens().single { it.id == t.id }.permissions!!["mcp"])
        api.createToken("Typed", info.permissions(info.presets.typed), System.currentTimeMillis() + 86_400_000L)
        api.createToken("Full", info.permissions(info.presets.full), System.currentTimeMillis() + 86_400_000L)
        api.deleteToken(t.id)
        assertTrue(api.tokens().none { it.id == t.id })

        val saved = api.saveAgentConfig(api.agentConfig().copy(instinctEmail = "bot@example.com", systemPrompt = "Be brief"), null)
        assertEquals("bot@example.com", saved.instinctEmail)
        assertEquals("Be brief", api.agentConfig().systemPrompt)
        val list = api.createProject("Agents", "").id
        api.saveProjectAgentSettings(list, "Write in French", "claude")
        val settings = api.projectAgentSettings().single { it.projectId == list }
        assertEquals("Write in French" to "claude", settings.aiContext to settings.agent)
        val task = api.createTask(list, buildJsonObject { put("title", "Hand over") })
        api.agentDispatches(task.id)
    }

    @Test
    fun settingsOfTheAccount() {
        api.patchUserSettings(buildJsonObject { put("confirm_project_invites", true) })
        assertTrue(api.user().settings!!.confirmProjectInvites)
        api.patchUserSettings(buildJsonObject { put("confirm_project_invites", false) })
        assertFalse(api.user().settings!!.confirmProjectInvites)
    }

    @Test
    fun chatWithHermes() = runBlocking {
        val hermes = System.getenv("OPENTICK_TEST_HERMES")?.split(' ')
        assumeTrue("OPENTICK_TEST_HERMES not set", hermes?.size == 2)
        assertTrue(api.agentConfig().hermesAvailable)
        assertTrue(status { api.saveHermes(hermes!![0], true, "wrong", null) } in 400..599)
        assertTrue(api.saveHermes(hermes!![0], true, hermes[1], null).hermesOn)

        val run = api.startChatRun("Please add milk", null, "Europe/Paris")
        val events = api.chatEvents(run.runId).transformWhile { emit(it); it.type !in setOf("done", "stopped", "error") }
            .onEach { if (it.type == "approval") api.answerApproval(run.runId, it.id, true) }.toList()
        val asked = events.single { it.type == "approval" }
        assertEquals("tasks_create", asked.tool)
        assertEquals("Buy milk", (asked.arguments!!.jsonObject["title"] as JsonPrimitive).content)
        assertEquals("done", events.last().type)
        assertEquals("Added it.", events.last().text)

        assertEquals(listOf(run.id), api.chats().map { it.id })
        assertEquals(listOf("user", "assistant"), api.chat(run.id).messages!!.map { it.role })
        val slow = api.startChatRun("slow please", run.id, "Europe/Paris")
        var stopped = false
        val last = api.chatEvents(slow.runId).transformWhile { emit(it); it.type !in setOf("done", "stopped", "error") }
            .onEach { if (it.type == "text" && !stopped) { stopped = true; api.stopChatRun(slow.runId) } }.toList().last()
        assertEquals("stopped", last.type)
        api.deleteChat(run.id)
        assertTrue(api.chats().isEmpty())
    }
}
