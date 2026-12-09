package com.craftstudio.cslauncher.engine.horizon;

import android.util.Log;

/**
 * JNI binding of the CS Engine library ({@code libcs_engine.so}, Horizon, MIT).
 *
 * <p>The package, class and method names are fixed by the engine: its exported symbols are
 * {@code Java_com_craftstudio_cslauncher_engine_horizon_HorizonNative_*}, the names CS Launcher Plus uses, so the
 * unmodified engine release works in both launchers. {@code tools/fetch_cs_engine.sh} checks at build time that the
 * library exports every method declared here.</p>
 *
 * <p>The {@code nativeHost*} calls are only valid in the engine process ({@code :horizon}) while the engine runs.</p>
 */
public final class HorizonNative {
    private static final String TAG = "CsEngine";
    public static final String LIBRARY = "cs_engine";
    private static volatile Boolean sLoaded;

    private HorizonNative() {}

    /** Loads the engine library once; false when this build or device has no engine. */
    public static synchronized boolean load() {
        if (sLoaded != null) return sLoaded;
        try {
            System.loadLibrary(LIBRARY);
            sLoaded = Boolean.TRUE;
        } catch (Throwable t) {
            Log.w(TAG, "libcs_engine.so not loaded: " + t);
            sLoaded = Boolean.FALSE;
        }
        return sLoaded;
    }

    /** Install progress callback; the engine calls it from its worker thread. */
    public interface InstallListener {
        void onProgress(String stage, long done, long total);
        boolean isCancelled();
    }

    /** Installs the shared game resources into {@code home}. Returns null on success, else the error text. */
    public static native String nativeInstall(String home, String cache, String engineData, InstallListener listener);

    /** True when the resources in {@code home} are complete. */
    public static native boolean nativeReady(String home);

    /** {@code "engineVersion;minecraftVersion;commit"}. */
    public static native String nativeVersion();

    /** Human-readable summary of the engine's own diagnostics in {@code home}. */
    public static native String nativeDiagnosticsSummary(String home);

    /** Skin/cape PNG paths ("" = none) and model ("classic" | "slim"), applied live. */
    public static native void nativeHostSkin(String skinPath, String model, String capePath);

    /** A key by Minecraft name ({@code key.keyboard.w}) or a host command ({@code cs:exit}, {@code cs:hud_edit}, {@code cs:blur}). */
    public static native void nativeHostKey(String token, boolean down);

    /** Camera movement while the pointer is captured (pixels). */
    public static native void nativeHostLook(double dx, double dy);

    /** Absolute pointer position in window pixels (menus). */
    public static native void nativeHostCursor(double x, double y);

    /** 0 left, 1 right, 2 middle, 3 back, 4 forward. */
    public static native void nativeHostButton(int button, boolean down);
    public static native void nativeHostScroll(float x, float y);

    public static native void nativeHostText(String text);
    public static native void nativeHostReleaseAll();

    /** Bit set: 1 pointer captured, 2 text input active, 4 open skin dialog, 8 ask mic permission, 16 mic wanted. */
    public static native int nativeHostPoll();

    /** 16 kHz mono PCM16 voice samples. */
    public static native void nativeHostMic(short[] data, int count);

    /** 0 off, 1 recording, 2 unavailable. */
    public static native void nativeHostMicState(int state);

    /** Address of the world the engine publishes (e4mc), or null. */
    public static native String nativeHostPublished();

    /** Next friends notice {@code "title\ntext"}, or null. */
    public static native String nativeHostNotice();

    /** {@code scene\tworld\tserver\tplayers}. */
    public static native String nativeHostStatus();

    /** Hotbar slot under a touch while the pointer is captured (selects it), or -1. */
    public static native int nativeHostHotbarTap(double x, double y);
}
