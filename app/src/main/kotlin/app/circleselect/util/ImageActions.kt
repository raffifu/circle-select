package app.circleselect.util

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

/** Copy, share and save for what you select. Files for the clipboard live in the app's cache. */
object ImageActions {
    private const val AUTHORITY = "app.circleselect.files"
    private const val PNG = "image/png"

    fun copyText(context: Context, text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("Text", text))
    }

    /** Puts [bitmap] on the clipboard as a PNG (transparency kept). */
    fun copyImage(context: Context, bitmap: Bitmap): Boolean = runCatching {
        val uri = writePng(context, bitmap)
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData(ClipDescription("Image", arrayOf(PNG)), ClipData.Item(uri)))
        true
    }.getOrElse {
        android.util.Log.w("CircleSelect", "copy failed", it)
        false
    }

    fun shareText(context: Context, text: String, title: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun shareImage(context: Context, bitmap: Bitmap, title: String) {
        val uri = runCatching { writePng(context, bitmap) }.getOrNull() ?: return
        val send = Intent(Intent.ACTION_SEND).setType(PNG).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri("Image", uri)
        context.startActivity(Intent.createChooser(send, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Saves to Pictures/CircleSelect. */
    fun save(context: Context, bitmap: Bitmap): Boolean = runCatching {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "CircleSelect_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, PNG)
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/CircleSelect")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: return false
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        true
    }.getOrDefault(false)

    /** Opens [url] in the default browser. */
    fun openInBrowser(context: Context, url: String): Boolean = runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    }.getOrDefault(false)

    /** [bitmap] over white, for engines that read transparent pixels as black. */
    fun onWhite(bitmap: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(out)
        c.drawColor(android.graphics.Color.WHITE)
        c.drawBitmap(bitmap, 0f, 0f, null)
        return out
    }

    /** JPEG at quality 90, longest side at most [maxSide], as plain base64. */
    fun jpegBase64(bitmap: Bitmap, maxSide: Int): String {
        val longest = maxOf(bitmap.width, bitmap.height)
        val b = if (longest > maxSide) {
            val s = maxSide.toFloat() / longest
            Bitmap.createScaledBitmap(bitmap, maxOf(1, (bitmap.width * s).toInt()), maxOf(1, (bitmap.height * s).toInt()), true)
        } else bitmap
        val out = java.io.ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, 90, out)
        return android.util.Base64.encodeToString(out.toByteArray(), android.util.Base64.NO_WRAP)
    }

    /** Writes a new PNG and removes older ones, so the clipboard file stays until the next copy. */
    private fun writePng(context: Context, bitmap: Bitmap): Uri {
        val dir = File(context.cacheDir, "clipboard").apply { mkdirs() }
        val file = File(dir, "selection-${System.currentTimeMillis()}.png")
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        dir.listFiles()?.filter { it != file && it.lastModified() < file.lastModified() - 60_000 }?.forEach { it.delete() }
        return FileProvider.getUriForFile(context, AUTHORITY, file)
    }
}
