package app.circleselect.core

import app.circleselect.core.ocr.CtcDecoder
import app.circleselect.core.ocr.DbPostprocess
import app.circleselect.core.ocr.OcrLine
import app.circleselect.core.ocr.OcrResult
import app.circleselect.core.ocr.OcrWord
import app.circleselect.core.ocr.WordSplitter
import app.circleselect.core.select.Stroke
import app.circleselect.core.select.StrokeResult
import app.circleselect.core.select.TextSelection
import app.circleselect.core.select.WordRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DbPostprocessTest {
    @Test
    fun findsTwoLinesAndGrowsThem() {
        val w = 100; val h = 60
        val prob = FloatArray(w * h)
        fun fill(l: Int, t: Int, r: Int, b: Int) { for (y in t until b) for (x in l until r) prob[y * w + x] = 0.9f }
        fill(10, 10, 60, 16)
        fill(10, 30, 80, 36)
        prob[50 * w + 90] = 0.9f // a speck
        val boxes = DbPostprocess.boxes(prob, w, h).map { it.first }.sortedBy { it.top }
        assertEquals(2, boxes.size)
        assertTrue(boxes[0].left < 10 && boxes[0].right > 60 && boxes[0].top < 10 && boxes[0].bottom > 16)
        assertTrue(boxes[1].width > 70)
    }

    @Test
    fun readingOrderKeepsRowsLeftToRight() {
        val a = Box(200f, 10f, 260f, 30f)
        val b = Box(10f, 12f, 100f, 31f)
        val c = Box(10f, 50f, 100f, 70f)
        assertEquals(listOf(b, a, c), DbPostprocess.readingOrder(listOf(c, a, b)) { it })
    }
}

class CtcDecoderTest {
    private val dec = CtcDecoder(listOf("a", "b", "c"))

    private fun steps(vararg best: Int): FloatArray {
        val c = 5
        val out = FloatArray(best.size * c)
        best.forEachIndexed { t, k -> out[t * c + k] = 0.9f }
        return out
    }

    @Test
    fun collapsesRepeatsAndDropsBlanks() {
        // a a blank a b space c  → "aab c"
        val g = dec.decode(steps(1, 1, 0, 1, 2, 4, 3), 0, 7, 5)
        assertEquals("aab c", g.joinToString("") { it.text })
        assertEquals(0, g[0].firstStep)
        assertEquals(1, g[0].lastStep)
    }
}

class WordSplitterTest {
    @Test
    fun splitsOnSpacesWithBoxesInOrder() {
        val glyphs = listOf(
            CtcDecoder.Glyph("H", 0, 0, 1f), CtcDecoder.Glyph("i", 2, 2, 1f),
            CtcDecoder.Glyph(" ", 4, 4, 1f),
            CtcDecoder.Glyph("y", 6, 6, 1f), CtcDecoder.Glyph("o", 8, 8, 1f), CtcDecoder.Glyph("u", 10, 10, 1f),
        )
        val line = Box(100f, 0f, 210f, 20f)
        val words = WordSplitter.split(glyphs, 10f, line)
        assertEquals(listOf("Hi", "you"), words.map { it.text })
        assertTrue(words[0].spaceAfter)
        assertEquals(100f, words[0].box.left)
        assertEquals(210f, words[1].box.right)
        assertTrue(words[0].box.right <= words[1].box.left)
    }

    @Test
    fun everyCjkCharacterIsItsOwnWord() {
        val glyphs = listOf(CtcDecoder.Glyph("你", 0, 0, 1f), CtcDecoder.Glyph("好", 2, 2, 1f))
        val words = WordSplitter.split(glyphs, 10f, Box(0f, 0f, 40f, 20f))
        assertEquals(listOf("你", "好"), words.map { it.text })
        assertTrue(!words[0].spaceAfter)
    }
}

object Sample {
    /** Three lines: a wrapped paragraph (lines 0 and 1, with a hyphenated word) and a separate line. */
    fun ocr(): OcrResult {
        val lines = listOf(
            Triple("Wheel-thrown in Ban-", Box(20f, 100f, 360f, 124f), listOf("Wheel-thrown", "in", "Ban-")),
            Triple("dung from local clay.", Box(20f, 128f, 330f, 152f), listOf("dung", "from", "local", "clay.")),
            Triple("Add to cart", Box(20f, 300f, 200f, 330f), listOf("Add", "to", "cart")),
        )
        val words = ArrayList<OcrWord>()
        val outLines = ArrayList<OcrLine>()
        lines.forEachIndexed { li, (text, box, ws) ->
            val first = words.size
            val step = box.width / ws.size
            ws.forEachIndexed { i, t ->
                words += OcrWord(t, Box(box.left + i * step, box.top, box.left + (i + 1) * step - 4, box.bottom), words.size, li, i < ws.lastIndex)
            }
            outLines += OcrLine(text, box, 0.9f, first until words.size)
        }
        return OcrResult(400, 800, outLines, words)
    }
}

class TextSelectionTest {
    private val ocr = Sample.ocr()

    @Test
    fun joinsAWrappedParagraphAndMendsTheHyphen() {
        assertEquals("Wheel-thrown in Bandung from local clay.", TextSelection.text(ocr, WordRange(0, 6)))
    }

    @Test
    fun aSeparateLineStartsANewLine() {
        assertEquals("clay.\nAdd to", TextSelection.text(ocr, WordRange(6, 8)))
    }

    @Test
    fun tapPicksTheNearestWordWithinSlop() {
        assertEquals("from", TextSelection.wordAt(ocr, 130f, 140f, 10f)?.text)
        assertNull(TextSelection.wordAt(ocr, 380f, 600f, 10f))
    }

    @Test
    fun highlightIsOneBoxPerLine() {
        assertEquals(2, TextSelection.highlight(ocr, WordRange(1, 4)).size)
    }
}

class StrokeTest {
    private val ocr = Sample.ocr()

    @Test
    fun flatStrokeOverTextSelectsIt() {
        val pts = listOf(25f to 312f, 90f to 316f, 190f to 314f)
        val r = Stroke.classify(pts, ocr, 400, 800, minSize = 24f)
        assertTrue(r is StrokeResult.Text)
        assertEquals(WordRange(7, 9), (r as StrokeResult.Text).range)
    }

    @Test
    fun loopAroundSomethingFramesIt() {
        val pts = listOf(150f to 400f, 300f to 420f, 320f to 600f, 160f to 620f, 140f to 410f)
        val r = Stroke.classify(pts, ocr, 400, 800, minSize = 24f)
        assertTrue(r is StrokeResult.Frame)
        val b = (r as StrokeResult.Frame).box
        assertTrue(b.left < 140f && b.bottom > 620f)
    }

    @Test
    fun tinyStrokeMeansNothing() {
        assertEquals(StrokeResult.Nothing, Stroke.classify(listOf(10f to 10f, 14f to 12f), ocr, 400, 800, 24f))
    }
}

class ImageTest {
    @Test
    fun blankScreenshotIsDetected() {
        assertTrue(ArgbImage(50, 50, IntArray(2500) { 0xFF000000.toInt() }).looksBlank())
        val img = ArgbImage(50, 50, IntArray(2500) { 0xFF000000.toInt() })
        for (i in 0 until 200) img.pixels[i] = 0xFFFFFFFF.toInt()
        assertTrue(!img.looksBlank())
    }

    @Test
    fun resizeKeepsSolidColour() {
        val img = ArgbImage(10, 10, IntArray(100) { 0xFF336699.toInt() }).resize(23, 7)
        assertTrue(img.pixels.all { it == 0xFF336699.toInt() })
        assertNotNull(img)
    }
}
