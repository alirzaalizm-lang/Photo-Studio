package com.graphix.studio.ui.editor

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.graphix.studio.GraphixApp
import com.graphix.studio.data.Files
import com.graphix.studio.data.Prefs
import com.graphix.studio.data.Recent
import com.graphix.studio.data.SaveFormat
import com.graphix.studio.engine.Engine
import com.graphix.studio.engine.Frame
import com.graphix.studio.engine.Reply
import com.graphix.studio.engine.jarr
import com.graphix.studio.engine.json
import com.graphix.studio.engine.objects
import com.graphix.studio.util.Fmt
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A viewport render request: document rect and the on-screen pixel size it covers. */
data class ViewRequest(val x0: Int, val y0: Int, val x1: Int, val y1: Int, val outW: Int, val outH: Int)

/** Pattern library entry from `pattern.presets.list`. */
data class PatternInfo(val id: String, val name: String, val width: Int, val height: Int, val group: String)

/**
 * Editor state and every editing action. Each action is an engine command (the same ids the
 * desktop app's menus and tools dispatch); this class only collects parameters from the UI and
 * refreshes the view from the engine's own state afterwards.
 */
class EditorViewModel(app: Application) : AndroidViewModel(app) {
    val prefs = Prefs(app)
    val files = Files(app)
    private val graphix get() = getApplication<GraphixApp>()

    var doc by mutableStateOf(DocInfo())
        private set
    var hasDocument by mutableStateOf(false)
        private set
    var busy by mutableStateOf<String?>(null)
        private set
    var frame by mutableStateOf<Frame?>(null)
        private set
    var overview by mutableStateOf<Frame?>(null)
        private set
    var sourceUri by mutableStateOf<String?>(null)
        private set
    var dirtySinceSave by mutableStateOf(false)
        private set

    // Tools and their options
    var tool by mutableStateOf(Tool.BRUSH)
    var panel by mutableStateOf(Panel.NONE)
    var brushSize by mutableStateOf(24f)
    var brushHardness by mutableStateOf(0.8f)
    var brushOpacity by mutableStateOf(1f)
    var brushFlow by mutableStateOf(1f)

    /** The engine's brush presets (built-in and imported .abr); null = plain round brush. */
    var brushPresets by mutableStateOf(listOf<BrushPresetInfo>())
        private set
    var brushPreset by mutableStateOf<String?>(null)
    var usePressure by mutableStateOf(true)
    var tolerance by mutableStateOf(32f)
    var contiguous by mutableStateOf(true)
    var selectMode by mutableStateOf("replace")
    var shapeKind by mutableStateOf("rect")
    var textSize by mutableStateOf(48f)
    var textFont by mutableStateOf("Vazirmatn")

    /** Font families the engine can use (built-in, Vazirmatn, user-imported). */
    var fontFamilies by mutableStateOf(listOf<String>())
        private set
    var bucketPattern by mutableStateOf(false)
    var gradientOpacity by mutableStateOf(100f)

    var foreground by mutableStateOf(0xFF000000.toInt())
        private set
    var background by mutableStateOf(0xFFFFFFFF.toInt())
        private set

    var gradient by mutableStateOf(GradientDef())
    val gradientPresets = mutableStateListOf<Pair<String, GradientDef>>() // group to preset
    val customGradients = mutableStateListOf<GradientDef>()

    val patterns = mutableStateListOf<PatternInfo>()
    var pattern by mutableStateOf<PatternInfo?>(null)
    var patternScale by mutableStateOf(100f)
    var patternAngle by mutableStateOf(0f)
    var patternOpacity by mutableStateOf(100f)

    var commands: Set<String> = emptySet()
        private set

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages = _messages.asSharedFlow()

    private val renderRequests = Channel<ViewRequest>(Channel.CONFLATED)
    private var lastView: ViewRequest? = null
    private var autosaveJob: Job? = null
    val slot = "session"

    init {
        Fmt.persianDigits = prefs.persianDigits
        prefs.customGradients.objects().forEach { customGradients += GradientDef.fromPreset(it, foreground, background) }
        viewModelScope.launch {
            commands = Engine.loadCommands()
        }
        viewModelScope.launch {
            for (req in renderRequests) {
                val f = renderNow(req)
                if (f != null) frame = f
            }
        }
    }

