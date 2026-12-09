package pro.cslauncher.core.content

import java.io.DataInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile

/** Inspect only; never loads or executes the selected code. */
object ExecutableJar {
    const val MAX_BYTES = 128L * 1024 * 1024
    data class Info(val mainClass: String, val minimumJava: Int)

    fun inspect(path: Path): Info {
        require(Files.isRegularFile(path) && Files.size(path) in 1..MAX_BYTES) { "JAR is empty, missing, or larger than 128 MB" }
        return try {
            JarFile(path.toFile(), false).use { jar ->
                val manifestEntry = jar.getJarEntry("META-INF/MANIFEST.MF") ?: throw IOException("This JAR has no manifest. Mods normally belong in the Mods folder, not Execute JAR.")
                if (manifestEntry.size < 0 || manifestEntry.size > 65536) throw IOException("JAR manifest is too large")
                val manifestBytes = jar.getInputStream(manifestEntry).use { input ->
                    val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(4096)
                    while (true) { val n = input.read(buf); if (n < 0) break; if (out.size() + n > 65536) throw IOException("JAR manifest is too large"); out.write(buf, 0, n) }
                    out.toByteArray()
                }
                val attrs = java.util.jar.Manifest(manifestBytes.inputStream()).mainAttributes
                val main = attrs.getValue("Main-Class")?.trim().orEmpty()
                if (!Regex("[A-Za-z_$][A-Za-z0-9_$]*(\\.[A-Za-z_$][A-Za-z0-9_$]*)*").matches(main))
                    throw IOException("This JAR has no valid Main-Class. It may be a mod rather than an executable installer.")
                if (!attrs.getValue("Class-Path").isNullOrBlank())
                    throw IOException("This JAR needs external Class-Path files, which cannot be imported with a single file.")
                val entry = jar.getJarEntry(main.replace('.', '/') + ".class") ?: throw IOException("The JAR's main class is missing")
                val major = jar.getInputStream(entry).use { input ->
                    DataInputStream(input).use { d ->
                        if (d.readInt() != 0xCAFEBABE.toInt()) throw IOException("Invalid Java class in JAR")
                        d.readUnsignedShort(); d.readUnsignedShort()
                    }
                }
                if (major < 45 || major > 100) throw IOException("Unsupported Java class version $major")
                Info(main, (major - 44).coerceAtLeast(8))
            }
        } catch (e: IOException) { throw e }
        catch (e: Exception) { throw IOException("Cannot read JAR: ${e.message ?: "invalid archive"}", e) }
    }

    /** Simple command-line arguments, not a shell: whitespace separates, quotes group, backslash escapes. */
    fun parseArgs(input: String): List<String> {
        require(input.length <= 4096) { "Arguments are too long" }
        val out = mutableListOf<String>(); var token = StringBuilder(); var quote: Char? = null
        var escaped = false; var started = false
        for (c in input) {
            if (escaped) { token.append(c); escaped = false; started = true; continue }
            if (c == '\\' && quote != '\'') { escaped = true; started = true; continue }
            if (quote != null) { if (c == quote) quote = null else token.append(c); started = true; continue }
            if (c == '\'' || c == '"') { quote = c; started = true }
            else if (c.isWhitespace()) { if (started) { out += token.toString(); token = StringBuilder(); started = false } }
            else { token.append(c); started = true }
        }
        require(!escaped && quote == null) { "Arguments contain an unfinished quote or escape" }
        if (started) out += token.toString()
        require(out.size <= 100) { "Too many arguments" }
        return out
    }
}
