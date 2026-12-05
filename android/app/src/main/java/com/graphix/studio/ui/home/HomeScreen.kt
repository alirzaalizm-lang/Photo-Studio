package com.graphix.studio.ui.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.graphix.studio.R
import com.graphix.studio.data.Recent
import com.graphix.studio.ui.editor.EditorViewModel
import com.graphix.studio.ui.editor.SettingsPanel
import com.graphix.studio.util.Fmt
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** MIME types the open picker offers (PSD providers report several names). */
val OPEN_MIME = arrayOf(
    "image/*", "application/octet-stream", "application/x-photoshop", "application/photoshop", "application/psd",
    "image/vnd.adobe.photoshop", "application/zip",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: EditorViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showNew by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var recents by remember { mutableStateOf(vm.prefs.recents()) }
    var recoveries by remember { mutableStateOf(vm.files.pendingRecoveries()) }
    val snackbar = remember { SnackbarHostState() }
    var highMemoryUri by remember { mutableStateOf<Uri?>(null) }

    LaunchedEffect(Unit) { vm.messages.collect { snackbar.showSnackbar(it) } }

    suspend fun openUri(uri: Uri, approve: Boolean = false) {
        val r = vm.open(uri, approve)
        if (!r.ok) {
            val e = r.error ?: ""
            if (!approve && (e.contains("memory", true) || e.contains("too large", true) || e.contains("allowance", true) || e.contains("limit", true))) {
                highMemoryUri = uri
            } else {
                snackbar.showSnackbar(context.getString(R.string.error_open, e))
            }
        }
        recents = vm.prefs.recents()
    }

    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { openUri(uri) }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {},
                actions = {
                    IconButton(onClick = { showSettings = true }, modifier = Modifier.testTag("home_settings")) {
                        Icon(Icons.Default.Settings, stringResource(R.string.settings))
                    }
                },
            )
        },
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(
                    painterResource(R.drawable.ps_logo),
                    contentDescription = null,
                    modifier = Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)),
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "PhotoStudio",
                        fontSize = 30.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp,
                        style = MaterialTheme.typography.headlineMedium.copy(
                            brush = Brush.linearGradient(listOf(Color(0xFF4F8CFF), Color(0xFFFF5E8A), Color(0xFFFFB547))),
                        ),
                    )
                    Text(stringResource(R.string.tagline), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        stringResource(R.string.copyright_line),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("copyright"),
                    )
                }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BigAction(Icons.Default.AddBox, stringResource(R.string.new_project), Modifier.weight(1f).testTag("home_new")) { showNew = true }
                    BigAction(Icons.Default.FolderOpen, stringResource(R.string.open), Modifier.weight(1f).testTag("home_open")) { openLauncher.launch(OPEN_MIME) }
                }
            }
            if (vm.busy != null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            if (recoveries.isNotEmpty()) {
                item { Text(stringResource(R.string.recovery_title), style = MaterialTheme.typography.titleMedium) }
                items(recoveries, key = { it.first.absolutePath }) { (file, meta) ->
                    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFF3A2F1E))) {
                        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Restore, null, tint = Color(0xFFFFB547))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(meta.optString("name").ifBlank { file.nameWithoutExtension }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Fmt.locale(context)).format(Date(file.lastModified())), style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(onClick = {
                                scope.launch { vm.recover(file, meta.optString("name").ifBlank { "Recovered" }) }
                            }) { Text(stringResource(R.string.recover)) }
                            IconButton(onClick = {
                                vm.files.clearAutosave(file.nameWithoutExtension)
                                recoveries = vm.files.pendingRecoveries()
                            }) { Icon(Icons.Default.Close, stringResource(R.string.discard)) }
                        }
                    }
                }
            }
            item { Text(stringResource(R.string.recent_projects), style = MaterialTheme.typography.titleMedium) }
            if (recents.isEmpty()) {
                item { Text(stringResource(R.string.no_recent), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            items(recents, key = { it.uri }) { r ->
                RecentRow(
                    r,
                    onOpen = { scope.launch { openUri(Uri.parse(r.uri)) } },
                    onChanged = { recents = vm.prefs.recents() },
                    vm = vm,
                )
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    if (showNew) NewProjectDialog(onDismiss = { showNew = false }) { w, h, bg, name ->
        scope.launch { if (vm.newDocument(w, h, bg, name)) showNew = false }
    }
    if (showSettings) {
        ModalBottomSheet(onDismissRequest = { showSettings = false }) { SettingsPanel(vm) }
    }
    highMemoryUri?.let { uri ->
        AlertDialog(
            onDismissRequest = { highMemoryUri = null },
            title = { Text(stringResource(R.string.large_file_title)) },
            text = { Text(stringResource(R.string.large_file_body)) },
            confirmButton = { TextButton(onClick = { highMemoryUri = null; scope.launch { openUri(uri, approve = true) } }) { Text(stringResource(R.string.open_anyway)) } },
            dismissButton = { TextButton(onClick = { highMemoryUri = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun BigAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    OutlinedCard(onClick = onClick, modifier = modifier.height(96.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(6.dp))
            Text(label)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentRow(r: Recent, onOpen: () -> Unit, onChanged: () -> Unit, vm: EditorViewModel) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).combinedClickable(onClick = onOpen, onLongClick = { menu = true }),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                Icon(if (r.name.endsWith(".psd", true)) Icons.Default.Layers else Icons.Default.Image, null)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(Fmt.ltr(r.name), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val dims = if (r.width > 0) "${Fmt.int(context, r.width)}×${Fmt.int(context, r.height)} · " else ""
                Text(dims + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, Fmt.locale(context)).format(Date(r.time)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, stringResource(R.string.more)) }
                DropdownMenu(menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.rename)) }, onClick = { menu = false; rename = true })
                    DropdownMenuItem(text = { Text(stringResource(R.string.delete_file)) }, onClick = { menu = false; confirmDelete = true })
                    DropdownMenuItem(text = { Text(stringResource(R.string.remove_from_list)) }, onClick = { menu = false; vm.prefs.removeRecent(r.uri); onChanged() })
                }
            }
        }
    }
    if (rename) {
        var name by remember { mutableStateOf(r.name) }
        AlertDialog(
            onDismissRequest = { rename = false },
            title = { Text(stringResource(R.string.rename)) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = {
                    rename = false
                    val newUri = vm.files.rename(Uri.parse(r.uri), name)
                    if (newUri != null) vm.prefs.renameRecent(r.uri, newUri.toString(), name) else android.widget.Toast.makeText(context, R.string.rename_unsupported, android.widget.Toast.LENGTH_LONG).show()
                    onChanged()
                }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton(onClick = { rename = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_file)) },
            text = { Text(stringResource(R.string.delete_confirm, r.name)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    if (vm.files.delete(Uri.parse(r.uri))) vm.prefs.removeRecent(r.uri) else android.widget.Toast.makeText(context, R.string.delete_unsupported, android.widget.Toast.LENGTH_LONG).show()
                    onChanged()
                }) { Text(stringResource(R.string.delete)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private data class SizePreset(val label: Int, val w: Int, val h: Int)

private val presets = listOf(
    SizePreset(R.string.preset_square, 1080, 1080),
    SizePreset(R.string.preset_story, 1080, 1920),
    SizePreset(R.string.preset_hd, 1920, 1080),
    SizePreset(R.string.preset_a4, 2480, 3508),
    SizePreset(R.string.preset_4k, 3840, 2160),
    SizePreset(R.string.preset_small, 800, 600),
)

@Composable
fun NewProjectDialog(onDismiss: () -> Unit, onCreate: (Int, Int, String, String) -> Unit) {
    val context = LocalContext.current
    var w by remember { mutableStateOf("1080") }
    var h by remember { mutableStateOf("1080") }
    var bg by remember { mutableStateOf("white") }
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.new_project)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    presets.forEach { p ->
                        AssistChip(onClick = { w = p.w.toString(); h = p.h.toString() }, label = { Text(stringResource(p.label) + " " + Fmt.int(context, p.w) + "×" + Fmt.int(context, p.h)) })
                    }
                }
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("new_name"))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(w, { w = it }, label = { Text(stringResource(R.string.width_px)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f).testTag("new_width"))
                    OutlinedTextField(h, { h = it }, label = { Text(stringResource(R.string.height_px)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f).testTag("new_height"))
                }
                Text(stringResource(R.string.background))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("white" to R.string.bg_white, "transparent" to R.string.bg_transparent, "black" to R.string.bg_black).forEach { (id, label) ->
                        FilterChip(selected = bg == id, onClick = { bg = id }, label = { Text(stringResource(label)) })
                    }
                }
            }
        },
        confirmButton = {
            val wi = Fmt.parseInt(w) ?: 0
            val hi = Fmt.parseInt(h) ?: 0
            TextButton(enabled = wi in 1..30000 && hi in 1..30000, onClick = { onCreate(wi, hi, bg, name) }, modifier = Modifier.testTag("new_create")) { Text(stringResource(R.string.create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Shown instead of the app when the engine library could not be loaded or initialized. */
@Composable
fun EngineErrorScreen(message: String) {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.Center) {
            Icon(Icons.Default.ErrorOutline, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(48.dp))
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.engine_error_title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text(message, style = MaterialTheme.typography.bodySmall)
        }
    }
}