    fun has(id: String) = commands.isEmpty() || id in commands

    fun say(msg: String) {
        _messages.tryEmit(msg)
    }

    /** Max decoded pixels for opening files: a quarter of RAM in low-memory mode, else half. */
    val pixelBudget: Long
        get() {
            val ram = graphix.totalRamMb.coerceAtLeast(512) shl 20
            return if (prefs.lowMemoryMode) ram / 4 else ram / 2
        }

    /** Largest frame side the canvas requests (low-memory mode halves the detail). */
    val maxFrameSide: Int get() = if (prefs.lowMemoryMode) 1536 else 4096

    // ---------------------------------------------------------------- documents

    suspend fun newDocument(width: Int, height: Int, background: String, name: String): Boolean {
        val px = width.toLong() * height
        val bytes = px * 4 * 3 // layer + composite + history, roughly
        if (bytes > pixelBudget * 2) {
            say(getApplication<Application>().getString(com.graphix.studio.R.string.warn_doc_too_large, width, height))
            return false
        }
        busy = "new"
        val r = Engine.run("file.new", json("width" to width, "height" to height, "background" to background, "name" to name.ifBlank { null }))
        busy = null
        if (!r.ok) {
            say(r.error ?: "file.new failed")
            return false
        }
        sourceUri = null
        afterOpen()
        return true
    }

    suspend fun open(uri: Uri, approveHighMemory: Boolean = false): Reply {
        busy = "open"
        val r = files.open(uri, pixelBudget, approveHighMemory)
        busy = null
        if (r.ok) {
            files.takePersistable(uri)
            sourceUri = uri.toString()
            val o = r.obj
            prefs.addRecent(Recent(uri.toString(), files.displayName(uri), System.currentTimeMillis(), o?.optInt("width") ?: 0, o?.optInt("height") ?: 0))
            o?.optJSONArray("warnings")?.let { w -> if (w.length() > 0) say((0 until w.length()).joinToString("\n") { w.optString(it) }) }
            afterOpen()
        }
        return r
    }

    suspend fun recover(file: java.io.File, name: String): Boolean {
        busy = "open"
        val r = files.openLocal(file, "$name.pcraft")
        busy = null
        if (!r.ok) {
            say(r.error ?: "recovery failed")
            return false
        }
        sourceUri = null
        afterOpen()
        dirtySinceSave = true
        return true
    }

    private suspend fun afterOpen() {
        hasDocument = true
        frame = null
        overview = null
        lastView = null
        dirtySinceSave = false
        refresh()
        loadLibraries()
        syncColorsToEngine()
        startAutosave()
    }

    suspend fun closeDocument() {
        autosaveJob?.cancel()
        Engine.closeAll()
        files.clearAutosave(slot)
        hasDocument = false
        doc = DocInfo()
        frame = null
        overview = null
    }

    private fun startAutosave() {
        autosaveJob?.cancel()
        autosaveJob = viewModelScope.launch {
            var savedRev = -2L
            files.writeAutosaveMeta(slot, doc.name, sourceUri)
            while (isActive) {
                delay(prefs.autosaveSeconds.coerceAtLeast(15) * 1000L)
                val rev = Engine.revision()
                if (rev != savedRev && hasDocument && dirtySinceSave) {
                    val r = files.autosave(slot)
                    if (r.ok) savedRev = rev
                }
            }
        }
    }

    // ---------------------------------------------------------------- engine state

    /** Re-read the document from the engine and re-render. */
    suspend fun refresh() {
        val r = Engine.inspect()
        if (!r.ok) {
            hasDocument = false
            return
        }
        val o = r.obj ?: return
        doc = DocInfo.parse(o, r.revision)
        renderOverview()
        lastView?.let { renderRequests.trySend(it) }
    }

