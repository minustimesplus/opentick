package org.opentick.android

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.opentick.android.data.AccountMode
import org.opentick.android.data.Api
import org.opentick.android.data.Prefs
import org.opentick.android.ui.chat.AnswerEnd
import org.opentick.android.ui.chat.ApprovalState
import org.opentick.android.ui.chat.ChatStore
import org.opentick.android.ui.chat.HermesSetup
import org.opentick.android.ui.chat.Role
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The chat store against a fake OpenTick server that answers like the real
 * one: a lost connection in the middle of an answer, an approval, and a
 * message written in a messenger.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class HermesChatStoreTest {
    private val server = MockWebServer()
    private lateinit var prefs: Prefs
    private lateinit var store: ChatStore
    private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)

    private val connections = AtomicInteger()
    private val approved = CountDownLatch(1)
    private val requests = CopyOnWriteArrayList<String>()
    private val changed = AtomicInteger()
    @Volatile private var fromMessenger = false

    private fun json(body: String, status: Int = 200) = MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body)

    private fun events(vararg json: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody(": open\n\n" + json.joinToString("") { "data: $it\n\n" })

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl!!.encodedPath.removePrefix("/api/v2")
                requests += "${request.method} $path ${request.body.readUtf8()}"
                return when {
                    path == "/agents/config" -> json("""{"hermes_available":true,"hermes_enabled":true,"hermes_key_set":true}""")
                    path == "/agents/chat/sessions" -> json("""{"items":[{"id":1,"run_id":"r1","title":"Add milk","main":true}],"total_pages":1}""")
                    path == "/agents/chat/sessions/1" -> {
                        val messenger = if (fromMessenger) """,{"id":13,"role":"user","text":"From Telegram"},{"id":14,"role":"assistant","text":"Hi there"}""" else ""
                        json("""{"id":1,"run_id":"r1","running":false,"messages":[{"id":11,"role":"user","text":"Add milk"},{"id":12,"role":"assistant","text":"Added [[9|Buy milk]]."}$messenger]}""")
                    }
                    path == "/agents/chat/runs" && request.method == "POST" -> json("""{"id":1,"run_id":"r1","title":"Add milk","main":true}""")
                    path == "/agents/chat/runs/r1/events" -> {
                        val start = arrayOf("""{"type":"text","text":"Sure. "}""", """{"type":"approval","id":"p1","tool":"tasks_create","arguments":{"title":"Buy milk"}}""")
                        // The first connection breaks before the answer is done.
                        if (connections.incrementAndGet() == 1) events(*start)
                        else {
                            approved.await(10, TimeUnit.SECONDS)
                            events(
                                *start,
                                """{"type":"approval_settled","id":"p1"}""",
                                """{"type":"tool","id":"c1","tool":"tasks_create","state":"done"}""",
                                """{"type":"done","text":"Added [[9|Buy milk]]."}""",
                            )
                        }
                    }
                    path == "/agents/chat/runs/r1/approval" -> {
                        approved.countDown()
                        MockResponse().setResponseCode(204)
                    }
                    else -> json("""{"message":"not found"}""", 404)
                }
            }
        }
        server.start()

        val ctx = ApplicationProvider.getApplicationContext<Application>()
        ctx.getSharedPreferences("opentick", 0).edit().clear().commit()
        prefs = Prefs(ctx)
        prefs.serverUrl = server.url("/").toString().trimEnd('/')
        prefs.accessToken = "test-token"
        prefs.setMode(AccountMode.SERVER)
        store = ChatStore(Api(prefs), prefs, scope) { changed.incrementAndGet() }
    }

    @After
    fun tearDown() {
        scope.cancel()
        server.shutdown()
        thread.close()
    }

    private fun waitFor(what: String, check: () -> Boolean) {
        val until = System.currentTimeMillis() + 15_000
        while (!check()) {
            check(System.currentTimeMillis() < until) { "Timed out waiting for $what" }
            Thread.sleep(20)
        }
    }

    @Test
    fun answersThroughALostConnectionAndAnApproval() {
        runBlocking { withContext(thread) { store.checkSetup() } }
        assertEquals(HermesSetup.READY, store.setup.value)
        assertTrue(prefs.hermesReady.value)

        runBlocking(thread) { store.send("Add milk") }
        waitFor("the approval") { store.messages.value.lastOrNull()?.answer?.approvals?.isNotEmpty() == true }
        val approval = store.messages.value.last().answer!!.approvals.single()
        assertEquals("tasks_create", approval.tool)
        runBlocking(thread) { store.decide(approval, true) }
        waitFor("the answer") { !store.answering.value }

        assertEquals(null, store.error.value)
        val answer = store.messages.value.last().answer!!
        assertEquals(AnswerEnd.DONE, answer.end)
        assertEquals("Added [[9|Buy milk]].", answer.text)
        // Repeated from the start after the lost connection, without losing the decision.
        assertEquals(ApprovalState.APPROVED, answer.approvals.single().state)
        assertEquals(2, connections.get())
        assertEquals("", store.runId.value)
        assertTrue(changed.get() > 0)
        assertTrue(requests.any { it.startsWith("POST /agents/chat/runs ") && "\"message\":\"Add milk\"" in it })
        assertTrue(requests.any { it.startsWith("POST /agents/chat/runs/r1/approval") && "\"approve\":true" in it })

        // A message written in a messenger shows up here.
        fromMessenger = true
        runBlocking(thread) { store.sync() }
        assertEquals(listOf(Role.USER, Role.MODEL, Role.USER, Role.MODEL), store.messages.value.map { it.role })
        assertEquals("Hi there", store.messages.value.last().text)
    }

    @Test
    fun opensTheLastingConversation() {
        runBlocking(thread) { store.start() }
        waitFor("the conversation") { store.messages.value.size == 2 && !store.answering.value }
        assertEquals(1L, store.chatId.value)
        assertEquals("Added [[9|Buy milk]].", store.messages.value.last().shown)
        // Signing out leaves it.
        runBlocking(thread) { prefs.setMode(AccountMode.NONE) }
        waitFor("the reset") { store.messages.value.isEmpty() }
        assertEquals(0L, store.chatId.value)
    }
}
