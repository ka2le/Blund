package dev.kalle.bedtime

data class PlayerBackground(
    val image: String? = null,
    val enabled: Boolean = false,
    val opacity: Float = 0.20f,
    val singleColor: Boolean = false,
    val color: Int = 0xFFE7C755.toInt(),
)

enum class BackgroundView { PLAYER, LIST }

data class ShowBackgrounds(
    val player: PlayerBackground = PlayerBackground(),
    val list: PlayerBackground = PlayerBackground(enabled = true, opacity = 0.16f),
    val sameAsPlayer: Boolean = true,
) {
    fun stored(view: BackgroundView): PlayerBackground = if (view == BackgroundView.PLAYER) player else list

    fun withImage(view: BackgroundView, settings: PlayerBackground): ShowBackgrounds =
        if (view == BackgroundView.PLAYER) copy(player = settings) else copy(list = settings)

    fun forView(view: BackgroundView): PlayerBackground = when {
        view == BackgroundView.PLAYER -> player
        sameAsPlayer -> player.copy(enabled = list.enabled, opacity = player.opacity * 0.8f)
        else -> list
    }
}

/** Map luminance to one RGB color. Black stays black; source hues are discarded. */
fun backgroundColorMatrix(color: Int): FloatArray {
    val luminance = floatArrayOf(0.2126f, 0.7152f, 0.0722f)
    val result = FloatArray(20)
    for (channel in 0..2) {
        val strength = ((color ushr (16 - channel * 8)) and 255) / 255f
        for (source in 0..2) result[channel * 5 + source] = strength * luminance[source]
    }
    result[18] = 1f // Preserve source transparency.
    return result
}
