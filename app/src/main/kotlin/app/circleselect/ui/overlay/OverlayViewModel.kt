package app.circleselect.ui.overlay

import android.app.Application
import android.graphics.Bitmap
import android.os.Build
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.circleselect.CircleSelectApp
import app.circleselect.R
import app.circleselect.capture.Capture
import app.circleselect.core.ArgbImage
import app.circleselect.core.Box
import app.circleselect.core.models.ModelPack
import app.circleselect.core.models.ModelPacks
import app.circleselect.core.ocr.OcrResult
import app.circleselect.core.sam.Cutout
import app.circleselect.core.sam.Cutter
import app.circleselect.core.sam.Outline
import app.circleselect.core.search.ImageEngine
import app.circleselect.core.search.SearchUrls
import app.circleselect.core.search.TextEngine
import app.circleselect.core.sam.SamModel
import app.circleselect.core.select.Stroke
import app.circleselect.core.select.StrokeResult
import app.circleselect.core.select.TextSelection
import app.circleselect.core.select.WordRange
import app.circleselect.engine.ModelState
import app.circleselect.util.ImageActions
import app.circleselect.util.toArgbImage
import app.circleselect.util.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors

sealed interface TextState {
    data object Idle : TextState
    data object Reading : TextState
    data object NeedsModel : TextState
    data class Ready(val ocr: OcrResult) : TextState
}

sealed interface CutState {
    data object None : CutState
    data object Working : CutState
    /** [outline] is the object's edge, in cutout pixels, for the traced glow. */
    data class Ready(val cutout: Cutout, val bitmap: Bitmap, val outline: List<FloatArray>) : CutState
    data object NoObject : CutState
    data object Failed : CutState
}

/** A short note at the bottom of the screen. [thumb] is a small picture of what was copied. */
data class Note(val title: Int, val detail: String? = null, val detailRes: Int? = null, val thumb: Bitmap? = null, val action: NoteAction? = null)

enum class NoteAction { DOWNLOAD_TEXT, COPY_PLAIN, CLOSE }

enum class Sheet { TEXT_MODEL, CUTOUT_MODEL }

enum class Copied { TEXT, IMAGE, CUTOUT }

/** The search sheet: results from the picked engine, shown over the overlay. */
sealed interface SearchView {
    data class Text(val query: String, val engine: TextEngine, val url: String) : SearchView
    /** [jpeg] is what the engine gets: the circled area (or the cutout on white), as base64 JPEG. */
    data class Image(val thumb: Bitmap, val jpeg: String, val engine: ImageEngine) : SearchView
}

/**
 * Everything the overlay shows, in screenshot pixels. Text recognition runs as soon
 * as the screenshot arrives. After a circle, the cutout is worked out quietly in the
 * background so Remove background is ready when you tap it.
 */
class OverlayViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as CircleSelectApp
    val models get() = app.models
    private val ocrThread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val samThread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    var screenshot by mutableStateOf<Bitmap?>(null); private set
    private var image: ArgbImage? = null
    var text by mutableStateOf<TextState>(TextState.Idle); private set
    var textMode by mutableStateOf(false); private set
    var selection by mutableStateOf<WordRange?>(null); private set
    var frame by mutableStateOf<Box?>(null); private set
    var cut by mutableStateOf<CutState>(CutState.None); private set
    /** The cutout is on screen (Remove background was tapped, or an object was tapped). */
    var showCutout by mutableStateOf(false); private set
    var note by mutableStateOf<Note?>(null); private set
    var sheet by mutableStateOf<Sheet?>(null); private set
    var copied by mutableStateOf<Copied?>(null); private set
    var blocked by mutableStateOf(false); private set
    var search by mutableStateOf<SearchView?>(null); private set
    /** The engine to name in the question before the first image is sent, while it's shown. */
    var askImage by mutableStateOf<ImageEngine?>(null); private set
    private var pendingImage: Bitmap? = null
    /** Set once an action is done (copied, shared, saved, opened in the browser): the overlay closes. */
    var finished by mutableStateOf(false); private set

    private var sam: SamModel? = null
    private var cutJob: Job? = null
    private var generation = 0
    private var wholeScreen: Cutter.Prepared? = null
    private var noteJob: Job? = null

    fun load(capture: Capture) {
        reset()
        finished = false
        wholeScreen = null
        when (capture) {
            is Capture.Problem -> {
                screenshot = null
                image = null
                blocked = false
                show(Note(if (capture.reason == Capture.Reason.ASSIST_NO_SCREENSHOT) R.string.msg_assist_screenshot else R.string.msg_no_capture, action = NoteAction.CLOSE), sticky = true)
            }
            is Capture.Shot -> {
                screenshot = capture.bitmap
                val img = capture.bitmap.toArgbImage()
                image = img
                blocked = img.looksBlank()
                if (blocked) {
                    show(Note(R.string.msg_blocked, action = NoteAction.CLOSE), sticky = true)
                } else {
                    readText()
                }
            }
        }
    }

    private fun readText() {
        val img = image ?: return
        if (app.models.text.value != ModelState.Ready) {
            text = TextState.NeedsModel
            return
        }
        text = TextState.Reading
        viewModelScope.launch {
            val result = withContext(ocrThread) {
                runCatching { app.engines.ocr()?.recognize(img) }.onFailure {
                    android.util.Log.e("CircleSelect", "text recognition failed", it)
                }.getOrNull()
            }
            if (image !== img) return@launch
            text = if (result != null) TextState.Ready(result) else TextState.Idle
        }
    }

    private val ocr: OcrResult? get() = (text as? TextState.Ready)?.ocr

    // ---- gestures (screenshot pixels) ----

    fun onTap(x: Float, y: Float, slop: Float) {
        if (blocked || image == null) return
        val word = ocr?.let { TextSelection.wordAt(it, x, y, slop) }
        when {
            word != null && !showCutout -> {
                clearFrame()
                selection = WordRange(word.index, word.index)
            }
            selection != null || frame != null || showCutout -> reset()
            else -> cutAt(x, y)
        }
    }

    private var anchor: Int? = null

    fun onLongPress(x: Float, y: Float, slop: Float): Boolean {
        val o = ocr ?: return false
        val w = TextSelection.wordAt(o, x, y, slop) ?: return false
        clearFrame()
        anchor = w.index
        selection = WordRange(w.index, w.index)
        return true
    }

    fun onLongDrag(x: Float, y: Float, slop: Float) {
        val o = ocr ?: return
        val a = anchor ?: return
        val w = TextSelection.wordAt(o, x, y, slop * 3) ?: return
        selection = WordRange.of(a, w.index)
    }

    /** Moves one end of the selection: [start] true for the first word. */
    fun onHandleDrag(start: Boolean, x: Float, y: Float, slop: Float) {
        val o = ocr ?: return
        val sel = selection ?: return
        val w = TextSelection.wordAt(o, x, y, slop * 3) ?: return
        selection = if (start) WordRange.of(w.index, sel.last) else WordRange.of(sel.first, w.index)
    }

    fun onStroke(points: List<Pair<Float, Float>>, minSize: Float) {
        val img = image ?: return
        if (blocked) return
        when (val r = Stroke.classify(points, ocr, img.width, img.height, minSize, textMode)) {
            is StrokeResult.Text -> {
                clearFrame()
                selection = r.range
            }
            is StrokeResult.Frame -> frameOn(r.box)
            StrokeResult.Nothing -> if (textMode && ocr?.isEmpty == true) show(Note(R.string.msg_no_text))
        }
    }

    fun frameOn(box: Box) {
        selection = null
        showCutout = false
        frame = box
        copied = null
        prepareCut()
    }

    fun wholeScreen() {
        val img = image ?: return
        frameOn(Box(0f, 0f, img.width.toFloat(), img.height.toFloat()))
    }

    fun toggleTextMode() {
        textMode = !textMode
        if (textMode) {
            clearFrame()
            when (val t = text) {
                TextState.NeedsModel -> sheet = Sheet.TEXT_MODEL
                is TextState.Ready -> if (t.ocr.isEmpty) show(Note(R.string.msg_no_text))
                else -> Unit
            }
        }
    }

    // ---- text actions ----

    fun selectedText(): String? {
        val o = ocr ?: return null
        val s = selection ?: return null
        return TextSelection.text(o, s)
    }

    fun selectionBoxes(): List<Box> {
        val o = ocr ?: return emptyList()
        val s = selection ?: return emptyList()
        return TextSelection.highlight(o, s)
    }

    fun copyText() {
        val t = selectedText() ?: return
        ImageActions.copyText(app, t)
        confirmCopy(R.string.snack_text_copied)
        finish()
    }

    fun selectAll() {
        val o = ocr ?: return
        if (o.isEmpty) return
        clearFrame()
        selection = WordRange(0, o.words.lastIndex)
    }

    fun shareText() {
        selectedText()?.let {
            ImageActions.shareText(app, it, app.getString(R.string.share_text_chooser))
            finish()
        }
    }

    // ---- search ----

    /** Opens the sheet with the text engine's results. The overlay stays open behind it. */
    fun searchText(engine: TextEngine = app.search.textEngine) {
        val q = (search as? SearchView.Text)?.query ?: selectedText() ?: return
        val url = SearchUrls.text(app.search.template(engine), q) ?: return
        search = SearchView.Text(q, engine, url)
    }

    /** Image search: asks first the first time, then sends only the circled area to the engine. */
    fun searchImage() {
        val bmp = imageForSearch() ?: return
        val engine = app.search.imageEngine
        if (app.search.askBeforeImage) {
            pendingImage = bmp
            askImage = engine
        } else {
            sendImage(bmp, engine)
        }
    }

    fun confirmImage(dontAskAgain: Boolean) {
        val engine = askImage ?: return
        val bmp = pendingImage ?: return
        if (dontAskAgain) app.search.askBeforeImage = false
        askImage = null
        pendingImage = null
        sendImage(bmp, engine)
    }

    fun cancelImage() {
        askImage = null
        pendingImage = null
    }

    /** The engine chip in the sheet: searches the same text or image with another engine, this once. */
    fun switchText(engine: TextEngine) = searchText(engine)

    fun switchImage(engine: ImageEngine) {
        val cur = search as? SearchView.Image ?: return
        search = cur.copy(engine = engine)
    }

    val customTemplate: String get() = app.search.customTemplate

    fun closeSearch() {
        search = null
    }

    /** Opens [url] in the browser and closes the overlay. */
    fun openInBrowser(url: String) {
        if (ImageActions.openInBrowser(app, url)) finish()
    }

    private fun sendImage(bmp: Bitmap, engine: ImageEngine) {
        viewModelScope.launch {
            val jpeg = withContext(Dispatchers.Default) { ImageActions.jpegBase64(bmp, 1600) }
            search = SearchView.Image(bmp, jpeg, engine)
        }
    }

    /** The cutout on white while it's shown (engines don't read transparency well), else the framed crop. */
    private fun imageForSearch(): Bitmap? {
        if (showCutout) {
            val c = (cut as? CutState.Ready)?.bitmap ?: return null
            return ImageActions.onWhite(c)
        }
        return frameBitmap()
    }

    // ---- image actions ----

    private fun frameBitmap(): Bitmap? {
        val img = image ?: return null
        val f = frame?.toPixels(img.width, img.height) ?: return null
        if (f.width < 1 || f.height < 1) return null
        return img.crop(f).toBitmap()
    }

    fun copyImage() {
        val bmp = frameBitmap() ?: return
        if (ImageActions.copyImage(app, bmp)) {
            confirmCopy(R.string.snack_image_copied)
            finish()
        } else show(Note(R.string.snack_copy_failed))
    }

    fun copyCutout() {
        val c = cut as? CutState.Ready ?: return
        if (ImageActions.copyImage(app, c.bitmap)) {
            confirmCopy(R.string.snack_cutout_copied)
            finish()
        } else show(Note(R.string.snack_copy_failed))
    }

    /** The picture the image actions act on: the cutout while it's shown, else the framed crop. */
    private fun currentImage(): Bitmap? = if (showCutout) (cut as? CutState.Ready)?.bitmap else frameBitmap()

    fun shareImage() {
        currentImage()?.let {
            ImageActions.shareImage(app, it, app.getString(R.string.share_image_chooser))
            finish()
        }
    }

    fun saveImage() {
        val bmp = currentImage() ?: return
        if (ImageActions.save(app, bmp)) {
            Toast.makeText(app, R.string.snack_saved, Toast.LENGTH_SHORT).show()
            finish()
        } else {
            show(Note(R.string.snack_save_failed))
        }
    }

    /**
     * Android 13 and newer confirm a copy on their own (the clipboard preview at the
     * bottom of the screen); older versions get a short toast, as the overlay closes.
     */
    private fun confirmCopy(message: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(app, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun finish() {
        finished = true
    }

    fun removeBackground() {
        if (app.models.cutout.value != ModelState.Ready) {
            sheet = Sheet.CUTOUT_MODEL
            return
        }
        showCutout = true
        copied = null
        when (cut) {
            CutState.None, CutState.Failed -> prepareCut()
            CutState.NoObject -> noObject()
            else -> Unit
        }
    }

    fun showOriginal() {
        showCutout = false
        copied = null
        if (frame == null) reset()
    }

    fun cancelCut() {
        generation++
        cutJob?.cancel()
        cut = CutState.None
        showCutout = false
    }

    private fun noObject() {
        showCutout = false
        show(Note(R.string.msg_no_object, action = if (frame != null) NoteAction.COPY_PLAIN else null))
    }

    /** Works out the cutout for the current frame. It stays hidden until Remove background is tapped. */
    private fun prepareCut() {
        val img = image ?: return
        val f = frame ?: return
        if (app.models.cutout.value != ModelState.Ready) return
        val gen = ++generation
        cutJob?.cancel()
        cut = CutState.Working
        cutJob = viewModelScope.launch {
            val result = withContext(samThread) {
                runCatching {
                    val model = sam ?: app.engines.openSam()?.also { sam = it } ?: return@runCatching null
                    val cutter = Cutter(model)
                    val prepared = cutter.prepare(img, cutter.regionFor(f, img.width, img.height))
                    cutter.cutFrame(prepared, f)?.let { it to Outline.trace(it.image) }
                }
            }
            if (gen != generation) return@launch
            onCutResult(result)
        }
    }

    private fun cutAt(x: Float, y: Float) {
        val img = image ?: return
        if (app.models.cutout.value != ModelState.Ready) {
            sheet = Sheet.CUTOUT_MODEL
            return
        }
        val gen = ++generation
        cutJob?.cancel()
        selection = null
        frame = null
        showCutout = true
        cut = CutState.Working
        cutJob = viewModelScope.launch {
            val result = withContext(samThread) {
                runCatching {
                    val model = sam ?: app.engines.openSam()?.also { sam = it } ?: return@runCatching null
                    val cutter = Cutter(model)
                    val prepared = wholeScreen ?: cutter.prepare(img).also { wholeScreen = it }
                    cutter.cutAt(prepared, x, y)?.let { it to Outline.trace(it.image) }
                }
            }
            if (gen != generation) return@launch
            onCutResult(result)
        }
    }

    private fun onCutResult(result: Result<Pair<Cutout, List<FloatArray>>?>) {
        val c = result.getOrNull()?.first
        cut = when {
            result.isFailure -> {
                android.util.Log.e("CircleSelect", "cutout failed", result.exceptionOrNull())
                CutState.Failed
            }
            c == null -> CutState.NoObject
            else -> CutState.Ready(c, c.image.toBitmap(), outline = result.getOrNull()?.second.orEmpty())
        }
        if (showCutout) {
            when (cut) {
                CutState.NoObject -> noObject()
                CutState.Failed -> {
                    showCutout = false
                    show(Note(R.string.msg_cutout_failed))
                }
                else -> Unit
            }
        }
    }

    // ---- models ----

    /** Starts the download; the sheet stays open with its progress and closes once the model is ready. */
    fun download(sheetShown: Sheet) {
        val pack: ModelPack = if (sheetShown == Sheet.TEXT_MODEL) ModelPacks.TEXT else ModelPacks.CUTOUT
        app.models.download(pack)
        viewModelScope.launch {
            val state = app.models.state(pack).first { it == ModelState.Ready || it == ModelState.Failed }
            if (sheet == sheetShown) sheet = null
            if (state == ModelState.Failed) {
                show(Note(R.string.model_failed))
                return@launch
            }
            if (pack == ModelPacks.TEXT) readText() else if (frame != null) {
                showCutout = true
                prepareCut()
            }
        }
    }

    fun dismissSheet() {
        sheet = null
    }

    fun noteAction(a: NoteAction, close: () -> Unit) {
        note = null
        when (a) {
            NoteAction.DOWNLOAD_TEXT -> sheet = Sheet.TEXT_MODEL
            NoteAction.COPY_PLAIN -> copyImage()
            NoteAction.CLOSE -> close()
        }
    }

    fun dismissNote() {
        note = null
    }

    // ---- housekeeping ----

    /** Back: clears what's selected first; false when there is nothing left to clear. */
    fun back(): Boolean {
        if (askImage != null) { cancelImage(); return true }
        if (search != null) { search = null; return true }
        if (sheet != null) { sheet = null; return true }
        if (showCutout && frame != null) { showOriginal(); return true }
        if (selection != null || frame != null || showCutout) { reset(); return true }
        return false
    }

    private fun clearFrame() {
        generation++
        cutJob?.cancel()
        frame = null
        showCutout = false
        cut = CutState.None
        copied = null
    }

    private fun reset() {
        clearFrame()
        search = null
        cancelImage()
        selection = null
        anchor = null
        note = null
    }

    private fun show(n: Note, sticky: Boolean = false) {
        note = n
        noteJob?.cancel()
        if (!sticky) {
            noteJob = viewModelScope.launch {
                delay(3500)
                if (note === n) note = null
            }
        }
    }

    override fun onCleared() {
        generation++
        val model = sam
        sam = null
        // Close on the thread that uses it, after any run in progress.
        samThread.executor.execute { runCatching { model?.close() } }
        samThread.close()
        ocrThread.close()
        super.onCleared()
    }
}
