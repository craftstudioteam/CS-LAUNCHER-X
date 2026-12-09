package pro.cslauncher.core.account

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import pro.cslauncher.core.net.HttpTransport
import pro.cslauncher.core.util.CsJson
import pro.cslauncher.core.util.FsUtil
import java.io.IOException
import java.math.BigInteger
import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.RSAPrivateCrtKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64

/** PNG checks for Minecraft skins and capes (header only: no image decoding needed). */
object SkinImages {
    const val MAX_BYTES = 1024 * 1024
    private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    /** Width and height from the IHDR chunk, or null when this is not a PNG. */
    fun pngSize(b: ByteArray): Pair<Int, Int>? {
        if (b.size < 24 || !b.copyOfRange(0, 8).contentEquals(SIGNATURE)) return null
        if (String(b, 12, 4, Charsets.US_ASCII) != "IHDR") return null
        fun int(o: Int) = ((b[o].toInt() and 0xFF) shl 24) or ((b[o + 1].toInt() and 0xFF) shl 16) or ((b[o + 2].toInt() and 0xFF) shl 8) or (b[o + 3].toInt() and 0xFF)
        return int(16) to int(20)
    }

    /** Null when the bytes are a usable skin; otherwise a message for the user. The game itself discards other sizes. */
    fun skinProblem(b: ByteArray): String? {
        if (b.size > MAX_BYTES) return "The skin file is too large"
        val (w, h) = pngSize(b) ?: return "Skins must be PNG images"
        return if (w == 64 && (h == 64 || h == 32)) null else "Skins must be 64×64 or 64×32 pixels (this one is ${w}×$h)"
    }

    fun capeProblem(b: ByteArray): String? {
        if (b.size > MAX_BYTES) return "The cape file is too large"
        val (w, h) = pngSize(b) ?: return "Capes must be PNG images"
        val ok = (w == 22 && h == 17) || (w % 64 == 0 && w in 64..1024 && h * 2 == w) || (w % 46 == 0 && h * 46 == w * 22 && w <= 1012)
        return if (ok) null else "Capes must be 64×32 (or a larger 2:1 size such as 128×64); this one is ${w}×$h"
    }

    fun sha256Hex(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}

@Serializable data class OfflineSkinMeta(
    val slim: Boolean = false,
    /** "file" or "premium:<name>". */
    val skinSource: String? = null,
    val capeSource: String? = null,
    val capeHidden: Boolean = false,
    val updatedAtMs: Long = System.currentTimeMillis(),
)

/** Skin and cape files of offline accounts: `<root>/<accountId>/{skin.png,cape.png,skin.json}`. */
class OfflineSkinStore(private val root: Path) {
    companion object { const val DEFAULT_SLIM = true }
    private fun dir(accountId: String): Path {
        require(Regex("^[A-Za-z0-9_.-]{1,64}$").matches(accountId) && accountId != "." && accountId != "..") { "Bad account id" }
        return root.resolve(accountId)
    }
    fun skinFile(accountId: String): Path? = dir(accountId).resolve("skin.png").takeIf { Files.isRegularFile(it) }
    fun capeFile(accountId: String): Path? = dir(accountId).resolve("cape.png").takeIf { Files.isRegularFile(it) }
    /** Custom files always win. Defaults are materialized for native and local-server consumers. */
    fun effectiveSkinFile(accountId: String): Path = skinFile(accountId) ?: bundled("csx-default-skin.png")
    fun effectiveCapeFile(accountId: String): Path? = when {
        meta(accountId).capeHidden -> null
        capeFile(accountId) != null -> capeFile(accountId)
        skinFile(accountId) == null || meta(accountId).capeSource == "csx-default" -> bundled("csx-default-cape.png")
        else -> null
    }
    fun effectiveSlim(accountId: String): Boolean = if (skinFile(accountId) == null) DEFAULT_SLIM else meta(accountId).slim

    @Synchronized private fun bundled(name: String): Path {
        val revision = if (name == "csx-default-skin.png") "v3" else "v1"
        val path = root.resolve(".csx-defaults-$revision").resolve(name)
        if (!Files.isRegularFile(path)) {
            val bytes = checkNotNull(OfflineSkinStore::class.java.getResourceAsStream("/skins/$name")) { "Missing bundled texture: $name" }.use { it.readBytes() }
            Files.createDirectories(path.parent)
            FsUtil.writeAtomic(path, bytes)
        }
        return path
    }
    @Synchronized fun useDefaultCape(accountId: String) {
        Files.deleteIfExists(dir(accountId).resolve("cape.png"))
        writeMeta(accountId, meta(accountId).copy(capeSource = "csx-default", capeHidden = false))
    }
    fun meta(accountId: String): OfflineSkinMeta = dir(accountId).resolve("skin.json").let { f ->
        if (!Files.isRegularFile(f)) OfflineSkinMeta() else runCatching { CsJson.decodeFromString(OfflineSkinMeta.serializer(), FsUtil.readText(f)) }.getOrDefault(OfflineSkinMeta())
    }
    fun hasAny(accountId: String) = skinFile(accountId) != null || capeFile(accountId) != null

