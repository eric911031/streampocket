package tw.eric.streampocket

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.ffmpeg.FFmpeg
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

interface MediaEngine {
    fun inspect(url: String, processId: String, playlist: Boolean = true): Inspection
    fun download(url: String, plan: DownloadPlan, directory: File, processId: String, progress: (EngineProgress) -> Unit): File
    fun cancel(processId: String)
}
data class EngineProgress(val percent: Float = -1f, val downloaded: Long = 0, val total: Long = 0,
    val speed: Long = 0, val eta: Long = -1, val processing: Boolean = false)

/** Native libraries come from youtubedl-android. Runtime arguments are passed as an argv list. */
class LocalEngine(private val context: Context) : MediaEngine {
    companion object {
        const val VERSION = "2026.10.26"
        const val SHA256 = "e51e69e89489f199530f13d32a4342da3ddb2cf34842f364603a066db05afbf3"
    }
    private val running = ConcurrentHashMap<String, Process>()
    private val cancelled = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var ready = false
    private val bin get() = File(context.applicationInfo.nativeLibraryDir)
    private val base get() = File(context.noBackupFilesDir, "youtubedl-android")
    private val engineFile get() = File(base, "yt-dlp/yt-dlp")
    private val sessionRunner get() = File(base, "session-runner.py")
    @Synchronized fun initialize() {
        if (ready) return
        initializeEngineRuntime {
        YoutubeDL.init(context)
        FFmpeg.getInstance().init(context)
        // A new APK is the update boundary: verify the pinned asset before atomic replacement.
        val bytes = context.resources.openRawResource(R.raw.ytdlp).use { it.readBytes() }
        check(hash(bytes) == SHA256) { "ENGINE_INTEGRITY" }
        if (!engineFile.exists() || hash(engineFile.readBytes()) != SHA256) {
            val temp = File(engineFile.parentFile, "verified.tmp")
            temp.writeBytes(bytes)
            check(temp.renameTo(engineFile)) { "ENGINE_INSTALL" }
        }
        // Plugin code is part of the signed APK, never downloaded at runtime.
        val plugins = File(base, "plugins").apply { mkdirs() }
        context.assets.open("pocket-plugin.zip").use { input -> File(plugins, "pocket.zip").outputStream().use { input.copyTo(it) } }
        context.assets.open("session_runner.py").use { input -> sessionRunner.outputStream().use { input.copyTo(it) } }
        ready = true
        }
    }
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun environment(): Map<String, String> {
        val packages = File(base, "packages")
        val python = File(packages, "python/usr")
        return mapOf("LD_LIBRARY_PATH" to "${python}/lib:${packages}/ffmpeg/usr/lib",
            "SSL_CERT_FILE" to "$python/etc/tls/cert.pem", "PYTHONHOME" to python.path,
            "HOME" to context.noBackupFilesDir.path, "TMPDIR" to context.cacheDir.path,
            "PATH" to "${System.getenv("PATH")}:${bin.path}", "PYTHONUNBUFFERED" to "1")
    }
    private fun common(url: String) = listOf("--ignore-config", "--no-cache-dir", "--no-colors", "--no-warnings", "--no-quiet",
        "--plugin-dirs", File(base, "plugins").path,
        "--socket-timeout", "25", "--retries", "3", "--fragment-retries", "3", "--abort-on-unavailable-fragments",
        "--js-runtimes", "quickjs:${File(bin, "libqjs.so")}", "--ffmpeg-location", File(bin, "libffmpeg.so").path) +
        platformRequestArguments(url)

