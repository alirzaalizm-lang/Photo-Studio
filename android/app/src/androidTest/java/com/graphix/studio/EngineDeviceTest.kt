package com.graphix.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.graphix.studio.engine.Engine
import com.graphix.studio.engine.Reply
import com.graphix.studio.engine.jarr
import com.graphix.studio.engine.json
import com.graphix.studio.engine.objects
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File

/**
 * Runs the real PhotoCraft engine inside the Android app process (libgraphix_bridge.so) and
 * checks results by rendering through the same path the canvas uses. Numbered T01…T24 to match
 * docs/android/TEST_REPORT.md; T25 is the UI test in EditorUiTest.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class EngineDeviceTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun dir() = File(ctx.cacheDir, "device-tests").apply { mkdirs() }

    private fun ok(r: Reply, what: String): Reply {
        assertTrue("$what failed: ${r.error}", r.ok)
        return r
    }

    private fun run(id: String, p: JSONObject = JSONObject()) = runBlocking { ok(Engine.run(id, p), id) }
    private fun newDoc(w: Int = 200, h: Int = 120, bg: String = "white") = run("file.new", json("width" to w, "height" to h, "background" to bg))
    private fun inspect(): JSONObject = runBlocking { ok(Engine.inspect(), "inspect").obj!! }
    private fun pixels(w: Int, h: Int): IntArray = runBlocking {
        val f = Engine.render(0, 0, w, h, w, h, 8)
        assertNotNull("render returned nothing", f)
        val px = IntArray(f!!.bitmap.width * f.bitmap.height)
        f.bitmap.getPixels(px, 0, f.bitmap.width, 0, 0, f.bitmap.width, f.bitmap.height)
        px
    }
    private fun px(a: IntArray, w: Int, x: Int, y: Int) = a[y * w + x] and 0xFFFFFF
    private fun layerCount(o: JSONObject = inspect()): Int {
        var n = 0
        fun walk(a: JSONArray?) { a?.objects()?.forEach { n++; walk(it.optJSONArray("children")) } }
        walk(o.optJSONArray("layers"))
        return n
    }

    @Before
    fun clean() = runBlocking {
        assertTrue("engine library failed to load: ${Engine.loadError}", Engine.available)
        Engine.closeAll()
        Unit
    }

    @Test
    fun t01_engineLoadsWithFullCommandRegistry() = runBlocking {
        val info = ok(Engine.info(), "info").obj!!
        assertEquals("PhotoCraft", info.optString("engine"))
        val cmds = Engine.loadCommands()
        assertTrue("only ${cmds.size} commands", cmds.size > 1000)
        listOf("file.new", "paint.stroke", "paint.gradient", "layer.newFillLayer.pattern", "type.create", "file.saveACopy").forEach { assertTrue(it, it in cmds) }
    }

    @Test
    fun t02_newDocumentHasRequestedSizeAndBackground() {
        newDoc(321, 123)
        val o = inspect()
        assertEquals(321, o.getInt("width"))
        assertEquals(123, o.getInt("height"))
        val p = pixels(321, 123)
        assertEquals(0xFFFFFF, px(p, 321, 10, 10))
    }

    @Test
    fun t03_brushStrokePaintsAndUndoRedoWork() {
        newDoc()
        val before = pixels(200, 120)
        run("paint.stroke", json("points" to jarr(jarr(20, 60), jarr(180, 60)), "size" to 12, "hardness" to 1, "color" to "#ff0000"))
        val after = pixels(200, 120)
        assertEquals(0xFF0000, px(after, 200, 100, 60))
        assertTrue(inspect().getBoolean("canUndo"))
        run("edit.undo")
        assertTrue(before.contentEquals(pixels(200, 120)))
        run("edit.redo")
        assertTrue(after.contentEquals(pixels(200, 120)))
    }

    @Test
    fun t04_pressureStrokeAndEraser() {
        newDoc(200, 120, "transparent")
        run("layer.new.layer", json("name" to "Ink"))
        run("paint.stroke", json("points" to jarr(jarr(20, 60, 0.2), jarr(100, 60, 1.0), jarr(180, 60, 0.3)), "size" to 20, "hardness" to 1, "color" to "#0000ff"))
        assertEquals(0x0000FF, px(pixels(200, 120), 200, 100, 60))
        run("paint.stroke", json("points" to jarr(jarr(100, 20), jarr(100, 100)), "size" to 30, "hardness" to 1, "erase" to true, "mode" to "clear"))
        assertNotEquals(0x0000FF, px(pixels(200, 120), 200, 100, 60))
    }

    @Test
    fun t05_layersAddDuplicateReorderDelete() {
        newDoc()
        val n0 = layerCount()
        run("layer.new.layer", json("name" to "A"))
        run("layer.duplicate")
        assertEquals(n0 + 2, layerCount())
        run("layer.arrange.sendBackward")
        run("layer.delete")
        assertEquals(n0 + 1, layerCount())
        run("layer.new.layer", json("name" to "B"))
        run("paint.stroke", json("points" to jarr(jarr(10, 10), jarr(50, 10)), "size" to 6, "color" to "#00ff00"))
        run("layer.mergeDown")
        assertEquals(n0 + 1, layerCount())
    }

    @Test
    fun t06_layerOpacityBlendVisibility() {
        newDoc()
        run("layer.new.layer", json("name" to "Red"))
        run("edit.fill", json("contents" to "color", "color" to "#ff0000"))
        val id = inspect().getLong("activeLayer")
        run("layer.setProps", json("layer" to id, "opacity" to 0.5))
        val half = px(pixels(200, 120), 200, 50, 50)
        assertTrue("50%% red over white should be pink, got ${Integer.toHexString(half)}", (half shr 8 and 0xFF) in 100..160)
        run("layer.setProps", json("layer" to id, "opacity" to 1.0, "blend" to "Multiply"))
        assertEquals(0xFF0000, px(pixels(200, 120), 200, 50, 50))
        run("layer.setProps", json("layer" to id, "visible" to false))
        assertEquals(0xFFFFFF, px(pixels(200, 120), 200, 50, 50))
    }

    @Test
    fun t07_allFiveGradientStylesRenderDifferently() {
        val results = HashSet<String>()
        for (style in listOf("linear", "radial", "angle", "reflected", "diamond")) {
            newDoc(120, 120)
            run("paint.gradient", json("from" to jarr(60, 60), "to" to jarr(110, 60), "style" to style, "colors" to jarr("#000000", "#ffffff")))
            val p = pixels(120, 120)
            results += listOf(px(p, 120, 10, 10), px(p, 120, 60, 10), px(p, 120, 10, 60), px(p, 120, 90, 90)).joinToString()
            runBlocking { Engine.closeAll() }
        }
        assertEquals("each style gives a different field", 5, results.size)
    }

    @Test
    fun t08_gradientStopsOpacityStopsReverse() {
        newDoc(100, 20)
        val stops = jarr(jarr(0, "#ff0000"), jarr(0.5, "#00ff00"), jarr(1, "#0000ff"))
        run("paint.gradient", json("from" to jarr(0, 10), "to" to jarr(100, 10), "stops" to stops, "transparency" to jarr(jarr(0, 100), jarr(1, 100))))
        val a = pixels(100, 20)
        assertTrue((px(a, 100, 2, 10) shr 16) > 200)
        assertTrue((px(a, 100, 50, 10) shr 8 and 0xFF) > 200)
        run("edit.undo")
        run("paint.gradient", json("from" to jarr(0, 10), "to" to jarr(100, 10), "stops" to stops, "reverse" to true))
        assertTrue((px(pixels(100, 20), 100, 2, 10) and 0xFF) > 200)
        run("edit.undo")
        run("paint.gradient", json("from" to jarr(0, 10), "to" to jarr(100, 10), "colors" to jarr("#000000", "#000000"), "transparency" to jarr(jarr(0, 100), jarr(1, 0))))
        val c = pixels(100, 20)
        assertTrue("opacity stops fade to the white background", (px(c, 100, 97, 10) and 0xFF) > 200 && (px(c, 100, 2, 10) and 0xFF) < 40)
    }

    @Test
    fun t09_gradientFillLayerAndGradientOverlay() {
        newDoc(100, 100)
        val n = layerCount()
        run("layer.newFillLayer.gradient", json("from" to "#ff0000", "to" to "#0000ff", "angle" to 0, "style" to "linear", "scale" to 100))
        assertEquals(n + 1, layerCount())
        val p = pixels(100, 100)
        assertNotEquals(px(p, 100, 5, 50), px(p, 100, 95, 50))
        run("layer.new.layer", json("name" to "Shape"))
        run("edit.fill", json("contents" to "color", "color" to "#ffffff"))
        run("layer.layerStyle.gradientOverlay", json("stops" to jarr(jarr(0, "#000000"), jarr(1, "#00ff00")), "opacityStops" to jarr(jarr(0, 100), jarr(1, 100))))
        assertNotEquals(0xFFFFFF, px(pixels(100, 100), 100, 90, 50))
    }

    @Test
    fun t10_patternDefineFillLayerWithScaleRotation() = runBlocking {
        newDoc(64, 64)
        run("paint.stroke", json("points" to jarr(jarr(0, 0), jarr(32, 32)), "size" to 8, "color" to "#ff00ff"))
        val id = run("edit.definePattern", json("name" to "Diag", "rect" to jarr(0, 0, 32, 32))).obj!!.get("pattern")
        val list = run("pattern.presets.list").obj!!
        val names = list.getJSONArray("groups").objects().flatMap { it.getJSONArray("patterns").objects().map { p -> p.optString("name") } }
        assertTrue("Diag" in names)
        Engine.closeAll()
        newDoc(128, 128)
        run("layer.newFillLayer.pattern", json("pattern" to id, "scale" to 50, "angle" to 30))
        val p = pixels(128, 128)
        assertTrue("pattern visible", p.any { (it and 0xFFFFFF) != 0xFFFFFF })
    }

    @Test
    fun t11_patternOverlayFillAndSeamlessSwatch() = runBlocking {
        newDoc(64, 64)
        run("layer.new.layer", json("name" to "Base"))
        run("edit.fill", json("contents" to "color", "color" to "#ffffff"))
        run("layer.layerStyle.patternOverlay", json("scale" to 100))
        run("edit.fill", json("contents" to "pattern", "scale" to 100))
        val bmp = Engine.swatch("layer.newFillLayer.pattern", JSONObject(), 96, 96)
        assertNotNull(bmp)
        assertEquals(96, bmp!!.width)
        assertEquals(64, inspect().getInt("width"))
    }

    @Test
    fun t12_persianAndMixedTextLayers() {
        // The Persian font the app installs into the engine's font store must be visible to the
        // engine's font catalog; otherwise Persian would render as missing-glyph boxes.
        val fonts = run("type.fonts").result.toString()
        assertTrue("Vazirmatn not in the engine's font list: ${fonts.take(400)}", fonts.contains("Vazirmatn"))
        newDoc(400, 160)
        val n = layerCount()
        run("type.create", json("x" to 20, "y" to 70, "text" to "سلام دنیا ۱۲۳", "size" to 40, "color" to "#000000", "font" to "Vazirmatn"))
        run("type.create", json("x" to 20, "y" to 140, "text" to "طراحی Graphix 2026", "size" to 32, "color" to "#000000", "font" to "Vazirmatn"))
        assertEquals(n + 2, layerCount())
        val p = pixels(400, 160)
        val dark = p.count { (it and 0xFF) < 100 }
        assertTrue("text renders glyphs ($dark dark pixels)", dark > 200)
    }

    @Test
    fun t13_selectionsRectLassoWandAndFill() {
        newDoc(100, 100)
        run("select.rect", json("x" to 10, "y" to 10, "width" to 30, "height" to 30))
        assertTrue(inspect().getBoolean("hasSelection"))
        run("edit.fill", json("contents" to "color", "color" to "#00ff00"))
        val p = pixels(100, 100)
        assertEquals(0x00FF00, px(p, 100, 20, 20))
        assertEquals(0xFFFFFF, px(p, 100, 60, 60))
        run("select.lasso", json("points" to jarr(jarr(50, 50), jarr(90, 50), jarr(70, 90))))
        run("select.magicWand", json("x" to 20, "y" to 20, "tolerance" to 10))
        run("select.inverse")
        run("select.deselect")
        assertFalse(inspect().getBoolean("hasSelection"))
    }

    @Test
    fun t14_moveScaleRotateTransform() {
        newDoc(100, 100, "transparent")
        run("layer.new.layer", json("name" to "Box"))
        run("select.rect", json("x" to 0, "y" to 0, "width" to 20, "height" to 20))
        run("edit.fill", json("contents" to "color", "color" to "#ff0000"))
        run("select.deselect")
        run("edit.transform", json("dx" to 50, "dy" to 50))
        val p = pixels(100, 100)
        assertEquals(0xFF0000, px(p, 100, 60, 60))
        run("edit.transform", json("scaleX" to 200, "scaleY" to 200, "rotate" to 45))
        run("edit.transform.flipHorizontal")
    }

    @Test
    fun t15_cropRotateCanvasResize() {
        newDoc(200, 100)
        run("image.crop", json("x" to 10, "y" to 10, "width" to 120, "height" to 60))
        assertEquals(120, inspect().getInt("width"))
        run("image.imageRotation.90cw")
        assertEquals(60, inspect().getInt("width"))
        run("image.imageSize", json("width" to 30, "height" to 60))
        assertEquals(30, inspect().getInt("width"))
    }

    @Test
    fun t16_filtersAndAdjustments() {
        newDoc(100, 100)
        run("paint.stroke", json("points" to jarr(jarr(10, 50), jarr(90, 50)), "size" to 4, "hardness" to 1, "color" to "#000000"))
        val sharp = pixels(100, 100)
        run("filter.blur.gaussianBlur", json("radius" to 4))
        assertFalse(sharp.contentEquals(pixels(100, 100)))
        run("image.adjustments.hueSaturation", json("hue" to 90, "saturation" to 20))
        run("image.adjustments.brightnessContrast", json("brightness" to 30, "contrast" to 10))
        run("image.adjustments.invert")
        assertTrue((px(pixels(100, 100), 100, 5, 5) and 0xFF) < 60)
        run("layer.newAdjustmentLayer.invert")
    }

    private fun saveReopen(ext: String): JSONObject = runBlocking {
        val f = File(dir(), "roundtrip.$ext").apply { delete() }
        ok(Engine.run("file.saveACopy", json("path" to f.absolutePath)), "save $ext")
        assertTrue("$ext written", f.length() > 0)
        Engine.closeAll()
        ok(Engine.open(f.absolutePath, f.name, 0, false), "open $ext").obj!!
    }

    @Test
    fun t17_psdSaveAndReopenKeepsLayers() {
        newDoc(80, 60)
        run("layer.new.layer", json("name" to "Top"))
        run("paint.stroke", json("points" to jarr(jarr(10, 30), jarr(70, 30)), "size" to 6, "color" to "#123456"))
        val n = layerCount()
        val r = saveReopen("psd")
        assertEquals(80, r.getInt("width"))
        assertEquals(n, layerCount())
        assertTrue(inspect().toString().contains("Top"))
    }

    @Test
    fun t18_projectSaveAndReopenKeepsEditableText() {
        newDoc(200, 80)
        run("type.create", json("x" to 10, "y" to 50, "text" to "پروژه", "size" to 30, "font" to "Vazirmatn"))
        run("layer.newFillLayer.gradient", json("from" to "#ff0000", "to" to "#0000ff"))
        val n = layerCount()
        saveReopen("pcraft")
        assertEquals(n, layerCount())
        val kinds = inspect().getJSONArray("layers").objects().map { it.optString("kind") }
        assertTrue("kinds=$kinds", kinds.any { it.contains("text", true) || it.contains("type", true) })
    }

    @Test
    fun t19_exportPngAndJpegDecodeOnAndroid() = runBlocking {
        newDoc(90, 70)
        run("paint.stroke", json("points" to jarr(jarr(5, 5), jarr(80, 60)), "size" to 5, "color" to "#ff0000"))
        for ((ext, q) in listOf("png" to null, "jpg" to 8)) {
            val f = File(dir(), "export.$ext").apply { delete() }
            val p = json("path" to f.absolutePath)
            if (q != null) p.put("quality", q)
            ok(Engine.run("file.saveACopy", p), "export $ext")
            val bmp = BitmapFactory.decodeFile(f.absolutePath)
            assertNotNull("$ext decodes with Android's decoder", bmp)
            assertEquals(90, bmp.width)
            assertEquals(70, bmp.height)
        }
    }

    @Test
    fun t20_openImagesMadeByAndroid() = runBlocking {
        val bmp = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF00FF00.toInt()) }
        for ((ext, fmt) in listOf("png" to Bitmap.CompressFormat.PNG, "jpg" to Bitmap.CompressFormat.JPEG)) {
            val f = File(dir(), "android.$ext")
            f.outputStream().use { bmp.compress(fmt, 95, it) }
            val r = ok(Engine.open(f.absolutePath, f.name, 0, false), "open $ext").obj!!
            assertEquals(64, r.getInt("width"))
            assertTrue((px(pixels(64, 48), 64, 10, 10) shr 8 and 0xFF) > 200)
            Engine.closeAll()
        }
    }

    @Test
    fun t21_oversizedFileIsRefusedNotCrashed() = runBlocking {
        newDoc(1500, 1500)
        val f = File(dir(), "big.psd").apply { delete() }
        ok(Engine.run("file.saveACopy", json("path" to f.absolutePath)), "save big psd")
        Engine.closeAll()
        val r = Engine.open(f.absolutePath, f.name, 1L shl 20, false)
        assertFalse("1 MB budget must refuse a 9 MB-pixel PSD", r.ok)
        assertNotNull(r.error)
        // The engine is still healthy afterwards.
        newDoc(10, 10)
        Unit
    }

    @Test
    fun t22_viewportRenderNeverUpscalesAndCropsRegions() = runBlocking {
        newDoc(400, 300)
        val full = Engine.render(0, 0, 400, 300, 200, 150, 8)!!
        assertEquals(200, full.bitmap.width)
        val zoomed = Engine.render(100, 100, 150, 130, 500, 300, 8)!!
        assertEquals("area 50×30 is not upscaled", 50, zoomed.bitmap.width)
        assertEquals(30, zoomed.bitmap.height)
        assertTrue(Engine.render(0, 0, 0, 0, 10, 10, 8) == null)
    }

    @Test
    fun t23_swatchesLeaveTheDocumentUntouched() = runBlocking {
        newDoc(50, 50)
        val rev = Engine.revision()
        val g = Engine.swatch("layer.newFillLayer.gradient", json("from" to "#000000", "to" to "#ffffff", "style" to "radial"), 64, 32)
        assertNotNull(g)
        assertEquals(rev, Engine.revision())
        assertEquals(50, inspect().getInt("width"))
        assertTrue(Engine.swatch("edit.fill", JSONObject(), 8, 8) == null)
    }

    @Test
    fun t24_errorsAreReportedAndMemoryCanBeTrimmed() = runBlocking {
        assertFalse(Engine.run("no.such.command").ok)
        assertFalse(Engine.inspect().ok)
        newDoc(100, 100)
        assertFalse(Engine.run("image.crop", json("x" to 0, "y" to 0, "width" to 0, "height" to 0)).ok)
        Engine.trimMemory()
        assertNotNull(Engine.render(0, 0, 100, 100, 100, 100, 8))
        val closed = ok(Engine.closeAll(), "closeAll").obj!!.getInt("closed")
        assertEquals(1, closed)
    }
}
