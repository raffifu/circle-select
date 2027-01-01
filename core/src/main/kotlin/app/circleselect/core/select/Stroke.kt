package app.circleselect.core.select

import app.circleselect.core.Box
import app.circleselect.core.ocr.OcrResult
import kotlin.math.max

/** What a finished stroke on the screen means. */
sealed interface StrokeResult {
    /** A scribble along text: select these words. */
    data class Text(val range: WordRange) : StrokeResult
    /** A circle (or any loop or scribble) around something: frame it. */
    data class Frame(val box: Box) : StrokeResult
    /** Too small to mean anything. */
    data object Nothing : StrokeResult
}

object Stroke {
    fun bounds(points: List<Pair<Float, Float>>): Box? {
        if (points.isEmpty()) return null
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for ((x, y) in points) {
            if (x < l) l = x
            if (x > r) r = x
            if (y < t) t = y
            if (y > b) b = y
        }
        return Box(l, t, r, b)
    }

    /**
     * A flat stroke (no taller than about two lines of the text it crosses) over text
     * selects that text, as a highlighter would. [textMode] makes every stroke select
     * text. Anything else frames the stroke's bounds, padded a little, for an image.
     */
    fun classify(
        points: List<Pair<Float, Float>>,
        ocr: OcrResult?,
        imageWidth: Int,
        imageHeight: Int,
        minSize: Float,
        textMode: Boolean = false,
    ): StrokeResult {
        val b = bounds(points) ?: return StrokeResult.Nothing
        if (max(b.width, b.height) < minSize) return StrokeResult.Nothing
        if (ocr != null && !ocr.isEmpty) {
            val crossed = TextSelection.wordsIn(ocr, b.inflate(0f, b.height.coerceAtLeast(4f) / 2f))
            if (crossed != null) {
                val lineH = ocr.words.subList(crossed.first, crossed.last + 1).map { it.box.height }.sorted().let { it[it.size / 2] }
                if (textMode || b.height <= 2.2f * lineH) {
                    val exact = TextSelection.wordsIn(ocr, b.inflate(0f, lineH / 2f)) ?: crossed
                    return StrokeResult.Text(exact)
                }
            }
        }
        if (textMode) return StrokeResult.Nothing
        val pad = max(b.width, b.height) * 0.04f
        val frame = b.inflate(pad).clampTo(imageWidth, imageHeight)
        return if (frame.width >= minSize && frame.height >= minSize) StrokeResult.Frame(frame) else StrokeResult.Nothing
    }
}
