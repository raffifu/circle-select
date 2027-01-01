package app.circleselect.core.sam

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import app.circleselect.core.ArgbImage
import java.nio.FloatBuffer
import kotlin.math.max

/** The image embedding for one picture, and that picture's size (longest side ≤ 1024). */
class SamEmbedding internal constructor(
    internal val data: FloatArray,
    internal val shape: LongArray,
    val width: Int,
    val height: Int,
)

/** A mask as logits (> 0 means inside) over a [width]×[height] grid. */
class MaskLogits(val width: Int, val height: Int, val logits: FloatArray, val score: Float)

/** A point prompt; [inside] false marks a point that should be left out. */
data class SamPoint(val x: Float, val y: Float, val inside: Boolean = true)

/**
 * MobileSAM through ONNX Runtime. [encode] is the slow step and runs once per picture;
 * [decode] is fast and runs for every prompt (a box, taps, or both).
 *
 * The encoder may take HWC 0..255 floats (preprocessing inside the graph) or NCHW
 * 1×3×1024×1024 (normalized and padded here); both exports are in use. The decoder is
 * the standard Segment Anything ONNX export.
 */
class SamModel(
    encoderPath: String,
    decoderPath: String,
    threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(threads)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    }
    private val encoder: OrtSession = env.createSession(encoderPath, options)
    private val decoder: OrtSession = try {
        env.createSession(decoderPath, options)
    } catch (e: Exception) {
        encoder.close(); throw e
    }

    fun encode(image: ArgbImage): SamEmbedding {
        require(max(image.width, image.height) <= SIZE) { "fit the picture within $SIZE first" }
        val (name, info) = encoder.inputInfo.entries.first().let { it.key to it.value.info as TensorInfo }
        val hwc = info.shape.size == 3
        val data = if (hwc) hwc(image) else nchw(image)
        val shape = if (hwc) longArrayOf(image.height.toLong(), image.width.toLong(), 3) else longArrayOf(1, 3, SIZE.toLong(), SIZE.toLong())
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(data), shape).use { t ->
            encoder.run(mapOf(name to t)).use { r ->
                val out = r.get(0) as OnnxTensor
                val fb = out.floatBuffer
                SamEmbedding(FloatArray(fb.remaining()).also { fb.get(it) }, out.info.shape, image.width, image.height)
            }
        }
    }

    /**
     * [box] is x0, y0, x1, y1 in the encoded picture's pixels, like [points]. With a
     * box the single-mask output is used, as Segment Anything suggests for boxes;
     * otherwise the best of the three multimask candidates by predicted quality.
     */
    fun decode(e: SamEmbedding, points: List<SamPoint>, box: FloatArray? = null): MaskLogits {
        require(points.isNotEmpty() || box != null) { "a point or a box is needed" }
        val toInput = SIZE.toFloat() / max(e.width, e.height)
        val n = points.size + if (box != null) 2 else 1
        val coords = FloatArray(n * 2)
        val labels = FloatArray(n)
        points.forEachIndexed { i, p ->
            coords[i * 2] = p.x * toInput
            coords[i * 2 + 1] = p.y * toInput
            labels[i] = if (p.inside) 1f else 0f
        }
        if (box != null) {
            val i = points.size
            for (k in 0 until 4) coords[i * 2 + k] = box[k] * toInput
            labels[i] = 2f
            labels[i + 1] = 3f
        } else {
            labels[n - 1] = -1f // padding point when there is no box
        }
        val names = decoder.inputInfo.keys
        val tensors = LinkedHashMap<String, OnnxTensor>()
        try {
            tensors["image_embeddings"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(e.data), e.shape)
            tensors["point_coords"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(coords), longArrayOf(1, n.toLong(), 2))
            tensors["point_labels"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(labels), longArrayOf(1, n.toLong()))
            if ("mask_input" in names) tensors["mask_input"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(FloatArray(256 * 256)), longArrayOf(1, 1, 256, 256))
            if ("has_mask_input" in names) tensors["has_mask_input"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(0f)), longArrayOf(1))
            if ("orig_im_size" in names) tensors["orig_im_size"] = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(e.height.toFloat(), e.width.toFloat())), longArrayOf(2))
            return decoder.run(tensors).use { r ->
                val masks = (r.get("masks").orElse(null) ?: r.get(0)) as OnnxTensor
                val ious = (r.get("iou_predictions").orElse(null) ?: r.get(1)) as OnnxTensor
                val shape = masks.info.shape // [1, K, H, W]
                val k = shape[1].toInt()
                val mh = shape[2].toInt()
                val mw = shape[3].toInt()
                val iouBuf = ious.floatBuffer
                val scores = FloatArray(iouBuf.remaining()).also { iouBuf.get(it) }
                val pick = pickMask(scores, k, single = box != null)
                val all = masks.floatBuffer
                val plane = mw * mh
                val logits = FloatArray(plane)
                // Through java.nio.Buffer: FloatBuffer.position(int) returning FloatBuffer is missing on older Android.
                (all as java.nio.Buffer).position(pick * plane)
                all.get(logits)
                MaskLogits(mw, mh, logits, scores.getOrElse(pick) { 0f })
            }
        } finally {
            tensors.values.forEach { it.close() }
        }
    }

    override fun close() {
        decoder.close()
        encoder.close()
        options.close()
    }

    companion object {
        const val SIZE = 1024
        private val MEAN = floatArrayOf(123.675f, 116.28f, 103.53f)
        private val STD = floatArrayOf(58.395f, 57.12f, 57.375f)

        /** With 4 outputs, index 0 is the single-mask answer and 1..3 the multimask candidates. */
        internal fun pickMask(scores: FloatArray, k: Int, single: Boolean): Int {
            if (single && k == 4) return 0
            val range = if (k == 4) 1 until 4 else 0 until k
            return range.maxByOrNull { scores.getOrElse(it) { Float.NEGATIVE_INFINITY } } ?: 0
        }

        internal fun hwc(img: ArgbImage): FloatArray {
            val out = FloatArray(img.width * img.height * 3)
            for (i in img.pixels.indices) {
                val p = img.pixels[i]
                out[i * 3] = ((p shr 16) and 0xFF).toFloat()
                out[i * 3 + 1] = ((p shr 8) and 0xFF).toFloat()
                out[i * 3 + 2] = (p and 0xFF).toFloat()
            }
            return out
        }

        /** NCHW RGB, normalized, picture at the top left, zeros after it. */
        internal fun nchw(img: ArgbImage): FloatArray {
            val plane = SIZE * SIZE
            val out = FloatArray(3 * plane)
            for (y in 0 until img.height) for (x in 0 until img.width) {
                val p = img.pixels[y * img.width + x]
                val o = y * SIZE + x
                out[o] = (((p shr 16) and 0xFF) - MEAN[0]) / STD[0]
                out[plane + o] = (((p shr 8) and 0xFF) - MEAN[1]) / STD[1]
                out[2 * plane + o] = ((p and 0xFF) - MEAN[2]) / STD[2]
            }
            return out
        }
    }
}