    /** Run an editing command; on success refresh the view, on failure show the engine's message. */
    suspend fun exec(id: String, params: JSONObject = JSONObject(), refreshAfter: Boolean = true, label: String? = null): Reply {
        busy = label ?: id
        val r = Engine.run(id, params)
        busy = null
        if (r.ok) {
            dirtySinceSave = true
            if (refreshAfter) refresh()
        } else {
            say(r.error ?: "$id failed")
        }
        return r
    }

    fun launch(id: String, params: JSONObject = JSONObject()) {
        viewModelScope.launch { exec(id, params) }
    }

    fun requestView(req: ViewRequest) {
        lastView = req
        renderRequests.trySend(req)
    }

    private suspend fun renderNow(req: ViewRequest): Frame? {
        val side = maxFrameSide
        val w = min(req.outW, side)
        val h = min(req.outH, side)
        return Engine.render(req.x0, req.y0, req.x1, req.y1, max(1, w), max(1, h), prefs.checkerSize)
    }

    private suspend fun renderOverview() {
        if (doc.width <= 0) return
        val side = if (prefs.lowMemoryMode) 768 else 1280
        val s = min(1.0, side.toDouble() / max(doc.width, doc.height))
        val w = max(1, (doc.width * s).roundToInt())
        val h = max(1, (doc.height * s).roundToInt())
        Engine.render(0, 0, doc.width, doc.height, w, h, prefs.checkerSize)?.let { overview = it }
    }

    // ---------------------------------------------------------------- colors

    @JvmName("updateForeground")
    fun setForeground(c: Int) {
        foreground = c
        viewModelScope.launch { syncColorsToEngine() }
    }

    @JvmName("updateBackground")
    fun setBackground(c: Int) {
        background = c
        viewModelScope.launch { syncColorsToEngine() }
    }

    fun swapColors() {
        val f = foreground
        foreground = background
        background = f
        viewModelScope.launch { syncColorsToEngine() }
    }

    private suspend fun syncColorsToEngine() {
        if (hasDocument && has("tools.setColors")) Engine.run("tools.setColors", json("foreground" to hex(foreground), "background" to hex(background)))
    }

    // ---------------------------------------------------------------- painting tools

    /** A finished brush or eraser gesture, points in document pixels: [x, y, pressure]. */
    fun stroke(points: List<FloatArray>, erase: Boolean) {
        if (points.isEmpty()) return
        val pts = JSONArray()
        points.forEach { p ->
            val a = JSONArray().put(p[0].toDouble()).put(p[1].toDouble())
            if (usePressure && p.size > 2) a.put(p[2].toDouble().coerceIn(0.05, 1.0))
            pts.put(a)
        }
        val params = json(
            "points" to pts,
            "size" to brushSize.toDouble(),
            "hardness" to brushHardness.toDouble(),
            "opacity" to brushOpacity.toDouble(),
            "flow" to brushFlow.toDouble(),
            "color" to hex(foreground),
        )
        brushPreset?.let { params.put("preset", it); params.remove("hardness") }
        if (erase) { params.put("erase", true); params.put("mode", "clear") }
        launch("paint.stroke", params)
    }

    fun gradientDrag(x0: Float, y0: Float, x1: Float, y1: Float) {
        val g = gradient
        launch(
            "paint.gradient",
            json(
                "from" to jarr(x0.toDouble(), y0.toDouble()),
                "to" to jarr(x1.toDouble(), y1.toDouble()),
                "style" to g.style.id,
                "stops" to g.stopsJson(),
                "transparency" to g.transparencyJson(),
                "reverse" to g.reverse,
                "opacity" to gradientOpacity.toDouble().coerceIn(1.0, 100.0),
            ),
        )
    }

    fun bucket(x: Float, y: Float) {
        val p = json("x" to x.roundToInt(), "y" to y.roundToInt(), "tolerance" to tolerance.roundToInt(), "contiguous" to contiguous)
        val pat = pattern
        if (bucketPattern && pat != null) {
            p.put("contents", "pattern").put("pattern", pat.id).put("scale", patternScale.toDouble())
        } else {
            p.put("color", hex(foreground))
        }
        launch("paint.bucket", p)
    }

    // ---------------------------------------------------------------- selection

