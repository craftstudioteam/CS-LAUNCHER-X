package pro.cslauncher.core.runtime

import pro.cslauncher.core.util.CsLog
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * Pack200: Java 8 runtime images can ship their class libraries compressed as `*.jar.pack` instead of `*.jar`
 * (Java 9 replaced the format with jimage, so only Java 8 archives have them). The JVM cannot read a `.pack`
 * file, so every one of them has to be expanded to its `.jar` before the runtime is usable.
 *
 * The expander is OpenJDK's own `unpack200`, packaged in the APK as `libunpack200.so` (an executable with a
 * shared-object name, which is how Android puts a runnable binary in the app's native library directory —
 * app-data executables cannot be started). It is invoked exactly like the JDK tool:
 * `unpack200 -r <in.pack> <out.jar>`; `-r` removes the pack file once the jar is written.
 *
 * Nothing here is fatal: a runtime without `.pack` files (every AngelAuraMC Android build) is left untouched,
 * and a missing tool is reported rather than throwing, so importing a runtime never fails because of it.
 */
object Pack200 {
    /** File name of the bundled expander inside the app's native library directory. */
    const val TOOL = "libunpack200.so"
    private const val TAG = "Pack200"
    private const val TIMEOUT_SECONDS = 300L

    data class Result(val unpacked: Int, val problems: List<String>) {
        val ok get() = problems.isEmpty()
    }

    /** Every `*.pack` file under [home], in a stable order. */
    fun packs(home: Path): List<Path> {
        if (!Files.isDirectory(home)) return emptyList()
        return Files.walk(home).use { s ->
            s.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".pack") }
                .sorted().collect(java.util.stream.Collectors.toList())
        }
    }

    /**
     * Expands the Pack200 archives of an installed runtime. [nativeLibraryDir] is the app's
     * `applicationInfo.nativeLibraryDir` (null on desktop hosts and in tests, where there is no bundled tool).
     */
    fun unpack(home: Path, nativeLibraryDir: Path?): Result {
        val packs = packs(home)
        if (packs.isEmpty()) return Result(0, emptyList())
        val tool = nativeLibraryDir?.resolve(TOOL)?.takeIf { Files.isRegularFile(it) }
        if (tool == null) {
            val msg = "${packs.size} Pack200 archive(s) in ${home.fileName} cannot be expanded: $TOOL is not in the APK"
            CsLog.w(TAG, msg)
            return Result(0, listOf(msg))
        }
        var done = 0
        val problems = mutableListOf<String>()
        for (pack in packs) {
            val jar = pack.resolveSibling(pack.fileName.toString().removeSuffix(".pack"))
            if (Files.isRegularFile(jar) && Files.size(jar) > 0) { runCatching { Files.delete(pack) }; done++; continue }
            val log = Files.createTempFile(home, ".unpack200-", ".log")   // inside the runtime: Android's tmpdir is not always set
            try {
                val p = ProcessBuilder(tool.toAbsolutePath().toString(), "-r", pack.toAbsolutePath().toString(), jar.toAbsolutePath().toString())
                    .directory(nativeLibraryDir.toFile())
                    .redirectErrorStream(true)
                    .redirectOutput(log.toFile())
                    .start()
                val finished = p.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                if (!finished) { p.destroyForcibly(); problems += "${pack.fileName}: unpack200 timed out"; continue }
                val output = runCatching { Files.readAllBytes(log).toString(Charsets.UTF_8).trim() }.getOrDefault("")
                if (p.exitValue() != 0 || !Files.isRegularFile(jar) || Files.size(jar) == 0L) {
                    problems += "${pack.fileName}: unpack200 failed (${p.exitValue()}) ${output.take(200)}"
                    continue
                }
                runCatching { Files.deleteIfExists(pack) }   // -r already removes it; belt and braces
                done++
                CsLog.i(TAG, "Expanded ${pack.fileName} -> ${jar.fileName}")
            } catch (e: Exception) {
                problems += "${pack.fileName}: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                runCatching { Files.deleteIfExists(log) }
            }
        }
        if (problems.isNotEmpty()) CsLog.w(TAG, "Pack200: ${problems.joinToString("; ")}")
        return Result(done, problems)
    }
}
