package pro.cslauncher.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import pro.cslauncher.app.ui.screens.GRASS_CHOSEN
import pro.cslauncher.app.ui.screens.profileIcon
import pro.cslauncher.app.ui.screens.storedIconKey
import pro.cslauncher.core.profile.LoaderSpec
import pro.cslauncher.core.profile.LoaderType
import pro.cslauncher.core.profile.Profile

class ProfileIconTest {
    private val fabric = Profile(name = "F", versionId = "1.21.1", loader = LoaderSpec(LoaderType.FABRIC, "0.16.0"))

    @Test fun oldDefaultGrassStillMeansTheLoaderLogo() {
        assertEquals("fabric", profileIcon(fabric))                         // iconKey "grass" = automatic
        assertEquals("grass", profileIcon(Profile(name = "V", versionId = "1.21.1")))
    }

    @Test fun explicitlyPickedSymbolsAreShown() {
        assertEquals(GRASS_CHOSEN, storedIconKey("grass"))
        assertEquals("grass", profileIcon(fabric.copy(iconKey = storedIconKey("grass"))))
        assertEquals("chest", profileIcon(fabric.copy(iconKey = storedIconKey("chest"))))
        assertEquals("forge", profileIcon(fabric.copy(iconKey = "forge")))
        assertEquals("modpack", profileIcon(fabric.copy(iconKey = "modpack")))
    }

    @Test fun optiFineProfilesShowTheirLogoOnlyAutomatically() {
        val of = Profile(name = "O", versionId = "1.21.1", launchVersionId = "1.21.1-OptiFine_HD_U_J1")
        assertEquals("optifine", profileIcon(of))
        assertEquals("bolt", profileIcon(of.copy(iconKey = "bolt")))
        assertEquals("grass", profileIcon(of.copy(iconKey = GRASS_CHOSEN)))
    }
}