    fun selectRect(x0: Float, y0: Float, x1: Float, y1: Float, ellipse: Boolean) {
        val x = min(x0, x1).roundToInt()
        val y = min(y0, y1).roundToInt()
        val w = kotlin.math.abs(x1 - x0).roundToInt()
        val h = kotlin.math.abs(y1 - y0).roundToInt()
        if (w < 1 || h < 1) {
            launch("select.deselect")
            return
        }
        launch("select.rect", json("x" to x, "y" to y, "width" to w, "height" to h, "mode" to selectMode, "ellipse" to ellipse))
    }

    fun lasso(points: List<FloatArray>) {
        if (points.size < 3) return
        val pts = JSONArray()
        points.forEach { pts.put(JSONArray().put(it[0].toDouble()).put(it[1].toDouble())) }
        launch("select.lasso", json("points" to pts, "mode" to selectMode))
    }

    fun magicWand(x: Float, y: Float) =
        launch("select.magicWand", json("x" to x.roundToInt(), "y" to y.roundToInt(), "tolerance" to tolerance.roundToInt(), "contiguous" to contiguous, "mode" to selectMode))

    // ---------------------------------------------------------------- transform / move / crop

    fun move(dx: Float, dy: Float) {
        if (kotlin.math.abs(dx) < 0.5f && kotlin.math.abs(dy) < 0.5f) return
        launch("edit.transform", json("dx" to dx.toDouble(), "dy" to dy.toDouble()))
    }

    /** Move tool: two fingers scale/rotate/move the active layer instead of zooming the view. */
    var twoFingerTransform by mutableStateOf(true)

    /** Commits a two-finger transform: uniform scale and clockwise rotation about `t.pivot`. */
    fun commitLiveTransform(t: LiveTransform) {
        if (kotlin.math.abs(t.scale - 1f) < 0.005f && kotlin.math.abs(t.rotationDeg) < 0.2f && kotlin.math.hypot(t.dx, t.dy) < 0.5f) return
        launch(
            "edit.transform",
            json(
                "scaleX" to t.scale * 100.0, "scaleY" to t.scale * 100.0,
                "rotate" to t.rotationDeg.toDouble(),
                "dx" to t.dx.toDouble(), "dy" to t.dy.toDouble(),
                "reference" to jarr(t.pivot.x.toDouble(), t.pivot.y.toDouble()),
            ),
        )
    }

    fun transform(scaleX: Double, scaleY: Double, rotate: Double) =
        launch("edit.transform", json("scaleX" to scaleX, "scaleY" to scaleY, "rotate" to rotate))

    fun crop(x0: Float, y0: Float, x1: Float, y1: Float) {
        val x = max(0, min(x0, x1).roundToInt())
        val y = max(0, min(y0, y1).roundToInt())
        val w = kotlin.math.abs(x1 - x0).roundToInt()
        val h = kotlin.math.abs(y1 - y0).roundToInt()
        if (w >= 1 && h >= 1) launch("image.crop", json("x" to x, "y" to y, "width" to w, "height" to h))
    }

    // ---------------------------------------------------------------- text and shapes

    fun addText(x: Float, y: Float, text: String) {
        if (text.isBlank()) return
        launch(
            "type.create",
            json("x" to x.roundToInt(), "y" to y.roundToInt(), "text" to text, "size" to textSize.toDouble(), "color" to hex(foreground), "font" to textFont.ifBlank { null }),
        )
    }

    fun addShape(x0: Float, y0: Float, x1: Float, y1: Float) {
        val p = json("kind" to shapeKind)
        if (shapeKind == "line") {
            p.put("from", jarr(x0.toDouble(), y0.toDouble())).put("to", jarr(x1.toDouble(), y1.toDouble())).put("weight", max(1f, brushSize / 4).toDouble())
        } else {
            val w = kotlin.math.abs(x1 - x0)
            val h = kotlin.math.abs(y1 - y0)
            if (w < 1 || h < 1) return
            p.put("rect", jarr(min(x0, x1).toDouble(), min(y0, y1).toDouble(), w.toDouble(), h.toDouble()))
        }
        launch("shape.create", p)
    }

