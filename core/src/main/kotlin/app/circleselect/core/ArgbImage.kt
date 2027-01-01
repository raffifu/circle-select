package app.circleselect.core

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** An axis-aligned rectangle in pixels; [right] and [bottom] are exclusive. */
data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2f
    val centerY get() = (top + bottom) / 2f
    val area get() = max(0f, width) * max(0f, height)

    fun contains(x: Float, y: Float) = x >= left && x < right && y >= top && y < bottom

    fun intersects(o: Box) = left < o.right && o.left < right && top < o.bottom && o.top < bottom

    fun intersect(o: Box): Box? {
        val l = max(left, o.left)
        val t = max(top, o.top)
        val r = min(right, o.right)
        val b = min(bottom, o.bottom)
        return if (r > l && b > t) Box(l, t, r, b) else null
    }

    fun union(o: Box) = Box(min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom))

    fun inflate(dx: Float, dy: Float = dx) = Box(left - dx, top - dy, right + dx, bottom + dy)

    fun scale(s: Float) = Box(left * s, top * s, right * s, bottom * s)

    fun offset(dx: Float, dy: Float) = Box(left + dx, top + dy, right + dx, bottom + dy)

    fun clampTo(w: Int, h: Int) = Box(
        left.coerceIn(0f, w.toFloat()), top.coerceIn(0f, h.toFloat()),
        right.coerceIn(0f, w.toFloat()), bottom.coerceIn(0f, h.toFloat()),
    )

    /** Whole-pixel box that covers this one, inside a [w]×[h] image. */
    fun toPixels(w: Int, h: Int): IntBox {
        val l = floor(left).toInt().coerceIn(0, w)
        val t = floor(top).toInt().coerceIn(0, h)
        val r = kotlin.math.ceil(right).toInt().coerceIn(l, w)
        val b = kotlin.math.ceil(bottom).toInt().coerceIn(t, h)
        return IntBox(l, t, r, b)
    }
}

data class IntBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    fun toBox() = Box(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
}

/**
 * A picture as packed ARGB ints (the layout of Android's Bitmap.getPixels), so the
 * engine needs no Android classes.
 */
class ArgbImage(val width: Int, val height: Int, val pixels: IntArray = IntArray(width * height)) {
    init {
        require(width > 0 && height > 0) { "empty image" }
        require(pixels.size == width * height) { "pixel count doesn't match ${width}x$height" }
    }

    operator fun get(x: Int, y: Int) = pixels[y * width + x]

    fun crop(box: IntBox): ArgbImage {
        val out = ArgbImage(box.width, box.height)
        for (y in 0 until box.height) {
            System.arraycopy(pixels, (box.top + y) * width + box.left, out.pixels, y * box.width, box.width)
        }
        return out
    }

    /** Bilinear resize; good enough for the model inputs, which are only downscaled a little. */
    fun resize(newW: Int, newH: Int): ArgbImage {
        if (newW == width && newH == height) return this
        val out = ArgbImage(newW, newH)
        val sx = width.toFloat() / newW
        val sy = height.toFloat() / newH
        for (y in 0 until newH) {
            val fy = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, (height - 1).toFloat())
            val y0 = fy.toInt()
            val y1 = min(y0 + 1, height - 1)
            val wy = fy - y0
            for (x in 0 until newW) {
                val fx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, (width - 1).toFloat())
                val x0 = fx.toInt()
                val x1 = min(x0 + 1, width - 1)
                val wx = fx - x0
                out.pixels[y * newW + x] = mix(
                    mix(pixels[y0 * width + x0], pixels[y0 * width + x1], wx),
                    mix(pixels[y1 * width + x0], pixels[y1 * width + x1], wx),
                    wy,
                )
            }
        }
        return out
    }

    /** Fits inside [maxSide] on the longest side, keeping the aspect ratio; never enlarges. */
    fun fitWithin(maxSide: Int): ArgbImage {
        val longest = max(width, height)
        if (longest <= maxSide) return this
        val s = maxSide.toFloat() / longest
        return resize(max(1, (width * s).roundToInt()), max(1, (height * s).roundToInt()))
    }

    /**
     * True when almost every pixel is near black: what a screenshot of a screen that
     * blocks capture (FLAG_SECURE) looks like.
     */
    fun looksBlank(): Boolean {
        val step = max(1, pixels.size / 20_000)
        var dark = 0
        var n = 0
        var i = 0
        while (i < pixels.size) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            if (r < 8 && g < 8 && b < 8) dark++
            n++
            i += step
        }
        return dark >= n * 0.995
    }

    companion object {
        private fun mix(a: Int, b: Int, t: Float): Int {
            if (t <= 0f) return a
            if (t >= 1f) return b
            fun ch(shift: Int): Int {
                val ca = (a ushr shift) and 0xFF
                val cb = (b ushr shift) and 0xFF
                return (ca + (cb - ca) * t).roundToInt() and 0xFF
            }
            return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
    }
}
