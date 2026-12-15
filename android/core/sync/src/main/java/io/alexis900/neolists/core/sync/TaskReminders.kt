package io.alexis900.neolists.core.sync

import android.Manifest
import android.annotation.SuppressLint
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
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import io.alexis900.neolists.core.auth.SessionStore
import io.alexis900.neolists.core.database.TaskDao
import io.alexis900.neolists.core.model.TaskStatus
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Schedules a single local reminder per task with a due date. The work is lost-proof:
 * WorkManager persists it across reboots, and the worker re-reads the task so a
 * completed, deleted or re-dated task never produces a stale notification.
 */
@Singleton
class TaskReminderScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessionStore: SessionStore
) {
    fun schedule(taskId: String, dueAtMillis: Long?) {
        if (dueAtMillis == null) {
            cancelAlarm(taskId)
            TaskNotifications.cancel(context, taskId)
            return
        }
        val delay = dueAtMillis - System.currentTimeMillis()
        if (delay <= 0L) {
            // Already due: keep an active reminder chain running, or nudge once.
            if (!TaskNotifications.isActive(context, taskId)) {
                scheduleIn(taskId, dueAtMillis, IMMEDIATE_REMINDER_MS)
            }
            return
        }
        // Re-dated task: drop the notification from the previous date.
        TaskNotifications.cancel(context, taskId)
        scheduleIn(taskId, dueAtMillis, delay)
    }

    /** Repeats the reminder while the task stays open; called by the receiver. */
    suspend fun scheduleFollowUp(taskId: String, dueAtMillis: Long) {
        val minutes = sessionStore.getReminderRepeatMinutes()
        if (minutes <= 0) return
        scheduleIn(taskId, dueAtMillis, TimeUnit.MINUTES.toMillis(minutes.toLong()))
    }

    /** Defers the reminder without touching the task's due date. */
    fun snooze(taskId: String, dueAtMillis: Long?, minutes: Long) {
        cancelAlarm(taskId)
        if (dueAtMillis == null) return
        scheduleIn(taskId, dueAtMillis, TimeUnit.MINUTES.toMillis(minutes))
    }

    fun cancel(taskId: String) {
        cancelAlarm(taskId)
        TaskNotifications.cancel(context, taskId)
    }

    /** Keeps the reminder in sync with a task that already lives in the local database. */
    fun refresh(taskId: String, dueAtMillis: Long?, status: String, deletedAtMillis: Long?) {
        if (deletedAtMillis == null && status == TaskStatus.OPEN.wire && dueAtMillis != null) {
            schedule(taskId, dueAtMillis)
        } else {
            cancel(taskId)
        }
    }

    private fun scheduleIn(taskId: String, dueAtMillis: Long, delayMillis: Long) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val triggerAt = System.currentTimeMillis() + delayMillis
        val pending = alarmPendingIntent(taskId, dueAtMillis)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !alarmManager.canScheduleExactAlarms()
        ) {
            // No exact-alarm permission: still wake the device, best effort.
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        } else {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        }
    }

    private fun cancelAlarm(taskId: String) {
        context.getSystemService(AlarmManager::class.java)
            ?.cancel(alarmPendingIntent(taskId, null))
    }

    private fun alarmPendingIntent(taskId: String, dueAtMillis: Long?): PendingIntent {
        val intent = Intent(context, TaskReminderReceiver::class.java).apply {
            dueAtMillis?.let { putExtra(TaskReminderReceiver.EXTRA_DUE_AT, it) }
            putExtra(TaskReminderReceiver.EXTRA_TASK_ID, taskId)
        }
        return PendingIntent.getBroadcast(
            context,
            taskId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

/** Fires at the exact due time and every repeat interval while the task is open. */
@AndroidEntryPoint
class TaskReminderReceiver : BroadcastReceiver() {
    @Inject
    lateinit var taskDao: TaskDao

    @Inject
    lateinit var reminders: TaskReminderScheduler

    @Inject
    lateinit var sessionStore: SessionStore

    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return
        val expectedDueAt = intent.getLongExtra(EXTRA_DUE_AT, Long.MIN_VALUE)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val task = taskDao.getById(taskId) ?: return@launch
                if (task.deletedAtMillis != null || task.status != TaskStatus.OPEN.wire) {
                    return@launch
                }
                val remindAt = task.reminderAtMillis ?: task.dueAtMillis
                if (remindAt == null || remindAt != expectedDueAt) {
                    return@launch
                }
                TaskNotifications.notifyDue(
                    context = context,
                    taskId = task.id,
                    title = task.title,
                    notes = task.notes,
                    sound = sessionStore.getNotificationSound(),
                    vibration = sessionStore.getNotificationVibration(),
                    quietHoursEnabled = sessionStore.getQuietHoursEnabled(),
                    quietHoursStart = sessionStore.getQuietHoursStart(),
                    quietHoursEnd = sessionStore.getQuietHoursEnd()
                )
                reminders.scheduleFollowUp(task.id, expectedDueAt)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_DUE_AT = "due_at"
    }
}

/** Restores exact alarms after a reboot or an app update. */
@AndroidEntryPoint
class TaskReminderBootReceiver : BroadcastReceiver() {
    @Inject
    lateinit var taskDao: TaskDao

    @Inject
    lateinit var reminders: TaskReminderScheduler

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                taskDao.openWithDueAt().forEach { task ->
                    reminders.refresh(
                        task.id,
                        task.reminderAtMillis ?: task.dueAtMillis,
                        task.status,
                        task.deletedAtMillis
                    )
                }
            } finally {
                pending.finish()
            }
        }
    }
}

