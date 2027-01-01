package org.opentick.android

import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.opentick.android.data.AccountMode
import org.opentick.android.data.ProjectEntity
import org.opentick.android.data.TaskEntity
import org.opentick.android.ui.MainViewModel
import org.opentick.android.ui.Tab
import org.opentick.android.util.allDayMillis
import org.opentick.android.util.today
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * The Hermes chat with a conversation from a fake server, and an answer that
 * waits for an approval:
 *   ./gradlew testDebugUnitTest --tests '*HermesChatScreenshotTest*' -Pscreenshots
 */
@RunWith(org.robolectric.RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-rGB-w393dp-h851dp-440dpi")
class HermesChatScreenshotTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<OpenTickApp>()
    private val server = MockWebServer()
    private val paths = java.util.concurrent.CopyOnWriteArrayList<String>()

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    @Before
    fun setUp() {
        assumeTrue(System.getProperty("opentick.screenshots") == "true")
        Locale.setDefault(Locale.UK)
        RuntimeEnvironment.setFontScale(1.1f)
        val past = """
            {"id":11,"role":"user","text":"What's left for today?"},
            {"id":12,"role":"assistant","text":"Two things are due today:\n[[201|Email thesis advisor]]\n[[202|Book train tickets]] (tomorrow)\nThe train times are on https://www.bahn.de/ if you want to compare."}
        """.trimIndent().replace("\n", "")
        val stream = ": open\n\n" +
            "data: {\"type\":\"text\",\"text\":\"I'll add it to your inbox for Saturday. \"}\n\n" +
            "data: {\"type\":\"approval\",\"id\":\"p1\",\"tool\":\"tasks_create\",\"arguments\":{\"title\":\"Buy milk\",\"project_id\":100,\"due_date\":\"2030-01-05T09:00:00Z\",\"priority\":3}}\n\n"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath.removePrefix("/api/v2")
                paths += path
                return when {
                    path == "/agents/config" -> json("""{"hermes_available":true,"hermes_enabled":true,"hermes_key_set":true}""")
                    path == "/agents/chat/sessions" -> json("""{"items":[{"id":1,"run_id":"r1","title":"What's left for today?","main":true,"updated":"2026-12-31T09:00:00Z"}],"total_pages":1}""")
                    path == "/agents/chat/sessions/1" -> json("""{"id":1,"run_id":"r1","running":false,"messages":[$past]}""")
                    path == "/agents/chat/runs" -> json("""{"id":1,"run_id":"r2","main":true}""")
                    // Sends the start of the answer, then waits for the approval.
                    path == "/agents/chat/runs/r2/events" -> MockResponse().setHeader("Content-Type", "text/event-stream").setBody(stream + " ".repeat(64))
                        .throttleBody(stream.toByteArray().size.toLong(), 1, TimeUnit.HOURS)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            val db = app.db
            db.clearAllTables()
            val inbox = db.projects().insert(ProjectEntity(serverId = 100, title = "Inbox", isInbox = true))
            val uni = db.projects().insert(ProjectEntity(serverId = 101, title = "🏔️ University", hexColor = "02dab1"))
            db.tasks().insert(TaskEntity(serverId = 201, projectId = uni, title = "Email thesis advisor", dueDate = allDayMillis(today()), priority = 3))
            db.tasks().insert(TaskEntity(serverId = 202, projectId = inbox, title = "Book train tickets", dueDate = allDayMillis(today().plusDays(1)), priority = 2))
        }
        app.prefs.serverUrl = server.url("/").toString().trimEnd('/')
        app.prefs.accessToken = "test-token"
        app.prefs.setHermesReady(true)
        app.prefs.setMode(AccountMode.SERVER)
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
    }

    /** Runs the main looper until [check] holds: answers arrive from background threads. */
    private fun waitFor(check: () -> Boolean) {
        val until = System.currentTimeMillis() + 15_000
        while (true) {
            compose.waitForIdle()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (check()) return
            check(System.currentTimeMillis() < until) { "Timed out" }
            Thread.sleep(20)
        }
    }

    private fun shot(name: String) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/screenshots/$name.png")
    }

    @Test
    fun chat() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: MainViewModel
            scenario.onActivity { a -> vm = androidx.lifecycle.ViewModelProvider(a)[MainViewModel::class.java] }
            vm.showTab.value = Tab.CHAT
            try {
                waitFor { vm.chat.messages.value.size == 2 && !vm.chat.answering.value }
            } catch (e: Throwable) {
                throw AssertionError("setup=${vm.chat.setup.value} error=${vm.chat.error.value} messages=${vm.chat.messages.value} requests=$paths", e)
            }
            shot("hermes_1_conversation")
            scenario.onActivity { vm.chat.send("Remind me to buy milk on Saturday") }
            waitFor { vm.chat.messages.value.lastOrNull()?.answer?.approvals?.isNotEmpty() == true }
            shot("hermes_2_approval")
        }
    }
}
