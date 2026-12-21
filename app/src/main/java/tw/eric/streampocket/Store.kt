package tw.eric.streampocket

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache

enum class TaskState(val label: String) {
    QUEUED("排隊等待"), WAITING("等待網路"), DOWNLOADING("正在下載"), PROCESSING("正在合併／轉換影音"),
    VERIFYING("正在檢查檔案"), SAVING("正在儲存"), PAUSED("已暫停"), COMPLETE("已完成"), FAILED("下載失敗"), CANCELLED("已取消")
}
val activeStates = setOf(TaskState.DOWNLOADING, TaskState.PROCESSING, TaskState.VERIFYING, TaskState.SAVING)
data class DownloadTask(
    val id: String = UUID.randomUUID().toString(), val url: String, val title: String, val platform: String,
    val plan: DownloadPlan, val duration: Double?, val destination: String,
    val state: TaskState = TaskState.QUEUED, val progress: Float = -1f, val downloaded: Long = 0,
    val total: Long = 0, val speed: Long = 0, val eta: Long = -1,
    val message: String = "", val errorCode: String = "", val uri: String = "", val attempts: Int = 0,
    val retryAt: Long = 0, val created: Long = System.currentTimeMillis()
) {
    fun json() = JSONObject().put("id", id).put("url", url).put("title", title).put("platform", platform).put("plan", plan.json())
        .put("duration", duration ?: JSONObject.NULL).put("destination", destination).put("state", state.name)
        .put("progress", progress).put("downloaded", downloaded).put("total", total).put("speed", speed).put("eta", eta)
        .put("message", message).put("errorCode", errorCode).put("uri", uri).put("attempts", attempts).put("retryAt", retryAt).put("created", created)
    companion object {
        fun parse(j: JSONObject) = DownloadTask(j.getString("id"), j.getString("url"), j.getString("title"), j.getString("platform"),
            DownloadPlan.parse(j.getJSONObject("plan")), j.number("duration"), j.optString("destination"), TaskState.valueOf(j.getString("state")),
            j.optDouble("progress", -1.0).toFloat(), j.optLong("downloaded"), j.optLong("total"), j.optLong("speed"), j.optLong("eta", -1),
            j.optString("message"), j.optString("errorCode"), j.optString("uri"), j.optInt("attempts"), j.optLong("retryAt"), j.optLong("created"))
    }
}
data class Preferences(val destination: String = "", val wifiOnly: Boolean = false, val concurrent: Int = 2,
    val format: String = "MP4", val quality: Int = 0, val notifications: Boolean = true, val theme: String = "系統")

class TaskStore(private val context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "tasks.json"))
    private val mutable = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = mutable
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    val preferences = MutableStateFlow(Preferences(prefs.getString("destination", "")!!, prefs.getBoolean("wifi", false),
        prefs.getInt("concurrent", 2), prefs.getString("format", "MP4")!!, prefs.getInt("quality", 0), prefs.getBoolean("notify", true), prefs.getString("theme", "系統")!!))
    init {
        mutable.value = runCatching { JSONArray(file.openRead().bufferedReader().use { it.readText() }).objects().map { DownloadTask.parse(it) } }.getOrDefault(emptyList())
        mutable.value = mutable.value.map {
            if (it.state in activeStates || it.state == TaskState.QUEUED || it.state == TaskState.WAITING) {
                if (it.uri.isNotEmpty()) runCatching { context.contentResolver.delete(Uri.parse(it.uri), null, null) }
                it.copy(state = TaskState.PAUSED, uri = "", message = "程式或系統曾中斷，按繼續可恢復；部分來源會重新下載。")
            } else it
        }
        persist()
    }
    @Synchronized private fun persist() {
        val stream = file.startWrite()
        try { stream.write(JSONArray(mutable.value.map { it.json() }).toString().toByteArray()); file.finishWrite(stream) }
        catch (e: Exception) { file.failWrite(stream); throw e }
    }
    @Synchronized fun update(id: String, block: (DownloadTask) -> DownloadTask) {
        mutable.value = mutable.value.map { if (it.id == id) block(it) else it }
        persist()
    }
    @Synchronized fun enqueue(media: MediaInfo, plan: DownloadPlan): Boolean {
        if (mutable.value.any { it.url == media.url && it.plan == plan && it.state !in setOf(TaskState.COMPLETE, TaskState.FAILED, TaskState.CANCELLED) }) return false
        mutable.value = mutable.value + DownloadTask(url = media.url, title = media.title, platform = media.platform,
            plan = plan, duration = media.duration, destination = preferences.value.destination)
        persist(); return true
    }
    @Synchronized fun save(p: Preferences) {
        preferences.value = p
        prefs.edit().putString("destination", p.destination).putBoolean("wifi", p.wifiOnly).putInt("concurrent", p.concurrent)
            .putString("format", p.format).putInt("quality", p.quality).putBoolean("notify", p.notifications).putString("theme", p.theme).apply()
    }
    fun diagnostic(): String = "拾流 ${BuildConfig.VERSION_NAME}\nAndroid ${android.os.Build.VERSION.RELEASE}\nyt-dlp ${LocalEngine.VERSION}\n" +
        tasks.value.takeLast(20).joinToString("\n") { "${it.platform.replace(Regex("[^A-Za-z0-9:_ -]"), "").take(40)} | ${it.state} | ${it.errorCode} | ${it.plan.container} ${it.plan.height}p" }
}
class PocketApp : Application(), ImageLoaderFactory {
    lateinit var store: TaskStore; private set
    lateinit var engine: LocalEngine; private set
    override fun onCreate() {
        super.onCreate()
        store = TaskStore(this)
        // No transfers are running when the process starts. Keep paused/failed parts for retry.
        OutputStorage(this).removeFinishedTemps(store.tasks.value)
        engine = LocalEngine(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("downloads", "下載進度", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel("results", "下載結果", NotificationManager.IMPORTANCE_DEFAULT))
    }
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .diskCache {
            DiskCache.Builder().directory(File(cacheDir, "image_cache"))
                .maxSizeBytes(16L * 1024 * 1024).build()
        }.build()
}
