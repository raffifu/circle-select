package app.circleselect.ui.overlay

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import app.circleselect.R
import app.circleselect.core.search.ImageEngine
import app.circleselect.core.search.ImageUpload
import app.circleselect.core.search.SearchUrls
import app.circleselect.core.search.TextEngine
import app.circleselect.ui.theme.Overlay
import java.util.Locale

/**
 * Search results in a sheet over the overlay. Drag the top up for full screen, down
 * to shrink it or close it. Back closes the sheet, not the overlay.
 */
@Composable
fun SearchSheet(vm: OverlayViewModel, view: SearchView) {
    var full by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var currentUrl by remember(view) { mutableStateOf((view as? SearchView.Text)?.url) }
    val fraction by animateFloatAsState(if (full) 1f else 0.62f, label = "sheet")
    val dragLimit = with(LocalDensity.current) { 56.dp.toPx() }

    BoxWithConstraints(
        Modifier.fillMaxSize().background(Color(0x59000000)).clickable(
            interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = vm::closeSearch,
        ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val h = maxHeight * fraction
        Surface(
            color = Color.White,
            shape = RoundedCornerShape(topStart = if (full) 0.dp else 28.dp, topEnd = if (full) 0.dp else 28.dp),
            modifier = Modifier.fillMaxWidth().height(h).clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {},
            ),
        ) {
            Column {
                var drag by remember { mutableFloatStateOf(0f) }
                Column(
                    Modifier.fillMaxWidth().background(Overlay.BarRaised).pointerInput(full) {
                        detectVerticalDragGestures(
                            onDragStart = { drag = 0f },
                            onDragEnd = {
                                when {
                                    drag < -dragLimit -> full = true
                                    drag > dragLimit && full -> full = false
                                    drag > dragLimit -> vm.closeSearch()
                                }
                            },
                        ) { _, dy -> drag += dy }
                    },
                ) {
                    Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.width(32.dp).height(4.dp).clip(CircleShape).background(Overlay.OnBarMuted.copy(alpha = 0.5f)))
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        when (view) {
                            is SearchView.Text -> EngineChip(view.engine.label, TextEngine.entries.filter { it != TextEngine.CUSTOM || SearchUrls.isValidTemplate(vm.customTemplate) }.map { it.label to { vm.switchText(it) } })
                            is SearchView.Image -> {
                                SmallThumb(view.thumb)
                                EngineChip(view.engine.shortLabel, ImageEngine.entries.map { it.shortLabel to { vm.switchImage(it) } })
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        HeaderButton(if (full) R.string.search_smaller else R.string.search_full, onClick = { full = !full }) { ExpandGlyph(up = !full) }
                        HeaderButton(R.string.open_in_browser, onClick = { currentUrl?.let(vm::openInBrowser) }) { BrowserGlyph() }
                        HeaderButton(R.string.close, onClick = vm::closeSearch) { CloseGlyphSmall() }
                    }
                    if (view is SearchView.Text) {
                        Text(
                            "“" + view.query + "”", color = Overlay.OnBarMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                        )
                    }
                    if (progress in 0.01f..0.99f) {
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth().height(2.dp), color = Glow.Violet, trackColor = Color.Transparent)
                    } else Spacer(Modifier.height(2.dp))
                }
                ResultsWebView(view, onProgress = { progress = it }, onUrl = { currentUrl = it })
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun ResultsWebView(view: SearchView, onProgress: (Float) -> Unit, onUrl: (String) -> Unit) {
    val ctx = LocalContext.current
    val sending = stringResource(R.string.search_sending, (view as? SearchView.Image)?.engine?.shortLabel.orEmpty())
    val failed = stringResource(R.string.search_send_failed)
    val retry = stringResource(R.string.try_again)
    val web = remember {
        WebView(ctx).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            // Some engines serve a poorer page to an in-app browser; look like the system browser.
            settings.userAgentString = settings.userAgentString.replace("; wv", "")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                    val scheme = request.url.scheme
                    // Stay on the web; app links and other schemes are ignored.
                    return scheme != "https" && scheme != "http"
                }

                override fun onPageFinished(v: WebView, url: String) {
                    if (url.startsWith("http")) onUrl(url)
                }
            }
            webChromeClient = object : android.webkit.WebChromeClient() {
                override fun onProgressChanged(v: WebView, newProgress: Int) = onProgress(newProgress / 100f)
            }
        }
    }
    DisposableEffect(view) {
        when (view) {
            is SearchView.Text -> web.loadUrl(view.url)
            is SearchView.Image -> {
                val html = ImageUpload.page(view.engine, view.jpeg, Locale.getDefault().toLanguageTag(), sending, failed, retry)
                web.loadDataWithBaseURL(view.engine.origin, html, "text/html", "utf-8", null)
            }
        }
        onDispose { }
    }
    DisposableEffect(Unit) {
        onDispose {
            web.stopLoading()
            web.destroy()
        }
    }
    AndroidView({ web }, Modifier.fillMaxSize())
}

