package pro.cslauncher.core.launch

import pro.cslauncher.core.component.InstalledComponent
import pro.cslauncher.core.component.LwjglCompat
import java.io.DataInputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipFile

/**
 * The "android-extras" component: Android (bionic) builds of natives that Java libraries used by Minecraft and mods
 * look for, but whose upstream jars only carry desktop glibc builds (tools/natives/build_extras.sh):
 *
 *  * `lib/jna/<nativeVersion>/libjnidispatch.so` — JNA (used by OSHI in Minecraft and by mods such as VulkanMod).
 *    Without it JNA extracts its glibc dispatch library from the jar and fails with `library "libc.so.6" not found`.
 *  * `lib/vma/<lwjglVersion>/liblwjgl_vma.so` — LWJGL's Vulkan Memory Allocator binding for Vulkan renderer mods.
 */
object AndroidExtras {
    const val COMPONENT_ID = "android-extras"

    fun jnaRoot(extras: InstalledComponent): Path = extras.libDir.resolve("jna")
    fun vmaRoot(extras: InstalledComponent): Path = extras.libDir.resolve("vma")

    /** Bundled VMA builds by LWJGL version (only directories that really contain the library). */
    fun vmaVersions(extras: InstalledComponent?): List<String> = subdirsWith(extras?.let(::vmaRoot), "liblwjgl_vma.so")
    fun jnaNativeVersions(extras: InstalledComponent?): List<String> = subdirsWith(extras?.let(::jnaRoot), "libjnidispatch.so")

    private fun subdirsWith(root: Path?, file: String): List<String> {
        if (root == null || !Files.isDirectory(root)) return emptyList()
        return Files.list(root).use { s -> s.filter { Files.isRegularFile(it.resolve(file)) }.map { it.fileName.toString() }.collect(java.util.stream.Collectors.toList()) }
            .sortedBy { LwjglCompat.order(it) }
    }
}

/**
 * Picks the Android JNA dispatch library for the JNA jar a game uses. JNA accepts a native library when the major
 * versions are equal and the native minor is at least the expected one (patch is ignored) — see JNA's
 * `Native.isCompatibleVersion`. The expected version is `com.sun.jna.Version.VERSION_NATIVE` in the jar.
 */
object JnaNatives {
    /** `VERSION_NATIVE` of a JNA jar, or null when it is not a JNA jar / cannot be read. */
    fun expectedNativeVersion(jar: Path): String? = runCatching {
        ZipFile(jar.toFile()).use { z ->
            val e = z.getEntry("com/sun/jna/Version.class") ?: return null
            z.getInputStream(e).use { ClassConstants.stringConstant(it.readBytes(), "VERSION_NATIVE") }
        }
    }.getOrNull()

    fun compatible(expected: String, native: String): Boolean {
        val e = parts(expected) ?: return false; val n = parts(native) ?: return false
        return e.first == n.first && e.second <= n.second
    }

    /** Directory with a compatible `libjnidispatch.so`, the oldest compatible one first. */
    fun select(extras: InstalledComponent?, expected: String): Path? {
        val root = extras?.let(AndroidExtras::jnaRoot) ?: return null
        return AndroidExtras.jnaNativeVersions(extras).firstOrNull { compatible(expected, it) }?.let { root.resolve(it) }
    }

    private fun parts(v: String): Pair<Int, Int>? {
        val p = v.trim().split('.'); if (p.size < 2) return null
        return (p[0].toIntOrNull() ?: return null) to (p[1].toIntOrNull() ?: return null)
    }
}

/**
 * Minimal Java class-file reader: the value of a `static final String` field's ConstantValue attribute
 * (javac inlines these, e.g. JNA's `Version.VERSION_NATIVE`). Only what that needs is parsed.
 */
internal object ClassConstants {
    fun stringConstant(classBytes: ByteArray, fieldName: String): String? {
        val d = DataInputStream(classBytes.inputStream())
        if (d.readInt() != 0xCAFEBABE.toInt()) return null
        d.readUnsignedShort(); d.readUnsignedShort()                 // minor, major
        val count = d.readUnsignedShort()
        val utf8 = arrayOfNulls<String>(count); val stringRef = IntArray(count)
        var i = 1
        while (i < count) {
            when (val tag = d.readUnsignedByte()) {
                1 -> utf8[i] = d.readUTF()
                8 -> stringRef[i] = d.readUnsignedShort()
                7, 16, 19, 20 -> d.readUnsignedShort()
                15 -> { d.readUnsignedByte(); d.readUnsignedShort() }
                3, 4, 9, 10, 11, 12, 17, 18 -> d.readInt()
                5, 6 -> { d.readLong(); i++ }                       // long/double take two slots
                else -> error("bad constant pool tag $tag")
            }
            i++
        }
        d.readUnsignedShort(); d.readUnsignedShort(); d.readUnsignedShort()   // access, this, super
        repeat(d.readUnsignedShort()) { d.readUnsignedShort() }              // interfaces
        repeat(d.readUnsignedShort()) {
            d.readUnsignedShort(); val name = utf8[d.readUnsignedShort()]; d.readUnsignedShort()
            var value: String? = null
            repeat(d.readUnsignedShort()) {
                val attr = utf8[d.readUnsignedShort()]; val len = d.readInt()
                if (attr == "ConstantValue" && len == 2) { val idx = d.readUnsignedShort(); value = utf8.getOrNull(stringRef.getOrElse(idx) { 0 }) }
                else d.skipBytes(len)
            }
            if (name == fieldName) return value
        }
        return null
    }
}

