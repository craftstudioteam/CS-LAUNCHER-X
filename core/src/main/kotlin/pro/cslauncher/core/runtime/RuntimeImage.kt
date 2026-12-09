package pro.cslauncher.core.runtime

import pro.cslauncher.core.util.CsLog
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Small repairs to an installed runtime image, applied once at install time.
 *
 * Some Java 8 builds (the PojavLauncher-style images users import) ship FreeType as `libfreetype.so.6` only.
 * The launcher preloads the runtime's `libfreetype.so` by name for AWT's font manager, and LWJGL's freetype
 * binding looks for the same unversioned name, so the versioned file gets an unversioned alias next to it.
 * A hard link is used where the file system supports it (no extra disk space); otherwise the file is copied.
 * The original is always kept, because the runtime's own libraries may link against the versioned name.
 */
object RuntimeImage {
    private const val TAG = "Runtime"

    /** Returns how many `libfreetype.so` aliases were created. */
    fun freetypeAliases(home: Path): Int {
        if (!Files.isDirectory(home)) return 0
        val versioned = Files.walk(home).use { s ->
            s.filter { Files.isRegularFile(it) && it.fileName.toString() == "libfreetype.so.6" }
                .collect(java.util.stream.Collectors.toList())
        }
        var n = 0
        for (src in versioned) {
            val dst = src.resolveSibling("libfreetype.so")
            if (Files.exists(dst)) continue
            try {
                try { Files.createLink(dst, src) } catch (_: Exception) { Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING) }
                n++
            } catch (e: Exception) {
                CsLog.w(TAG, "Could not alias ${src.fileName} in ${src.parent}: ${e.message}")
            }
        }
        return n
    }
}
