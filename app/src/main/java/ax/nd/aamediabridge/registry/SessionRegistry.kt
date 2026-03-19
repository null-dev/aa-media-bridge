package ax.nd.aamediabridge.registry

import android.content.Context
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.media.session.MediaSession
import ax.nd.aamediabridge.mirror.MetadataMirror
import ax.nd.aamediabridge.service.BridgeMediaBrowserService

class SessionRegistry(
    private val context: Context,
    private val proxySession: MediaSession
) {
    private val sessions = mutableMapOf<MediaSession.Token, Pair<BridgedSession, MetadataMirror>>()

    val primaryController: MediaController?
        get() {
            // First look for a PLAYING session
            val playing = sessions.values.firstOrNull { (_, mirror) ->
                val state = mirror.controller.playbackState?.state
                state == PlaybackState.STATE_PLAYING
            }
            if (playing != null) return playing.first.controller
            // Else return first in map
            return sessions.values.firstOrNull()?.first?.controller
        }

    fun update(controllers: List<MediaController>) {
        val newTokens = controllers.map { it.sessionToken }.toSet()
        val currentTokens = sessions.keys.toSet()

        // Remove sessions that are no longer active
        val tokensToRemove = currentTokens - newTokens
        for (token in tokensToRemove) {
            sessions[token]?.second?.detach()
            sessions.remove(token)
        }

        // Add new sessions
        val tokensToAdd = newTokens - currentTokens
        for (controller in controllers) {
            if (controller.sessionToken in tokensToAdd) {
                val bridgedSession = BridgedSession(
                    packageName = controller.packageName,
                    token = controller.sessionToken,
                    controller = controller
                )
                val mirror = MetadataMirror(
                    controller = controller,
                    proxySession = proxySession,
                    context = context,
                    onDestroyed = { onSessionDestroyed(controller.sessionToken) }
                )
                mirror.attach()
                sessions[controller.sessionToken] = Pair(bridgedSession, mirror)
            }
        }

        publishActiveSessions()
    }

    private fun onSessionDestroyed(token: MediaSession.Token) {
        sessions[token]?.second?.detach()
        sessions.remove(token)
        publishActiveSessions()
    }

    private fun publishActiveSessions() {
        val list = sessions.values.map { it.first }
        BridgeMediaBrowserService.updateActiveSessions(list)
    }
}
