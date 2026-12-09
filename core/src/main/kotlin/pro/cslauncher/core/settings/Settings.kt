package pro.cslauncher.core.settings

import kotlinx.coroutines.flow.*
import kotlinx.serialization.Serializable
import pro.cslauncher.core.util.*
import java.nio.file.Files
import java.nio.file.Path

/** PIXEL is the blocky, Pocket-Edition-inspired default; the earlier smooth themes stay available. */
@Serializable enum class ThemeChoice { PIXEL, DARK_GRAPHITE, GLASSMORPHISM }
@Serializable enum class PerformancePreset { BATTERY_SAVER, BALANCED, PERFORMANCE, CUSTOM }
@Serializable enum class CursorMode { DESKTOP, TOUCHPAD, IMMERSIVE, SMART }
@Serializable enum class CursorShape { ARROW, CIRCLE, CROSSHAIR, DOT }
@Serializable enum class AudioSourceChoice { NONE, MICROPHONE, GAME_AUDIO, GAME_AND_MICROPHONE }
@Serializable enum class RecordingQuality { LOW, BALANCED, HIGH, CUSTOM }
@Serializable enum class RecordingResolution { P480, P720, P1080, NATIVE }
@Serializable enum class TapAction { NONE, MOUSE_LEFT, MOUSE_RIGHT }
/** Voice guide: never, once per page/button (remembered), or every time it is opened. */
@Serializable enum class VoiceGuideMode { OFF, FIRST_TIME, EVERY_TAP }

@Serializable data class CursorSettings(
    /** TOUCHPAD = virtual mouse ON (a pointer in menus); any other value = OFF (direct touch, no pointer). */
    val mode: CursorMode = CursorMode.SMART, val shape: CursorShape = CursorShape.ARROW,
    /** Pointer box size; the arrow fills ~80 % of its height (24 dp = an arrow about 19 dp tall). */
    val sizeDp: Float = 24f, val opacity: Float = 1f,
    val colorArgb: Long = 0xFFFFFFFF, val sensitivity: Float = 1.0f, val smoothing: Float = 0f, val clickAnimation: Boolean = false,
    val trail: Boolean = false, val selectionHighlight: Boolean = true, val externalMouse: Boolean = true,
    /** Dynamic cursor: show the cursor the game asks for (hand over buttons, I-beam in text fields, resize arrows…). */
    val followGameCursor: Boolean = true,
)

/** Virtual mouse on = touchpad pointer in menus; off = direct touch with no pointer at all. */
fun CursorSettings.withVirtualMouse(on: Boolean): CursorSettings =
    if (on) copy(mode = CursorMode.TOUCHPAD) else if (mode == CursorMode.TOUCHPAD) copy(mode = CursorMode.SMART) else this
val CursorSettings.virtualMouseOn: Boolean get() = mode == CursorMode.TOUCHPAD

@Serializable data class TouchSettings(
    val lookSensitivityX: Float = 1.0f, val lookSensitivityY: Float = 1.0f, val invertY: Boolean = false, val smoothing: Float = 0f,
    val acceleration: Float = 0f, val tapAction: TapAction = TapAction.MOUSE_RIGHT, val longPressBreak: Boolean = true, val longPressMs: Int = 320,
    val hideOverlayWithPhysicalInput: Boolean = true, val vibrateOnPress: Boolean = false, val safeAreaPaddingDp: Float = 8f,
    /** Global multipliers applied on top of every control's own opacity / size (live, from the in-game menu). */
    val controlsOpacity: Float = 1f, val controlsScale: Float = 1f,
    /** Small always-available tab at the top edge that opens the in-game menu, independent of the layout. */
    val showMenuHandle: Boolean = true,
    /** Diameter of the floating CS Launcher X logo button, in dp. Defaults slightly smaller than the old 46 dp badge. */
    val menuHandleSizeDp: Float = 38f,
    /** Frame-rate / memory read-out in the corner while playing. */
    val showFpsHud: Boolean = false,
)

/** Gyro aims only while the game captures the pointer; it never moves menu cursors. (ZalithLauncher2 compatible engine) */
@Serializable data class GyroSettings(
    val enabled: Boolean = false,
    val sensitivityX: Float = 1f, val sensitivityY: Float = 1f,
    val invertX: Boolean = false, val invertY: Boolean = false,
    /** Low-pass noise threshold (rad/s); smoothingMs != 0 enables Zalith2 ring-buffer smoothing when smoothing=true. */
    val deadZone: Float = 0.02f, val smoothingMs: Float = 25f,
    /** ZalithLauncher2 sliding window smoothing filter */
    val smoothing: Boolean = true,
    val smoothingWindow: Int = 4,
    val threshold: Float = 0.02f,
    /** Sampling rate in ms (5..50 ms, default 16 ms like ZalithLauncher2). */
    val sampleRate: Int = 16,
)

@Serializable data class RecordingSettings(
    val resolution: RecordingResolution = RecordingResolution.P720, val fps: Int = 30, val quality: RecordingQuality = RecordingQuality.BALANCED,
    val customBitrateKbps: Int = 6000, val preferHevc: Boolean = false, val audio: AudioSourceChoice = AudioSourceChoice.GAME_AUDIO,
    val saveToGallery: Boolean = false, val showOverlay: Boolean = true, val overlayX: Float = 0.02f, val overlayY: Float = 0.08f,
    /** Clean video: frames are copied from the game's own GL surface, so touch controls, menus and the indicator never appear. */
    val hideControls: Boolean = true,
)

