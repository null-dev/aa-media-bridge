package ax.nd.aamediabridge.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.media.Rating
import android.media.session.MediaSession
import android.os.Bundle
import android.os.IBinder
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.session.MediaSessionCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import androidx.media.MediaBrowserServiceCompat
import ax.nd.aamediabridge.MainActivity
import ax.nd.aamediabridge.R
import ax.nd.aamediabridge.config.BridgeConfigRepository
import ax.nd.aamediabridge.dispatch.CommandDispatcher
import ax.nd.aamediabridge.registry.BridgedSession
import ax.nd.aamediabridge.registry.SessionRegistry
import ax.nd.aamediabridge.scanner.SessionScanner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class BridgeMediaBrowserService : MediaBrowserServiceCompat() {

    companion object {
        private const val CHANNEL_ID = "bridge_channel"
        private const val NOTIFICATION_ID = 1001

        private val _activeSessions = MutableStateFlow<List<BridgedSession>>(emptyList())
        val activeSessions: StateFlow<List<BridgedSession>> = _activeSessions.asStateFlow()

        fun updateActiveSessions(sessions: List<BridgedSession>) {
            _activeSessions.value = sessions
            instance?.updateProxySessionActive()
            instance?.updateForegroundState()
        }

        private var instance: BridgeMediaBrowserService? = null

        fun start(ctx: Context) {
            val intent = Intent(ctx, BridgeMediaBrowserService::class.java)
            ctx.startService(intent)
        }

        fun stop(ctx: Context) {
            val intent = Intent(ctx, BridgeMediaBrowserService::class.java)
            ctx.stopService(intent)
        }
    }

    private lateinit var proxySession: MediaSession
    private lateinit var configRepository: BridgeConfigRepository
    private lateinit var sessionRegistry: SessionRegistry
    private lateinit var sessionScanner: SessionScanner
    private lateinit var commandDispatcher: CommandDispatcher
    private var isCarModeActive = false

    private val carModeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            isCarModeActive = intent.action == UiModeManager.ACTION_ENTER_CAR_MODE
            updateProxySessionActive()
            updateForegroundState()
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this

        createNotificationChannel()

        // Seed car mode state from current system state
        val uiModeManager = getSystemService<UiModeManager>()!!
        isCarModeActive = uiModeManager.currentModeType == Configuration.UI_MODE_TYPE_CAR

        // Listen for car mode changes
        val filter = IntentFilter().apply {
            addAction(UiModeManager.ACTION_ENTER_CAR_MODE)
            addAction(UiModeManager.ACTION_EXIT_CAR_MODE)
        }
        registerReceiver(carModeReceiver, filter)

        // Create proxy MediaSession (inactive until AA connects with active sessions)
        proxySession = MediaSession(this, "AAMediaBridge")
        proxySession.isActive = false

        // Set session token for MediaBrowserServiceCompat
        setSessionToken(MediaSessionCompat.Token.fromToken(proxySession.sessionToken))

        // Set up config and registry
        configRepository = BridgeConfigRepository(this)
        sessionRegistry = SessionRegistry(this, proxySession)
        commandDispatcher = CommandDispatcher { sessionRegistry.primaryController }

        // Set proxy session callback that delegates to dispatcher
        proxySession.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = commandDispatcher.onPlay()
            override fun onPause() = commandDispatcher.onPause()
            override fun onSkipToNext() = commandDispatcher.onSkipToNext()
            override fun onSkipToPrevious() = commandDispatcher.onSkipToPrevious()
            override fun onSeekTo(pos: Long) = commandDispatcher.onSeekTo(pos)
            override fun onSkipToQueueItem(id: Long) = commandDispatcher.onSkipToQueueItem(id)
            override fun onPlayFromSearch(query: String?, extras: Bundle?) =
                commandDispatcher.onPlayFromSearch(query, extras)
            override fun onStop() = commandDispatcher.onStop()
            override fun onSetRating(rating: Rating) = commandDispatcher.onSetRating(rating)
            override fun onCustomAction(action: String, extras: Bundle?) =
                commandDispatcher.onCustomAction(action, extras)
        })

        // Set up session scanner
        val nlsComponent = ComponentName(this, PermissionShimNotificationListenerService::class.java)
        sessionScanner = SessionScanner(
            context = this,
            configRepository = configRepository,
            nlsComponent = nlsComponent,
            onSessionsChanged = { controllers ->
                sessionRegistry.update(controllers)
            }
        )
        sessionScanner.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        updateForegroundState()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? {
        return super.onBind(intent)
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot {
        return BrowserRoot("root", null)
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>
    ) {
        result.sendResult(mutableListOf())
    }

    fun updateProxySessionActive() {
        proxySession.isActive = isCarModeActive && _activeSessions.value.isNotEmpty()
    }

    fun updateForegroundState() {
        if (isCarModeActive && _activeSessions.value.isNotEmpty()) {
            startForeground(NOTIFICATION_ID, buildNotification())
        } else {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    override fun onDestroy() {
        instance = null
        unregisterReceiver(carModeReceiver)
        sessionScanner.stop()
        proxySession.release()
        super.onDestroy()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Bridge Service",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "AA Media Bridge background service"
        }
        val nm = getSystemService<NotificationManager>()!!
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(): android.app.Notification {
        val sessions = _activeSessions.value
        val contentText = if (sessions.isEmpty()) {
            "No active session"
        } else {
            val pm = packageManager
            sessions.joinToString(", ") { session ->
                try {
                    pm.getApplicationLabel(
                        pm.getApplicationInfo(session.packageName, 0)
                    ).toString()
                } catch (e: Exception) {
                    session.packageName
                }
            }
        }

        val activityIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this, 0, activityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.bridge_service_running))
            .setContentText(contentText)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(pendingIntent)
            .build()
    }

}
