package com.graphix.studio.ui.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.graphix.studio.engine.Frame
import com.graphix.studio.ui.CanvasBg
import com.graphix.studio.util.Fmt
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The document viewport: pan/zoom with two fingers, the active tool with one. */
@OptIn(FlowPreview::class)
@Composable
fun CanvasArea(vm: EditorViewModel, onTextRequest: (Float, Float) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val doc = vm.doc
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var fittedFor by remember { mutableStateOf(Triple(0, 0, IntSize.Zero)) }

    // Live gesture overlay (document coordinates).
    val points = remember { mutableStateListOf<FloatArray>() }
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragEnd by remember { mutableStateOf<Offset?>(null) }
    var live by remember { mutableStateOf<LiveTransform?>(null) }

    fun fit() {
        if (doc.width <= 0 || viewSize.width <= 0) return
        val s = min(viewSize.width * 0.92f / doc.width, viewSize.height * 0.92f / doc.height)
        scale = s
        offset = Offset((viewSize.width - doc.width * s) / 2f, (viewSize.height - doc.height * s) / 2f)
    }

    LaunchedEffect(doc.width, doc.height, viewSize) {
        val key = Triple(doc.width, doc.height, viewSize)
        if (key != fittedFor) {
            fittedFor = key
            fit()
        }
    }

    // Ask the engine for a frame of exactly the visible area at screen resolution.
    LaunchedEffect(Unit) {
        snapshotFlow { listOf(scale, offset, viewSize, vm.doc.revision, vm.doc.width, vm.doc.height) }
            .debounce(70)
            .collect {
                val d = vm.doc
                if (d.width <= 0 || viewSize.width <= 0) return@collect
                val x0 = max(0f, floor(-offset.x / scale)).toInt()
                val y0 = max(0f, floor(-offset.y / scale)).toInt()
                val x1 = min(d.width.toFloat(), ceil((viewSize.width - offset.x) / scale)).toInt()
                val y1 = min(d.height.toFloat(), ceil((viewSize.height - offset.y) / scale)).toInt()
                if (x1 <= x0 || y1 <= y0) return@collect
                val outW = max(1, ((x1 - x0) * scale).roundToInt())
                val outH = max(1, ((y1 - y0) * scale).roundToInt())
                vm.requestView(ViewRequest(x0, y0, x1, y1, outW, outH))
            }
    }

    fun toDoc(p: Offset) = Offset((p.x - offset.x) / scale, (p.y - offset.y) / scale)

    val tool = vm.tool
    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged { viewSize = it }
            .testTag("canvas")
            .pointerInput(tool, doc.width, doc.height) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var multi = false
                    val start = toDoc(down.position)
                    points.clear()
                    dragStart = start
                    dragEnd = start
                    val pan = tool == Tool.HAND
                    if (!pan) points.add(floatArrayOf(start.x, start.y, pressureOf(down)))
                    var lastCentroid = down.position
                    var lastSpan = 0f
                    val layerTransform = tool == Tool.MOVE && vm.twoFingerTransform && vm.doc.activeLayer != null
                    var tStartCentroid = down.position
                    var tStartSpan = 0f
                    var tStartAngle = 0f
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (pressed.size >= 2 && layerTransform) {
                            // Move tool: the fingers transform the active layer (pinch = scale,
                            // twist = rotate, drag = move) about where they first touched.
                            val c = centroid(pressed)
                            val ang = angleOf(pressed)
                            if (!multi) {
                                multi = true
                                points.clear()
                                dragStart = null
                                dragEnd = null
                                tStartCentroid = c
                                tStartSpan = span(pressed, c)
                                tStartAngle = ang
                            }
                            val sc = if (tStartSpan > 0f) (span(pressed, c) / tStartSpan).coerceIn(0.02f, 50f) else 1f
                            var rot = Math.toDegrees((ang - tStartAngle).toDouble()).toFloat()
                            while (rot > 180f) rot -= 360f
                            while (rot < -180f) rot += 360f
                            live = LiveTransform(toDoc(tStartCentroid), sc, rot, (c.x - tStartCentroid.x) / scale, (c.y - tStartCentroid.y) / scale)
                            event.changes.forEach { it.consume() }
                        } else if (pressed.size >= 2) {
                            if (!multi) {
                                multi = true
                                points.clear()
                                dragStart = null
                                dragEnd = null
                                lastCentroid = centroid(pressed)
                                lastSpan = span(pressed, lastCentroid)
                            }
                            val c = centroid(pressed)
                            val sp = span(pressed, c)
                            val zoom = if (lastSpan > 0f && sp > 0f) sp / lastSpan else 1f
                            val newScale = (scale * zoom).coerceIn(0.01f, 64f)
                            val k = newScale / scale
                            offset = Offset(c.x - (lastCentroid.x - offset.x) * k, c.y - (lastCentroid.y - offset.y) * k)
                            scale = newScale
                            lastCentroid = c
                            lastSpan = sp
                            event.changes.forEach { it.consume() }
                        } else if (!multi) {
                            val ch = pressed.first()
                            if (pan) {
                                offset += ch.position - ch.previousPosition
                            } else if (ch.positionChanged()) {
                                val p = toDoc(ch.position)
                                dragEnd = p
                                if (tool == Tool.BRUSH || tool == Tool.ERASER || tool == Tool.LASSO) {
                                    val last = points.lastOrNull()
                                    // Skip sub-pixel moves (fewer points, same stroke).
                                    if (last == null || hypot(p.x - last[0], p.y - last[1]) * scale >= 1.5f) points.add(floatArrayOf(p.x, p.y, pressureOf(ch)))
                                }
                            }
                            ch.consume()
                        }
                    }
                    if (!multi && !pan) {
                        val s = dragStart
                        val e = dragEnd
                        if (s != null && e != null) commitGesture(vm, tool, s, e, points.toList(), onTextRequest, context)
                    }
                    live?.let { vm.commitLiveTransform(it) }
                    live = null
                    points.clear()
                    dragStart = null
                    dragEnd = null
                }
            },
    ) {
        val frame = vm.frame
        val overview = vm.overview
        val accent = MaterialTheme.colorScheme.primary
        Canvas(Modifier.fillMaxSize()) {
            drawRect(CanvasBg)
            if (doc.width > 0) {
                val docRect = Rect(offset, Size(doc.width * scale, doc.height * scale))
                drawRect(Color.Black.copy(alpha = 0.35f), docRect.topLeft + Offset(3f, 4f), docRect.size)
                overview?.let { drawFrame(it, offset, scale, smooth = true) }
                frame?.let { drawFrame(it, offset, scale, smooth = scale < 2f) }
                drawRect(Color(0x55FFFFFF), docRect.topLeft, docRect.size, style = Stroke(1f))
                // Selection bounds (the engine's selection; marching ants are drawn as a dashed box).
                doc.selectionBounds?.takeIf { doc.hasSelection && it.size == 4 }?.let { b ->
                    val tl = Offset(offset.x + b[0] * scale, offset.y + b[1] * scale)
                    val sz = Size(b[2] * scale, b[3] * scale)
                    drawRect(Color.Black, tl, sz, style = Stroke(1.5f))
                    drawRect(Color.White, tl, sz, style = Stroke(1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))))
                }
                drawOverlay(vm, tool, points, dragStart, dragEnd, offset, scale, accent)
                live?.let { drawLiveTransform(it, vm.doc.active?.bounds ?: listOf(0, 0, doc.width, doc.height), offset, scale, accent) }
            }
        }
        live?.let { t ->
            Surface(Modifier.align(Alignment.TopCenter).padding(8.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), shape = MaterialTheme.shapes.small) {
                Text(
                    Fmt.ltr("${Fmt.percent(context, t.scale.toDouble())} · ${Fmt.int(context, t.rotationDeg.roundToInt())}° · Δ ${Fmt.int(context, t.dx.roundToInt())}, ${Fmt.int(context, t.dy.roundToInt())}"),
                    Modifier.padding(horizontal = 8.dp, vertical = 4.dp).testTag("live_transform"),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        if (dragStart != null && dragEnd != null && tool == Tool.MOVE) {
            val s = dragStart!!
            val e = dragEnd!!
            Surface(Modifier.align(Alignment.TopCenter).padding(8.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)) {
                Text(Fmt.ltr("Δ ${Fmt.int(context, (e.x - s.x).roundToInt())}, ${Fmt.int(context, (e.y - s.y).roundToInt())} px"), Modifier.padding(6.dp))
            }
        }
        Surface(
            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
            shape = MaterialTheme.shapes.small,
            onClick = { fit() },
        ) {
            Text(Fmt.percent(context, scale.toDouble()), Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** Angle (radians, screen space, clockwise-positive) of the line through the first two pointers. */
private fun angleOf(pressed: List<PointerInputChange>): Float {
    val a = pressed[0].position
    val b = pressed[1].position
    return kotlin.math.atan2(b.y - a.y, b.x - a.x)
}

/** Outline of the active layer's bounds as the live transform will place them. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLiveTransform(t: LiveTransform, b: List<Int>, offset: Offset, scale: Float, accent: Color) {
    val rad = Math.toRadians(t.rotationDeg.toDouble())
    val cs = kotlin.math.cos(rad).toFloat()
    val sn = kotlin.math.sin(rad).toFloat()
    fun map(x: Float, y: Float): Offset {
        val rx = (x - t.pivot.x) * t.scale
        val ry = (y - t.pivot.y) * t.scale
        val dx = t.pivot.x + rx * cs - ry * sn + t.dx
        val dy = t.pivot.y + rx * sn + ry * cs + t.dy
        return Offset(offset.x + dx * scale, offset.y + dy * scale)
    }
    val x0 = b[0].toFloat(); val y0 = b[1].toFloat(); val x1 = x0 + b[2]; val y1 = y0 + b[3]
    val corners = listOf(map(x0, y0), map(x1, y0), map(x1, y1), map(x0, y1))
    val path = androidx.compose.ui.graphics.Path().apply {
        moveTo(corners[0].x, corners[0].y)
        corners.drop(1).forEach { lineTo(it.x, it.y) }
        close()
    }
    drawPath(path, Color.Black, style = Stroke(3f))
    drawPath(path, accent, style = Stroke(1.5f))
    corners.forEach { drawCircle(Color.White, 6f, it); drawCircle(accent, 6f, it, style = Stroke(2f)) }
}

private fun pressureOf(c: PointerInputChange): Float = c.pressure.takeIf { it > 0f } ?: 1f

private fun centroid(cs: List<PointerInputChange>): Offset {
    var x = 0f
    var y = 0f
    cs.forEach { x += it.position.x; y += it.position.y }
    return Offset(x / cs.size, y / cs.size)
}

private fun span(cs: List<PointerInputChange>, c: Offset): Float = cs.map { (it.position - c).getDistance() }.average().toFloat()

private fun DrawScope.drawFrame(f: Frame, offset: Offset, scale: Float, smooth: Boolean) {
    val img = f.bitmap.asImageBitmap()
    val dst = IntOffset((offset.x + f.x0 * scale).roundToInt(), (offset.y + f.y0 * scale).roundToInt())
    val dstSize = IntSize(max(1, ((f.x1 - f.x0) * scale).roundToInt()), max(1, ((f.y1 - f.y0) * scale).roundToInt()))
    drawImage(img, IntOffset.Zero, IntSize(img.width, img.height), dst, dstSize, filterQuality = if (smooth) FilterQuality.Low else FilterQuality.None)
}

private fun DrawScope.drawOverlay(vm: EditorViewModel, tool: Tool, pts: List<FloatArray>, s: Offset?, e: Offset?, offset: Offset, scale: Float, accent: Color) {
    fun sc(p: Offset) = Offset(offset.x + p.x * scale, offset.y + p.y * scale)
    when (tool) {
        Tool.BRUSH, Tool.ERASER -> if (pts.size >= 1) {
            val path = Path()
            pts.forEachIndexed { i, p -> val q = sc(Offset(p[0], p[1])); if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }
            if (pts.size == 1) { val q = sc(Offset(pts[0][0], pts[0][1])); path.lineTo(q.x + 0.1f, q.y) }
            val color = if (tool == Tool.ERASER) Color.White.copy(alpha = 0.5f) else Color(vm.foreground).copy(alpha = (vm.brushOpacity * 0.85f).coerceIn(0.1f, 1f))
            drawPath(path, color, style = Stroke(width = max(1f, vm.brushSize * scale), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        Tool.LASSO -> if (pts.size >= 2) {
            val path = Path()
            pts.forEachIndexed { i, p -> val q = sc(Offset(p[0], p[1])); if (i == 0) path.moveTo(q.x, q.y) else path.lineTo(q.x, q.y) }
            path.close()
            drawPath(path, Color.White, style = Stroke(1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))))
        }
        Tool.RECT_SELECT, Tool.ELLIPSE_SELECT, Tool.CROP, Tool.SHAPE -> if (s != null && e != null) {
            val a = sc(s)
            val b = sc(e)
            val tl = Offset(min(a.x, b.x), min(a.y, b.y))
            val sz = Size(abs(b.x - a.x), abs(b.y - a.y))
            when {
                tool == Tool.SHAPE && vm.shapeKind == "line" -> drawLine(Color(vm.foreground), a, b, strokeWidth = max(1f, vm.brushSize / 4 * scale))
                tool == Tool.SHAPE && vm.shapeKind == "ellipse" -> drawOval(Color(vm.foreground).copy(alpha = 0.6f), tl, sz)
                tool == Tool.SHAPE -> drawRect(Color(vm.foreground).copy(alpha = 0.6f), tl, sz)
                tool == Tool.ELLIPSE_SELECT -> drawOval(Color.White, tl, sz, style = Stroke(1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))))
                tool == Tool.CROP -> {
                    drawRect(Color.Black.copy(alpha = 0.45f), Offset.Zero, Size(size.width, tl.y))
                    drawRect(Color.Black.copy(alpha = 0.45f), Offset(0f, tl.y + sz.height), Size(size.width, size.height - tl.y - sz.height))
                    drawRect(Color.Black.copy(alpha = 0.45f), Offset(0f, tl.y), Size(tl.x, sz.height))
                    drawRect(Color.Black.copy(alpha = 0.45f), Offset(tl.x + sz.width, tl.y), Size(size.width - tl.x - sz.width, sz.height))
                    drawRect(accent, tl, sz, style = Stroke(2f))
                }
                else -> drawRect(Color.White, tl, sz, style = Stroke(1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f))))
            }
        }
        Tool.GRADIENT, Tool.MOVE -> if (s != null && e != null) {
            drawLine(Color.Black, sc(s), sc(e), strokeWidth = 3f)
            drawLine(Color.White, sc(s), sc(e), strokeWidth = 1.5f)
            drawCircle(accent, 6f, sc(s))
            drawCircle(Color.White, 6f, sc(e))
        }
        else -> {}
    }
}

private fun commitGesture(vm: EditorViewModel, tool: Tool, s: Offset, e: Offset, pts: List<FloatArray>, onTextRequest: (Float, Float) -> Unit, context: android.content.Context) {
    val moved = hypot(e.x - s.x, e.y - s.y)
    when (tool) {
        Tool.BRUSH -> vm.stroke(pts, erase = false)
        Tool.ERASER -> vm.stroke(pts, erase = true)
        Tool.GRADIENT -> if (moved > 1f) vm.gradientDrag(s.x, s.y, e.x, e.y)
        Tool.BUCKET -> vm.bucket(e.x, e.y)
        Tool.RECT_SELECT -> vm.selectRect(s.x, s.y, e.x, e.y, ellipse = false)
        Tool.ELLIPSE_SELECT -> vm.selectRect(s.x, s.y, e.x, e.y, ellipse = true)
        Tool.LASSO -> vm.lasso(pts)
        Tool.MAGIC_WAND -> vm.magicWand(e.x, e.y)
        Tool.MOVE -> vm.move(e.x - s.x, e.y - s.y)
        Tool.TEXT -> onTextRequest(e.x, e.y)
        Tool.SHAPE -> vm.addShape(s.x, s.y, e.x, e.y)
        Tool.CROP -> if (moved > 2f) vm.crop(s.x, s.y, e.x, e.y)
        Tool.EYEDROPPER -> sampleColor(vm, e)?.let { vm.setForeground(it) }
        Tool.HAND -> {}
    }
}

/** Pick a colour from the displayed composite (the frame the engine rendered for the view). */
private fun sampleColor(vm: EditorViewModel, p: Offset): Int? {
    for (f in listOfNotNull(vm.frame, vm.overview)) {
        if (p.x < f.x0 || p.y < f.y0 || p.x >= f.x1 || p.y >= f.y1) continue
        val bx = ((p.x - f.x0) / (f.x1 - f.x0) * f.bitmap.width).toInt().coerceIn(0, f.bitmap.width - 1)
        val by = ((p.y - f.y0) / (f.y1 - f.y0) * f.bitmap.height).toInt().coerceIn(0, f.bitmap.height - 1)
        return f.bitmap.getPixel(bx, by) or (0xFF shl 24)
    }
    return null
}
