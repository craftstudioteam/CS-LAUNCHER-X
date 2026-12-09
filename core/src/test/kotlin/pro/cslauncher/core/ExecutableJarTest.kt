package pro.cslauncher.core

import kotlin.test.*
import pro.cslauncher.core.content.ExecutableJar
import java.nio.file.Files
import java.util.jar.Attributes
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.jar.Manifest

class ExecutableJarTest {
    private fun jar(main: String? = "example.Main", external: Boolean = false, classMajor: Int = 61) = Files.createTempFile("exec-test", ".jar").also { p ->
        val mf = Manifest(); mf.mainAttributes[Attributes.Name.MANIFEST_VERSION] = "1.0"
        if (main != null) mf.mainAttributes[Attributes.Name.MAIN_CLASS] = main
        if (external) mf.mainAttributes[Attributes.Name.CLASS_PATH] = "other.jar"
        JarOutputStream(Files.newOutputStream(p), mf).use { j ->
            j.putNextEntry(JarEntry("example/Main.class")); j.write(byteArrayOf(0xca.toByte(), 0xfe.toByte(), 0xba.toByte(), 0xbe.toByte(), 0, 0, 0, classMajor.toByte())); j.closeEntry()
        }
    }
    @Test fun inspectsVersionAndEntry() {
        assertEquals(ExecutableJar.Info("example.Main", 17), ExecutableJar.inspect(jar()))
        assertEquals(8, ExecutableJar.inspect(jar(classMajor = 52)).minimumJava)
        assertFails { ExecutableJar.inspect(jar(main = null)) }
        assertFails { ExecutableJar.inspect(jar(main = "wrong.Class")) }
        assertFails { ExecutableJar.inspect(jar(external = true)) }
    }
    @Test fun argumentsAreNotAShell() {
        assertEquals(listOf("--install", "a b", "", "x y", "$(whoami)"), ExecutableJar.parseArgs("--install 'a b' \"\" x\\ y \$(whoami)"))
        assertFails { ExecutableJar.parseArgs("'unfinished") }
        assertFails { ExecutableJar.parseArgs("escape\\") }
    }
}
