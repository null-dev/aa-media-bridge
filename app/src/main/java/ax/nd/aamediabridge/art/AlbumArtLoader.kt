package ax.nd.aamediabridge.art

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.URL

object AlbumArtLoader {

    private const val MAX_SIZE = 800

    suspend fun load(context: Context, metadata: MediaMetadata): Bitmap? =
        withContext(Dispatchers.IO) {
            // Try embedded bitmap first
            val embedded = metadata.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: metadata.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            if (embedded != null) {
                return@withContext scale(embedded)
            }

            // Try content:// or http/https URI
            val uriStr = metadata.getString(MediaMetadata.METADATA_KEY_ART_URI)
                ?: metadata.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
            if (uriStr != null) {
                val bitmap = loadFromUri(context, uriStr)
                if (bitmap != null) return@withContext scale(bitmap)
            }

            null
        }

    private fun loadFromUri(context: Context, uriStr: String): Bitmap? {
        return try {
            val uri = Uri.parse(uriStr)
            when (uri.scheme) {
                "content" -> {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                }
                "http", "https" -> {
                    val connection = URL(uriStr).openConnection()
                    connection.connectTimeout = 5000
                    connection.readTimeout = 5000
                    connection.getInputStream().use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                }
                else -> null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun scale(bitmap: Bitmap): Bitmap {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= MAX_SIZE && height <= MAX_SIZE) return bitmap

        val ratio = width.toFloat() / height.toFloat()
        val newWidth: Int
        val newHeight: Int
        if (width > height) {
            newWidth = MAX_SIZE
            newHeight = (MAX_SIZE / ratio).toInt()
        } else {
            newHeight = MAX_SIZE
            newWidth = (MAX_SIZE * ratio).toInt()
        }
        return Bitmap.createScaledBitmap(bitmap, newWidth, newHeight, true)
    }
}
