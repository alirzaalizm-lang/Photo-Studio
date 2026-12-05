package com.graphix.studio.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** A recently opened or saved project/document. */
data class Recent(val uri: String, val name: String, val time: Long, val width: Int = 0, val height: Int = 0)

/** App settings and the recent-projects list (SharedPreferences, private to the app). */
class Prefs(context: Context) {
    private val sp: SharedPreferences = context.getSharedPreferences("graphix", Context.MODE_PRIVATE)

    var lowMemoryMode: Boolean
        get() = sp.getBoolean("lowMemory", false)
        set(v) = sp.edit().putBoolean("lowMemory", v).apply()

    /** Whether low-memory mode was chosen automatically (the user has not set it). */
    val lowMemorySetByUser: Boolean get() = sp.contains("lowMemory")

    var autosaveSeconds: Int
        get() = sp.getInt("autosave", 60)
        set(v) = sp.edit().putInt("autosave", v).apply()

    var checkerSize: Int
        get() = sp.getInt("checker", 8)
        set(v) = sp.edit().putInt("checker", v).apply()

    var jpegQuality: Int
        get() = sp.getInt("jpegQuality", 10)
        set(v) = sp.edit().putInt("jpegQuality", v).apply()

    var persianDigits: Boolean
        get() = sp.getBoolean("persianDigits", true)
        set(v) = sp.edit().putBoolean("persianDigits", v).apply()

    var customGradients: JSONArray
        get() = runCatching { JSONArray(sp.getString("gradients", "[]")) }.getOrDefault(JSONArray())
        set(v) = sp.edit().putString("gradients", v.toString()).apply()

    fun recents(): List<Recent> = runCatching {
        val a = JSONArray(sp.getString("recents", "[]"))
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
            Recent(it.getString("uri"), it.optString("name"), it.optLong("time"), it.optInt("w"), it.optInt("h"))
        }
    }.getOrDefault(emptyList())

    fun addRecent(r: Recent) {
        val list = listOf(r) + recents().filter { it.uri != r.uri }
        save(list.take(30))
    }

    fun removeRecent(uri: String) = save(recents().filter { it.uri != uri })

    fun renameRecent(oldUri: String, newUri: String, newName: String) =
        save(recents().map { if (it.uri == oldUri) it.copy(uri = newUri, name = newName) else it })

    private fun save(list: List<Recent>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("uri", it.uri).put("name", it.name).put("time", it.time).put("w", it.width).put("h", it.height)) }
        sp.edit().putString("recents", a.toString()).apply()
    }
}
