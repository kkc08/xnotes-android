package com.xnotes.platform

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.session.MediaSession
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.xnotes.R

/**
 * Keeps Nitepad's process and network access alive on Android 14+ while the embedded Spotify Web
 * Player runs in the background, and posts a `Notification.MediaStyle` transport notification
 * linked to [mediaSessionToken] so the lock screen, Quick Settings media player, and companion
 * wearables display Now Playing info with Previous, Play/Pause, Next, and Stop controls.
 * Holds a partial CPU wake lock only while Nitepad is backgrounded, released automatically on
 * return to foreground or stop.
 */
class SpotifyPlaybackService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> {
                if (running) syncWakeLock()
                bridge?.onPlay?.invoke()
            }
            ACTION_PAUSE -> {
                if (running) syncWakeLock()
                bridge?.onPause?.invoke()
            }
            ACTION_PLAY_PAUSE -> {
                if (running) syncWakeLock()
                bridge?.onPlayPause?.invoke()
            }
            ACTION_NEXT -> {
                if (running) syncWakeLock()
                bridge?.onNext?.invoke()
            }
            ACTION_PREVIOUS -> {
                if (running) syncWakeLock()
                bridge?.onPrevious?.invoke()
            }
            ACTION_STOP -> {
                val cb = bridge?.onStop
                finish()
                cb?.invoke()
            }
            else -> {
                // Always enter the foreground when launched via startForegroundService so Android
                // 12+ never raises ForegroundServiceDidNotStartInTimeException.
                val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
                val shown = runCatching {
                    ServiceCompat.startForeground(this, NOTIFICATION_ID, build(this, currentState), type)
                }.isSuccess
                if (shown && bridge != null) {
                    running = true
                    instance = this
                    syncWakeLock()
                } else {
                    finish()
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val cb = bridge?.onStop
        finish()
        cb?.invoke()
    }

    override fun onDestroy() {
        running = false
        if (instance === this) instance = null
        releaseWakeLock()
        super.onDestroy()
    }

    private fun finish() {
        running = false
        if (instance === this) instance = null
        releaseWakeLock()
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun syncWakeLock() {
        if (running && inBackground) {
            runCatching {
                val wl = wakeLock ?: getSystemService(PowerManager::class.java)
                    ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG)
                    ?.apply { setReferenceCounted(false) }
                    ?.also { wakeLock = it }
                wl?.acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        } else {
            releaseWakeLock()
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
        }
    }

    data class MediaState(
        val title: String,
        val subtitle: String,
        val playing: Boolean,
        val canPrev: Boolean = true,
        val canNext: Boolean = true,
    )

    class Bridge(
        val onPlay: () -> Unit,
        val onPause: () -> Unit,
        val onPlayPause: () -> Unit,
        val onNext: () -> Unit,
        val onPrevious: () -> Unit,
        val onStop: () -> Unit,
    )

    companion object {
        private const val CHANNEL = "spotify_playback"
        private const val NOTIFICATION_ID = 43
        private const val WAKE_LOCK_TAG = "nitepad:spotify-playback"
        private const val WAKE_LOCK_TIMEOUT_MS = 4L * 60L * 60L * 1000L

        private const val ACTION_START = "com.nitepad.spotify.START"
        private const val ACTION_PLAY = "com.nitepad.spotify.PLAY"
        private const val ACTION_PAUSE = "com.nitepad.spotify.PAUSE"
        private const val ACTION_PLAY_PAUSE = "com.nitepad.spotify.PLAY_PAUSE"
        private const val ACTION_NEXT = "com.nitepad.spotify.NEXT"
        private const val ACTION_PREVIOUS = "com.nitepad.spotify.PREVIOUS"
        private const val ACTION_STOP = "com.nitepad.spotify.STOP"

        @Volatile
        var bridge: Bridge? = null

        @Volatile
        var mediaSessionToken: MediaSession.Token? = null

        @Volatile
        private var running = false

        @Volatile
        private var inBackground = false

        @Volatile
        private var currentState = MediaState(title = "", subtitle = "", playing = false)

        private var instance: SpotifyPlaybackService? = null

        fun start(context: Context, state: MediaState) {
            val app = context.applicationContext
            currentState = state
            if (running) {
                update(app, state)
                return
            }
            ensureChannel(app)
            runCatching {
                ContextCompat.startForegroundService(app, Intent(app, SpotifyPlaybackService::class.java).setAction(ACTION_START))
            }
        }

        fun update(context: Context, state: MediaState) {
            currentState = state
            if (!running) return
            val app = context.applicationContext
            runCatching {
                app.getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, build(app, state))
            }
            if (inBackground) instance?.syncWakeLock()
        }

        fun setInBackground(background: Boolean) {
            inBackground = background
            instance?.syncWakeLock()
        }

        fun stop(context: Context) {
            running = false
            inBackground = false
            val app = context.applicationContext
            runCatching { app.stopService(Intent(app, SpotifyPlaybackService::class.java)) }
        }

        private fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL) != null) return
            val channel = NotificationChannel(
                CHANNEL,
                context.getString(R.string.spotify_notification_channel),
                NotificationManager.IMPORTANCE_LOW,
            )
            channel.setShowBadge(false)
            nm.createNotificationChannel(channel)
        }

        private fun build(context: Context, state: MediaState): Notification {
            val open = context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?.let {
                    PendingIntent.getActivity(
                        context,
                        NOTIFICATION_ID,
                        it,
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                }

            fun action(name: String, iconRes: Int, labelRes: Int): Notification.Action {
                val pi = PendingIntent.getService(
                    context,
                    name.hashCode(),
                    Intent(context, SpotifyPlaybackService::class.java).setAction(name),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                return Notification.Action.Builder(
                    Icon.createWithResource(context, iconRes),
                    context.getString(labelRes),
                    pi,
                ).build()
            }

            val contentTitle = state.title.ifBlank { context.getString(R.string.spotify) }
            val contentText = state.subtitle.ifBlank {
                context.getString(
                    if (state.playing) R.string.spotify_notification_subtitle
                    else R.string.spotify_notification_paused,
                )
            }

            val style = Notification.MediaStyle().apply {
                mediaSessionToken?.let { setMediaSession(it) }
                setShowActionsInCompactView(0, 1, 2)
            }

            val builder = Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification_youtube_music)
                .setContentTitle(contentTitle)
                .setContentText(contentText)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_TRANSPORT)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(open)
                .setStyle(style)
                .addAction(action(ACTION_PREVIOUS, R.drawable.ic_media_previous, R.string.spotify_action_previous))
                .addAction(
                    if (state.playing) {
                        action(ACTION_PAUSE, R.drawable.ic_media_pause, R.string.spotify_action_pause)
                    } else {
                        action(ACTION_PLAY, R.drawable.ic_media_play, R.string.spotify_action_play)
                    },
                )
                .addAction(action(ACTION_NEXT, R.drawable.ic_media_next, R.string.spotify_action_next))
                .addAction(action(ACTION_STOP, R.drawable.ic_media_stop, R.string.recording_stop))

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }
            return builder.build()
        }
    }
}
