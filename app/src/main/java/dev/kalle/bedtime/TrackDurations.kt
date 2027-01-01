package dev.kalle.bedtime

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Read only the selected timer's upcoming files, away from playback and the UI thread. */
internal class TrackDurations {
    private val known = mutableMapOf<String, Long>()
    var revision = 0L
        private set

    fun get(uri: String): Long? = known[uri]
    fun remember(uri: String, durationMs: Long) {
        if (durationMs > 0 && known[uri] != durationMs) {
            known[uri] = durationMs
            revision++
        }
    }

    suspend fun read(context: Context, track: Track): Long? {
        known[track.uri]?.let { return it }
        val duration = withContext(Dispatchers.IO) {
            runCatching {
                val reader = MediaMetadataRetriever()
                try {
                    reader.setDataSource(context, Uri.parse(track.uri))
                    reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                } finally { reader.release() }
            }.getOrNull()?.takeIf { it > 0 }
        }
        if (duration != null) remember(track.uri, duration)
        return duration
    }
}
