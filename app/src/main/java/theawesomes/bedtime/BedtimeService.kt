package theawesomes.bedtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The foreground service that keeps Bedtime on while the user is in other apps. It applies
 * every registered effect once at start (after restoring the saved [Levels]) and removes
 * them at stop. It is never restarted by the system (START_NOT_STICKY) and never starts
 * itself: only MainActivity starts it.
 */
class BedtimeService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopBedtime()
            return START_NOT_STICKY
        }
        // Called on every start request (also a repeated open), so the foreground requirement of
        // startForegroundService is met and the notification is posted again if it was refused before.
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )
        if (!runningState.value) {
            Levels.load(this)
            runningState.value = true
            Effects.registered.forEach { it.apply(this) }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        removeEffects()
        super.onDestroy()
    }

    private fun stopBedtime() {
        removeEffects()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun removeEffects() {
        if (!runningState.value) return
        Effects.registered.forEach { it.remove(this) }
        runningState.value = false
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel_name), NotificationManager.IMPORTANCE_LOW)
                .apply { setSound(null, null) },
        )
        // The extra makes a notification tap skip the launcher-open splash (#124).
        val open = Intent(this, MainActivity::class.java)
            .setAction(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            .putExtra(MainActivity.EXTRA_FROM_NOTIFICATION, true)
        val openIntent = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE)
        val stopIntent = PendingIntent.getService(this, 0, stopIntent(this), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.bedtime_is_on))
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.stop), stopIntent)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val ACTION_STOP = "theawesomes.bedtime.action.STOP"
        private const val CHANNEL_ID = "bedtime"
        private const val NOTIFICATION_ID = 1

        private val runningState = MutableStateFlow(false)

        /** True from the start of Bedtime until it is stopped; MainActivity finishes when it turns false. */
        val running: StateFlow<Boolean> = runningState.asStateFlow()

        fun startIntent(context: Context) = Intent(context, BedtimeService::class.java)

        fun stopIntent(context: Context) = startIntent(context).setAction(ACTION_STOP)
    }
}
