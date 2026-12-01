package dev.kalle.bedtime

import org.junit.Assert.*
import org.junit.Test

class PlayerBackgroundTest {
    @Test fun sharedListUsesThePlayerImageAndStyleAtEightyPercent() {
        val player = PlayerBackground(image = "player.png", enabled = true, opacity = 0.50f,
            singleColor = true, color = 0xFF49B1E8.toInt())
        val settings = ShowBackgrounds(player = player)
        assertEquals(player.copy(opacity = 0.40f), settings.forView(BackgroundView.LIST))
        assertEquals(player, settings.forView(BackgroundView.PLAYER))
        assertEquals(0.20f, settings.copy(player = player.copy(opacity = 0.25f)).forView(BackgroundView.LIST).opacity, 0.0001f)
    }

    @Test fun theTwoEnableCheckboxesAreIndependentEvenWhenSharing() {
        val settings = ShowBackgrounds(player = PlayerBackground(image = "player.png", enabled = false))
        assertFalse(settings.forView(BackgroundView.PLAYER).enabled)
        assertTrue(settings.forView(BackgroundView.LIST).enabled)
        val reversed = settings.copy(player = settings.player.copy(enabled = true), list = settings.list.copy(enabled = false))
        assertTrue(reversed.forView(BackgroundView.PLAYER).enabled)
        assertFalse(reversed.forView(BackgroundView.LIST).enabled)
    }

    @Test fun independentListUsesItsOwnImageAndAppearance() {
        val list = PlayerBackground(image = "list.png", enabled = true, opacity = 0.73f, singleColor = true, color = 0xFF123456.toInt())
        val settings = ShowBackgrounds(player = PlayerBackground(image = "player.png"), list = list, sameAsPlayer = false)
        assertEquals(list, settings.forView(BackgroundView.LIST))
        assertEquals("player.png", settings.forView(BackgroundView.PLAYER).image)
    }

    @Test fun sharingDoesNotDiscardTheSecondImageOrItsSettings() {
        val settings = ShowBackgrounds(player = PlayerBackground(image = "player.png", opacity = 0.50f),
            list = PlayerBackground(image = "list.png", opacity = 0.31f), sameAsPlayer = false)
        val shared = settings.copy(sameAsPlayer = true)
        assertEquals("player.png", shared.forView(BackgroundView.LIST).image)
        assertEquals(settings, shared.copy(sameAsPlayer = false))
    }

    private fun recolor(color: Int, red: Float, green: Float, blue: Float, alpha: Float = 255f): FloatArray {
        val matrix = backgroundColorMatrix(color)
        val input = floatArrayOf(red, green, blue, alpha)
        return FloatArray(4) { row -> (0..3).sumOf { (matrix[row * 5 + it] * input[it]).toDouble() }.toFloat() + matrix[row * 5 + 4] }
    }

    @Test fun allSourceHuesBecomeTheSelectedYellow() {
        for (source in listOf(floatArrayOf(255f, 0f, 0f), floatArrayOf(0f, 255f, 0f), floatArrayOf(0f, 0f, 255f))) {
            val result = recolor(0xFFFFFF00.toInt(), source[0], source[1], source[2])
            assertTrue(result[0] > 0f)
            assertEquals(result[0], result[1], 0.001f)
            assertEquals(0f, result[2], 0.001f)
        }
    }

    @Test fun blackStaysBlackAndWhiteBecomesTheExactColor() {
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 255f), recolor(0xFF49B1E8.toInt(), 0f, 0f, 0f), 0.001f)
        assertArrayEquals(floatArrayOf(73f, 177f, 232f, 255f), recolor(0xFF49B1E8.toInt(), 255f, 255f, 255f), 0.001f)
    }

    @Test fun brightnessAndTransparencyArePreserved() {
        assertArrayEquals(floatArrayOf(128f, 128f, 128f, 64f), recolor(0xFFFFFFFF.toInt(), 128f, 128f, 128f, 64f), 0.001f)
        val full = recolor(0xFF49B1E8.toInt(), 200f, 140f, 80f)
        val half = recolor(0xFF49B1E8.toInt(), 100f, 70f, 40f)
        for (channel in 0..2) assertEquals(full[channel] / 2f, half[channel], 0.001f)
    }
}
