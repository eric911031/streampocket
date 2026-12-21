package tw.eric.streampocket

import android.content.Context
import android.media.MediaPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Opt-in live tests. An HTTP block is recorded as FAIL, never represented as verified support. */
@RunWith(AndroidJUnit4::class)
class PlatformTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    @Test fun youtube() = verify("YouTube", "https://www.youtube.com/watch?v=aqz-KE-bpKQ")
    @Test fun bilibili() = verify("Bilibili", "https://www.bilibili.com/video/BV13x41117TL")
    @Test fun bilibiliReportedShare() = verify("Bilibili-ReportedShare", Links.extract(REPORTED_BILIBILI_SHARE))
    @Test fun bilibiliPartTwo() = verify("Bilibili-PartTwo", "https://www.bilibili.com/video/BV1bK411W797?p=2")
    @Test fun facebook() = verify("Facebook", "https://www.facebook.com/radiokicksfm/videos/3676516585958356/")
    @Test fun facebookReportedShare() = verify("Facebook-ReportedShare", InstrumentationRegistry.getArguments().getString("facebookShareUrl") ?: "https://www.facebook.com/share/v/EXAMPLE/")
    @Test fun instagramReportedStory() = verify("Instagram-ReportedStory", InstrumentationRegistry.getArguments().getString("instagramStoryUrl") ?: "https://www.instagram.com/stories/example_user/3000000000000000003/")
    @Test fun instagram() = verify("Instagram", "https://www.instagram.com/tv/BkfuX9UB-eK/")
    @Test fun instagramSilentReel() = verify("Instagram-SilentReel", "https://www.instagram.com/reel/Chunk8-jurw/", true)
    @Test fun x() = verify("X", "https://x.com/TopHeroes_/status/2001950365332455490")
    @Test fun tiktok() = verify("TikTok", "https://www.tiktok.com/@patroxofficial/video/6742501081818877190")
    @Test fun threads() {
        val url = InstrumentationRegistry.getArguments().getString("threadsUrl")
        if (url.isNullOrBlank()) {
            save(context, "Threads", JSONObject().put("status", "NOT_TESTED").put("reason", "No authorized public video test URL supplied"))
            org.junit.Assume.assumeTrue("No verified Threads video fixture", false)
        } else verify("Threads", url)
    }
    private fun verify(platform: String, url: String, allowSilentSource: Boolean = false) {
        val engine = LocalEngine(context)
        val options = InstrumentationRegistry.getArguments()
        val selection = options.getString("videoHeight") ?: "lowest"
        val audio = options.getString("audioFormat")
        val reportName = "$platform-${audio ?: selection}"
        val report = JSONObject().put("platform", platform).put("url", url).put("engine", LocalEngine.VERSION)
            .put("appVersion", BuildConfig.VERSION_NAME)
            .put("timestamp", System.currentTimeMillis()).put("device", "Android ${android.os.Build.VERSION.RELEASE} ${android.os.Build.SUPPORTED_ABIS.joinToString()}")
        var stage = "initialize"
        try {
            report.put("savedLoginPresent", LoginSite.forUrl(url)?.let { SessionVault(context, it).load() != null } == true)
            assertEquals(LocalEngine.VERSION, engine.version())
            stage = "parse"
            val inspection = engine.inspect(url, "live-$platform", false)
            val info = inspection.media ?: error("Expected single media")
            val plans = info.plans().filter { if (audio != null) it.audioOnly else !it.audioOnly && (it.expectAudio || allowSilentSource) }
            report.put("metadataFormats", JSONArray(info.formats.map { JSONObject().put("id", it.id).put("vcodec", it.videoCodec).put("acodec", it.audioCodec).put("height", it.height) }))
            assertTrue("No audiovisual formats", plans.isNotEmpty())
            report.put("title", info.title).put("duration", info.duration).put("formats", JSONArray(plans.map { it.json() }))
            val requestedHeight = selection.toIntOrNull()
            val plan = when {
                audio != null -> plans.first { it.container == audio && (audio != "mp3" || it.convertAudio) }
                requestedHeight != null -> plans.first { it.height == requestedHeight && it.container == "mp4" }
                selection == "highest" -> plans.filter { it.container == "mp4" }.maxBy { it.height }
                else -> plans.filter { it.container == "mp4" }.minByOrNull { it.height } ?: plans.minBy { it.height }
            }
            report.put("selected", plan.json())
            stage = "download"
            save(context, reportName, report.put("status", "RUNNING").put("stage", stage))
            val folder = File(context.noBackupFilesDir, "live-tests/$platform-${System.nanoTime()}").apply { mkdirs() }
            var processing = false
            val file = engine.download(info.url, plan, folder, "live-$platform") { if (it.processing) processing = true }
            report.put("actualBytes", file.length())
            report.put("processingObserved", processing)
            stage = "verify"
            val probe = engine.validate(file, plan, info.duration, "live-$platform")
            report.put("probe", probe)
            report.put("hasAudio", probe.contains("Audio:")).put("hasVideo", probe.contains("Video:"))
            engine.decode(file, "live-$platform")
            stage = "playback"
            val player = MediaPlayer()
            try { player.setDataSource(file.path); player.prepare(); player.start(); Thread.sleep(800); assertTrue(player.isPlaying || player.currentPosition > 0) }
            finally { player.release() }
            stage = "publish"
            val task = DownloadTask(url = info.url, title = info.title, platform = platform, plan = plan, duration = info.duration, destination = "")
            val uri = OutputStorage(context).publish(file, task) {}
            assertEquals(file.length(), context.contentResolver.openInputStream(uri)!!.use { input -> var total = 0L; val buffer = ByteArray(65536); while (true) { val n = input.read(buffer); if (n < 0) break; total += n }; total })
            if (options.getString("keepOutput") == "true") {
                report.put("retainedInDownloads", true).put("outputUri", uri.toString())
            } else context.contentResolver.delete(uri, null, null)
            file.delete()
            report.put("status", "PASS").put("completedStage", stage)
        } catch (e: Throwable) {
            val f = Failures.classify(e.message.orEmpty())
            report.put("status", "FAIL").put("failedStage", stage).put("errorCode", f.code).put("reason", f.message)
            val summary = e.javaClass.simpleName + ": " + e.message.orEmpty()
                .replace(Regex("https?://\\S+"), "[URL]")
                .replace(Regex("(?i)(cookie|authorization|token|password)[^\\n]*"), "[REDACTED]").takeLast(2000)
            val authenticated = LoginSite.forUrl(url)?.let { SessionVault(context, it).isStored() } == true
            report.put("sanitizedError", if (authenticated) "Authenticated request: raw diagnostic omitted" else summary)
            Regex("HTTP(?: Error)?\\s+(\\d{3})", RegexOption.IGNORE_CASE).find(e.message.orEmpty())
                ?.groupValues?.get(1)?.toIntOrNull()?.let { report.put("httpStatus", it) }
            // Never attach the raw engine exception: it can contain signed CDN URLs.
            throw AssertionError("$platform $stage: ${f.code} — ${f.message}")
        } finally { save(context, reportName, report) }
    }
    companion object {
        const val REPORTED_BILIBILI_SHARE = "【【游戏王ocg】2026.10.13~10.18环境速览，FTK杀不完啊杀不完-哔哩哔哩】 https://b23.tv/Wn2zqjO"
        fun save(context: Context, name: String, report: JSONObject) {
            File(context.filesDir, "test-results").mkdirs()
            File(context.filesDir, "test-results/$name.json").writeText(report.toString(2))
            // Test-only export, with sanitized fields; available even for non-debuggable release APKs.
            context.getExternalFilesDir(null)?.let { File(it, "$name.json").writeText(report.toString(2)) }
        }
    }
}
