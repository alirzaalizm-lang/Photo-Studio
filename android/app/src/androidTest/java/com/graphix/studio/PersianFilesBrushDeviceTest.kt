package com.graphix.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.text.TextPaint
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.graphix.studio.data.Files
import com.graphix.studio.data.SaveFormat
import com.graphix.studio.engine.Engine
import com.graphix.studio.engine.Reply
import com.graphix.studio.engine.jarr
import com.graphix.studio.engine.json
import com.graphix.studio.engine.objects
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.MethodSorters
import java.io.File
import kotlin.math.sqrt

/**
 * T26–T31: Persian shaping and bidi checked against Android's own text renderer, the Storage
 * Access Framework paths (content:// read and write), autosave recovery and brush presets.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class PersianFilesBrushDeviceTest {
    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val files by lazy { Files(ctx) }

    private fun ok(r: Reply, what: String): Reply {
        assertTrue("$what failed: ${r.error}", r.ok)
        return r
    }

    private fun run(id: String, p: JSONObject = JSONObject()) = runBlocking { ok(Engine.run(id, p), id) }
    private fun newDoc(w: Int, h: Int) = run("file.new", json("width" to w, "height" to h, "background" to "white"))
    private fun pixels(w: Int, h: Int): IntArray = runBlocking {
        val f = Engine.render(0, 0, w, h, w, h, 8)
        assertNotNull("render returned nothing", f)
        IntArray(w * h).also { f!!.bitmap.getPixels(it, 0, w, 0, 0, w, h) }
    }

    @Before
    fun clean() = runBlocking {
        assertTrue("engine library failed to load: ${Engine.loadError}", Engine.available)
        Engine.closeAll()
        Unit
    }

    // ------------------------------------------------------------------ ink measurement helpers

    /** Per-column ink amount (0..1 darkness summed down each column) of an ARGB image on white. */
    private fun columnInk(px: IntArray, w: Int, h: Int): DoubleArray = DoubleArray(w) { x ->
        var s = 0.0
        for (y in 0 until h) s += 1.0 - (Color.red(px[y * w + x]) + Color.green(px[y * w + x]) + Color.blue(px[y * w + x])) / 765.0
        s
    }

    /** The ink profile cropped to its inked extent and resampled to `bins` columns. */
    private fun normalizedProfile(ink: DoubleArray, bins: Int = 120): DoubleArray {
        val first = ink.indexOfFirst { it > 0.3 }
        val last = ink.indexOfLast { it > 0.3 }
        assertTrue("no ink found", first in 0..last)
        val span = (last - first + 1).toDouble()
        return DoubleArray(bins) { b ->
            val a = first + b * span / bins
            val e = first + (b + 1) * span / bins
            var s = 0.0
            var x = a.toInt()
            while (x < e && x <= last) { s += ink[x]; x++ }
            s
        }
    }

    private fun inkWidth(ink: DoubleArray): Int {
        val first = ink.indexOfFirst { it > 0.3 }
        val last = ink.indexOfLast { it > 0.3 }
        return if (first < 0) 0 else last - first + 1
    }

    private fun correlation(a: DoubleArray, b: DoubleArray): Double {
        val ma = a.average()
        val mb = b.average()
        var num = 0.0; var da = 0.0; var db = 0.0
        for (i in a.indices) { num += (a[i] - ma) * (b[i] - mb); da += (a[i] - ma) * (a[i] - ma); db += (b[i] - mb) * (b[i] - mb) }
        return num / sqrt(da * db)
    }

    /** Engine rendering of one Vazirmatn text line, as a column-ink profile. */
    private fun engineInk(text: String, w: Int = 900, h: Int = 160): DoubleArray {
        newDoc(w, h)
        run("type.create", json("x" to 30, "y" to 110, "text" to text, "size" to 72, "color" to "#000000", "font" to "Vazirmatn"))
        return columnInk(pixels(w, h), w, h)
    }

    /** Android's own rendering (HarfBuzz shaping + ICU bidi) of the same text in the same font. */
    private fun androidInk(text: String, w: Int = 900, h: Int = 160): DoubleArray {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Color.WHITE)
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = ResourcesCompat.getFont(ctx, R.font.vazirmatn_regular)
            textSize = 72f
            color = Color.BLACK
        }
        // Canvas.drawText applies the bidi algorithm with the paragraph direction taken from the
        // first strong character (Persian → RTL), like the engine's auto direction.
        c.drawText(text, 30f, 110f, paint)
        return IntArray(w * h).also { bmp.getPixels(it, 0, w, 0, 0, w, h) }.let { columnInk(it, w, h) }
    }

    // ------------------------------------------------------------------------------- tests

    @Test
    fun t26_persianLettersJoin() {
        // Four BEH joined use the narrow initial/medial/final forms; separated by ZWNJ each one
        // is the wide isolated form. Without Arabic-script shaping both would look the same.
        val joined = inkWidth(engineInk("بببب"))
        val isolated = inkWidth(engineInk("ب\u200Cب\u200Cب\u200Cب"))
        assertTrue("joined width $joined must be clearly narrower than isolated $isolated", joined > 0 && joined < isolated * 0.8)
        // Same comparison through Android as a sanity check of the measure itself.
        val aj = inkWidth(androidInk("بببب"))
        val ai = inkWidth(androidInk("ب\u200Cب\u200Cب\u200Cب"))
        assertTrue("android joined $aj vs isolated $ai", aj < ai * 0.8)
    }

    @Test
    fun t27_persianAndMixedTextMatchAndroidShapingAndOrder() {
        for (text in listOf("سلام دنیا", "گرافیک PhotoStudio ۱۴۰۵")) {
            val e = normalizedProfile(engineInk(text))
            val a = normalizedProfile(androidInk(text))
            val same = correlation(e, a)
            val mirrored = correlation(e, a.reversedArray())
            assertTrue(
                "'$text': engine vs Android ink profile correlation $same (mirrored order $mirrored) — " +
                    "shaping or right-to-left ordering differs from Android",
                same > 0.7 && same > mirrored + 0.1,
            )
        }
    }

    private fun shareUri(name: String): Pair<File, android.net.Uri> {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs() }
        val f = File(dir, name).apply { delete(); createNewFile() }
        return f to FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
    }

    @Test
    fun t28_saveThroughContentUriPngJpegPsdProject() = runBlocking {
        newDoc(120, 80)
        run("layer.new.layer", json("name" to "Ink"))
        run("paint.stroke", json("points" to jarr(jarr(10, 40), jarr(110, 40)), "size" to 10, "hardness" to 1, "color" to "#ff0000"))
        for (fmt in listOf(SaveFormat.PNG, SaveFormat.JPEG, SaveFormat.PSD, SaveFormat.PROJECT)) {
            val (f, uri) = shareUri("saf-test.${fmt.ext}")
            ok(files.saveTo(uri, fmt, if (fmt == SaveFormat.JPEG) 10 else null), "save ${fmt.ext} to $uri")
            assertTrue("${fmt.ext}: nothing written through the content URI", f.length() > 100)
            if (fmt == SaveFormat.PNG || fmt == SaveFormat.JPEG) {
                val bmp = ctx.contentResolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }
                assertNotNull("${fmt.ext} written via SAF does not decode", bmp)
                assertEquals(120, bmp!!.width)
                assertTrue("red stroke survives in ${fmt.ext}", Color.red(bmp.getPixel(60, 40)) > 200 && Color.green(bmp.getPixel(60, 40)) < 60)
            }
        }
    }

    @Test
    fun t29_openThroughContentUriKeepsLayers() = runBlocking {
        newDoc(90, 60)
        run("layer.new.layer", json("name" to "A"))
        run("layer.new.layer", json("name" to "B"))
        val (_, uri) = shareUri("saf-open.psd")
        ok(files.saveTo(uri, SaveFormat.PSD), "save psd")
        Engine.closeAll()
        val r = ok(files.open(uri, 0), "open psd from content URI").obj!!
        assertEquals(90, r.getInt("width"))
        assertTrue("layers kept: $r", r.optInt("layers") >= 3)
        assertEquals("saf-open.psd", files.displayName(uri))
    }

    @Test
    fun t30_autosaveIsOfferedForRecoveryAndReopens() = runBlocking {
        files.pendingRecoveries().forEach { files.clearAutosave(it.first.nameWithoutExtension) }
        newDoc(70, 50)
        run("type.create", json("x" to 5, "y" to 30, "text" to "بازیابی", "size" to 20, "color" to "#000000", "font" to "Vazirmatn"))
        val slot = "test-slot"
        ok(files.autosave(slot), "autosave")
        files.writeAutosaveMeta(slot, "طرح من", null)
        // A killed session leaves the autosave behind; the next launch lists it.
        Engine.closeAll()
        val pending = files.pendingRecoveries()
        assertEquals(1, pending.size)
        assertEquals("طرح من", pending[0].second.getString("name"))
        val r = ok(files.openLocal(pending[0].first, "طرح من"), "reopen autosave").obj!!
        assertEquals(70, r.getInt("width"))
        val layers = ok(Engine.inspect(), "inspect").obj!!.getJSONArray("layers").objects()
        assertTrue("text layer survives recovery: $layers", layers.any { it.optString("kind").contains("type", ignoreCase = true) || it.optString("kind").contains("text", ignoreCase = true) })
        files.clearAutosave(slot)
        assertTrue(files.pendingRecoveries().isEmpty())
    }

    @Test
    fun t31_brushPresetsListAndPaint() {
        val presets = run("brush.presets.list").obj!!.getJSONArray("presets").objects()
        assertTrue("the engine ships brush presets", presets.isNotEmpty())
        newDoc(200, 100)
        run("layer.new.layer", json("name" to "Ink"))
        val before = pixels(200, 100)
        val name = presets.first().getString("name")
        run("paint.stroke", json("points" to jarr(jarr(20, 50), jarr(180, 50)), "size" to 20, "preset" to name, "color" to "#0000ff"))
        val after = pixels(200, 100)
        assertFalse("stroke with preset '$name' changed nothing", before.contentEquals(after))
        // An unknown preset is an error, not a crash.
        assertFalse(runBlocking { Engine.run("paint.stroke", json("points" to jarr(jarr(1, 1), jarr(5, 5)), "preset" to "no such brush")) }.ok)
    }

    @Test
    fun t32_importedFontRegistersAndRendersText() = runBlocking {
        val f = File(ctx.cacheDir, "imported-font.ttf")
        ctx.resources.openRawResource(R.font.vazirmatn_bold).use { input -> f.outputStream().use { input.copyTo(it) } }
        val r = ok(Engine.registerFont(f.absolutePath), "register font").obj!!
        val family = r.getJSONArray("families").getString(0)
        assertTrue("family name: $family", family.isNotBlank())
        newDoc(300, 100)
        run("type.create", json("x" to 10, "y" to 70, "text" to "فونت Font", "size" to 48, "color" to "#000000", "font" to family))
        assertTrue("imported font draws text", pixels(300, 100).count { Color.red(it) < 100 } > 150)
        val notFont = File(ctx.cacheDir, "not-a-font.ttf").apply { writeText("hello") }
        assertFalse("a non-font file must be refused", Engine.registerFont(notFont.absolutePath).ok)
    }
}
