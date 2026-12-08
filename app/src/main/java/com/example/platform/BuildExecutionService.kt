package com.example.platform

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.MinazApplication
import com.example.R

/**
 * Play-compliant ForegroundService (dataSync) keeping active builds and verified toolchain
 * downloads alive across backgrounding, exposing a real Cancel action that terminates
 * the process tree or cancels active transfers.
 */
class BuildExecutionService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CANCEL_ACTIVE -> {
                (application as? MinazApplication)?.container?.buildOrchestrator?.cancelActiveBuild()
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val title = intent?.getStringExtra(EXTRA_TITLE) ?: "MINAZ Build Engine"
                val detail = intent?.getStringExtra(EXTRA_DETAIL) ?: "Operation in progress..."
                val progress = intent?.getIntExtra(EXTRA_PROGRESS, -1) ?: -1
                ensureChannel()
                val notification = buildNotification(title, detail, progress)
                val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                } else {
                    0
                }
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        val container = (application as? MinazApplication)?.container
        if (container != null && !container.buildOrchestrator.isBuildRunning()) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun ensureChannel() {
        val mgr = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val existing = mgr.getNotificationChannel(CHANNEL_ID)
        if (existing == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Build & Toolchain Operations",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows active APK compilation and toolchain download progress"
            }
            mgr.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(title: String, detail: String, progress: Int) =
        NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (progress in 0..100) {
                    setProgress(100, progress, false)
                } else {
                    setProgress(0, 0, true)
                }
            }
            .setContentIntent(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            .addAction(
                R.mipmap.ic_launcher,
                "Cancel",
                PendingIntent.getService(
                    this,
                    1,
                    Intent(this, BuildExecutionService::class.java).apply { action = ACTION_CANCEL_ACTIVE },
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
            )
            .build()

    companion object {
        private const val CHANNEL_ID = "minaz_build_ops"
        private const val NOTIFICATION_ID = 4102
        const val ACTION_START = "com.example.ACTION_START_BUILD_SERVICE"
        const val ACTION_STOP = "com.example.ACTION_STOP_BUILD_SERVICE"
        const val ACTION_CANCEL_ACTIVE = "com.example.ACTION_CANCEL_ACTIVE_BUILD"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_DETAIL = "extra_detail"
        const val EXTRA_PROGRESS = "extra_progress"

        fun start(context: Context, title: String, detail: String, progress: Int = -1) {
            val intent = Intent(context, BuildExecutionService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_DETAIL, detail)
                putExtra(EXTRA_PROGRESS, progress)
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, BuildExecutionService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
