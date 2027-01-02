package app.circleselect.ui.overlay

import android.graphics.BlurMaskFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PathMeasure
import android.graphics.SweepGradient
import android.os.Build
import android.provider.Settings
import android.view.RoundedCorner
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import app.circleselect.core.Box as PxBox

/**
 * The soft blue-violet glow: a thin ring that follows the screen's own rounded
 * corners, with its colours travelling slowly round, and the same colours for the
 * circle you draw, the frame corners and the cutout's edge.
 */
object Glow {
    val Blue = Color(0xFF4796E3)
    val Violet = Color(0xFF9177C7)
    val Rose = Color(0xFFCA6673)

    /** Round the ring, so the colours meet without a seam. */
    private val ring = intArrayOf(Blue.toArgb(), Violet.toArgb(), Rose.toArgb(), Violet.toArgb(), Blue.toArgb())
    val line: List<Color> = listOf(Blue, Violet, Rose)

    /** One full turn of the colours. */
    const val TURN_MS = 8000

    /** A sweep of the ring colours round [center], turned by [degrees]. */
    fun sweep(center: Offset, degrees: Float): SweepGradient =
        SweepGradient(center.x, center.y, ring, null).apply {
            setLocalMatrix(Matrix().apply { setRotate(degrees, center.x, center.y) })
        }
}

/** Radii of the screen's corners in pixels: top left, top right, bottom right, bottom left. */
class ScreenCorners(val tl: Float, val tr: Float, val br: Float, val bl: Float)

/**
 * The display's own corner radii. Android 12 and newer report them; on Android 11, or
 * when a corner isn't reported, a radius of 28 dp is used, which suits most phones.
 */
@Composable
fun rememberScreenCorners(): ScreenCorners {
    val view = LocalView.current
    val fallback = with(LocalDensity.current) { 28.dp.toPx() }
    var corners by remember { mutableStateOf(ScreenCorners(fallback, fallback, fallback, fallback)) }
    LaunchedEffect(view) {
        withFrameNanos { }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val insets = view.rootWindowInsets ?: return@LaunchedEffect
            fun r(pos: Int) = insets.getRoundedCorner(pos)?.radius?.toFloat() ?: fallback
            corners = ScreenCorners(
                r(RoundedCorner.POSITION_TOP_LEFT), r(RoundedCorner.POSITION_TOP_RIGHT),
                r(RoundedCorner.POSITION_BOTTOM_RIGHT), r(RoundedCorner.POSITION_BOTTOM_LEFT),
            )
        }
    }
    return corners
}

/** True when the system's Remove animations setting is on (animator duration scale 0). */
@Composable
fun rememberReducedMotion(): Boolean {
    val ctx = LocalContext.current
    return remember {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
}

/** The angle the ring colours have turned to, in degrees. Still when animations are off. */
@Composable
fun rememberGlowTurn(reduced: Boolean): State<Float> {
    if (reduced) return rememberUpdatedState(0f)
    val t = rememberInfiniteTransition(label = "glow")
    return t.animateFloat(0f, 360f, infiniteRepeatable(tween(Glow.TURN_MS, easing = LinearEasing), RepeatMode.Restart), label = "turn")
}

/** Where the scanning band is over the frame, 0 to 1, looping while MobileSAM works. */
@Composable
fun rememberScan(reduced: Boolean): State<Float> {
    if (reduced) return rememberUpdatedState(0.5f)
    val t = rememberInfiniteTransition(label = "scan")
    return t.animateFloat(0f, 1f, infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart), label = "band")
}

private fun strokePaint(width: Float, blur: Float, alpha: Int, shader: android.graphics.Shader) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeWidth = width
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
    this.shader = shader
    this.alpha = alpha
    if (blur > 0f) maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
}

/** Draws [path] as a thin glowing line: a soft wide blur under a crisp line. */
private fun DrawScope.glowPath(path: android.graphics.Path, degrees: Float, line: Float, glow: Float, alpha: Float = 1f) {
    val shader = Glow.sweep(center, degrees)
    drawIntoCanvas { c ->
        c.nativeCanvas.drawPath(path, strokePaint(glow, glow * 1.1f, (140 * alpha).toInt(), shader))
        c.nativeCanvas.drawPath(path, strokePaint(line, 0f, (255 * alpha).toInt(), shader))
    }
}

