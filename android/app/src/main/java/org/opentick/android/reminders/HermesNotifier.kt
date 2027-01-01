package org.opentick.android.reminders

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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.opentick.android.MainActivity
import org.opentick.android.OpenTickApp
import org.opentick.android.R
import org.opentick.android.data.AccountMode
import org.opentick.android.data.ApiAgentChat

/**
 * Tells the user when Hermes wrote on its own, e.g. about new email, like the
 * web's notification. Runs with the background sync, so it notices within
 * about half an hour.
 */
object HermesNotifier {
    private const val CHANNEL = "hermes"

    /** Each unread conversation once per message: its id and when it changed. */
    internal fun keys(chats: List<ApiAgentChat>): Map<String, ApiAgentChat> =
        chats.filter { it.unread }.associateBy { "${it.id}@${it.updated}" }

    suspend fun check(app: OpenTickApp) {
        if (app.prefs.mode.value != AccountMode.SERVER || !app.prefs.hermesReady.value) return
        val chats = try {
            withContext(Dispatchers.IO) { app.api.chatSessions() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        val unread = keys(chats)
        val known = app.prefs.notifiedChats
        app.prefs.notifiedChats = unread.keys
        // The first look only learns what is unread already, like the web.
        if (known == null) return
        for ((key, chat) in unread) if (key !in known) notify(app, chat)
    }

    private fun notify(context: Context, chat: ApiAgentChat) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Hermes", NotificationManager.IMPORTANCE_DEFAULT))
        val id = ("chat-" + chat.id).hashCode()
        val open = PendingIntent.getActivity(
            context, id,
            Intent(context, MainActivity::class.java).putExtra("open_tab", "chat").putExtra(MainActivity.EXTRA_OPEN_CHAT, chat.id)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFF4772FA.toInt())
            .setContentTitle("Hermes")
            .setContentText(if (chat.main) "New from Hermes" else chat.title)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(id, n) }
    }
}
