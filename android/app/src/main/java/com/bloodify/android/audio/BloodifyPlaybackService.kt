package com.bloodify.android.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.bloodify.android.MainActivity
import com.bloodify.android.R

/**
 * Foreground MediaPlayback service that keeps Bloodify's AAudio + Blood EQ stream alive
 * when the screen locks or the user switches apps, with lock-screen playback controls.
 */
class BloodifyPlaybackService : Service() {

    companion object {
        private const val CHANNEL_ID = "bloodify_playback"
        private const val NOTIF_ID = 7001

        const val ACTION_UPDATE = "com.bloodify.android.ACTION_UPDATE"
        const val ACTION_TOGGLE = "com.bloodify.android.ACTION_TOGGLE"
        const val ACTION_NEXT = "com.bloodify.android.ACTION_NEXT"
        const val ACTION_PREV = "com.bloodify.android.ACTION_PREV"
        const val ACTION_STOP = "com.bloodify.android.ACTION_STOP"

        @Volatile var onToggle: (() -> Unit)? = null
        @Volatile var onNext: (() -> Unit)? = null
        @Volatile var onPrev: (() -> Unit)? = null
        @Volatile var currentTitle: String = "Bloodify"
        @Volatile var currentArtist: String = ""
        @Volatile var currentPlaying: Boolean = false
        @Volatile var currentArt: Bitmap? = null

        fun syncNotification(context: Context, title: String, artist: String, playing: Boolean, art: Bitmap? = currentArt) {
            currentTitle = title
            currentArtist = artist
            currentPlaying = playing
            currentArt = art
            val intent = Intent(context, BloodifyPlaybackService::class.java).setAction(ACTION_UPDATE)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {}
        }

        fun stopService(context: Context) {
            try {
                context.stopService(Intent(context, BloodifyPlaybackService::class.java))
            } catch (_: Exception) {}
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> onToggle?.invoke()
            ACTION_NEXT -> onNext?.invoke()
            ACTION_PREV -> onPrev?.invoke()
            ACTION_STOP -> {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        val notif = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIF_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (_: Exception) {}
        return START_STICKY
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Bloodify Playback",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Active audio playback and transport controls"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun actionIntent(action: String, reqCode: Int): PendingIntent {
        val i = Intent(this, BloodifyPlaybackService::class.java).setAction(action)
        return PendingIntent.getService(
            this, reqCode, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val playIcon = if (currentPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
        val playLabel = if (currentPlaying) "Pause" else "Play"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(currentTitle.ifBlank { "Bloodify" })
            .setContentText(currentArtist.ifBlank { "Blood Audio Engine" })
            .setLargeIcon(currentArt)
            .setContentIntent(openIntent)
            .setOngoing(currentPlaying)
            .setSilent(true)
            .setColor(0xFFE0122F.toInt())
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_media_previous, "Previous", actionIntent(ACTION_PREV, 1))
            .addAction(playIcon, playLabel, actionIntent(ACTION_TOGGLE, 2))
            .addAction(android.R.drawable.ic_media_next, "Next", actionIntent(ACTION_NEXT, 3))
            .build()
    }
}
