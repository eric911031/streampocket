package tw.eric.streampocket

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import coil.imageLoader
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import java.nio.file.Files

@RunWith(AndroidJUnit4::class)
class StorageTest {
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as PocketApp
    private val plan = DownloadPlan("test", "mp4", 360, 24.0, "mpeg4/aac", SizeEstimate(4096, false), false)
    @Test fun usageDoesNotCountLibraryAliasesOrFollowDirectoryLoops() {
        val root = File(app.cacheDir, "usage-${UUID.randomUUID()}").apply { mkdirs() }
        val file = File(root, "library.so").apply { writeBytes(ByteArray(8192)) }
        val alias = File(root, "alias.so").toPath()
        val loop = File(root, "loop").toPath()
        try {
            Files.createSymbolicLink(alias, file.toPath())
            Files.createSymbolicLink(loop, root.toPath())
            assertEquals(8192L, treeBytes(root))
        } finally {
            Files.deleteIfExists(alias); Files.deleteIfExists(loop); root.deleteRecursively()
        }
    }
    @Test fun finishedCleanupPreservesResumableAndUnknownData() {
        val storage = OutputStorage(app)
        val tasks = listOf(TaskState.COMPLETE, TaskState.CANCELLED, TaskState.PAUSED, TaskState.FAILED, TaskState.DOWNLOADING).map {
            DownloadTask(url = "https://example.org/test", title = "Cleanup test", platform = "Fixture", plan = plan, duration = 4.0, destination = "", state = it)
        }
        val unknown = UUID.randomUUID().toString()
        val ids = tasks.map { it.id } + unknown
        try {
            ids.forEach { id -> File(storage.directory(id).apply { mkdirs() }, "video.part").writeBytes(ByteArray(4096)) }
            storage.removeFinishedTemps(tasks)
            tasks.forEach { task -> assertEquals(task.state !in setOf(TaskState.COMPLETE, TaskState.CANCELLED), storage.directory(task.id).exists()) }
            assertTrue(storage.directory(unknown).exists())
        } finally { ids.forEach(storage::removeTemp) }
    }
    @Test fun cancellingDormantTaskReclaimsPartialWithoutTouchingOtherTask() {
        val storage = OutputStorage(app)
        val media = MediaInfo("https://example.org/${UUID.randomUUID()}", "Storage test", "", "Fixture", "", 4.0, emptyList())
        assertTrue(app.store.enqueue(media, plan))
        val id = app.store.tasks.value.last().id
        val otherId = UUID.randomUUID().toString()
        try {
            app.store.update(id) { it.copy(state = TaskState.PAUSED) }
            File(storage.directory(id).apply { mkdirs() }, "video.part").writeBytes(ByteArray(8192))
            File(storage.directory(otherId).apply { mkdirs() }, "keep.part").writeBytes(ByteArray(2048))
            DownloadService.control(app, id, "cancel")
            assertEquals(TaskState.CANCELLED, app.store.tasks.value.first { it.id == id }.state)
            assertFalse(storage.directory(id).exists())
            assertEquals(2048, File(storage.directory(otherId), "keep.part").length().toInt())
        } finally { storage.removeTemp(id); storage.removeTemp(otherId) }
    }
    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    @Test fun thumbnailCacheIsBoundedAndCanBeCleared() {
        val cache = app.imageLoader.diskCache!!
        assertEquals(16L * 1024 * 1024, cache.maxSize)
        cache.openEditor("storage-test")!!.apply {
            File(data.toString()).writeBytes(ByteArray(1024))
            commit()
        }
        assertNotNull(cache.openSnapshot("storage-test")?.also { it.close() })
        cache.clear()
        assertNull(cache.openSnapshot("storage-test"))
    }
}
