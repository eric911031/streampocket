package tw.eric.streampocket

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.nio.file.Files

class OutputStorage(private val context: Context) {
    fun directory(id: String) = File(context.noBackupFilesDir, "transfers/$id")
    fun ensureSpace(plan: DownloadPlan) {
        val required = ((plan.size.bytes ?: 128L * 1024 * 1024) * (if (plan.merge || plan.convertAudio) 4 else 2)) + 128L * 1024 * 1024
        check(context.noBackupFilesDir.usableSpace >= required) { "儲存空間不足" }
    }
    fun publish(file: File, task: DownloadTask, allocated: (Uri) -> Unit): Uri {
        val resolver = context.contentResolver
        val name = "${Links.filename(task.title)}_${task.id.take(8)}.${file.extension}"
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension)
            ?: if (task.plan.audioOnly) "audio/${file.extension}" else "video/${file.extension}"
        val mediaStore = task.destination.isEmpty()
        val uri = if (mediaStore) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/拾流")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("storage permission")
        } else {
            val folder = DocumentFile.fromTreeUri(context, Uri.parse(task.destination)) ?: error("storage permission")
            check(folder.canWrite()) { "storage permission" }
            folder.createFile(mime, name)?.uri ?: error("storage permission")
        }
        try {
            allocated(uri)
            val copied = resolver.openOutputStream(uri, "w")?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: error("storage permission")
            check(copied == file.length()) { "INCOMPLETE_COPY" }
            if (mediaStore) check(resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null) == 1)
            return uri
        } catch (e: Exception) {
            runCatching { resolver.delete(uri, null, null) }; throw e
        }
    }
    fun removeTemp(id: String) { directory(id).deleteRecursively() }
    fun removeFinishedTemps(tasks: List<DownloadTask>) {
        tasks.filter { it.state == TaskState.COMPLETE || it.state == TaskState.CANCELLED }
            .forEach { removeTemp(it.id) }
    }
    fun usage(): StorageUsage = StorageUsage(
        treeBytes(File(context.noBackupFilesDir, "youtubedl-android")),
        treeBytes(File(context.noBackupFilesDir, "transfers")),
        treeBytes(File(context.cacheDir, "image_cache")))
}

data class StorageUsage(val engine: Long, val transfers: Long, val thumbnails: Long)
internal fun treeBytes(directory: File): Long {
    // Native packages contain aliases to the same libraries; do not count or follow symlinks.
    // File.length/listFiles tolerate transfers disappearing while the service cleans up.
    return directory.walkTopDown().onEnter { !Files.isSymbolicLink(it.toPath()) }
        .filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }.sumOf { it.length() }
}