    // ---------------------------------------------------------------- layers

    fun selectLayer(id: Long) = launch("layer.select", json("layer" to id))
    fun setLayerVisible(id: Long, visible: Boolean) = launch("layer.setProps", json("layer" to id, "visible" to visible))
    fun setLayerOpacity(id: Long, opacity: Double) = launch("layer.setProps", json("layer" to id, "opacity" to opacity.coerceIn(0.0, 1.0)))
    fun setLayerBlend(id: Long, blend: String) = launch("layer.setProps", json("layer" to id, "blend" to blend))
    fun renameLayer(id: Long, name: String) = launch("layer.setProps", json("layer" to id, "name" to name))
    fun newLayer() = launch("layer.new.layer")
    fun duplicateLayer() = launch("layer.duplicate")
    fun deleteLayer() = launch("layer.delete")
    fun mergeDown() = launch("layer.mergeDown")
    fun moveLayer(up: Boolean) = launch(if (up) "layer.arrange.bringForward" else "layer.arrange.sendBackward")

    // ---------------------------------------------------------------- gradients

    fun gradientFillLayer() {
        val g = gradient
        val first = g.stops.minByOrNull { it.pos }?.color ?: foreground
        val last = g.stops.maxByOrNull { it.pos }?.color ?: background
        launch(
            "layer.newFillLayer.gradient",
            json(
                "from" to hex(first), "to" to hex(last), "style" to g.style.id, "angle" to g.angle, "reverse" to g.reverse,
                "scale" to g.scale, "stops" to g.stopsJson(), "transparency" to g.transparencyJson(),
            ),
        )
    }

    fun gradientOverlay() {
        val g = gradient
        val os = JSONArray()
        g.opacity.sortedBy { it.pos }.forEach { os.put(JSONArray().put(it.pos).put(it.opacity)) }
        launch(
            "layer.layerStyle.gradientOverlay",
            json("stops" to g.stopsJson(), "opacityStops" to os, "style" to g.style.id, "angle" to g.angle, "scale" to g.scale, "reverse" to g.reverse),
        )
    }

    /** Engine-rendered preview of the current gradient (exact engine interpolation). */
    suspend fun gradientSwatch(g: GradientDef, w: Int, h: Int): Bitmap? = Engine.swatch(
        "layer.newFillLayer.gradient",
        json(
            "from" to hex(g.stops.first().color), "to" to hex(g.stops.last().color), "style" to g.style.id, "angle" to g.angle,
            "reverse" to g.reverse, "scale" to g.scale, "stops" to g.stopsJson(), "transparency" to g.transparencyJson(),
        ),
        w, h,
    )

    fun saveCustomGradient(name: String) {
        val g = gradient.copy(name = name.ifBlank { "Custom ${customGradients.size + 1}" })
        customGradients += g
        prefs.customGradients = JSONArray().apply { customGradients.forEach { put(it.toJson()) } }
        // Also into the engine's preset library, so documents and the desktop presets see it.
        if (has("gradient.presets.new")) viewModelScope.launch {
            Engine.run("gradient.presets.new", json("name" to g.name, "stops" to g.stopsJson(), "transparency" to g.transparencyJson()))
        }
    }

    fun deleteCustomGradient(g: GradientDef) {
        customGradients.remove(g)
        prefs.customGradients = JSONArray().apply { customGradients.forEach { put(it.toJson()) } }
    }

    /** Export the custom gradients as JSON (this app's own simple format). */
    fun customGradientsJson(): String = JSONObject().put("graphixGradients", 1).put("gradients", JSONArray().apply { customGradients.forEach { put(it.toJson()) } }).toString(2)

    suspend fun importGradients(bytes: ByteArray, name: String): Int {
        if (name.lowercase().endsWith(".grd")) {
            val f = files.tempFile("import-${System.nanoTime()}.grd")
            f.writeBytes(bytes)
            val r = Engine.run("gradient.presets.importGrd", json("path" to f.absolutePath))
            f.delete()
            if (!r.ok) {
                say(r.error ?: "import failed")
                return 0
            }
            loadLibraries()
            return 1
        }
        return runCatching {
            val o = JSONObject(String(bytes))
            val a = o.getJSONArray("gradients")
            var n = 0
            a.objects().forEach { customGradients += GradientDef.fromPreset(it, foreground, background); n++ }
            prefs.customGradients = JSONArray().apply { customGradients.forEach { put(it.toJson()) } }
            n
        }.getOrElse {
            say(it.message ?: "invalid gradient file")
            0
        }
    }

