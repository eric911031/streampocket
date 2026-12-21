package tw.eric.streampocket

import android.Manifest
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import coil.imageLoader
import kotlinx.coroutines.*
import java.util.UUID

class MainActivity : ComponentActivity() {
    private val incoming = mutableStateOf("")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); enableEdgeToEdge(); receive(intent)
        setContent { PocketRoot(incoming.value) }
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); receive(intent) }
    private fun receive(intent: Intent?) {
        incoming.value = if (intent?.action == Intent.ACTION_SEND) {
            intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
        } else intent?.getStringExtra("url").orEmpty()
    }
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    val app = application as PocketApp
    var input by mutableStateOf("")
    var inspecting by mutableStateOf(false)
    var inspection by mutableStateOf<Inspection?>(null)
    var error by mutableStateOf("")
    var message by mutableStateOf("")
    var selected by mutableStateOf<DownloadPlan?>(null)
    var mode by mutableStateOf("影片")
    var tab by mutableIntStateOf(0)
    var engineVersion by mutableStateOf("正在初始化…")
    var platformResults by mutableStateOf<Map<String, String>>(emptyMap())
    private var requestId: String? = null
    fun editInput(text: String, shared: Boolean = false) {
        if (shared && inspecting) cancelInspect()
        input = if (shared) Links.fromShare(text) else Links.forEditing(text)
        inspection = null; selected = null; error = ""; message = ""
    }
    init {
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { app.engine.version() }.getOrElse { "初始化失敗" }
            withContext(Dispatchers.Main) { engineVersion = result }
        }
    }
    fun inspect(text: String = input, playlist: Boolean = true) {
        if (inspecting) return
        val url = runCatching { Links.extract(text) }.getOrElse { error = it.message.orEmpty(); return }
        input = url; inspecting = true; error = ""; message = ""; inspection = null; selected = null
        val id = "inspect-${UUID.randomUUID()}"; requestId = id
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { app.engine.inspect(url, id, playlist) }
                if (requestId != id) return@launch
                inspection = result
                val plans = result.media?.plans().orEmpty()
                val prefs = app.store.preferences.value
                val video = plans.filter { !it.audioOnly && (prefs.quality == 0 || it.height <= prefs.quality) }
                selected = video.firstOrNull { it.container.equals(prefs.format, true) } ?: video.firstOrNull() ?: plans.firstOrNull()
                mode = if (selected?.audioOnly == true) "音訊" else "影片"
                platformResults = platformResults + (Links.platform(url) to if (plans.isNotEmpty()) "本次解析成功；下載尚待確認" else "已取得清單；需逐項解析")
                if (result.media != null && plans.isEmpty()) error = "來源沒有可下載的影音格式，可能需要登入或屬於圖片貼文。"
                if (result.media == null && result.entries.isEmpty()) error = "找不到可解析的影片項目。"
            } catch (e: Exception) {
                if (requestId == id) {
                    val f = Failures.classify(e.message.orEmpty()); error = "${f.message}\n診斷代碼：${f.code}"
                    platformResults = platformResults + (Links.platform(url) to f.message)
                }
            } finally { if (requestId == id) { inspecting = false; requestId = null } }
        }
    }
    fun cancelInspect() { requestId?.let { app.engine.cancel(it) }; requestId = null; inspecting = false; message = "已取消解析" }
    fun download() {
        val media = inspection?.media ?: return
        val plan = selected ?: return
        try {
            OutputStorage(app).ensureSpace(plan)
            if (!app.store.enqueue(media, plan)) { message = "這個畫質已在佇列中"; return }
            DownloadService.start(app); tab = 1; message = ""
        } catch (e: Exception) { error = Failures.classify(e.message.orEmpty()).message }
    }
    override fun onCleared() { cancelInspect(); super.onCleared() }
}

