package com.graphix.studio.ui.editor

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.graphix.studio.R
import com.graphix.studio.util.Fmt
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pattern library and editor. Previews are rendered by the engine's pattern fill (the same
 * code that fills documents), so the large preview is the engine's real seamless tiling.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PatternPanel(vm: EditorViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var defineName by remember { mutableStateOf<String?>(null) }
    val sel = vm.pattern

    LaunchedEffect(sel, vm.patternScale, vm.patternAngle) {
        delay(120)
        preview = sel?.let { vm.patternSwatch(it, 360, 200, vm.patternScale.toDouble(), vm.patternAngle.toDouble()) }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val bytes = vm.files.readBytes(uri) ?: return@launch
            val n = vm.importPatterns(bytes, vm.files.displayName(uri))
            android.widget.Toast.makeText(context, context.getString(R.string.imported_n, n), android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    var exportOnlySelected by remember { mutableStateOf(false) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) scope.launch { vm.exportPatterns(uri, if (exportOnlySelected) vm.pattern else null) }
    }

    Column(Modifier.padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
        Text(stringResource(R.string.pattern_editor), style = MaterialTheme.typography.titleMedium)
        if (vm.patterns.isEmpty()) {
            Text(stringResource(R.string.no_patterns), style = MaterialTheme.typography.bodySmall)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).testTag("pattern_library"), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            vm.patterns.forEach { p -> PatternThumb(vm, p, p.id == sel?.id) { vm.pattern = p } }
        }
        sel?.let { p ->
            Spacer(Modifier.height(8.dp))
            Text(Fmt.ltr(p.name) + " · " + Fmt.int(context, p.width) + "×" + Fmt.int(context, p.height), style = MaterialTheme.typography.bodySmall)
            Text(stringResource(R.string.seamless_preview), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            BitmapView(preview, Modifier.fillMaxWidth().aspectRatio(1.8f).testTag("pattern_preview"))
        }
        LabeledSlider(stringResource(R.string.scale), vm.patternScale, 1f..1000f, { vm.patternScale = it }, "%")
        LabeledSlider(stringResource(R.string.rotation), vm.patternAngle, -180f..180f, { vm.patternAngle = it }, "°")
        LabeledSlider(stringResource(R.string.opacity), vm.patternOpacity, 0f..100f, { vm.patternOpacity = it }, "%")

        SectionTitle(stringResource(R.string.apply))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = { vm.patternFillLayer() }, enabled = sel != null, modifier = Modifier.testTag("pattern_fill_layer")) { Text(stringResource(R.string.pattern_fill_layer)) }
            OutlinedButton(onClick = { vm.patternOverlay() }, enabled = sel != null, modifier = Modifier.testTag("pattern_overlay")) { Text(stringResource(R.string.pattern_overlay)) }
            OutlinedButton(onClick = { vm.patternFill() }, enabled = sel != null) { Text(stringResource(R.string.pattern_fill_selection)) }
            OutlinedButton(onClick = { vm.bucketPattern = true; vm.tool = Tool.BUCKET; vm.panel = Panel.NONE }, enabled = sel != null) { Text(stringResource(R.string.pattern_bucket)) }
        }
        SectionTitle(stringResource(R.string.library))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistChip({ defineName = "" }, { Text(stringResource(R.string.define_pattern)) }, leadingIcon = { Icon(Icons.Default.AddPhotoAlternate, null) }, modifier = Modifier.testTag("define_pattern"))
            AssistChip(
                { vm.launch("filter.other.offset", com.graphix.studio.engine.json("horizontal" to vm.doc.width / 2, "vertical" to vm.doc.height / 2, "undefinedAreas" to "wrap")) },
                { Text(stringResource(R.string.offset_check_seams)) },
                leadingIcon = { Icon(Icons.Default.GridOn, null) },
            )
            AssistChip({ importLauncher.launch(arrayOf("application/octet-stream", "*/*")) }, { Text(stringResource(R.string.import_pat)) }, leadingIcon = { Icon(Icons.Default.FileOpen, null) })
            AssistChip({ exportOnlySelected = false; exportLauncher.launch("patterns.pat") }, { Text(stringResource(R.string.export_pat)) }, leadingIcon = { Icon(Icons.Default.Save, null) })
            if (sel != null) {
                AssistChip({ exportOnlySelected = true; exportLauncher.launch(sel.name.ifBlank { "pattern" } + ".pat") }, { Text(stringResource(R.string.export_selected)) })
                AssistChip({ vm.deletePattern(sel) }, { Text(stringResource(R.string.delete)) }, leadingIcon = { Icon(Icons.Default.Delete, null) })
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    defineName?.let { n ->
        var name by remember { mutableStateOf(n) }
        AlertDialog(
            onDismissRequest = { defineName = null },
            title = { Text(stringResource(R.string.define_pattern)) },
            text = {
                Column {
                    Text(stringResource(R.string.define_pattern_hint), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(name, { name = it }, singleLine = true, label = { Text(stringResource(R.string.name)) })
                }
            },
            confirmButton = { TextButton(onClick = { defineName = null; vm.definePattern(name) }) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton(onClick = { defineName = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun PatternThumb(vm: EditorViewModel, p: PatternInfo, selected: Boolean, onClick: () -> Unit) {
    var bmp by remember(p.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(p.id) { bmp = vm.patternSwatch(p, 96, 96, 100.0, 0.0) }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(72.dp).clickable(onClick = onClick)) {
        BitmapView(
            bmp,
            Modifier.size(64.dp).then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)) else Modifier),
        )
        Text(p.name, style = MaterialTheme.typography.labelSmall, maxLines = 1)
    }
}