@HiltWorker
class TaskReminderWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val taskDao: TaskDao,
    private val reminders: TaskReminderScheduler,
    private val sessionStore: SessionStore
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val taskId = inputData.getString(KEY_TASK_ID) ?: return Result.success()
        val expectedDueAt = inputData.getLong(KEY_DUE_AT, Long.MIN_VALUE)
        val task = taskDao.getById(taskId) ?: return Result.success()
        if (task.deletedAtMillis != null || task.status != TaskStatus.OPEN.wire) {
            return Result.success()
        }
        val remindAt = task.reminderAtMillis ?: task.dueAtMillis
        if (remindAt == null || remindAt != expectedDueAt) {
            return Result.success()
        }
        TaskNotifications.notifyDue(
            context = applicationContext,
            taskId = task.id,
            title = task.title,
            notes = task.notes,
            sound = sessionStore.getNotificationSound(),
            vibration = sessionStore.getNotificationVibration(),
            quietHoursEnabled = sessionStore.getQuietHoursEnabled(),
            quietHoursStart = sessionStore.getQuietHoursStart(),
            quietHoursEnd = sessionStore.getQuietHoursEnd()
        )
        reminders.scheduleFollowUp(task.id, expectedDueAt)
        return Result.success()
    }

    companion object {
        const val KEY_TASK_ID = "task_id"
        const val KEY_DUE_AT = "due_at"
    }
}

