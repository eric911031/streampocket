package tw.eric.streampocket

import android.content.Intent
import android.media.MediaPlayer
import android.net.Uri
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

/** Opt-in real-phone acceptance; preserves settings and leaves its successful UI download for review. */
@RunWith(AndroidJUnit4::class)
class BilibiliAcceptanceTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private fun waitUntil(timeout: Long, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeout
        while (!predicate() && System.currentTimeMillis() < deadline) Thread.sleep(100)
        assertTrue("Acceptance step timed out", predicate())
    }
    private fun find(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString() == text) return node
        for (i in 0 until node.childCount) find(node.getChild(i), text)?.let { return it }
        return null
    }
    private fun click(text: String) {
        try { waitUntil(15000) { find(instrumentation.uiAutomation.rootInActiveWindow, text) != null } }
        catch (e: AssertionError) {
            val root = instrumentation.uiAutomation.rootInActiveWindow
            val report = JSONObject().put("package", root?.packageName).put("wanted", text)
            if (root?.packageName?.toString() == context.packageName) {
                val labels = mutableListOf<String>()
                fun collect(node: AccessibilityNodeInfo) {
                    node.text?.toString()?.let { labels += it.replace(Regex("https?://\\S+"), "[URL]") }
                    for (i in 0 until node.childCount) node.getChild(i)?.let { collect(it) }
                }
                collect(root)
                report.put("labels", org.json.JSONArray(labels))
                val bitmap = instrumentation.uiAutomation.takeScreenshot()
                File(context.getExternalFilesDir(null), "bilibili-ui-debug.png").outputStream().use {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
                bitmap.recycle()
            }
            PlatformTest.save(context, "Bilibili-UI-Diagnostic", report)
            throw e
        }
        var node = find(instrumentation.uiAutomation.rootInActiveWindow, text)
        while (node != null) {
            if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            node = node.parent
        }
        fail("UI action unavailable: $text")
    }
    @Test fun reportedShareUiDownload360p() {
        val app = context.applicationContext as PocketApp
        assertTrue("Do not interfere with existing active transfers", app.store.tasks.value.none {
            it.state in activeStates || it.state in setOf(TaskState.QUEUED, TaskState.WAITING)
        })
        val existing = app.store.tasks.value.map { it.id }.toSet()
        val intent = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, PlatformTest.REPORTED_BILIBILI_SHARE)
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            lateinit var vm: MainViewModel
            scenario.onActivity { vm = ViewModelProvider(it)[MainViewModel::class.java] }
            waitUntil(10000) { vm.input == "https://b23.tv/Wn2zqjO" }
            instrumentation.waitForIdleSync()
            click("解析影片")
            waitUntil(270000) { !vm.inspecting && (vm.inspection != null || vm.error.isNotEmpty()) }
            assertEquals("", vm.error)
            val media = vm.inspection!!.media!!
            val plan = media.plans().first { it.height == 360 && it.container == "mp4" && it.codecs.startsWith("avc") }
            scenario.onActivity { vm.selected = plan }
            instrumentation.waitForIdleSync()
            click("下載")
            waitUntil(15000) { app.store.tasks.value.any { it.id !in existing } }
            val id = app.store.tasks.value.first { it.id !in existing }.id
            waitUntil(600000) { app.store.tasks.value.first { it.id == id }.state in setOf(TaskState.COMPLETE, TaskState.FAILED) }
            val task = app.store.tasks.value.first { it.id == id }
            assertEquals("Download failed: ${task.errorCode}", TaskState.COMPLETE, task.state)
            assertEquals(plan, task.plan)
            val uri = Uri.parse(task.uri)
            val copy = File(context.cacheDir, "bilibili-acceptance.mp4")
            try {
                context.contentResolver.openInputStream(uri)!!.use { input -> copy.outputStream().use { input.copyTo(it) } }
                val probe = app.engine.validate(copy, plan, media.duration, "acceptance")
                app.engine.decode(copy, "acceptance")
                val player = MediaPlayer()
                try {
                    player.setDataSource(context, uri); player.prepare(); player.start(); Thread.sleep(800)
                    assertTrue(player.isPlaying || player.currentPosition > 0)
                } finally { player.release() }
                PlatformTest.save(context, "Bilibili-UI-Download", JSONObject().put("status", "PASS")
                    .put("version", BuildConfig.VERSION_NAME).put("cleanInput", vm.input).put("selected", plan.json())
                    .put("actualBytes", copy.length()).put("probe", probe).put("publishedUri", task.uri)
                    .put("captionRemoved", true).put("downloadButtonUsed", true).put("taskState", task.state.name))
                val bitmap = instrumentation.uiAutomation.takeScreenshot()
                File(context.getExternalFilesDir(null), "bilibili-complete.png").outputStream().use {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
                bitmap.recycle()
            } finally { copy.delete() }
        }
    }
    @Test fun multiplePartsAndMobileUrl() {
        val engine = LocalEngine(context)
        val collection = engine.inspect("https://www.bilibili.com/video/BV1bK411W797", "bili-parts", true)
        assertTrue(collection.entries.size > 1)
        val part2 = collection.entries.first { it.url.endsWith("?p=2") }
        val mobile = engine.inspect(part2.url.replace("www.bilibili.com", "m.bilibili.com"), "bili-mobile", false).media!!
        assertTrue(mobile.url.endsWith("?p=2"))
        assertTrue(mobile.plans().any { !it.audioOnly && it.expectAudio })
        PlatformTest.save(context, "Bilibili-MultipleParts", JSONObject().put("status", "PASS")
            .put("entryCount", collection.entries.size).put("selectedPart", mobile.url).put("title", mobile.title)
            .put("duration", mobile.duration).put("downloadVerified", false))
    }
}
