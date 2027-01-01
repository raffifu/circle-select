package app.circleselect.ui.overlay

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.circleselect.R
import app.circleselect.core.Box as PxBox
import app.circleselect.engine.ModelState
import app.circleselect.ui.theme.Overlay
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class Phase { UP, MOVED }

/** What a touch that starts on a handle or a frame corner moves. */
private sealed interface Grab {
    data class SelectionEnd(val start: Boolean) : Grab
    data class Corner(val left: Boolean, val top: Boolean) : Grab
}

@Composable
fun OverlayScreen(vm: OverlayViewModel, onClose: () -> Unit) {
    val shot = vm.screenshot
    LaunchedEffect(vm.finished) { if (vm.finished) onClose() }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val density = LocalDensity.current
        val viewW = constraints.maxWidth.toFloat()
        // Screenshot pixels → view pixels. The overlay fills the display, so this is about 1.
        val s = if (shot != null) viewW / shot.width else 1f
        val slopPx = with(density) { 24.dp.toPx() } / s
        val image = remember(shot) { shot?.asImageBitmap() }
        val stroke = remember { mutableStateListOf<Offset>() }
        var liveFrame by remember { mutableStateOf<PxBox?>(null) }
        val frame = liveFrame ?: vm.frame
        val cutState = vm.cut
        val selBoxes = vm.selectionBoxes()

        Canvas(
            Modifier
                .fillMaxSize()
                .semantics { contentDescription = "Screenshot" }
                .pointerInput(shot) {
                    if (shot == null) return@pointerInput
                    val grabSlop = 32.dp.toPx()
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val start = down.position
                        val grab = hitGrab(vm, liveFrame ?: vm.frame, start, s, grabSlop)
                        if (grab != null) {
                            down.consume()
                            var f = vm.frame
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                if (!ch.pressed) break
                                ch.consume()
                                val x = ch.position.x / s
                                val y = ch.position.y / s
                                when (grab) {
                                    is Grab.SelectionEnd -> vm.onHandleDrag(grab.start, x, y, slopPx)
                                    is Grab.Corner -> f?.let { old ->
                                        f = moveCorner(old, grab, x, y, 48.dp.toPx() / s, shot.width, shot.height)
                                        liveFrame = f
                                    }
                                }
                            }
                            if (grab is Grab.Corner) {
                                f?.let { vm.frameOn(it) }
                                liveFrame = null
                            }
                            return@awaitEachGesture
                        }
                        val touchSlop = viewConfiguration.touchSlop
                        var last = start
                        val phase = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            while (true) {
                                val ev = awaitPointerEvent()
                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull Phase.UP
                                last = ch.position
                                if (!ch.pressed) return@withTimeoutOrNull Phase.UP
                                if ((ch.position - start).getDistance() > touchSlop) return@withTimeoutOrNull Phase.MOVED
                            }
                            @Suppress("UNREACHABLE_CODE")
                            Phase.UP
                        }
                        when (phase) {
                            Phase.UP -> vm.onTap(start.x / s, start.y / s, slopPx)
                            null -> {
                                // Long press: on a word it starts a selection that follows the finger.
                                val onWord = vm.onLongPress(start.x / s, start.y / s, slopPx)
                                if (onWord) {
                                    while (true) {
                                        val ev = awaitPointerEvent()
                                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                        if (!ch.pressed) break
                                        ch.consume()
                                        vm.onLongDrag(ch.position.x / s, ch.position.y / s, slopPx)
                                    }
                                } else {
                                    stroke.clear(); stroke += start
                                    drawStroke(stroke)
                                    vm.onStroke(stroke.map { it.x / s to it.y / s }, 40.dp.toPx() / s)
                                    stroke.clear()
                                }
                            }
                            Phase.MOVED -> {
                                stroke.clear(); stroke += start; stroke += last
                                drawStroke(stroke)
                                vm.onStroke(stroke.map { it.x / s to it.y / s }, 40.dp.toPx() / s)
                                stroke.clear()
                            }
                        }
                    }
                },
        ) {
            if (image != null) {
                drawImage(image, dstSize = IntSize((image.width * s).roundToInt(), (image.height * s).roundToInt()))
            }
            val showCut = vm.showCutout && cutState is CutState.Ready
            when {
                showCut -> {
                    val c = (cutState as CutState.Ready)
                    drawRect(Overlay.VeilDeep)
                    drawCutout(c, s)
                }
                frame != null -> {
                    drawVeilAround(frame, s)
                    drawCorners(frame, s, if (cutState == CutState.Working && vm.showCutout) Overlay.Accent else Color.White)
                }
                else -> {
                    if (vm.textMode) drawRect(Color(0x33000000))
                    if (vm.textMode || vm.text == TextState.Reading) {
                        (vm.text as? TextState.Ready)?.ocr?.lines?.forEach { l ->
                            drawRoundRect(Color(0x294C8DF6), topLeft = Offset(l.box.left * s, l.box.top * s), size = Size(l.box.width * s, l.box.height * s))
                        }
                    }
                }
            }
            if (!showCut) {
                selBoxes.forEach { b ->
                    drawRect(Overlay.Selection, topLeft = Offset(b.left * s, b.top * s), size = Size(b.width * s, b.height * s))
                }
                if (selBoxes.isNotEmpty()) {
                    val r = 7.dp.toPx()
                    val first = selBoxes.first()
                    val last = selBoxes.last()
                    drawCircle(Overlay.Handle, r, Offset(first.left * s, first.bottom * s + r))
                    drawCircle(Overlay.Handle, r, Offset(last.right * s, last.bottom * s + r))
                }
            }
            if (stroke.size > 1) {
                val path = Path().apply {
                    moveTo(stroke[0].x, stroke[0].y)
                    for (i in 1 until stroke.size) lineTo(stroke[i].x, stroke[i].y)
                }
                drawPath(path, Overlay.Accent.copy(alpha = 0.35f), style = Stroke(14.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(path, Color.White, style = Stroke(4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            if (frame == null && selBoxes.isEmpty() && !vm.showCutout && shot != null) {
                drawRect(Overlay.Accent, style = Stroke(3.dp.toPx()))
            }
        }

        // ---- floating controls ----
        val nothingPicked = frame == null && vm.selection == null && !vm.showCutout
        SmallRound(Modifier.align(Alignment.TopStart).padding(14.dp), R.string.close, onClose) { CloseGlyph() }

        if (vm.selection != null && !vm.showCutout && selBoxes.isNotEmpty()) {
            val top = selBoxes.minOf { it.top } * s
            val bottom = selBoxes.maxOf { it.bottom } * s
            val y = with(density) {
                if (top > 96.dp.toPx()) top - 64.dp.toPx() else bottom + 28.dp.toPx()
            }
            Pill(Modifier.offset { IntOffset(0, y.roundToInt()) }) {
                PillButton(if (vm.copied == Copied.TEXT) R.string.copied else R.string.copy, primary = true, onClick = vm::copyText)
                PillButton(R.string.select_all, onClick = vm::selectAll)
                PillButton(R.string.web_search, onClick = vm::searchText)
                More(listOf(R.string.share to vm::shareText))
            }
        }

        if (frame != null && liveFrame == null) {
            val top = frame.top * s
            val bottom = frame.bottom * s
            val viewH = constraints.maxHeight.toFloat()
            val y = with(density) {
                when {
                    bottom + 96.dp.toPx() < viewH - 90.dp.toPx() -> bottom + 16.dp.toPx()
                    top > 110.dp.toPx() -> top - 64.dp.toPx()
                    else -> viewH - 170.dp.toPx()
                }
            }
            Pill(Modifier.offset { IntOffset(0, y.roundToInt()) }) {
                when {
                    vm.showCutout && cutState == CutState.Working -> {
                        CircularProgressIndicator(Modifier.padding(start = 14.dp).size(20.dp), color = Overlay.Accent, strokeWidth = 3.dp)
                        Text(stringResource(R.string.removing_background), color = Overlay.OnBar, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 10.dp))
                        PillButton(R.string.cancel, onClick = vm::cancelCut)
                    }
                    vm.showCutout && cutState is CutState.Ready -> {
                        PillButton(if (vm.copied == Copied.CUTOUT) R.string.copied else R.string.copy_cutout, primary = true, onClick = vm::copyCutout)
                        PillButton(R.string.show_original, tonal = true, onClick = vm::showOriginal)
                        More(listOf(R.string.share to vm::shareImage, R.string.save to vm::saveImage))
                    }
                    else -> {
                        PillButton(if (vm.copied == Copied.IMAGE) R.string.copied else R.string.copy_image, primary = true, onClick = vm::copyImage)
                        PillButton(R.string.remove_background, tonal = true, onClick = vm::removeBackground)
                        More(listOf(R.string.share to vm::shareImage, R.string.save to vm::saveImage))
                    }
                }
            }
        } else if (frame == null && vm.showCutout) {
            // A tapped object: the cutout has no frame, so its bar sits near the bottom.
            val y = with(density) { constraints.maxHeight - 170.dp.toPx() }
            Pill(Modifier.offset { IntOffset(0, y.roundToInt()) }) {
                if (cutState is CutState.Ready) {
                    PillButton(if (vm.copied == Copied.CUTOUT) R.string.copied else R.string.copy_cutout, primary = true, onClick = vm::copyCutout)
                    PillButton(R.string.show_original, tonal = true, onClick = vm::showOriginal)
                    More(listOf(R.string.share to vm::shareImage, R.string.save to vm::saveImage))
                } else {
                    CircularProgressIndicator(Modifier.padding(start = 14.dp).size(20.dp), color = Overlay.Accent, strokeWidth = 3.dp)
                    Text(stringResource(R.string.removing_background), color = Overlay.OnBar, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(horizontal = 10.dp))
                    PillButton(R.string.cancel, onClick = vm::cancelCut)
                }
            }
        }

        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            vm.note?.let { n -> NoteCard(n, onAction = { vm.noteAction(it, onClose) }, onDismiss = vm::dismissNote) }
            if (nothingPicked && vm.note == null && shot != null && !vm.blocked) {
                val hint = when {
                    vm.text == TextState.Reading -> R.string.scanning_text
                    vm.textMode -> R.string.hint_text_mode
                    else -> R.string.hint_ready
                }
                Text(
                    stringResource(hint), color = Overlay.OnBar, fontSize = 14.sp,
                    modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(Overlay.Bar.copy(alpha = 0.88f)).padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            if (nothingPicked && shot != null && !vm.blocked) {
                Row(
                    Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(32.dp)).background(Overlay.Bar).padding(horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PillButton(R.string.select_text, tonal = vm.textMode, onClick = vm::toggleTextMode)
                    PillButton(R.string.whole_screen, onClick = vm::wholeScreen)
                }
            }
        }

        vm.sheet?.let { sh -> ModelSheet(vm, sh) }
    }
}

// ---- gestures helpers ----

private fun hitGrab(vm: OverlayViewModel, frame: PxBox?, p: Offset, s: Float, slop: Float): Grab? {
    if (!vm.showCutout) {
        val boxes = vm.selectionBoxes()
        if (boxes.isNotEmpty()) {
            val first = boxes.first()
            val last = boxes.last()
            val r = slop
            if ((p - Offset(first.left * s, first.bottom * s + 10f)).getDistance() < r) return Grab.SelectionEnd(start = true)
            if ((p - Offset(last.right * s, last.bottom * s + 10f)).getDistance() < r) return Grab.SelectionEnd(start = false)
        }
        if (frame != null) {
            for (left in listOf(true, false)) for (top in listOf(true, false)) {
                val c = Offset((if (left) frame.left else frame.right) * s, (if (top) frame.top else frame.bottom) * s)
                if ((p - c).getDistance() < slop * 1.3f) return Grab.Corner(left, top)
            }
        }
    }
    return null
}

private fun moveCorner(f: PxBox, g: Grab.Corner, x: Float, y: Float, minSide: Float, w: Int, h: Int): PxBox {
    val cx = x.coerceIn(0f, w.toFloat())
    val cy = y.coerceIn(0f, h.toFloat())
    val l = if (g.left) min(cx, f.right - minSide) else f.left
    val r = if (g.left) f.right else max(cx, f.left + minSide)
    val t = if (g.top) min(cy, f.bottom - minSide) else f.top
    val b = if (g.top) f.bottom else max(cy, f.top + minSide)
    return PxBox(l, t, r, b)
}

/** Follows the finger until it lifts, adding points to [points] (drawn live). */
private suspend fun androidx.compose.ui.input.pointer.AwaitPointerEventScope.drawStroke(points: MutableList<Offset>) {
    while (true) {
        val ev = awaitPointerEvent()
        val ch = ev.changes.firstOrNull() ?: break
        if (!ch.pressed) break
        ch.consume()
        points += ch.position
    }
}

// ---- drawing ----

private fun DrawScope.drawVeilAround(f: PxBox, s: Float) {
    val l = f.left * s; val t = f.top * s; val r = f.right * s; val b = f.bottom * s
    drawRect(Overlay.Veil, Offset.Zero, Size(size.width, t))
    drawRect(Overlay.Veil, Offset(0f, b), Size(size.width, size.height - b))
    drawRect(Overlay.Veil, Offset(0f, t), Size(l, b - t))
    drawRect(Overlay.Veil, Offset(r, t), Size(size.width - r, b - t))
}

private fun DrawScope.drawCorners(f: PxBox, s: Float, color: Color) {
    val len = 28.dp.toPx()
    val w = 4.dp.toPx()
    val l = f.left * s; val t = f.top * s; val r = f.right * s; val b = f.bottom * s
    val st = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round)
    fun corner(x: Float, y: Float, dx: Float, dy: Float) {
        val p = Path().apply { moveTo(x + dx * len, y); lineTo(x, y); lineTo(x, y + dy * len) }
        drawPath(p, color, style = st)
    }
    corner(l, t, 1f, 1f); corner(r, t, -1f, 1f); corner(l, b, 1f, -1f); corner(r, b, -1f, -1f)
}

private fun DrawScope.drawCutout(c: CutState.Ready, s: Float) {
    val img = c.bitmap.asImageBitmap()
    val x = (c.cutout.bounds.left * s).roundToInt()
    val y = (c.cutout.bounds.top * s).roundToInt()
    val size = IntSize((c.cutout.bounds.width * s).roundToInt().coerceAtLeast(1), (c.cutout.bounds.height * s).roundToInt().coerceAtLeast(1))
    // A thin white outline, then the object on top.
    val d = 2.dp.toPx().roundToInt().coerceAtLeast(1)
    for ((dx, dy) in listOf(-d to 0, d to 0, 0 to -d, 0 to d, -d to -d, d to d, -d to d, d to -d)) {
        drawImage(img, dstOffset = IntOffset(x + dx, y + dy), dstSize = size, colorFilter = ColorFilter.tint(Color.White, BlendMode.SrcIn))
    }
    drawImage(img, dstOffset = IntOffset(x, y), dstSize = size)
}

// ---- controls ----

@Composable
private fun Pill(modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Surface(color = Overlay.Bar, shape = RoundedCornerShape(26.dp), shadowElevation = 8.dp) {
            Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun PillButton(label: Int, primary: Boolean = false, tonal: Boolean = false, onClick: () -> Unit) {
    val colors = when {
        primary -> ButtonDefaults.buttonColors(containerColor = Overlay.Accent, contentColor = Overlay.OnAccent)
        tonal -> ButtonDefaults.buttonColors(containerColor = Overlay.Tonal, contentColor = Overlay.OnBar)
        else -> ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = Overlay.OnBar)
    }
    Button(
        onClick = onClick,
        colors = colors,
        shape = CircleShape,
        modifier = Modifier.height(44.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp),
        elevation = null,
    ) {
        Text(stringResource(label), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun More(items: List<Pair<Int, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.size(44.dp).semantics { contentDescription = "More" }) {
            DotsGlyph()
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            items.forEach { (label, action) ->
                DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { open = false; action() })
            }
        }
    }
}

@Composable
private fun SmallRound(modifier: Modifier, label: Int, onClick: () -> Unit, glyph: @Composable () -> Unit) {
    val text = stringResource(label)
    Box(
        modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(Overlay.Bar.copy(alpha = 0.8f))
            .clickable(onClick = onClick)
            .semantics { contentDescription = text },
        contentAlignment = Alignment.Center,
    ) { glyph() }
}

@Composable
private fun CloseGlyph() {
    Canvas(Modifier.size(18.dp)) {
        val w = 2.dp.toPx()
        drawLine(Color.White, Offset(0f, 0f), Offset(size.width, size.height), w, StrokeCap.Round)
        drawLine(Color.White, Offset(size.width, 0f), Offset(0f, size.height), w, StrokeCap.Round)
    }
}

@Composable
private fun DotsGlyph() {
    Canvas(Modifier.size(18.dp)) {
        val r = 1.8.dp.toPx()
        for (i in 0..2) drawCircle(Overlay.OnBar, r, Offset(size.width / 2, size.height * (0.15f + 0.35f * i)))
    }
}

@Composable
private fun NoteCard(n: Note, onAction: (NoteAction) -> Unit, onDismiss: () -> Unit) {
    Surface(
        color = Overlay.BarRaised, shape = RoundedCornerShape(16.dp), shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth().clickable(
            interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss,
        ),
    ) {
        Row(Modifier.padding(start = 12.dp, end = 6.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            n.thumb?.let { Thumb(it) }
            Column(Modifier.weight(1f)) {
                Text(stringResource(n.title), color = Color(0xFFF1F0F4), fontSize = 15.sp, fontWeight = FontWeight.Medium)
                val detail = n.detail ?: n.detailRes?.let { stringResource(it) }
                detail?.let { Text(it, color = Overlay.OnBarMuted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
            }
            val label = when (n.action) {
                NoteAction.DOWNLOAD_TEXT -> R.string.download
                NoteAction.COPY_PLAIN -> R.string.copy_image
                NoteAction.CLOSE -> R.string.close
                null -> R.string.done
            }
            TextButton(onClick = { n.action?.let(onAction) ?: onDismiss() }) {
                Text(stringResource(label), color = Overlay.Accent)
            }
        }
    }
}

@Composable
private fun Thumb(b: Bitmap) {
    val img = remember(b) { b.asImageBitmap() }
    Box(
        Modifier.padding(end = 12.dp).size(48.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFE6E7EB)),
        contentAlignment = Alignment.Center,
    ) {
        Image(img, contentDescription = null, modifier = Modifier.size(44.dp))
    }
}

@Composable
private fun ModelSheet(vm: OverlayViewModel, sheet: Sheet) {
    val cutout = sheet == Sheet.CUTOUT_MODEL
    val pack = if (cutout) app.circleselect.core.models.ModelPacks.CUTOUT else app.circleselect.core.models.ModelPacks.TEXT
    val state by remember(pack) { vm.models.state(pack) }.collectAsState()
    val mb = ((pack.downloadBytes + 512 * 1024) / (1024 * 1024)).toInt()
    Box(
        Modifier.fillMaxSize().background(Color(0x59000000)).clickable(
            interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = vm::dismissSheet,
        ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(color = Overlay.BarRaised, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), modifier = Modifier.fillMaxWidth().clickable(
            interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {},
        )) {
            Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 36.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(if (cutout) R.string.sheet_title else R.string.sheet_text_title), color = Color(0xFFF1F0F4), fontSize = 22.sp)
                Text(stringResource(if (cutout) R.string.sheet_body else R.string.sheet_text_body, mb), color = Overlay.OnBarMuted, fontSize = 15.sp)
                val st = state
                if (st is ModelState.Downloading) {
                    LinearProgressIndicator(progress = { if (st.total > 0) st.done.toFloat() / st.total else 0f }, modifier = Modifier.fillMaxWidth(), color = Overlay.Accent)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = vm::dismissSheet) { Text(stringResource(R.string.not_now), color = Overlay.Accent) }
                    Spacer(Modifier.width(8.dp))
                    if (st !is ModelState.Downloading) Button(
                        onClick = { vm.download(sheet) },
                        colors = ButtonDefaults.buttonColors(containerColor = Overlay.Accent, contentColor = Overlay.OnAccent),
                    ) { Text(stringResource(R.string.download)) }
                }
            }
        }
    }
}