/** The question before the first image is sent. */
@Composable
fun ImageSearchAsk(engine: ImageEngine, onSearch: (dontAskAgain: Boolean) -> Unit, onCancel: () -> Unit) {
    var dontAsk by remember { mutableStateOf(false) }
    Box(
        Modifier.fillMaxSize().background(Color(0x80000000)).clickable(
            interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onCancel,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(color = Overlay.BarRaised, shape = RoundedCornerShape(28.dp), modifier = Modifier.padding(24.dp).clickable(
            interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {},
        )) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(R.string.ask_image_title, engine.shortLabel), color = Color(0xFFF1F0F4), fontSize = 22.sp)
                Text(stringResource(R.string.ask_image_body, engine.label, engine.shortLabel), color = Overlay.OnBarMuted, fontSize = 15.sp)
                Row(
                    Modifier.clickable { dontAsk = !dontAsk }.semantics { contentDescription = "Don't ask again" },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(dontAsk, onCheckedChange = { dontAsk = it }, colors = CheckboxDefaults.colors(checkedColor = Overlay.Accent, checkmarkColor = Overlay.OnAccent))
                    Text(stringResource(R.string.dont_ask_again), color = Overlay.OnBar, fontSize = 15.sp)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onCancel) { Text(stringResource(R.string.cancel), color = Overlay.Accent) }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = { onSearch(dontAsk) },
                        colors = ButtonDefaults.buttonColors(containerColor = Overlay.Accent, contentColor = Overlay.OnAccent),
                    ) { Text(stringResource(R.string.search)) }
                }
            }
        }
    }
}

@Composable
private fun EngineChip(label: String, choices: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(CircleShape).background(Overlay.Tonal).clickable { open = true }.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = Overlay.OnBar, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(6.dp))
            Canvas(Modifier.size(10.dp)) {
                val w = 1.6.dp.toPx()
                drawLine(Overlay.OnBar, Offset(0f, size.height * 0.3f), Offset(size.width / 2, size.height * 0.75f), w, StrokeCap.Round)
                drawLine(Overlay.OnBar, Offset(size.width / 2, size.height * 0.75f), Offset(size.width, size.height * 0.3f), w, StrokeCap.Round)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            choices.forEach { (name, pick) -> DropdownMenuItem(text = { Text(name) }, onClick = { open = false; pick() }) }
        }
    }
}

@Composable
private fun SmallThumb(b: Bitmap) {
    val img = remember(b) { b.asImageBitmap() }
    Image(img, contentDescription = stringResource(R.string.circled_area), modifier = Modifier.padding(end = 10.dp).size(36.dp).clip(RoundedCornerShape(8.dp)).background(Color.White))
}

@Composable
private fun HeaderButton(label: Int, onClick: () -> Unit, glyph: @Composable () -> Unit) {
    val text = stringResource(label)
    IconButton(onClick = onClick, modifier = Modifier.size(44.dp).semantics { contentDescription = text }) { glyph() }
}

@Composable
private fun ExpandGlyph(up: Boolean) {
    Canvas(Modifier.size(16.dp)) {
        val w = 2.dp.toPx()
        val y1 = if (up) size.height * 0.7f else size.height * 0.3f
        val y2 = if (up) size.height * 0.3f else size.height * 0.7f
        drawLine(Overlay.OnBar, Offset(0f, y1), Offset(size.width / 2, y2), w, StrokeCap.Round)
        drawLine(Overlay.OnBar, Offset(size.width / 2, y2), Offset(size.width, y1), w, StrokeCap.Round)
    }
}

@Composable
private fun BrowserGlyph() {
    Canvas(Modifier.size(16.dp)) {
        val w = 2.dp.toPx()
        drawLine(Overlay.OnBar, Offset(size.width * 0.4f, size.height * 0.6f), Offset(size.width, 0f), w, StrokeCap.Round)
        drawLine(Overlay.OnBar, Offset(size.width * 0.55f, 0f), Offset(size.width, 0f), w, StrokeCap.Round)
        drawLine(Overlay.OnBar, Offset(size.width, 0f), Offset(size.width, size.height * 0.45f), w, StrokeCap.Round)
        drawLine(Overlay.OnBar, Offset(size.width * 0.75f, size.height), Offset(0f, size.height), w, StrokeCap.Round)
        drawLine(Overlay.OnBar, Offset(0f, size.height), Offset(0f, size.height * 0.25f), w, StrokeCap.Round)
    }
}

@Composable
private fun CloseGlyphSmall() {
    Canvas(Modifier.size(14.dp)) {
        val w = 2.dp.toPx()
        drawLine(Overlay.OnBar, Offset(0f, 0f), Offset(size.width, size.height), w, StrokeCap.Round)
        drawLine(Overlay.OnBar, Offset(size.width, 0f), Offset(0f, size.height), w, StrokeCap.Round)
    }
}
