package com.graphix.studio.data

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import com.graphix.studio.engine.Engine
import com.graphix.studio.engine.Reply
import com.graphix.studio.engine.json
import java.io.File

/** Formats the engine writes, keyed by extension. */
enum class SaveFormat(val ext: String, val mime: String) {
    PROJECT("pcraft", "application/octet-stream"),
    PSD("psd", "image/vnd.adobe.photoshop"),
    PNG("png", "image/png"),
    JPEG("jpg", "image/jpeg"),
    TIFF("tif", "image/tiff"),
}

/**
 * File access through the Storage Access Framework. The engine reads and writes real file paths,
 * so a picked document is copied into the app's private cache, opened from there, and saves are
 * written to the cache by the engine (`file.saveACopy`) and then streamed to the user's URI. No
 * storage permission is needed or requested.
 */
class Files(private val context: Context) {
    private val resolver: ContentResolver get() = context.contentResolver
    private val work: File get() = File(context.cacheDir, "work").apply { mkdirs() }
    val autosaveDir: File get() = File(context.filesDir, "autosave").apply { mkdirs() }

    fun displayName(uri: Uri): String {
        if (uri.scheme == "file") return uri.lastPathSegment ?: "image"
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "image"
    }

    /** Size in bytes, when the provider reports it. */
    fun size(uri: Uri): Long = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L }
    }.getOrNull() ?: -1L

    /** Copy `uri` to the cache and open it in the engine. */
    suspend fun open(uri: Uri, maxPixelBytes: Long, approveHighMemory: Boolean = false): Reply {
        val name = displayName(uri)
        val ext = name.substringAfterLast('.', "png").lowercase().take(8)
        val local = File(work, "open-${System.nanoTime()}.$ext")
        try {
            val copied = Engine.call {
                resolver.openInputStream(uri)?.use { input -> local.outputStream().use { input.copyTo(it, 1 shl 16) } } != null
            }
            if (!copied) return Reply.failure("cannot read $name")
            return Engine.open(local.absolutePath, name, maxPixelBytes, approveHighMemory)
        } catch (e: SecurityException) {
            return Reply.failure("permission to $name was revoked: open it again from the picker")
        } catch (e: Exception) {
            return Reply.failure("${e.javaClass.simpleName}: ${e.message}")
        } finally {
            Engine.call { local.delete() }
        }
    }

    /** Open a local file (autosave recovery). */
    suspend fun openLocal(file: File, displayName: String): Reply = Engine.open(file.absolutePath, displayName, 0, false)

    /** Have the engine write the active document in `format` to a cache file. */
    suspend fun writeTemp(format: SaveFormat, quality: Int? = null, baseName: String = "export"): Pair<File?, Reply> {
        val safe = baseName.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "export" }
        val out = File(work, "$safe.${format.ext}")
        Engine.call { out.delete() }
        val params = json("path" to out.absolutePath)
        if (format == SaveFormat.JPEG && quality != null) params.put("quality", quality.coerceIn(0, 12))
        if (format == SaveFormat.PSD) params.put("maximizeCompatibility", true)
        val r = Engine.run("file.saveACopy", params)
        return (if (r.ok && out.exists()) out else null) to r
    }

    /** Save the active document to `uri` (from ACTION_CREATE_DOCUMENT) in `format`. */
    suspend fun saveTo(uri: Uri, format: SaveFormat, quality: Int? = null): Reply {
        val (file, r) = writeTemp(format, quality)
        if (file == null) return if (r.ok) Reply.failure("the engine wrote no file") else r
        return try {
            Engine.call {
                resolver.openOutputStream(uri, "wt")?.use { out -> file.inputStream().use { it.copyTo(out, 1 shl 16) } }
                    ?: error("cannot write to the chosen location")
                file.delete()
            }
            r
        } catch (e: Exception) {
            Reply.failure("${e.javaClass.simpleName}: ${e.message}")
        }
    }

    /** Write the active document and return a share intent for it. */
    suspend fun shareIntent(format: SaveFormat, quality: Int?, baseName: String): Pair<Intent?, Reply> {
        val (file, r) = writeTemp(format, quality, baseName)
        if (file == null) return null to r
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        val shared = File(dir, file.name)
        Engine.call { file.copyTo(shared, overwrite = true); file.delete() }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", shared)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = format.mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(intent, null) to r
    }

    /** Autosave the active document as a native project for crash/kill recovery. */
    suspend fun autosave(slot: String): Reply {
        // The engine picks the format from the extension, so the partial file must end in
        // .pcraft too; it lives in a sub-folder so recovery never lists a half-written file.
        val partialDir = File(autosaveDir, "partial").apply { mkdirs() }
        val tmp = File(partialDir, "$slot.pcraft")
        val dst = File(autosaveDir, "$slot.pcraft")
        Engine.call { tmp.delete() }
        val r = Engine.run("file.saveACopy", json("path" to tmp.absolutePath))
        if (!r.ok) return r
        val moved = Engine.call { tmp.exists() && (tmp.renameTo(dst) || runCatching { tmp.copyTo(dst, overwrite = true); tmp.delete() }.isSuccess) }
        return if (moved) r else Reply.failure("autosave: the engine wrote no file")
    }

    fun clearAutosave(slot: String) {
        File(autosaveDir, "$slot.pcraft").delete()
        File(File(autosaveDir, "partial"), "$slot.pcraft").delete()
        File(autosaveDir, "$slot.json").delete()
    }

    fun writeAutosaveMeta(slot: String, name: String, sourceUri: String?) {
        File(autosaveDir, "$slot.json").writeText(org.json.JSONObject().put("name", name).put("uri", sourceUri ?: "").put("time", System.currentTimeMillis()).toString())
    }

    /** Autosaves left behind by a session that did not close normally. */
    fun pendingRecoveries(): List<Pair<File, org.json.JSONObject>> = autosaveDir.listFiles { f -> f.name.endsWith(".pcraft") }
        ?.mapNotNull { f ->
            val meta = File(autosaveDir, f.name.removeSuffix(".pcraft") + ".json")
            val o = runCatching { org.json.JSONObject(meta.readText()) }.getOrDefault(org.json.JSONObject().put("name", f.nameWithoutExtension))
            f to o
        }?.sortedByDescending { it.first.lastModified() } ?: emptyList()

    /** Rename a document the user owns through SAF; returns the new URI, or null if unsupported. */
    fun rename(uri: Uri, newName: String): Uri? = runCatching { DocumentsContract.renameDocument(resolver, uri, newName) }.getOrNull()

    /** Delete a document through SAF. */
    fun delete(uri: Uri): Boolean = runCatching { DocumentsContract.deleteDocument(resolver, uri) }.getOrDefault(false)

    fun takePersistable(uri: Uri) {
        runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
            .onFailure { runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
    }

    /** Read a picked file fully (pattern/gradient library import). Capped to avoid OOM. */
    suspend fun readBytes(uri: Uri, cap: Long = 64L shl 20): ByteArray? = Engine.call {
        resolver.openInputStream(uri)?.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(1 shl 16)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > cap) return@call null
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    }

    fun tempFile(name: String): File = File(work, name)

    suspend fun copyToUri(file: File, uri: Uri): Boolean = Engine.call {
        runCatching { resolver.openOutputStream(uri, "wt")?.use { out -> file.inputStream().use { it.copyTo(out) } } != null }.getOrDefault(false)
    }
}
