package tw.eric.streampocket

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class AuthenticatedProbeTest {
    @Test fun scopedSourceDiagnostics() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        LocalEngine(context).initialize()
        val base = File(context.noBackupFilesDir, "youtubedl-android")
        val python = File(base, "packages/python/usr")
        val script = File(context.cacheDir, "authenticated-probe-test.py")
        script.writeText(instrumentation.context.assets.open("authenticated_probe.py").bufferedReader().use { it.readText() })
        try {
            for (site in LoginSite.entries) {
                val requested = InstrumentationRegistry.getArguments().getString("site")
                if (requested != null && requested != site.name) continue
                val session = SessionVault(context, site).load() ?: error("Saved login required: ${site.name}")
                val process = ProcessBuilder(File(context.applicationInfo.nativeLibraryDir, "libpython.so").path,
                    script.path, File(base, "yt-dlp/yt-dlp").path).apply {
                    environment().putAll(mapOf("LD_LIBRARY_PATH" to "$python/lib:$base/packages/ffmpeg/usr/lib",
                        "SSL_CERT_FILE" to "$python/etc/tls/cert.pem", "PYTHONHOME" to python.path,
                        "HOME" to context.noBackupFilesDir.path, "TMPDIR" to context.cacheDir.path))
                }.start()
                val secret = session.json(site).toString().toByteArray()
                try { process.outputStream.use { it.write(secret) } } finally { secret.fill(0) }
                try {
                    check(process.waitFor(150, TimeUnit.SECONDS)) { "Diagnostic timeout" }
                    check(process.exitValue() == 0) { "Diagnostic failed; raw output withheld" }
                    val report = JSONObject(process.inputStream.bufferedReader().readText())
                    PlatformTest.save(context, "Source-Diagnostic-${site.name}", report)
                } finally { process.destroyForcibly() }
            }
        } finally { script.delete() }
    }
}
