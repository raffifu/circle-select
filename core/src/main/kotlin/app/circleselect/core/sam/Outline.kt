package app.circleselect.core.sam

import app.circleselect.core.ArgbImage

/**
 * The edge of a cutout as closed loops of points, for the glowing line that traces
 * round the object. Marching squares on the alpha channel, then straight runs are
 * merged so a loop has only its corners.
 */
object Outline {
    /**
     * Loops in [image] pixels, as x,y pairs. Longest first; loops shorter than a tenth
     * of the longest (specks, small holes) are left out, and at most [maxLoops] are kept.
     */
    fun trace(image: ArgbImage, threshold: Int = 128, maxLoops: Int = 4): List<FloatArray> {
        val w = image.width
        val h = image.height
        if (w == 0 || h == 0) return emptyList()
        fun inside(x: Int, y: Int) = x in 0 until w && y in 0 until h && (image.pixels[y * w + x] ushr 24) >= threshold

        // Edge points are kept in doubled coordinates so they stay whole numbers.
        val next = HashMap<Long, LongArray>()
        fun key(x2: Int, y2: Int) = (x2.toLong() shl 32) or (y2.toLong() and 0xffffffffL)
        fun link(a: Long, b: Long) {
            fun add(p: Long, q: Long) {
                val cur = next[p]
                next[p] = if (cur == null) longArrayOf(q) else cur + q
            }
            add(a, b); add(b, a)
        }
        for (y in -1 until h) for (x in -1 until w) {
            val c = (if (inside(x, y)) 1 else 0) or (if (inside(x + 1, y)) 2 else 0) or
                (if (inside(x + 1, y + 1)) 4 else 0) or (if (inside(x, y + 1)) 8 else 0)
            if (c == 0 || c == 15) continue
            val t = key(2 * x + 1, 2 * y)
            val b = key(2 * x + 1, 2 * y + 2)
            val l = key(2 * x, 2 * y + 1)
            val r = key(2 * x + 2, 2 * y + 1)
            when (c) {
                1, 14 -> link(l, t)
                2, 13 -> link(t, r)
                3, 12 -> link(l, r)
                4, 11 -> link(r, b)
                6, 9 -> link(t, b)
                7, 8 -> link(l, b)
                5 -> { link(l, t); link(r, b) }
                10 -> { link(t, r); link(b, l) }
            }
        }

        val loops = ArrayList<FloatArray>()
        val seen = HashSet<Long>()
        for (start in next.keys) {
            if (start in seen) continue
            val pts = ArrayList<Long>()
            var prev = -1L
            var cur = start
            while (cur !in seen) {
                seen += cur
                pts += cur
                val n = next[cur] ?: break
                val go = n.firstOrNull { it != prev && it !in seen } ?: break
                prev = cur
                cur = go
            }
            if (pts.size >= 4) loops += simplify(pts)
        }
        loops.sortByDescending { length(it) }
        val longest = loops.firstOrNull()?.let(::length) ?: return emptyList()
        return loops.filter { length(it) >= longest / 10 }.take(maxLoops)
    }

    /** Drops points that sit on a straight line between their neighbours. */
    private fun simplify(pts: List<Long>): FloatArray {
        fun x(k: Long) = (k shr 32).toInt()
        fun y(k: Long) = k.toInt()
        val out = ArrayList<Float>()
        val n = pts.size
        for (i in 0 until n) {
            val a = pts[(i - 1 + n) % n]
            val b = pts[i]
            val c = pts[(i + 1) % n]
            val cross = (x(b) - x(a)).toLong() * (y(c) - y(b)) - (y(b) - y(a)).toLong() * (x(c) - x(b))
            if (cross != 0L) { out += x(b) / 2f; out += y(b) / 2f }
        }
        return out.toFloatArray()
    }

    /** Length of a closed loop. */
    fun length(loop: FloatArray): Float {
        var sum = 0.0
        val n = loop.size / 2
        for (i in 0 until n) {
            val j = (i + 1) % n
            val dx = loop[2 * j] - loop[2 * i]
            val dy = loop[2 * j + 1] - loop[2 * i + 1]
            sum += kotlin.math.sqrt((dx * dx + dy * dy).toDouble())
        }
        return sum.toFloat()
    }
}
