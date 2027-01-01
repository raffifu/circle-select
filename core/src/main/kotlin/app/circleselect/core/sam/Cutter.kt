package app.circleselect.core.sam

import app.circleselect.core.ArgbImage
import app.circleselect.core.Box
import app.circleselect.core.IntBox
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A cut-out object: [image] has a transparent background; [bounds] is where it sits on the screenshot. */
class Cutout(val image: ArgbImage, val bounds: IntBox)

/**
 * Removes the background around an object with MobileSAM.
 *
 * For a circled frame, only the area around the frame is encoded, at up to SAM's full
 * 1024 px, so small things on a big screen keep their detail. A tap encodes the whole
 * screenshot once and reuses it for every tap.
 */
class Cutter(private val model: SamModel) {
    /** An encoded part of a screenshot, ready for prompts. */
    class Prepared internal constructor(
        val region: IntBox,
        internal val source: ArgbImage,
        internal val embedding: SamEmbedding,
    ) {
        /** Screenshot pixels → encoded pixels. */
        internal val scale: Float get() = embedding.width.toFloat() / region.width
    }

    /** The area to encode for a frame: the frame with a margin around it, inside the screenshot. */
    fun regionFor(frame: Box, width: Int, height: Int): IntBox {
        val margin = max(frame.width, frame.height) * 0.2f
        return frame.inflate(margin).clampTo(width, height).toPixels(width, height)
    }

    fun prepare(screen: ArgbImage, region: IntBox = IntBox(0, 0, screen.width, screen.height)): Prepared {
        val source = if (region.left == 0 && region.top == 0 && region.width == screen.width && region.height == screen.height) screen else screen.crop(region)
        val s = SamModel.SIZE.toFloat() / max(source.width, source.height)
        val encoded = source.resize(max(1, (source.width * s).roundToInt()), max(1, (source.height * s).roundToInt()))
        return Prepared(region, source, model.encode(encoded))
    }

    /** Cuts out the object inside [frame] (screenshot pixels). Null when no single object stands out. */
    fun cutFrame(p: Prepared, frame: Box): Cutout? {
        val s = p.scale
        val local = frame.offset(-p.region.left.toFloat(), -p.region.top.toFloat()).scale(s)
        val logits = model.decode(p.embedding, emptyList(), floatArrayOf(local.left, local.top, local.right, local.bottom))
        val keep = local.inflate(2f).clampTo(logits.width, logits.height)
        return finish(p, logits, keep)
    }

    /** Cuts out the object under a tap at ([x], [y]) in screenshot pixels. */
    fun cutAt(p: Prepared, x: Float, y: Float): Cutout? {
        val s = p.scale
        val logits = model.decode(p.embedding, listOf(SamPoint((x - p.region.left) * s, (y - p.region.top) * s)))
        return finish(p, logits, null)
    }

    private fun finish(p: Prepared, logits: MaskLogits, limit: Box?): Cutout? {
        val inside = MaskOps.binary(logits, limit)
        val cleaned = MaskOps.clean(inside, logits.width, logits.height) ?: return null
        val limitArea = limit?.area ?: (logits.width * logits.height).toFloat()
        val area = cleaned.count { it }
        // Nothing found, or the "object" is the whole frame: no clear object.
        if (area < limitArea * 0.005f || area > limitArea * 0.97f) return null
        val alpha = MaskOps.upscale(logits, cleaned, p.source.width, p.source.height)
        return MaskOps.cut(p.source, alpha, p.region)
    }
}

internal object MaskOps {
    fun binary(m: MaskLogits, limit: Box?): BooleanArray {
        val out = BooleanArray(m.width * m.height)
        val l = limit?.toPixels(m.width, m.height)
        for (y in 0 until m.height) for (x in 0 until m.width) {
            if (l != null && (x < l.left || x >= l.right || y < l.top || y >= l.bottom)) continue
            out[y * m.width + x] = m.logits[y * m.width + x] > 0f
        }
        return out
    }

    /**
     * Keeps the main parts (the largest region and any at least a tenth of its size),
     * drops specks, and fills holes smaller than a twentieth of the object. Null if
     * nothing is left.
     */
    fun clean(mask: BooleanArray, w: Int, h: Int): BooleanArray? {
        val fg = components(mask, w, h, value = true)
        val largest = fg.maxOfOrNull { it.size } ?: return null
        val out = BooleanArray(mask.size)
        val minPart = max(largest / 10, min(16, largest))
        for (c in fg) if (c.size >= minPart) for (i in c) out[i] = true
        val area = out.count { it }
        if (area == 0) return null
        for (c in components(out, w, h, value = false)) {
            if (c.size < area / 20 && c.none { touchesEdge(it, w, h) }) for (i in c) out[i] = true
        }
        return out
    }

