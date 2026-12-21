package tw.eric.streampocket

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.Locale

data class SizeEstimate(val bytes: Long?, val estimated: Boolean = true) {
    fun label(): String = bytes?.let { (if (estimated) "預估 " else "來源大小 ") + humanBytes(it) } ?: "無法預估"
    operator fun plus(other: SizeEstimate) = SizeEstimate(
        if (bytes != null && other.bytes != null) bytes + other.bytes else null,
        estimated || other.estimated
    )
}
fun humanBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble() / 1024
    var i = 0
    while (value >= 1024 && i < units.lastIndex) { value /= 1024; i++ }
    return String.format(Locale.TAIWAN, "%.1f %s", value, units[i])
}
fun JSONObject.number(key: String): Double? = if (isNull(key)) null else optDouble(key).takeIf { it.isFinite() && it > 0 }
fun JSONObject.text(key: String, default: String = ""): String = if (isNull(key)) default else optString(key, default)
fun JSONArray.objects() = (0 until length()).mapNotNull { optJSONObject(it) }

data class MediaFormat(
    val id: String, val ext: String, val height: Int, val fps: Double,
    val videoCodec: String, val audioCodec: String, val bitrate: Double?, val size: SizeEstimate,
    val note: String = "", val protocol: String = "", val channels: Int = 2
) {
    val video get() = videoCodec.isNotBlank() && videoCodec != "none"
    val audio get() = audioCodec.isNotBlank() && audioCodec != "none"
    companion object {
        fun parse(j: JSONObject, duration: Double?): MediaFormat? {
            if (j.optBoolean("has_drm", false) || j.text("protocol") == "mhtml") return null
            if (j.optBoolean("_pocket_unverified")) return null
            val id = j.text("format_id")
            if (!id.matches(Regex("[a-zA-Z0-9_.:-]+"))) return null
            val exact = j.number("filesize")
            val approx = j.number("filesize_approx")
            val bitrate = j.number("tbr") ?: listOfNotNull(j.number("vbr"), j.number("abr")).sum().takeIf { it > 0 }
            val size = when {
                exact != null -> SizeEstimate(exact.toLong(), false)
                approx != null -> SizeEstimate(approx.toLong(), true)
                duration != null && bitrate != null -> SizeEstimate((duration * bitrate * 1000 / 8).toLong(), true)
                else -> SizeEstimate(null)
            }
            return MediaFormat(id, j.text("ext"), j.optInt("height"), j.number("fps") ?: 0.0,
                j.text("vcodec"), j.text("acodec"), bitrate, size, j.text("format_note"), j.text("protocol"), j.optInt("audio_channels", 2))
        }
    }
}
data class DownloadPlan(
    val selector: String, val container: String, val height: Int, val fps: Double,
    val codecs: String, val size: SizeEstimate, val merge: Boolean,
    val audioOnly: Boolean = false, val convertAudio: Boolean = false,
    val expectAudio: Boolean = true, val note: String = ""
) {
    val label get() = if (audioOnly) "音訊｜${container.uppercase()}${if (convertAudio) "（轉檔）" else ""}"
        else "${if (height > 0) "${height}p" else "原始畫質"}｜${if (fps > 0) "${fps.toInt()} FPS｜" else ""}${container.uppercase()}"
    fun json() = JSONObject().put("selector", selector).put("container", container).put("height", height)
        .put("fps", fps).put("codecs", codecs).put("bytes", size.bytes ?: JSONObject.NULL)
        .put("estimated", size.estimated).put("merge", merge).put("audioOnly", audioOnly)
        .put("convertAudio", convertAudio).put("expectAudio", expectAudio).put("note", note)
    companion object {
        fun parse(j: JSONObject) = DownloadPlan(j.getString("selector"), j.getString("container"), j.optInt("height"),
            j.optDouble("fps", 0.0), j.optString("codecs"), SizeEstimate(j.number("bytes")?.toLong(), j.optBoolean("estimated", true)),
            j.optBoolean("merge"), j.optBoolean("audioOnly"), j.optBoolean("convertAudio"), j.optBoolean("expectAudio", true), j.optString("note"))
    }
}
data class MediaInfo(val url: String, val title: String, val thumbnail: String, val platform: String,
    val author: String, val duration: Double?, val formats: List<MediaFormat>) {
    fun plans(): List<DownloadPlan> {
        val audio = formats.filter { it.audio && !it.video }
        val video = formats.filter { it.video && it.audioCodec.isNotBlank() }
        val audioPreference = compareBy<MediaFormat> { it.protocol in listOf("https", "http", "") }
            .thenBy { it.channels <= 2 }.thenBy { it.bitrate ?: 0.0 }
        val orderedVideo = video.sortedWith(compareBy<MediaFormat> { it.protocol !in listOf("https", "http", "") }
            .thenBy { !(it.videoCodec.startsWith("avc") || it.videoCodec == "h264") })
        val out = orderedVideo.mapNotNull { v ->
            val a = if (v.audio) null else audio.filter {
                when (v.ext) { "mp4" -> it.ext == "m4a"; "webm" -> it.ext == "webm"; else -> true }
            }.maxWithOrNull(audioPreference) ?: audio.maxWithOrNull(audioPreference)
            // Do not silently strip an existing audio track from a video-only rendition.
            if (!v.audio && a == null && formats.any { it.audio }) return@mapNotNull null
            val ext = if (a == null || (v.ext == "mp4" && a.ext == "m4a") || (v.ext == "webm" && a.ext == "webm")) v.ext else "mkv"
            DownloadPlan(if (a == null) v.id else "${v.id}+${a.id}", ext, v.height, v.fps,
                "${v.videoCodec} / ${a?.audioCodec ?: v.audioCodec}",
                if (a == null) v.size else (v.size + a.size).copy(estimated = true), a != null,
                expectAudio = v.audio || a != null, note = v.note + if (!v.audio && a == null) " · 來源無音軌" else "")
        }.sortedWith(compareByDescending<DownloadPlan> { it.height }.thenByDescending { it.fps }.thenBy { it.container != "mp4" })
        val nativeAudio = audio.map { a -> DownloadPlan(a.id, a.ext, 0, 0.0, a.audioCodec, a.size, false, true) }
        val bestAudio = audio.maxByOrNull { it.bitrate ?: 0.0 } ?: formats.filter { it.audio }.maxByOrNull { it.bitrate ?: 0.0 }
        val converted = bestAudio?.let { a -> listOf("m4a", "mp3").map { ext ->
            DownloadPlan(a.id, ext, 0, 0.0, if (ext == "mp3") "MP3 192 kbps" else "AAC 192 kbps",
                SizeEstimate(duration?.let { (it * 192000 / 8).toLong() }), false, true, true,
                note = "轉檔後大小可能不同；需下載原始音軌")
        } } ?: emptyList()
        return out + nativeAudio + converted
    }
    companion object {
        fun parse(j: JSONObject, fallbackUrl: String): MediaInfo {
            val duration = j.number("duration")
            val formats = (j.optJSONArray("formats")?.objects() ?: listOf(j)).mapNotNull { MediaFormat.parse(it, duration) }
            return MediaInfo(j.text("webpage_url", fallbackUrl), j.text("title", "未命名影片"), j.text("thumbnail"),
                j.text("extractor_key", Links.platform(fallbackUrl)), j.text("uploader", j.text("channel")), duration, formats)
        }
    }
}
data class PlaylistEntry(val url: String, val title: String, val index: Int)
data class Inspection(val media: MediaInfo? = null, val entries: List<PlaylistEntry> = emptyList(), val title: String = "", val truncated: Boolean = false)

