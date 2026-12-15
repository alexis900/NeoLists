package io.alexis900.neolists.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import io.alexis900.neolists.MainActivity
import io.alexis900.neolists.R
import io.alexis900.neolists.core.auth.SessionStore
import io.alexis900.neolists.core.domain.TaskRepository
import io.alexis900.neolists.core.model.Task
import io.alexis900.neolists.core.model.TaskStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/** Home-screen widget with today's tasks and a one-tap quick add. */
class TaskWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val pending = goAsync()
        scope.launch {
            try {
                appWidgetIds.forEach { id -> updateWidget(context, appWidgetManager, id) }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_QUICK_ADD = "io.alexis900.neolists.extra.QUICK_ADD"

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** Refreshes every placed widget; safe to call from the app lifecycle. */
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(
                ComponentName(context, TaskWidgetProvider::class.java)
            )
            if (ids.isEmpty()) return
            scope.launch {
                ids.forEach { id -> updateWidget(context, manager, id) }
            }
        }

        private suspend fun updateWidget(
            context: Context,
            manager: AppWidgetManager,
            widgetId: Int
        ) {
            val entryPoint = EntryPointAccessors.fromApplication(
                context.applicationContext,
                TaskWidgetEntryPoint::class.java
            )
            val session = entryPoint.sessionStore().getStoredSession()
            val zone = ZoneId.systemDefault()
            val endOfToday = LocalDate.now(zone)
                .plusDays(1)
                .atStartOfDay(zone)
                .toInstant()
                .toEpochMilli()
            val tasks = if (session == null || session.isExpired) {
                emptyList()
            } else {
                entryPoint.taskRepository().observeOpenTasks(null).first()
                    .filter { task: Task ->
                        task.parentTaskId == null &&
                            task.status == TaskStatus.OPEN &&
                            task.dueAtMillis?.let { it < endOfToday } == true
                    }
                    .sortedBy { it.dueAtMillis }
                    .take(4)
            }

            val views = RemoteViews(context.packageName, R.layout.widget_tasks)
            val rows = intArrayOf(
                R.id.widget_task_1,
                R.id.widget_task_2,
                R.id.widget_task_3,
                R.id.widget_task_4
            )
            rows.forEachIndexed { index, row ->
                val task = tasks.getOrNull(index)
                if (task == null) {
                    views.setViewVisibility(row, View.GONE)
                } else {
                    views.setViewVisibility(row, View.VISIBLE)
                    views.setTextViewText(row, "• ${task.title}")
                }
            }
            views.setViewVisibility(
                R.id.widget_empty,
                if (tasks.isEmpty()) View.VISIBLE else View.GONE
            )
            views.setOnClickPendingIntent(R.id.widget_root, openApp(context))
            views.setOnClickPendingIntent(R.id.widget_add, quickAdd(context))
            manager.updateAppWidget(widgetId, views)
        }

        private fun openApp(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            return PendingIntent.getActivity(
                context,
                1,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun quickAdd(context: Context): PendingIntent {
            val intent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(EXTRA_QUICK_ADD, true)
            }
            return PendingIntent.getActivity(
                context,
                2,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface TaskWidgetEntryPoint {
    fun taskRepository(): TaskRepository
    fun sessionStore(): SessionStore
}
