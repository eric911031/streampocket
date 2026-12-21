package tw.eric.streampocket

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import java.io.File

@RunWith(AndroidJUnit4::class)
class FreshInstallTest {
    @Test fun unpackAndExecuteRuntimeWithoutExistingPackages() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as PocketApp
        val packages = File(app.noBackupFilesDir, "youtubedl-android/packages")
        if (InstrumentationRegistry.getArguments().getString("expectFresh") == "true") {
            assertFalse("This test must start on a clean test installation", packages.exists())
        }
        assertEquals(LocalEngine.VERSION, app.engine.version())
        assertTrue(app.engine.ffmpegForTest(listOf("-version")).contains("ffmpeg version"))
        assertTrue(File(packages, "python/usr/lib").isDirectory)
        assertTrue(File(packages, "ffmpeg/usr/lib").isDirectory)
        PlatformTest.save(app, "FreshInstall", JSONObject().put("status", "PASS")
            .put("version", BuildConfig.VERSION_NAME).put("freshRequired", InstrumentationRegistry.getArguments().getString("expectFresh") == "true")
            .put("device", "${android.os.Build.MODEL} Android ${android.os.Build.VERSION.RELEASE}").put("engine", app.engine.version()))
    }
}
