package com.graphix.studio.ui.editor

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.graphix.studio.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Compose approximation shown only until the engine's own swatch arrives. */
fun GradientDef.brush(): Brush {
    val s = (if (reverse) stops.map { it.copy(pos = 1 - it.pos) } else stops).sortedBy { it.pos }
    return Brush.horizontalGradient(colorStops = s.map { it.pos.toFloat() to Color(it.color) }.toTypedArray())
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GradientPanel(vm: EditorViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val g = vm.gradient
    var selColor by remember { mutableIntStateOf(0) }
    var selOpacity by remember { mutableIntStateOf(-1) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var saveName by remember { mutableStateOf<String?>(null) }

    // The preview is rendered by the engine (same interpolation as the canvas), debounced.
    LaunchedEffect(g) {
        delay(120)
        preview = vm.gradientSwatch(g, 480, 96)
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch {
            val f = vm.files.tempFile("gradients.json")
            f.writeText(vm.customGradientsJson())
            vm.files.copyToUri(f, uri)
            f.delete()
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val bytes = vm.files.readBytes(uri) ?: return@launch
            val n = vm.importGradients(bytes, vm.files.displayName(uri))
            android.widget.Toast.makeText(context, context.getString(R.string.imported_n, n), android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    Column(Modifier.padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
        Text(stringResource(R.string.gradient_editor), style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GradientStyle.entries.forEach { st ->
                FilterChip(g.style == st, { vm.gradient = g.copy(style = st) }, { Text(stringResource(styleLabel(st))) }, modifier = Modifier.testTag("gstyle_${st.id}"))
            }
        }
        Spacer(Modifier.height(8.dp))
        BitmapView(preview, Modifier.fillMaxWidth().height(72.dp).testTag("gradient_preview"), g.brush())
        Spacer(Modifier.height(4.dp))
        StopBar(
            g,
            selColor,
            selOpacity,
            onSelectColor = { selColor = it; selOpacity = -1 },
            onSelectOpacity = { selOpacity = it; selColor = -1 },
            // These run from a long-lived gesture handler: read the current gradient, not `g`.
            onMoveColor = { i, p -> val c = vm.gradient; if (i in c.stops.indices) vm.gradient = c.copy(stops = c.stops.toMutableList().also { it[i] = it[i].copy(pos = p) }) },
            onMoveOpacity = { i, p -> val c = vm.gradient; if (i in c.opacity.indices) vm.gradient = c.copy(opacity = c.opacity.toMutableList().also { it[i] = it[i].copy(pos = p) }) },
            onAddColor = { p ->
                val c = vm.gradient
                vm.gradient = c.copy(stops = c.stops + ColorStop(p, vm.foreground))
                selColor = c.stops.size
                selOpacity = -1
            },
            onAddOpacity = { p ->
                val c = vm.gradient
                vm.gradient = c.copy(opacity = c.opacity + OpacityStop(p, 100.0))
                selOpacity = c.opacity.size
                selColor = -1
            },
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.gradient_stops_hint), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            IconButton(
                enabled = (selColor >= 0 && g.stops.size > 2) || (selOpacity >= 0 && g.opacity.size > 1),
                onClick = {
                    if (selColor >= 0 && g.stops.size > 2) { vm.gradient = g.copy(stops = g.stops.filterIndexed { i, _ -> i != selColor }); selColor = 0 }
                    else if (selOpacity >= 0 && g.opacity.size > 1) { vm.gradient = g.copy(opacity = g.opacity.filterIndexed { i, _ -> i != selOpacity }); selOpacity = -1; selColor = 0 }
                },
            ) { Icon(Icons.Default.Delete, stringResource(R.string.delete_stop)) }
        }
        if (selColor in g.stops.indices) {
            val s = g.stops[selColor]
            HsvPicker(s.color, { c -> vm.gradient = vm.gradient.copy(stops = vm.gradient.stops.toMutableList().also { if (selColor in it.indices) it[selColor] = it[selColor].copy(color = c) }) })
            LabeledSlider(stringResource(R.string.location), (s.pos * 100).toFloat(), 0f..100f, { p -> vm.gradient = g.copy(stops = g.stops.toMutableList().also { it[selColor] = s.copy(pos = p / 100.0) }) }, "%")
        }
        if (selOpacity in g.opacity.indices) {
            val s = g.opacity[selOpacity]
            LabeledSlider(stringResource(R.string.opacity), s.opacity.toFloat(), 0f..100f, { v -> vm.gradient = g.copy(opacity = g.opacity.toMutableList().also { it[selOpacity] = s.copy(opacity = v.toDouble()) }) }, "%")
            LabeledSlider(stringResource(R.string.location), (s.pos * 100).toFloat(), 0f..100f, { p -> vm.gradient = g.copy(opacity = g.opacity.toMutableList().also { it[selOpacity] = s.copy(pos = p / 100.0) }) }, "%")
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.reverse), Modifier.weight(1f))
            Switch(g.reverse, { vm.gradient = g.copy(reverse = it) }, modifier = Modifier.testTag("gradient_reverse"))
        }
        LabeledSlider(stringResource(R.string.angle), g.angle.toFloat(), -180f..180f, { vm.gradient = g.copy(angle = it.toDouble()) }, "°")
        LabeledSlider(stringResource(R.string.scale), g.scale.toFloat(), 10f..150f, { vm.gradient = g.copy(scale = it.toDouble()) }, "%")

        SectionTitle(stringResource(R.string.apply))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = { vm.tool = Tool.GRADIENT; vm.panel = Panel.NONE }) { Text(stringResource(R.string.use_gradient_tool)) }
            OutlinedButton(onClick = { vm.gradientFillLayer() }, modifier = Modifier.testTag("gradient_fill_layer")) { Text(stringResource(R.string.gradient_fill_layer)) }
            OutlinedButton(onClick = { vm.gradientOverlay() }, modifier = Modifier.testTag("gradient_overlay")) { Text(stringResource(R.string.gradient_overlay)) }
        }

        SectionTitle(stringResource(R.string.presets))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            vm.customGradients.forEach { p ->
                PresetChip(p, onClick = { val c = vm.gradient; vm.gradient = p.copy(style = c.style, angle = c.angle, scale = c.scale, reverse = c.reverse); selColor = 0; selOpacity = -1 }, onLongClick = { vm.deleteCustomGradient(p) })
            }
            vm.gradientPresets.forEach { (_, p) ->
                PresetChip(p, onClick = { val c = vm.gradient; vm.gradient = p.copy(style = c.style, angle = c.angle, scale = c.scale, reverse = c.reverse); selColor = 0; selOpacity = -1 }, onLongClick = null)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistChip({ saveName = "" }, { Text(stringResource(R.string.save_custom)) }, leadingIcon = { Icon(Icons.Default.BookmarkAdd, null) })
            AssistChip({ importLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*")) }, { Text(stringResource(R.string.import_)) }, leadingIcon = { Icon(Icons.Default.FileOpen, null) })
            AssistChip({ exportLauncher.launch("gradients.json") }, { Text(stringResource(R.string.export)) }, leadingIcon = { Icon(Icons.Default.Save, null) })
        }
        Spacer(Modifier.height(24.dp))
    }

    saveName?.let { n ->
        var name by remember { mutableStateOf(n) }
        AlertDialog(
            onDismissRequest = { saveName = null },
            title = { Text(stringResource(R.string.save_custom)) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.name)) }) },
            confirmButton = { TextButton(onClick = { saveName = null; vm.saveCustomGradient(name) }) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton(onClick = { saveName = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

fun styleLabel(s: GradientStyle) = when (s) {
    GradientStyle.LINEAR -> R.string.g_linear
    GradientStyle.RADIAL -> R.string.g_radial
    GradientStyle.ANGLE -> R.string.g_angle
    GradientStyle.REFLECTED -> R.string.g_reflected
    GradientStyle.DIAMOND -> R.string.g_diamond
}

@Composable
private fun PresetChip(p: GradientDef, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(64.dp).pointerInput(p) {
        detectTapGestures(onTap = { onClick() }, onLongPress = { onLongClick?.invoke() })
    }) {
        Canvas(Modifier.size(56.dp, 28.dp)) { drawRect(p.brush()) }
        Text(p.name, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}

/** Opacity stops above the ramp, colour stops below; tap empty space to add, drag to move. */
@Composable
private fun StopBar(
    g: GradientDef,
    selColor: Int,
    selOpacity: Int,
    onSelectColor: (Int) -> Unit,
    onSelectOpacity: (Int) -> Unit,
    onMoveColor: (Int, Double) -> Unit,
    onMoveOpacity: (Int, Double) -> Unit,
    onAddColor: (Double) -> Unit,
    onAddOpacity: (Double) -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    var dragging by remember { mutableStateOf<Pair<Boolean, Int>?>(null) } // (isOpacity, index)
    val cur by rememberUpdatedState(g)
    val selC by rememberUpdatedState(onSelectColor)
    val selO by rememberUpdatedState(onSelectOpacity)
    val addC by rememberUpdatedState(onAddColor)
    val addO by rememberUpdatedState(onAddOpacity)
    val movC by rememberUpdatedState(onMoveColor)
    val movO by rememberUpdatedState(onMoveOpacity)
    Canvas(
        Modifier.fillMaxWidth().height(56.dp).testTag("gradient_stops")
            .pointerInput(Unit) {
                detectTapGestures { o ->
                    val t = (o.x / size.width).toDouble().coerceIn(0.0, 1.0)
                    val top = o.y < size.height / 2
                    val list = if (top) cur.opacity.map { it.pos } else cur.stops.map { it.pos }
                    val hit = list.indexOfFirst { abs(it - t) * size.width < 24 }
                    if (hit >= 0) { if (top) selO(hit) else selC(hit) } else { if (top) addO(t) else addC(t) }
                }
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { o ->
                        val t = (o.x / size.width).toDouble()
                        val top = o.y < size.height / 2
                        val list = if (top) cur.opacity.map { it.pos } else cur.stops.map { it.pos }
                        val hit = list.indexOfFirst { abs(it - t) * size.width < 28 }
                        dragging = if (hit >= 0) top to hit else null
                        if (hit >= 0) { if (top) selO(hit) else selC(hit) }
                    },
                    onDragEnd = { dragging = null },
                    onDragCancel = { dragging = null },
                ) { ch, _ ->
                    val d = dragging ?: return@detectDragGestures
                    val t = (ch.position.x / size.width).toDouble().coerceIn(0.0, 1.0)
                    if (d.first) movO(d.second, t) else movC(d.second, t)
                }
            },
    ) {
        val h = size.height
        drawRect(g.copy(reverse = false).brush(), Offset(0f, h * 0.3f), androidx.compose.ui.geometry.Size(size.width, h * 0.4f))
        g.opacity.forEachIndexed { i, s ->
            val x = (s.pos * size.width).toFloat()
            val p = Path().apply { moveTo(x, h * 0.3f); lineTo(x - 9f, h * 0.05f); lineTo(x + 9f, h * 0.05f); close() }
            drawPath(p, Color(1f, 1f, 1f, (s.opacity / 100.0).toFloat().coerceIn(0.15f, 1f)))
            drawPath(p, if (i == selOpacity) accent else Color.DarkGray, style = Stroke(if (i == selOpacity) 3f else 1.5f))
        }
        g.stops.forEachIndexed { i, s ->
            val x = (s.pos * size.width).toFloat()
            val p = Path().apply { moveTo(x, h * 0.7f); lineTo(x - 9f, h * 0.95f); lineTo(x + 9f, h * 0.95f); close() }
            drawPath(p, Color(s.color))
            drawPath(p, if (i == selColor) accent else Color.White, style = Stroke(if (i == selColor) 3f else 1.5f))
        }
    }
}
