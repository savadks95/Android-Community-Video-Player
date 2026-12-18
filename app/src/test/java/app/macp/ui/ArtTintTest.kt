package app.macp.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ArtTintTest {
    private fun channels(c: androidx.compose.ui.graphics.Color) = floatArrayOf(c.red, c.green, c.blue)

    @Test
    fun vividCover_keepsHue_capsSaturation_fixesBrightness() {
        val red = channels(artTint(IntArray(144) { 0xFFFF0000.toInt() }))
        val max = red.max()
        assertEquals(0.36f, max, 0.01f) // fixed dark brightness, whatever the cover's
        assertEquals(0.46f, (max - red.min()) / max, 0.01f) // saturation capped
        assertEquals(max, red[0]) // still red
    }

    @Test
    fun mutedCover_liftsSaturationALittle() {
        // Average of a dull blue-grey: saturation 0.2 becomes 0.25 (under the cap).
        val c = channels(artTint(IntArray(16) { 0xFF8080A0.toInt() }))
        assertEquals(0.25f, (c.max() - c.min()) / c.max(), 0.01f)
        assertTrue(c[2] > c[0])
    }

    @Test
    fun greyOrEmpty_areNeutral() {
        val grey = channels(artTint(IntArray(4) { 0xFF777777.toInt() }))
        assertEquals(grey[0], grey[2], 0.001f)
        assertEquals(AppTheme.HAZE.palette.Backdrop, artTint(IntArray(0)))
    }
}
