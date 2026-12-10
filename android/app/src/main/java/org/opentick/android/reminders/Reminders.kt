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
import org.opentick.android.util.formatDue
import org.opentick.android.util.formatTime
import org.opentick.android.util.isAllDay

/** One notification to fire: a task's reminder, or its due time when it has none. */
data class ReminderSlot(val taskId: Long, val at: Long) {
    /** Identifies the alarm between runs, so alarms that are gone can be cancelled. */
    val key: String get() = "$taskId@$at"
}

/** Android caps the alarms per app; the nearest ones matter. */
const val MAX_REMINDER_ALARMS = 100

/** How far ahead alarms are scheduled. */
const val REMINDER_HORIZON: Long = 14L * 24 * 3600 * 1000

/** All-day tasks remind at 9:00 on their day, like the server's "on the day at 9:00". */
fun dueReminderTime(dueDate: Long): Long =
    if (isAllDay(dueDate)) dueDate - (23 * 60 + 59 - 9 * 60) * 60_000L else dueDate

/**
 * The notifications to schedule for [tasks]: every reminder time of every open
 * task between now and [horizon], or the due time of a task without reminders,
 * nearest first. A task with two reminders therefore fires twice.
 */
fun reminderSlots(
    tasks: List<TaskEntity>,
    enabled: Boolean,
    now: Long,
    horizon: Long = REMINDER_HORIZON,
    limit: Int = MAX_REMINDER_ALARMS,
): List<ReminderSlot> {
    if (!enabled) return emptyList()
    val from = now + 1
    val until = now + horizon
    return tasks
        .filter { !it.done && !it.deleted }
        .flatMap { task ->
            val times = task.reminderTimes.ifEmpty {
                listOfNotNull(task.dueDate?.let { dueReminderTime(it) })
            }
            times.map { ReminderSlot(task.id, it) }
        }
        .filter { it.at in from..until }
        .distinctBy { it.key }
        .sortedBy { it.at }
        .take(limit)
}

/**
 * Local notifications at a task's reminder times. They are scheduled on the
 * device, so they fire offline and without the server. Tasks without reminders
 * remind at their due time; all-day tasks at 9:00 on the day.
 */
class Reminders(private val context: Context, private val prefs: Prefs) {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    init {
        val channel = NotificationChannel(CHANNEL, "Task reminders", NotificationManager.IMPORTANCE_HIGH)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    fun reschedule(tasks: List<TaskEntity>, @Suppress("UNUSED_PARAMETER") projects: List<ProjectEntity>) {
        val slots = reminderSlots(tasks, prefs.remindersEnabled, System.currentTimeMillis())
        val titles = tasks.associate { it.id to it.title }
        val wanted = slots.map { it.key }.toSet()

        for (gone in prefs.scheduledReminders - wanted) {
            alarms.cancel(pending(gone, "", 0))
        }
        for (slot in slots) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, slot.at, pending(slot.key, titles[slot.taskId].orEmpty(), slot.at))
        }
        prefs.scheduledReminders = wanted
    }

    private fun pending(key: String, title: String, at: Long): PendingIntent {
        val intent = Intent(context, ReminderReceiver::class.java)
            .putExtra("task_id", key.substringBefore('@').toLongOrNull() ?: 0L)
            .putExtra("title", title)
            .putExtra("at", at)
        return PendingIntent.getBroadcast(
            context, key.hashCode(), intent,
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
                val due = task.dueDate
                val n = NotificationCompat.Builder(context, Reminders.CHANNEL)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setColor(0xFF4772FA.toInt())
                    .setContentTitle(task.title)
                    .setContentText(if (due != null) formatDue(due) else formatTime(intent.getLongExtra("at", 0)))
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