    @Synchronized fun setSkin(accountId: String, png: ByteArray, slim: Boolean, source: String) {
        SkinImages.skinProblem(png)?.let { throw IllegalArgumentException(it) }
        val d = dir(accountId); Files.createDirectories(d)
        FsUtil.writeAtomic(d.resolve("skin.png"), png)
        writeMeta(accountId, meta(accountId).copy(slim = slim, skinSource = source, updatedAtMs = System.currentTimeMillis()))
    }
    @Synchronized fun setCape(accountId: String, png: ByteArray, source: String) {
        SkinImages.capeProblem(png)?.let { throw IllegalArgumentException(it) }
        val d = dir(accountId); Files.createDirectories(d)
        FsUtil.writeAtomic(d.resolve("cape.png"), png)
        writeMeta(accountId, meta(accountId).copy(capeSource = source, capeHidden = false, updatedAtMs = System.currentTimeMillis()))
    }
    @Synchronized fun setSlim(accountId: String, slim: Boolean) { if (skinFile(accountId) != null) writeMeta(accountId, meta(accountId).copy(slim = slim)) }
    @Synchronized fun clearSkin(accountId: String) { Files.deleteIfExists(dir(accountId).resolve("skin.png")); writeMeta(accountId, meta(accountId).copy(skinSource = null, slim = false)) }
    @Synchronized fun clearCape(accountId: String) { Files.deleteIfExists(dir(accountId).resolve("cape.png")); writeMeta(accountId, meta(accountId).copy(capeSource = null, capeHidden = true)) }
    /** Removes everything of one account (used when the account itself is removed). */
    @Synchronized fun clearAll(accountId: String) { val d = dir(accountId); if (Files.isDirectory(d)) FsUtil.deleteTreeWithin(root, d) }

    private fun writeMeta(accountId: String, m: OfflineSkinMeta) {
        val d = dir(accountId); Files.createDirectories(d)
        FsUtil.writeAtomic(d.resolve("skin.json"), CsJson.encodeToString(OfflineSkinMeta.serializer(), m))
    }
}

/**
 * Looks up a premium (Mojang/Microsoft) player's public skin and cape by name, using the public profile APIs:
 * name → id via `api.mojang.com/users/profiles/minecraft/<name>` (falling back to
 * `api.minecraftservices.com/minecraft/profile/lookup/name/<name>`), then the textures property from
 * `sessionserver.mojang.com/session/minecraft/profile/<id>`. Textures are only downloaded from textures.minecraft.net.
 */
class PremiumSkinLookup(private val http: HttpTransport) {
    data class PremiumProfile(val id: String, val name: String, val skinUrl: String?, val slim: Boolean, val capeUrl: String?)
    data class Textures(val profile: PremiumProfile, val skin: ByteArray?, val cape: ByteArray?)

    /** Null when no premium account has this name. Throws [IOException] when the services cannot be reached. */
    fun lookup(name: String): PremiumProfile? {
        if (!OfflineIdentity.validName(name)) return null
        val idName = idFor(name) ?: return null
        val (code, body) = get("https://sessionserver.mojang.com/session/minecraft/profile/${idName.first}")
        if (code == 204 || code == 404) return null
        if (code !in 200..299) throw IOException("Profile service answered $code")
        val root = Json.parseToJsonElement(body).jsonObject
        return parseProfile(root)
    }

    /** Downloads the skin and cape of [p]; each is null when absent or invalid. */
    fun download(p: PremiumProfile): Textures {
        val skin = p.skinUrl?.let { fetchTexture(it) }?.takeIf { SkinImages.skinProblem(it) == null }
        val cape = p.capeUrl?.let { fetchTexture(it) }?.takeIf { SkinImages.capeProblem(it) == null }
        return Textures(p, skin, cape)
    }

    private fun idFor(name: String): Pair<String, String>? {
        val primary = runCatching { get("https://api.mojang.com/users/profiles/minecraft/$name") }
        val (code, body) = primary.getOrNull()?.takeIf { it.first in 200..299 || it.first == 204 || it.first == 404 }
            ?: get("https://api.minecraftservices.com/minecraft/profile/lookup/name/$name")
        if (code == 204 || code == 404) return null
        if (code !in 200..299) throw IOException("Name lookup answered $code")
        val o = Json.parseToJsonElement(body).jsonObject
        val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return null
        if (!Regex("^[0-9a-fA-F]{32}$").matches(id)) return null
        return id.lowercase() to (o["name"]?.jsonPrimitive?.contentOrNull ?: name)
    }

