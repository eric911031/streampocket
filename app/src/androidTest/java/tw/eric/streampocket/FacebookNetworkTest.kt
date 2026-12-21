package tw.eric.streampocket

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class FacebookNetworkTest {
    @Test fun publicPageStructure() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        LocalEngine(context).initialize()
        val base = File(context.noBackupFilesDir, "youtubedl-android")
        val python = File(base, "packages/python/usr")
        val code = instrumentation.context.assets.open("facebook_probe.py").bufferedReader().use { it.readText() }
        val process = ProcessBuilder(File(context.applicationInfo.nativeLibraryDir, "libpython.so").path,
            "-c", code, File(base, "yt-dlp/yt-dlp").path).apply {
            environment().putAll(mapOf("LD_LIBRARY_PATH" to "$python/lib:${base}/packages/ffmpeg/usr/lib",
                "SSL_CERT_FILE" to "$python/etc/tls/cert.pem", "PYTHONHOME" to python.path,
                "HOME" to context.noBackupFilesDir.path, "TMPDIR" to context.cacheDir.path))
        }.start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor() == 0) { "Public-page diagnostic failed" }
        PlatformTest.save(context, "Facebook-PublicPage", JSONObject(output))
    }
}
