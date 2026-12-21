package tw.eric.streampocket

import android.media.MediaPlayer
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

@RunWith(AndroidJUnit4::class)
class PipelineTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val engine get() = (context.applicationContext as PocketApp).engine
    private fun fixture(): File {
        val dir = File(context.cacheDir, "fixture").apply { mkdirs() }
        engine.ffmpegForTest(listOf("-y", "-f", "lavfi", "-i", "testsrc2=size=640x360:rate=24", "-f", "lavfi", "-i", "sine=frequency=440:sample_rate=44100",
            "-t", "4", "-c:v", "mpeg4", "-q:v", "4", "-c:a", "aac", "-movflags", "+faststart", File(dir, "sample.mp4").path))
        engine.ffmpegForTest(listOf("-y", "-i", File(dir, "sample.mp4").path, "-map", "0:v", "-map", "0:a", "-c", "copy", "-seg_duration", "1", "-f", "dash", File(dir, "sample.mpd").path))
        return dir
    }
    @Test fun realDashSelectionMergeDecodePublishAndPlay() {
        val dir = fixture()
        FixtureServer(dir).use { server ->
            val url = "${server.base}/sample.mpd"
            val info = engine.inspect(url, "dash-info", false).media!!
            val plan = info.plans().first { !it.audioOnly }
            assertTrue(plan.merge); assertTrue(plan.selector.contains('+')); assertEquals(360, plan.height)
            var processing = false
            val output = engine.download(url, plan, File(context.cacheDir, "dash-download-${System.nanoTime()}"), "dash-download") { if (it.processing) processing = true }
            assertTrue("Must expose postprocessing stage", processing)
            engine.validate(output, plan, 4.0, "dash"); engine.decode(output, "dash")
            val player = MediaPlayer()
            try {
                player.setDataSource(output.path); player.prepare()
                assertTrue("Unexpected player duration: ${player.duration}", player.duration in 3800..4500)
                player.start()
                val playbackDeadline = System.currentTimeMillis() + 10000
                while (player.currentPosition == 0 && System.currentTimeMillis() < playbackDeadline) Thread.sleep(100)
                assertTrue("Playback position never advanced", player.currentPosition > 0)
            }
            finally { player.release() }
            val task = DownloadTask(url = url, title = "測試/影片:同名", platform = "Fixture", plan = plan, duration = 4.0, destination = "")
            val storage = OutputStorage(context)
            val a = storage.publish(output, task) {}
            val b = storage.publish(output, task.copy(id = "another-id")) {}
            assertNotEquals(a, b)
            assertEquals(output.length(), context.contentResolver.openAssetFileDescriptor(a, "r")!!.use { it.length })
            context.contentResolver.delete(a, null, null); context.contentResolver.delete(b, null, null)
            PlatformTest.save(context, "Pipeline", JSONObject().put("status", "PASS").put("fixture", "locally generated 4s MPEG4/AAC DASH")
                .put("selector", plan.selector).put("height", plan.height).put("actualBytes", output.length())
                .put("merge", processing).put("fullDecode", true).put("playback", true).put("mediaStore", true))
        }
    }
    @Test fun mp3ConversionAndFormatArgumentBinding() {
        FixtureServer(fixture()).use { server ->
            val info = engine.inspect("${server.base}/sample.mp4", "audio-info", false).media!!
            val plan = info.plans().first { it.container == "mp3" }
            val args = engine.arguments(info.url, plan, File(context.cacheDir, "audio"))
            assertEquals(plan.selector, args[args.indexOf("-f") + 1]); assertTrue(args.contains("192K"))
            val output = engine.download(info.url, plan, File(context.cacheDir, "audio"), "audio") {}
            assertEquals("mp3", output.extension)
            engine.validate(output, plan, 4.0, "audio"); engine.decode(output, "audio")
        }
    }
    @Test fun cancellationRetainsPartialAndResumeUsesRange() {
        val dir = fixture()
        FixtureServer(dir, slow = true).use { server ->
            val info = engine.inspect("${server.base}/sample.mp4", "resume-info", false).media!!
            val plan = info.plans().first { !it.audioOnly }
            val out = File(context.cacheDir, "resume-${System.nanoTime()}")
            val gotProgress = AtomicBoolean(false)
            val cancelled = AtomicBoolean(false)
            val worker = thread {
                try { engine.download(info.url, plan, out, "resume") { if (it.downloaded > 0) gotProgress.set(true) } }
                catch (_: InterruptedException) { cancelled.set(true) }
            }
            val deadline = System.currentTimeMillis() + 20000
            while (!gotProgress.get() && worker.isAlive && System.currentTimeMillis() < deadline) Thread.sleep(50)
            assertTrue("Expected actual downloaded bytes", gotProgress.get())
            engine.cancel("resume"); worker.join(15000)
            assertFalse(worker.isAlive); assertTrue(cancelled.get())
            assertTrue(out.listFiles().orEmpty().any { it.name.endsWith(".part") && it.length() > 0 })
            val output = engine.download(info.url, plan, out, "resume") {}
            assertTrue(server.rangeStart.get() > 0)
            engine.validate(output, plan, 4.0, "resume"); engine.decode(output, "resume")
        }
    }
    @Test fun interruptedTaskRecoversPausedAndNoSensitiveDiagnostics() {
        val app = context.applicationContext as PocketApp
        val info = MediaInfo("https://example.org/test?token=SECRET", "Test", "", "Fixture", "", 4.0, emptyList())
        val plan = DownloadPlan("1", "mp4", 360, 24.0, "mpeg4/aac", SizeEstimate(100), false)
        app.store.enqueue(info, plan)
        val task = app.store.tasks.value.last()
        app.store.update(task.id) { it.copy(state = TaskState.DOWNLOADING) }
        val reloaded = TaskStore(context)
        assertEquals(TaskState.PAUSED, reloaded.tasks.value.last().state)
        assertFalse(reloaded.diagnostic().contains("SECRET"))
        app.store.update(task.id) { it.copy(state = TaskState.CANCELLED) }
    }
    @Test fun insufficientSpaceFailsBeforeTransfer() {
        try {
            OutputStorage(context).ensureSpace(DownloadPlan("1", "mp4", 360, 24.0, "", SizeEstimate(100_000_000_000L), true))
            fail("Must reject oversized transfer")
        } catch (e: IllegalStateException) { assertTrue(e.message!!.contains("空間不足")) }
    }
    @Test fun recordNativeComponentBuild() {
        val version = engine.ffmpegForTest(listOf("-version"))
        assertTrue(version.contains("ffmpeg version"))
        PlatformTest.save(context, "NativeComponents", JSONObject().put("ffmpeg", version).put("engine", engine.version()))
    }
}