@Composable
fun PocketRoot(sharedText: String, vm: MainViewModel = viewModel()) {
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val prefs by vm.app.store.preferences.collectAsStateWithLifecycle()
    val tasks by vm.app.store.tasks.collectAsStateWithLifecycle()
    val dark = when (prefs.theme) { "深色" -> true; "淺色" -> false; else -> isSystemInDarkTheme() }
    val scheme = if (dark) darkColorScheme(primary = Color(0xFF76D8C5), secondary = Color(0xFFB6CCC4), background = Color(0xFF101714))
        else lightColorScheme(primary = Color(0xFF006B5E), secondary = Color(0xFF52665E), background = Color(0xFFF6F9F5), surface = Color(0xFFF6F9F5))
    LaunchedEffect(sharedText) { if (sharedText.isNotBlank()) { vm.editInput(sharedText, shared = true); vm.tab = 0 } }
    MaterialTheme(colorScheme = scheme) {
        Scaffold(bottomBar = {
            Column {
                if (vm.tab == 0 && vm.inspection?.media != null && vm.selected != null) Surface(tonalElevation = 3.dp) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(vm.selected!!.label, style = MaterialTheme.typography.labelMedium)
                            Text(vm.selected!!.size.label(), style = MaterialTheme.typography.bodySmall)
                        }
                        Button(onClick = {
                            if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            vm.download()
                        }, enabled = !vm.inspecting) { Icon(Icons.Outlined.Download, null); Text("下載") }
                    }
                }
                NavigationBar {
                listOf("首頁" to Icons.Outlined.Home, "下載" to Icons.Outlined.Download, "設定" to Icons.Outlined.Settings).forEachIndexed { i, pair ->
                    NavigationBarItem(selected = vm.tab == i, onClick = { vm.tab = i }, icon = { Icon(pair.second, pair.first) }, label = { Text(pair.first) })
                }
                }
            }
        }) { padding ->
            Column(Modifier.padding(padding).fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Waves, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(30.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("拾流", fontSize = 25.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.weight(1f))
                    Text("影片，隨身收藏", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                when (vm.tab) {
                    0 -> Home(vm, tasks)
                    1 -> Downloads(vm, tasks)
                    2 -> Settings(vm, prefs)
                }
            }
        }
    }
}

