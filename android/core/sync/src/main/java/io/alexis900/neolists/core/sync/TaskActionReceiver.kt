package io.alexis900.neolists.core.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import io.alexis900.neolists.core.database.TaskDao
import io.alexis900.neolists.core.domain.TaskRepository
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Handles the actions attached to a task reminder notification. */
@AndroidEntryPoint
class TaskActionReceiver : BroadcastReceiver() {
    @Inject
    lateinit var taskRepository: TaskRepository

    @Inject
    lateinit var taskDao: TaskDao

    @Inject
    lateinit var reminders: TaskReminderScheduler

    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (intent.action) {
                    ACTION_COMPLETE_TASK -> {
                        // Completing also cancels the notification and its repeat chain.
                        taskRepository.toggleTaskCompleted(taskId)
                    }
                    ACTION_SNOOZE_TASK -> {
                        val task = taskDao.getById(taskId) ?: return@launch
                        TaskNotifications.cancel(context, taskId)
                        reminders.snooze(task.id, task.dueAtMillis, SNOOZE_MINUTES)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_COMPLETE_TASK = "io.alexis900.neolists.action.COMPLETE_TASK"
        const val ACTION_SNOOZE_TASK = "io.alexis900.neolists.action.SNOOZE_TASK"
        const val EXTRA_TASK_ID = "task_id"
        private const val SNOOZE_MINUTES = 60L
    }
}
