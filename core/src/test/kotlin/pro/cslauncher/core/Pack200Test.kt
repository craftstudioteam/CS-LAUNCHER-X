package pro.cslauncher.core

import pro.cslauncher.core.install.LauncherDirs
import pro.cslauncher.core.platform.PlatformInfo
import pro.cslauncher.core.runtime.Pack200
import pro.cslauncher.core.runtime.RuntimeManager
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.*

/**
 * Pack200 expansion of imported Java 8 runtimes. The real `unpack200` is an Android binary, so the plumbing is
 * tested with a stand-in executable that behaves like it (`-r in.pack out.jar`, removes the pack file).
 */
class Pack200Test {
    private fun fakeTool(dir: Path, body: String): Path {
        Files.createDirectories(dir)
        val tool = dir.resolve(Pack200.TOOL)
        Files.write(tool, ("#!/bin/sh\n" + body).toByteArray())
        Files.setPosixFilePermissions(tool, PosixFilePermissions.fromString("rwxr-xr-x"))
        return tool
    }

    private fun runtime(home: Path): Path {
        Files.createDirectories(home.resolve("lib"))
        Files.write(home.resolve("release"), "JAVA_VERSION=\"1.8.0_392\"\nOS_ARCH=\"aarch64\"\n".toByteArray())
        Files.write(home.resolve("lib/rt.jar.pack"), ByteArray(64) { it.toByte() })
        Files.write(home.resolve("lib/charsets.jar.pack"), ByteArray(16))
        Files.write(home.resolve("lib/jsse.jar"), ByteArray(8))
        return home
    }

    @Test fun findsOnlyPackFiles() {
        val home = runtime(tempDir())
        assertEquals(listOf("charsets.jar.pack", "rt.jar.pack"), Pack200.packs(home).map { it.fileName.toString() })
        assertTrue(Pack200.packs(home.resolve("lib/server")).isEmpty(), "a directory that does not exist has no packs")
    }

    @Test fun noPackFilesIsANoOp() {
        val home = tempDir(); Files.createDirectories(home)
        val r = Pack200.unpack(home, null)
        assertEquals(0, r.unpacked); assertTrue(r.ok)
    }

    @Test fun missingToolIsReportedNotFatal() {
        val home = runtime(tempDir())
        val r = Pack200.unpack(home, tempDir())
        assertEquals(0, r.unpacked); assertFalse(r.ok)
        assertTrue(Files.exists(home.resolve("lib/rt.jar.pack")), "the pack file must survive a failed expansion")
    }

    @Test fun expandsPacksAndRemovesThem() {
        val home = runtime(tempDir())
        val libDir = tempDir()
        fakeTool(libDir, "cp \"$2\" \"$3\"\nrm -f \"$2\"\n")
        val r = Pack200.unpack(home, libDir)
        assertTrue(r.ok, r.problems.joinToString())
        assertEquals(2, r.unpacked)
        assertTrue(Files.exists(home.resolve("lib/rt.jar"))); assertTrue(Files.exists(home.resolve("lib/charsets.jar")))
        assertFalse(Files.exists(home.resolve("lib/rt.jar.pack")))
        assertEquals(64L, Files.size(home.resolve("lib/rt.jar")))
    }

    @Test fun failingToolKeepsThePackFile() {
        val home = runtime(tempDir())
        val libDir = tempDir()
        fakeTool(libDir, "echo broken >&2\nexit 3\n")
        val r = Pack200.unpack(home, libDir)
        assertEquals(0, r.unpacked); assertEquals(2, r.problems.size)
        assertTrue(Files.exists(home.resolve("lib/rt.jar.pack")))
    }

    @Test fun alreadyExpandedJarIsNotRedone() {
        val home = runtime(tempDir())
        Files.write(home.resolve("lib/rt.jar"), ByteArray(128))
        val libDir = tempDir()
        fakeTool(libDir, "exit 9\n")   // must never run: the jar is already there
        val r = Pack200.unpack(home, libDir)
        assertEquals(1, r.unpacked); assertEquals(1, r.problems.size)   // rt.jar was already there; charsets still fails
        assertEquals(128L, Files.size(home.resolve("lib/rt.jar")))
        assertFalse(Files.exists(home.resolve("lib/rt.jar.pack")))
    }

    @Test fun freetypeVersionedLibraryGetsAnAlias() {
        val home = tempDir()
        val lib = home.resolve("lib/aarch64"); Files.createDirectories(lib)
        Files.write(lib.resolve("libfreetype.so.6"), ByteArray(40))
        assertEquals(1, pro.cslauncher.core.runtime.RuntimeImage.freetypeAliases(home))
        assertTrue(Files.exists(lib.resolve("libfreetype.so")))
        assertTrue(Files.exists(lib.resolve("libfreetype.so.6")), "the versioned original must stay")
        assertEquals(40L, Files.size(lib.resolve("libfreetype.so")))
        assertEquals(0, pro.cslauncher.core.runtime.RuntimeImage.freetypeAliases(home), "an existing alias is left alone")
    }

    @Test fun runtimeInstallExpandsPacks() {
        val dirs = LauncherDirs(tempDir()); dirs.createBase()
        val zip = tempDir().resolve("jre8.zip")
        Files.write(zip, zipBytes(mapOf(
            "jre8/release" to "JAVA_VERSION=\"1.8.0_392\"\nOS_ARCH=\"aarch64\"\n".toByteArray(),
            "jre8/lib/aarch64/server/libjvm.so" to ByteArray(8),
            "jre8/lib/rt.jar.pack" to ByteArray(32),
        )))
        val libDir = tempDir()
        fakeTool(libDir, "cp \"$2\" \"$3\"\nrm -f \"$2\"\n")
        val r = RuntimeManager(dirs, PlatformInfo.android("arm64-v8a", "14"))
            .install(zip, "jre8", null, "test", androidBuild = true, nativeLibraryDir = libDir)
        assertEquals(8, r.major)
        assertTrue(Files.exists(r.home.resolve("lib/rt.jar")))
        assertFalse(Files.exists(r.home.resolve("lib/rt.jar.pack")))
    }
}