@Composable private fun Home(vm: MainViewModel, tasks: List<DownloadTask>) {
    val context = LocalContext.current
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item {
            Text("貼上連結，\n帶走喜歡的片刻。", fontSize = 30.sp, lineHeight = 39.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("解析與下載都在手機上執行。", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        item {
            Card(shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(vm.input, { vm.editInput(it) }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4,
                        label = { Text("影片網址或分享文字") }, placeholder = { Text("https://…") }, enabled = !vm.inspecting)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(onClick = {
                            val clipboard = context.getSystemService(ClipboardManager::class.java)
                            vm.editInput(clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty(), shared = true)
                        }, enabled = !vm.inspecting) { Icon(Icons.Outlined.ContentPaste, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("貼上") }
                        Button(onClick = { vm.inspect() }, enabled = !vm.inspecting && vm.input.isNotBlank(), modifier = Modifier.weight(1f)) {
                            Icon(Icons.Outlined.Search, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("解析影片")
                        }
                    }
                    if (vm.inspecting) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("正在取得影片資訊…", Modifier.weight(1f)); TextButton(onClick = vm::cancelInspect) { Text("取消") }
                        }
                    }
                }
            }
        }
        if (vm.error.isNotEmpty()) item { MessageCard(vm.error, true) }
        if (vm.message.isNotEmpty()) item { MessageCard(vm.message) }
        val result = vm.inspection
        if (result != null && result.entries.isNotEmpty()) {
            item { Text(result.title, style = MaterialTheme.typography.titleLarge); Text("選擇項目以取得該影片的真實畫質與大小。") }
            if (result.truncated) item { MessageCard("清單超過 200 項，本次只列出前 200 項。可貼上個別影片網址下載其餘項目。") }
            items(result.entries) { entry ->
                OutlinedCard(onClick = { vm.inspect(entry.url, false) }, enabled = !vm.inspecting, modifier = Modifier.fillMaxWidth()) {
                    Text("${entry.index}. ${entry.title}", Modifier.padding(16.dp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        result?.media?.let { media ->
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (media.thumbnail.startsWith("https://")) AsyncImage(media.thumbnail, media.title, modifier = Modifier.fillMaxWidth().height(190.dp), contentScale = ContentScale.Crop)
                    Text(media.title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text("${media.platform} · ${media.author}\n${media.duration?.let { "${it.toInt() / 60} 分 ${it.toInt() % 60} 秒" } ?: "長度未知"}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (Links.platform(media.url) == "Bilibili") {
                        val loginContext = LocalContext.current
                        val signedIn = SessionVault(loginContext, LoginSite.BILIBILI).isStored()
                        Text(bilibiliQualityHint(signedIn), style = MaterialTheme.typography.bodySmall)
                        if (!signedIn) TextButton(onClick = { loginContext.startActivity(Intent(loginContext, LoginActivity::class.java).putExtra("site", LoginSite.BILIBILI.name)) }) { Text("登入 Bilibili") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("影片", "音訊").forEach { label -> FilterChip(vm.mode == label, {
                            vm.mode = label
                            if (vm.selected?.audioOnly != (label == "音訊")) vm.selected = media.plans().firstOrNull { it.audioOnly == (label == "音訊") }
                        }, label = { Text(label) }) }
                        TextButton(onClick = { vm.mode = "影片"; vm.selected = media.plans().firstOrNull { !it.audioOnly } }) { Text("最高畫質") }
                    }
                }
            }
            items(media.plans().filter { it.audioOnly == (vm.mode == "音訊") }, key = { it.selector + it.container + it.convertAudio }) { plan ->
                var advanced by remember { mutableStateOf(false) }
                OutlinedCard(onClick = { vm.selected = plan }, modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.outlinedCardColors(containerColor = if (plan == vm.selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(plan == vm.selected, onClick = { vm.selected = plan })
                        Column(Modifier.weight(1f)) {
                            Text(plan.label, fontWeight = FontWeight.SemiBold)
                            Text(plan.size.label(), style = MaterialTheme.typography.bodyMedium)
                            if (plan.merge) Text("含音訊 · 下載後合併", style = MaterialTheme.typography.labelSmall)
                            if (plan.note.isNotBlank()) Text(plan.note, style = MaterialTheme.typography.labelSmall)
                            if (advanced) Text("${plan.codecs}\n格式：${plan.selector}", style = MaterialTheme.typography.labelSmall)
                        }
                        IconButton(onClick = { advanced = !advanced }) { Icon(Icons.Outlined.Info, "進階格式資訊") }
                    }
                }
            }
            item {
                vm.selected?.let { selected -> Text("已選：${selected.label}\n${selected.size.label()}", style = MaterialTheme.typography.bodyMedium) }
                Spacer(Modifier.height(10.dp))
                Button(onClick = {
                    if (Build.VERSION.SDK_INT >= 33) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    vm.download()
                }, enabled = vm.selected != null && !vm.inspecting, modifier = Modifier.fillMaxWidth().height(54.dp)) {
                    Icon(Icons.Outlined.Download, null); Spacer(Modifier.width(8.dp)); Text("開始下載")
                }
            }
        }
        item { Text("僅下載你擁有或獲授權的內容。各網站可用性以當次實測為準。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        if (tasks.isNotEmpty()) item {
            Text("最近下載", style = MaterialTheme.typography.titleMedium)
            tasks.takeLast(3).reversed().forEach { t -> Text("${t.state.label} · ${t.title}", Modifier.padding(top = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

@Composable private fun Downloads(vm: MainViewModel, tasks: List<DownloadTask>) {
    val context = LocalContext.current
    var openError by remember { mutableStateOf("") }
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Text("下載管理", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold) }
        if (openError.isNotEmpty()) item { MessageCard(openError, true) }
        if (tasks.isEmpty()) item { MessageCard("還沒有下載任務。回到首頁貼上影片網址即可開始。") }
        items(tasks.reversed(), key = { it.id }) { task ->
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(task.title, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text("${task.state.label} · ${task.plan.label}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    if (task.state in activeStates) {
                        if (task.progress >= 0 && task.state == TaskState.DOWNLOADING) LinearProgressIndicator(progress = { task.progress / 100 }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    if (task.state == TaskState.DOWNLOADING) Text("${if (task.progress >= 0) "${task.progress.toInt()}% · " else ""}${humanBytes(task.downloaded)}${if (task.total > 0) " / ${humanBytes(task.total)}" else ""}\n${humanBytes(task.speed)}/s · ${if (task.eta >= 0) "剩餘 ${task.eta} 秒" else "正在計算時間"}", style = MaterialTheme.typography.bodySmall)
                    if (task.plan.merge && task.state == TaskState.DOWNLOADING) Text("進度為目前影音串流；全部合併後才會完成。", style = MaterialTheme.typography.labelSmall)
                    if (task.state == TaskState.COMPLETE) Text("${humanBytes(task.total)} · ${if (task.destination.isEmpty()) "下載／拾流" else "自訂資料夾"}")
                    if (task.message.isNotEmpty()) Text(task.message, style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        when (task.state) {
                            TaskState.COMPLETE -> TextButton(onClick = {
                                runCatching {
                                    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(task.uri), if (task.plan.audioOnly) "audio/*" else "video/*")
                                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    context.startActivity(intent)
                                }.onFailure { openError = "無法開啟，檔案可能已被移動，或裝置未安裝適合的播放器。" }
                            }) { Text("開啟檔案") }
                            TaskState.PAUSED, TaskState.FAILED, TaskState.CANCELLED -> TextButton(onClick = {
                                runCatching { DownloadService.control(context, task.id, "resume") }.onFailure { openError = "無法啟動背景下載，請重新開啟程式再試。" }
                            }) { Text(if (task.state == TaskState.PAUSED) "繼續" else "重新下載") }
                            TaskState.SAVING -> {}
                            else -> TextButton(onClick = { DownloadService.control(context, task.id, "pause") }) { Text("暫停") }
                        }
                        if (task.state !in setOf(TaskState.COMPLETE, TaskState.CANCELLED, TaskState.SAVING)) TextButton(onClick = { DownloadService.control(context, task.id, "cancel") }) { Text("取消") }
                        if (task.state == TaskState.FAILED) TextButton(onClick = { vm.tab = 0; vm.inspect(task.url, false) }) { Text("重新解析") }
                    }
                }
            }
        }
    }
}

@OptIn(coil.annotation.ExperimentalCoilApi::class)
@Composable private fun Settings(vm: MainViewModel, prefs: Preferences) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var storageUsage by remember { mutableStateOf<StorageUsage?>(null) }
    var cleaning by remember { mutableStateOf(false) }
    var cacheMessage by remember { mutableStateOf("") }
    var storedSessions by remember { mutableStateOf(LoginSite.entries.associateWith { SessionVault(context, it).isStored() }) }
    var logoutSite by remember { mutableStateOf<LoginSite?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            storedSessions = LoginSite.entries.associateWith { SessionVault(context, it).isStored() }
            storageUsage = withContext(Dispatchers.IO) { OutputStorage(context).usage() }
            delay(5000)
        }
    }
    var settingError by remember { mutableStateOf("") }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            vm.app.store.save(prefs.copy(destination = uri.toString()))
        }.onFailure { settingError = "無法取得資料夾權限，請選擇其他位置。" }
    }
    logoutSite?.let { site ->
        AlertDialog(onDismissRequest = { logoutSite = null }, title = { Text("登出 ${site.title}？") },
            text = { Text("只移除拾流保存的 ${site.title} 登入狀態，不影響其他平台或手機上的官方 App。下次使用需要重新登入。") },
            confirmButton = { TextButton(onClick = {
                runCatching { SessionVault(context, site).apply { logout(); clearBrowser() } }
                    .onFailure { settingError = "無法完成登出，請稍後再試。" }
                storedSessions = LoginSite.entries.associateWith { SessionVault(context, it).isStored() }
                logoutSite = null
            }) { Text("登出並清除登入") } }, dismissButton = { TextButton(onClick = { logoutSite = null }) { Text("取消") } })
    }
    LazyColumn(contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        item { Text("設定", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold) }
        if (settingError.isNotEmpty()) item { MessageCard(settingError, true) }
        item { SettingsCard("平台登入") {
            Text("登入狀態保存在這部手機，更新、重新開啟或清除縮圖快取都不會登出。網站讓登入過期或要求驗證時，仍需重新確認。", style = MaterialTheme.typography.bodySmall)
            LoginSite.entries.forEach { site ->
                Text("${site.title}：${if (storedSessions[site] == true) "已保存登入狀態" else "尚未保存登入"}")
                Row {
                    TextButton(onClick = { context.startActivity(Intent(context, LoginActivity::class.java).putExtra("site", site.name)) }) {
                        Text(if (storedSessions[site] == true) "開啟 ${site.title}／確認登入" else "登入 ${site.title}")
                    }
                    if (storedSessions[site] == true) TextButton(onClick = { logoutSite = site }) { Text("登出") }
                }
            }
        } }
        item {
            SettingsCard("儲存位置") {
                Text(if (prefs.destination.isEmpty()) "下載／拾流" else "已授權的自訂資料夾")
                Text("大型檔案需要本機暫存空間；外接或雲端資料夾的剩餘空間可能無法預先查詢。", style = MaterialTheme.typography.bodySmall)
                Row { TextButton(onClick = { folder.launch(null) }) { Text("選擇資料夾") }; TextButton(onClick = { vm.app.store.save(prefs.copy(destination = "")) }) { Text("使用預設") } }
            }
        }
        item { SettingsCard("下載偏好") {
            Choice("預設畫質", listOf("最高", "2160p", "1080p", "720p", "480p"), if (prefs.quality == 0) "最高" else "${prefs.quality}p") {
                vm.app.store.save(prefs.copy(quality = it.removeSuffix("p").toIntOrNull() ?: 0))
            }
            Choice("偏好格式", listOf("MP4", "WebM"), prefs.format) { vm.app.store.save(prefs.copy(format = it)) }
            Text("偏好畫質若不存在，選擇不高於目標的可用畫質；仍可在解析結果自行變更。", style = MaterialTheme.typography.bodySmall)
            Choice("同時下載數", listOf("1", "2", "3"), prefs.concurrent.toString()) { vm.app.store.save(prefs.copy(concurrent = it.toInt())) }
            Row(verticalAlignment = Alignment.CenterVertically) { Text("僅使用 Wi-Fi", Modifier.weight(1f)); Switch(prefs.wifiOnly, { vm.app.store.save(prefs.copy(wifiOnly = it)) }) }
            Row(verticalAlignment = Alignment.CenterVertically) { Text("完成與失敗通知", Modifier.weight(1f)); Switch(prefs.notifications, { vm.app.store.save(prefs.copy(notifications = it)) }) }
            Text("下載時仍會顯示必要的背景服務通知。", style = MaterialTheme.typography.bodySmall)
        } }
        item { SettingsCard("外觀") { Choice("主題", listOf("系統", "淺色", "深色"), prefs.theme) { vm.app.store.save(prefs.copy(theme = it)) } } }
        item { SettingsCard("空間管理") {
            storageUsage?.let { usage ->
                Text("本機引擎資料：${humanBytes(usage.engine)}\n下載暫存：${humanBytes(usage.transfers)}\n縮圖快取：${humanBytes(usage.thumbnails)}")
            } ?: Text("正在計算…")
            Text("縮圖快取上限 16 MiB。已完成或取消的下載會清除暫存；暫停與失敗的檔案保留供續傳，需要釋放時可在下載頁取消任務。", style = MaterialTheme.typography.bodySmall)
            Text("上述數字不含安裝程式與已儲存的影片。", style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = !cleaning, onClick = {
                cleaning = true
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { context.imageLoader.diskCache?.clear() }
                        storageUsage = withContext(Dispatchers.IO) { OutputStorage(context).usage() }
                        cacheMessage = "已清除縮圖快取"
                    } catch (_: Exception) { cacheMessage = "清理未完成，請稍後再試。" }
                    finally { cleaning = false }
                }
            }) { Text(if (cleaning) "正在清理…" else "清除縮圖快取") }
            if (cacheMessage.isNotEmpty()) Text(cacheMessage, style = MaterialTheme.typography.bodySmall)
        } }
        item { SettingsCard("解析引擎與診斷") {
            Text("yt-dlp ${vm.engineVersion}\nyoutubedl-android 0.18.1 · FFmpeg · QuickJS")
            Text("引擎隨 APK 更新，啟動時驗證 SHA-256。請由相同簽章的新版 APK 更新。", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = {
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("拾流診斷", vm.app.store.diagnostic()))
                settingError = "已複製診斷；不含網址、Cookie 或憑證。"
            }) { Text("複製診斷資訊") }
            Text("平台狀態依本次解析與下載結果呈現，不代表所有網址都可用。", style = MaterialTheme.typography.bodySmall)
            listOf("YouTube", "Bilibili", "Facebook", "Instagram", "Threads", "X", "TikTok").forEach {
                Text("$it：${vm.platformResults[it] ?: "本機尚未驗證"}", style = MaterialTheme.typography.bodySmall)
            }
        } }
        item { SettingsCard("隱私與授權") {
            Text("不使用中繼伺服器，不讀取或儲存密碼。Facebook／Instagram／Bilibili 登入由官方網頁處理；登入狀態以裝置金鑰加密保存，只提供本機下載引擎使用。付費、DRM、驗證或觀看權限限制仍會停止。", style = MaterialTheme.typography.bodyMedium)
            Text("拾流原始碼：GPL-3.0-or-later。第三方元件與授權全文隨專案提供。", style = MaterialTheme.typography.bodySmall)
            Text("版本 ${BuildConfig.VERSION_NAME} · Android 10 以上", style = MaterialTheme.typography.bodySmall)
        } }
    }
}
@Composable private fun Choice(title: String, options: List<String>, selected: String, change: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f)); Box { TextButton(onClick = { expanded = true }) { Text(selected); Icon(Icons.Outlined.ExpandMore, null) }
            DropdownMenu(expanded, { expanded = false }) { options.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = { change(option); expanded = false }) } }
        }
    }
}
@Composable private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold); content()
        }
    }
}
@Composable private fun MessageCard(text: String, error: Boolean = false) {
    Surface(color = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(16.dp)) {
        Text(text, Modifier.fillMaxWidth().padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    }
}
