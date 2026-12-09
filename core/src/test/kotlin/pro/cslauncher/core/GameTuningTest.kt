package pro.cslauncher.core

import pro.cslauncher.core.content.OptionsFile
import pro.cslauncher.core.perf.GameTuning
import pro.cslauncher.core.perf.PerfTuning
import pro.cslauncher.core.settings.PerformancePreset
import java.nio.file.Files
import kotlin.test.*

class GameTuningTest {
    @Test fun jvmFlagsStepAsideForTheUsersCollector() {
        val f = GameTuning.jvmFlags(1024, emptyList())
        assertTrue("-XX:+UseG1GC" in f && "-XX:G1HeapRegionSize=4M" in f && f.first() == "-XX:+IgnoreUnrecognizedVMOptions")
        assertTrue("-XX:G1HeapRegionSize=8M" in GameTuning.jvmFlags(4096, emptyList()))
        assertTrue(GameTuning.jvmFlags(2048, listOf("-XX:+UseZGC")).isEmpty())
        assertTrue(GameTuning.jvmFlags(2048, listOf("-XX:+UseShenandoahGC")).isEmpty())
        assertTrue(GameTuning.jvmFlags(2048, listOf("-XX:MaxGCPauseMillis=100")).isNotEmpty(), "other flags just override ours (they come later)")
    }

    @Test fun versionSpecificKeys() {
        val p = GameTuning.preset(PerformancePreset.BALANCED)!!
        val modern = GameTuning.options(p, "1.20.1")
        assertEquals("0", modern["graphicsMode"]); assertEquals("6", modern["simulationDistance"]); assertEquals("\"fast\"", modern["renderClouds"]); assertEquals("true", modern["ao"])
        val old = GameTuning.options(p, "1.12.2")
        assertNull(old["graphicsMode"]); assertEquals("false", old["fancyGraphics"]); assertNull(old["simulationDistance"]); assertEquals("fast", old["renderClouds"]); assertNull(old["ao"])
        assertTrue(GameTuning.atLeast("26.3", 19)); assertTrue(GameTuning.atLeast("24w14a", 19)); assertFalse(GameTuning.atLeast("1.16.5", 18))
    }

    @Test fun presetIsWrittenOnceThenThePlayersChangesStay() {
        val game = tempDir("tune")
        val opts = OptionsFile(game.resolve("options.txt"))
        // New profile: full preset.
        val ch = GameTuning.applyOptions(game, "1.20.1", PerfTuning(PerformancePreset.BALANCED))
        assertTrue(ch.isNotEmpty())
        assertEquals("8", opts.read()["renderDistance"]); assertEquals("60", opts.read()["maxFps"])
        // The player raises render distance in game: kept on the next launch.
        opts.write(mapOf("renderDistance" to "12"))
        assertTrue(GameTuning.applyOptions(game, "1.20.1", PerfTuning(PerformancePreset.BALANCED)).isEmpty())
        assertEquals("12", opts.read()["renderDistance"])
        // Picking another preset writes it again.
        GameTuning.applyOptions(game, "1.20.1", PerfTuning(PerformancePreset.BATTERY_SAVER))
        assertEquals("5", opts.read()["renderDistance"]); assertEquals("30", opts.read()["maxFps"])
        // A frame-rate limit is enforced on every launch; Custom touches nothing else.
        opts.write(mapOf("maxFps" to "120", "renderDistance" to "16"))
        GameTuning.applyOptions(game, "1.20.1", PerfTuning(PerformancePreset.CUSTOM, frameRateLimit = 45))
        assertEquals("45", opts.read()["maxFps"]); assertEquals("16", opts.read()["renderDistance"])
        assertEquals(45, GameTuning.gameFrameCap(game))
    }

    @Test fun existingProfilesOnlyGetLighter() {
        val game = tempDir("tune2")
        Files.write(game.resolve("options.txt"), "version:3465\nrenderDistance:16\nsimulationDistance:4\ngraphicsMode:2\nparticles:0\nmaxFps:120\nlang:de_de\n".toByteArray())
        GameTuning.applyOptions(game, "1.20.1", PerfTuning(PerformancePreset.BALANCED))
        val o = OptionsFile(game.resolve("options.txt")).read()
        assertEquals("8", o["renderDistance"]); assertEquals("4", o["simulationDistance"], "already lower: kept")
        assertEquals("0", o["graphicsMode"]); assertEquals("1", o["particles"]); assertEquals("120", o["maxFps"]); assertEquals("de_de", o["lang"])
        assertEquals(120, GameTuning.gameFrameCap(game))
    }
}
