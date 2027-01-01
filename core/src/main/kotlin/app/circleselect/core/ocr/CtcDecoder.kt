package app.circleselect.core.ocr

/**
 * Greedy CTC decoding for the PP-OCR recognizer: the best class at each time step,
 * repeats collapsed, blanks (class 0) dropped. Class i (1-based) is characters[i - 1];
 * the class after the last character is a space.
 */
class CtcDecoder(private val characters: List<String>) {
    /** A decoded character and the time steps it was read at. */
    data class Glyph(val text: String, val firstStep: Int, val lastStep: Int, val prob: Float) {
        val isSpace get() = text.isBlank()
    }

    val classCount get() = characters.size + 2

    fun decode(probs: FloatArray, offset: Int, steps: Int, classes: Int): List<Glyph> {
        val out = ArrayList<Glyph>()
        var prev = 0
        for (t in 0 until steps) {
            val base = offset + t * classes
            var best = 0
            var bestP = probs[base]
            for (c in 1 until classes) {
                val p = probs[base + c]
                if (p > bestP) {
                    bestP = p
                    best = c
                }
            }
            if (best != 0) {
                if (best == prev && out.isNotEmpty()) {
                    val last = out.last()
                    out[out.lastIndex] = last.copy(lastStep = t, prob = maxOf(last.prob, bestP))
                } else {
                    out += Glyph(label(best), t, t, bestP)
                }
            }
            prev = best
        }
        return out
    }

    private fun label(c: Int): String = when {
        c - 1 in characters.indices -> characters[c - 1]
        else -> " "
    }

    companion object {
        /** The recognizer keeps its characters in the model's "character" metadata, one per line. */
        fun fromMetadata(character: String) = CtcDecoder(character.split('\n'))
    }
}

/** True for scripts written without spaces, where every character can be picked alone. */
internal fun isCjk(s: String): Boolean {
    val c = s.codePointAt(0)
    return c in 0x3040..0x30FF || c in 0x3400..0x4DBF || c in 0x4E00..0x9FFF ||
        c in 0xF900..0xFAFF || c in 0xAC00..0xD7AF || c in 0xFF00..0xFFEF
}
