package app.circleselect.core.select

import app.circleselect.core.Box
import app.circleselect.core.ocr.OcrResult
import app.circleselect.core.ocr.OcrWord
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** A run of selected words, by reading-order index, [first] ≤ [last]. */
data class WordRange(val first: Int, val last: Int) {
    init { require(first <= last) }
    operator fun contains(i: Int) = i in first..last

    companion object {
        fun of(a: Int, b: Int) = WordRange(min(a, b), max(a, b))
    }
}

object TextSelection {
    /**
     * The word under ([x], [y]), or the nearest one within [slop] pixels, so a tap that
     * lands between two words or just above a line still picks something.
     */
    fun wordAt(ocr: OcrResult, x: Float, y: Float, slop: Float): OcrWord? {
        var best: OcrWord? = null
        var bestD = Float.MAX_VALUE
        for (w in ocr.words) {
            val d = distance(w.box, x, y)
            if (d < bestD) {
                bestD = d
                best = w
            }
        }
        return best?.takeIf { bestD <= slop }
    }

    /**
     * Words a region covers: at least a third of the word's width, and half its height
     * (or the whole region's height, for a thin highlighter stroke).
     */
    fun wordsIn(ocr: OcrResult, region: Box): WordRange? {
        val hits = ocr.words.filter { w ->
            val i = w.box.intersect(region) ?: return@filter false
            i.width >= w.box.width / 3f && i.height >= min(w.box.height / 2f, region.height) - 0.5f
        }
        if (hits.isEmpty()) return null
        return WordRange(hits.minOf { it.index }, hits.maxOf { it.index })
    }

    /**
     * The text of a selection, ready to paste. Words in a line keep the spaces that
     * were between them. A line that continues the one above (close below it, as in
     * a wrapped paragraph) joins it with a space, or with nothing after a hyphen that
     * splits a word; anything else starts a new line.
     */
    fun text(ocr: OcrResult, range: WordRange): String {
        val sb = StringBuilder()
        var prev: OcrWord? = null
        for (i in range.first..range.last) {
            val w = ocr.words[i]
            val p = prev
            if (p != null) {
                if (p.line == w.line) {
                    if (p.spaceAfter) sb.append(' ')
                } else {
                    val a = ocr.lines[p.line].box
                    val b = ocr.lines[w.line].box
                    when {
                        sameRow(a, b) -> sb.append(' ')
                        continuesParagraph(a, b) -> {
                            if (sb.endsWith("-") && sb.length > 1 && sb[sb.length - 2].isLetter() &&
                                w.text.firstOrNull()?.isLowerCase() == true
                            ) {
                                sb.setLength(sb.length - 1)
                            } else {
                                sb.append(' ')
                            }
                        }
                        else -> sb.append('\n')
                    }
                }
            }
            sb.append(w.text)
            prev = w
        }
        return sb.toString()
    }

    /** Boxes to highlight: one per line, from the first to the last selected word in it. */
    fun highlight(ocr: OcrResult, range: WordRange): List<Box> {
        val out = ArrayList<Box>()
        var cur: Box? = null
        var curLine = -1
        for (i in range.first..range.last) {
            val w = ocr.words[i]
            if (w.line == curLine && cur != null) {
                cur = cur.union(w.box)
            } else {
                cur?.let { out += it }
                cur = w.box
                curLine = w.line
            }
        }
        cur?.let { out += it }
        return out
    }

    private fun sameRow(a: Box, b: Box): Boolean {
        val overlap = min(a.bottom, b.bottom) - max(a.top, b.top)
        return overlap > 0.5f * min(a.height, b.height)
    }

    private fun continuesParagraph(above: Box, below: Box): Boolean {
        val h = max(above.height, below.height)
        val gap = below.top - above.bottom
        val similarSize = abs(above.height - below.height) <= 0.35f * h
        val alignedLeft = abs(above.left - below.left) <= 1.5f * h
        return gap in (-0.3f * h)..(0.8f * h) && similarSize && alignedLeft
    }

    private fun distance(b: Box, x: Float, y: Float): Float {
        val dx = max(max(b.left - x, 0f), x - b.right)
        val dy = max(max(b.top - y, 0f), y - b.bottom)
        return hypot(dx, dy)
    }
}
