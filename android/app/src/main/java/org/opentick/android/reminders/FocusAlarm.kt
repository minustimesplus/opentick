package org.opentick.android.reminders

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.opentick.android.MainActivity
import org.opentick.android.OpenTickApp
import org.opentick.android.R
import org.opentick.android.data.Prefs
import org.opentick.android.ui.focus.FocusSignals
import org.opentick.android.ui.focus.FocusState

/** The timer outside the app: it wakes the phone when a phase ends, and shows and sounds while one runs. */
class FocusAlarm(private val context: Context, private val prefs: Prefs) : FocusSignals {
    private val alarms = context.getSystemService(AlarmManager::class.java)
    private var soundOn = false

    init {
        context.getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Focus timer", NotificationManager.IMPORTANCE_LOW))
    }

    private val wake = PendingIntent.getBroadcast(
        context, DONE_ID, Intent(context, FocusReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    override fun changed(state: FocusState, endsAt: Long?) {
        if (endsAt != null) alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endsAt, wake) else alarms.cancel(wake)
        val settings = prefs.focusSettings.value
        val sound = state.running && state.phase == "focus" && settings.sound != "none"
        val manager = NotificationManagerCompat.from(context)
        if (sound) {
            // Android refuses it when a pomo starts by itself in the background; the timer goes on in silence.
            soundOn = runCatching { ContextCompat.startForegroundService(context, FocusSoundService.intent(context, settings, running(context, state, endsAt))) }.isSuccess
        } else if (soundOn) {
            context.stopService(Intent(context, FocusSoundService::class.java))
            soundOn = false
        }
        if (sound && soundOn) return
        if (state.running) {
            if (allowed()) runCatching { manager.notify(RUNNING_ID, running(context, state, endsAt)) }
        } else {
            manager.cancel(RUNNING_ID)
        }
    }

    override fun phaseEnded(title: String, body: String) {
        if (!allowed()) return
        val n = NotificationCompat.Builder(context, Reminders.CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFF4772FA.toInt())
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(open(context))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(DONE_ID, n) }
    }

    private fun allowed() = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    companion object {
        private const val CHANNEL = "focus"
        private const val DONE_ID = -42
        const val RUNNING_ID = -43

        private fun open(context: Context) = PendingIntent.getActivity(
            context, DONE_ID, Intent(context, MainActivity::class.java).putExtra("open_tab", "focus"),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        /** Shows the time left, or for the stopwatch the time spent. Android counts by itself. */
        private fun running(context: Context, state: FocusState, endsAt: Long?): Notification =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setColor(0xFF4772FA.toInt())
                .setContentTitle(if (state.phase == "break") "Relaxing" else "Focusing")
                .setContentIntent(open(context))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(endsAt != null)
                .setWhen(endsAt ?: ((state.segmentStart ?: 0) - state.accumulated))
                .build()
    }
}

class FocusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        (context.applicationContext as OpenTickApp).focus.tick()
    }
}
