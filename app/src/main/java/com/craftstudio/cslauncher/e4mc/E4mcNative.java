package com.craftstudio.cslauncher.e4mc;

/**
 * JNI binding of {@code libcs_e4mc.so}, the e4mc tunnel of the CS Engine (MIT) — the same library CS Launcher Plus
 * ships, so a world hosted from either launcher goes through the same relay protocol. The library exports its
 * functions as {@code Java_com_craftstudio_cslauncher_e4mc_E4mcNative_*}, which is why this one class keeps that
 * package name; everything else in CS Launcher X is its own code.
 *
 * <p>Publishes a local TCP port under a public {@code *.e4mc.link} address through the e4mc relay network (QUIC),
 * so a Java "Open to LAN" world is reachable by friends on any network, and applies the host's door policy
 * (player limit, allowed names, removed players) at the relay. arm64-v8a only.
 */
public final class E4mcNative {
    private static volatile boolean loaded;
    private static volatile String loadError;

    private E4mcNative() {}

    /** Loads the library once; false (see {@link #loadError()}) when this device / build has none. */
    public static boolean load() {
        if (loaded) return true;
        synchronized (E4mcNative.class) {
            if (loaded) return true;
            try {
                System.loadLibrary("cs_e4mc");
                loaded = true;
            } catch (UnsatisfiedLinkError | SecurityException e) {
                loadError = e.getMessage();
            }
            return loaded;
        }
    }

    public static String loadError() { return loadError; }

    /** Starts publishing local {@code port}; 0 on failure (see {@link #nativeError()}). */
    public static native long nativeStart(int port, String relayOrNull);
    /** The public address ({@code name.e4mc.link}) once assigned, null while connecting. */
    public static native String nativeDomain(long handle);
    /** A problem reported by the tunnel, or null. */
    public static native String nativeProblem(long handle);
    /** Guests connected through the tunnel right now. */
    public static native int nativeGuests(long handle);
    public static native void nativeStop(long handle);
    /**
     * Who the relay lets in from now on: {@code maxGuests} at once (0 = no limit) and, when {@code allowedNamesOrNull}
     * is set (newline separated), only those names; others read {@code reason}. Guests already in stay.
     */
    public static native void nativeSetPolicy(long handle, int maxGuests, String allowedNamesOrNull, String reason);
    /** Names the host removed (newline separated, null = none): refused however open the world is. */
    public static native void nativeSetBlocked(long handle, String blockedOrNull);
    /** Guests connected right now, one name per line in login order; null when none. */
    public static native String nativeGuestNames(long handle);
    /** Ends the connection of the guest logged in as {@code name}; returns how many streams ended. */
    public static native int nativeKick(long handle, String name);
    /** Guests refused since the last call, one {@code name<TAB>reason} per line; null when none. */
    public static native String nativePoll(long handle);
    public static native String nativeError();
}
