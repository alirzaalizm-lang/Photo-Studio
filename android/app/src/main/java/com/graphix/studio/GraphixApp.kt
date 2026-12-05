package com.graphix.studio

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentCallbacks2
import android.util.Log
import com.graphix.studio.data.Prefs
import com.graphix.studio.engine.Engine
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class GraphixApp : Application() {
    /** Background work that outlives screens (font registration at start-up). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Fonts imported by the user (Text tool › Import font). */
    val userFontsDir: File get() = File(filesDir, "user-fonts").apply { mkdirs() }

    /** Total RAM in MB as Android reports it. */
    var totalRamMb: Long = 0
        private set

    /** Result of engine start-up (null = fine). */
    var engineInitError: String? = null
        private set

    override fun onCreate() {
        super.onCreate()
        val am = getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        totalRamMb = mi.totalMem / (1024 * 1024)
        val prefs = Prefs(this)
        // Devices with ≤ 3 GB RAM (or flagged low-RAM) start in low-memory mode unless the user
        // chose otherwise in Settings.
        if (!prefs.lowMemorySetByUser && (am.isLowRamDevice || totalRamMb <= 3072)) prefs.lowMemoryMode = true

        val tmp = File(cacheDir, "tmp").apply { mkdirs() }
        val home = File(filesDir, "home").apply { mkdirs() }
        val fonts = File(filesDir, "fonts").apply { mkdirs() }
        installFonts(fonts)
        // The engine reads these: Android's default temp dir is not app-writable, settings and
        // presets live under HOME/XDG dirs, and the engine cannot read the RAM size on Android.
        // The engine's memory budget gets about half of RAM (Android kills apps long before they
        // use all of it).
        val env = mapOf(
            "TMPDIR" to tmp.absolutePath,
            "HOME" to home.absolutePath,
            "XDG_CONFIG_HOME" to File(home, ".config").absolutePath,
            "XDG_DATA_HOME" to File(home, ".local/share").absolutePath,
            "XDG_CACHE_HOME" to File(cacheDir, "xdg").absolutePath,
            "CRAFT_FONT_STORE" to fonts.absolutePath,
            "PHOTOCRAFT_RAM_MB" to (totalRamMb / 2).coerceAtLeast(256).toString(),
            "RAYON_NUM_THREADS" to Runtime.getRuntime().availableProcessors().coerceIn(1, 8).toString(),
        )
        if (Engine.available) {
            val r = Engine.initBlocking(env)
            if (!r.ok) engineInitError = r.error
            // Fonts the user imported live in user-fonts/ and are registered at every start.
            if (r.ok) userFontsDir.listFiles()?.let { fs -> appScope.launch { fs.forEach { Engine.registerFont(it.absolutePath) } } }
        } else {
            engineInitError = Engine.loadError
        }
        Log.i("Graphix", "RAM ${totalRamMb} MB, engine ${if (engineInitError == null) "ready" else "error: $engineInitError"}")
    }

    /** Persian UI/text font (Vazirmatn, OFL-1.1) copied where the engine's font catalog looks. */
    private fun installFonts(dir: File) {
        for ((res, name) in listOf(R.font.vazirmatn_regular to "Vazirmatn-Regular.ttf", R.font.vazirmatn_bold to "Vazirmatn-Bold.ttf")) {
            val f = File(dir, name)
            if (f.exists() && f.length() > 0) continue
            runCatching { resources.openRawResource(res).use { input -> f.outputStream().use { input.copyTo(it) } } }
        }
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) Engine.trimMemory()
    }

    override fun onLowMemory() {
        super.onLowMemory()
        Engine.trimMemory()
    }
}
