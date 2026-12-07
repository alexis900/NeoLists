package io.alexis900.neolists.core.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import io.alexis900.neolists.core.domain.TaskRepository
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Handles the "Complete" action attached to a task reminder notification. */
@AndroidEntryPoint
class TaskActionReceiver : BroadcastReceiver() {
    @Inject
    lateinit var taskRepository: TaskRepository

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_COMPLETE_TASK) return
        val taskId = intent.getStringExtra(EXTRA_TASK_ID) ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                // Completing the task also cancels the notification and its repeat chain.
                taskRepository.toggleTaskCompleted(taskId)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_COMPLETE_TASK = "io.alexis900.neolists.action.COMPLETE_TASK"
        const val EXTRA_TASK_ID = "task_id"
    }
}