    // ---------------------------------------------------------------- patterns

    suspend fun loadLibraries() {
        val g = Engine.run("gradient.presets.list")
        if (g.ok) {
            gradientPresets.clear()
            g.obj?.optJSONArray("groups")?.objects()?.forEach { grp ->
                grp.optJSONArray("presets")?.objects()?.forEach { gradientPresets += grp.optString("name") to GradientDef.fromPreset(it, foreground, background) }
            }
        }
        val p = Engine.run("pattern.presets.list")
        if (p.ok) {
            patterns.clear()
            p.obj?.optJSONArray("groups")?.objects()?.forEach { grp ->
                grp.optJSONArray("patterns")?.objects()?.forEach {
                    patterns += PatternInfo(it.opt("id")?.toString() ?: it.optString("name"), it.optString("name"), it.optInt("width"), it.optInt("height"), grp.optString("name"))
                }
            }
            if (pattern == null || patterns.none { it.id == pattern?.id }) pattern = patterns.firstOrNull()
        }
    }

    private fun patternRef(p: PatternInfo): Any = p.id.toLongOrNull() ?: p.id

    suspend fun patternSwatch(p: PatternInfo, w: Int, h: Int, scale: Double, angle: Double): Bitmap? =
        Engine.swatch("layer.newFillLayer.pattern", json("pattern" to patternRef(p), "scale" to scale.coerceIn(1.0, 1000.0), "angle" to angle), w, h)

    fun patternFillLayer() {
        val p = pattern ?: return
        viewModelScope.launch {
            val r = exec("layer.newFillLayer.pattern", json("pattern" to patternRef(p), "scale" to patternScale.toDouble(), "angle" to patternAngle.toDouble()), refreshAfter = false)
            if (r.ok && patternOpacity < 100f) {
                doc.activeLayer?.let { Engine.run("layer.setProps", json("opacity" to patternOpacity / 100.0)) }
            }
            refresh()
        }
    }

    fun patternOverlay() {
        val p = pattern ?: return
        launch("layer.layerStyle.patternOverlay", json("pattern" to patternRef(p), "scale" to patternScale.toDouble(), "opacity" to patternOpacity.toDouble()))
    }

    fun patternFill() {
        val p = pattern ?: return
        launch("edit.fill", json("contents" to "pattern", "pattern" to patternRef(p), "scale" to patternScale.toDouble(), "angle" to patternAngle.toDouble()))
    }

    fun definePattern(name: String) {
        viewModelScope.launch {
            val params = json("name" to name.ifBlank { null })
            doc.selectionBounds?.takeIf { doc.hasSelection && it.size == 4 }?.let { b -> params.put("rect", jarr(b[0], b[1], b[0] + b[2], b[1] + b[3])) }
            val r = exec("edit.definePattern", params, refreshAfter = false)
            if (r.ok) loadLibraries()
        }
    }

    fun deletePattern(p: PatternInfo) {
        viewModelScope.launch {
            val r = exec("pattern.delete", json("pattern" to patternRef(p)), refreshAfter = false)
            if (r.ok) loadLibraries()
        }
    }

