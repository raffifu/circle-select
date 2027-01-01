package app.circleselect.core.models

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** One model file the app keeps on the phone, checked by size and SHA-256. */
data class ModelFile(val fileName: String, val sizeBytes: Long, val sha256: String)

/**
 * Where a set of model files comes from. [Direct] downloads each file from its own
 * URL. [Archive] downloads one zip (checked first) and takes the files out of it.
 */
sealed interface ModelSource {
    data class Direct(val urls: Map<String, String>) : ModelSource
    data class Archive(
        val url: String,
        val sizeBytes: Long,
        val sha256: String,
        /** Model file name → its path inside the archive. */
        val entries: Map<String, String>,
    ) : ModelSource
}

/** A set of models that is downloaded together, like "text recognition". */
data class ModelPack(
    val id: String,
    val files: List<ModelFile>,
    val source: ModelSource,
) {
    /** Bytes that go over the network for the whole pack. */
    val downloadBytes: Long
        get() = when (source) {
            is ModelSource.Direct -> files.sumOf { it.sizeBytes }
            is ModelSource.Archive -> source.sizeBytes
        }

    fun file(dir: File, name: String) = File(dir(dir), name)

    fun dir(root: File) = File(root, id)

    /** Every file is there with the right size (its hash was checked when it was saved). */
    fun isReady(root: File) = files.all { file(root, it.fileName).length() == it.sizeBytes }
}

object ModelPacks {
    /**
     * PP-OCRv4 text detection and recognition (PaddleOCR, Apache-2.0), as ONNX exports
     * from RapidOCR (Apache-2.0). They ship inside the rapidocr-onnxruntime 1.4.4 wheel on
     * PyPI, whose files never change, so that wheel is the download. The recognizer
     * reads Chinese and Latin script and keeps its character list inside the model.
     */
    val TEXT = ModelPack(
        id = "text-ppocrv4",
        files = listOf(
            ModelFile("det.onnx", 4_745_517L, "d2a7720d45a54257208b1e13e36a8479894cb74155a5efe29462512d42f49da9"),
            ModelFile("rec.onnx", 10_857_958L, "48fc40f24f6d2a207a2b1091d3437eb3cc3eb6b676dc3ef9c37384005483683b"),
        ),
        source = ModelSource.Archive(
            url = "https://files.pythonhosted.org/packages/ba/12/1e5497183bdbe782dbb91bad1d0d2297dba4d2831b2652657f7517bfc6df/rapidocr_onnxruntime-1.4.4-py3-none-any.whl",
            sizeBytes = 14_915_192L,
            sha256 = "971d7d5f223a7a808662229df1ef69893809d8457d834e6373d3854bc1782cbf",
            entries = mapOf(
                "det.onnx" to "rapidocr_onnxruntime/models/ch_PP-OCRv4_det_infer.onnx",
                "rec.onnx" to "rapidocr_onnxruntime/models/ch_PP-OCRv4_rec_infer.onnx",
            ),
        ),
    )

    /**
     * MobileSAM (Apache-2.0): the ViT-Tiny image encoder and the Segment Anything mask
     * decoder, as ONNX exports from huggingface.co/Acly/MobileSAM (MIT).
     */
    val CUTOUT = ModelPack(
        id = "cutout-mobilesam",
        files = listOf(
            ModelFile("encoder.onnx", 28_157_093L, "580f5fb648ea1062c0aabc26217aed56921985f03f0cbbd852bba81d760cc749"),
            ModelFile("decoder.onnx", 16_496_559L, "8976b90a87ba50a6a72217a5ff994f7d25ce16f2229fcc1ed259e1294c622ffe"),
        ),
        source = ModelSource.Direct(
            mapOf(
                "encoder.onnx" to "https://huggingface.co/Acly/MobileSAM/resolve/main/mobile_sam_image_encoder.onnx",
                "decoder.onnx" to "https://huggingface.co/Acly/MobileSAM/resolve/main/sam_mask_decoder_multi.onnx",
            ),
        ),
    )
}

class ModelDownloadException(message: String) : IOException(message)

/**
 * Downloads a [ModelPack] into a folder. Everything is written to `.part` files and
 * only moved into place once its size and SHA-256 match, so a broken or changed file
 * is never used.
 */
object ModelDownloader {
    fun interface Progress {
        fun onProgress(done: Long, total: Long)
    }

