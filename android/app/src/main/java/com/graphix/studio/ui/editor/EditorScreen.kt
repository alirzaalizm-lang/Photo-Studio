package com.graphix.studio.ui.editor

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.graphix.studio.R
import com.graphix.studio.data.SaveFormat
import kotlinx.coroutines.launch

data class ToolDef(val tool: Tool, val icon: ImageVector, val label: Int)

val TOOLS = listOf(
    ToolDef(Tool.MOVE, Icons.Default.OpenWith, R.string.tool_move),
    ToolDef(Tool.BRUSH, Icons.Default.Brush, R.string.tool_brush),
    ToolDef(Tool.ERASER, Icons.Default.AutoFixNormal, R.string.tool_eraser),
    ToolDef(Tool.GRADIENT, Icons.Default.Gradient, R.string.tool_gradient),
    ToolDef(Tool.BUCKET, Icons.Default.FormatColorFill, R.string.tool_bucket),
    ToolDef(Tool.RECT_SELECT, Icons.Default.HighlightAlt, R.string.tool_rect_select),
    ToolDef(Tool.ELLIPSE_SELECT, Icons.Default.RadioButtonUnchecked, R.string.tool_ellipse_select),
    ToolDef(Tool.LASSO, Icons.Default.Gesture, R.string.tool_lasso),
    ToolDef(Tool.MAGIC_WAND, Icons.Default.AutoFixHigh, R.string.tool_magic_wand),
    ToolDef(Tool.TEXT, Icons.Default.TextFields, R.string.tool_text),
    ToolDef(Tool.SHAPE, Icons.Default.Category, R.string.tool_shape),
    ToolDef(Tool.CROP, Icons.Default.Crop, R.string.tool_crop),
    ToolDef(Tool.EYEDROPPER, Icons.Default.Colorize, R.string.tool_eyedropper),
    ToolDef(Tool.HAND, Icons.Default.PanTool, R.string.tool_hand),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(vm: EditorViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var textAt by remember { mutableStateOf<Pair<Float, Float>?>(null) }
    var confirmClose by remember { mutableStateOf(false) }
    var saveMenu by remember { mutableStateOf(false) }
    var pendingFormat by remember { mutableStateOf(SaveFormat.PROJECT) }

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it, withDismissAction = true) } }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri != null) scope.launch {
            val q = if (pendingFormat == SaveFormat.JPEG) vm.prefs.jpegQuality else null
            if (vm.saveTo(uri, pendingFormat, q)) snackbar.showSnackbar(context.getString(R.string.saved))
        }
    }
    fun save(format: SaveFormat) {
        pendingFormat = format
        saveLauncher.launch((vm.doc.name.ifBlank { "untitled" }).substringBeforeLast('.') + "." + format.ext)
    }

    BackHandler {
        if (vm.panel != Panel.NONE) vm.panel = Panel.NONE else confirmClose = true
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { confirmClose = true }, modifier = Modifier.testTag("editor_close")) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.close)) }
                },
                title = {
                    Column {
                        Text(vm.doc.name.ifBlank { stringResource(R.string.untitled) }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                        Text(
                            com.graphix.studio.util.Fmt.ltr("${com.graphix.studio.util.Fmt.int(context, vm.doc.width)}×${com.graphix.studio.util.Fmt.int(context, vm.doc.height)}"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { vm.undo() }, enabled = vm.doc.canUndo, modifier = Modifier.testTag("undo")) { Icon(Icons.AutoMirrored.Filled.Undo, stringResource(R.string.undo)) }
                    IconButton(onClick = { vm.redo() }, enabled = vm.doc.canRedo, modifier = Modifier.testTag("redo")) { Icon(Icons.AutoMirrored.Filled.Redo, stringResource(R.string.redo)) }
                    IconButton(onClick = { vm.panel = Panel.LAYERS }, modifier = Modifier.testTag("open_layers")) { Icon(Icons.Default.Layers, stringResource(R.string.layers)) }
                    Box {
                        IconButton(onClick = { saveMenu = true }, modifier = Modifier.testTag("save_menu")) { Icon(Icons.Default.Save, stringResource(R.string.save)) }
                        DropdownMenu(saveMenu, onDismissRequest = { saveMenu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.save_project)) }, onClick = { saveMenu = false; save(SaveFormat.PROJECT) })
                            DropdownMenuItem(text = { Text(stringResource(R.string.save_psd)) }, onClick = { saveMenu = false; save(SaveFormat.PSD) })
                            DropdownMenuItem(text = { Text(stringResource(R.string.export)) }, onClick = { saveMenu = false; vm.panel = Panel.EXPORT })
                        }
                    }
                },
            )
        },
        bottomBar = { BottomTools(vm) },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            CanvasArea(vm, onTextRequest = { x, y -> textAt = x to y })
            if (vm.busy != null) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter).testTag("busy"))
        }
    }

    if (vm.panel != Panel.NONE) {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = false)
        ModalBottomSheet(onDismissRequest = { vm.panel = Panel.NONE }, sheetState = sheet, scrimColor = Color.Black.copy(alpha = 0.2f)) {
            Box(Modifier.fillMaxWidth().heightIn(max = 560.dp).testTag("panel_${vm.panel.name.lowercase()}")) {
                when (vm.panel) {
                    Panel.LAYERS -> LayersPanel(vm)
                    Panel.TOOLS -> ToolsPanel(vm)
                    Panel.PROPERTIES -> PropertiesPanel(vm)
                    Panel.COLOR -> ColorPanel(vm)
                    Panel.GRADIENT -> GradientPanel(vm)
                    Panel.PATTERN -> PatternPanel(vm)
                    Panel.ADJUST -> AdjustPanel(vm)
                    Panel.EXPORT -> ExportPanel(vm)
                    Panel.HISTORY -> HistoryPanel(vm)
                    Panel.SETTINGS -> SettingsPanel(vm)
                    Panel.NONE -> {}
                }
            }
        }
    }

    textAt?.let { (x, y) ->
        TextEntryDialog(vm, onDismiss = { textAt = null }) { text ->
            textAt = null
            vm.addText(x, y, text)
        }
    }

    if (confirmClose) {
        AlertDialog(
            onDismissRequest = { confirmClose = false },
            title = { Text(stringResource(R.string.close_document)) },
            text = { Text(stringResource(if (vm.dirtySinceSave) R.string.close_unsaved else R.string.close_saved)) },
            confirmButton = { TextButton(onClick = { confirmClose = false; onClose() }, modifier = Modifier.testTag("confirm_close")) { Text(stringResource(R.string.close)) } },
            dismissButton = { TextButton(onClick = { confirmClose = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun BottomTools(vm: EditorViewModel) {
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
        Column(Modifier.navigationBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TOOLS.forEach { t ->
                    val sel = vm.tool == t.tool
                    IconButton(
                        onClick = { if (sel) vm.panel = Panel.PROPERTIES else vm.tool = t.tool },
                        modifier = Modifier.testTag("tool_${t.tool.name.lowercase()}").clip(RoundedCornerShape(10.dp))
                            .background(if (sel) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else Color.Transparent),
                    ) { Icon(t.icon, stringResource(t.label), tint = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) }
                }
            }
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Box(Modifier.padding(6.dp).size(34.dp).clickable { vm.panel = Panel.COLOR }.testTag("color_swatch")) {
                    Box(Modifier.size(24.dp).align(Alignment.BottomEnd).clip(CircleShape).background(Color(vm.background)).border(1.dp, Color.Gray, CircleShape))
                    Box(Modifier.size(24.dp).align(Alignment.TopStart).clip(CircleShape).background(Color(vm.foreground)).border(1.dp, Color.White, CircleShape))
                }
                PanelButton(Icons.Default.Tune, R.string.properties, "properties") { vm.panel = Panel.PROPERTIES }
                PanelButton(Icons.Default.Gradient, R.string.gradient_editor, "gradient") { vm.panel = Panel.GRADIENT }
                PanelButton(Icons.Default.Texture, R.string.pattern_editor, "pattern") { vm.panel = Panel.PATTERN }
                PanelButton(Icons.Default.AutoAwesome, R.string.adjustments, "adjust") { vm.panel = Panel.ADJUST }
                PanelButton(Icons.Default.History, R.string.history, "history") { vm.panel = Panel.HISTORY }
                PanelButton(Icons.Default.IosShare, R.string.export, "export") { vm.panel = Panel.EXPORT }
                PanelButton(Icons.Default.Settings, R.string.settings, "settings") { vm.panel = Panel.SETTINGS }
            }
        }
    }
}

@Composable
private fun PanelButton(icon: ImageVector, label: Int, tag: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.testTag("panel_btn_$tag"), contentPadding = PaddingValues(horizontal = 8.dp)) {
        Icon(icon, null, Modifier.size(18.dp))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun TextEntryDialog(vm: EditorViewModel, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_text)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth().testTag("text_input"), minLines = 2)
                LabeledSlider(stringResource(R.string.text_size), vm.textSize, 6f..400f, { vm.textSize = it }, "pt")
                OutlinedTextField(vm.textFont, { vm.textFont = it }, label = { Text(stringResource(R.string.font)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton(onClick = { onDone(text) }, modifier = Modifier.testTag("text_ok")) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
