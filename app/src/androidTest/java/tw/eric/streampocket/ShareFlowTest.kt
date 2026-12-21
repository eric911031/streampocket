package tw.eric.streampocket

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.text.SpannableString
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ShareFlowTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val share get() = PlatformTest.REPORTED_BILIBILI_SHARE
    private val expected = "https://b23.tv/Wn2zqjO"
    private fun intent() = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, SpannableString(share) as CharSequence)
    private fun waitUntil(timeout: Long = 10000, test: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeout
        while (!test() && System.currentTimeMillis() < deadline) Thread.sleep(100)
        assertTrue("Timed out waiting for UI state", test())
    }
    private fun find(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString() == text) return node
        for (i in 0 until node.childCount) node.getChild(i)?.let { find(it, text)?.let { found -> return found } }
        return null
    }
    private fun click(text: String) {
        waitUntil(15000) { find(instrumentation.uiAutomation.rootInActiveWindow, text) != null }
        val node = find(instrumentation.uiAutomation.rootInActiveWindow, text)
        assertNotNull("Missing UI action: $text", node)
        assertTrue(node!!.performAction(AccessibilityNodeInfo.ACTION_CLICK) || node.parent?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
    }
    @Test fun styledAndroidShareAndDirectPasteAutomaticallyRemoveCaption() {
        ActivityScenario.launch<MainActivity>(intent()).use { scenario ->
            lateinit var vm: MainViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[MainViewModel::class.java] }
            waitUntil { vm.input == expected }
            scenario.onActivity {
                vm.editInput("something else")
                vm.editInput(share)
                assertEquals(expected, vm.input)
                assertNull(vm.selected)
            }
        }
    }
    @Test fun clipboardPasteButtonRemovesCaption() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var vm: MainViewModel
            scenario.onActivity {
                vm = ViewModelProvider(it)[MainViewModel::class.java]
                it.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("test", share))
            }
            instrumentation.waitForIdleSync()
            click("貼上")
            waitUntil { vm.input == expected }
        }
    }
    /** UI robustness test: a rejection is recorded as REJECTED, never as successful download. */
    @Test fun reportedShareParseRendersResultOrReadableErrorWithoutCrash() {
        ActivityScenario.launch<MainActivity>(intent()).use { scenario ->
            lateinit var vm: MainViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[MainViewModel::class.java] }
            waitUntil { vm.input == expected }
            instrumentation.waitForIdleSync()
            click("解析影片")
            waitUntil(270000) { !vm.inspecting && (vm.inspection != null || vm.error.isNotEmpty()) }
            assertEquals(expected, vm.input)
            assertFalse(vm.error.contains("ENGINE_INITIALIZATION"))
            assertEquals(LocalEngine.VERSION, vm.app.engine.version())
            val report = JSONObject().put("version", BuildConfig.VERSION_NAME).put("input", expected)
                .put("alive", true).put("parseStatus", if (vm.inspection != null) "PARSED" else "REJECTED")
                .put("displayedError", vm.error).put("planCount", vm.inspection?.media?.plans()?.size ?: 0)
            PlatformTest.save(context, "ReportedShare-UI", report)
            val export = context.getExternalFilesDir(null)!!
            File(export, "ReportedShare-UI.json").writeText(report.toString(2))
            val screenshot = instrumentation.uiAutomation.takeScreenshot()
            File(export, "reported-share.png").outputStream().use { screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            screenshot.recycle()
        }
    }
}
