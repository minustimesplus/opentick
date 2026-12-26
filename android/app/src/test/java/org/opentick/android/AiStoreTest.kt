package org.opentick.android

import android.app.Application
import android.app.NotificationManager
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.opentick.android.ai.AiStore
import org.opentick.android.ai.AnswerEnd
import org.opentick.android.ai.ApprovalState
import org.opentick.android.ai.Backend
import org.opentick.android.ai.ChatNews
import org.opentick.android.ai.GeminiAsk
import org.opentick.android.ai.KeyVault
import org.opentick.android.data.AccountMode
import org.opentick.android.data.Api
import org.opentick.android.data.AppDatabase
import org.opentick.android.data.Prefs
import org.opentick.android.data.Repository
import org.opentick.android.ui.Data
import org.opentick.android.ui.calendar.CalendarFeeds
import org.opentick.android.ui.calendar.FeedStore
import org.opentick.android.util.allDayMillis
import org.opentick.android.util.isAllDay
import org.opentick.android.util.toLocalDate
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList

/** The chat with Hermes and Gemini and the planner behind it, against a fake server. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@OptIn(ExperimentalCoroutinesApi::class)
class AiStoreTest {
    private val ctx = ApplicationProvider.getApplicationContext<Application>()
    private val server = MockWebServer()
    // One thread, like the app's main thread.
    private val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1))
    private lateinit var db: AppDatabase
    private lateinit var prefs: Prefs
    private lateinit var repo: Repository
    private lateinit var news: ChatNews
    private val keys = KeyVault(ctx)
    private lateinit var ai: AiStore
    private lateinit var data: StateFlow<Data>

    /** Answers by "METHOD path"; a list is used up one by one, its last entry stays. */
    private val answers = HashMap<String, ArrayDeque<MockResponse>>()
    private val requests = CopyOnWriteArrayList<Pair<String, String>>()
    private var geminiAnswer = "{}"
    private var geminiAsked = ""

    private fun on(what: String, vararg responses: MockResponse) { answers[what] = ArrayDeque(responses.toList()) }
    private fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)
    private fun stream(vararg events: String) =
        MockResponse().setHeader("Content-Type", "text/event-stream").setBody(events.joinToString("") { "data: $it\n\n" })

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath.removePrefix("/api/v2").removePrefix("/api/v1")
                val key = "${request.method} $path"
                requests += key to request.body.readUtf8()
                val list = answers[key] ?: return json("""{"title":"Not found"}""", 404)
                return if (list.size > 1) list.removeFirst() else list.first()
            }
        }
        server.start()
        ctx.getSharedPreferences("opentick", 0).edit().clear().commit()
        db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build()
        prefs = Prefs(ctx)
        prefs.serverUrl = server.url("/").toString().removeSuffix("/")
        prefs.accessToken = "token"
        prefs.setMode(AccountMode.SERVER)
        val api = Api(prefs)
        repo = Repository(db, api, prefs) {}
        news = ChatNews(ctx, api, prefs)
        data = combine(repo.allProjects, repo.allLabels, repo.allTasks) { p, l, t -> Data(p, l, t) }.stateIn(scope, SharingStarted.Eagerly, Data())
        val ask = GeminiAsk { system, messages, _ ->
            geminiAsked = system + messages.joinToString { it.text }
            Json.parseToJsonElement(geminiAnswer)
        }
        ai = AiStore(api, prefs, repo, data, CalendarFeeds(api, prefs, scope, FeedStore.NONE), keys, news, scope, ask = ask, retryMs = 5)
        on("GET /agents/config", json("""{"hermes_available":true,"hermes_enabled":true,"hermes_key_set":true,"hermes_url":"http://hermes:8642"}"""))
        on("GET /calendar-subscriptions", json("""{"items":[]}"""))
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
        db.close()
    }

    /** Runs on the store's thread, as the screens do on the main one. */
    private fun <T> onMain(block: suspend () -> T): T = runBlocking { withTimeout(10_000) { scope.async { block() }.await() } }
    private suspend fun done() { ai.answering.first { !it } }
    private fun count(what: String) = requests.count { it.first == what }

    @Test
    fun hermesAsksBeforeItChangesSomething() = onMain {
        ai.loadConfig()
        assertEquals(Backend.HERMES, ai.backend.value)
        on("POST /agents/chat/runs", json("""{"id":7,"run_id":"r1","title":"Milk"}""", 201))
        val asked = """{"type":"approval","id":"p1","tool":"tasks_create","arguments":{"title":"Buy milk"}}"""
        on(
            "GET /agents/chat/runs/r1/events",
            // The connection breaks while the user decides; the second one tells everything again.
            stream("""{"type":"text","text":"Sure. "}""", asked).setSocketPolicy(SocketPolicy.DISCONNECT_AT_END),
            stream("""{"type":"text","text":"Sure. "}""", asked).setSocketPolicy(SocketPolicy.DISCONNECT_AT_END),
            stream("""{"type":"text","text":"Sure. "}""", asked, """{"type":"approval_settled","id":"p1"}""", """{"type":"done","text":"Sure. Added [[4|Buy milk]]."}"""),
        )
        on("POST /agents/chat/runs/r1/approval", MockResponse().setResponseCode(204))
        ai.send("  Add milk  ")
        val m = ai.messages.first { l -> l.lastOrNull()?.answer?.approvals?.isNotEmpty() == true }.last()
        assertTrue(m.serverIds)
        ai.decide(m.id, m.answer!!.approvals[0], approve = true)
        done()
        val answer = ai.messages.value.last().answer!!
        assertEquals("Sure. Added [[4|Buy milk]].", answer.text)
        assertEquals(AnswerEnd.DONE, answer.end)
        assertEquals(listOf(ApprovalState.APPROVED), answer.approvals.map { it.state })
        assertEquals("""{"id":"p1","approve":true}""", requests.first { it.first.endsWith("/approval") }.second)
        assertEquals("", ai.error.value)
        assertEquals("", ai.runId.value)

        // The next message goes on with the same conversation.
        on("GET /agents/chat/runs/r1/events", stream("""{"type":"done","text":"Bye"}"""))
        ai.send("Thanks")
        done()
        assertTrue(requests.last { it.first == "POST /agents/chat/runs" }.second.contains("\"session_id\":7"))
        assertEquals(4, ai.messages.value.size)
    }

    @Test
    fun aRequestAnsweredTooLateCloses() = onMain {
        ai.loadConfig()
        on("POST /agents/chat/runs", json("""{"id":7,"run_id":"r1"}""", 201))
        on("GET /agents/chat/runs/r1/events", stream("""{"type":"approval","id":"p1","tool":"tasks_create","arguments":{}}""").setSocketPolicy(SocketPolicy.KEEP_OPEN).setHeader("Content-Length", "1000"))
        on("POST /agents/chat/runs/r1/approval", json("""{"title":"No longer open"}""", 409))
        ai.send("Add milk")
        val m = ai.messages.first { l -> l.lastOrNull()?.answer?.approvals?.isNotEmpty() == true }.last()
        assertTrue(runCatching { ai.decide(m.id, m.answer!!.approvals[0], approve = true) }.isFailure)
        assertEquals(ApprovalState.CLOSED, ai.messages.value.last().answer!!.approvals[0].state)

        // Clearing the chat leaves the answer to Hermes and shows nothing of it.
        ai.clearChat()
        assertFalse(ai.answering.value)
        assertTrue(ai.messages.value.isEmpty())
        assertNull(ai.chatId.value)
    }

    @Test
    fun errorsAreShownAndCanBeRetried() = onMain {
        ai.loadConfig()
        on("POST /agents/chat/runs", json("""{"title":"Bad gateway","detail":"Hermes can't be reached"}""", 502), json("""{"id":7,"run_id":"r1"}""", 201))
        ai.send("Hello")
        done()
        assertTrue(ai.error.value.isNotEmpty())
        on("GET /agents/chat/runs/r1/events", stream("""{"type":"error"}"""), stream("""{"type":"done","text":"Hi"}"""))
        ai.retry()
        done()
        assertEquals("Hermes could not finish the answer.", ai.error.value)
        ai.retry()
        done()
        assertEquals("", ai.error.value)
        assertEquals("Hi", ai.messages.value.last().answer!!.text)
        assertEquals(1, ai.messages.value.count { it.fromUser })
    }

    @Test
    fun opensAPastConversation() = onMain {
        ai.loadConfig()
        on("GET /agents/chat/sessions/9", json("""{"id":9,"run_id":"r2","running":true,"messages":[{"role":"user","text":"Hi"},{"role":"assistant","text":"Hello"},{"role":"user","text":"And?"}]}"""))
        on("GET /agents/chat/runs/r2/events", stream("""{"type":"done","text":"Fine"}"""))
        ai.openChat(9)
        done()
        assertEquals(listOf("Hi", "Hello", "And?", "Fine"), ai.messages.value.map { it.answer?.text ?: it.text })
        assertEquals(9L, ai.chatId.value)
    }

    @Test
    fun newsAreToldOnce() = onMain {
        ai.loadConfig()
        val old = """{"id":1,"title":"Old","unread":true}"""
        on("GET /agents/chat/sessions", json("""{"items":[$old]}"""), json("""{"items":[$old,{"id":2,"title":"Reply to Sam?","unread":true}]}"""))
        shadowOf(ctx).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val shown = shadowOf(ctx.getSystemService(NotificationManager::class.java))
        news.check()
        assertEquals("What was there at the first look is no news", 0, shown.size())
        news.check()
        news.check()
        assertEquals(1, shown.size())
        news.markRead(2)
        assertEquals(0, shown.size())
        assertEquals(listOf(true, false), news.chats.value.map { it.unread })
    }

    @Test
    fun withoutAnAccountOnlyPlanningWorks() = onMain {
        prefs.setMode(AccountMode.LOCAL)
        assertNull(ai.loadConfig())
        ai.send("Hello")
        assertTrue(ai.error.value.isNotEmpty())
        assertEquals(0, count("POST /agents/chat/runs"))
        val id = repo.createTask("Taxes", null, allDayMillis(LocalDate.now().plusDays(1)))
        data.first { it.tasks.size == 1 }
        ai.send("Plan tomorrow")
        done()
        val m = ai.messages.value.last()
        assertEquals(listOf(id), m.plan!!.plan.blocks.map { it.taskId })
        assertTrue(ai.isCurrent(m, ai.plan.first { it.state.offset == 1 }))

        val moved = ai.acceptPlan()
        val t = repo.getTask(id)!!
        assertEquals(LocalDate.now().plusDays(1), t.startDate!!.toLocalDate())
        assertFalse(isAllDay(t.dueDate!!))
        assertTrue(ai.messages.value.last().plan!!.accepted)
        ai.undo(moved)
        assertEquals(allDayMillis(LocalDate.now().plusDays(1)), repo.getTask(id)!!.dueDate)
        assertNull(repo.getTask(id)!!.startDate)
    }

    @Test
    fun geminiProposesAndTheUserPicks() = onMain {
        prefs.setMode(AccountMode.LOCAL)
        val milk = repo.createTask("Milk", null)
        val taxes = repo.createTask("Taxes", null)
        keys.write("key")
        ai.loadKey()
        assertTrue(ai.hasKey.value)
        data.first { it.tasks.size == 2 }
        geminiAnswer = """{"reply":"Three things","changes":[{"type":"complete","taskId":$milk},{"type":"update","taskId":$taxes,"title":"File taxes"},{"type":"create","title":"Call Sam"}]}"""
        ai.send("Tidy up")
        done()
        val m = ai.messages.value.last()
        assertEquals(3, m.changes.size)
        assertTrue(geminiAsked.contains("Milk"))
        ai.pick(m.id, 1, false)
        assertEquals(2, ai.applyChanges(m.id))
        assertEquals("Applying again changes nothing", 0, ai.applyChanges(m.id))
        val tasks = repo.allTasks.first()
        assertTrue(tasks.first { it.id == milk }.done)
        assertEquals("Taxes", tasks.first { it.id == taxes }.title)
        assertTrue(tasks.any { it.title == "Call Sam" })
        ai.signedOut()
        assertFalse(ai.hasKey.value)
    }
}
