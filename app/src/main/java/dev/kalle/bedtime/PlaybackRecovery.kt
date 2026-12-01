package dev.kalle.bedtime

import kotlin.math.abs

data class JumpPosition(val showId: String, val uri: String, val positionMs: Long)

/** One short-lived return point, never a persistent listening history. */
class JumpReturn {
    private var position: JumpPosition? = null
    private var expiresAt = 0L

    fun record(before: JumpPosition, after: JumpPosition, now: Long) {
        if (before.showId != after.showId) { clear(); return }
        if (before.uri != after.uri || abs(before.positionMs - after.positionMs) >= 30_000L) {
            position = before
            expiresAt = now + 6_000L
        }
    }

    fun available(showId: String?, uris: Set<String>, now: Long): JumpPosition? {
        val saved = position ?: return null
        if (now >= expiresAt || saved.showId != showId || saved.uri !in uris) { clear(); return null }
        return saved
    }

    fun clear() { position = null; expiresAt = 0 }
}

enum class PlaybackRepair { REFRESH, SELECT_FOLDER, RETRY }
data class PlaybackProblem(val showId: String, val text: String, val repair: PlaybackRepair,
    val fromFolderScan: Boolean = false)

/** A timer-only comparison deliberately ignores audio and override bookkeeping. */
fun shouldRestartSavedTimer(before: SleepSettings, after: SleepSettings): Boolean = before != after
