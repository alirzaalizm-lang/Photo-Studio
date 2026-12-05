package com.graphix.studio.ui.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.graphix.studio.R
import com.graphix.studio.engine.json
import com.graphix.studio.util.Fmt
import kotlinx.coroutines.launch

val BLEND_MODES = listOf(
    "Normal", "Dissolve", "Darken", "Multiply", "Color Burn", "Linear Burn", "Lighten", "Screen", "Color Dodge", "Linear Dodge (Add)",
    "Overlay", "Soft Light", "Hard Light", "Vivid Light", "Linear Light", "Pin Light", "Difference", "Exclusion", "Subtract", "Divide",
    "Hue", "Saturation", "Color", "Luminosity",
)

@Composable
fun LayersPanel(vm: EditorViewModel) {
    val context = LocalContext.current
    var renaming by remember { mutableStateOf<LayerNode?>(null) }
    Column(Modifier.padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.layers), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = { vm.newLayer() }, modifier = Modifier.testTag("layer_new")) { Icon(Icons.Default.Add, stringResource(R.string.new_layer)) }
            IconButton(onClick = { vm.duplicateLayer() }, modifier = Modifier.testTag("layer_dup")) { Icon(Icons.Default.ContentCopy, stringResource(R.string.duplicate)) }
            IconButton(onClick = { vm.moveLayer(true) }) { Icon(Icons.Default.ArrowUpward, stringResource(R.string.move_up)) }
            IconButton(onClick = { vm.moveLayer(false) }) { Icon(Icons.Default.ArrowDownward, stringResource(R.string.move_down)) }
            IconButton(onClick = { vm.mergeDown() }, modifier = Modifier.testTag("layer_merge")) { Icon(Icons.Default.MergeType, stringResource(R.string.merge_down)) }
            IconButton(onClick = { vm.deleteLayer() }, modifier = Modifier.testTag("layer_delete")) { Icon(Icons.Default.Delete, stringResource(R.string.delete)) }
        }
        vm.doc.active?.let { a ->
            var op by remember(a.id, a.opacity) { mutableFloatStateOf((a.opacity * 100).toFloat()) }
            LabeledSlider(stringResource(R.string.opacity), op, 0f..100f, { op = it }, "%", onDone = { vm.setLayerOpacity(a.id, op / 100.0) })
            var blendMenu by remember { mutableStateOf(false) }
            Box {
                OutlinedButton(onClick = { blendMenu = true }) { Text(stringResource(R.string.blend_mode) + ": " + a.blend) }
                DropdownMenu(blendMenu, onDismissRequest = { blendMenu = false }) {
                    BLEND_MODES.forEach { m -> DropdownMenuItem(text = { Text(m) }, onClick = { blendMenu = false; vm.setLayerBlend(a.id, m) }) }
                }
            }
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp).testTag("layer_list")) {
            items(vm.doc.layers, key = { it.id }) { l ->
                val active = l.id == vm.doc.activeLayer
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { vm.selectLayer(l.id) }
                        .padding(start = (8 + l.depth * 16).dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                        .testTag("layer_row_${l.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { vm.setLayerVisible(l.id, !l.visible) }, modifier = Modifier.size(36.dp)) {
                        Icon(if (l.visible) Icons.Default.Visibility else Icons.Default.VisibilityOff, stringResource(R.string.visibility))
                    }
                    Icon(kindIcon(l), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(l.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            l.blend + " · " + Fmt.percent(context, l.opacity) + (if (l.hasMask) " · " + stringResource(R.string.mask) else ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { renaming = l }, modifier = Modifier.size(36.dp)) { Icon(Icons.Default.Edit, stringResource(R.string.rename)) }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
    renaming?.let { l ->
        var name by remember { mutableStateOf(l.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.rename)) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { renaming = null; vm.renameLayer(l.id, name) }) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private fun kindIcon(l: LayerNode) = when {
    l.isGroup -> Icons.Default.Folder
    l.kind.contains("text", true) || l.kind.contains("type", true) -> Icons.Default.TextFields
    l.kind.contains("shape", true) -> Icons.Default.Category
    l.kind.contains("fill", true) -> Icons.Default.Gradient
    l.kind.contains("adjust", true) -> Icons.Default.Tune
    l.kind.contains("smart", true) -> Icons.Default.Inventory2
    else -> Icons.Default.Image
}

@Composable
fun ToolsPanel(vm: EditorViewModel) {
    Column(Modifier.padding(12.dp)) {
        Text(stringResource(R.string.tools), style = MaterialTheme.typography.titleMedium)
        TOOLS.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { t ->
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { vm.tool = t.tool; vm.panel = Panel.PROPERTIES }.padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(t.icon, null, tint = if (vm.tool == t.tool) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                        Text(stringResource(t.label), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PropertiesPanel(vm: EditorViewModel) {
    Column(Modifier.padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
        val def = TOOLS.first { it.tool == vm.tool }
        Text(stringResource(def.label), style = MaterialTheme.typography.titleMedium)
        when (vm.tool) {
            Tool.BRUSH, Tool.ERASER -> {
                BrushPresetRow(vm)
                LabeledSlider(stringResource(R.string.size), vm.brushSize, 1f..500f, { vm.brushSize = it }, "px")
                if (vm.brushPreset == null) {
                    LabeledSlider(stringResource(R.string.hardness), vm.brushHardness * 100, 0f..100f, { vm.brushHardness = it / 100 }, "%")
                }
                LabeledSlider(stringResource(R.string.opacity), vm.brushOpacity * 100, 1f..100f, { vm.brushOpacity = it / 100 }, "%")
                LabeledSlider(stringResource(R.string.flow), vm.brushFlow * 100, 1f..100f, { vm.brushFlow = it / 100 }, "%")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.pressure), Modifier.weight(1f))
                    Switch(vm.usePressure, { vm.usePressure = it })
                }
            }
            Tool.GRADIENT -> {
                Text(stringResource(R.string.gradient_tool_hint), style = MaterialTheme.typography.bodySmall)
                LabeledSlider(stringResource(R.string.opacity), vm.gradientOpacity, 1f..100f, { vm.gradientOpacity = it }, "%")
                Button(onClick = { vm.panel = Panel.GRADIENT }) { Text(stringResource(R.string.gradient_editor)) }
            }
            Tool.BUCKET -> {
                LabeledSlider(stringResource(R.string.tolerance), vm.tolerance, 0f..255f, { vm.tolerance = it })
                Row(verticalAlignment = Alignment.CenterVertically) { Text(stringResource(R.string.contiguous), Modifier.weight(1f)); Switch(vm.contiguous, { vm.contiguous = it }) }
                Row(verticalAlignment = Alignment.CenterVertically) { Text(stringResource(R.string.fill_with_pattern), Modifier.weight(1f)); Switch(vm.bucketPattern, { vm.bucketPattern = it }) }
            }
            Tool.RECT_SELECT, Tool.ELLIPSE_SELECT, Tool.LASSO, Tool.MAGIC_WAND -> {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("replace" to R.string.mode_replace, "add" to R.string.mode_add, "subtract" to R.string.mode_subtract, "intersect" to R.string.mode_intersect).forEach { (m, l) ->
                        FilterChip(vm.selectMode == m, { vm.selectMode = m }, { Text(stringResource(l)) })
                    }
                }
                if (vm.tool == Tool.MAGIC_WAND) {
                    LabeledSlider(stringResource(R.string.tolerance), vm.tolerance, 0f..255f, { vm.tolerance = it })
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(stringResource(R.string.contiguous), Modifier.weight(1f)); Switch(vm.contiguous, { vm.contiguous = it }) }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AssistChip({ vm.launch("select.all") }, { Text(stringResource(R.string.select_all)) })
                    AssistChip({ vm.launch("select.deselect") }, { Text(stringResource(R.string.deselect)) })
                    AssistChip({ vm.launch("select.inverse") }, { Text(stringResource(R.string.invert_selection)) })
                    AssistChip({ vm.launch("edit.clear") }, { Text(stringResource(R.string.clear_pixels)) })
                    AssistChip({ vm.launch("layer.new.layerViaCopy") }, { Text(stringResource(R.string.layer_via_copy)) })
                }
            }
            Tool.TEXT -> {
                Text(stringResource(R.string.text_tool_hint), style = MaterialTheme.typography.bodySmall)
                LabeledSlider(stringResource(R.string.text_size), vm.textSize, 6f..400f, { vm.textSize = it }, "pt")
                FontPicker(vm)
            }
            Tool.SHAPE -> {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("rect" to R.string.shape_rect, "roundedRect" to R.string.shape_rounded, "ellipse" to R.string.shape_ellipse, "triangle" to R.string.shape_triangle, "polygon" to R.string.shape_polygon, "star" to R.string.shape_star, "line" to R.string.shape_line).forEach { (k, l) ->
                        FilterChip(vm.shapeKind == k, { vm.shapeKind = k }, { Text(stringResource(l)) })
                    }
                }
                Text(stringResource(R.string.shape_hint), style = MaterialTheme.typography.bodySmall)
            }
            Tool.MOVE -> {
                Text(stringResource(R.string.move_hint), style = MaterialTheme.typography.bodySmall)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.two_finger_transform), Modifier.weight(1f))
                    Switch(vm.twoFingerTransform, { vm.twoFingerTransform = it }, modifier = Modifier.testTag("two_finger_transform"))
                }
                SectionTitle(stringResource(R.string.transform))
                var sx by remember { mutableFloatStateOf(100f) }
                var sy by remember { mutableFloatStateOf(100f) }
                var rot by remember { mutableFloatStateOf(0f) }
                LabeledSlider(stringResource(R.string.scale_x), sx, 1f..400f, { sx = it }, "%")
                LabeledSlider(stringResource(R.string.scale_y), sy, 1f..400f, { sy = it }, "%")
                LabeledSlider(stringResource(R.string.rotate), rot, -180f..180f, { rot = it }, "°")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { vm.transform(sx.toDouble(), sy.toDouble(), rot.toDouble()); sx = 100f; sy = 100f; rot = 0f }, modifier = Modifier.testTag("apply_transform")) { Text(stringResource(R.string.apply)) }
                    OutlinedButton(onClick = { vm.launch("edit.transform.flipHorizontal") }) { Text(stringResource(R.string.flip_h)) }
                    OutlinedButton(onClick = { vm.launch("edit.transform.flipVertical") }) { Text(stringResource(R.string.flip_v)) }
                }
            }
            Tool.CROP -> {
                Text(stringResource(R.string.crop_hint), style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    AssistChip({ vm.launch("image.imageRotation.90cw") }, { Text(stringResource(R.string.rotate_cw)) })
                    AssistChip({ vm.launch("image.imageRotation.90ccw") }, { Text(stringResource(R.string.rotate_ccw)) })
                    AssistChip({ vm.launch("image.imageRotation.flipCanvasHorizontal") }, { Text(stringResource(R.string.flip_canvas_h)) })
                    AssistChip({ vm.launch("image.trim") }, { Text(stringResource(R.string.trim)) })
                }
            }
            Tool.EYEDROPPER -> Text(stringResource(R.string.eyedropper_hint), style = MaterialTheme.typography.bodySmall)
            Tool.HAND -> Text(stringResource(R.string.hand_hint), style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(16.dp))
        TextButton(onClick = { vm.panel = Panel.TOOLS }) { Text(stringResource(R.string.all_tools)) }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
fun ColorPanel(vm: EditorViewModel) {
    var editingBg by remember { mutableStateOf(false) }
    val current = if (editingBg) vm.background else vm.foreground
    var hexText by remember(current) { mutableStateOf(hex(current)) }
    Column(Modifier.padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!editingBg, { editingBg = false }, { Text(stringResource(R.string.foreground)) }, leadingIcon = { ColorDot(vm.foreground, size = 18) {} })
            FilterChip(editingBg, { editingBg = true }, { Text(stringResource(R.string.background)) }, leadingIcon = { ColorDot(vm.background, size = 18) {} })
            IconButton(onClick = { vm.swapColors() }) { Icon(Icons.Default.SwapHoriz, stringResource(R.string.swap)) }
        }
        HsvPicker(current, { if (editingBg) vm.setBackground(it) else vm.setForeground(it) }, Modifier.padding(vertical = 8.dp))
        OutlinedTextField(
            hexText,
            { t -> hexText = t; parseHex(t)?.let { if (editingBg) vm.setBackground(it) else vm.setForeground(it) } },
            label = { Text("HEX") },
            singleLine = true,
            modifier = Modifier.testTag("hex_input"),
        )
        SectionTitle(stringResource(R.string.swatches))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SWATCHES.forEach { c -> ColorDot(c, c == current) { if (editingBg) vm.setBackground(c) else vm.setForeground(c) } }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun HistoryPanel(vm: EditorViewModel) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text(stringResource(R.string.history), style = MaterialTheme.typography.titleMedium)
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            itemsIndexed(vm.doc.history) { i, label ->
                val cur = i == vm.doc.historyCurrent
                Text(
                    label,
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                        .background(if (cur) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else Color.Transparent)
                        .clickable(enabled = i < vm.doc.historyCurrent) { vm.undoTo(i) }
                        .padding(10.dp),
                    color = if (i > vm.doc.historyCurrent) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Image › Adjustments and Filter menu commands (destructive on the active layer, undoable). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdjustPanel(vm: EditorViewModel) {
    var hue by remember { mutableFloatStateOf(0f) }
    var sat by remember { mutableFloatStateOf(0f) }
    var light by remember { mutableFloatStateOf(0f) }
    var bright by remember { mutableFloatStateOf(0f) }
    var contrast by remember { mutableFloatStateOf(0f) }
    var blur by remember { mutableFloatStateOf(4f) }
    var asLayer by remember { mutableStateOf(false) }
    fun adj(name: String, params: org.json.JSONObject = org.json.JSONObject()) {
        val id = if (asLayer && vm.has("layer.newAdjustmentLayer.$name")) "layer.newAdjustmentLayer.$name" else "image.adjustments.$name"
        vm.launch(id, params)
    }
    Column(Modifier.padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
        Text(stringResource(R.string.adjustments), style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) { Text(stringResource(R.string.as_adjustment_layer), Modifier.weight(1f)); Switch(asLayer, { asLayer = it }) }
        SectionTitle(stringResource(R.string.hue_saturation))
        LabeledSlider(stringResource(R.string.hue), hue, -180f..180f, { hue = it }, "°")
        LabeledSlider(stringResource(R.string.saturation), sat, -100f..100f, { sat = it })
        LabeledSlider(stringResource(R.string.lightness), light, -100f..100f, { light = it })
        Button(onClick = { adj("hueSaturation", json("hue" to hue.toDouble(), "saturation" to sat.toDouble(), "lightness" to light.toDouble())) }, modifier = Modifier.testTag("apply_hue")) { Text(stringResource(R.string.apply)) }
        SectionTitle(stringResource(R.string.brightness_contrast))
        LabeledSlider(stringResource(R.string.brightness), bright, -150f..150f, { bright = it })
        LabeledSlider(stringResource(R.string.contrast), contrast, -50f..100f, { contrast = it })
        Button(onClick = { adj("brightnessContrast", json("brightness" to bright.toDouble(), "contrast" to contrast.toDouble())) }) { Text(stringResource(R.string.apply)) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistChip({ adj("invert") }, { Text(stringResource(R.string.invert)) })
            AssistChip({ vm.launch("image.adjustments.desaturate") }, { Text(stringResource(R.string.desaturate)) })
        }
        SectionTitle(stringResource(R.string.filters))
        LabeledSlider(stringResource(R.string.radius), blur, 0.1f..100f, { blur = it }, "px", digits = 1)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistChip({ vm.launch("filter.blur.gaussianBlur", json("radius" to blur.toDouble())) }, { Text(stringResource(R.string.gaussian_blur)) }, modifier = Modifier.testTag("filter_blur"))
            AssistChip({ vm.launch("filter.sharpen.unsharpMask", json("radius" to blur.toDouble(), "amount" to 80)) }, { Text(stringResource(R.string.unsharp_mask)) })
            AssistChip({ vm.launch("filter.blur.motionBlur", json("distance" to blur.toDouble().coerceAtLeast(1.0) * 3)) }, { Text(stringResource(R.string.motion_blur)) })
            AssistChip({ vm.launch("filter.noise.addNoise", json("amount" to blur.toDouble() * 2)) }, { Text(stringResource(R.string.add_noise)) })
            AssistChip({ vm.launch("filter.pixelate.mosaic", json("cellSize" to blur.toDouble().coerceIn(2.0, 200.0))) }, { Text(stringResource(R.string.mosaic)) })
            AssistChip({ vm.launch("filter.stylize.emboss") }, { Text(stringResource(R.string.emboss)) })
            AssistChip({ vm.launch("filter.stylize.findEdges") }, { Text(stringResource(R.string.find_edges)) })
        }
        SectionTitle(stringResource(R.string.layer_effects))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistChip({ vm.launch("layer.layerStyle.stroke", json("size" to 4, "color" to hex(vm.foreground))) }, { Text(stringResource(R.string.fx_stroke)) })
            AssistChip({ vm.launch("layer.layerStyle.colorOverlay", json("color" to hex(vm.foreground))) }, { Text(stringResource(R.string.fx_color_overlay)) })
            if (vm.has("layer.layerStyle.dropShadow")) AssistChip({ vm.launch("layer.layerStyle.dropShadow", json("size" to 10, "distance" to 8, "opacity" to 60)) }, { Text(stringResource(R.string.fx_drop_shadow)) })
            AssistChip({ vm.launch("layer.layerStyle.innerShadow") }, { Text(stringResource(R.string.fx_inner_shadow)) })
            AssistChip({ vm.launch("layer.layerStyle.clear") }, { Text(stringResource(R.string.fx_clear)) })
        }
        Spacer(Modifier.height(24.dp))
    }
}

/** Brush tips from the engine's library, plus Photoshop .abr import. */
@Composable
private fun BrushPresetRow(vm: EditorViewModel) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    LaunchedEffect(Unit) { if (vm.brushPresets.isEmpty()) vm.loadBrushPresets() }
    val abr = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val bytes = vm.files.readBytes(uri) ?: return@launch
            val n = vm.importBrushes(bytes, vm.files.displayName(uri))
            if (n > 0) vm.say(context.getString(R.string.imported_n, n))
        }
    }
    SectionTitle(stringResource(R.string.brush_tip))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FilterChip(vm.brushPreset == null, { vm.pickBrushPreset(null) }, { Text(stringResource(R.string.brush_round)) }, modifier = Modifier.testTag("brush_round"))
        vm.brushPresets.forEach { p ->
            FilterChip(vm.brushPreset == p.name, { vm.pickBrushPreset(p) }, { Text(p.name, maxLines = 1) })
        }
        AssistChip({ abr.launch(arrayOf("application/octet-stream", "*/*")) }, { Text(stringResource(R.string.import_abr)) }, leadingIcon = { Icon(Icons.Default.Add, null) })
    }
}

/** Font family menu (engine font list) plus import of TTF/OTF files. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FontPicker(vm: EditorViewModel) {
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { if (vm.fontFamilies.isEmpty()) vm.loadFonts() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { vm.importFont(uri) }
    }
    ExposedDropdownMenuBox(open, { open = it }) {
        OutlinedTextField(
            vm.textFont, { vm.textFont = it },
            label = { Text(stringResource(R.string.font)) },
            singleLine = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.menuAnchor().fillMaxWidth(),
        )
        ExposedDropdownMenu(open, { open = false }) {
            vm.fontFamilies.forEach { f -> DropdownMenuItem(text = { Text(f) }, onClick = { vm.textFont = f; open = false }) }
        }
    }
    AssistChip(
        { picker.launch(arrayOf("font/ttf", "font/otf", "font/collection", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream")) },
        { Text(stringResource(R.string.import_font)) },
        leadingIcon = { Icon(Icons.Default.Add, null) },
        modifier = Modifier.testTag("import_font"),
    )
}