/** Local test origin with real HTTP bytes and Range support, used only in tests. */
internal class FixtureServer(private val root: File, private val slow: Boolean = false) : AutoCloseable {
    @Volatile var receivedCookieHeader = false
        private set
    private val server = ServerSocket(0)
    val base = "http://127.0.0.1:${server.localPort}"
    val rangeStart = AtomicLong(0)
    @Volatile private var closed = false
    private val accept = thread(isDaemon = true) {
        while (!closed) runCatching { val socket = server.accept(); thread(isDaemon = true) { runCatching { serve(socket) }; socket.close() } }
    }
    private fun serve(socket: Socket) {
        val reader = socket.getInputStream().bufferedReader()
        val request = reader.readLine() ?: return
        val parts = request.split(' ')
        val headers = mutableMapOf<String, String>()
        while (true) { val line = reader.readLine() ?: break; if (line.isEmpty()) break; headers[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim() }
        if (headers.containsKey("cookie")) receivedCookieHeader = true
        val path = java.net.URI(parts[1]).path.removePrefix("/")
        val file = File(root, path)
        val out = socket.getOutputStream()
        if (!file.isFile || file.canonicalFile.parentFile != root.canonicalFile) { out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n\r\n".toByteArray()); return }
        val start = headers["range"]?.substringAfter("bytes=")?.substringBefore('-')?.toLongOrNull() ?: 0
        rangeStart.updateAndGet { maxOf(it, start) }
        val mime = when (file.extension) { "mpd" -> "application/dash+xml"; "mp4" -> "video/mp4"; "m4s" -> "video/iso.segment"; else -> "application/octet-stream" }
        val status = if (start > 0) "206 Partial Content" else "200 OK"
        out.write(("HTTP/1.1 $status\r\nContent-Type: $mime\r\nContent-Length: ${file.length() - start}\r\nAccept-Ranges: bytes\r\n" +
            (if (start > 0) "Content-Range: bytes $start-${file.length()-1}/${file.length()}\r\n" else "") + "Connection: close\r\n\r\n").toByteArray())
        if (parts[0] == "HEAD") return
        file.inputStream().use { input ->
            input.skip(start); val buffer = ByteArray(if (slow) 4096 else 65536)
            while (true) { val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n); out.flush(); if (slow) Thread.sleep(40) }
        }
    }
    override fun close() { closed = true; server.close(); accept.join(1000) }
}
