package app.circleselect.core.sam

import app.circleselect.core.ArgbImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OutlineTest {
    private fun image(w: Int, h: Int, f: (Int, Int) -> Boolean) =
        ArgbImage(w, h, IntArray(w * h) { if (f(it % w, it / w)) 0xFF336699.toInt() else 0 })

    @Test
    fun squareTracesToOneLoopRoundItsEdge() {
        val loops = Outline.trace(image(20, 20) { x, y -> x in 5..14 && y in 5..14 })
        assertEquals(1, loops.size)
        val loop = loops[0]
        // A 10 px square traced through pixel-edge midpoints: 8 corner points, about 40 px round.
        assertEquals(8, loop.size / 2)
        val len = Outline.length(loop)
        assertTrue("length $len", len in 36f..42f)
        for (i in loop.indices step 2) {
            assertTrue(loop[i] in 4.5f..14.5f && loop[i + 1] in 4.5f..14.5f)
        }
    }

    @Test
    fun specksAreLeftOutAndHolesKept() {
        val img = image(60, 60) { x, y ->
            val ring = x in 5..54 && y in 5..54 && !(x in 20..39 && y in 20..39)
            ring || (x == 58 && y == 58)
        }
        val loops = Outline.trace(img)
        assertEquals(2, loops.size) // outer edge and the hole; the one-pixel speck is dropped
        assertTrue(Outline.length(loops[0]) > Outline.length(loops[1]))
    }

    @Test
    fun emptyImageHasNoOutline() {
        assertTrue(Outline.trace(image(10, 10) { _, _ -> false }).isEmpty())
    }
}
