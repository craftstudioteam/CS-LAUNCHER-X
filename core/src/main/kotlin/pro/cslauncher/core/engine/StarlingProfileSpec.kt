package pro.cslauncher.core.engine

import pro.cslauncher.core.profile.GameDirMode
import pro.cslauncher.core.profile.Profile
import java.nio.file.Files
import java.nio.file.Path

/** Identity and per-instance storage for the Sunrise-based engine under development.
 * Creating a profile does not install or enable an engine; Play remains blocked until its host bridge is ready.
 */
object StarlingProfileSpec {
    const val ENGINE_ID = "starling-preview"
    const val MINECRAFT_VERSION = "26.3"
    const val VERSION_ID = "starling-preview-$MINECRAFT_VERSION"
    const val DISPLAY_NAME = "Starling Preview"
    const val ICON_KEY = CsEngineSpec.ICON_KEY
    val GAME_HOME_DIRS = listOf("saves", "resourcepacks", "shaderpacks", "sunrise-mods", "sunrise-native-mods", "logs", "screenshots")

    fun newProfile(name: String, controlLayoutId: String, icon: String? = null): Profile = Profile(
        name = name.trim().ifBlank { DISPLAY_NAME }, versionId = VERSION_ID, engine = ENGINE_ID,
        iconKey = icon ?: ICON_KEY, gameDirMode = GameDirMode.ISOLATED,
        controlLayoutId = controlLayoutId, installationState = "pending",
    )

    /** Creates only this profile's directories; it never moves or deletes another engine's files. */
    fun prepareGameHome(gameHome: Path) {
        GAME_HOME_DIRS.forEach { Files.createDirectories(gameHome.resolve(it)) }
    }
}
