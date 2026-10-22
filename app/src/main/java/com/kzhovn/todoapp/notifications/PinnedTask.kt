package com.kzhovn.todoapp.notifications

import com.kzhovn.todoapp.data.Labels
import com.kzhovn.todoapp.data.CurrentTask
import com.kzhovn.todoapp.data.countdown
import com.kzhovn.todoapp.focus.FocusActivity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.kzhovn.todoapp.R
import com.kzhovn.todoapp.TodoApp
import com.kzhovn.todoapp.data.Task
import com.kzhovn.todoapp.ui.TaskEditActivity
import com.kzhovn.todoapp.ui.CompleteAskActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

// The "Now" notification: the current task (CurrentTask), with its timer's countdown and any focus
// session, completable from the lock screen. It's shared by every device, and refresh() runs on every
// data change, so the notification follows pins, timers, focus, completions and deletions from anywhere
// (app, widget, sync, web, desktop).
object PinnedTask {
    // High importance: low counts as "silent", which Pixels hide from the lock screen.
    private const val CHANNEL_ID = "doing_pinned"
    private const val NOTIFICATION_ID = 7001
    const val ACTION_UNPIN = "com.kzhovn.todoapp.PINNED_UNPIN"

    private fun repository(context: Context) = (context.applicationContext as TodoApp).repository

    suspend fun pinnedId(context: Context): Long? = repository(context).getPinnedTask()?.id

    suspend fun pin(context: Context, taskId: Long) {
        repository(context).pin(taskId, System.currentTimeMillis())
        refresh(context)
    }

    suspend fun unpin(context: Context) {
        repository(context).unpin()
        refresh(context)
    }

    // Shows whatever is current now (a new title, a pin or timer from another device, after a reboot),
    // or removes the notification when nothing is. A finished focus session still shows, asking what's
    // next, until it's answered somewhere.
    suspend fun refresh(context: Context) {
        val task = repository(context).getPinnedTask()
        val session = repository(context).getFocusSession()
        TaskTimer.follow(context, task)
        val shows = task ?: session
        if (shows == null) {
            manager(context).cancel(NOTIFICATION_ID)
            shown = null
            return
        }
        val focusing = session?.id == shows.id
        // Whether the timer is still running too, so its end (the alarm's refresh) turns the countdown into "time's up".
        val running = shows.timerEndsAt?.let { it > System.currentTimeMillis() }
        val key = listOf(shows.id, shows.title, shows.isComplete, shows.timerEndsAt, shows.timerRemaining, running, focusing)
        if (shown != key) {
            show(context, shows, focusing)
            shown = key
        }
    }

    // What the notification shows, so a refresh with nothing new (most data changes) posts nothing.
    @Volatile
    private var shown: List<Any?>? = null

    private fun manager(context: Context) = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun show(context: Context, task: Task, focusing: Boolean) {
        val manager = manager(context)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            // High importance (shown on the lock screen and as a heads-up), but without sound or
            // vibration: pinning is something you just did, not an alert.
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Doing (pinned task)", NotificationManager.IMPORTANCE_HIGH).apply {
                    lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
            )
        }
        fun action(action: String, requestCode: Int) = PendingIntent.getBroadcast(
            context, requestCode,
            Intent(context, PinnedTaskReceiver::class.java).setAction(action).putExtra(TaskEditActivity.EXTRA_TASK_ID, task.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, TaskEditActivity::class.java).putExtra(TaskEditActivity.EXTRA_TASK_ID, task.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val focus = PendingIntent.getActivity(
            context, 3,
            Intent(context, FocusActivity::class.java).putExtra(FocusActivity.EXTRA_TASK_ID, task.id),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // The session as it is, wherever it is (a finished one asks what's next).
        val session = PendingIntent.getActivity(context, 4, Intent(context, FocusActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_MAX) // pre-Oreo stand-in for channel importance
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setShowWhen(false)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            // Android 16's "promoted ongoing" (Live Update): pinned to the top of the lock screen and
            // a status-bar chip. Set by key since compileSdk predates the constant; older versions
            // ignore it. Needs POST_PROMOTED_NOTIFICATIONS in the manifest.
            .addExtras(android.os.Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })
            // In a focus session, it opens the focus screen (every device is in it).
            .setContentIntent(if (focusing) session else open)
        if (CurrentTask.sessionOver(task, System.currentTimeMillis())) {
            // A focus session whose task is done (or whose timer ran out): every device asks what's next.
            val title = if (task.isComplete) "Done: ${task.title}" else "${Labels.TIMES_UP}: ${task.title}"
            return manager.notify(NOTIFICATION_ID, builder.setContentTitle(title).setContentText(Labels.FOCUS_NEXT_OR_FINISH).build())
        }
        builder.setContentTitle(task.title)
        val label = if (focusing) "Focusing" else "Now"
        val now = System.currentTimeMillis()
        val endsAt = task.timerEndsAt
        val remaining = task.timerRemaining
        val running = endsAt != null && endsAt > now
        when {
            // The system draws the live countdown to the timer's end.
            running -> builder.setContentText(label).setUsesChronometer(true).setChronometerCountDown(true).setWhen(endsAt!!).setShowWhen(true)
            endsAt != null -> builder.setContentText("$label · time's up")
            remaining != null -> builder.setContentText("$label · paused, ${countdown(remaining)} left")
            else -> builder.setContentText(label)
        }
        // Broadcast actions (not activities) run without unlocking, so Complete works on the lock screen.
        // At most three show: with a timer, Pause/Resume takes Focus's place.
        // Asks about open subtasks first, as the app does (CompleteAskActivity).
        val complete = PendingIntent.getActivity(context, 1, CompleteAskActivity.intent(context, task.id), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        builder.addAction(0, "Complete", complete)
        when {
            running -> builder.addAction(0, "Pause", TaskTimer.actionIntent(context, TaskTimer.ACTION_PAUSE, task.id, 5))
            remaining != null -> builder.addAction(0, "Resume", TaskTimer.actionIntent(context, TaskTimer.ACTION_RESUME, task.id, 6))
            !focusing -> builder.addAction(0, Labels.FOCUS, focus)
        }
        // Leaving focus unpins too, so both are this one action.
        builder.addAction(0, if (focusing) Labels.LEAVE_FOCUS else Labels.UNPIN, action(ACTION_UNPIN, 2))
        val notification = builder.build()
        manager.notify(NOTIFICATION_ID, notification)
    }
}

class PinnedTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (intent.action == PinnedTask.ACTION_UNPIN) PinnedTask.unpin(context)
            } finally {
                pending.finish()
            }
        }
    }
}
