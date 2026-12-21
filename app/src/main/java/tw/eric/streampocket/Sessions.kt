package tw.eric.streampocket

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import android.webkit.CookieManager
import android.webkit.WebStorage
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** [allowed] is stored and given to the engine; [browserOnly] is never stored, only removed from the WebView on logout. */
enum class LoginSite(val title: String, val domain: String, val loginUrl: String, val required: Set<String>, val allowed: Set<String>,
    val browserOnly: Set<String> = emptySet()) {
    FACEBOOK("Facebook", "facebook.com", "https://www.facebook.com/login/", setOf("c_user", "xs"),
        setOf("c_user", "xs", "datr", "sb", "fr", "wd", "locale", "presence")),
    INSTAGRAM("Instagram", "instagram.com", "https://www.instagram.com/accounts/login/", setOf("sessionid", "ds_user_id"),
        setOf("sessionid", "ds_user_id", "csrftoken", "mid", "ig_did", "ig_nrcb", "rur", "wd", "dpr")),
    // bili_jct authorizes account changes and is not needed for playback, so it is deliberately not stored.
    BILIBILI("Bilibili", "bilibili.com", "https://passport.bilibili.com/h5-app/passport/login", setOf("SESSDATA", "DedeUserID"),
        setOf("SESSDATA", "DedeUserID", "DedeUserID__ckMd5"), setOf("bili_jct", "sid"));
    fun permits(url: String): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme == "https" && uri.rawUserInfo == null && (uri.port == -1 || uri.port == 443) &&
            (uri.host == domain || uri.host.endsWith(".$domain"))
    }.getOrDefault(false)
    companion object {
        fun forUrl(url: String): LoginSite? = entries.firstOrNull { Links.platform(url) == it.title }
    }
}

internal fun sessionCookies(site: LoginSite, header: String): Map<String, String> = header.split(';').mapNotNull {
    val pair = it.trim().split('=', limit = 2)
    if (pair.size != 2 || pair[0] !in site.allowed || pair[1].isEmpty() || pair[1].length > 8192 || pair[1].any { c -> c.code < 32 || c == ';' }) null
    else pair[0] to pair[1]
}.toMap()

/** Deliberately not a data class: credentials must not appear in generated toString(). */
class SessionSnapshot(val generation: String, val cookies: Map<String, String>, val userAgent: String) {
    fun json(site: LoginSite) = JSONObject().put("site", site.name).put("domain", site.domain)
        .put("generation", generation).put("cookies", JSONObject(cookies)).put("userAgent", userAgent)
    override fun toString() = "SessionSnapshot([redacted])"
}

/** Authoritative session store. No age-based deletion, cache cleanup, or failure-path logout. */
class SessionVault(context: Context, private val site: LoginSite) {
    companion object { private val lock = Any() }
    private val file = AtomicFile(File(context.noBackupFilesDir, "sessions/${site.name.lowercase()}.enc"))
    private val alias = "${context.packageName}.session.${site.name}.v1"
    fun isStored(): Boolean = synchronized(lock) { file.baseFile.exists() || File(file.baseFile.path + ".bak").exists() }
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(!isStored()) { "SESSION_KEY_UNAVAILABLE" }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun load(): SessionSnapshot? = synchronized(lock) {
        if (!isStored()) return@synchronized null
        try {
            val bytes = file.openRead().use { it.readBytes() }
            check(bytes.size in 29..65536 && bytes[0] == 1.toByte())
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(1, 13)))
            cipher.updateAAD(site.name.toByteArray())
            val plain = cipher.doFinal(bytes.copyOfRange(13, bytes.size))
            try {
                val data = JSONObject(String(plain, Charsets.UTF_8))
                check(data.getString("site") == site.name && data.getString("domain") == site.domain)
                val cookies = data.getJSONObject("cookies").let { j -> j.keys().asSequence().associateWith { j.getString(it) } }
                check(cookies.keys.containsAll(site.required) && cookies.keys.all { it in site.allowed })
                SessionSnapshot(data.getString("generation"), cookies, data.getString("userAgent"))
            } finally { plain.fill(0) }
        } catch (_: Exception) { throw IllegalStateException("SESSION_READ_FAILED") }
    }
    fun save(cookies: Map<String, String>, agent: String, expectedGeneration: String? = null): Boolean = synchronized(lock) {
        if (cookies.any { (name, value) -> name !in site.allowed || value.length > 8192 || value.any { it.code < 32 || it == ';' } }) return@synchronized false
        val clean = sessionCookies(site, cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
        if (!clean.keys.containsAll(site.required) || agent.length !in 1..1024 || agent.any { it == '\r' || it == '\n' }) return@synchronized false
        val previous = load()
        if (expectedGeneration != null && previous?.generation != expectedGeneration) return@synchronized false
        // A newly saved/rotated session invalidates workers that started with older credentials,
        // even if the account ID did not change (e.g. the user just signed in again).
        val generation = if (previous != null && previous.cookies == clean && previous.userAgent == agent) previous.generation else UUID.randomUUID().toString()
        val snapshot = SessionSnapshot(generation, clean, agent)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key()); cipher.updateAAD(site.name.toByteArray())
        val plain = snapshot.json(site).toString().toByteArray()
        val encrypted = try { cipher.doFinal(plain) } finally { plain.fill(0) }
        file.baseFile.parentFile!!.mkdirs()
        val stream = file.startWrite()
        try { stream.write(byteArrayOf(1) + cipher.iv + encrypted); file.finishWrite(stream) }
        catch (_: Exception) { file.failWrite(stream); throw IllegalStateException("SESSION_SAVE_FAILED") }
        true
    }
    /** Called only by the explicit, confirmed logout action. */
    fun logout() = synchronized(lock) {
        file.delete()
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
    }
    fun captureBrowser(agent: String): Boolean {
        val jar = CookieManager.getInstance()
        val header = listOf("https://${site.domain}/", "https://www.${site.domain}/", "https://m.${site.domain}/")
            .mapNotNull { jar.getCookie(it) }.joinToString("; ")
        return save(sessionCookies(site, header), agent)
    }
    fun restoreBrowser() {
        val jar = CookieManager.getInstance()
        val existing = sessionCookies(site, jar.getCookie("https://www.${site.domain}/").orEmpty())
        if (existing.keys.containsAll(site.required)) return
        val saved = load() ?: return
        saved.cookies.forEach { (name, value) ->
            val httpOnly = if (name in setOf("xs", "sessionid", "SESSDATA")) "; HttpOnly" else ""
            jar.setCookie("https://${site.domain}/", "$name=$value; Domain=.${site.domain}; Path=/; Secure; SameSite=Lax$httpOnly")
        }
        jar.flush()
    }
    fun clearBrowser() {
        val jar = CookieManager.getInstance()
        for (host in listOf(site.domain, "www.${site.domain}", "m.${site.domain}", URI(site.loginUrl).host).distinct()) {
            val names = sessionCookies(site, jar.getCookie("https://$host/").orEmpty()).keys + site.allowed + site.browserOnly
            for (name in names) for (domain in listOf("", "; Domain=.${site.domain}", "; Domain=$host")) {
                jar.setCookie("https://$host/", "$name=; Path=/; Max-Age=0; Secure$domain")
            }
            WebStorage.getInstance().deleteOrigin("https://$host")
        }
        jar.flush()
    }
}
