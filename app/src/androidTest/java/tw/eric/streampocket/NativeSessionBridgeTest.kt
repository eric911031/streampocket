package tw.eric.streampocket

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class NativeSessionBridgeTest {
    @Test fun bundledYtdlpParsesWithCredentialPipeWithoutSendingCookiesToOtherHosts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        LocalEngine(context).initialize()
        val fixture = File(context.cacheDir, "fixture/sample.mp4")
        assertTrue("Run PipelineTest first", fixture.exists())
        val base = File(context.noBackupFilesDir, "youtubedl-android")
        val python = File(base, "packages/python/usr")
        FixtureServer(fixture.parentFile!!).use { server ->
            val process = ProcessBuilder(File(context.applicationInfo.nativeLibraryDir, "libpython.so").path,
                File(base, "session-runner.py").path, File(base, "yt-dlp/yt-dlp").path,
                "--ignore-config", "--quiet", "--no-warnings", "--dump-single-json", "--skip-download", "--", "${server.base}/sample.mp4").apply {
                environment().putAll(mapOf("LD_LIBRARY_PATH" to "$python/lib:${base}/packages/ffmpeg/usr/lib",
                    "SSL_CERT_FILE" to "$python/etc/tls/cert.pem", "PYTHONHOME" to python.path,
                    "HOME" to context.noBackupFilesDir.path, "TMPDIR" to context.cacheDir.path))
            }.start()
            val synthetic = JSONObject().put("domain", "facebook.com").put("cookies", JSONObject()
                .put("c_user", "synthetic-test").put("xs", "synthetic-only-secret"))
            process.outputStream.use { it.write(synthetic.toString().toByteArray()) }
            val output = process.inputStream.bufferedReader().readLines()
            assertEquals("Native session bridge failed", 0, process.waitFor())
            val publicOutput = output.filterNot { it.startsWith("SPAUTH:") }.joinToString("\n")
            val data = JSONObject(publicOutput)
            assertTrue(data.optJSONArray("formats")!!.length() > 0)
            assertTrue(output.any { it.startsWith("SPAUTH:") })
            assertFalse(publicOutput.contains("synthetic-only-secret"))
            assertFalse("Scoped Facebook cookies leaked to local media server", server.receivedCookieHeader)
        }
        PlatformTest.save(context, "Native-Session-Bridge", JSONObject().put("status", "PASS")
            .put("nativeYtdlp", true).put("scopedCookies", true).put("jsonOutputSeparateFromCredentials", true))
    }
}
