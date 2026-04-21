package com.forge.os.domain.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.forge.os.domain.cron.CronExecution
import com.forge.os.domain.cron.CronJob
import dagger.hilt.android.qualifiers.ApplicationContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

private const val CHANNEL_CRON_ID    = "forge_cron"
private const val CHANNEL_CRON_NAME  = "Cron Jobs"
private const val CHANNEL_AGENT_ID   = "forge_agent"
private const val CHANNEL_AGENT_NAME = "Agent Activity"

/**
 * Centralised notification helper.
 *
 * All channels are created lazily via [ensureChannels] which is safe to call
 * many times.  POST_NOTIFICATIONS permission is declared in AndroidManifest;
 * on API 33+ the user is prompted on first launch by the system.
 */
@Singleton
class NotificationHelper @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    init { ensureChannels() }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (manager.getNotificationChannel(CHANNEL_CRON_ID) == null) {
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL_CRON_ID, CHANNEL_CRON_NAME, NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Cron job completion notifications" })
        }
        if (manager.getNotificationChannel(CHANNEL_AGENT_ID) == null) {
            manager.createNotificationChannel(NotificationChannel(
                CHANNEL_AGENT_ID, CHANNEL_AGENT_NAME, NotificationManager.IMPORTANCE_DEFAULT
            ).apply { description = "Long-running agent task updates" })
        }
    }

    fun notifyJobComplete(job: CronJob, execution: CronExecution) {
        try {
            ensureChannels()
            val title = if (execution.success) "✓ ${job.name}" else "✗ ${job.name} failed"
            val text = if (execution.success) {
                execution.output.lineSequence().firstOrNull()?.take(120) ?: "Completed in ${execution.durationMs}ms"
            } else {
                execution.error ?: "Unknown error"
            }
            val notif = NotificationCompat.Builder(context, CHANNEL_CRON_ID)
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(execution.output.take(800)))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
            manager.notify(job.id.hashCode(), notif)
        } catch (e: SecurityException) {
            Timber.w(e, "NotificationHelper: missing POST_NOTIFICATIONS permission")
        } catch (e: Exception) {
            Timber.e(e, "NotificationHelper: notifyJobComplete failed")
        }
    }

    fun notifyAgentMessage(title: String, body: String) {
        try {
            ensureChannels()
            val notif = NotificationCompat.Builder(context, CHANNEL_AGENT_ID)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle(title)
                .setContentText(body.take(120))
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
            manager.notify(System.currentTimeMillis().toInt(), notif)
        } catch (e: SecurityException) {
            Timber.w(e, "NotificationHelper: missing POST_NOTIFICATIONS permission")
        } catch (e: Exception) {
            Timber.e(e, "NotificationHelper: notifyAgentMessage failed")
        }
    }
}
