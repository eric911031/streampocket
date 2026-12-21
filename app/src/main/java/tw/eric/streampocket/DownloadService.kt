package tw.eric.streampocket

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.*
import java.util.concurrent.ConcurrentHashMap

class DownloadService : Service() {
    companion object {
        private val active = ConcurrentHashMap.newKeySet<String>()
        fun start(context: Context) = ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
        fun control(context: Context, id: String, action: String) {
            val app = context.applicationContext as PocketApp
            when (action) {
                "pause", "cancel" -> {
                    app.store.update(id) { it.copy(state = if (action == "pause") TaskState.PAUSED else TaskState.CANCELLED, speed = 0, eta = -1) }
                    app.engine.cancel(id); app.engine.cancel("probe-$id")
                    // A paused/failed task may have no service job to run its finally cleanup.
                    if (action == "cancel" && id !in active) {
                        OutputStorage(context).removeTemp(id)
                        app.engine.clearCancellation(id); app.engine.clearCancellation("probe-$id")
                    }
                }
                "resume" -> { app.store.update(id) { it.copy(state = TaskState.QUEUED, message = "", errorCode = "", attempts = 0, retryAt = 0) }; start(context) }
            }
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val app get() = application as PocketApp
    private val store get() = app.store
    private lateinit var storage: OutputStorage
    private var loop: Job? = null
    private var wake: PowerManager.WakeLock? = null
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate(); storage = OutputStorage(this)
        startForeground(1, notification("準備下載佇列"), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "StreamPocket:download").apply { acquire(6 * 3600 * 1000L) }
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (loop?.isActive != true) loop = scope.launch {
            while (isActive) {
                val connected = allowedNetwork()
                if (!connected) store.tasks.value.filter { it.id in active && it.state in setOf(TaskState.DOWNLOADING, TaskState.QUEUED) }.forEach { t ->
                    store.update(t.id) { it.copy(state = TaskState.WAITING, message = "等待符合設定的網路；部分協定需重新下載。", speed = 0) }
                    app.engine.cancel(t.id)
                }
                if (connected) {
                    val candidates = store.tasks.value.filter { it.id !in active && it.state in setOf(TaskState.QUEUED, TaskState.WAITING) && it.retryAt <= System.currentTimeMillis() }
                    candidates.take((store.preferences.value.concurrent - active.size).coerceAtLeast(0)).forEach { t ->
                        active += t.id
                        store.update(t.id) { it.copy(state = TaskState.DOWNLOADING, message = "", speed = 0) }
                        scope.launch(Dispatchers.IO) { transfer(t) }
                    }
                } else store.tasks.value.filter { it.state == TaskState.QUEUED }.forEach { t ->
                    store.update(t.id) { it.copy(state = TaskState.WAITING, message = if (store.preferences.value.wifiOnly) "等待 Wi-Fi 連線" else "等待網路連線") }
                }
                val pending = store.tasks.value.count { it.state in activeStates || it.state in setOf(TaskState.QUEUED, TaskState.WAITING) }
                if (pending == 0 && active.isEmpty()) { stopSelf(); break }
                getSystemService(NotificationManager::class.java).notify(1, notification("${active.size} 項執行中 · $pending 項待完成"))
                delay(1000)
            }
        }
        return START_NOT_STICKY
    }
    private fun state(id: String) = store.tasks.value.firstOrNull { it.id == id }?.state
    private fun transfer(task: DownloadTask) {
        try {
            if (state(task.id) != TaskState.DOWNLOADING) return
            storage.ensureSpace(task.plan)
            val output = app.engine.download(task.url, task.plan, storage.directory(task.id), task.id) { p ->
                store.update(task.id) { current ->
                    if (current.state !in activeStates) current else current.copy(
                        state = if (p.processing) TaskState.PROCESSING else TaskState.DOWNLOADING,
                        progress = p.percent, downloaded = p.downloaded, total = p.total, speed = p.speed, eta = p.eta)
                }
                if (storage.directory(task.id).usableSpace < 32L * 1024 * 1024) {
                    store.update(task.id) { it.copy(state = TaskState.FAILED, message = "儲存空間不足。", errorCode = "STORAGE_FULL") }
                    app.engine.cancel(task.id)
                }
            }
            if (state(task.id) !in activeStates) return
            store.update(task.id) { it.copy(state = TaskState.VERIFYING, speed = 0, eta = -1) }
            app.engine.validate(output, task.plan, task.duration, task.id)
            if (state(task.id) != TaskState.VERIFYING) return
            store.update(task.id) { it.copy(state = TaskState.SAVING) }
            val uri = storage.publish(output, task) { allocated -> store.update(task.id) { it.copy(uri = allocated.toString()) } }
            store.update(task.id) { it.copy(state = TaskState.COMPLETE, uri = uri.toString(), progress = 100f,
                downloaded = output.length(), total = output.length(), speed = 0, message = "") }
            storage.removeTemp(task.id)
            resultNotification(task, "下載完成")
        } catch (e: Exception) {
            if (state(task.id) in activeStates) {
                // A quick resume can arrive before the previous process observes cancellation.
                // Requeue after its finally block releases the slot, instead of reporting failure.
                if (e is InterruptedException) {
                    store.update(task.id) { it.copy(state = TaskState.QUEUED, message = "正在準備繼續下載…", speed = 0) }
                    return
                }
                val failure = Failures.classify(e.message.orEmpty())
                val retry = failure.retryable && task.attempts < 2
                store.update(task.id) { it.copy(state = if (retry) TaskState.WAITING else TaskState.FAILED,
                    message = failure.message, errorCode = failure.code, speed = 0,
                    attempts = task.attempts + 1, retryAt = if (retry) System.currentTimeMillis() + 15000L * (task.attempts + 1) else 0) }
                if (!retry) resultNotification(task, "下載失敗：${failure.message}")
            }
        } finally {
            if (state(task.id) == TaskState.CANCELLED) storage.removeTemp(task.id)
            app.engine.clearCancellation(task.id); app.engine.clearCancellation("probe-${task.id}")
            active -= task.id
        }
    }
    private fun allowedNetwork(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            (!store.preferences.value.wifiOnly || caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
    }
    private fun notification(text: String): Notification = NotificationCompat.Builder(this, "downloads")
        .setSmallIcon(R.drawable.ic_stat_download).setColor(0xFF00786C.toInt()).setContentTitle("拾流下載管理").setContentText(text).setOngoing(true)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build()
    private fun resultNotification(task: DownloadTask, text: String) {
        if (!store.preferences.value.notifications) return
        runCatching { getSystemService(NotificationManager::class.java).notify(task.id.hashCode(),
            NotificationCompat.Builder(this, "results").setSmallIcon(R.drawable.ic_stat_download).setColor(0xFF00786C.toInt()).setContentTitle(task.title).setContentText(text)
                .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).setAutoCancel(true).build()) }
    }
    override fun onTimeout(startId: Int, fgsType: Int) {
        store.tasks.value.filter { it.state in activeStates || it.state in setOf(TaskState.QUEUED, TaskState.WAITING) }.forEach { t ->
            store.update(t.id) { it.copy(state = TaskState.PAUSED, message = "已達 Android 背景執行時限，請開啟程式後繼續。") }
            app.engine.cancel(t.id); app.engine.cancel("probe-${t.id}")
        }
        stopSelf()
    }
    override fun onDestroy() {
        active.forEach { id -> app.engine.cancel(id); app.engine.cancel("probe-$id") }
        scope.cancel()
        wake?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }
}
