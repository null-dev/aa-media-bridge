package ax.nd.aamediabridge.mirror

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.media.session.MediaSession
import android.os.Handler
import android.os.Looper
import ax.nd.aamediabridge.art.AlbumArtLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MetadataMirror(
    val controller: MediaController,
    private val proxySession: MediaSession,
    private val context: Context,
    private val onDestroyed: () -> Unit
) {
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private val handler = Handler(Looper.getMainLooper())

    private val callback = object : MediaController.Callback() {
        override fun onMetadataChanged(metadata: MediaMetadata?) {
            if (metadata != null) {
                mirrorMetadata(metadata)
            } else {
                proxySession.setMetadata(null)
            }
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            proxySession.setPlaybackState(state)
        }

        override fun onQueueChanged(queue: MutableList<MediaSession.QueueItem>?) {
            proxySession.setQueue(queue)
        }

        override fun onSessionDestroyed() {
            detach()
            onDestroyed()
        }
    }

    fun attach() {
        controller.registerCallback(callback, handler)
        // Mirror current state immediately
        controller.metadata?.let { mirrorMetadata(it) }
        proxySession.setPlaybackState(controller.playbackState)
        proxySession.setQueue(controller.queue)
    }

    fun detach() {
        try {
            controller.unregisterCallback(callback)
        } catch (e: Exception) {
            // ignore
        }
        scope.cancel()
    }

    private fun mirrorMetadata(metadata: MediaMetadata) {
        // First set metadata without art so it updates quickly
        val builderNoArt = MediaMetadata.Builder(metadata)
            .putBitmap(MediaMetadata.METADATA_KEY_ART, null)
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, null)
        proxySession.setMetadata(builderNoArt.build())

        // Then load art asynchronously
        scope.launch {
            val art = AlbumArtLoader.load(context, metadata)
            val builder = MediaMetadata.Builder(metadata)
            if (art != null) {
                builder.putBitmap(MediaMetadata.METADATA_KEY_ART, art)
                builder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art)
            }
            proxySession.setMetadata(builder.build())
        }
    }
}