object TaskNotifications {
    private const val CHANNEL_ID = "neolist_task_reminders"
    private const val CHANNEL_SOUND_ID = "neolist_task_reminders_sound"
    private const val CHANNEL_VIBRATION_ID = "neolist_task_reminders_vibration"
    private const val CHANNEL_SILENT_ID = "neolist_task_reminders_silent"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        createChannel(
            manager,
            context,
            CHANNEL_ID,
            R.string.notification_channel_tasks,
            R.string.notification_channel_tasks_desc,
            sound = true,
            vibration = true,
            importance = NotificationManager.IMPORTANCE_DEFAULT
        )
        createChannel(
            manager,
            context,
            CHANNEL_SOUND_ID,
            R.string.notification_channel_tasks_sound,
            R.string.notification_channel_tasks_desc,
            sound = true,
            vibration = false,
            importance = NotificationManager.IMPORTANCE_DEFAULT
        )
        createChannel(
            manager,
            context,
            CHANNEL_VIBRATION_ID,
            R.string.notification_channel_tasks_vibration,
            R.string.notification_channel_tasks_desc,
            sound = false,
            vibration = true,
            importance = NotificationManager.IMPORTANCE_DEFAULT
        )
        createChannel(
            manager,
            context,
            CHANNEL_SILENT_ID,
            R.string.notification_channel_tasks_silent,
            R.string.notification_channel_tasks_desc,
            sound = false,
            vibration = false,
            importance = NotificationManager.IMPORTANCE_LOW
        )
    }

    private fun createChannel(
        manager: NotificationManager,
        context: Context,
        id: String,
        nameRes: Int,
        descriptionRes: Int,
        sound: Boolean,
        vibration: Boolean,
        importance: Int
    ) {
        if (manager.getNotificationChannel(id) != null) return
        val channel = NotificationChannel(
            id,
            context.getString(nameRes),
            importance
        ).apply {
            description = context.getString(descriptionRes)
            if (!sound) setSound(null, null)
            enableVibration(vibration)
        }
        manager.createNotificationChannel(channel)
    }

    @SuppressLint("MissingPermission")
    fun notifyDue(
        context: Context,
        taskId: String,
        title: String,
        notes: String,
        sound: Boolean = true,
        vibration: Boolean = true,
        quietHoursEnabled: Boolean = false,
        quietHoursStart: Int = 23,
        quietHoursEnd: Int = 8
    ) {
        ensureChannel(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val body = notes.ifBlank { context.getString(R.string.notification_due_text) }
        val channelId = chooseChannel(
            sound,
            vibration,
            quietHoursEnabled,
            quietHoursStart,
            quietHoursEnd
        )
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)

        val completeIntent = Intent(context, TaskActionReceiver::class.java).apply {
            action = TaskActionReceiver.ACTION_COMPLETE_TASK
            putExtra(TaskActionReceiver.EXTRA_TASK_ID, taskId)
        }
        val completePendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId(taskId) + 1,
            completeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        builder.addAction(
            android.R.drawable.checkbox_on_background,
            context.getString(R.string.notification_action_complete),
            completePendingIntent
        )

        val snoozeIntent = Intent(context, TaskActionReceiver::class.java).apply {
            action = TaskActionReceiver.ACTION_SNOOZE_TASK
            putExtra(TaskActionReceiver.EXTRA_TASK_ID, taskId)
        }
        val snoozePendingIntent = PendingIntent.getBroadcast(
            context,
            notificationId(taskId) + 2,
            snoozeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        builder.addAction(
            android.R.drawable.ic_menu_recent_history,
            context.getString(R.string.notification_action_snooze),
            snoozePendingIntent
        )

        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launch ->
            launch.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            val pendingIntent = PendingIntent.getActivity(
                context,
                notificationId(taskId),
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.setContentIntent(pendingIntent)
        }

        val publicVersion = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(context.getString(R.string.notification_private_title))
            .setContentText(context.getString(R.string.notification_private_text))
            .build()
        builder.setPublicVersion(publicVersion)
        NotificationManagerCompat.from(context).notify(notificationId(taskId), builder.build())
    }

    private fun chooseChannel(
        sound: Boolean,
        vibration: Boolean,
        quietHoursEnabled: Boolean,
        quietHoursStart: Int,
        quietHoursEnd: Int
    ): String {
        if (isQuietNow(quietHoursEnabled, quietHoursStart, quietHoursEnd)) {
            return CHANNEL_SILENT_ID
        }
        return when {
            sound && vibration -> CHANNEL_ID
            sound -> CHANNEL_SOUND_ID
            vibration -> CHANNEL_VIBRATION_ID
            else -> CHANNEL_SILENT_ID
        }
    }

    private fun isQuietNow(enabled: Boolean, start: Int, end: Int): Boolean {
        if (!enabled || start == end) return false
        val hour = java.time.LocalTime.now().hour
        return if (start < end) {
            hour in start until end
        } else {
            hour >= start || hour < end
        }
    }

    fun isActive(context: Context, taskId: String): Boolean =
        NotificationManagerCompat.from(context)
            .activeNotifications
            .any { it.id == notificationId(taskId) }

    fun cancel(context: Context, taskId: String) {
        NotificationManagerCompat.from(context).cancel(notificationId(taskId))
    }

    private fun notificationId(taskId: String): Int = taskId.hashCode()
}

/** First nudge for a task whose due time already passed when it was scheduled. */
private const val IMMEDIATE_REMINDER_MS = 60_000L
