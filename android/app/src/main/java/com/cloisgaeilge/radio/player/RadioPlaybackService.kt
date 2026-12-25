package com.cloisgaeilge.radio.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import com.cloisgaeilge.radio.MainActivity
import com.cloisgaeilge.radio.R

/**
 * Lightweight process-local bridge between [com.cloisgaeilge.radio.ui.RadioViewModel] and
 * [RadioPlaybackService] so background audio survives Android 14/15 background restrictions
 * with system media notification, lock-screen, and Bluetooth/headset playback controls.
 */
object RadioPlaybackBridge {
    @Volatile
    var onPlay: (() -> Unit)? = null

    @Volatile
    var onPause: (() -> Unit)? = null

    @Volatile
    var onStop: (() -> Unit)? = null

    @Volatile
    var isActive: Boolean = false
        private set

    @Volatile
    var isPlaying: Boolean = false
        private set

    @Volatile
    var stationTitle: String = "RTÉ Raidió na Gaeltachta"
        private set

    @Volatile
    var subtitleLine: String = "Live Irish Radio · Clois Gaeilge"
        private set

    @Volatile
    internal var runningService: RadioPlaybackService? = null

    @Volatile
    private var startRequested: Boolean = false

    private var lastSyncedActive: Boolean = false
    private var lastSyncedPlaying: Boolean = false
    private var lastSyncedSubtitle: String = ""

    internal fun onServiceDestroyed(service: RadioPlaybackService) {
        if (runningService === service) {
            runningService = null
        }
        startRequested = false
        lastSyncedActive = false
    }

    fun refreshNotificationIfActive() {
        val currentService = runningService
        if (isActive && currentService != null && !currentService.isStopping) {
            currentService.postNotificationUpdate()
        }
    }

    fun syncService(
        context: Context,
        active: Boolean,
        playing: Boolean,
        station: String = "RTÉ Raidió na Gaeltachta",
        subtitle: String? = null,
    ) {
        val cleanSubtitle = subtitle?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (playing) "Playing live · Subtitles active in app" else "Paused"
        val changed = active != lastSyncedActive ||
            playing != lastSyncedPlaying ||
            cleanSubtitle != lastSyncedSubtitle ||
            station != stationTitle
        isActive = active
        isPlaying = playing
        stationTitle = station
        subtitleLine = cleanSubtitle

        if (!changed) return
        lastSyncedActive = active
        lastSyncedPlaying = playing
        lastSyncedSubtitle = cleanSubtitle

        val appContext = context.applicationContext
        val currentService = runningService
        if (active) {
            if (currentService != null && !currentService.isStopping) {
                // Already foregrounded: update session/notification directly in-process without
                // issuing another startForegroundService() IPC call.
                currentService.postNotificationUpdate()
            } else if (!startRequested) {
                startRequested = true
                val intent = Intent(appContext, RadioPlaybackService::class.java).apply {
                    action = RadioPlaybackService.ACTION_SYNC
                }
                runCatching {
                    ContextCompat.startForegroundService(appContext, intent)
                }.onFailure {
                    startRequested = false
                    lastSyncedActive = false
                }
            }
        } else {
            if (currentService != null && !currentService.isStopping) {
                startRequested = false
                currentService.requestStop()
            } else if (!startRequested) {
                runCatching {
                    appContext.stopService(Intent(appContext, RadioPlaybackService::class.java))
                }
            }
            // If startRequested && currentService == null, onStartCommand() will satisfy
            // startForeground() first and immediately stopForegroundAndSelf() because isActive == false.
        }
    }
}

