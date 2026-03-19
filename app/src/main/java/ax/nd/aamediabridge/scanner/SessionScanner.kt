package ax.nd.aamediabridge.scanner

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import androidx.core.content.getSystemService
import ax.nd.aamediabridge.config.BridgeConfig
import ax.nd.aamediabridge.config.BridgeConfigRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class SessionScanner(
    private val context: Context,
    private val configRepository: BridgeConfigRepository,
    private val nlsComponent: ComponentName,
    private val onSessionsChanged: (List<MediaController>) -> Unit
) {
    private val sessionManager: MediaSessionManager =
        context.getSystemService()!!

    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var currentConfig: BridgeConfig = BridgeConfig()
    private var configJob: Job? = null

    private val sessionsChangedListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            evaluateAndReport(controllers ?: emptyList())
        }

    fun start() {
        configJob = scope.launch {
            configRepository.configFlow.collect { config ->
                currentConfig = config
                refreshSessions()
            }
        }
        try {
            sessionManager.addOnActiveSessionsChangedListener(sessionsChangedListener, nlsComponent)
        } catch (e: SecurityException) {
            // NLS permission not granted yet
        }
    }

    fun stop() {
        try {
            sessionManager.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        } catch (e: Exception) {
            // ignore
        }
        configJob?.cancel()
        scope.cancel()
    }

    private fun refreshSessions() {
        try {
            val controllers = sessionManager.getActiveSessions(nlsComponent)
            evaluateAndReport(controllers)
        } catch (e: SecurityException) {
            // NLS permission not granted
            onSessionsChanged(emptyList())
        }
    }

    private fun evaluateAndReport(controllers: List<MediaController>) {
        val pm = context.packageManager
        val eligible = controllers.filter { controller ->
            BridgeFilter.shouldBridge(controller.packageName, currentConfig, pm)
        }
        onSessionsChanged(eligible)
    }
}
