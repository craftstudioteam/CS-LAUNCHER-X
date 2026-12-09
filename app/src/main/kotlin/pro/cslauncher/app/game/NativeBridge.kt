package pro.cslauncher.app.game

import android.view.Surface

/**
 * JNI surface of libcsglfw (GLFW implementation shared with the game's LWJGL) and libcsbridge (in-process VM).
 * Callback names/signatures are looked up by native code (host_callbacks.c) and must not change.
 */
object NativeBridge {
    init { System.loadLibrary("csglfw"); System.loadLibrary("csbridge") }

    interface Listener {
        fun onCursorMode(grabbed: Boolean) {}
        fun onCursorPos(x: Double, y: Double) {}
        /** The game changed its cursor: [shape] = GameCursorShape index; [argb] = custom image (w×h, hotspot hx/hy) or null. */
        fun onCursorShape(shape: Int, argb: IntArray?, w: Int, h: Int, hx: Int, hy: Int) {}
        fun onSetClipboard(text: String) {}
        fun onGetClipboard(): String? = null
        fun onLogLine(line: String) {}
        fun onJvmExit(code: Int) {}
        fun onWindowReady(width: Int, height: Int) {}
        /** The game asked to open a link (SDL_OpenURL). Return true if it was handed to the system. */
        fun onOpenUrl(url: String): Boolean = false
    }
    @Volatile var listener: Listener? = null

    // ---- surface & input (UI thread) ----
    @JvmStatic external fun setSurface(surface: Surface?, width: Int, height: Int, renderWidth: Int, renderHeight: Int)
    @JvmStatic external fun releaseSurface(timeoutMs: Int): Boolean
    @JvmStatic external fun sendKey(key: Int, scancode: Int, action: Int, mods: Int)
    @JvmStatic external fun sendChar(codepoint: Int, mods: Int)
    @JvmStatic external fun sendMouseButton(button: Int, action: Int, mods: Int)
    @JvmStatic external fun sendCursorPos(x: Double, y: Double)
    @JvmStatic external fun sendCursorDelta(dx: Double, dy: Double)
    @JvmStatic external fun sendScroll(dx: Double, dy: Double)
    @JvmStatic external fun sendFocus(focused: Boolean)
    @JvmStatic external fun requestClose()
    /** Frames the game has presented since start (FPS read-out = difference per second). */
    @JvmStatic external fun frameCount(): Long
    /** Prints all Java threads of the game VM with their stacks into the game log. Blocks; returns the count, < 0 if no VM. */
    @JvmStatic external fun dumpJavaThreads(): Int
    /** Clean recording: frames are blitted from the game's EGL surface into [surface] (an encoder input), or stopped with null. */
    @JvmStatic external fun setRecordTarget(surface: Surface?, fps: Int)
    /** Cursor snapshot in normalized overlay coordinates for clean-frame compositing. */
    @JvmStatic external fun setRecordCursor(visible: Boolean, x: Float, y: Float, size: Float, color: Int)
    /** 0 = no frame yet, 1 = frames reach the encoder, -1 = unsupported with this renderer (use screen capture instead). */
    @JvmStatic external fun recordStatus(): Int

    // ---- VM ----
    @JvmStatic external fun redirectStdio(logPath: String): Boolean
    @JvmStatic external fun setEnv(key: String, value: String)
    @JvmStatic external fun chdir(dir: String): Boolean
    @JvmStatic external fun updateLinkerPath(path: String): Boolean
    /** Returns null on success, otherwise "path: reason" for the first required library that failed. */
    @JvmStatic external fun preloadLibraries(paths: Array<String>, required: BooleanArray): String?
    /** Routes liblwjgl.so's dlopen through the app's linker namespace (Android 8 - 10 fix); returns a status line. */
    @JvmStatic external fun fixLwjglLinker(liblwjglPath: String): String
    @JvmStatic external fun launchJvm(libjvm: String, options: Array<String>, mainClass: String, args: Array<String>, stackMb: Int): Int

    // ---- callbacks from native threads ----
    @JvmStatic fun onCursorMode(grabbed: Boolean) { listener?.onCursorMode(grabbed) }
    @JvmStatic fun onCursorPos(x: Double, y: Double) { listener?.onCursorPos(x, y) }
    @JvmStatic fun onCursorShape(shape: Int, argb: IntArray?, w: Int, h: Int, hx: Int, hy: Int) { listener?.onCursorShape(shape, argb, w, h, hx, hy) }
    @JvmStatic fun onSetClipboard(text: String) { listener?.onSetClipboard(text) }
    @JvmStatic fun onGetClipboard(): String? = listener?.onGetClipboard()
    @JvmStatic fun onLogLine(line: String) { listener?.onLogLine(line) }
    @JvmStatic fun onJvmExit(code: Int) { listener?.onJvmExit(code) }
    @JvmStatic fun onWindowReady(width: Int, height: Int) { listener?.onWindowReady(width, height) }
    @JvmStatic fun onOpenUrl(url: String): Boolean = listener?.onOpenUrl(url) ?: false
}