class RadioPlaybackService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaSession: MediaSession? = null
    private var isForegroundStarted = false

    @Volatile
    internal var isStopping: Boolean = false
        private set

    override fun onCreate() {
        super.onCreate()
        isStopping = false
        RadioPlaybackBridge.runningService = this
        ensureNotificationChannel()
        mediaSession = MediaSession(this, "CloisGaeilgeRadioSession").apply {
            setCallback(
                object : MediaSession.Callback() {
                    override fun onPlay() {
                        mainHandler.post { RadioPlaybackBridge.onPlay?.invoke() }
                    }

                    override fun onPause() {
                        mainHandler.post { RadioPlaybackBridge.onPause?.invoke() }
                    }

                    override fun onStop() {
                        mainHandler.post { RadioPlaybackBridge.onStop?.invoke() }
                        stopForegroundAndSelf()
                    }
                }
            )
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        isStopping = false
        // Android 14/15 requires EVERY startForegroundService() call to be matched with an
        // unconditional startForeground() inside onStartCommand(), even if we immediately stop.
        val notification = buildNotificationAndUpdateSession()
        if (!promoteToForeground(notification)) {
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        // If the process/ViewModel callbacks are gone, never remain alive as a zombie FGS.
        if (RadioPlaybackBridge.onPlay == null && RadioPlaybackBridge.onStop == null) {
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_TOGGLE_PLAY_PAUSE -> {
                val currentlyPlaying = RadioPlaybackBridge.isPlaying
                mainHandler.post {
                    if (currentlyPlaying) {
                        RadioPlaybackBridge.onPause?.invoke()
                    } else {
                        RadioPlaybackBridge.onPlay?.invoke()
                    }
                }
            }
            ACTION_STOP -> {
                mainHandler.post { RadioPlaybackBridge.onStop?.invoke() }
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
        }

        if (!RadioPlaybackBridge.isActive) {
            stopForegroundAndSelf()
            return START_NOT_STICKY
        }

        return START_NOT_STICKY
    }

    internal fun postNotificationUpdate() {
        mainHandler.post {
            if (isStopping || !RadioPlaybackBridge.isActive) {
                stopForegroundAndSelf()
                return@post
            }
            if (!isForegroundStarted) return@post
            val notification = buildNotificationAndUpdateSession()
            val nm = getSystemService(NotificationManager::class.java)
            runCatching { nm?.notify(NOTIFICATION_ID, notification) }
        }
    }

    internal fun requestStop() {
        isStopping = true
        mainHandler.post {
            stopForegroundAndSelf()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!RadioPlaybackBridge.isPlaying) {
            mainHandler.post { RadioPlaybackBridge.onStop?.invoke() }
            stopForegroundAndSelf()
        }
    }

    override fun onDestroy() {
        isStopping = true
        RadioPlaybackBridge.onServiceDestroyed(this)
        isForegroundStarted = false
        mediaSession?.run {
            isActive = false
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun promoteToForeground(notification: Notification): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isForegroundStarted = true
            true
        }.getOrElse {
            isForegroundStarted = false
            false
        }
    }

    private fun stopForegroundAndSelf() {
        isStopping = true
        runCatching {
            mediaSession?.setPlaybackState(
                PlaybackState.Builder()
                    .setState(
                        PlaybackState.STATE_STOPPED,
                        PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                        0f,
                    )
                    .build()
            )
        }
        if (isForegroundStarted) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            isForegroundStarted = false
        }
        stopSelf()
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notif_channel_desc)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotificationAndUpdateSession(): Notification {
        val playing = RadioPlaybackBridge.isPlaying
        val title = RadioPlaybackBridge.stationTitle
        val subtitle = RadioPlaybackBridge.subtitleLine

        mediaSession?.let { session ->
            val metadata = MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, getString(R.string.app_brand_title))
                .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, subtitle)
                .build()
            session.setMetadata(metadata)

            val actions = PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_STOP
            val state = PlaybackState.Builder()
                .setActions(actions)
                .setState(
                    if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN,
                    if (playing) 1.0f else 0.0f,
                )
                .build()
            session.setPlaybackState(state)
        }

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            REQ_CONTENT,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val toggleIntent = Intent(this, RadioPlaybackService::class.java).apply {
            action = ACTION_TOGGLE_PLAY_PAUSE
        }
        val togglePending = PendingIntent.getService(
            this,
            REQ_TOGGLE,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = Intent(this, RadioPlaybackService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            REQ_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val toggleIconRes = if (playing) {
            android.R.drawable.ic_media_pause
        } else {
            android.R.drawable.ic_media_play
        }
        val toggleLabel = if (playing) getString(R.string.notif_action_pause) else getString(R.string.notif_action_play)
        val toggleAction = Notification.Action.Builder(
            Icon.createWithResource(this, toggleIconRes),
            toggleLabel,
            togglePending,
        ).build()

        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(this, R.drawable.ic_media_stop),
            getString(R.string.notif_action_stop),
            stopPending,
        ).build()

        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_clois)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(contentPending)
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(toggleAction)
            .addAction(stopAction)

        mediaSession?.sessionToken?.let { token ->
            builder.setStyle(
                Notification.MediaStyle()
                    .setMediaSession(token)
                    .setShowActionsInCompactView(0, 1)
            )
        }

        return builder.build()
    }

    companion object {
        const val ACTION_SYNC = "com.cloisgaeilge.radio.action.SYNC_PLAYBACK"
        const val ACTION_TOGGLE_PLAY_PAUSE = "com.cloisgaeilge.radio.action.TOGGLE_PLAY_PAUSE"
        const val ACTION_STOP = "com.cloisgaeilge.radio.action.STOP_PLAYBACK"
        private const val CHANNEL_ID = "clois_radio_playback"
        private const val NOTIFICATION_ID = 1001
        private const val REQ_CONTENT = 1
        private const val REQ_TOGGLE = 2
        private const val REQ_STOP = 3
    }
}
