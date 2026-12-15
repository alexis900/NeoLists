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
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import io.alexis900.neolists.core.auth.SessionStore
import io.alexis900.neolists.core.database.HabitReminderEntity
import io.alexis900.neolists.core.database.HabitTrackerDao
import io.alexis900.neolists.core.database.decodeDaysOfWeek
import io.alexis900.neolists.core.model.DayBoundary
import io.alexis900.neolists.core.model.GoalScope
import io.alexis900.neolists.core.model.HabitReminderSchedule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.ZonedDateTime
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local, per-device habit reminders. Each habit keeps one exact alarm whose
 * pending intent is rebuilt from the Room row, so a changed time, a disabled
 * switch or a deleted habit never leaves a stale notification behind.
 */
@Singleton
class HabitReminderScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val habitDao: HabitTrackerDao,
    private val sessionStore: SessionStore
) {
    suspend fun refresh(habitId: String) {
        val userId = sessionStore.getStoredSession()?.userId
        val reminder = userId?.let { habitDao.getReminder(habitId, it) }
        if (reminder == null || !reminder.enabled) {
            cancel(habitId)
            return
        }
        schedule(reminder)
    }

    suspend fun rescheduleAll() {
        val userId = sessionStore.getStoredSession()?.userId ?: return
        habitDao.enabledReminders(userId).forEach { schedule(it) }
    }

    fun cancel(habitId: String) {
        context.getSystemService(AlarmManager::class.java)
            ?.cancel(pendingIntent(habitId))
    }

    private fun schedule(reminder: HabitReminderEntity) {
        val alarmManager = context.getSystemService(AlarmManager::class.java) ?: return
        val triggerAt = HabitReminderSchedule.nextTrigger(
            hour = reminder.hour,
            minute = reminder.minute,
            days = decodeDaysOfWeek(reminder.days).toSet(),
            from = ZonedDateTime.now()
        ).toInstant().toEpochMilli()
        val pending = pendingIntent(reminder.habitId)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            !alarmManager.canScheduleExactAlarms()
        ) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        } else {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        }
    }

    private fun pendingIntent(habitId: String): PendingIntent {
        val intent = Intent(context, HabitReminderReceiver::class.java).apply {
            putExtra(HabitReminderReceiver.EXTRA_HABIT_ID, habitId)
        }
        return PendingIntent.getBroadcast(
            context,
            habitId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}

/** Posts the habit reminder and queues the next occurrence. */
@AndroidEntryPoint
class HabitReminderReceiver : BroadcastReceiver() {
    @Inject
    lateinit var habitDao: HabitTrackerDao

    @Inject
    lateinit var scheduler: HabitReminderScheduler

    @Inject
    lateinit var sessionStore: SessionStore

    override fun onReceive(context: Context, intent: Intent) {
        val habitId = intent.getStringExtra(EXTRA_HABIT_ID) ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val userId = sessionStore.getStoredSession()?.userId ?: return@launch
                val reminder = habitDao.getReminder(habitId, userId)
                val habit = habitDao.getHabit(habitId)
                if (reminder == null || !reminder.enabled || habit == null ||
                    habit.deletedAtMillis != null || habit.status != "active"
                ) {
                    return@launch
                }
                val domain = habit.toDomain()
                val today = DayBoundary.today(
                    LocalDateTime.now(),
                    sessionStore.getDayStartHour()
                ).toString()
                // A personal goal only cares about its owner; a shared one about the whole space.
                val progressUser = if (domain.goalScope == GoalScope.INDIVIDUAL) userId else null
                val amountToday = habitDao.amountForDay(habitId, today, progressUser)
                if (HabitReminderPolicy.shouldNotify(domain, amountToday)) {
                    HabitNotifications.notifyHabit(
                        context = context,
                        habitId = habitId,
                        title = habit.name,
                        sound = sessionStore.getNotificationSound(),
                        quietHoursEnabled = sessionStore.getQuietHoursEnabled(),
                        quietHoursStart = sessionStore.getQuietHoursStart(),
                        quietHoursEnd = sessionStore.getQuietHoursEnd()
                    )
                }
                scheduler.refresh(habitId)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_HABIT_ID = "habit_id"
    }
}

/** Restores habit alarms after a reboot or an app update. */
@AndroidEntryPoint
class HabitReminderBootReceiver : BroadcastReceiver() {
    @Inject
    lateinit var scheduler: HabitReminderScheduler

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                scheduler.rescheduleAll()
            } finally {
                pending.finish()
            }
        }
    }
}

object HabitNotifications {
    private const val CHANNEL_ID = "neolist_habit_reminders"
    private const val SILENT_CHANNEL_ID = "neolist_habit_reminders_silent"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        createChannel(
            manager,
            context,
            CHANNEL_ID,
            R.string.notification_channel_habits,
            R.string.notification_channel_habits_desc,
            silent = false,
            NotificationManager.IMPORTANCE_DEFAULT
        )
        createChannel(
            manager,
            context,
            SILENT_CHANNEL_ID,
            R.string.notification_channel_habits_silent,
            R.string.notification_channel_habits_desc,
            silent = true,
            NotificationManager.IMPORTANCE_LOW
        )
    }

    private fun createChannel(
        manager: NotificationManager,
        context: Context,
        id: String,
        nameRes: Int,
        descriptionRes: Int,
        silent: Boolean,
        importance: Int
    ) {
        if (manager.getNotificationChannel(id) != null) return
        val channel = NotificationChannel(id, context.getString(nameRes), importance).apply {
            description = context.getString(descriptionRes)
            if (silent) setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    @SuppressLint("MissingPermission")
    fun notifyHabit(
        context: Context,
        habitId: String,
        title: String,
        sound: Boolean,
        quietHoursEnabled: Boolean,
        quietHoursStart: Int,
        quietHoursEnd: Int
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
        val silent = isQuietNow(quietHoursEnabled, quietHoursStart, quietHoursEnd) || !sound
        val builder = NotificationCompat.Builder(
            context,
            if (silent) SILENT_CHANNEL_ID else CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.notification_habit_text))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)

        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launch ->
            launch.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            val pendingIntent = PendingIntent.getActivity(
                context,
                habitId.hashCode(),
                launch,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.setContentIntent(pendingIntent)
        }
        val publicVersion = NotificationCompat.Builder(
            context,
            if (silent) SILENT_CHANNEL_ID else CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(context.getString(R.string.notification_private_title))
            .setContentText(context.getString(R.string.notification_private_text))
            .build()
        builder.setPublicVersion(publicVersion)
        NotificationManagerCompat.from(context).notify(habitId.hashCode(), builder.build())
    }

    private fun isQuietNow(enabled: Boolean, start: Int, end: Int): Boolean {
        if (!enabled || start == end) return false
        val hour = ZonedDateTime.now().hour
        return if (start < end) hour in start until end else hour >= start || hour < end
    }
}