    override fun inspect(url: String, processId: String, playlist: Boolean): Inspection {
        initialize()
        BrowserMediaCache(context).get(url)?.let { return Inspection(media = MediaInfo.parse(it, url)) }
        val args = common(url) + listOf("--quiet", "--dump-single-json", "--skip-download") +
            (if (inspectAsPlaylist(url, playlist)) listOf("--flat-playlist", "--playlist-end", "201") else listOf("--no-playlist")) + listOf("--", url)
        val json = try { JSONObject(runEngine(url, processId, args, 240)) } catch (e: Exception) {
            val site = LoginSite.forUrl(url)
            val supported = site == LoginSite.FACEBOOK || (site == LoginSite.INSTAGRAM && "/stories/" in url)
            val code = Failures.classify(e.message.orEmpty()).code
            if (!supported || site == null || SessionVault(context, site).load() == null ||
                code !in setOf("UNSUPPORTED", "AUTH_REQUIRED", "FACEBOOK_UNAVAILABLE", "ENGINE_ERROR")) throw e
            if (cancelled.remove(processId)) throw InterruptedException("CANCELLED")
            val rendered = BrowserMedia.resolve(context, url, processId)
            enrichUnspecifiedFormats(rendered, processId)
            check(MediaInfo.parse(rendered, url).plans().any { !it.audioOnly }) { "BROWSER_SOURCE_UNAVAILABLE" }
            BrowserMediaCache(context).put(url, rendered)
            return Inspection(media = MediaInfo.parse(rendered, url))
        }
        if (json.has("entries")) {
            val entries = json.optJSONArray("entries")?.objects().orEmpty()
            return Inspection(entries = entries.take(200).mapIndexedNotNull { index, item ->
                var link = item.text("webpage_url", item.text("url"))
                if (link.matches(Regex("[A-Za-z0-9_-]{11}")) && Links.platform(url) == "YouTube") link = "https://www.youtube.com/watch?v=$link"
                if (!link.startsWith("https://") && !link.startsWith("http://")) null else PlaylistEntry(link, item.text("title", "項目 ${index + 1}"), index + 1)
            }, title = json.text("title", "播放清單／多部影片"), truncated = entries.size > 200)
        }
        enrichUnspecifiedFormats(json, processId)
        return Inspection(media = MediaInfo.parse(json, url))
    }
    private fun enrichUnspecifiedFormats(info: JSONObject, id: String) {
        val formats = info.optJSONArray("formats")?.objects() ?: listOf(info)
        var probes = 0
        var firstError: Exception? = null
        for (format in formats) {
            val v = format.text("vcodec")
            val a = format.text("acodec")
            if (v == "none" || a == "none" || (v.isNotEmpty() && a.isNotEmpty())) continue
            if (v.isEmpty() && a.isNotEmpty() && format.optInt("height") == 0) { format.put("vcodec", "none"); continue }
            if (probes++ >= 8) continue
            val url = format.text("url")
            if (!url.startsWith("http")) continue
            try {
            val headers = format.optJSONObject("http_headers") ?: info.optJSONObject("http_headers")
            val headerArgs = headers?.keys()?.asSequence()?.map { "$it: ${headers.getString(it)}\r\n" }?.joinToString("")
            val args = listOf(File(bin, "libffprobe.so").path, "-v", "error", "-rw_timeout", "25000000") +
                (if (headerArgs.isNullOrBlank()) emptyList() else listOf("-headers", headerArgs)) +
                listOf("-show_streams", "-show_format", "-of", "json", url)
            val probe = JSONObject(run(id, args, 60))
            val streams = probe.optJSONArray("streams")?.objects().orEmpty()
            val video = streams.firstOrNull { it.text("codec_type") == "video" }
            val audio = streams.firstOrNull { it.text("codec_type") == "audio" }
            format.put("vcodec", video?.text("codec_name") ?: "none").put("acodec", audio?.text("codec_name") ?: "none")
            video?.let {
                format.put("height", it.optInt("height")).put("width", it.optInt("width"))
                val fps = it.text("avg_frame_rate").split('/').mapNotNull(String::toDoubleOrNull)
                if (fps.size == 2 && fps[1] > 0) format.put("fps", fps[0] / fps[1])
            }
            probe.optJSONObject("format")?.let { f ->
                if (info.number("duration") == null) f.number("duration")?.let { info.put("duration", it) }
                if (format.number("filesize") == null) f.number("size")?.let { format.put("filesize", it.toLong()) }
                if (format.number("tbr") == null) f.number("bit_rate")?.let { format.put("tbr", it / 1000) }
            }
            } catch (e: InterruptedException) { throw e }
            catch (e: Exception) { format.put("_pocket_unverified", true); if (firstError == null) firstError = e }
        }
        if (formats.none { MediaFormat.parse(it, info.number("duration")) != null } && firstError != null) throw firstError!!
    }
    fun arguments(url: String, plan: DownloadPlan, directory: File): List<String> {
        val args = common(url).toMutableList()
        args += listOf("--no-playlist", "--continue", "--newline", "--no-simulate", "--progress", "--progress-delta", "1",
            "--progress-template", "download:SP:%(progress)j", "--print", "after_move:FINAL:%(filepath)s",
            "-f", plan.selector, "-o", File(directory, "media.%(ext)s").path)
        if (plan.merge) args += listOf("--merge-output-format", plan.container)
        if (plan.convertAudio) args += listOf("-x", "--audio-format", plan.container, "--audio-quality", "192K")
        args += listOf("--", url)
        return args
    }
    override fun download(url: String, plan: DownloadPlan, directory: File, processId: String, progress: (EngineProgress) -> Unit): File {
        initialize()
        directory.mkdirs()
        var final: String? = null
        val progressLine: (String) -> Unit = { line ->
            when {
                line.startsWith("SP:") -> runCatching {
                    val j = JSONObject(line.removePrefix("SP:"))
                    val total = j.number("total_bytes") ?: j.number("total_bytes_estimate") ?: 0.0
                    val done = j.number("downloaded_bytes") ?: 0.0
                    progress(EngineProgress(if (total > 0) (done / total * 100).toFloat().coerceIn(0f, 100f) else -1f,
                        done.toLong(), total.toLong(), j.number("speed")?.toLong() ?: 0, j.number("eta")?.toLong() ?: -1))
                }
                line.startsWith("[Merger]") || line.startsWith("[ExtractAudio]") || line.startsWith("[Fixup") -> progress(EngineProgress(processing = true))
                line.startsWith("FINAL:") -> final = line.removePrefix("FINAL:")
            }
        }
        val rendered = BrowserMediaCache(context).get(url)
        if (plan.selector.startsWith("browser-") && rendered == null) throw IllegalStateException("BROWSER_SOURCE_EXPIRED")
        if (rendered != null && plan.selector.startsWith("browser-")) {
            // FileInput '-' reads stdin; no plaintext metadata file or Cookie is passed to the CDN.
            val args = arguments(url, plan, directory).dropLast(2) + listOf("--load-info-json", "-")
            rendered.remove("webpage_url") // On failure do not silently fall back to a different extractor/format.
            run(processId, listOf(File(bin, "libpython.so").path, engineFile.path) + args, 6 * 3600,
                input = rendered.toString().toByteArray(), line = progressLine)
        } else runEngine(url, processId, arguments(url, plan, directory), 6 * 3600, progressLine)
        val output = final?.let { File(it) } ?: throw IllegalStateException("MISSING_FINAL_FILE")
        check(output.canonicalFile.parentFile == directory.canonicalFile && output.isFile && output.length() > 0 && !output.name.endsWith(".part")) { "INCOMPLETE_OUTPUT" }
        return output
    }
    fun version(): String {
        initialize()
        return run("version", listOf(File(bin, "libpython.so").path, engineFile.path, "--version"), 30).trim()
    }
    fun validate(file: File, plan: DownloadPlan, duration: Double?, id: String): String {
        val probe = JSONObject(run("probe-$id", listOf(File(bin, "libffprobe.so").path, "-v", "error", "-show_streams", "-show_format", "-of", "json", file.path), 60))
        val streams = probe.optJSONArray("streams")?.objects().orEmpty()
        val video = streams.firstOrNull { it.text("codec_type") == "video" && it.optJSONObject("disposition")?.optInt("attached_pic") != 1 }
        val audio = streams.firstOrNull { it.text("codec_type") == "audio" }
        check(if (plan.audioOnly) audio != null else video != null) { "MISSING_MEDIA_TRACK" }
        check(!plan.expectAudio || audio != null) { "MISSING_AUDIO_TRACK" }
        if (!plan.audioOnly && plan.height > 0) check(video?.optInt("height") == plan.height) { "WRONG_OUTPUT_RESOLUTION" }
        val actual = probe.optJSONObject("format")?.number("duration")
        if (duration != null && actual != null) check(kotlin.math.abs(actual - duration) <= maxOf(3.0, duration * 0.03)) { "INCOMPLETE_DURATION" }
        return "${if (video != null) "Video: ${video.text("codec_name")} ${video.optInt("width")}x${video.optInt("height")}" else ""}\n${if (audio != null) "Audio: ${audio.text("codec_name")}" else ""}\nDuration: $actual"
    }
    fun decode(file: File, id: String) {
        run("decode-$id", listOf(File(bin, "libffmpeg.so").path, "-v", "error", "-xerror", "-i", file.path,
            "-map", "0:v?", "-map", "0:a?", "-f", "null", "-"), 600)
    }
    internal fun ffmpegForTest(args: List<String>): String {
        initialize()
        return run("fixture", listOf(File(bin, "libffmpeg.so").path) + args, 90)
    }
    private fun runEngine(url: String, id: String, args: List<String>, seconds: Long, line: (String) -> Unit = {}): String {
        val site = LoginSite.forUrl(url)
        val vault = site?.let { SessionVault(context, it) }
        val session = vault?.load()
        val executable = File(bin, "libpython.so").path
        if (site == null || session == null) return run(id, listOf(executable, engineFile.path) + args, seconds, line = line)
        val input = session.json(site).toString().toByteArray()
        check(input.size < 32768) { "SESSION_SIZE_INVALID" }
        return run(id, listOf(executable, sessionRunner.path, engineFile.path) + sessionUserAgentArguments(site, session.userAgent) + args,
            seconds, input = input, sessionFrame = { raw ->
                // Never expose session frames to diagnostics, JSON output, progress, or exception messages.
                runCatching {
                    if (raw.length < 32768) {
                        val data = JSONObject(raw)
                        val refreshed = data.keys().asSequence().associateWith { data.getString(it) }
                        vault.save(refreshed, session.userAgent, expectedGeneration = session.generation)
                    }
                }
            }, line = line)
    }
    private fun run(id: String, command: List<String>, seconds: Long, acceptExit: Boolean = false,
        errorOutput: StringBuilder? = null, input: ByteArray? = null, sessionFrame: (String) -> Unit = {},
        line: (String) -> Unit = {}): String {
        if (cancelled.remove(id)) throw InterruptedException("CANCELLED")
        val builder = ProcessBuilder(listOf("/system/bin/sh", "-c", "echo PID:\$\$; exec \"\$@\"", "streampocket") + command)
        builder.environment().putAll(environment())
        val process = builder.start()
        running[id] = process
        val pid = AtomicInteger(0)
        val out = StringBuilder()
        val err = StringBuilder()
        val readError = AtomicReference<Throwable?>(null)
        val reader = thread(name = "engine-out") { runCatching { process.inputStream.bufferedReader().useLines { lines -> lines.forEach { s ->
            if (s.startsWith("SPAUTH:")) sessionFrame(s.removePrefix("SPAUTH:"))
            else if (s.startsWith("PID:") && pid.get() == 0) pid.set(s.removePrefix("PID:").toIntOrNull() ?: 0)
            else { if (out.length < 24_000_000) out.append(s).append('\n'); line(s) }
        } } }.onFailure { readError.compareAndSet(null, it) } }
        val errors = thread(name = "engine-err") { runCatching { process.errorStream.bufferedReader().useLines { lines -> lines.forEach { s ->
            if (!s.startsWith("SPAUTH:")) {
                if (err.length < 500_000) err.append(s).append('\n')
                line(s)
            }
        } } }.onFailure { readError.compareAndSet(null, it) } }
        try {
            process.outputStream.use { sink -> if (input != null) sink.write(input) }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
            while (!process.waitFor(200, TimeUnit.MILLISECONDS)) {
                if (id in cancelled || System.nanoTime() > deadline) {
                    killChildren(pid.get()); process.destroyForcibly()
                    if (id in cancelled) throw InterruptedException("CANCELLED")
                    throw IllegalStateException("Connection timed out")
                }
            }
            reader.join(5000); errors.join(5000)
            if (id in cancelled) throw InterruptedException("CANCELLED")
            readError.get()?.let { throw IllegalStateException("Engine output interrupted", it) }
            errorOutput?.append(err)
            if (!acceptExit && process.exitValue() != 0) throw IllegalStateException(err.toString().ifEmpty { out.toString() })
            return out.toString()
        } finally {
            input?.fill(0)
            running.remove(id); cancelled.remove(id)
            if (process.isAlive) { killChildren(pid.get()); process.destroyForcibly() }
            reader.join(1500); errors.join(1500)
        }
    }
    private fun killChildren(pid: Int) {
        if (pid <= 0) return
        runCatching { File("/proc/$pid/task/$pid/children").readText().trim().split(' ').mapNotNull { it.toIntOrNull() }.forEach {
            killChildren(it); android.os.Process.killProcess(it)
        } }
    }
    override fun cancel(processId: String) { cancelled += processId; BrowserMedia.cancel(processId) }
    fun clearCancellation(processId: String) { cancelled.remove(processId) }
}

