package ax.nd.aamediabridge.registry

import android.media.session.MediaSession

data class BridgedSession(
    val packageName: String,
    val token: MediaSession.Token,
    val controller: android.media.session.MediaController,
)
