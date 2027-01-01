package app.circleselect.core.ocr

import app.circleselect.core.Box

/**
 * One word on screen, in screenshot pixels. [index] is its place in reading order,
 * [line] the index of its line, and [spaceAfter] whether a space follows it in that line.
 */
data class OcrWord(val text: String, val box: Box, val index: Int, val line: Int, val spaceAfter: Boolean = true)

/** One detected line of text. [words] holds indexes into [OcrResult.words]. */
data class OcrLine(val text: String, val box: Box, val score: Float, val words: IntRange)

data class OcrResult(val imageWidth: Int, val imageHeight: Int, val lines: List<OcrLine>, val words: List<OcrWord>) {
    val isEmpty get() = words.isEmpty()

    companion object {
        fun empty(w: Int, h: Int) = OcrResult(w, h, emptyList(), emptyList())
    }
}
