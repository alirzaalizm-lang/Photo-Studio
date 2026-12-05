package com.graphix.studio.ui.editor

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import org.json.JSONArray
import org.json.JSONObject

enum class Tool { MOVE, BRUSH, ERASER, GRADIENT, BUCKET, RECT_SELECT, ELLIPSE_SELECT, LASSO, MAGIC_WAND, TEXT, SHAPE, CROP, EYEDROPPER, HAND }

enum class Panel { NONE, LAYERS, TOOLS, PROPERTIES, COLOR, GRADIENT, PATTERN, ADJUST, EXPORT, HISTORY, SETTINGS }

enum class GradientStyle(val id: String) { LINEAR("linear"), RADIAL("radial"), ANGLE("angle"), REFLECTED("reflected"), DIAMOND("diamond") }

@Immutable
data class LayerNode(
    val id: Long,
    val name: String,
    val kind: String,
    val visible: Boolean,
    val opacity: Double,
    val fill: Double,
    val blend: String,
    val depth: Int,
    val selected: Boolean,
    val hasMask: Boolean,
    val clipped: Boolean,
    val isGroup: Boolean,
    /** Content bounds [x, y, width, height] in document pixels; null for layers without pixels. */
    val bounds: List<Int>? = null,
)

@Immutable
data class DocInfo(
    val name: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val layers: List<LayerNode> = emptyList(),
    val activeLayer: Long? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val hasSelection: Boolean = false,
    val selectionBounds: IntArray? = null,
    val history: List<String> = emptyList(),
    val historyCurrent: Int = -1,
    val revision: Long = -1,
) {
    val active: LayerNode? get() = layers.firstOrNull { it.id == activeLayer }

    companion object {
        fun parse(o: JSONObject, revision: Long): DocInfo {
            val layers = ArrayList<LayerNode>()
            fun walk(a: JSONArray?, depth: Int) {
                if (a == null) return
                for (i in 0 until a.length()) {
                    val l = a.optJSONObject(i) ?: continue
                    val children = l.optJSONArray("children")
                    layers += LayerNode(
                        id = l.optLong("id"),
                        name = l.optString("name"),
                        kind = l.optString("kind"),
                        visible = l.optBoolean("visible", true),
                        opacity = l.optDouble("opacity", 1.0),
                        fill = l.optDouble("fill", 1.0),
                        blend = l.optString("blend", "Normal"),
                        depth = depth,
                        selected = l.optBoolean("selected"),
                        hasMask = l.optBoolean("hasMask"),
                        clipped = l.optBoolean("clipped"),
                        isGroup = children != null,
                        bounds = l.optJSONArray("bounds")?.takeIf { it.length() == 4 }?.let { b -> (0 until 4).map { b.optInt(it) } },
                    )
                    if (children != null && l.optBoolean("expanded", true)) walk(children, depth + 1)
                }
            }
            walk(o.optJSONArray("layers"), 0)
            val hist = ArrayList<String>()
            var current = -1
            o.optJSONArray("history")?.let { h ->
                for (i in 0 until h.length()) {
                    when (val e = h.opt(i)) {
                        is JSONObject -> {
                            hist += e.optString("name", e.optString("label", "#$i"))
                            if (e.optBoolean("current")) current = i
                        }
                        is String -> hist += e
                        else -> hist += e.toString()
                    }
                }
            }
            val sb = o.optJSONArray("selectionBounds")?.let { a -> IntArray(a.length()) { a.optInt(it) } }
            return DocInfo(
                name = o.optString("name"),
                width = o.optInt("width"),
                height = o.optInt("height"),
                layers = layers,
                activeLayer = if (o.isNull("activeLayer")) null else o.optLong("activeLayer"),
                canUndo = o.optBoolean("canUndo"),
                canRedo = o.optBoolean("canRedo"),
                hasSelection = o.optBoolean("hasSelection"),
                selectionBounds = sb,
                history = hist,
                historyCurrent = if (current >= 0) current else hist.size - 1,
                revision = revision,
            )
        }
    }
}

@Immutable
data class ColorStop(val pos: Double, val color: Int)

@Immutable
data class OpacityStop(val pos: Double, val opacity: Double) // opacity 0..100

@Immutable
data class GradientDef(
    val name: String = "Custom",
    val stops: List<ColorStop> = listOf(ColorStop(0.0, 0xFF000000.toInt()), ColorStop(1.0, 0xFFFFFFFF.toInt())),
    val opacity: List<OpacityStop> = listOf(OpacityStop(0.0, 100.0), OpacityStop(1.0, 100.0)),
    val style: GradientStyle = GradientStyle.LINEAR,
    val angle: Double = 90.0,
    val scale: Double = 100.0,
    val reverse: Boolean = false,
) {
    fun stopsJson(): JSONArray = JSONArray().apply { stops.sortedBy { it.pos }.forEach { put(JSONArray().put(it.pos).put(hex(it.color))) } }
    fun transparencyJson(): JSONArray = JSONArray().apply { opacity.sortedBy { it.pos }.forEach { put(JSONArray().put(it.pos).put(it.opacity)) } }

    /** Stored form for the custom gradient library. */
    fun toJson(): JSONObject = JSONObject().put("name", name).put("stops", stopsJson()).put("transparency", transparencyJson())

    companion object {
        /** Parse an engine preset (`{name, stops:[[t,"#hex"|"foreground"|"background"]], transparency:[[t,0..100]]}`). */
        fun fromPreset(o: JSONObject, fg: Int, bg: Int): GradientDef {
            val stops = ArrayList<ColorStop>()
            o.optJSONArray("stops")?.let { a ->
                for (i in 0 until a.length()) {
                    val s = a.optJSONArray(i) ?: continue
                    val c = when (val v = s.optString(1)) {
                        "foreground" -> fg
                        "background" -> bg
                        else -> parseHex(v) ?: continue
                    }
                    stops += ColorStop(s.optDouble(0), c)
                }
            }
            val op = ArrayList<OpacityStop>()
            o.optJSONArray("transparency")?.let { a ->
                for (i in 0 until a.length()) {
                    val s = a.optJSONArray(i) ?: continue
                    op += OpacityStop(s.optDouble(0), s.optDouble(1, 100.0))
                }
            }
            return GradientDef(
                name = o.optString("name", "Custom"),
                stops = stops.ifEmpty { GradientDef().stops },
                opacity = op.ifEmpty { GradientDef().opacity },
            )
        }
    }
}

fun hex(c: Int): String = String.format("#%06x", c and 0xFFFFFF)

fun parseHex(s: String): Int? {
    val t = s.trim().removePrefix("#")
    if (t.length != 6 && t.length != 8) return null
    val v = t.toLongOrNull(16) ?: return null
    return if (t.length == 6) (0xFF000000L or v).toInt() else v.toInt()
}

/** One entry of the engine's brush library (`brush.presets.list`). */
data class BrushPresetInfo(val name: String, val builtin: Boolean, val size: Double, val sampled: Boolean)

/** A two-finger layer transform in progress (Move tool): about `pivot`, in document pixels. */
@Immutable
data class LiveTransform(val pivot: Offset, val scale: Float, val rotationDeg: Float, val dx: Float, val dy: Float)
