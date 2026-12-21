package tw.eric.streampocket

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.security.KeyStore
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Visible official-site fallback. The browser returns media metadata, never login credentials. */
object BrowserMedia {
    class Request(val url: String, val processId: String, val result: CompletableFuture<JSONObject>)
    private val pending = ConcurrentHashMap<String, Request>()
    fun request(token: String?) = token?.let { pending[it] }
    fun resolve(context: Context, url: String, processId: String): JSONObject {
        val site = LoginSite.forUrl(url) ?: error("UNSUPPORTED_BROWSER_SOURCE")
        check(SessionVault(context, site).load() != null) { "LOGIN_REQUIRED" }
        val token = UUID.randomUUID().toString()
        val request = Request(url, processId, CompletableFuture())
        pending[token] = request
        Handler(Looper.getMainLooper()).post {
            if (pending.containsKey(token)) runCatching {
                context.startActivity(Intent(context, LoginActivity::class.java).putExtra("site", site.name)
                    .putExtra("resolveToken", token).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { request.result.completeExceptionally(IllegalStateException("BROWSER_OPEN_FAILED")) }
        }
        try {
            return request.result.get(90, TimeUnit.SECONDS)
        } catch (e: java.util.concurrent.ExecutionException) {
            throw IllegalStateException(e.cause?.message ?: "BROWSER_SOURCE_UNAVAILABLE")
        } catch (_: java.util.concurrent.TimeoutException) { throw IllegalStateException("BROWSER_SOURCE_TIMEOUT") }
        finally { pending.remove(token) }
    }
    fun complete(token: String, data: JSONObject) { pending[token]?.result?.complete(data) }
    fun fail(token: String, reason: String) { pending[token]?.result?.completeExceptionally(IllegalStateException(reason)) }
    fun cancel(processId: String) { pending.values.filter { it.processId == processId }.forEach { it.result.completeExceptionally(InterruptedException("CANCELLED")) } }
    fun permittedMedia(url: String): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme == "https" && uri.userInfo == null && (uri.port == -1 || uri.port == 443) &&
            listOf("fbcdn.net", "cdninstagram.com", "fbsbx.com").any { uri.host == it || uri.host.endsWith(".$it") }
    }.getOrDefault(false)

    private val videoPath = listOf(Regex("^/(?:reel|reels)/([0-9]{5,25})(?:/|$)"), Regex("/videos/(?:[^/]+/)?([0-9]{5,25})(?:/|$)"))
    /** Video id of a Facebook reel/video URL; null for share links, group permalinks and other pages. */
    fun targetVideoId(url: String): String? = runCatching {
        val uri = URI(url)
        if (uri.scheme != "https" || Links.platform(url) != "Facebook") return null
        val path = uri.rawPath.orEmpty()
        videoPath.firstNotNullOfOrNull { it.find(path)?.groupValues?.get(1) }?.let { return it }
        if (!Regex("^/(?:watch/?|video\\.php|watch/live/?)$").matches(path)) return null
        uri.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("v=") }?.removePrefix("v=")?.takeIf { it.matches(Regex("[0-9]{5,25}")) }
    }.getOrNull()

    private val formatId = Regex("browser-[a-z0-9-]{1,40}")
    /** Rebuild page-supplied formats from allow-listed fields only; every URL must pass [permittedMedia]. */
    fun sanitizeFormats(formats: List<JSONObject>): List<JSONObject> = formats.mapNotNull { f ->
        val id = f.optString("format_id"); val url = f.optString("url")
        if (!formatId.matches(id) || !permittedMedia(url)) return@mapNotNull null
        val ext = f.optString("ext").takeIf { it == "m4a" } ?: "mp4"
        JSONObject().put("format_id", id).put("url", url).put("ext", ext).put("protocol", "https").apply {
            for (key in listOf("vcodec", "acodec")) f.optString(key).takeIf { it.matches(Regex("[A-Za-z0-9._-]{1,40}")) }?.let { put(key, it) }
            for (key in listOf("width", "height")) f.optInt(key).takeIf { it in 1..8192 }?.let { put(key, it) }
            for (key in listOf("fps", "tbr")) f.optDouble(key).takeIf { it.isFinite() && it > 0 && it < 1_000_000 }?.let { put(key, it) }
            f.optString("format_note").takeIf { it.isNotEmpty() }?.let { put("format_note", it.take(40)) }
        }
    }.distinctBy { it.getString("url") }.take(14)

    /** The page script is re-evaluated every poll in the same page realm, so the target is passed as a
     *  function parameter; a top-level `const` would be redeclared and throw on the second poll. */
    fun scriptCall(script: String, targetId: String?): String =
        "((TARGET_ID) => ${script.trim().removeSuffix(";")})(${targetId?.takeIf { it.matches(Regex("[0-9]{5,25}")) }?.let { "\"$it\"" } ?: "null"})"

    /** Failure code reported when the page never produced a usable source. */
    fun timeoutCode(reason: String?): String =
        if (reason.isNullOrBlank() || !reason.matches(Regex("[a-z_]{1,30}"))) "BROWSER_SOURCE_TIMEOUT" else "BROWSER_SOURCE_TIMEOUT:$reason"
}

/** Short-lived signed media URLs are encrypted at rest and tied to the saved login generation. */
class BrowserMediaCache(private val context: Context) {
    private val directory = File(context.noBackupFilesDir, "browser-media")
    private val alias = "${context.packageName}.browser-media.v1"
    private fun file(url: String) = AtomicFile(File(directory, MessageDigest.getInstance("SHA-256")
        .digest(url.toByteArray()).joinToString("") { "%02x".format(it) } + ".enc"))
    private fun key(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    @Synchronized fun put(url: String, info: JSONObject) {
        val site = LoginSite.forUrl(url) ?: return
        val generation = SessionVault(context, site).load()?.generation ?: return
        directory.mkdirs()
        directory.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.forEach { it.delete() }
        val plain = JSONObject().put("expires", System.currentTimeMillis() + 3_600_000).put("generation", generation)
            .put("info", info).toString().toByteArray()
        check(plain.size < 4_000_000) { "BROWSER_METADATA_TOO_LARGE" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true)); cipher.updateAAD(url.toByteArray())
        val encrypted = try { cipher.doFinal(plain) } finally { plain.fill(0) }
        val target = file(url); val output = target.startWrite()
        try { output.write(cipher.iv + encrypted); target.finishWrite(output) }
        catch (e: Exception) { target.failWrite(output); throw e }
    }
    @Synchronized fun get(url: String): JSONObject? {
        val site = LoginSite.forUrl(url) ?: return null
        val generation = SessionVault(context, site).load()?.generation ?: return null
        val target = file(url)
        if (!target.baseFile.exists()) return null
        return runCatching {
            val bytes = target.openRead().use { it.readBytes() }; check(bytes.size in 28..4_000_100)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key(false) ?: error("CACHE_KEY_MISSING"), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            cipher.updateAAD(url.toByteArray())
            val plain = cipher.doFinal(bytes.copyOfRange(12, bytes.size))
            val data = try { JSONObject(String(plain, Charsets.UTF_8)) } finally { plain.fill(0) }
            check(data.getLong("expires") > System.currentTimeMillis() && data.getString("generation") == generation)
            data.getJSONObject("info")
        }.getOrElse { target.delete(); null }
    }
}
