package com.wavetv.iptv.dvr

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.wavetv.iptv.WaveTvApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class RecordingAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val recordingId = intent.getLongExtra(RecordingService.EXTRA_RECORDING_ID, -1L)
        if (recordingId <= 0L) return

        val serviceIntent = Intent(context, RecordingService::class.java).apply {
            action = RecordingService.ACTION_START
            putExtra(RecordingService.EXTRA_RECORDING_ID, recordingId)
        }
        try {
            ContextCompat.startForegroundService(context, serviceIntent)
        } catch (e: Exception) {
            // e.g. ForegroundServiceStartNotAllowedException when the alarm was not exact
            val pending = goAsync()
            val reason = e.message ?: e.javaClass.simpleName
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                try {
                    val container = (context.applicationContext as WaveTvApplication).container
                    container.database.recordingDao()
                        .markFailed(recordingId, "Could not start scheduled recording: $reason", System.currentTimeMillis())
                } catch (_: Exception) {
                } finally {
                    pending.finish()
                }
            }
        }
    }
}

/** Re-arms scheduled recording alarms after reboot or app update (alarms do not survive either). */
class RecordingRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED" -> Unit
            else -> return
        }
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val container = (context.applicationContext as WaveTvApplication).container
                container.dvrManager.rescheduleAllAlarms()
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }
    }
}
