package tw.eric.streampocket

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.http.SslError
import android.os.Bundle
import android.view.WindowManager
import android.view.ViewGroup
import android.widget.LinearLayout
import android.webkit.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.net.URI
import org.json.JSONObject
import org.json.JSONArray
import org.json.JSONTokener

/** Official website only. No JavaScript bridge, password field inspection, or browser impersonation. */
class LoginActivity : ComponentActivity() {
    private lateinit var site: LoginSite
    private lateinit var vault: SessionVault
    private var browser: WebView? = null
    private lateinit var root: LinearLayout
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pageError by mutableStateOf<String?>(null)
    private val loadTimeout = Runnable {
        if (loading) showError("網站載入時間較長，請確認網路後按「重新載入」。原有登入資料仍保留。")
    }
    private var notice by mutableStateOf("請在下方官方網站登入；密碼只交由網站處理。")
    private var origin by mutableStateOf("")
    private var loading by mutableStateOf(true)
    private var resolveToken: String? = null
    private var resolving = false
    private var resolvingSince = 0L
    private var mediaScript = ""
    /** Video id of the first video URL the page landed on (share links redirect to /reel/<id>). */
    private var targetId: String? = null
    private var lastReason: String? = null
    private var blobSince = 0L
    private fun captureTarget(url: String?) {
        if (resolving && targetId == null && url != null && site.permits(url)) targetId = BrowserMedia.targetVideoId(url)
    }
    private val mediaPoll = object : Runnable {
        override fun run() {
            val token = resolveToken ?: return
            val request = BrowserMedia.request(token)
            if (request == null || request.result.isDone) { finish(); return }
            if (System.currentTimeMillis() - resolvingSince > 75_000) {
                BrowserMedia.fail(token, BrowserMedia.timeoutCode(lastReason)); finish(); return
            }
            val web = browser
            if (web == null || !site.permits(web.url.orEmpty())) { handler.postDelayed(this, 750); return }
            web.evaluateJavascript(BrowserMedia.scriptCall(mediaScript, targetId)) { raw ->
                runCatching {
                    val data = JSONObject(JSONTokener(raw).nextValue() as String)
                    val error = data.optString("error")
                    if (error.isNotEmpty()) {
                        BrowserMedia.fail(token, error); finish(); return@runCatching
                    }
                    if (data.optBoolean("waiting", true) && !data.has("formats")) {
                        lastReason = data.optString("reason").takeIf { it.isNotEmpty() }
                        // Streaming-only playback with no downloadable address: report it instead of timing out.
                        if (lastReason?.startsWith("blob") == true) {
                            if (blobSince == 0L) blobSince = System.currentTimeMillis()
                            else if (System.currentTimeMillis() - blobSince > 15_000) {
                                BrowserMedia.fail(token, "BROWSER_SOURCE_MSE_ONLY"); finish()
                            }
                        } else blobSince = 0L
                        return@runCatching
                    }
                    val story = Regex("/stories/[^/]+/([0-9]+)").find(request.url)?.groupValues?.get(1)
                    if (story != null && !URI(data.getString("page")).path.contains("/$story")) return@runCatching
                    // Reels viewer preloads neighbours: accept only the requested video.
                    if (targetId != null && data.optString("id") != targetId) return@runCatching
                    val formats = BrowserMedia.sanitizeFormats(data.optJSONArray("formats")?.objects().orEmpty())
                    if (formats.isEmpty()) return@runCatching
                    saveSession()
                    val info = JSONObject().put("id", "browser-${request.url.hashCode().toUInt()}")
                        .put("title", data.text("title", "${site.title} 影片"))
                        .put("webpage_url", request.url).put("extractor_key", site.title)
                        .put("duration", data.opt("duration")).put("thumbnail", data.text("thumbnail"))
                        .put("formats", JSONArray(formats))
                    BrowserMedia.complete(token, info); finish()
                }
                if (!isFinishing) handler.postDelayed(this, 750)
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        site = runCatching { LoginSite.valueOf(intent.getStringExtra("site").orEmpty()) }.getOrElse { finish(); return }
        vault = SessionVault(this, site)
        resolveToken = intent.getStringExtra("resolveToken")
        resolving = BrowserMedia.request(resolveToken) != null
        if (resolveToken != null && !resolving) { finish(); return }
        if (resolving) {
            notice = "正在讀取你有權觀看的影片。完成後會自動返回畫質選擇；若網站要求驗證，請自行完成。"
            mediaScript = assets.open("browser_media.js").bufferedReader().use { it.readText() }
            resolvingSince = System.currentTimeMillis()
            captureTarget(BrowserMedia.request(resolveToken)?.url)
        }
        // Inspectable only in debug builds; release builds keep WebView debugging off.
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        CookieManager.getInstance().setAcceptCookie(true)
        try { vault.restoreBrowser() } catch (_: Exception) { notice = "已保存的登入狀態暫時無法讀取，資料仍保留。請返回設定查看。" }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                browser?.let { if (it.canGoBack()) { it.goBack(); return } }
                saveSession(); finish()
            }
        })
        // Keep Chromium's drawing surface in the native view hierarchy. A successful
        // DOM load does not imply AndroidView/Compose has actually painted the page.
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val header = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        }
        root.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, keyboard.bottom))
            insets
        }
        header.setContent {
            MaterialTheme {
                Surface {
                    Column(Modifier.fillMaxWidth()) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(onClick = { saveSession(); finish() }) { Text("返回") }
                            TextButton(onClick = { retryPage() }) { Text("重新載入") }
                            TextButton(onClick = { saveSession(); finish() }) { Text(if (resolving) "取消解析" else "完成並返回") }
                        }
                        Text("${site.title} 官方網站登入", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleLarge)
                        Text("https://$origin", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
                        Text(pageError ?: notice, Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
                        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
        }
        createBrowser()
        if (resolving) handler.postDelayed(mediaPoll, 750)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createBrowser() {
        WebView(this).also { web ->
            browser = web
            web.settings.apply {
                javaScriptEnabled = true; domStorageEnabled = true
                allowFileAccess = false; allowContentAccess = false
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                safeBrowsingEnabled = true; setSupportMultipleWindows(false)
                @Suppress("DEPRECATION") setSaveFormData(false)
            }
            CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)
            web.webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) { request.deny() }
            }
            web.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame) return false
                    val url = request.url.toString()
                    // Official pages may try to launch their app (bilibili://, intent://). Stay on the page quietly.
                    if (request.url.scheme?.lowercase() !in setOf("http", "https")) return true
                    val permitted = site.permits(url) ||
                        (site == LoginSite.INSTAGRAM && LoginSite.FACEBOOK.permits(url))
                    if (!permitted) showError("這個導向不屬於允許的官方登入網站，已停止開啟。")
                    return !permitted
                }
                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) { captureTarget(url) }
                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    captureTarget(url)
                    origin = runCatching { URI(url).host }.getOrDefault("").orEmpty()
                    pageError = null; loading = true
                    handler.removeCallbacks(loadTimeout); handler.postDelayed(loadTimeout, 45_000)
                }
                override fun onPageFinished(view: WebView, url: String?) {
                    loading = false; handler.removeCallbacks(loadTimeout); saveSession()
                }
                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                    handler.cancel(); showError("安全連線驗證失敗，已停止登入；請確認手機時間與網路。")
                }
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) showError("網站目前無法開啟，請確認網路後重新載入。原有登入資料仍保留。")
                }
                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    if (request.isForMainFrame) showError("網站回應錯誤（${response.statusCode}），請稍後重新載入。原有登入資料仍保留。")
                }
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    root.removeView(view)
                    if (browser === view) browser = null
                    view.destroy()
                    showError("登入頁顯示程序已停止，請按「重新載入」恢復。原有登入資料仍保留。")
                    return true
                }
            }
            root.addView(web, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            origin = URI(site.loginUrl).host
            web.loadUrl(BrowserMedia.request(resolveToken)?.url ?: if (vault.isStored()) "https://www.${site.domain}/" else site.loginUrl)
        }
    }
    private fun showError(message: String) {
        loading = false; pageError = message; handler.removeCallbacks(loadTimeout)
    }
    private fun retryPage() {
        pageError = null; loading = true
        handler.removeCallbacks(loadTimeout); handler.postDelayed(loadTimeout, 45_000)
        browser?.reload() ?: createBrowser()
    }
    private fun saveSession() {
        val web = browser ?: return
        try {
            CookieManager.getInstance().flush()
            if (vault.captureBrowser(web.settings.userAgentString) && pageError == null && !resolving) notice = "登入狀態已加密保存在這部手機。完成網站驗證後，按「完成並返回」。"
        } catch (_: Exception) { notice = "無法更新登入保存；原有資料未清除，請稍後再試。" }
    }
    override fun onPause() { saveSession(); browser?.onPause(); super.onPause() }
    override fun onResume() { super.onResume(); browser?.onResume() }
    override fun onDestroy() {
        handler.removeCallbacks(loadTimeout)
        handler.removeCallbacks(mediaPoll)
        resolveToken?.let { BrowserMedia.fail(it, "CANCELLED") }
        browser?.apply { root.removeView(this); stopLoading(); webViewClient = WebViewClient(); destroy() }; browser = null
        super.onDestroy()
    }
}
