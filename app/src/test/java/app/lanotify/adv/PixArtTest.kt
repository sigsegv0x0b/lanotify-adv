package app.lanotify.adv

import app.lanotify.adv.icons.PixArt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PixArtTest {

    private fun rgb(argb: Int) = Triple((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)

    @Test
    fun `box average produces expected color and full alpha`() {
        // 2x2 source: 3 red pixels + 1 blue pixel -> downsampled to 1x1
        val src = intArrayOf(
            (0xFFFF0000).toInt(), (0xFFFF0000).toInt(),
            (0xFFFF0000).toInt(), (0xFF0000FF).toInt(),
        )
        val out = PixArt.downsample(src, 2, 2, target = 1)
        assertEquals(1, out.size)
        assertEquals(0xFF, (out[0] ushr 24) and 0xFF)
        val (r, g, b) = rgb(out[0])
        assertTrue("red channel expected dominant: $r,$g,$b", r > b)
        assertEquals(0, g)
    }

    @Test
    fun `pure black stays black and pure white stays white`() {
        val black = PixArt.downsample(IntArray(16) { 0xFF000000.toInt() }, 4, 4, target = 2)
        assertTrue(black.all { rgb(it) == Triple(0, 0, 0) })
        val white = PixArt.downsample(IntArray(16) { 0xFFFFFFFF.toInt() }, 4, 4, target = 2)
        assertTrue(white.all { it == 0xFFFFFFFF.toInt() })
    }

    @Test
    fun `grey stays neutral after boost`() {
        val out = PixArt.downsample(IntArray(4) { 0xFF808080.toInt() }, 2, 2, target = 2)
        for (p in out) {
            val (r, g, b) = rgb(p)
            assertTrue(kotlin.math.abs(r - g) <= 1 && kotlin.math.abs(g - b) <= 1)
        }
    }

    @Test
    fun `saturation boost makes mixed pixels more colorful`() {
        // purple-ish average: r=180,g=100,b=140
        val src = IntArray(4) { 0xFFB4648C.toInt() }
        val out = PixArt.downsample(src, 2, 2, target = 1)
        val (r, g, b) = rgb(out[0])
        // saturation boost widens channel spread compared to source spread (80)
        val spread = maxOf(r, g, b) - minOf(r, g, b)
        assertTrue("spread should grow: $spread vs 80", spread > 80)
    }

    @Test
    fun `downsample is deterministic and different inputs differ`() {
        val a = IntArray(64) { 0xFF112233.toInt() }
        val b = IntArray(64) { 0xFF332211.toInt() }
        val outA1 = PixArt.downsample(a, 8, 8)
        val outA2 = PixArt.downsample(a, 8, 8)
        val outB = PixArt.downsample(b, 8, 8)
        assertEquals(64, outA1.size)
        assertTrue(outA1.contentEquals(outA2))
        assertNotEquals(outA1.toList(), outB.toList())
    }
}