    fun download(
        pack: ModelPack,
        root: File,
        progress: Progress = Progress { _, _ -> },
        isCancelled: () -> Boolean = { false },
    ) {
        val dir = pack.dir(root).apply { mkdirs() }
        if (pack.isReady(root)) {
            progress.onProgress(pack.downloadBytes, pack.downloadBytes)
            return
        }
        when (val source = pack.source) {
            is ModelSource.Direct -> {
                var done = 0L
                for (f in pack.files) {
                    val target = File(dir, f.fileName)
                    if (target.length() != f.sizeBytes) {
                        val url = source.urls[f.fileName] ?: throw ModelDownloadException("no URL for ${f.fileName}")
                        val base = done
                        fetch(url, f.sizeBytes, isCancelled) { input, onBytes ->
                            saveVerified(input, target, f.sizeBytes, f.sha256, f.fileName) { onBytes(it); progress.onProgress(base + it, pack.downloadBytes) }
                        }
                    }
                    done += f.sizeBytes
                    progress.onProgress(done, pack.downloadBytes)
                }
            }
            is ModelSource.Archive -> {
                val archive = File(dir, "download.zip")
                try {
                    fetch(source.url, source.sizeBytes, isCancelled) { input, _ ->
                        saveVerified(input, archive, source.sizeBytes, source.sha256, "the download") {
                            progress.onProgress(it, pack.downloadBytes)
                        }
                    }
                    extract(pack, source, archive, dir)
                    progress.onProgress(pack.downloadBytes, pack.downloadBytes)
                } finally {
                    archive.delete()
                }
            }
        }
    }

    private fun extract(pack: ModelPack, source: ModelSource.Archive, archive: File, dir: File) {
        val wanted = source.entries.entries.associate { (name, path) -> path to pack.files.first { it.fileName == name } }
        val found = HashSet<String>()
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val f = wanted[entry.name] ?: continue
                saveVerified(zip, File(dir, f.fileName), f.sizeBytes, f.sha256, f.fileName, closeInput = false) {}
                found += entry.name
            }
        }
        val missing = wanted.keys - found
        if (missing.isNotEmpty()) throw ModelDownloadException("the download is missing $missing")
    }

    private fun fetch(
        url: String,
        expectedBytes: Long,
        isCancelled: () -> Boolean,
        body: (InputStream, (Long) -> Unit) -> Unit,
    ) {
        val conn = URL(url).openConnection()
        try {
            conn.connectTimeout = 20_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "CircleSelect")
            if (conn is HttpURLConnection) {
                conn.instanceFollowRedirects = true
                val code = conn.responseCode
                if (code !in 200..299) throw ModelDownloadException("HTTP $code")
            }
            val length = conn.contentLengthLong
            if (length > 0 && length != expectedBytes) throw ModelDownloadException("unexpected size $length")
            conn.getInputStream().use { raw ->
                body(CancellableStream(raw, isCancelled)) {}
            }
        } finally {
            (conn as? HttpURLConnection)?.disconnect()
        }
    }

    private fun saveVerified(
        input: InputStream,
        target: File,
        sizeBytes: Long,
        sha256: String,
        label: String,
        closeInput: Boolean = true,
        onBytes: (Long) -> Unit,
    ) {
        val part = File(target.parentFile, target.name + ".part")
        part.delete()
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            FileOutputStream(part).use { out ->
                val buf = ByteArray(64 * 1024)
                var lastReport = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > sizeBytes) throw ModelDownloadException("$label is larger than expected")
                    out.write(buf, 0, n)
                    digest.update(buf, 0, n)
                    if (total - lastReport >= 256 * 1024) {
                        lastReport = total
                        onBytes(total)
                    }
                }
            }
            if (closeInput) input.close()
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            if (total != sizeBytes || hash != sha256) {
                throw ModelDownloadException("$label failed its check (size $total, sha256 $hash)")
            }
            target.delete()
            if (!part.renameTo(target)) throw ModelDownloadException("couldn't move $label into place")
            onBytes(total)
        } finally {
            part.delete()
        }
    }

    private class CancellableStream(private val inner: InputStream, private val isCancelled: () -> Boolean) : InputStream() {
        private fun check() {
            if (isCancelled()) throw InterruptedException("download cancelled")
        }

        override fun read(): Int {
            check(); return inner.read()
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            check(); return inner.read(b, off, len)
        }

        override fun close() = inner.close()
    }
}
