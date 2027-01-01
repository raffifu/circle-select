package app.circleselect.core

import app.circleselect.core.models.ModelDownloader
import app.circleselect.core.models.ModelPack
import app.circleselect.core.models.ModelPacks
import app.circleselect.core.ocr.OcrEngine
import app.circleselect.core.sam.Cutter
import app.circleselect.core.sam.SamModel
import app.circleselect.core.select.TextSelection
import app.circleselect.core.select.WordRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File

/**
 * Runs the real models. Set MODELS_DIR to a folder: missing models are downloaded
 * there first (size and SHA-256 checked). With REQUIRE_MODELS=1 (CI) a failed
 * download fails the test; otherwise the test is skipped.
 */
class RealModelsTest {
    private fun packDir(pack: ModelPack): File? {
        val path = System.getProperty("models.dir").orEmpty()
        assumeTrue("MODELS_DIR not set", path.isNotEmpty())
        val root = File(path)
        val result = runCatching { ModelDownloader.download(pack, root) }
        if (result.isFailure) {
            if (System.getenv("REQUIRE_MODELS") == "1") throw result.exceptionOrNull()!!
            assumeTrue("couldn't download ${pack.id}: ${result.exceptionOrNull()}", false)
        }
        return root
    }

    private fun toArgb(img: BufferedImage) = ArgbImage(img.width, img.height, img.getRGB(0, 0, img.width, img.height, null, 0, img.width))

    /** A phone-sized screenshot with a product page's text on it. */
    private fun screen(): ArgbImage {
        val img = BufferedImage(1080, 1400, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = Color.WHITE
        g.fillRect(0, 0, img.width, img.height)
        g.color = Color(0xEF, 0xE7, 0xDC)
        g.fillRect(0, 0, 1080, 500)
        g.color = Color(30, 27, 32)
        g.font = Font(Font.SANS_SERIF, Font.BOLD, 60)
        g.drawString("Speckled stoneware mug", 54, 620)
        g.font = Font(Font.SANS_SERIF, Font.PLAIN, 42)
        g.drawString("Holds 350 ml and is safe for the", 54, 740)
        g.drawString("microwave and dishwasher.", 54, 800)
        g.drawString("Add to cart", 54, 1200)
        g.dispose()
        return toArgb(img)
    }

    @Test
    fun readsTextOnAScreenshot() {
        val root = packDir(ModelPacks.TEXT) ?: return
        val p = ModelPacks.TEXT
        OcrEngine(p.file(root, "det.onnx").path, p.file(root, "rec.onnx").path).use { ocr ->
            val t0 = System.nanoTime()
            val result = ocr.recognize(screen())
            println("OCR took ${(System.nanoTime() - t0) / 1_000_000} ms")
            result.lines.forEach { println("line '${it.text}' ${it.box} score ${it.score}") }
            val all = result.words.joinToString(" ") { it.text }.lowercase()
            for (w in listOf("speckled", "stoneware", "mug", "holds", "350", "microwave", "dishwasher", "cart")) {
                assertTrue("missing '$w' in: $all", w in all)
            }
            val holds = result.words.first { it.text.equals("Holds", ignoreCase = true) }
            val dish = result.words.first { it.text.lowercase().startsWith("dishwasher") }
            val text = TextSelection.text(result, WordRange(holds.index, dish.index))
            println("selection: '$text'")
            assertTrue(text, text.lowercase().startsWith("holds 350 ml and is safe for the microwave"))
            assertTrue("paragraph should be one line: $text", '\n' !in text)
            // Word boxes are ordered and inside their line.
            val line = result.lines[holds.line]
            val ws = result.words.subList(line.words.first, line.words.last + 1)
            assertTrue(ws.zipWithNext().all { (a, b) -> a.box.left < b.box.left })
        }
    }

    @Test
    fun cutsOutADisc() {
        val root = packDir(ModelPacks.CUTOUT) ?: return
        val p = ModelPacks.CUTOUT
        val w = 1080; val h = 1400
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
        g.color = Color(0xEF, 0xE7, 0xDC); g.fillRect(0, 0, w, h)
        g.color = Color(0x2F, 0x6F, 0xED); g.fillOval(400, 300, 300, 300)
        g.color = Color(30, 27, 32); g.font = Font(Font.SANS_SERIF, Font.PLAIN, 40); g.drawString("Some text below", 60, 900)
        g.dispose()
        val screen = toArgb(img)
        SamModel(p.file(root, "encoder.onnx").path, p.file(root, "decoder.onnx").path).use { sam ->
            val cutter = Cutter(sam)
            val frame = Box(360f, 260f, 740f, 640f)
            val prepared = cutter.prepare(screen, cutter.regionFor(frame, w, h))
            val cut = cutter.cutFrame(prepared, frame)
            assertNotNull("no cutout for the circled disc", cut)
            cut!!
            println("frame cutout ${cut.bounds}")
            assertTrue(cut.bounds.left in 390..410 && cut.bounds.right in 690..710)
            assertTrue(cut.bounds.top in 290..310 && cut.bounds.bottom in 590..610)
            // The center is opaque and a corner of the bounds (outside the disc) is clear.
            assertEquals(255, cut.image.pixels[(cut.image.height / 2) * cut.image.width + cut.image.width / 2] ushr 24)
            assertEquals(0, cut.image.pixels[0] ushr 24)

            val whole = cutter.prepare(screen)
            val tap = cutter.cutAt(whole, 550f, 450f)
            assertNotNull("no cutout for a tap on the disc", tap)
            println("tap cutout ${tap!!.bounds}")
            assertTrue(tap.bounds.left in 380..420 && tap.bounds.right in 680..720)
        }
    }
}
