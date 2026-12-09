package pro.cslauncher.core.account

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import pro.cslauncher.core.net.HttpTransport
import pro.cslauncher.core.util.*
import java.net.URLEncoder
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID

@Serializable enum class AccountType { MICROSOFT, OFFLINE, ELY_BY,
    /** Any Yggdrasil / authlib-injector server the user added (LittleSkin, Blessing Skin, a self-hosted one…). */
    CUSTOM }

/** Non-secret account metadata. Tokens live only in a [SecretStore] (Android Keystore backed on device). */
@Serializable data class Account(
    val id: String, val type: AccountType, val username: String, val uuid: String,
    val xuid: String? = null, val addedAtMs: Long = System.currentTimeMillis(),
    val accessTokenExpiresAtMs: Long? = null, val needsRelogin: Boolean = false,
    val skinUrl: String? = null,
    /** [AccountType.CUSTOM]: API root of the authentication server (always ends with "/"), and its display name. */
    val authServer: String? = null,
    val authServerName: String? = null,
)

interface SecretStore {
    fun put(key: String, value: String)
    fun get(key: String): String?
    fun remove(key: String)
}

class InMemorySecretStore : SecretStore {
    private val m = java.util.concurrent.ConcurrentHashMap<String, String>()
    override fun put(key: String, value: String) { m[key] = value }
    override fun get(key: String) = m[key]
    override fun remove(key: String) { m.remove(key) }
}

/** Values substituted into launch arguments. [accessToken] is never logged (see Redactor). */
data class LaunchSession(val username: String, val uuid: String, val accessToken: String, val userType: String, val xuid: String, val clientId: String, val isOffline: Boolean) {
    override fun toString() = "LaunchSession(username=$username, uuid=$uuid, userType=$userType, offline=$isOffline)"
}

object OfflineIdentity {
    private val NAME = Regex("^[A-Za-z0-9_]{3,16}$")
    fun validName(n: String) = NAME.matches(n)
    /** Same derivation the vanilla server uses for offline-mode players. */
    fun uuidFor(name: String): UUID = UUID.nameUUIDFromBytes("OfflinePlayer:$name".toByteArray(Charsets.UTF_8))
}

@Serializable data class AccountsFile(val schemaVersion: Int = 1, val activeId: String? = null, val accounts: List<Account> = emptyList())

class AccountRepository(private val file: Path, private val secrets: SecretStore) {
    @Synchronized fun load(): AccountsFile = if (!Files.isRegularFile(file)) AccountsFile() else CsJson.decodeFromString(AccountsFile.serializer(), pro.cslauncher.core.util.FsUtil.readText(file))
    @Synchronized private fun save(a: AccountsFile) = FsUtil.writeAtomic(file, CsJson.encodeToString(AccountsFile.serializer(), a))

    fun addOffline(name: String): Account {
        require(OfflineIdentity.validName(name)) { "Offline names must be 3-16 characters: letters, digits or underscore" }
        val acc = Account("offline-" + name.lowercase(), AccountType.OFFLINE, name, OfflineIdentity.uuidFor(name).toString())
        upsert(acc); return acc
    }

    @Synchronized fun upsert(acc: Account) { val f = load(); save(f.copy(accounts = f.accounts.filterNot { it.id == acc.id } + acc, activeId = f.activeId ?: acc.id)) }
    @Synchronized fun setActive(id: String) { val f = load(); require(f.accounts.any { it.id == id }); save(f.copy(activeId = id)) }

    /** Logout: removes metadata and every stored secret for the account. */
    @Synchronized fun remove(id: String) {
        val f = load()
        save(f.copy(accounts = f.accounts.filterNot { it.id == id }, activeId = if (f.activeId == id) f.accounts.firstOrNull { it.id != id }?.id else f.activeId))
        listOf("mc", "msaRefresh", "elyClient", "yggClient").forEach { secrets.remove("$id.$it") }
    }

    fun storeMicrosoftTokens(id: String, mcAccessToken: String, msaRefreshToken: String) {
        secrets.put("$id.mc", mcAccessToken); secrets.put("$id.msaRefresh", msaRefreshToken)
    }
    fun storeElyTokens(id: String, token: String, client: String) {
        secrets.put("$id.mc", token); secrets.put("$id.elyClient", client)
    }
    fun elyTokens(id: String): Pair<String, String> =
        (secrets.get("$id.mc") ?: throw AuthException("Ely.by session missing; sign in again")) to
        (secrets.get("$id.elyClient") ?: throw AuthException("Ely.by session missing; sign in again"))
    fun refreshToken(id: String) = secrets.get("$id.msaRefresh")
    fun storeYggdrasilTokens(id: String, token: String, client: String) {
        secrets.put("$id.mc", token); secrets.put("$id.yggClient", client)
    }
    fun yggdrasilTokens(id: String): Pair<String, String> =
        (secrets.get("$id.mc") ?: throw AuthException("The server session is missing; sign in again")) to
        (secrets.get("$id.yggClient") ?: throw AuthException("The server session is missing; sign in again"))

