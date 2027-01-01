package app.circleselect.core.ocr

import app.circleselect.core.Box
import kotlin.math.max
import kotlin.math.min

/**
 * Cuts one recognized line into words with their own boxes. The recognizer reports
 * when (which time step) it read each character; each step covers a fixed slice of
 * the line's width, which places every character horizontally.
 */
object WordSplitter {
    data class Piece(val text: String, val box: Box, val spaceAfter: Boolean)

    /**
     * [stepWidth] is how many of the line's own pixels one time step covers; [line]
     * is the line's box in the screenshot.
     */
    fun split(glyphs: List<CtcDecoder.Glyph>, stepWidth: Float, line: Box): List<Piece> {
        val chars = glyphs.filter { !it.isSpace }
        if (chars.isEmpty()) return emptyList()
        val centers = chars.map { line.left + ((it.firstStep + it.lastStep) / 2f + 0.5f) * stepWidth }
        // Half a character either side of the outer centers; the average pitch from
        // the character centers, or the line's height for a single character.
        val pitch = if (centers.size > 1) (centers.last() - centers.first()) / (centers.size - 1) else line.height * 0.6f
        val half = max(pitch / 2f, 2f)

        // Group characters: a space glyph, or any CJK character, ends a word.
        data class Group(val start: Int, var end: Int, var spaceAfter: Boolean = false)
        val groups = ArrayList<Group>()
        var ci = 0
        var current: Group? = null
        for (g in glyphs) {
            if (g.isSpace) {
                current?.spaceAfter = true
                current = null
                continue
            }
            val cjk = isCjk(g.text)
            val cur = current
            if (cur == null || cjk || isCjk(chars[cur.end].text)) {
                val ng = Group(ci, ci)
                groups += ng
                current = ng
            } else {
                cur.end = ci
            }
            ci++
        }
        return groups.mapIndexed { gi, gr ->
            val text = (gr.start..gr.end).joinToString("") { chars[it].text }
            var l = centers[gr.start] - half
            var r = centers[gr.end] + half
            if (gi == 0) l = min(l, line.left)
            if (gi == groups.lastIndex) r = max(r, line.right)
            Piece(text, Box(max(l, line.left), line.top, min(r, line.right), line.bottom), gr.spaceAfter)
        }
    }
}
