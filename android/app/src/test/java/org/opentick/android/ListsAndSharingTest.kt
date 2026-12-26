package org.opentick.android

import android.app.Application
import android.content.ContextWrapper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.opentick.android.data.AccountMode
import org.opentick.android.data.Api
import org.opentick.android.data.ApiInvitation
import org.opentick.android.data.ApiNotification
import org.opentick.android.data.AppDatabase
import org.opentick.android.data.Prefs
import org.opentick.android.data.ProjectAgentSettings
import org.opentick.android.data.Repository
import org.opentick.android.data.closedTasks
import org.opentick.android.data.filter
import org.opentick.android.data.invite
import org.opentick.android.data.patchUserSettings
import org.opentick.android.data.projectOwner
import org.opentick.android.ui.share.InviteLink
import org.opentick.android.ui.share.SharingStore
import org.opentick.android.ui.share.describe
import org.opentick.android.ui.share.withoutOpenInvitations
import org.opentick.android.ui.tasks.ListStore
import org.opentick.android.ui.tasks.filterIdOf
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Lists, saved filters and sharing against a running server, see [SyncTest]. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ListsAndSharingTest {
    private val server = System.getenv("OPENTICK_TEST_SERVER")
    private val opened = mutableListOf<AppDatabase>()

    /** One user's phone. */
    private inner class Phone(name: String) {
        val user = name + System.nanoTime().toString().takeLast(9)
        val prefs: Prefs
        val api: Api
        val repo: Repository

        init {
            val ctx = ApplicationProvider.getApplicationContext<Application>()
            prefs = Prefs(object : ContextWrapper(ctx) {
                override fun getSharedPreferences(file: String, mode: Int) = super.getSharedPreferences("$file-$user", mode)
            })
            api = Api(prefs)
            val db = Room.inMemoryDatabaseBuilder(ctx, AppDatabase::class.java).build().also { opened += it }
            repo = Repository(db, api, prefs) {}
            api.registerForTest(server!!, user)
            val (token, refresh) = api.login(server, user, "password12345", null)
            prefs.serverUrl = server
            prefs.accessToken = token
            prefs.refreshToken = refresh
            prefs.setMode(AccountMode.SERVER)
            runBlocking { repo.sync() }
        }

        val lists = ListStore(api, repo, prefs)
        val sharing = SharingStore(api, repo, prefs)
    }

    @Before
    fun setUp() = assumeTrue("OPENTICK_TEST_SERVER not set", !server.isNullOrBlank())

    @After
    fun tearDown() = opened.forEach { it.close() }

    @Test
    fun foldersOrderAgentsAndArchive() = runBlocking {
        val me = Phone("lists")
        val folder = me.lists.save(null, "Folder", "", 0, null)
        me.repo.sync()
        val folderId = me.repo.getProject(folder)!!.serverId!!
        val a = me.lists.save(null, "📚 Books", "4772FA", folderId, ProjectAgentSettings(aiContext = " Be brief ", agent = "claude"))
        assertEquals(folderId, me.repo.getProject(a)!!.parentServerId)
        val aId = me.repo.getProject(a)!!.serverId!!
        me.lists.refresh(true)
        assertEquals("Be brief" to "claude", me.lists.agents.value.getValue(aId).let { it.aiContext to it.agent })

        // Renaming leaves the folder and the agent alone.
        me.lists.save(a, "📚 Reading", "4772FA", folderId, me.lists.agents.value[aId])
        me.repo.sync()
        assertEquals("📚 Reading" to folderId, me.repo.getProject(a)!!.let { it.title to it.parentServerId })
        me.lists.save(a, "📚 Reading", "4772FA", 0, null)
        assertEquals(0L, me.repo.getProject(a)!!.parentServerId ?: 0L)

        me.repo.sync()
        val tops = listOf(me.repo.getProject(folder)!!, me.repo.getProject(a)!!).sortedBy { it.position }
        me.lists.move(tops[1], tops, -1)
        me.repo.sync()
        assertTrue(me.repo.getProject(tops[1].id)!!.position < me.repo.getProject(tops[0].id)!!.position)

        me.lists.setArchived(aId, true)
        assertNull(me.repo.projectOf(aId))
        assertEquals(listOf(aId), me.lists.archived.value.map { it.id })
        me.lists.setArchived(aId, false)
        assertNotNull(me.repo.projectOf(aId))
        assertTrue(me.lists.archived.value.isEmpty())
    }

    @Test
    fun savedFilters() = runBlocking {
        val me = Phone("filters")
        val id = me.lists.saveFilter(null, "Mine", "done = false")
        // New accounts come with a filter of their own.
        assertEquals("Mine", me.repo.savedFilters.first().single { it.projectId == id }.title)
        me.lists.saveFilter(id, "Yours", "done = false && priority in 3, 4, 5")
        assertEquals("Yours", me.repo.savedFilters.first().single { it.projectId == id }.title)
        assertEquals("done = false && priority in 3, 4, 5", me.api.filter(filterIdOf(id)).filters.filter)
        me.lists.deleteFilter(id)
        assertTrue(me.repo.savedFilters.first().none { it.projectId == id })
    }

    @Test
    fun invitationsAndNotifications() = runBlocking {
        val me = Phone("owner")
        val friend = Phone("friend")
        val list = me.api.createProject("🏠 House", "").id
        assertEquals(me.user, me.api.projectOwner(list)!!.username)
        friend.api.patchUserSettings(buildJsonObject { put("confirm_project_invites", true) })
        me.api.invite(list, friend.user, 1)
        friend.sharing.refresh()
        val got = friend.sharing.invitations.value.single()
        assertTrue(withoutOpenInvitations(friend.sharing.notifications.value, listOf(got)).none { it.name == "project.invitation" })
        val local = friend.sharing.accept(got.id)
        assertEquals(list, friend.repo.getProject(local!!)!!.serverId)
        assertTrue(friend.sharing.invitations.value.isEmpty())

        me.sharing.refresh()
        val joined = me.sharing.notifications.value.first { it.name == "project.invitation.accepted" }
        assertEquals("${friend.user} joined \"House\"", joined.describe())
        assertTrue(!joined.read)
        me.sharing.markRead()
        assertTrue(me.sharing.notifications.value.all { it.read })

        val other = me.api.createProject("Open house", "").id
        val link = InviteLink.find(me.api.invite(other, null, 0).inviteUrl)!!
        assertEquals(other, friend.repo.getProject(friend.sharing.claim(link.token)!!)!!.serverId)
    }

    @Test
    fun closedTasksOfAPeriod() {
        val me = Phone("summary")
        val list = me.api.createProject("Work", "").id
        val task = me.api.createTask(list, buildJsonObject { put("title", "Done") })
        me.api.updateTask(task.id, buildJsonObject { put("done", true) })
        val now = System.currentTimeMillis()
        assertEquals(listOf("Done"), me.api.closedTasks(now - 3_600_000, now + 3_600_000).map { it.title })
        assertTrue(me.api.closedTasks(now - 7_200_000, now - 3_600_000).isEmpty())
    }
}

