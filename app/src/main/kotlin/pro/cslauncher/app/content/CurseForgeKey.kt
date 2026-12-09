package pro.cslauncher.app.content

import pro.cslauncher.app.BuildConfig
import pro.cslauncher.app.Services

/** The CurseForge API key to use: the player's own key (Settings › Network) if saved, otherwise the built-in key. */
object CurseForgeKey {
    const val SECRET = "curseforge.apiKey"
    fun own(): String? = Services.secrets.get(SECRET)?.trim()?.takeIf { it.isNotEmpty() }
    fun effective(): String? = own() ?: BuildConfig.CURSEFORGE_KEY.takeIf { it.isNotBlank() }
    val hasBuiltIn: Boolean get() = BuildConfig.CURSEFORGE_KEY.isNotBlank()
}
