package com.graphix.studio.ui.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import com.graphix.studio.BuildConfig
import com.graphix.studio.GraphixApp
import com.graphix.studio.R
import com.graphix.studio.data.SaveFormat
import com.graphix.studio.engine.Engine
import com.graphix.studio.util.Fmt
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportPanel(vm: EditorViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var format by remember { mutableStateOf(SaveFormat.PNG) }
    var quality by remember { mutableFloatStateOf(vm.prefs.jpegQuality.toFloat()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri != null) scope.launch {
            if (vm.saveTo(uri, format, quality.toInt())) android.widget.Toast.makeText(context, R.string.saved, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
    Column(Modifier.padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
        Text(stringResource(R.string.export), style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(SaveFormat.PNG to "PNG", SaveFormat.JPEG to "JPEG", SaveFormat.PSD to "PSD", SaveFormat.PROJECT to stringResource(R.string.project_format), SaveFormat.TIFF to "TIFF").forEach { (f, l) ->
                FilterChip(format == f, { format = f }, { Text(l) }, modifier = Modifier.testTag("fmt_${f.ext}"))
            }
        }
        if (format == SaveFormat.JPEG) {
            LabeledSlider(stringResource(R.string.jpeg_quality), quality, 0f..12f, { quality = it }, onDone = { vm.prefs.jpegQuality = quality.toInt() })
        }
        Text(
            stringResource(
                when (format) {
                    SaveFormat.PSD -> R.string.fmt_psd_note
                    SaveFormat.PROJECT -> R.string.fmt_project_note
                    SaveFormat.JPEG -> R.string.fmt_jpeg_note
                    else -> R.string.fmt_png_note
                },
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { launcher.launch(vm.doc.name.ifBlank { "untitled" }.substringBeforeLast('.') + "." + format.ext) }, modifier = Modifier.testTag("export_save")) {
                Text(stringResource(R.string.save_to_device))
            }
            OutlinedButton(onClick = {
                scope.launch { vm.share(format, quality.toInt())?.let { context.startActivity(it) } }
            }, modifier = Modifier.testTag("export_share")) { Text(stringResource(R.string.share)) }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun SettingsPanel(vm: EditorViewModel) {
    val context = LocalContext.current
    val app = context.applicationContext as GraphixApp
    var lowMem by remember { mutableStateOf(vm.prefs.lowMemoryMode) }
    var digits by remember { mutableStateOf(vm.prefs.persianDigits) }
    var autosave by remember { mutableFloatStateOf(vm.prefs.autosaveSeconds.toFloat()) }
    var checker by remember { mutableFloatStateOf(vm.prefs.checkerSize.toFloat()) }
    var info by remember { mutableStateOf("") }
    var showLicenses by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val r = Engine.info()
        info = r.obj?.let { "bridge ${it.optString("bridge")} · ${it.optInt("commands")} commands" } ?: (r.error ?: "")
    }
    Column(Modifier.padding(horizontal = 16.dp).verticalScroll(rememberScrollState())) {
        Text(stringResource(R.string.settings), style = MaterialTheme.typography.titleMedium)
        SectionTitle(stringResource(R.string.language))
        val current = AppCompatDelegate.getApplicationLocales().toLanguageTags()
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(current.isEmpty(), { AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList()) }, { Text(stringResource(R.string.lang_system)) })
            FilterChip(current.startsWith("en"), { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en")) }, { Text("English") }, modifier = Modifier.testTag("lang_en"))
            FilterChip(current.startsWith("fa"), { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("fa")) }, { Text("فارسی") }, modifier = Modifier.testTag("lang_fa"))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.persian_digits), Modifier.weight(1f))
            Switch(digits, { digits = it; vm.prefs.persianDigits = it; Fmt.persianDigits = it })
        }
        SectionTitle(stringResource(R.string.performance))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.low_memory_mode))
                Text(stringResource(R.string.low_memory_desc, Fmt.int(context, app.totalRamMb)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(lowMem, { lowMem = it; vm.prefs.lowMemoryMode = it }, modifier = Modifier.testTag("low_memory"))
        }
        LabeledSlider(stringResource(R.string.autosave_every), autosave, 15f..600f, { autosave = it }, "s", onDone = { vm.prefs.autosaveSeconds = autosave.toInt() })
        LabeledSlider(stringResource(R.string.checker_size), checker, 4f..32f, { checker = it }, "px", onDone = { vm.prefs.checkerSize = checker.toInt() })
        SectionTitle(stringResource(R.string.about))
        Text("PhotoStudio ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.copyright_line), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        Text(stringResource(R.string.created_by), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.about_engine), style = MaterialTheme.typography.bodySmall)
        Text(Fmt.ltr(info), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { showLicenses = true }) { Text(stringResource(R.string.licenses)) }
        Spacer(Modifier.height(24.dp))
    }
    if (showLicenses) {
        val text = remember {
            listOf("licenses/NOTICES.txt", "licenses/RUST_CRATES.txt").joinToString("\n\n") { f ->
                runCatching { context.assets.open(f).bufferedReader().readText() }.getOrDefault("")
            }
        }
        AlertDialog(
            onDismissRequest = { showLicenses = false },
            title = { Text(stringResource(R.string.licenses)) },
            text = { Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) { Text(text, style = MaterialTheme.typography.bodySmall) } },
            confirmButton = { TextButton(onClick = { showLicenses = false }) { Text(stringResource(R.string.ok)) } },
        )
    }
}