    /**
     * Alpha at full resolution: the logits sampled smoothly so edges follow the object,
     * limited to the cleaned mask (grown by a cell) plus its filled holes, then softened
     * by one pixel so the edge isn't jagged.
     */
    fun upscale(m: MaskLogits, keep: BooleanArray, outW: Int, outH: Int): ByteArray {
        val sx = m.width.toFloat() / outW
        val sy = m.height.toFloat() / outH
        val grown = grow(keep, m.width, m.height)
        val hard = BooleanArray(outW * outH)
        for (y in 0 until outH) {
            val fy = ((y + 0.5f) * sy - 0.5f).coerceIn(0f, (m.height - 1).toFloat())
            val y0 = fy.toInt(); val y1 = min(y0 + 1, m.height - 1); val wy = fy - y0
            val ny = ((y + 0.5f) * sy).toInt().coerceIn(0, m.height - 1)
            for (x in 0 until outW) {
                val nx = ((x + 0.5f) * sx).toInt().coerceIn(0, m.width - 1)
                val cell = ny * m.width + nx
                if (!grown[cell]) continue
                val fx = ((x + 0.5f) * sx - 0.5f).coerceIn(0f, (m.width - 1).toFloat())
                val x0 = fx.toInt(); val x1 = min(x0 + 1, m.width - 1); val wx = fx - x0
                val a = m.logits[y0 * m.width + x0] * (1 - wx) + m.logits[y0 * m.width + x1] * wx
                val b = m.logits[y1 * m.width + x0] * (1 - wx) + m.logits[y1 * m.width + x1] * wx
                val v = a * (1 - wy) + b * wy
                // Filled holes count as inside even where the logits say otherwise.
                hard[y * outW + x] = v > 0f || (keep[cell] && m.logits[cell] <= 0f)
            }
        }
        val alpha = ByteArray(outW * outH)
        for (y in 0 until outH) for (x in 0 until outW) {
            var n = 0; var on = 0
            for (dy in -1..1) {
                val yy = y + dy
                if (yy < 0 || yy >= outH) continue
                for (dx in -1..1) {
                    val xx = x + dx
                    if (xx < 0 || xx >= outW) continue
                    n++
                    if (hard[yy * outW + xx]) on++
                }
            }
            alpha[y * outW + x] = (on * 255 / n).toByte()
        }
        return alpha
    }

    fun cut(source: ArgbImage, alpha: ByteArray, region: IntBox): Cutout? {
        var l = source.width; var t = source.height; var r = -1; var b = -1
        for (y in 0 until source.height) for (x in 0 until source.width) {
            if (alpha[y * source.width + x].toInt() and 0xFF >= 8) {
                if (x < l) l = x
                if (x > r) r = x
                if (y < t) t = y
                if (y > b) b = y
            }
        }
        if (r < l || b < t) return null
        val w = r - l + 1
        val h = b - t + 1
        val out = ArgbImage(w, h)
        for (y in 0 until h) for (x in 0 until w) {
            val si = (t + y) * source.width + (l + x)
            val a = alpha[si].toInt() and 0xFF
            out.pixels[y * w + x] = (a shl 24) or (source.pixels[si] and 0xFFFFFF)
        }
        return Cutout(out, IntBox(region.left + l, region.top + t, region.left + r + 1, region.top + b + 1))
    }

    private fun touchesEdge(i: Int, w: Int, h: Int): Boolean {
        val x = i % w
        val y = i / w
        return x == 0 || y == 0 || x == w - 1 || y == h - 1
    }

    private fun grow(m: BooleanArray, w: Int, h: Int): BooleanArray {
        val out = m.copyOf()
        for (y in 0 until h) for (x in 0 until w) {
            if (!m[y * w + x]) continue
            for (dy in -1..1) for (dx in -1..1) {
                val xx = x + dx; val yy = y + dy
                if (xx in 0 until w && yy in 0 until h) out[yy * w + xx] = true
            }
        }
        return out
    }

    /** 4-connected regions of pixels equal to [value]. */
    fun components(m: BooleanArray, w: Int, h: Int, value: Boolean): List<IntArray> {
        val seen = BooleanArray(m.size)
        val stack = IntArray(m.size)
        val out = ArrayList<IntArray>()
        val buf = IntArray(m.size)
        for (s in m.indices) {
            if (m[s] != value || seen[s]) continue
            var sp = 0; var n = 0
            stack[sp++] = s; seen[s] = true
            while (sp > 0) {
                val i = stack[--sp]
                buf[n++] = i
                val x = i % w
                val y = i / w
                if (x > 0 && m[i - 1] == value && !seen[i - 1]) { seen[i - 1] = true; stack[sp++] = i - 1 }
                if (x < w - 1 && m[i + 1] == value && !seen[i + 1]) { seen[i + 1] = true; stack[sp++] = i + 1 }
                if (y > 0 && m[i - w] == value && !seen[i - w]) { seen[i - w] = true; stack[sp++] = i - w }
                if (y < h - 1 && m[i + w] == value && !seen[i + w]) { seen[i + w] = true; stack[sp++] = i + w }
            }
            out += buf.copyOf(n)
        }
        return out
    }
}
