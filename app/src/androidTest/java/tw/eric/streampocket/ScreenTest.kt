package tw.eric.streampocket

import android.graphics.Bitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import androidx.lifecycle.ViewModelProvider
import android.view.accessibility.AccessibilityNodeInfo
import org.junit.Assert.assertTrue

@RunWith(AndroidJUnit4::class)
class ScreenTest {
    @Test fun captureRenderedHome() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(MainActivity::class.java).use {
            instrumentation.waitForIdleSync()
            Thread.sleep(1500)
            val bitmap = instrumentation.uiAutomation.takeScreenshot()
            assertNotNull(bitmap)
            File(instrumentation.targetContext.filesDir, "home.png").outputStream().use { stream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }
            File(instrumentation.targetContext.getExternalFilesDir(null)!!, "home.png").outputStream().use { stream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }
            bitmap.recycle()
        }
    }
    @Test fun captureSettingsAndExportReports() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val vm = ViewModelProvider(activity)[MainViewModel::class.java]
                vm.tab = 2
            }
            instrumentation.waitForIdleSync()
            Thread.sleep(1500)
            val bitmap = instrumentation.uiAutomation.takeScreenshot()
            assertNotNull(bitmap)
            val export = instrumentation.targetContext.getExternalFilesDir(null)!!
            File(export, "settings.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            val automation = instrumentation.uiAutomation
            fun scrollable(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
                if (node.isScrollable) return node
                for (i in 0 until node.childCount) node.getChild(i)?.let { child -> scrollable(child)?.let { return it } }
                return null
            }
            fun findText(node: AccessibilityNodeInfo, text: String): AccessibilityNodeInfo? {
                if (node.text?.toString()?.contains(text) == true) return node
                for (i in 0 until node.childCount) node.getChild(i)?.let { child -> findText(child, text)?.let { return it } }
                return null
            }
            for (i in 0 until 5) {
                if (findText(automation.rootInActiveWindow, "清除縮圖快取") != null) break
                scrollable(automation.rootInActiveWindow)?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                Thread.sleep(400)
            }
            val button = findText(automation.rootInActiveWindow, "清除縮圖快取")
            assertNotNull("Storage action must be reachable", button)
            assertTrue(button!!.performAction(AccessibilityNodeInfo.ACTION_CLICK) || button.parent?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
            val deadline = System.currentTimeMillis() + 5000
            while (findText(automation.rootInActiveWindow, "已清除縮圖快取") == null && System.currentTimeMillis() < deadline) Thread.sleep(100)
            assertTrue(findText(automation.rootInActiveWindow, "已清除縮圖快取") != null)
            val storageImage = automation.takeScreenshot()
            File(export, "storage.png").outputStream().use { storageImage.compress(Bitmap.CompressFormat.PNG, 100, it) }
            storageImage.recycle()
            File(instrumentation.targetContext.filesDir, "test-results").listFiles()?.filter { it.extension == "json" }
                ?.forEach { it.copyTo(File(export, it.name), overwrite = true) }
        }
    }
}
