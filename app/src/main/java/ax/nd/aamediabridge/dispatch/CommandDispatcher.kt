package ax.nd.aamediabridge.dispatch

import android.media.Rating
import android.media.session.MediaController
import android.os.Bundle

class CommandDispatcher(
    val getController: () -> MediaController?
) {
    fun onPlay() {
        getController()?.transportControls?.play()
    }

    fun onPause() {
        getController()?.transportControls?.pause()
    }

    fun onSkipToNext() {
        getController()?.transportControls?.skipToNext()
    }

    fun onSkipToPrevious() {
        getController()?.transportControls?.skipToPrevious()
    }

    fun onSeekTo(pos: Long) {
        getController()?.transportControls?.seekTo(pos)
    }

    fun onSkipToQueueItem(id: Long) {
        getController()?.transportControls?.skipToQueueItem(id)
    }

    fun onPlayFromSearch(query: String?, extras: Bundle?) {
        getController()?.transportControls?.playFromSearch(query, extras)
    }

    fun onStop() {
        getController()?.transportControls?.stop()
    }

    fun onSetRating(rating: Rating) {
        getController()?.transportControls?.setRating(rating)
    }

    fun onCustomAction(action: String, extras: Bundle?) {
        getController()?.transportControls?.sendCustomAction(action, extras)
    }
}
