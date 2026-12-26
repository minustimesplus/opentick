package org.opentick.android

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.LocalDate
import java.util.Locale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.serialization.json.*
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.opentick.android.data.*
import org.opentick.android.data.AccountMode
import org.opentick.android.ui.*
import org.opentick.android.util.*
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the chat, planner and the other account features with data from a
 * running server, on its own like [HabitsPeopleScreenshotTest]:
 *   OPENTICK_SCREENSHOT_SERVER=http://localhost:3456 ./gradlew testDebugUnitTest --tests '*FeaturesScreenshotTest*' -Pscreenshots
 * Run one method at a time (--tests '*FeaturesScreenshotTest.drawer'): Robolectric's main thread
 * can lose an answer from the server that arrives between two tests, which stalls the rest.
 * OPENTICK_TEST_HERMES (see [ServerFeaturesApiTest]) adds the chat with Hermes.
 */
@RunWith(org.robolectric.RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rGB-w393dp-h851dp-440dpi")
class FeaturesScreenshotTest {
    // The default dispatcher resumes effects on the thread that has the answer, which races with drawing.
    @OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
    @get:Rule val compose = createEmptyComposeRule(StandardTestDispatcher())

    private val server = System.getenv("OPENTICK_SCREENSHOT_SERVER")
    private val hermes = System.getenv("OPENTICK_TEST_HERMES")?.split(' ')
    private val app get() = ApplicationProvider.getApplicationContext<OpenTickApp>()
    private lateinit var vm: MainViewModel

    @Before
    fun setUp() {
        assumeTrue(System.getProperty("opentick.screenshots") == "true" && !server.isNullOrBlank())
        Locale.setDefault(Locale.UK)
        RuntimeEnvironment.setFontScale(1.1f)
        val api = app.api
        val prefs = app.prefs
        val user = "droidshot" + System.nanoTime().toString().takeLast(9)
        api.registerForTest(server!!, user)
        val (token, refresh) = api.login(server, user, "password12345", null)
        prefs.serverUrl = server
        prefs.username = user
        prefs.accessToken = token
        prefs.refreshToken = refresh
        prefs.setMode(AccountMode.SERVER)
        seed(api)
        // WorkManager doesn't run here.
        kotlinx.coroutines.runBlocking { app.repo.sync() }
    }

    private fun seed(api: Api) {
        if (hermes != null) api.saveHermes(hermes[0], true, hermes[1], null)
        api.saveCountdown(ApiCountdown(title = "Trip to Japan", date = "${LocalDate.now().plusDays(63)}T00:00:00Z", icon = "✈️", hexColor = "12B886"))
        api.saveCountdown(ApiCountdown(title = "Anna's birthday", type = "birthday", date = "1990-10-23T00:00:00Z", repeatYearly = true, hexColor = "E64980"))
        api.saveCountdown(ApiCountdown(title = "Moved in together", type = "anniversary", date = "2018-06-02T00:00:00Z", repeatYearly = true, hexColor = "7048E8"))
        api.saveCountdown(ApiCountdown(title = "Exam", date = "${LocalDate.now().minusDays(4)}T00:00:00Z", hexColor = "F76707"))
        val today = LocalDate.now()
        val work = api.createProject("Work", "4772FA").id
        val home = api.createProject("Home", "12B886").id
        fun task(list: Long, title: String, due: LocalDate?, priority: Int = 0, done: Boolean = false) {
            val t = api.createTask(list, buildJsonObject {
                put("title", title); put("priority", priority)
                if (due != null) put("due_date", formatServerDate(allDayMillis(due)))
            })
            if (done) api.updateTask(t.id, buildJsonObject { put("done", true) })
        }
        task(work, "Write the quarterly report", today, 5)
        task(work, "Review the contract", today, 3)
        task(work, "Prepare slides", today.plusDays(1), 1)
        task(home, "Pay the rent", today.minusDays(1), 3)
        task(home, "Water the plants", today)
        task(work, "Send the invoice", today, done = true)
        task(work, "Book a room", today.minusDays(2), done = true)
        task(home, "Call the plumber", null, done = true)
    }

    private fun waitFor(text: String) = compose.waitUntil(15_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    // Idles first: that lets the app's main thread work. Not for a page with a spinner, which is never idle.
    private fun until(condition: () -> Boolean) = compose.waitUntil(15_000) { compose.waitForIdle(); condition() }

    private fun shot(name: String) {
        compose.waitForIdle()
        compose.onAllNodes(isRoot()).onLast().captureRoboImage("build/screenshots/$name.png")
    }

    /** The app, once its lists are there. */
    private fun app(block: () -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use {
            it.onActivity { a -> vm = androidx.lifecycle.ViewModelProvider(a)[MainViewModel::class.java] }
            until { vm.data.value.tasks.size >= 5 }
            block()
        }
    }

    private fun page(page: Page) {
        while (vm.pages.isNotEmpty()) vm.back()
        vm.open(page)
        compose.waitForIdle()
    }

    @Test
    fun countdownsAndStatistics() = app {
        page(Page.COUNTDOWNS)
        waitFor("Trip to Japan")
        shot("countdown_1_list")
        compose.onNodeWithText("Anna's birthday").performClick()
        waitFor("Date of birth")
        shot("countdown_2_edit")
        page(Page.STATISTICS)
        waitFor("Achievement Score")
        shot("statistics_1")
        compose.onNodeWithText("Completed by List").performScrollTo()
        shot("statistics_2")
    }

    @Test
    fun chatAndPlan() = app {
        page(Page.CHAT)
        compose.waitForIdle()
        shot("chat_1_empty")
        page(Page.PLAN)
        compose.waitForIdle()
        shot("plan_1")
        page(Page.CHAT)
        if (hermes != null) {
            until { vm.ai.hermesOn.value }
            compose.runOnIdle { vm.ai.send("Please add milk") }
            waitFor("Buy milk")
            shot("chat_2_approval")
            compose.runOnIdle { vm.attempt { vm.ai.messages.value.last().let { m -> vm.ai.decide(m.id, m.answer!!.approvals[0], true) } } }
            until { !vm.ai.answering.value }
        }
        compose.runOnIdle { vm.ai.send("Plan my day") }
        until { vm.ai.messages.value.any { it.plan != null } || hermes != null && !vm.ai.answering.value }
        shot("chat_3_plan")
    }

    @Test
    fun focus() {
        val now = System.currentTimeMillis()
        for (d in 0L..12L) for (i in 0..(d % 4)) {
            val end = now - d * 86_400_000 - i * 3_000_000
            app.api.createFocusSession(FocusSession(type = if (i == 1L) "stopwatch" else "pomo", startTime = "${java.time.Instant.ofEpochMilli(end - 1_500_000)}", endTime = "${java.time.Instant.ofEpochMilli(end)}", duration = 1500, note = if (d == 1L) "Drafted the intro" else ""))
        }
        app {
            page(Page.FOCUS)
            until { vm.focus.sessions.value.isNotEmpty() }
            shot("focus_1_idle")
            compose.runOnIdle { vm.focus.startForTask(vm.data.value.tasks.first { !it.done }.id, "pomo") }
            shot("focus_2_running")
            compose.onNodeWithText("Year grid").performScrollTo()
            shot("focus_3_stats")
            compose.onNodeWithText("Focus record").performScrollTo()
            shot("focus_4_records")
            page(Page.POMO_SETTINGS)
            shot("focus_5_settings")
        }
    }

    @Test
    fun aiSettings() = app {
        page(Page.AI_SETTINGS)
        waitFor("Hermes")
        shot("ai_settings_1")
        waitFor("MCP")
        compose.onAllNodesWithText("MCP", substring = true).onLast().performScrollTo()
        shot("ai_settings_2")
    }

    @Test
    fun drawer() = app {
        compose.onNodeWithContentDescription("Open lists").performClick()
        waitFor("Statistics")
        shot("drawer_shortcuts")
    }

    private fun openDrawer(waitText: String) {
        compose.onNodeWithContentDescription("Open lists").performClick()
        waitFor(waitText)
    }

    @Test
    fun listsAndFilters() = app {
        val list = vm.data.value.projects.first { it.title == "Work" }
        vm.listSheet.value = ListSheet.Edit(list)
        waitFor("Folder")
        shot("list_1_edit")
        vm.listSheet.value = ListSheet.EditFilter(null)
        waitFor("Include")
        shot("list_2_filter")
        vm.listSheet.value = null
        app.api.invite(list.serverId!!, null, 1)
        vm.listSheet.value = ListSheet.Share(list)
        waitFor("0 joined")
        shot("list_3_share")
        vm.listSheet.value = null
        openDrawer("Statistics")
        compose.onAllNodesWithText("Work").onLast().performTouchInput { longClick() }
        waitFor("Archive")
        shot("list_4_menu")
        compose.onNodeWithText("Archive").performClick()
        until { vm.lists.archived.value.isNotEmpty() }
        page(Page.ARCHIVED)
        waitFor("Unarchive")
        shot("list_5_archived")
    }

    @Test
    fun invitationsAndSettings() = app {
        val friend = "droidfriend" + System.nanoTime().toString().takeLast(9)
        val prefs = org.opentick.android.data.Prefs(object : android.content.ContextWrapper(app) {
            override fun getSharedPreferences(file: String, mode: Int) = super.getSharedPreferences("$file-friend", mode)
        })
        val api = Api(prefs)
        api.registerForTest(server!!, friend)
        val (token, refresh) = api.login(server, friend, "password12345", null)
        prefs.serverUrl = server
        prefs.accessToken = token
        prefs.refreshToken = refresh
        prefs.setMode(AccountMode.SERVER)
        app.api.patchUserSettings(buildJsonObject { put("confirm_project_invites", true) })
        api.invite(api.createProject("🏠 Our house", "").id, app.prefs.username, 1)
        page(Page.ALERTS)
        waitFor("invited you to")
        shot("share_1_alerts")
        app.prefs.setPendingInvite(api.invite(api.createProject("Holiday", "").id, null, 0).inviteUrl.replace(Regex("^https?://[^/]+"), server))
        waitFor("Join list")
        shot("share_2_join")
        compose.onNodeWithText("Join list").performClick()
        until { vm.data.value.projects.any { it.title == "Holiday" } && app.prefs.pendingInvite.value == null }
        page(Page.COLLABORATE)
        waitFor("Accept invitations automatically")
        shot("share_3_settings")
    }

    @Test
    fun summaryAndSelecting() = app {
        page(Page.SUMMARY)
        waitFor("Send the invoice")
        shot("summary")
        vm.back()
        val today = vm.data.value.tasks.filter { !it.done }.take(2)
        vm.picked.value = today.map { it.id }.toSet()
        waitFor("2 selected")
        shot("batch")
        compose.onNodeWithText("Tomorrow").performClick()
        until { today.all { t -> vm.data.value.tasks.first { it.id == t.id }.dueDate == allDayMillis(LocalDate.now().plusDays(1)) } }
        compose.onNodeWithText("Delete").performClick()
        waitFor("Deleted 2 tasks")
        assertTrue(vm.data.value.tasks.none { t -> t.id == today[0].id && !t.deleted })
        compose.onNodeWithText("Undo").performClick()
        until { vm.data.value.tasks.any { t -> t.id == today[0].id && !t.deleted } }
    }

    @Test
    fun calendarSubscription() = app {
        while (vm.pages.isNotEmpty()) vm.back()
        compose.onNodeWithContentDescription("Calendar").performClick()
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Subscribed Calendars").performClick()
        compose.onNodeWithContentDescription("Subscribe to a calendar").performClick()
        waitFor("iCal address")
        shot("calendar_subscribe")
    }
}
