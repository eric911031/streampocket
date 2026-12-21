package tw.eric.streampocket

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import java.io.File

@RunWith(AndroidJUnit4::class)
class ServiceTest {
    @Test fun queueConcurrencyWifiPauseResumeAndCompletion() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val app = instrumentation.targetContext.applicationContext as PocketApp
        val before = app.store.preferences.value
        val fixture = File(app.cacheDir, "fixture/sample.mp4")
        assertTrue("Run PipelineTest before ServiceTest", fixture.isFile)
        fun shell(command: String) { instrumentation.uiAutomation.executeShellCommand(command).close() }
        val ids = mutableListOf<String>()
        try {
            app.store.save(before.copy(concurrent = 1, wifiOnly = true, destination = ""))
            ActivityScenario.launch(MainActivity::class.java).use {
                FixtureServer(fixture.parentFile!!, slow = true).use { server ->
                    val media = app.engine.inspect("${server.base}/sample.mp4", "service-info", false).media!!
                    val plan = media.plans().first { !it.audioOnly }
                    assertTrue(app.store.enqueue(media, plan))
                    ids += app.store.tasks.value.last().id
                    assertFalse("Duplicate task rejected", app.store.enqueue(media, plan))
                    assertTrue(app.store.enqueue(media.copy(url = media.url + "?second=1", title = "Second test"), plan))
                    ids += app.store.tasks.value.last().id
                    shell("svc wifi disable")
                    Thread.sleep(1500)
                    instrumentation.runOnMainSync { DownloadService.start(app) }
                    waitUntil(15000) { app.store.tasks.value.filter { it.id in ids }.all { it.state == TaskState.WAITING } }
                    shell("svc wifi enable")
                    waitUntil(20000) { app.store.tasks.value.any { it.id == ids[0] && it.state == TaskState.DOWNLOADING } }
                    assertTrue(app.store.tasks.value.first { it.id == ids[1] }.state in setOf(TaskState.WAITING, TaskState.QUEUED))
                    DownloadService.control(app, ids[0], "pause")
                    waitUntil(5000) { app.store.tasks.value.first { it.id == ids[0] }.state == TaskState.PAUSED }
                    Thread.sleep(800)
                    instrumentation.runOnMainSync { DownloadService.control(app, ids[0], "resume") }
                    waitUntil(60000) { app.store.tasks.value.filter { it.id in ids }.all { it.state == TaskState.COMPLETE } }
                    app.store.tasks.value.filter { it.id in ids }.forEach { task ->
                        assertTrue(task.uri.startsWith("content://")); assertTrue(task.total > 0)
                    }
                    PlatformTest.save(app, "Service", JSONObject().put("status", "PASS").put("wifiWaiting", true)
                        .put("concurrency", 1).put("duplicateRejected", true).put("pauseResume", true).put("completed", ids.size))
                }
            }
        } finally { shell("svc wifi enable"); app.store.save(before) }
    }
    private fun waitUntil(timeout: Long, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeout
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(100)
        assertTrue("Timed out waiting for task state", condition())
    }
}