object Links {
    private val candidate = Regex("""(?i)(?:https?://|(?:www\.|m\.)?(?:youtube\.com|youtu\.be|bilibili\.com|b23\.tv|facebook\.com|fb\.watch|instagram\.com|threads\.(?:net|com)|x\.com|twitter\.com|(?:vm\.|vt\.)?tiktok\.com)/)[^\s\p{Z}\p{Cf}<>"'「」『』【】《》〈〉“”‘’（）。，！？；：、]+""")
    /** Bilibili's localized web paths (/zh-Hans/video/BV…) are not recognized by the extractor. */
    private val bilibiliLocale = Regex("""^/[a-z]{2}(?:-[A-Za-z]{2,4})?/(?=(?:video|bangumi|list|festival)/)""")
    private val tracking = setOf("fbclid", "gclid", "igsh", "igshid", "si", "feature", "spm_id_from", "vd_source", "share_source", "share_medium", "share_plat", "share_session_id")
    fun extract(text: String): String {
        val links = candidate.findAll(text).mapNotNull { runCatching { normalize(it.value) }.getOrNull() }.distinct().toList()
        return links.firstOrNull { platform(it) != "通用網站" } ?: links.firstOrNull()
            ?: throw IllegalArgumentException("找不到有效網址，請貼上完整的影片連結。")
    }
    /** Used at paste/share boundaries. Invalid input stays editable and parse shows a safe error. */
    fun fromShare(text: String): String = runCatching { extract(text) }.getOrDefault(text.trim())
    fun forEditing(text: String): String =
        if (text.any { it.isWhitespace() } || (candidate.find(text)?.range?.first ?: 0) > 0) fromShare(text) else text
    private fun normalize(value: String): String {
        var found = value.trimEnd('.', ',', '!', '?', ';')
        for ((open, close) in listOf('(' to ')', '[' to ']', '{' to '}')) {
            while (found.endsWith(close) && found.count { it == close } > found.count { it == open }) found = found.dropLast(1)
        }
        if (!found.startsWith("http", true)) found = "https://$found"
        val uri = URI(found)
        require(uri.scheme.lowercase() in listOf("https", "http") && uri.host != null && uri.userInfo == null) { "網址格式不正確。" }
        val query = uri.rawQuery?.split('&')?.filterNot {
            val key = it.substringBefore('=').lowercase(); key.startsWith("utm_") || key in tracking
        }?.joinToString("&")?.takeIf { it.isNotBlank() }
        var path = uri.rawPath.orEmpty()
        if (platform("https://${uri.host}") == "Bilibili") path = path.replace(bilibiliLocale, "/")
        return "${uri.scheme.lowercase()}://${uri.rawAuthority}$path${query?.let { "?$it" } ?: ""}"
    }
    fun platform(url: String): String {
        val host = runCatching { URI(url).host.lowercase() }.getOrDefault("")
        fun domain(d: String) = host == d || host.endsWith(".$d")
        return when {
            domain("youtube.com") || domain("youtu.be") -> "YouTube"
            domain("bilibili.com") || domain("b23.tv") -> "Bilibili"
            domain("facebook.com") || domain("fb.watch") -> "Facebook"
            domain("instagram.com") -> "Instagram"
            domain("threads.net") || domain("threads.com") -> "Threads"
            domain("x.com") || domain("twitter.com") -> "X"
            domain("tiktok.com") -> "TikTok"
            else -> "通用網站"
        }
    }
    fun filename(title: String) = title.replace(Regex("[\\x00-\\x1f\\\\/:*?\"<>|]"), "_").trim().trim('.').take(90).ifEmpty { "影片" }
}

