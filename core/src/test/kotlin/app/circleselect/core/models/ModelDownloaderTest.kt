package app.circleselect.core.models

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ModelDownloaderTest {
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun archivePack(dir: File, tamper: Boolean = false): Pair<ModelPack, ByteArray> {
        val model = ByteArray(5000) { (it * 7).toByte() }
        val zip = File(dir, "pack.zip")
        ZipOutputStream(zip.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("other/readme.txt")); z.write("hi".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("pkg/models/m.onnx")); z.write(model); z.closeEntry()
        }
        val zipBytes = zip.readBytes()
        val pack = ModelPack(
            id = "test",
            files = listOf(ModelFile("m.onnx", model.size.toLong(), if (tamper) "00" else sha(model))),
            source = ModelSource.Archive(zip.toURI().toString(), zipBytes.size.toLong(), sha(zipBytes), mapOf("m.onnx" to "pkg/models/m.onnx")),
        )
        return pack to model
    }

    @Test
    fun extractsAndChecksAnArchive() {
        val tmp = Files.createTempDirectory("dl").toFile()
        val (pack, model) = archivePack(tmp)
        val root = File(tmp, "models")
        ModelDownloader.download(pack, root)
        assertTrue(pack.isReady(root))
        assertArrayEquals(model, pack.file(root, "m.onnx").readBytes())
        assertFalse(File(pack.dir(root), "download.zip").exists())
    }

    @Test
    fun aFileThatFailsItsCheckIsNotKept() {
        val tmp = Files.createTempDirectory("dl").toFile()
        val (pack, _) = archivePack(tmp, tamper = true)
        val root = File(tmp, "models")
        val failed = runCatching { ModelDownloader.download(pack, root) }.isFailure
        assertTrue(failed)
        assertFalse(pack.isReady(root))
        assertTrue(pack.dir(root).listFiles().orEmpty().none { it.name.endsWith(".part") || it.name == "m.onnx" })
    }
}
