package pro.cslauncher.core.account

import java.security.KeyPair
import java.security.KeyPairGenerator

/** Process-local signing identity; no shared private key ships with the launcher.
 * Cross-launcher/offline skin signatures may no longer be compatible. */
object CsSkinKey {
    val keys: KeyPair by lazy { KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair() }
}

/** A skin another CS launcher player published (PNG bytes as the backend returned them + their public hashes). */
data class RemoteSkin(val name: String, val skin: ByteArray?, val slim: Boolean, val cape: ByteArray?, val skinHash: String?, val capeHash: String?)

/** Where the local skin server finds other players' skins (the CS Friends backend in the app; fakes in tests). */
interface RemoteSkinSource {
    /** Blocking; null when that player has not published a skin (or the lookup failed). */
    fun byName(name: String): RemoteSkin?
    fun byUuid(uuidNoHyphens: String): RemoteSkin?
    /** Public URL of a published texture hash. */
    fun textureUrl(hash: String): String
    /** Host of [textureUrl] (authlib-injector's texture domain whitelist). */
    val textureDomain: String
}
