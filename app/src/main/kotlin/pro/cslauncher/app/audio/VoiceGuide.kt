package pro.cslauncher.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.os.SystemClock
import android.util.Log
import pro.cslauncher.app.R
import pro.cslauncher.app.Services
import pro.cslauncher.core.settings.VoiceGuideMode

/**
 * Spoken guide: a 10-15 s English explanation (res/raw/vo_*.mp3, one generated voice) when the user opens a tab, a
 * page or a main button. Only explicit user actions call it; nothing plays in the background or during the game.
 *
 * Rules: Settings → Appearance → "Voice guide" decides Off / First time only / Every time. A new clip stops the
 * previous one; the clip that is already playing is not restarted; taps within 1 s are ignored; it never talks over
 * the one-time welcome message; it requests transient audio focus so other audio ducks; failures are logged and ignored.
 */
object VoiceGuide {
    enum class Clip(val res: Int) {
        HOME(R.raw.vo_home), INSTANCES(R.raw.vo_instances), BROWSE(R.raw.vo_browse), FRIENDS(R.raw.vo_friends), SETTINGS(R.raw.vo_settings),
        CREATE_INSTANCE(R.raw.vo_create_instance), EDIT_PROFILE(R.raw.vo_edit_profile), MODS_PACKS(R.raw.vo_mods_packs), OPTIFINE(R.raw.vo_optifine),
        PLAY(R.raw.vo_play), ACCOUNTS(R.raw.vo_accounts), MICROSOFT(R.raw.vo_microsoft), ELYBY(R.raw.vo_elyby), OFFLINE(R.raw.vo_offline),
        SKIN(R.raw.vo_skin), ADD_FRIEND(R.raw.vo_add_friend), CHAT(R.raw.vo_chat), HOST_WORLD(R.raw.vo_host_world), JOIN_WORLD(R.raw.vo_join_world),
        APPEARANCE(R.raw.vo_appearance), CONTROLS(R.raw.vo_controls), GRAPHICS(R.raw.vo_graphics), JAVA_MEMORY(R.raw.vo_java_memory),
        DISCORD(R.raw.vo_discord), RECORDER(R.raw.vo_recorder), LOGS(R.raw.vo_logs), DOWNLOADS(R.raw.vo_downloads), STORAGE(R.raw.vo_storage),
        ABOUT(R.raw.vo_about),
    }

    private const val PREFS = "cs_voice_guide"
    private const val DEBOUNCE_MS = 1000L
    private var player: MediaPlayer? = null
    private var playing: Clip? = null
    private var focus: AudioFocusRequest? = null
    private var lastAt = 0L
    private var lastClip: Clip? = null

    private fun mode(): VoiceGuideMode = runCatching { Services.settings.state.value.voiceGuide }.getOrDefault(VoiceGuideMode.OFF)

    fun play(ctx: Context, clip: Clip) {
        val m = mode()
        if (m == VoiceGuideMode.OFF) return
        val app = ctx.applicationContext
        val now = SystemClock.uptimeMillis()
        synchronized(this) {
            if (playing == clip) return                                     // already explaining this page
            if (clip == lastClip && now - lastAt < DEBOUNCE_MS) return
            lastClip = clip; lastAt = now
        }
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (m == VoiceGuideMode.FIRST_TIME && prefs.getBoolean(clip.name, false)) return
        stop(app)
        try {
            val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
            val mp = MediaPlayer.create(app, clip.res, attrs, AudioManager.AUDIO_SESSION_ID_GENERATE) ?: return
            val am = app.getSystemService(AudioManager::class.java)
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build()
            runCatching { am?.requestAudioFocus(req) }
            synchronized(this) { player = mp; playing = clip; focus = req }
            mp.setOnCompletionListener { stop(app) }
            mp.setOnErrorListener { _, what, extra -> Log.w("VoiceGuide", "${clip.name}: error $what/$extra"); stop(app); true }
            mp.start()
            prefs.edit().putBoolean(clip.name, true).apply()
        } catch (t: Throwable) {
            Log.w("VoiceGuide", "${clip.name} failed: ${t.message}")
            stop(app)
        }
    }

    /** Stops the current clip (a new clip, leaving the launcher, or the switch turned off). */
    fun stop(ctx: Context? = null) {
        val (mp, req) = synchronized(this) { (player to focus).also { player = null; playing = null; focus = null } }
        mp?.let { runCatching { it.stop() }; runCatching { it.release() } }
        if (req != null && ctx != null) runCatching { ctx.applicationContext.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(req) }
    }

    /** "First time only": forget which clips were heard, so each plays once more. */
    fun resetHeard(ctx: Context) { ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply() }
}
