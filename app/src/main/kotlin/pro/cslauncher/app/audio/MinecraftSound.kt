package pro.cslauncher.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.SoundPool
import pro.cslauncher.app.R
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Authentic Minecraft Sound Engine using real audio assets from Minecraft Wiki
 * (`Category:UI_sounds` and `Category:Firework_sounds`).
 */
object MinecraftSound {
    private var soundPool: SoundPool? = null
    private val loaded = ConcurrentHashMap<Int, Boolean>()

    private var idClick = 0
    private var idRelease = 0
    private var idIn = 0
    private var idOut = 0
    private var idSelect = 0
    private var idToast = 0
    private var idPop = 0
    private var idDrawerOpen = 0
    private var idDrawerClose = 0
    private var idChallenge = 0

    private var idFireworkLaunch = 0
    private var idFireworkBlast = 0
    private var idFireworkLargeBlast = 0
    private var idFireworkTwinkle = 0

    private val counter = AtomicInteger(0)
    var enabled: Boolean = true
    private var startupPlayed = false

    private val PITCHES = floatArrayOf(1.00f, 0.98f, 1.02f, 0.99f, 1.01f)

    fun init(context: Context) {
        if (soundPool != null) return
        val appCtx = context.applicationContext
        runCatching {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val sp = SoundPool.Builder()
                .setMaxStreams(12)
                .setAudioAttributes(attrs)
                .build().apply {
                    setOnLoadCompleteListener { _, sampleId, status ->
                        if (status == 0) loaded[sampleId] = true
                    }
                }
            soundPool = sp

            idClick = sp.load(appCtx, R.raw.mc_click, 1)
            idRelease = sp.load(appCtx, R.raw.mc_ui_release, 1)
            idIn = sp.load(appCtx, R.raw.mc_ui_in, 1)
            idOut = sp.load(appCtx, R.raw.mc_ui_out, 1)
            idSelect = sp.load(appCtx, R.raw.mc_ui_select, 1)
            idToast = sp.load(appCtx, R.raw.mc_ui_toast, 1)
            idPop = sp.load(appCtx, R.raw.mc_ui_pop, 1)
            idDrawerOpen = sp.load(appCtx, R.raw.mc_ui_drawer_open, 1)
            idDrawerClose = sp.load(appCtx, R.raw.mc_ui_drawer_close, 1)
            idChallenge = sp.load(appCtx, R.raw.mc_ui_challenge, 1)

            idFireworkLaunch = sp.load(appCtx, R.raw.mc_firework_launch, 1)
            idFireworkBlast = sp.load(appCtx, R.raw.mc_firework_blast, 1)
            idFireworkLargeBlast = sp.load(appCtx, R.raw.mc_firework_large_blast, 1)
            idFireworkTwinkle = sp.load(appCtx, R.raw.mc_firework_twinkle, 1)
        }
    }

    private fun playSample(id: Int, volume: Float = 0.90f, rate: Float = 1.0f) {
        if (!enabled) return
        val sp = soundPool ?: return
        if (id == 0 || loaded[id] != true) return
        runCatching { sp.play(id, volume, volume, 1, 0, rate) }
    }

    /** Exact Minecraft UI button click (`Click_stereo.ogg`). */
    fun playClick() {
        val rate = PITCHES[Math.floorMod(counter.getAndIncrement(), PITCHES.size)]
        playSample(idClick, 0.92f, rate)
    }

    /** Primary Play / release action (`Release.ogg`). */
    fun playRelease() = playSample(idRelease, 0.85f, 1.0f)

    /** Navigation tab / profile / account switch (`Select_pattern1.ogg`). */
    fun playSelect() = playSample(idSelect, 0.72f, 1.0f)

    /** Toggle / emote / quick pill pop (`Snes_pop.ogg`). */
    fun playPop() = playSample(idPop, 0.78f, 1.0f)

    /** Opening overlays / dialogs / emote wheel (`In.ogg`). */
    fun playOpen() = playSample(idIn, 0.75f, 1.0f)

    /** Closing / navigating back (`Out.ogg`). */
    fun playClose() = playSample(idOut, 0.75f, 1.0f)

    /** Opening or closing drawers / popups (`Drawer_open.wav` / `Drawer_close.wav`). */
    fun playDrawer(open: Boolean) = playSample(if (open) idDrawerOpen else idDrawerClose, 0.75f, 1.0f)

    /** Toast / notification chime (`Toast.ogg`). */
    fun playToast() = playSample(idToast, 0.78f, 1.0f)

    /** Account sign-in or completion fanfare (`Challenge_complete.ogg`). */
    fun playChallenge() = playSample(idChallenge, 0.82f, 1.0f)

    /** Minecraft Firework Rocket launch (`Firework_launch.ogg`). */
    fun playFireworkLaunch() = playSample(idFireworkLaunch, 0.96f, 1.0f)

    /** Minecraft Firework Rocket blast (`Firework_large_blast.ogg` + layered `Firework_blast.ogg`). */
    fun playFireworkBlast() {
        playSample(idFireworkLargeBlast, 0.95f, 1.0f)
        playSample(idFireworkBlast, 0.72f, 1.06f)
    }

    /** Minecraft Firework Rocket twinkle (`Firework_twinkle.ogg`). */
    fun playFireworkTwinkle() = playSample(idFireworkTwinkle, 0.92f, 1.0f)

    /** Alias for backwards compatibility. */
    fun playNote() = playClick()

    /** Plays CS Launcher X startup chime once on launch. */
    fun playStartup(context: Context) {
        if (startupPlayed) return
        startupPlayed = true
        Thread {
            runCatching {
                val mp = MediaPlayer.create(context.applicationContext, R.raw.cs_startup)
                mp?.apply {
                    setVolume(0.85f, 0.85f)
                    setOnCompletionListener { release() }
                    start()
                }
            }
        }.start()
    }
}