@Serializable data class LauncherSettings(
    val schemaVersion: Int = LauncherSettings.SCHEMA,
    val theme: ThemeChoice = ThemeChoice.PIXEL,
    /** Animated pixel landscape behind the launcher (paused when hidden, static with reduced motion). */
    val animatedBackground: Boolean = true,
    /** Hide the status and navigation bars in the launcher (swipe from an edge to show them briefly). */
    val fullscreenLauncher: Boolean = true,
    /** Game and its controls use the whole screen, including the strip beside the camera cutout (Android 9+). */
    val ignoreNotch: Boolean = false,
    /** Full-screen game log over the (blurred) game while Minecraft starts; closes itself once the game renders. */
    val showLogWhileStarting: Boolean = true,
    val reduceTransparency: Boolean = false,
    val reduceMotion: Boolean = false,
    /** Dynamic CS branding resource pack applied to Minecraft's home screen & UI. */
    val minecraftBranding: Boolean = true,
    /** Unused since build 74 (the welcome message was removed); kept so older settings files read the same. */
    val welcomeSound: Boolean = true,
    /**
     * Spoken English explanation (10-15 s) when a tab, page or main button is opened. Default: only the first time each
     * page is opened. (New key: build 71 stored "voiceGuide" = EVERY_TAP for everyone.)
     */
    @kotlinx.serialization.SerialName("voiceGuideMode")
    val voiceGuide: VoiceGuideMode = VoiceGuideMode.FIRST_TIME,
    val downloadConcurrency: Int = 6,
    val downloadAttempts: Int = 3,
    val showSnapshots: Boolean = false,
    val showHistorical: Boolean = false,
    val recentActivityEnabled: Boolean = true,
    val defaultRenderer: String = "auto",
    val defaultMemoryMb: Int? = null,
    val defaultRuntimeId: String? = null,
    val defaultJvmArgs: String = "",
    val defaultFullscreen: Boolean = false,
    val defaultResolutionWidth: Int? = null,
    val defaultResolutionHeight: Int? = null,
    /** Default render scale for new instances (25..100 %), used when [defaultResolutionWidth] is not set. */
    val defaultRenderScale: Int = 100,
    val startupScreen: String = "HOME",
    /** Control layout given to new instances; "Set as default" in the in-game menu changes it. */
    val defaultControlLayoutId: String = "default-touch",

    val performancePreset: PerformancePreset = PerformancePreset.BALANCED,
    val frameRateLimit: Int = 0,              // 0 = the preset's / game's own FPS setting
    /** Mobile-tuned G1 garbage-collector flags for every launch (skipped when a profile's JVM arguments pick a collector). */
    val optimizedJvmFlags: Boolean = true,
    /** Ask Android for the screen's highest refresh rate (90/120 Hz) while playing, when no FPS cap of 60 or less is set. */
    val highRefreshRate: Boolean = true,
    /** Keep the running session when backgrounded, subject to Android and renderer restrictions. */
    val keepGameInBackground: Boolean = true,
    val gyro: GyroSettings = GyroSettings(),
    val touch: TouchSettings = TouchSettings(),
    val cursor: CursorSettings = CursorSettings(),
    val recording: RecordingSettings = RecordingSettings(),
    val msaClientId: String = "",             // legacy (device-code sign-in); unused since the in-app Microsoft page
    val verboseDiagnostics: Boolean = false,
    val keepLauncherLogsDays: Int = 14,
    /** Discord Rich Presence through the Discord app on the phone (no Discord login in the launcher). */
    val discordRpc: Boolean = true,
    /** Discord: show the address of public servers you play on (private/LAN addresses are never shown). */
    val discordShowServerAddress: Boolean = true,
    /** Discord: show your Minecraft name and skin head as the small picture while playing. */
    val discordShowPlayer: Boolean = true,
) {
    companion object {
        const val SCHEMA = 2
        /** v1 → v2: the redesigned pixel UI becomes the theme once; users can switch back in Settings. */
        fun migrate(s: LauncherSettings): LauncherSettings = if (s.schemaVersion >= SCHEMA) s else s.copy(schemaVersion = SCHEMA, theme = ThemeChoice.PIXEL)
    }
}

class SettingsStore(private val file: Path) {
    private val _state = MutableStateFlow(read())
    val state: StateFlow<LauncherSettings> = _state.asStateFlow()

    private fun read(): LauncherSettings = runCatching {
        if (!Files.isRegularFile(file)) LauncherSettings() else LauncherSettings.migrate(CsJson.decodeFromString(LauncherSettings.serializer(), pro.cslauncher.core.util.FsUtil.readText(file)))
    }.getOrElse { e ->
        CsLog.w("Settings", "Settings file unreadable, keeping a copy and using defaults: ${e.message}")
        runCatching { Files.copy(file, file.resolveSibling("settings.corrupt-${System.currentTimeMillis()}.json")) }
        LauncherSettings()
    }

    /** Re-reads the file: the launcher and the game process each hold a store and both may save (e.g. the in-game menu). */
    @Synchronized fun reload() { _state.value = read() }

    @Synchronized fun update(transform: (LauncherSettings) -> LauncherSettings) {
        val next = transform(_state.value)
        FsUtil.writeAtomic(file, CsJson.encodeToString(LauncherSettings.serializer(), next))
        _state.value = next
    }
}