    suspend fun loadFonts() {
        if (!has("type.fonts")) return
        val arr = Engine.run("type.fonts").obj?.optJSONArray("families") ?: return
        fontFamilies = (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
    }

    /** Copies a font picked by the user into app storage and registers it with the engine. */
    suspend fun importFont(uri: Uri): Boolean {
        val app = getApplication<GraphixApp>()
        val name = files.displayName(uri).replace(Regex("[\\\\/:*?\"<>|]"), "_")
        val bytes = files.readBytes(uri, 64L shl 20) ?: run { say("cannot read $name"); return false }
        val dst = java.io.File(app.userFontsDir, name)
        Engine.call { dst.writeBytes(bytes) }
        val r = Engine.registerFont(dst.absolutePath)
        if (!r.ok) {
            Engine.call { dst.delete() }
            say(r.error ?: "not a font")
            return false
        }
        loadFonts()
        r.obj?.optJSONArray("families")?.optString(0)?.takeIf { it.isNotBlank() }?.let { textFont = it }
        return true
    }

    suspend fun loadBrushPresets() {
        if (!has("brush.presets.list")) return
        val r = Engine.run("brush.presets.list")
        brushPresets = r.obj?.optJSONArray("presets")?.objects()?.map {
            BrushPresetInfo(it.optString("name"), it.optBoolean("builtin"), it.optDouble("size", 20.0), it.optString("tip") == "sampled")
        }.orEmpty()
    }

    fun pickBrushPreset(p: BrushPresetInfo?) {
        brushPreset = p?.name
        if (p != null) brushSize = p.size.toFloat().coerceIn(1f, 500f)
    }

    /** Imports a Photoshop .abr brush file into the engine's brush library. */
    suspend fun importBrushes(bytes: ByteArray, name: String): Int {
        val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        val r = Engine.run("brush.presets.importAbr", json("data" to b64, "group" to name.substringBeforeLast('.')))
        if (!r.ok) {
            say(r.error ?: "import failed")
            return 0
        }
        loadBrushPresets()
        val imported = r.obj?.optJSONArray("imported")
        if (imported != null && imported.length() > 0) pickBrushPreset(brushPresets.firstOrNull { it.name == imported.optString(0) })
        return r.obj?.optInt("count") ?: 0
    }

    suspend fun importPatterns(bytes: ByteArray, name: String): Int {
        val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
        val r = Engine.run("pattern.import", json("data" to b64, "group" to name))
        if (!r.ok) {
            say(r.error ?: "import failed")
            return 0
        }
        loadLibraries()
        return r.obj?.optInt("count") ?: 0
    }

    suspend fun exportPatterns(uri: Uri, only: PatternInfo?): Boolean {
        val f = files.tempFile("export-${System.nanoTime()}.pat")
        val params = json("path" to f.absolutePath)
        if (only != null) params.put("patterns", jarr(patternRef(only)))
        val r = Engine.run("pattern.export", params)
        if (!r.ok) {
            say(r.error ?: "export failed")
            return false
        }
        val ok = files.copyToUri(f, uri)
        f.delete()
        return ok
    }

    // ---------------------------------------------------------------- saving

    suspend fun saveTo(uri: Uri, format: SaveFormat, quality: Int?): Boolean {
        busy = "save"
        val r = files.saveTo(uri, format, quality)
        busy = null
        if (!r.ok) {
            say(r.error ?: "save failed")
            return false
        }
        files.takePersistable(uri)
        if (format == SaveFormat.PROJECT || format == SaveFormat.PSD) {
            dirtySinceSave = false
            sourceUri = uri.toString()
            prefs.addRecent(Recent(uri.toString(), files.displayName(uri), System.currentTimeMillis(), doc.width, doc.height))
        }
        r.obj?.optJSONArray("warnings")?.let { w -> if (w.length() > 0) say((0 until w.length()).joinToString("\n") { w.optString(it) }) }
        return true
    }

    suspend fun share(format: SaveFormat, quality: Int?): android.content.Intent? {
        busy = "share"
        val (intent, r) = files.shareIntent(format, quality, doc.name.ifBlank { "graphix" })
        busy = null
        if (intent == null) say(r.error ?: "share failed")
        return intent
    }

    fun undo() = launch("edit.undo")
    fun redo() = launch("edit.redo")

    fun undoTo(index: Int) {
        val steps = doc.historyCurrent - index
        if (steps <= 0) return
        viewModelScope.launch {
            repeat(steps) { if (!Engine.run("edit.undo").ok) return@repeat }
            refresh()
        }
    }

    override fun onCleared() {
        autosaveJob?.cancel()
        super.onCleared()
    }
}
