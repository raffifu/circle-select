package app.circleselect.core.ocr

import app.circleselect.core.Box
import kotlin.math.max
import kotlin.math.min

/**
 * Turns the text detector's probability map into text boxes, as PaddleOCR's DB
 * post-processing does, with axis-aligned boxes since screen text is horizontal:
 * threshold, a 2×2 dilation, connected regions, a mean-probability score per box, and
 * "unclip", which grows each box back out by area × ratio / perimeter.
 */
object DbPostprocess {
    data class Params(
        val threshold: Float = 0.3f,
        val boxThreshold: Float = 0.5f,
        val unclipRatio: Float = 1.6f,
        val minSize: Float = 3f,
        val maxCandidates: Int = 1000,
    )

    /** [prob] is row-major [height]×[width]; boxes come back in the map's pixels. */
    fun boxes(prob: FloatArray, width: Int, height: Int, params: Params = Params()): List<Pair<Box, Float>> {
        require(prob.size == width * height)
        val bin = BooleanArray(prob.size)
        // Threshold then dilate with a 2×2 kernel (a pixel is on if it or its
        // left, upper or upper-left neighbour is over the threshold).
        for (y in 0 until height) {
            for (x in 0 until width) {
                val i = y * width + x
                bin[i] = prob[i] > params.threshold ||
                    (x > 0 && prob[i - 1] > params.threshold) ||
                    (y > 0 && prob[i - width] > params.threshold) ||
                    (x > 0 && y > 0 && prob[i - width - 1] > params.threshold)
            }
        }
        val seen = BooleanArray(prob.size)
        val stack = IntArray(prob.size)
        val out = ArrayList<Pair<Box, Float>>()
        for (start in bin.indices) {
            if (!bin[start] || seen[start]) continue
            if (out.size >= params.maxCandidates) break
            var sp = 0
            stack[sp++] = start
            seen[start] = true
            var minX = width; var minY = height; var maxX = -1; var maxY = -1
            var count = 0
            while (sp > 0) {
                val i = stack[--sp]
                val x = i % width
                val y = i / width
                count++
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= height) continue
                    for (dx in -1..1) {
                        val nx = x + dx
                        if (nx < 0 || nx >= width) continue
                        val j = ny * width + nx
                        if (bin[j] && !seen[j]) {
                            seen[j] = true
                            stack[sp++] = j
                        }
                    }
                }
            }
            val w = (maxX - minX + 1).toFloat()
            val h = (maxY - minY + 1).toFloat()
            if (min(w, h) < params.minSize || count < 4) continue
            var sum = 0.0
            for (y in minY..maxY) for (x in minX..maxX) sum += prob[y * width + x]
            val score = (sum / (w * h)).toFloat()
            if (score < params.boxThreshold) continue
            val d = w * h * params.unclipRatio / (2f * (w + h))
            val box = Box(minX - d, minY - d, maxX + 1 + d, maxY + 1 + d).clampTo(width, height)
            if (min(box.width, box.height) < params.minSize + 2) continue
            out += box to score
        }
        return out
    }

    /**
     * Reading order: lines whose vertical extents mostly overlap share a row, rows go
     * top to bottom, and lines in a row go left to right.
     */
    fun <T> readingOrder(items: List<T>, box: (T) -> Box): List<T> {
        val sorted = items.sortedBy { box(it).top }
        val rows = ArrayList<MutableList<T>>()
        for (item in sorted) {
            val b = box(item)
            val row = rows.lastOrNull()?.takeIf { r ->
                val rb = box(r.first())
                val overlap = min(rb.bottom, b.bottom) - max(rb.top, b.top)
                overlap > 0.5f * min(rb.height, b.height)
            }
            if (row != null) row += item else rows += mutableListOf(item)
        }
        return rows.flatMap { r -> r.sortedBy { box(it).left } }
    }
}
