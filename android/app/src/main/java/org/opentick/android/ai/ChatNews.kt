package org.opentick.android.ai

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.opentick.android.MainActivity
import org.opentick.android.R
import org.opentick.android.data.AccountMode
import org.opentick.android.data.AgentChat
import org.opentick.android.data.Api
import org.opentick.android.data.Prefs
import org.opentick.android.data.chats

/** The conversations with Hermes, and notifications about the ones Hermes starts itself. */
class ChatNews(private val context: Context, private val api: Api, private val prefs: Prefs) {
    private val _chats = MutableStateFlow<List<AgentChat>>(emptyList())
    val chats: StateFlow<List<AgentChat>> = _chats
    private val lock = Mutex()

    suspend fun load() {
        _chats.value = withContext(Dispatchers.IO) { api.chats() }
    }

    /** Looks for chats Hermes started and tells the user about new ones. Those found first are no news. */
    suspend fun check() = lock.withLock {
        if (prefs.mode.value != AccountMode.SERVER || !prefs.hermesOn || !prefs.views.value.feature("ai")) return@withLock
        load()
        val unread = _chats.value.filter { it.unread }
        val known = prefs.knownUnreadChats
        prefs.knownUnreadChats = unread.mapTo(HashSet()) { it.id }
        if (known != null) unread.filter { it.id !in known }.forEach(::notify)
    }

    fun markRead(id: Long) {
        _chats.value = _chats.value.map { if (it.id == id) it.copy(unread = false) else it }
        NotificationManagerCompat.from(context).cancel(TAG, id.toInt())
    }

    fun forget(id: Long) {
        _chats.value = _chats.value.filter { it.id != id }
        NotificationManagerCompat.from(context).cancel(TAG, id.toInt())
    }

    fun clear() {
        for (c in _chats.value) NotificationManagerCompat.from(context).cancel(TAG, c.id.toInt())
        _chats.value = emptyList()
    }

    private fun notify(chat: AgentChat) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Hermes", NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(context, MainActivity::class.java)
            .setAction("org.opentick.android.CHAT_${chat.id}")
            .putExtra(MainActivity.EXTRA_OPEN_CHAT, chat.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Hermes")
            .setContentText(chat.title)
            .setStyle(NotificationCompat.BigTextStyle().bigText(chat.title))
            .setContentIntent(PendingIntent.getActivity(context, chat.id.toInt(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(context).notify(TAG, chat.id.toInt(), n)
    }

    private companion object {
        const val CHANNEL = "hermes"
        const val TAG = "chat"
    }
}
