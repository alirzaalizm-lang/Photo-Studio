package com.graphix.studio.engine

/**
 * JNI surface of `libgraphix_bridge.so` (rust/graphix-bridge/src/jni_exports.rs).
 *
 * Every function is synchronous and thread-safe on the Rust side (one engine session behind a
 * mutex), but long operations block: call them only through [Engine], which runs them on the
 * dedicated engine thread. JSON replies are envelopes: `{"ok":true,"result":…,"revision":n,
 * "documents":n}` or `{"ok":false,"error":"…"}`.
 */
object NativeBridge {
    /** Why the native library failed to load, or null when it loaded. */
    val loadError: Throwable? = try {
        System.loadLibrary("graphix_bridge")
        null
    } catch (t: Throwable) {
        t
    }

    external fun nativeInit(envJson: String): String
    external fun nativeInfo(): String
    external fun nativeRun(id: String, params: String): String
    external fun nativeInspect(): String
    external fun nativeSession(): String
    external fun nativeCommandList(): String
    external fun nativeCloseAll(): String
    external fun nativeTrimMemory()
    external fun nativeRevision(): Long
    external fun nativeDocumentSize(): IntArray?
    external fun nativeRender(x0: Int, y0: Int, x1: Int, y1: Int, outW: Int, outH: Int, checker: Int, out: ByteArray): IntArray
    external fun nativeOpen(path: String, displayName: String, maxPixelBytes: Long, approveHighMemory: Boolean): String
    external fun nativeRegisterFont(path: String): String
    external fun nativeSetActive(index: Int): String
    external fun nativeSwatch(command: String, params: String, outW: Int, outH: Int, checker: Int, out: ByteArray): IntArray
}
