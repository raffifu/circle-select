package app.circleselect.core.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import app.circleselect.core.ArgbImage
import app.circleselect.core.Box
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * On-device text recognition with PP-OCRv4 through ONNX Runtime: the detector finds
 * text lines on the whole screenshot, the recognizer reads each line, and every line
 * is cut into words with boxes for selection. Nothing leaves the phone.
 */
class OcrEngine(
    detPath: String,
    recPath: String,
    threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(1, 4),
    private val params: DbPostprocess.Params = DbPostprocess.Params(),
) : AutoCloseable {
    private val env = OrtEnvironment.getEnvironment()
    private val options = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(threads)
        setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
    }
    private val det: OrtSession = env.createSession(detPath, options)
    private val rec: OrtSession = try {
        env.createSession(recPath, options)
    } catch (e: Exception) {
        det.close(); throw e
    }
    private val decoder: CtcDecoder = run {
        val chars = rec.metadata.customMetadata["character"]
            ?: throw IllegalStateException("the recognizer has no character list")
        CtcDecoder.fromMetadata(chars)
    }

    /** Lines found by the detector, in screenshot pixels, before they are read. */
    fun detect(image: ArgbImage): List<Box> {
        val scale = min(1f, MAX_DET_SIDE.toFloat() / max(image.width, image.height))
        val w = roundTo32(image.width * scale)
        val h = roundTo32(image.height * scale)
        val input = image.resize(w, h)
        val data = toBgrNormalized(input)
        val probs = OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(1, 3, h.toLong(), w.toLong())).use { t ->
            det.run(mapOf(det.inputNames.first() to t)).use { r ->
                val out = r.get(0) as OnnxTensor
                val fb = out.floatBuffer
                FloatArray(fb.remaining()).also { fb.get(it) }
            }
        }
        val sx = image.width.toFloat() / w
        val sy = image.height.toFloat() / h
        return DbPostprocess.boxes(probs, w, h, params).map { (b, _) ->
            Box(b.left * sx, b.top * sy, b.right * sx, b.bottom * sy).clampTo(image.width, image.height)
        }
    }

    fun recognize(image: ArgbImage): OcrResult {
        val boxes = DbPostprocess.readingOrder(detect(image)) { it }
        data class Read(val box: Box, val glyphs: List<CtcDecoder.Glyph>, val stepWidth: Float, val score: Float)

        val crops = boxes.map { it.toPixels(image.width, image.height) }
            .filter { it.width >= 2 && it.height >= 2 }
        val ratios = crops.map { it.width.toFloat() / it.height }
        val order = ratios.indices.sortedBy { ratios[it] }
        val reads = arrayOfNulls<Read>(crops.size)
        for (batchStart in order.indices step BATCH) {
            val batch = order.subList(batchStart, min(order.size, batchStart + BATCH))
            val maxRatio = max(MIN_REC_W.toFloat() / REC_H, batch.maxOf { ratios[it] })
            val padW = (REC_H * maxRatio).toInt()
            val plane = REC_H * padW
            val data = FloatArray(batch.size * 3 * plane)
            val resizedW = IntArray(batch.size)
            batch.forEachIndexed { bi, ci ->
                val c = crops[ci]
                val rw = min(padW, ceil(REC_H * ratios[ci]).toInt().coerceAtLeast(1))
                resizedW[bi] = rw
                val img = image.crop(c).resize(rw, REC_H)
                writeBgrNormalized(img, data, bi * 3 * plane, padW)
            }
            OnnxTensor.createTensor(env, FloatBuffer.wrap(data), longArrayOf(batch.size.toLong(), 3, REC_H.toLong(), padW.toLong())).use { t ->
                rec.run(mapOf(rec.inputNames.first() to t)).use { r ->
                    val out = r.get(0) as OnnxTensor
                    val shape = out.info.shape // [N, T, C]
                    val steps = shape[1].toInt()
                    val classes = shape[2].toInt()
                    val fb = out.floatBuffer
                    val all = FloatArray(fb.remaining()).also { fb.get(it) }
                    batch.forEachIndexed { bi, ci ->
                        val glyphs = decoder.decode(all, bi * steps * classes, steps, classes)
                        val chars = glyphs.filter { !it.isSpace }
                        val score = if (chars.isEmpty()) 0f else chars.map { it.prob }.average().toFloat()
                        // One step covers padW / steps resized pixels; back in screenshot pixels.
                        val step = padW.toFloat() / steps * (crops[ci].width.toFloat() / resizedW[bi])
                        reads[ci] = Read(crops[ci].toBox(), glyphs, step, score)
                    }
                }
            }
        }

        val lines = ArrayList<OcrLine>()
        val words = ArrayList<OcrWord>()
        for (read in reads) {
            if (read == null || read.score < MIN_SCORE) continue
            val pieces = WordSplitter.split(read.glyphs, read.stepWidth, read.box)
            if (pieces.isEmpty()) continue
            val first = words.size
            pieces.forEach { p ->
                words += OcrWord(p.text, p.box, words.size, lines.size, p.spaceAfter)
            }
            val text = pieces.joinToString("") { it.text + if (it.spaceAfter) " " else "" }.trimEnd()
            lines += OcrLine(text, read.box, read.score, first until words.size)
        }
        return OcrResult(image.width, image.height, lines, words)
    }

    override fun close() {
        rec.close()
        det.close()
        options.close()
    }

    companion object {
        const val MAX_DET_SIDE = 1920
        const val REC_H = 48
        const val MIN_REC_W = 320
        const val BATCH = 6
        const val MIN_SCORE = 0.5f

        private fun roundTo32(v: Float) = max(32, (v / 32f).roundToInt() * 32)

        /** NCHW, BGR channel order (the models were trained on OpenCV images), scaled to -1..1. */
        internal fun toBgrNormalized(img: ArgbImage): FloatArray {
            val out = FloatArray(3 * img.width * img.height)
            writeBgrNormalized(img, out, 0, img.width)
            return out
        }

        /** Writes [img] into a 3×[REC_H or img.height]×[rowWidth] plane at [offset]; the rest stays 0 (padding). */
        internal fun writeBgrNormalized(img: ArgbImage, out: FloatArray, offset: Int, rowWidth: Int) {
            val plane = img.height * rowWidth
            for (y in 0 until img.height) {
                for (x in 0 until img.width) {
                    val p = img.pixels[y * img.width + x]
                    val o = offset + y * rowWidth + x
                    out[o] = ((p and 0xFF) / 127.5f) - 1f
                    out[o + plane] = (((p shr 8) and 0xFF) / 127.5f) - 1f
                    out[o + 2 * plane] = (((p shr 16) and 0xFF) / 127.5f) - 1f
                }
            }
        }
    }
}