internal fun bilibiliQualityHint(signedIn: Boolean) =
    if (signedIn) "已使用保存的 Bilibili 登入，列出此帳號可播放的畫質。若仍只有 480p，登入可能已失效，請到設定重新登入。"
    else "未登入時通常最高 480p。登入 Bilibili 後再按一次「解析影片」，可取得帳號可播放的較高畫質。"

data class Failure(val code: String, val message: String, val retryable: Boolean = false)
object Failures {
    fun classify(raw: String): Failure {
        val s = raw.lowercase()
        return when {
            "story_unavailable" in s -> Failure("STORY_UNAVAILABLE", "Instagram 回報這則限時動態目前無法觀看，可能已過期、刪除或權限變更。已保存的登入仍保留；請改用目前可觀看的影片網址。")
            "browser_source_expired" in s -> Failure("SOURCE_EXPIRED", "登入網頁提供的影片連結已到期或登入已變更，請重新解析並選擇畫質。")
            "browser_source_mse_only" in s -> Failure("BROWSER_SOURCE_MSE_ONLY", "影片可在登入網頁播放，但網站只提供串流分段，且頁面中找不到這支影片可下載的影音位址，目前無法下載。已保存的登入仍保留。")
            "browser_source_timeout:login" in s || "browser_source_timeout:verification" in s -> Failure("BROWSER_LOGIN_REQUIRED", "登入網頁停在登入或安全驗證畫面。請到設定開啟該平台登入並自行完成驗證，再重新解析；本程式不會代為驗證。")
            "browser_source_timeout:other_reel" in s -> Failure("BROWSER_SOURCE_MOVED", "登入網頁已捲動到其他 Reel，找不到指定的影片。請重新解析，解析期間不要滑動網頁。")
            "browser_source_timeout" in s || "browser_source_unavailable" in s -> Failure("BROWSER_SOURCE_UNAVAILABLE", "登入網頁尚未提供可下載的影片。請確認原網站能觀看此影片；若網站要求驗證，請自行完成後再解析。")
            "browser_open_failed" in s -> Failure("BROWSER_OPEN_FAILED", "無法開啟登入網頁，請回到拾流首頁再按解析影片。")
            "session_" in s -> Failure("SESSION_STORAGE", "暫時無法讀取或更新已保存的登入狀態。資料沒有被清除；請到設定查看平台登入，或重新啟動手機後再試。")
            "engine_initialization" in s -> Failure("ENGINE_INITIALIZATION", "本機下載引擎初始化失敗。請重新啟動程式；若仍發生，請更新版本並提供此診斷代碼。")
            "missing_audio_track" in s -> Failure("MISSING_AUDIO", "檔案缺少預期音軌，未標記為完成。請重新解析並選擇其他格式。")
            "incomplete_duration" in s || "incomplete_output" in s || "incomplete_copy" in s -> Failure("INCOMPLETE_FILE", "檔案長度或內容不完整，未標記為完成。請重新下載。")
            "wrong_output_resolution" in s -> Failure("WRONG_RESOLUTION", "下載檔案的畫質與選擇不符，未標記為完成。請重新解析。")
            "ssl" in s || "certificate" in s -> Failure("TLS_ERROR", "安全連線驗證或傳輸失敗，請確認裝置時間與網路後重試。")
            "no space" in s || "enospc" in s || "空間不足" in s -> Failure("STORAGE_FULL", "儲存空間不足，請清出空間後重試。")
            "permission" in s || "eacces" in s -> Failure("STORAGE_PERMISSION", "無法寫入資料夾，請在設定重新選取位置。")
            "drm" in s -> Failure("DRM", "來源受 DRM 保護，無法下載。")
            "[facebook]" in s && "cannot parse data" in s -> Failure("FACEBOOK_UNAVAILABLE", "Facebook 未提供可解析的影音資料。請到設定確認 Facebook 登入並在原網站確認社團／影片權限；網站格式變更也可能造成失敗。已保存的登入資料仍保留。")
            "public audio endpoints" in s || "public media endpoints" in s || "http error 567" in s -> Failure("MEDIA_UNAVAILABLE", "來源的影音傳輸節點目前無法使用。請稍後重新解析；不會將缺少音訊或不完整的檔案標為完成。")
            "sign in" in s || "login" in s || "log in" in s || "cookies" in s || "private" in s -> Failure("AUTH_REQUIRED", "來源要求登入、驗證或觀看權限。Facebook／Instagram／Bilibili 請到設定開啟平台登入並完成驗證；原有登入資料不會因這次失敗被清除。")
            "captcha" in s || "bot" in s || "429" in s -> Failure("ACCESS_CHECK", "網站要求驗證或限制請求，請稍後再試；本程式不會繞過驗證。")
            "403" in s || "geo" in s || "restricted" in s || "412" in s -> Failure("ACCESS_RESTRICTED", "網站拒絕存取，可能有地區、登入或來源限制。")
            "404" in s || "removed" in s || "unavailable" in s || "not found" in s -> Failure("UNAVAILABLE", "內容不存在、已移除或目前無法存取。")
            "unsupported url" in s -> Failure("UNSUPPORTED", "目前引擎不支援這個網址。")
            "requested format" in s -> Failure("FORMAT_CHANGED", "選擇的格式已無法取得，請重新解析並選擇畫質。")
            "timed out" in s || "network" in s || "connection" in s || "resolve" in s || "hostname" in s || "bytes read" in s || "incompleteread" in s || "engine output interrupted" in s -> Failure("NETWORK", "網路連線中斷或逾時，將有限次重試，亦可手動繼續。", true)
            else -> Failure("ENGINE_ERROR", "引擎無法完成此操作。可能是網站變更或媒體格式問題；請查看診斷代碼並重新解析。")
        }
    }
}