/**
 * Vulkan renderer mods (VulkanMod and forks) bundle LWJGL's Vulkan modules as jar-in-jar libraries
 * (`META-INF/jars/lwjgl-vma-3.4.1.jar`, …) with desktop natives only. On Android the launcher then:
 *  * leaves those modules to the mod (its exact version) instead of adding its own copies to the classpath,
 *  * supplies `liblwjgl_vma.so` of exactly that LWJGL version (VMA's structs differ between releases),
 *  * points LWJGL at the system Vulkan loader and at the bundled shaderc.
 */
data class VulkanModScan(val mods: List<String>, val modules: Map<String, String>) {
    val usesVulkan get() = "lwjgl-vulkan" in modules || "lwjgl-vma" in modules
    companion object { val NONE = VulkanModScan(emptyList(), emptyMap()) }
}

object VulkanMods {
    val MODULES = setOf("lwjgl-vma", "lwjgl-vulkan", "lwjgl-shaderc", "lwjgl-spvc")
    // Fabric/Quilt: META-INF/jars/, NeoForge/Forge: META-INF/jarjar/. Natives jars ("-natives-linux") are not matched.
    private val NESTED = Regex("""META-INF/(?:jars|jarjar)/(lwjgl-(?:vma|vulkan|shaderc|spvc))-(\d+\.\d+\.\d+)\.jar""")

    /** Enabled mod jars only (`*.jar`; disabled mods end in `.disabled`). Unreadable jars are skipped. */
    fun scan(modsDir: Path): VulkanModScan {
        if (!Files.isDirectory(modsDir)) return VulkanModScan.NONE
        val jars = Files.list(modsDir).use { s -> s.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith(".jar", ignoreCase = true) }.collect(java.util.stream.Collectors.toList()) }
        val mods = mutableListOf<String>(); val modules = LinkedHashMap<String, String>()
        for (j in jars.sortedBy { it.fileName.toString() }) {
            val found = runCatching { ZipFile(j.toFile()).use { z -> z.entries().asSequence().mapNotNull { NESTED.matchEntire(it.name) }.map { it.groupValues[1] to it.groupValues[2] }.toList() } }.getOrDefault(emptyList())
            if (found.isEmpty()) continue
            mods += j.fileName.toString()
            // Several mods nesting a module: the newest wins (Fabric Loader also keeps the newest nested library).
            found.forEach { (m, v) -> if (modules[m]?.let { LwjglCompat.order(it) >= LwjglCompat.order(v) } != true) modules[m] = v }
        }
        return if (mods.isEmpty()) VulkanModScan.NONE else VulkanModScan(mods, modules)
    }

    /** LWJGL module of a jar file name (`lwjgl-vulkan-3.4.3.jar` -> `lwjgl-vulkan`), null for other names. */
    fun moduleOf(jarName: String): String? = Regex("""(lwjgl(?:-[a-z][a-z0-9]*)*)-\d+(?:\.\d+)*(?:-[A-Za-z0-9.]+)*\.jar""").matchEntire(jarName)?.groupValues?.get(1)
}

/**
 * Fabric resolves nested LWJGL modules as mods before it unlocks the game's classpath. For the known 26.1.2
 * combination, add matching 3.4.3 modules as explicit Fabric candidates, so nested 3.4.1 cannot shadow them.
 * Generated files live only in the launch session; installed components and the user's mods are never modified.
 */
object FabricLwjglOverrides {
    fun create(scan: VulkanModScan, component: InstalledComponent?, fabric: Boolean, sessionDir: Path): List<Path> {
        if (!fabric || component?.lwjglVersion != "3.4.3" || !scan.usesVulkan || scan.modules.values.none { it == "3.4.1" }) return emptyList()
        if (scan.modules.values.any { it != "3.4.1" }) throw LaunchPlanException("Vulkan mods include mixed LWJGL module versions; cannot safely align them with Android LWJGL 3.4.3.")
        val jars = component.jars().associateBy { VulkanMods.moduleOf(it.fileName.toString()) }
        val dir = sessionDir.resolve("fabric-lwjgl-overrides")
        Files.createDirectories(dir)
        return scan.modules.keys.sorted().map { module ->
            val src = jars[module]?.takeIf { Files.isRegularFile(it) }
                ?: throw LaunchPlanException("Missing Android LWJGL 3.4.3 module $module; reinstall the bundled component.")
            val dest = dir.resolve("$module-3.4.3.jar")
            try {
                ZipFile(src.toFile()).use { input ->
                    java.util.zip.ZipOutputStream(Files.newOutputStream(dest)).use { output ->
                        val entries = input.entries()
                        while (entries.hasMoreElements()) {
                            val e = entries.nextElement()
                            val upper = e.name.uppercase()
                            if (e.name == "fabric.mod.json" || (upper.startsWith("META-INF/") && (upper.endsWith(".SF") || upper.endsWith(".RSA") || upper.endsWith(".DSA")))) continue
                            output.putNextEntry(java.util.zip.ZipEntry(e.name))
                            if (!e.isDirectory) input.getInputStream(e).use { it.copyTo(output) }
                            output.closeEntry()
                        }
                        output.putNextEntry(java.util.zip.ZipEntry("fabric.mod.json"))
                        val json = """{"schemaVersion":1,"id":"org_lwjgl_$module","version":"3.4.3","name":"$module","environment":"client"}"""
                        output.write(json.toByteArray(Charsets.UTF_8)); output.closeEntry()
                    }
                }
            } catch (e: Exception) {
                Files.deleteIfExists(dest)
                throw LaunchPlanException("Could not prepare matching Fabric LWJGL module $module: ${e.message}")
            }
            dest.toAbsolutePath()
        }
    }
}
