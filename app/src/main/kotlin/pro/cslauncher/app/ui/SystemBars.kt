package pro.cslauncher.app.ui

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.util.WeakHashMap

/**
 * Fullscreen / edge-to-edge handling, ported from CSL2 (`Tools.setInsetsMode` + `BaseActivity`).
 *
 * CSL2 always runs the launcher and the game edge to edge, hides both system bars as "immersive sticky"
 * (an edge swipe brings them back for a moment, then they hide again) and lets content use the strip beside
 * the camera cutout. This object does the same for every Pro activity, plus the parts CSL2 relies on for it
 * to keep working:
 *
 *  - never hides the bars in split screen / free-form / picture-in-picture (the system draws its own handle
 *    there), and re-applies the mode when the app leaves that state ([reapply]);
 *  - sets the display-cutout mode together with the bars, so turning "ignore notch" on really does extend
 *    the window into the cutout instead of leaving a black strip;
 *  - on Android 9-10 (no inset controller) uses the legacy systemUiVisibility flags *and* re-hides whenever
 *    the system brings the bars back (a dialog, the keyboard, a permission prompt);
 *  - on Android 11+ uses [WindowInsetsControllerCompat] with `BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE`, which
 *    is what makes the bars come back briefly on an edge swipe and then vanish again, like CSL2;
 *  - keeps the status/navigation bars transparent while edge to edge (and drops the gesture-nav scrim), so
 *    the glass UI or the game draws behind them instead of under a solid strip.
 *
 * Activities call [apply] in `onCreate`, and again in `onPostResume` / `onMultiWindowModeChanged` /
 * `onWindowFocusChanged` through [reapply], so a permission dialog or a keyboard can never leave the launcher
 * or the game with the bars stuck on screen.
 */
object SystemBars {
    private data class Applied(val bars: Boolean, val notch: Boolean, val edge: Boolean)
    private val applied = WeakHashMap<View, Applied>()

    /**
     * Applies the fullscreen mode to [activity].
     *
     * @param noBars hide the status and navigation bars (fullscreen).
     * @param ignoreNotch let the window fill the display cutout / camera strip.
     * @param edgeToEdge draw behind the bars instead of being inset by them. Games pass `false` when the bars
     *   are shown, so the game surface never renders under the navigation bar.
     */
    @Suppress("DEPRECATION")   // legacy systemUiVisibility flags and the (pre-35) bar colours
    fun apply(activity: Activity, noBars: Boolean, ignoreNotch: Boolean, edgeToEdge: Boolean = noBars) {
        val window = activity.window
        applied[window.decorView] = Applied(noBars, ignoreNotch, edgeToEdge)
        // Split screen, free-form and PiP belong to the system: it draws the divider/handle over us, so the bars
        // must stay. CSL2 does exactly this, and re-applies the wanted mode when the window grows back.
        val windowed = Build.VERSION.SDK_INT >= 24 && (activity.isInMultiWindowMode || activity.isInPictureInPictureMode)
        val bars = noBars && !windowed
        val edge = edgeToEdge && !windowed
        val notch = ignoreNotch

        // ---- display cutout (Android 9+). Same modes as CSL2.
        if (Build.VERSION.SDK_INT >= 28) {
            val mode = when {
                !notch -> WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
                Build.VERSION.SDK_INT >= 30 -> WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                else -> WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (window.attributes.layoutInDisplayCutoutMode != mode) {
                window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = mode }
            }
        }

        // Edge to edge: content is laid out behind the bars and every screen pads itself with the inset it needs
        // (Compose `safeDrawing` / `systemBars`). With the bars shown (fullscreen off) a game is inset instead.
        WindowCompat.setDecorFitsSystemWindows(window, !edge)

        if (Build.VERSION.SDK_INT < 30) {
            legacy(activity, bars)
            return
        }

        // ---- Android 11+: the inset controller. (Transparent bars are set only where the platform still uses them.)
        if (edge) {
            if (Build.VERSION.SDK_INT < 35) {
                window.statusBarColor = Color.TRANSPARENT
                window.navigationBarColor = Color.TRANSPARENT
            }
            // Drop the grey gesture-navigation scrim: the glass UI / the game itself is what should show through.
            if (Build.VERSION.SDK_INT >= 29) window.isNavigationBarContrastEnforced = false
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            // Light icons: both the launcher and the game are dark, so bar icons must be white.
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (bars) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
    }

    /** Re-applies the last mode: the window focus / resume hooks and [apply]'s callers go through this. */
    fun reapply(activity: Activity) {
        val last = applied[activity.window.decorView] ?: return
        apply(activity, last.bars, last.notch, last.edge)
    }

    /** Re-applies only if [apply] ran at least once (safe from `onPostResume` before `onCreate` finishes). */
    fun hasApplied(activity: Activity) = applied.containsKey(activity.window.decorView)

    /** Android 9-10: no inset controller, so the old flags are the only way, and they must be re-applied. */
    @Suppress("DEPRECATION")
    private fun legacy(activity: Activity, bars: Boolean) {
        val view: View = activity.findViewById(android.R.id.content) ?: activity.window.decorView
        val flags =
            if (!bars) View.SYSTEM_UI_FLAG_VISIBLE
            else View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        // The listener CSL2 installs: a dialog, the keyboard or a permission prompt clears the flags, and without
        // this the bars would stay on screen for the rest of the session. The post avoids re-entering mid-dispatch.
        view.setOnSystemUiVisibilityChangeListener { v ->
            if (bars && (v and View.SYSTEM_UI_FLAG_FULLSCREEN) == 0) view.post { view.systemUiVisibility = flags }
        }
        view.systemUiVisibility = flags
    }
}
