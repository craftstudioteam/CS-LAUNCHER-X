package pro.cslauncher.core.renderer

import pro.cslauncher.core.content.OptionsFile
import java.nio.file.Files
import java.nio.file.Path

/**
 * The options.txt adjustments CS Launcher Plus makes before starting Minecraft on LTW (GameRunner + GameOptionsUtils),
 * reimplemented here. Applied automatically before an LTW launch; every change is reported for the launch log.
 *
 *  - Adreno + vanilla before Minecraft 1.21.5: render distance above 7 makes Minecraft create more GL buffer names than
 *    Qualcomm's GLES driver allows, so it is lowered to 7 (1.21.5 fixed this; Sodium avoids it).
 *  - Mali ("ARM") GPUs: cloud range above 64 hits the Mali cloud slowdown, so it is lowered to 64.
 *  - Fullscreen off (the launcher is always fullscreen, some mods break on an empty video mode list) and narrator off
 *    (turning it on makes Minecraft write huge logs on Android).
 */
object LtwSupport {
    /** Day Minecraft 1.21.5 was released; it stopped the buffer-name explosion on Adreno. */
    private const val RD_FIXED_RELEASE = "2025-03-25"
    const val SAFE_RENDER_DISTANCE = 7
    const val SAFE_CLOUD_RANGE = 64

    fun isAdreno(gpuName: String?) = gpuName?.contains("Adreno", ignoreCase = true) == true
    fun isMali(gpuName: String?) = gpuName != null && (gpuName.contains("Mali", ignoreCase = true) || gpuName.contains("Immortalis", ignoreCase = true))

    /** Enabled mod jars whose file name says Sodium (or a Sodium port), like CS Launcher Plus' hasSodium check. */
    fun hasSodium(modsDir: Path): Boolean = runCatching {
        if (!Files.isDirectory(modsDir)) return false
        Files.list(modsDir).use { s ->
            s.anyMatch { f ->
                val n = f.fileName.toString().lowercase()
                n.endsWith(".jar") && Files.isRegularFile(f) && listOf("sodium", "embeddium", "rubidium").any { it in n }
            }
        }
    }.getOrDefault(false)

    /** Changes to make in options.txt ([current] = parsed file). [releaseTime] is the version's ISO release time. */
    fun fixes(current: Map<String, String>, releaseTime: String?, gpuName: String?, sodium: Boolean): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        fun int(k: String, def: Int) = current[k]?.trim()?.trim('"')?.toIntOrNull() ?: def
        val beforeFix = releaseTime != null && releaseTime.take(10) < RD_FIXED_RELEASE
        // Minecraft's default render distance is 12 when options.txt does not have it yet (CS Launcher Plus uses the same).
        if (isAdreno(gpuName) && beforeFix && !sodium && int("renderDistance", 12) > SAFE_RENDER_DISTANCE)
            out["renderDistance"] = SAFE_RENDER_DISTANCE.toString()
        if (isMali(gpuName) && int("cloudRange", 128) > SAFE_CLOUD_RANGE) out["cloudRange"] = SAFE_CLOUD_RANGE.toString()
        when (current["fullscreen"]?.trim()) { "true" -> out["fullscreen"] = "false"; "1" -> out["fullscreen"] = "0" }
        if (int("narrator", 0) != 0) out["narrator"] = "0"
        return out
    }

    /** Writes [fixes] into the profile's options.txt. Returns readable "what changed and why" lines. */
    fun applyOptions(gameDir: Path, releaseTime: String?, gpuName: String?): List<String> {
        val opts = OptionsFile(gameDir.resolve("options.txt"))
        val current = opts.read()
        val ch = fixes(current, releaseTime, gpuName, hasSodium(gameDir.resolve("mods")))
        if (ch.isEmpty()) return emptyList()
        opts.write(ch)
        return ch.map { (k, v) ->
            val old = current[k] ?: "(default)"
            when (k) {
                "renderDistance" -> "LTW: render distance $old → $v (Adreno drivers run out of GL buffers above $v before Minecraft 1.21.5; Sodium avoids this)"
                "cloudRange" -> "LTW: cloud range $old → $v (avoids the Mali cloud rendering slowdown)"
                else -> "LTW: $k $old → $v"
            }
        }
    }
}