    fun session(acc: Account, clientId: String): LaunchSession = when (acc.type) {
        AccountType.OFFLINE -> LaunchSession(acc.username, acc.uuid.replace("-", ""), "0", "legacy", "0", clientId.ifBlank { "0" }, true)
        AccountType.ELY_BY -> LaunchSession(acc.username, acc.uuid.replace("-", ""), elyTokens(acc.id).first, "mojang", "0", "0", false)
        AccountType.CUSTOM -> LaunchSession(acc.username, acc.uuid.replace("-", ""), yggdrasilTokens(acc.id).first, "mojang", "0", "0", false)
        AccountType.MICROSOFT -> {
            val token = secrets.get("${acc.id}.mc") ?: throw AuthException("No stored session for ${acc.username}. Sign in again.")
            if ((acc.accessTokenExpiresAtMs ?: 0) < System.currentTimeMillis() + 60_000) throw AuthException("The Minecraft session for ${acc.username} expired. Refresh required.")
            LaunchSession(acc.username, acc.uuid.replace("-", ""), token, "msa", acc.xuid ?: "0", clientId.ifBlank { "0" }, false)
        }
    }
}

open class AuthException(message: String, cause: Throwable? = null) : Exception(message, cause)

data class MsaTokens(val accessToken: String, val refreshToken: String)
data class MinecraftLogin(val accessToken: String, val expiresInSec: Long, val uuid: String, val name: String, val xuid: String?, val ownsGame: Boolean, val skinUrl: String? = null)

/** What the sign-in web page navigated to when it reached the OAuth redirect address. */
sealed class MsaRedirect {
    data class Code(val code: String) : MsaRedirect()
    /** The user closed or declined the consent page; not an error worth a dialog. */
    object Cancelled : MsaRedirect()
    data class Failed(val message: String) : MsaRedirect()
}

/**
 * Microsoft account sign-in the way the Minecraft launchers on Android do it (the same flow as CSL2): the Microsoft
 * login page (login.live.com) is shown in an in-app web view with the public "Minecraft launcher" client id, the
 * page redirects to `oauth20_desktop.srf?code=…`, and the code is exchanged here:
 *  live.com code -> MSA token (MBI_SSL) -> Xbox Live user token -> XSTS token -> Minecraft services token -> entitlement + profile.
 * The client id is a public identifier (no secret exists for it), so nothing private ships in the APK and no Azure
 * registration is needed. The launcher never sees the password; it is typed into Microsoft's own page.
 */
class MicrosoftAuthenticator(private val http: HttpTransport) {
    companion object {
        const val CLIENT_ID = "00000000402b5328"
        const val REDIRECT_URI = "https://login.live.com/oauth20_desktop.srf"
        const val SCOPE = "service::user.auth.xboxlive.com::MBI_SSL"
        private const val TOKEN_URL = "https://login.live.com/oauth20_token.srf"
        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

        /** The page the web view opens. `prompt=select_account` lets people pick or switch Microsoft accounts. */
        fun authorizeUrl(): String = "https://login.live.com/oauth20_authorize.srf?client_id=$CLIENT_ID&response_type=code" +
            "&scope=${enc(SCOPE)}&redirect_uri=${enc(REDIRECT_URI)}&prompt=select_account"

        /** True for the redirect address the web view must stop at (it must not load it). */
        fun isRedirect(url: String): Boolean = url.startsWith(REDIRECT_URI) || url.startsWith("ms-xal-$CLIENT_ID://")

        /** Reads the result out of the redirect address, or null when [url] is not the redirect. */
        fun parseRedirect(url: String): MsaRedirect? {
            if (!isRedirect(url)) return null
            val query = url.substringAfter('?', "").substringBefore('#') + "&" + url.substringAfter('#', "")
            val params = query.split('&').filter { '=' in it }.associate {
                it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8")
            }
            params["code"]?.takeIf { it.isNotBlank() }?.let { return MsaRedirect.Code(it) }
            val error = params["error"]
            if (error == null || error == "access_denied") return MsaRedirect.Cancelled
            return MsaRedirect.Failed(params["error_description"]?.takeIf { it.isNotBlank() } ?: "Microsoft sign-in failed ($error)")
        }
    }