/** What needs no server. */
class SharingTextTest {
    @Test
    fun linksInText() {
        val link = InviteLink("https://tasks.example.com/app", "abC123")
        assertEquals(link, InviteLink.find("https://tasks.example.com/app/invite/abC123"))
        assertEquals(link, InviteLink.find("Join me: https://tasks.example.com/app/invite/abC123\nBye"))
        assertNull(InviteLink.find("https://tasks.example.com/invite/"))
        assertNull(InviteLink.find("https://tasks.example.com/tasks/12"))
    }

    @Test
    fun notificationsInWords() {
        fun person(name: String) = buildJsonObject { put("username", name.lowercase()); put("name", name) }
        val data = buildJsonObject {
            put("doer", person("Anna"))
            put("project", buildJsonObject { put("title", "🏠 House") })
            put("task", buildJsonObject { put("title", "Clean") })
            put("invitation_id", 4)
        }
        fun said(name: String) = ApiNotification(name = name, notification = data).describe()
        assertEquals("Anna invited you to \"House\"", said("project.invitation"))
        assertEquals("Anna shared \"House\" with you", said("project.shared"))
        assertEquals("Anna completed \"Clean\"", said("task.done"))
        assertEquals("Anna · comment · “Clean”", said("task.comment"))
        val asked = listOf(ApiNotification(name = "project.invitation", notification = data))
        assertTrue(withoutOpenInvitations(asked, listOf(ApiInvitation(id = 4))).isEmpty())
        assertEquals(asked, withoutOpenInvitations(asked, listOf(ApiInvitation(id = 5))))
    }
}
