package com.graphix.studio.engine

import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.util.concurrent.Executors

/** One engine reply. */
data class Reply(val ok: Boolean, val result: Any?, val error: String?, val revision: Long, val documents: Int) {
    val obj: JSONObject? get() = result as? JSONObject
    val arr: JSONArray? get() = result as? JSONArray

    companion object {
        fun parse(text: String): Reply = try {
            val o = JSONObject(text)
            Reply(
                ok = o.optBoolean("ok"),
                result = if (o.has("result")) o.get("result") else null,
                error = if (o.has("error")) o.optString("error") else null,
                revision = o.optLong("revision", -1),
                documents = o.optInt("documents", 0),
            )
        } catch (e: Exception) {
            Reply(false, null, "malformed engine reply: ${e.message}", -1, 0)
        }

        fun failure(message: String) = Reply(false, null, message, -1, 0)
    }
}

/** A rendered frame: the document area it shows and the bitmap. */
class Frame(val bitmap: Bitmap, val x0: Int, val y0: Int, val x1: Int, val y1: Int, val revision: Long)

/**
 * Kotlin side of the PhotoCraft engine. All native calls run on one dedicated thread with a large
 * stack (the engine's recursive layer/effect code needs more than Android's default 1 MB), so the
 * UI thread never blocks on the engine and calls are naturally serialized.
 */
object Engine {
    private val thread = Executors.newSingleThreadExecutor { r -> Thread(null, r, "photocraft-engine", 64L shl 20) }
    val dispatcher: CoroutineDispatcher = thread.asCoroutineDispatcher()

    val available: Boolean get() = NativeBridge.loadError == null
    val loadError: String? get() = NativeBridge.loadError?.let { "${it.javaClass.simpleName}: ${it.message}" }

    /** Commands present in this engine build (filled by [loadCommands]). */
    @Volatile
    var commands: Set<String> = emptySet()
        private set

    private var scratch = ByteArray(0)

    suspend fun <T> call(block: () -> T): T = withContext(dispatcher) { block() }

    fun initBlocking(env: Map<String, String>): Reply {
        if (!available) return Reply.failure(loadError ?: "native library missing")
        return Reply.parse(NativeBridge.nativeInit(JSONObject(env as Map<*, *>).toString()))
    }

    suspend fun run(id: String, params: JSONObject = JSONObject()): Reply = call { runBlocking(id, params) }

    fun runBlocking(id: String, params: JSONObject = JSONObject()): Reply {
        if (!available) return Reply.failure(loadError ?: "native library missing")
        return Reply.parse(NativeBridge.nativeRun(id, params.toString()))
    }

    suspend fun inspect(): Reply = call { if (available) Reply.parse(NativeBridge.nativeInspect()) else Reply.failure("engine unavailable") }
    suspend fun session(): Reply = call { if (available) Reply.parse(NativeBridge.nativeSession()) else Reply.failure("engine unavailable") }
    suspend fun info(): Reply = call { if (available) Reply.parse(NativeBridge.nativeInfo()) else Reply.failure("engine unavailable") }
    suspend fun revision(): Long = call { if (available) NativeBridge.nativeRevision() else -1L }
    suspend fun documentSize(): IntArray? = call { if (available) NativeBridge.nativeDocumentSize() else null }
    suspend fun closeAll(): Reply = call { if (available) Reply.parse(NativeBridge.nativeCloseAll()) else Reply.failure("engine unavailable") }
    suspend fun setActive(i: Int): Reply = call { if (available) Reply.parse(NativeBridge.nativeSetActive(i)) else Reply.failure("engine unavailable") }

    fun trimMemory() {
        if (available) thread.execute { NativeBridge.nativeTrimMemory(); scratch = ByteArray(0) }
    }

    suspend fun open(path: String, displayName: String, maxPixelBytes: Long, approve: Boolean): Reply =
        call { if (available) Reply.parse(NativeBridge.nativeOpen(path, displayName, maxPixelBytes, approve)) else Reply.failure("engine unavailable") }

    /** Make a TTF/OTF/TTC file usable by text layers for this process; result {families}. */
    suspend fun registerFont(path: String): Reply =
        call { if (available) Reply.parse(NativeBridge.nativeRegisterFont(path)) else Reply.failure("engine unavailable") }

    suspend fun loadCommands(): Set<String> = call {
        if (!available) return@call emptySet()
        val r = Reply.parse(NativeBridge.nativeCommandList())
        val set = HashSet<String>()
        r.arr?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.optString("id")?.let(set::add) }
        commands = set
        set
    }

    /** Full command list with labels and parameter docs (for the command palette). */
    suspend fun commandList(): JSONArray = call { if (available) Reply.parse(NativeBridge.nativeCommandList()).arr ?: JSONArray() else JSONArray() }

    private fun ensureScratch(bytes: Int): ByteArray {
        if (scratch.size < bytes) scratch = ByteArray(bytes)
        return scratch
    }

    /**
     * Composite document area (x0,y0)–(x1,y1) into at most outW×outH pixels with the engine's CPU
     * compositor. Returns null when nothing could be rendered (no document, or out of memory —
     * which is reported, not thrown, so low-memory devices degrade instead of crashing).
     */
    suspend fun render(x0: Int, y0: Int, x1: Int, y1: Int, outW: Int, outH: Int, checker: Int): Frame? = call {
        if (!available || x1 <= x0 || y1 <= y0 || outW <= 0 || outH <= 0) return@call null
        try {
            val buf = ensureScratch(outW * outH * 4)
            val rev = NativeBridge.nativeRevision()
            val size = NativeBridge.nativeRender(x0, y0, x1, y1, outW, outH, checker, buf)
            if (size.size < 2 || size[0] <= 0 || size[1] <= 0) return@call null
            Frame(toBitmap(buf, size[0], size[1]), x0, y0, x1, y1, rev)
        } catch (oom: OutOfMemoryError) {
            scratch = ByteArray(0)
            null
        }
    }

    /** An engine-rendered gradient or pattern swatch (`layer.newFillLayer.*` on a scratch document). */
    suspend fun swatch(command: String, params: JSONObject, w: Int, h: Int, checker: Int = 6): Bitmap? = call {
        if (!available) return@call null
        try {
            val buf = ByteArray(w * h * 4)
            val size = NativeBridge.nativeSwatch(command, params.toString(), w, h, checker, buf)
            if (size.size < 2 || size[0] <= 0) null else toBitmap(buf, size[0], size[1])
        } catch (oom: OutOfMemoryError) {
            null
        }
    }

    private fun toBitmap(rgba: ByteArray, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        // ARGB_8888 stores R,G,B,A bytes in memory order; the frames are opaque, so premultiplied
        // and straight alpha are identical.
        bmp.copyPixelsFromBuffer(ByteBuffer.wrap(rgba, 0, w * h * 4))
        return bmp
    }
}

/** Small JSON builders for command parameters. */
fun json(vararg pairs: Pair<String, Any?>): JSONObject = JSONObject().apply { pairs.forEach { (k, v) -> if (v != null) put(k, v) } }
fun jarr(vararg items: Any?): JSONArray = JSONArray().apply { items.forEach { put(it) } }
fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
