package pro.cslauncher.core.perf

import pro.cslauncher.core.content.OptionsFile
import pro.cslauncher.core.settings.PerformancePreset
import pro.cslauncher.core.util.FsUtil
import java.nio.file.Files
import java.nio.file.Path

/** What the launcher may tune for a launch (from the launcher settings). */
data class PerfTuning(
    val preset: PerformancePreset = PerformancePreset.CUSTOM,
    /** 0 = leave the game's own FPS setting. */
    val frameRateLimit: Int = 0,
    /** Mobile-tuned garbage collector flags (skipped when the profile's JVM arguments choose a collector). */
    val optimizedJvm: Boolean = false,
)

/**
 * Real, measurable tuning for phones:
 *  - Java: G1 with short pause goals and a large young generation (Minecraft allocates mostly short-lived objects),
 *    so collections are frequent and short instead of rare multi-hundred-millisecond stutters. Every flag is accepted
 *    by Java 8, 17, 21 and 25 (checked), and unknown ones are ignored instead of stopping the game.
 *  - Game options (options.txt): render/simulation distance, graphics, clouds, particles, shadows, biome blend,
 *    mipmaps and the FPS cap of the chosen preset. A preset is written once per profile (when the profile is new or
 *    the preset was changed); after that the player's in-game changes are kept.
 */
object GameTuning {
    /** JVM flags; empty when the user's own arguments pick a garbage collector. Goes before the user's arguments, so theirs win. */
    fun jvmFlags(heapMb: Int, userJvm: List<String>): List<String> {
        if (userJvm.any { Regex("^-XX:\\+Use\\w*GC$").matches(it) }) return emptyList()
        return listOf(
            "-XX:+IgnoreUnrecognizedVMOptions",
            "-XX:+UnlockExperimentalVMOptions",
            "-XX:+UseG1GC",
            "-XX:MaxGCPauseMillis=37",
            "-XX:G1NewSizePercent=20",
            "-XX:G1MaxNewSizePercent=50",
            "-XX:G1ReservePercent=15",
            "-XX:G1HeapRegionSize=${if (heapMb < 1536) 4 else 8}M",
            "-XX:InitiatingHeapOccupancyPercent=20",
            "-XX:G1MixedGCCountTarget=4",
            "-XX:SurvivorRatio=32",
            "-XX:MaxTenuringThreshold=1",
            "-XX:+ParallelRefProcEnabled",
            // Mods calling System.gc() get a concurrent cycle instead of a full stop-the-world collection.
            "-XX:+ExplicitGCInvokesConcurrent",
            // No hsperfdata file that the JVM writes to storage all the time.
            "-XX:+PerfDisableSharedMem",
        )
    }

    data class Preset(val renderDistance: Int, val simulationDistance: Int, val graphics: Int, val particles: Int, val clouds: String,
                      val entityShadows: Boolean, val biomeBlend: Int, val mipmaps: Int, val ao: Boolean, val maxFps: Int, val entityDistance: Double)

    fun preset(p: PerformancePreset): Preset? = when (p) {
        PerformancePreset.BATTERY_SAVER -> Preset(5, 5, 0, 2, "false", false, 0, 0, false, 30, 0.75)
        PerformancePreset.BALANCED -> Preset(8, 6, 0, 1, "fast", false, 1, 2, true, 60, 1.0)
        PerformancePreset.PERFORMANCE -> Preset(10, 6, 0, 1, "fast", false, 1, 2, true, 260, 1.0)
        PerformancePreset.CUSTOM -> null
    }

    /** True when [versionId] is Minecraft [major].[minor] or newer. Year-based versions (26.x) and snapshots count as new. */
    fun atLeast(versionId: String, minor: Int): Boolean {
        val m = Regex("^1\\.(\\d+)").find(versionId) ?: return true
        return m.groupValues[1].toInt() >= minor
    }

    /** options.txt keys and values of a preset for a Minecraft version (keys the version doesn't know are left out). */
    fun options(p: Preset, versionId: String): LinkedHashMap<String, String> {
        val o = LinkedHashMap<String, String>()
        o["renderDistance"] = p.renderDistance.toString()
        if (atLeast(versionId, 18)) o["simulationDistance"] = p.simulationDistance.toString()
        if (atLeast(versionId, 16)) o["graphicsMode"] = p.graphics.toString() else o["fancyGraphics"] = (p.graphics > 0).toString()
        o["particles"] = p.particles.toString()
        o["renderClouds"] = if (atLeast(versionId, 19)) "\"${p.clouds}\"" else p.clouds   // 1.19+ stores option strings as JSON
        o["entityShadows"] = p.entityShadows.toString()
        if (atLeast(versionId, 13)) o["biomeBlendRadius"] = p.biomeBlend.toString()
        o["mipmapLevels"] = p.mipmaps.toString()
        if (atLeast(versionId, 19)) o["ao"] = p.ao.toString()
        if (atLeast(versionId, 16)) o["entityDistanceScaling"] = p.entityDistance.toString()
        o["maxFps"] = p.maxFps.toString()
        return o
    }

    private fun marker(gameDir: Path) = gameDir.resolve(".cs-performance-preset")

    /**
     * Writes the preset (and the FPS cap) into the profile's options.txt before the game starts. Returns what changed,
     * as "key old → new" lines for the launch log. Never touches anything when the preset is Custom and no cap is set.
     */
    fun applyOptions(gameDir: Path, versionId: String, t: PerfTuning): List<String> {
        val file = gameDir.resolve("options.txt")
        val opts = OptionsFile(file)
        val current = opts.read()
        val updates = LinkedHashMap<String, String>()
        val p = preset(t.preset)
        val applied = runCatching { FsUtil.readText(marker(gameDir)).trim() }.getOrNull()
        if (p != null && applied != t.preset.name) {
            val full = options(p, versionId)
            if (current.isEmpty() || applied != null) updates += full   // new profile, or the player picked another preset
            else {
                // First run of an existing profile with presets: only make heavy settings lighter, never heavier.
                fun lower(k: String) { val cur = current[k]?.trim('"')?.toIntOrNull(); val want = full[k]?.toIntOrNull(); if (cur != null && want != null && cur > want) updates[k] = want.toString() }
                fun higher(k: String) { val cur = current[k]?.toIntOrNull(); val want = full[k]?.toIntOrNull(); if (cur != null && want != null && cur < want) updates[k] = want.toString() }
                lower("renderDistance"); lower("simulationDistance"); lower("graphicsMode"); lower("biomeBlendRadius"); higher("particles")
            }
        }
        if (t.frameRateLimit > 0) updates["maxFps"] = t.frameRateLimit.coerceIn(10, 260).toString()
        val changes = updates.filter { (k, v) -> current[k] != v }
        if (changes.isNotEmpty()) opts.write(changes)
        if (p != null) runCatching { Files.createDirectories(gameDir); FsUtil.writeText(marker(gameDir), t.preset.name) }
        return changes.map { (k, v) -> "$k ${current[k] ?: "(default)"} → $v" }
    }

    /** FPS cap the game will use, from its options.txt (0 = unlimited / unknown). Decides whether a 90/120 Hz display mode helps. */
    fun gameFrameCap(gameDir: Path): Int {
        val o = runCatching { OptionsFile(gameDir.resolve("options.txt")).read() }.getOrNull() ?: return 0
        val fps = o["maxFps"]?.trim('"')?.toIntOrNull() ?: return 0
        return if (fps >= 260) 0 else fps
    }
}
