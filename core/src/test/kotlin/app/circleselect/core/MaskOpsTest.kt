package app.circleselect.core.sam

import app.circleselect.core.ArgbImage
import app.circleselect.core.IntBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MaskOpsTest {
    private val w = 40
    private val h = 40

    private fun mask(f: (Int, Int) -> Boolean) = BooleanArray(w * h) { f(it % w, it / w) }

    @Test
    fun cleanDropsSpecksAndFillsSmallHoles() {
        val m = mask { x, y -> (x in 5..30 && y in 5..30 && !(x == 15 && y == 15)) || (x == 37 && y == 37) }
        val c = MaskOps.clean(m, w, h)!!
        assertTrue(c[15 * w + 15]) // hole filled
        assertTrue(!c[37 * w + 37]) // speck gone
    }

    @Test
    fun cleanOfNothingIsNull() {
        assertNull(MaskOps.clean(BooleanArray(w * h), w, h))
    }

    @Test
    fun cutCropsToTheObjectAndKeepsColour() {
        val src = ArgbImage(w, h, IntArray(w * h) { 0xFF123456.toInt() })
        val alpha = ByteArray(w * h) { i -> if (i % w in 10..19 && i / w in 20..29) 255.toByte() else 0 }
        val cut = MaskOps.cut(src, alpha, IntBox(100, 200, 140, 240))!!
        assertEquals(IntBox(110, 220, 120, 230), cut.bounds)
        assertEquals(0xFF123456.toInt(), cut.image.pixels[0])
    }

    @Test
    fun upscaleFollowsTheLogits() {
        val logits = FloatArray(16) { i -> if (i % 4 in 1..2 && i / 4 in 1..2) 5f else -5f }
        val m = MaskLogits(4, 4, logits, 1f)
        val keep = MaskOps.clean(MaskOps.binary(m, null), 4, 4)!!
        val a = MaskOps.upscale(m, keep, 40, 40)
        assertEquals(255, a[20 * 40 + 20].toInt() and 0xFF)
        assertEquals(0, a[2 * 40 + 2].toInt() and 0xFF)
    }

    @Test
    fun boxPromptUsesSingleMaskOutput() {
        assertEquals(0, SamModel.pickMask(floatArrayOf(0.1f, 0.9f, 0.5f, 0.2f), 4, single = true))
        assertEquals(1, SamModel.pickMask(floatArrayOf(0.1f, 0.9f, 0.5f, 0.2f), 4, single = false))
    }
}
