package com.example.assistant

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.example.JarvisApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Executes due scheduled voice/AI automations when woken by AlarmManager.
 */
class ScheduledAutomationReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ScheduledAutomationEngine.ACTION_RUN_SCHEDULED_TASK) return
        val taskId = intent.getLongExtra(ScheduledAutomationEngine.EXTRA_TASK_ID, -1L)
        if (taskId <= 0L) return

        val app = context.applicationContext as? JarvisApplication ?: return
        val pendingResult = goAsync()
        val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = runCatching {
            pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "JarvisAI::ScheduledTaskWake")?.apply {
                setReferenceCounted(false)
                acquire(120_000L)
            }
        }.getOrNull()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeoutOrNull(95_000L) {
                    app.commandCoordinator.executeScheduledAutomationById(taskId)
                }
            } finally {
                runCatching {
                    if (wakeLock?.isHeld == true) wakeLock.release()
                }
                pendingResult.finish()
            }
        }
    }
}
