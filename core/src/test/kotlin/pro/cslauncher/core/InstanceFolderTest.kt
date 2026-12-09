package pro.cslauncher.core

import pro.cslauncher.core.install.LauncherDirs
import pro.cslauncher.core.profile.*
import java.nio.file.Files
import kotlin.io.path.exists
import kotlin.test.*

/** Isolated instances live in a folder named after the instance, not after its long id. */
class InstanceFolderTest {
    private fun store(): Pair<ProfileStore, LauncherDirs> {
        val dirs = LauncherDirs(tempDir("mc")).also { it.createBase() }
        return ProfileStore(dirs.config.resolve("profiles.json"), dirs) to dirs
    }

    @Test fun sanitize() {
        assertEquals("Survival 1.21", InstanceFolders.sanitize("Survival 1.21"))
        assertEquals("My_ World_", InstanceFolders.sanitize("My: World?"))
        assertEquals("Instance", InstanceFolders.sanitize(" ... "))
        assertEquals("CON_", InstanceFolders.sanitize("CON"))
        assertEquals("दुनिया", InstanceFolders.sanitize("दुनिया"))
        assertTrue(InstanceFolders.fits("Survival (2)", "Survival")); assertFalse(InstanceFolders.fits("Creative", "Survival"))
    }

    @Test fun newInstancesGetTheirNameAndDuplicatesAreNumbered() {
        val (s, dirs) = store()
        s.upsert(Profile(name = "Survival", versionId = "1.21"))
        s.upsert(Profile(name = "survival", versionId = "1.20.1"))
        val ps = s.load().profiles
        assertEquals(listOf("Survival", "survival (2)"), ps.map { it.folder })
        assertEquals(dirs.instances.resolve("Survival"), ps[0].gameDir(dirs))
    }

    @Test fun existingIdFolderIsRenamedWithItsContentAndRenamesFollow() {
        val (s, dirs) = store()
        val p = Profile(name = "Modded", versionId = "1.21")
        val old = dirs.instances.resolve(p.id); Files.createDirectories(old.resolve("saves/World")); Files.writeString(old.resolve("saves/World/level.dat"), "data")
        // A profile from before folders existed, then the launcher starts.
        s.save(ProfilesFile(profiles = listOf(p)))
        assertEquals(1, s.nameFolders())
        assertEquals("data", Files.readString(dirs.instances.resolve("Modded/saves/World/level.dat")))
        assertFalse(old.exists())
        // An older copy saved later must not move the folder again.
        s.upsert(p.copy(lastPlayedAtMs = 5))
        assertEquals("Modded", s.load().profiles.single().folder)
        // Renaming the instance renames its folder.
        s.upsert(s.load().profiles.single().copy(name = "Modded 2"))
        assertTrue(dirs.instances.resolve("Modded 2/saves/World/level.dat").exists())
        assertEquals("Modded 2", s.load().profiles.single().folder)
        // Code still holding the very first copy (no folder yet) finds the renamed folder.
        assertEquals(dirs.instances.resolve("Modded 2"), p.gameDir(dirs))
    }

    @Test fun neverRenamedWhileAGameMayUseTheFolder() {
        val (s, dirs) = store()
        val p = Profile(name = "Busy", versionId = "1.21")
        Files.createDirectories(dirs.instances.resolve(p.id))
        s.save(ProfilesFile(profiles = listOf(p)))
        s.canRenameFolders = { false }
        assertEquals(0, s.nameFolders())
        assertNull(s.load().profiles.single().folder)
        assertEquals(dirs.instances.resolve(p.id), s.load().profiles.single().gameDir(dirs))
        s.canRenameFolders = { true }
        assertEquals(1, s.nameFolders()); assertTrue(dirs.instances.resolve("Busy").exists())
    }

    @Test fun aForeignFolderWithTheSameNameIsNeverTaken() {
        val (s, dirs) = store()
        Files.createDirectories(dirs.instances.resolve("Pack")); Files.writeString(dirs.instances.resolve("Pack/mine.txt"), "x")
        s.upsert(Profile(name = "Pack", versionId = "1.21"))
        assertEquals("Pack (2)", s.load().profiles.single().folder)
        assertEquals("x", Files.readString(dirs.instances.resolve("Pack/mine.txt")))
    }
}
