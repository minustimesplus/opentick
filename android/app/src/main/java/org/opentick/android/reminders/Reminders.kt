package org.opentick.android.reminders

import android.Manifest
import android.app.AlarmManager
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.opentick.android.MainActivity
import org.opentick.android.OpenTickApp
import org.opentick.android.R
import org.opentick.android.data.Prefs
import org.opentick.android.data.ProjectEntity
import org.opentick.android.data.TaskEntity
import org.opentick.android.data.Views
import org.opentick.android.util.notificationTimes

/** One notification to fire for a task. A task with two reminders has two. */
data class ReminderSlot(val taskId: Long, val title: String, val at: Long) {
    /** Identifies the alarm between runs, so alarms that are gone can be cancelled. */
    val key: String get() = "$taskId@$at"
}

/** Android caps the alarms per app; the nearest ones matter. */
const val MAX_REMINDER_ALARMS = 100

/** How far ahead alarms are scheduled. */
const val REMINDER_HORIZON: Long = 14L * 24 * 3600 * 1000

/** Every notification of the open [tasks] between [now] and the horizon, nearest first. */
fun reminderSlots(tasks: List<TaskEntity>, now: Long, leadMinutes: Int, endTime: Boolean): List<ReminderSlot> =
    tasks
        .filter { !it.done && !it.deleted }
        .flatMap { t -> notificationTimes(t, leadMinutes, endTime).map { ReminderSlot(t.id, t.title, it) } }
        .filter { it.at in (now + 1)..(now + REMINDER_HORIZON) }
        .distinctBy { it.key }
        .sortedBy { it.at }
        .take(MAX_REMINDER_ALARMS)

/**
 * Local notifications at a task's reminders, or when it has none at the
 * default reminder (Settings → Default reminder, before an event's start or
 * end). They are scheduled on the device, so they fire offline too. All-day
 * tasks remind at 9:00 on the day.
 */
class Reminders(private val context: Context, private val prefs: Prefs) {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    init {
        val channel = NotificationChannel(CHANNEL, "Task reminders", NotificationManager.IMPORTANCE_HIGH)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun reschedule(tasks: List<TaskEntity>, @Suppress("UNUSED_PARAMETER") projects: List<ProjectEntity>, views: Views = prefs.views.value) {
        val slots = if (!prefs.remindersEnabled) emptyList()
        else reminderSlots(tasks, System.currentTimeMillis(), views.reminderLeadMinutes, views.showEndTime)
        val wanted = slots.map { it.key }.toSet()

        for (old in prefs.scheduledReminders - wanted) {
            alarms.cancel(pending(old, 0, "", 0))
        }
        for (slot in slots) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, slot.at, pending(slot.key, slot.taskId, slot.title, slot.at))
        }
        prefs.scheduledReminders = wanted
    }

    private fun pending(key: String, taskId: Long, title: String, at: Long): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java)
            .putExtra("task_id", taskId).putExtra("title", title).putExtra("at", at)
        // Versions with one alarm per task used the plain task id as key and request code.
        val requestCode = key.toLongOrNull()?.toInt() ?: key.hashCode()
        return PendingIntent.getBroadcast(
            context, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val CHANNEL = "reminders"
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getLongExtra("task_id", 0)
        val app = context.applicationContext as OpenTickApp
        if (intent.action == ACTION_COMPLETE) {
            val result = goAsync()
            app.scope.launch {
                app.repo.setDone(taskId, true)
                NotificationManagerCompat.from(context).cancel(taskId.toInt())
                result.finish()
            }
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val result = goAsync()
        app.scope.launch {
            // The task may have been completed or deleted since scheduling.
            val task = app.repo.getTask(taskId)
            if (task != null && !task.done && !task.deleted) {
                val open = PendingIntent.getActivity(
                    context, taskId.toInt(),
                    Intent(context, MainActivity::class.java).putExtra("open_task", taskId)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val complete = PendingIntent.getBroadcast(
                    context, taskId.toInt(),
                    Intent(context, ReminderReceiver::class.java).setAction(ACTION_COMPLETE).putExtra("task_id", taskId),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val n = NotificationCompat.Builder(context, Reminders.CHANNEL)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setColor(0xFF4772FA.toInt())
                    .setContentTitle(task.title)
                    .setContentText(org.opentick.android.util.formatSchedule(task.dueDate, task.startDate, task.endDate) ?: "Reminder")
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    .addAction(0, "Complete", complete)
                    .build()
                runCatching { NotificationManagerCompat.from(context).notify(taskId.toInt(), n) }
            }
            result.finish()
        }
    }

    companion object {
        const val ACTION_COMPLETE = "org.opentick.android.COMPLETE"
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext as OpenTickApp
        val result = goAsync()
        app.scope.launch {
            app.reminders.reschedule(app.repo.allTasks.first(), app.repo.allProjects.first())
            result.finish()
        }
    }
}
