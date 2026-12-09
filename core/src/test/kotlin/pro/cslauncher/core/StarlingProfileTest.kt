package pro.cslauncher.core

import pro.cslauncher.core.engine.CsEngineSpec
import pro.cslauncher.core.engine.StarlingProfileSpec
import pro.cslauncher.core.install.LauncherDirs
import pro.cslauncher.core.profile.GameDirMode
import pro.cslauncher.core.profile.LoaderSpec
import pro.cslauncher.core.profile.LoaderType
import pro.cslauncher.core.profile.Profile
import pro.cslauncher.core.profile.ProfileStore
import pro.cslauncher.core.profile.ProfileValidator
import java.nio.file.Files
import kotlin.test.*

class StarlingProfileTest {
    @Test fun distinctEnginesHaveIndependentPersistentWorldsAndMods() {
        val dirs = LauncherDirs(tempDir()); dirs.createBase()
        val store = ProfileStore(dirs.config.resolve("profiles.json"), dirs)
        val old = Profile(name = "Survival", versionId = CsEngineSpec.VERSION_ID, engine = CsEngineSpec.ENGINE_ID)
        val starling = StarlingProfileSpec.newProfile("Survival", "default-touch")
        store.upsert(old); store.upsert(starling)
        val saved = store.load().profiles
        val cs = saved.first { it.id == old.id }
        val sp = saved.first { it.id == starling.id }
        assertTrue(cs.isCsEngine); assertFalse(cs.isStarlingEngine)
        assertTrue(sp.isStarlingEngine); assertFalse(sp.isCsEngine); assertTrue(sp.isNativeEngine)
        assertEquals("pending", sp.installationState)
        val csHome = cs.gameDir(dirs); val starlingHome = sp.gameDir(dirs)
        assertNotEquals(csHome, starlingHome)
        Files.createDirectories(csHome.resolve("saves/world"))
        Files.writeString(csHome.resolve("saves/world/level.dat"), "original world")
        StarlingProfileSpec.prepareGameHome(starlingHome)
        Files.createDirectories(starlingHome.resolve("saves/world"))
        Files.writeString(starlingHome.resolve("saves/world/level.dat"), "starling world")
        Files.writeString(starlingHome.resolve("sunrise-mods/example.smod"), "test")
        assertFalse(Files.exists(csHome.resolve("sunrise-mods/example.smod")))
        assertEquals("original world", Files.readString(csHome.resolve("saves/world/level.dat")))
        val copy = store.duplicate(sp.id, "Starling copy")
        assertNotEquals(starlingHome, copy.gameDir(dirs))
        store.delete(sp.id, deleteGameDir = false)
        assertTrue(Files.exists(starlingHome.resolve("saves/world/level.dat")))
        assertTrue(Files.exists(csHome.resolve("saves/world/level.dat")))
        val copyHome = copy.gameDir(dirs)
        StarlingProfileSpec.prepareGameHome(copyHome)
        Files.writeString(copyHome.resolve("sunrise-mods/other.smod"), "copy")
        store.delete(copy.id, deleteGameDir = true)
        assertFalse(Files.exists(copyHome))
        assertTrue(Files.exists(starlingHome.resolve("saves/world/level.dat")))
        assertTrue(Files.exists(csHome.resolve("saves/world/level.dat")))
    }

    @Test fun starlingRejectsSharedStorageAndJavaLoaders() {
        val p = StarlingProfileSpec.newProfile("Preview", "default-touch")
        assertTrue(ProfileValidator.validate(p).isEmpty())
        assertTrue(ProfileValidator.validate(p.copy(gameDirMode = GameDirMode.SHARED)).any { it.field == "gameDirMode" })
        assertTrue(ProfileValidator.validate(p.copy(gameDirMode = GameDirMode.CUSTOM, customGameDir = "/tmp/x")).any { it.field == "gameDirMode" })
        assertTrue(ProfileValidator.validate(p.copy(loader = LoaderSpec(LoaderType.FABRIC, "x"))).any { it.field == "loader" })
        assertTrue(ProfileValidator.validate(p.copy(launchVersionId = "fabric-loader")).any { it.field == "loader" })
        assertTrue(ProfileValidator.validate(p.copy(versionId = CsEngineSpec.VERSION_ID)).any { it.field == "versionId" })
    }
}