    private fun get(url: String): Pair<Int, String> = http.open(url, mapOf("Accept" to "application/json")).use { r ->
        r.code to r.body.readBytes().decodeToString()
    }

    private fun fetchTexture(url: String): ByteArray? {
        val u = runCatching { URI(url) }.getOrNull() ?: return null
        if (u.host != "textures.minecraft.net") return null
        val secure = "https://textures.minecraft.net" + u.rawPath
        return http.open(secure).use { r -> if (r.code in 200..299) r.body.readNBytesCompat(SkinImages.MAX_BYTES + 1).takeIf { it.size <= SkinImages.MAX_BYTES } else null }
    }

    companion object {
        /** Parses a session-server profile (`{"id","name","properties":[{"name":"textures","value":base64}]}`). */
        fun parseProfile(root: JsonObject): PremiumProfile? {
            val id = root["id"]?.jsonPrimitive?.contentOrNull ?: return null
            val name = root["name"]?.jsonPrimitive?.contentOrNull ?: return null
            val value = root["properties"]?.jsonArray?.firstOrNull { it.jsonObject["name"]?.jsonPrimitive?.contentOrNull == "textures" }
                ?.jsonObject?.get("value")?.jsonPrimitive?.contentOrNull
            if (value == null) return PremiumProfile(id, name, null, false, null)
            val tex = runCatching { Json.parseToJsonElement(String(Base64.getDecoder().decode(value), Charsets.UTF_8)).jsonObject["textures"]?.jsonObject }.getOrNull()
            val skin = tex?.get("SKIN")?.jsonObject
            val slim = skin?.get("metadata")?.jsonObject?.get("model")?.jsonPrimitive?.contentOrNull == "slim"
            return PremiumProfile(id, name, skin?.get("url")?.jsonPrimitive?.contentOrNull, slim, tex?.get("CAPE")?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull)
        }
    }
}

private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(16 * 1024); var total = 0
    while (total < limit) { val n = read(buf, 0, minOf(buf.size, limit - total)); if (n < 0) break; out.write(buf, 0, n); total += n }
    return out.toByteArray()
}

/** A per-install RSA key (the local skin server signs with [CsSkinKey] since 1.2.0; kept for tools and tests). */
object SkinSigningKey {
    fun loadOrCreate(file: Path): KeyPair {
        if (Files.isRegularFile(file)) runCatching { return fromPkcs8(Files.readAllBytes(file)) }
        val kp = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        Files.createDirectories(file.parent)
        FsUtil.writeAtomic(file, kp.private.encoded)
        return kp
    }
    fun fromPkcs8(der: ByteArray): KeyPair {
        val kf = KeyFactory.getInstance("RSA")
        val priv = kf.generatePrivate(PKCS8EncodedKeySpec(der)) as RSAPrivateCrtKey
        val pub = kf.generatePublic(RSAPublicKeySpec(priv.modulus, priv.publicExponent ?: BigInteger.valueOf(65537)))
        return KeyPair(pub, priv)
    }
    fun publicPem(kp: KeyPair): String =
        "-----BEGIN PUBLIC KEY-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(kp.public.encoded) + "\n-----END PUBLIC KEY-----\n"
}

/** What the game process needs to run the local skin server; written next to the launch plan. */
@Serializable data class LocalSkinLaunch(
    val name: String, val uuid: String,
    val skinPath: String? = null, val slim: Boolean = false, val capePath: String? = null,
    /** Unused since 1.2.0 (textures are signed with the shared [CsSkinKey]); kept so older files still parse. */
    val keyPath: String = "",
    /** Resolve other players' CS skins through the CS Friends backend (guests in a hosted world, friends on servers). */
    val remoteSkins: Boolean = true,
    /** SHA-256 of the skin / cape published with the CS account before this launch (public texture URLs), or null. */
    val publishedSkinHash: String? = null,
    val publishedCapeHash: String? = null,
) {
    companion object {
        const val FILE = "local-skins.json"
        /** Replaced in the JVM arguments by the server's real address once it is listening. */
        const val ADDRESS_PLACEHOLDER = "@@CS_SKIN_SERVER@@"
        /** authlib-injector arguments for an offline account with a local skin server. */
        fun jvmArgs(agentJar: Path): List<String> = listOf(
            "-javaagent:$agentJar=$ADDRESS_PLACEHOLDER",
            "-Dauthlibinjector.noShowServerName",
        )
    }
}