/** Class initialization/linkage failures must reach the normal error UI, not kill its coroutine. */
internal fun <T> initializeEngineRuntime(block: () -> T): T = try {
    block()
} catch (e: LinkageError) {
    throw IllegalStateException("ENGINE_INITIALIZATION", e)
}

/** Bilibili metadata, API and share-link requests identify this client by its real name.
 *  Exception (owner decision 2026-12-07): the bundled plugin sends a browser identity for media files only,
 *  see MEDIA_USER_AGENT in bilibili_public.py and docs/LIMITATIONS.md.
 *  Bilibili's CDN (2026-12) answers 403 to open-ended GET / "Range: bytes=0-" and serves bounded
 *  ranges, as its own player requests; yt-dlp's chunked HTTP download sends bounded ranges. */
internal fun platformRequestArguments(url: String): List<String> =
    if (Links.platform(url) == "Bilibili") listOf("--user-agent", "StreamPocket/${BuildConfig.VERSION_NAME} (Android)", "--http-chunk-size", "10M")
    else emptyList()

/** Facebook serves its mobile layout to the WebView's mobile User-Agent, which yt-dlp's Facebook
 *  extractor cannot parse ("Cannot parse data", e.g. every Reel). The saved cookies are still used;
 *  only the User-Agent override is dropped so yt-dlp requests the desktop page it parses.
 *  Bilibili keeps the app's real name from [platformRequestArguments], signed in or not. */
internal fun sessionUserAgentArguments(site: LoginSite, userAgent: String): List<String> =
    if (site == LoginSite.FACEBOOK || site == LoginSite.BILIBILI) emptyList() else listOf("--user-agent", userAgent)

internal fun inspectAsPlaylist(url: String, requested: Boolean): Boolean {
    if (!requested) return false
    // An explicit story link denotes that item, not every current story by the account.
    val path = runCatching { java.net.URI(url).path }.getOrDefault("")
    return !(Links.platform(url) == "Instagram" && Regex("/stories/(?!highlights/)[^/]+/[0-9]+/?").matches(path))
}