    private fun form(vararg p: Pair<String, String>) = p.joinToString("&") { "${it.first}=${enc(it.second)}" }

    private fun token(grant: Pair<String, String>, grantType: String): MsaTokens {
        val (code, body) = http.postText(TOKEN_URL, form("client_id" to CLIENT_ID, grant, "grant_type" to grantType,
            "redirect_uri" to REDIRECT_URI, "scope" to SCOPE), "application/x-www-form-urlencoded")
        val o = runCatching { parseJsonObject(body, "Microsoft token response") }.getOrNull()
        if (code != 200 || o == null || o.str("access_token").isNullOrBlank()) {
            val why = o?.str("error_description") ?: o?.str("error") ?: "HTTP $code"
            throw AuthException(if (grantType == "refresh_token") "The Microsoft session expired ($why). Sign in again." else "Microsoft sign-in failed: $why")
        }
        return MsaTokens(o.str("access_token")!!, o.str("refresh_token") ?: grant.second)
    }

    /** Exchanges the code from [parseRedirect]. */
    fun exchangeCode(code: String): MsaTokens { require(code.isNotBlank()); return token("code" to code, "authorization_code") }

    fun refresh(refreshToken: String): MsaTokens = token("refresh_token" to refreshToken, "refresh_token")

    fun loginMinecraft(msaAccessToken: String): MinecraftLogin {
        val json = "application/json"
        val xbl = parseJsonObject(http.postText("https://user.auth.xboxlive.com/user/authenticate",
            """{"Properties":{"AuthMethod":"RPS","SiteName":"user.auth.xboxlive.com","RpsTicket":"$msaAccessToken"},"RelyingParty":"http://auth.xboxlive.com","TokenType":"JWT"}""", json, mapOf("Accept" to json)).also {
            if (it.first != 200) throw AuthException("Xbox Live authentication failed (HTTP ${it.first})") }.second, "XBL")
        val xblToken = xbl.str("Token")!!
        val uhs = xbl.obj("DisplayClaims")?.arr("xui")?.firstOrNull()?.jsonObject?.str("uhs") ?: throw AuthException("Xbox Live response has no user hash")
        val (xc, xb) = http.postText("https://xsts.auth.xboxlive.com/xsts/authorize",
            """{"Properties":{"SandboxId":"RETAIL","UserTokens":["$xblToken"]},"RelyingParty":"rp://api.minecraftservices.com/","TokenType":"JWT"}""", json, mapOf("Accept" to json))
        val xsts = parseJsonObject(xb, "XSTS")
        if (xc != 200) throw AuthException(when (xsts.long("XErr")) {
            2148916233 -> "This Microsoft account has no Xbox profile. Create one at xbox.com first."
            2148916235 -> "Xbox Live is not available in your country/region."
            2148916238 -> "Child account: an adult must add this account to a Microsoft family."
            else -> "XSTS authorization failed (HTTP $xc)"
        })
        val xstsToken = xsts.str("Token")!!
        val xuid = xsts.obj("DisplayClaims")?.arr("xui")?.firstOrNull()?.jsonObject?.str("xid")
        val (mc, mb) = http.postText("https://api.minecraftservices.com/authentication/login_with_xbox", """{"identityToken":"XBL3.0 x=$uhs;$xstsToken"}""", json)
        if (mc != 200) throw AuthException("Minecraft services rejected the login (HTTP $mc).")
        val mco = parseJsonObject(mb, "Minecraft login")
        val token = mco.str("access_token")!!
        val bearer = mapOf("Authorization" to "Bearer $token")
        val ent = runCatching { parseJsonObject(http.getText("https://api.minecraftservices.com/entitlements/mcstore", bearer), "entitlements") }.getOrNull()
        val owns = ent?.arr("items")?.isNotEmpty() == true
        val profile = runCatching { parseJsonObject(http.getText("https://api.minecraftservices.com/minecraft/profile", bearer), "profile") }
            .getOrElse { throw AuthException(if (!owns) "This account does not own Minecraft: Java Edition." else "Could not read the Minecraft profile. Has a username been chosen?") }
        val rawId = profile.str("id")!!
        val uuid = UUID(java.lang.Long.parseUnsignedLong(rawId.substring(0, 16), 16), java.lang.Long.parseUnsignedLong(rawId.substring(16), 16)).toString()
        return MinecraftLogin(token, mco.long("expires_in") ?: 86400, uuid, profile.str("name")!!, xuid, owns, profile.arr("skins")?.firstOrNull()?.jsonObject?.str("url"))
    }
}
