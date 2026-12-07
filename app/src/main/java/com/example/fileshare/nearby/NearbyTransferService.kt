package com.example.fileshare.nearby

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.fileshare.MainActivity
import com.example.fileshare.R

/**
 * Keeps the process alive (with a low-priority notification) while this phone is
 * discoverable or transferring files, so a large transfer survives the screen turning off.
 */
class NearbyTransferService : Service() {

    companion object {
        private const val NOTIFICATION_ID = 1002
        private const val CHANNEL_ID = "fileshare_nearby"

        const val ACTION_START = "com.example.fileshare.nearby.action.START"
        const val ACTION_STOP = "com.example.fileshare.nearby.action.STOP"

        fun start(context: Context) {
            val intent = Intent(context, NearbyTransferService::class.java)
                .setAction(ACTION_START)
            ContextCompat.startForegroundService(context.applicationContext, intent)
        }

        /**
         * Starts the service when the platform allows it. NFC callbacks and other
         * background entry points cannot start a foreground service on Android 12+, and
         * an exception there would abort the transfer handshake, so it is swallowed.
         */
        fun startIfPermitted(context: Context) {
            runCatching { start(context) }
                .onFailure { Log.w("NearbyTransfer", "Foreground service not allowed now", it) }
        }

        fun stop(context: Context) {
            val intent = Intent(context, NearbyTransferService::class.java)
                .setAction(ACTION_STOP)
            try {
                context.applicationContext.startService(intent)
            } catch (_: Exception) {
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(true)
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification())
        return START_NOT_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Phone sharing",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shown while this phone is visible or transferring nearby"
            }
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Phone sharing is active")
            .setContentText("FileShare can receive and send files nearby")
            .setSmallIcon(R.drawable.ic_stat_fileshare)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