/** The ring round the whole screen, inside its rounded corners. */
fun DrawScope.drawScreenRing(corners: ScreenCorners, degrees: Float) {
    val w = 2.5.dp.toPx()
    val inset = w / 2 + 1.dp.toPx()
    fun cr(r: Float) = (r - inset).coerceAtLeast(0f).let { CornerRadius(it, it) }
    val rr = RoundRect(
        left = inset, top = inset, right = size.width - inset, bottom = size.height - inset,
        topLeftCornerRadius = cr(corners.tl), topRightCornerRadius = cr(corners.tr),
        bottomRightCornerRadius = cr(corners.br), bottomLeftCornerRadius = cr(corners.bl),
    )
    val path = Path().apply { addRoundRect(rr) }.asAndroidPath()
    glowPath(path, degrees, w, 7.dp.toPx())
}

/** The circle being drawn, as a thin glowing line with a bright tip. */
fun DrawScope.drawGlowStroke(points: List<Offset>, degrees: Float) {
    if (points.size < 2) return
    val p = android.graphics.Path().apply {
        moveTo(points[0].x, points[0].y)
        for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
    }
    glowPath(p, degrees, 2.5.dp.toPx(), 7.dp.toPx())
    drawCircle(Color.White.copy(alpha = 0.95f), 4.dp.toPx(), points.last())
}

/** Glowing corner marks round a frame (view pixels). */
fun DrawScope.drawGlowCorners(l: Float, t: Float, r: Float, b: Float, degrees: Float) {
    val len = 26.dp.toPx()
    val p = android.graphics.Path()
    fun corner(x: Float, y: Float, dx: Float, dy: Float) {
        p.moveTo(x + dx * len, y); p.lineTo(x, y); p.lineTo(x, y + dy * len)
    }
    corner(l, t, 1f, 1f); corner(r, t, -1f, 1f); corner(l, b, 1f, -1f); corner(r, b, -1f, -1f)
    glowPath(p, degrees, 3.dp.toPx(), 6.dp.toPx())
}

/** A light band sweeping down [area] (view pixels) while the object is being found. */
fun DrawScope.drawScanBand(area: PxBox, s: Float, at: Float) {
    val l = area.left * s; val t = area.top * s; val r = area.right * s; val b = area.bottom * s
    val band = 70.dp.toPx()
    val y = t - band + (b - t + band) * at
    clipRect(l, t, r, b) {
        drawRect(
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = 0.10f), Color.White.copy(alpha = 0.28f)), startY = y, endY = y + band),
            topLeft = Offset(l, y), size = Size(r - l, band),
        )
        drawRect(Brush.horizontalGradient(Glow.line, startX = l, endX = r), topLeft = Offset(l, y + band - 1.dp.toPx()), size = Size(r - l, 2.dp.toPx()))
    }
}

/** The cutout's edge loops as paths, in view pixels. */
fun outlinePaths(loops: List<FloatArray>, left: Float, top: Float, s: Float): List<android.graphics.Path> = loops.map { loop ->
    android.graphics.Path().apply {
        for (i in loop.indices step 2) {
            val x = (left + loop[i]) * s
            val y = (top + loop[i + 1]) * s
            if (i == 0) moveTo(x, y) else lineTo(x, y)
        }
        close()
    }
}

/** Draws the first [part] (0 to 1) of each edge loop, with a spark at the leading end. */
fun DrawScope.drawTracedEdge(paths: List<android.graphics.Path>, part: Float, degrees: Float, alpha: Float = 1f) {
    if (part <= 0f) return
    val pm = PathMeasure()
    val pos = FloatArray(2)
    for (p in paths) {
        pm.setPath(p, true)
        val len = pm.length
        if (len <= 0f) continue
        val seg = android.graphics.Path()
        pm.getSegment(0f, len * part.coerceIn(0f, 1f), seg, true)
        glowPath(seg, degrees, 2.dp.toPx(), 6.dp.toPx(), alpha)
        if (part < 1f && pm.getPosTan(len * part, pos, null)) {
            drawCircle(Color.White, 3.dp.toPx(), Offset(pos[0], pos[1]))
            drawCircle(Glow.Violet.copy(alpha = 0.5f), 7.dp.toPx(), Offset(pos[0], pos[1]))
        }
    }
}
