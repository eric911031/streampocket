package tw.eric.streampocket

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.os.Build
import android.view.WindowManager
import androidx.test.platform.app.InstrumentationRegistry.getInstrumentation
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LoginRenderingTest {
    private fun textNode(node: android.view.accessibility.AccessibilityNodeInfo?, text: String): android.view.accessibility.AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString()?.contains(text) == true) return node
        for (i in 0 until node.childCount) textNode(node.getChild(i), text)?.let { return it }
        return null
    }
    private fun web(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) web(view.getChildAt(i))?.let { return it }
        return null
    }
    private fun emptyEmulator() {
        check(Build.HARDWARE == "ranchu") { "Login rendering test only runs on disposable emulator" }
        val context = getInstrumentation().targetContext
        check(LoginSite.entries.none { SessionVault(context, it).isStored() }) { "Do not inspect a signed-in browser" }
        val jar = android.webkit.CookieManager.getInstance()
        check(LoginSite.entries.none { site ->
            listOf(site.domain, "www.${site.domain}", "m.${site.domain}").any { host ->
                sessionCookies(site, jar.getCookie("https://$host/").orEmpty()).keys.any { it in site.required }
            }
        }) { "Do not inspect browser credentials" }
    }
    @Test fun failedNavigationShowsAnErrorAndRendererCanBeRestarted() {
        emptyEmulator()
        val context = getInstrumentation().targetContext
        ActivityScenario.launch<LoginActivity>(Intent(context, LoginActivity::class.java).putExtra("site", "INSTAGRAM")).use { scenario ->
            Thread.sleep(1800)
            scenario.onActivity {
                web(it.window.decorView)!!.apply {
                    settings.blockNetworkLoads = true
                    settings.cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
                    loadUrl(LoginSite.INSTAGRAM.loginUrl)
                }
            }
            var errorShown = false
            repeat(20) {
                if (!errorShown) { Thread.sleep(300); errorShown = textNode(getInstrumentation().uiAutomation.rootInActiveWindow,
                    "網站目前無法開啟") != null }
            }
            if (!errorShown) {
                scenario.onActivity { it.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
                Thread.sleep(500)
                getInstrumentation().uiAutomation.takeScreenshot()?.let { bitmap ->
                    java.io.File(context.getExternalFilesDir(null), "Login-Error-Diagnostic.png").outputStream().use {
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }; bitmap.recycle()
                }
            }
            assertTrue("Failed navigation silently left a blank page", errorShown)
            // Terminate only this disposable WebView renderer, exercising the real framework callback.
            scenario.onActivity {
                web(it.window.decorView)!!.apply {
                    settings.blockNetworkLoads = false
                    assertTrue("Renderer not available", webViewRenderProcess?.terminate() == true)
                }
            }
            var removed = false
            repeat(30) {
                if (!removed) { Thread.sleep(200); scenario.onActivity { removed = web(it.window.decorView) == null } }
            }
            assertTrue("Dead renderer was not removed", removed)
            val nodes = listOfNotNull(textNode(getInstrumentation().uiAutomation.rootInActiveWindow, "重新載入"))
            var clicked = false
            for (node in nodes) {
                var candidate: android.view.accessibility.AccessibilityNodeInfo? = node
                repeat(4) {
                    if (!clicked && candidate != null) {
                        clicked = candidate!!.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
                        candidate = candidate!!.parent
                    }
                }
            }
            assertTrue("Recovery button missing", clicked)
            Thread.sleep(2000)
            scenario.onActivity {
                assertNotNull("Retry did not recreate browser", web(it.window.decorView))
                assertTrue(it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            }
        }
    }
    @Test fun browserHasUsableWidthAndHeight() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val report = JSONObject()
        for (site in LoginSite.entries) {
            ActivityScenario.launch<LoginActivity>(Intent(context, LoginActivity::class.java).putExtra("site", site.name)).use { scenario ->
                Thread.sleep(2500)
                scenario.onActivity { activity ->
                    val browser = web(activity.window.decorView)!!
                    report.put(site.name, JSONObject().put("width", browser.width).put("height", browser.height)
                        .put("windowWidth", activity.window.decorView.width))
                    PlatformTest.save(context, "Login-Layout", report)
                    assertTrue("${site.name}: browser width ${browser.width}, window ${activity.window.decorView.width}",
                        browser.width >= activity.window.decorView.width * 0.8)
                    assertTrue("Login page has no usable height", browser.height > 200)
                }
            }
        }
    }
    @Test fun officialSitesRenderLoginFieldsOnEmptyEmulator() {
        emptyEmulator()
        val context = getInstrumentation().targetContext
        val report = JSONObject()
        val failures = mutableListOf<String>()
        for (site in LoginSite.entries) {
            ActivityScenario.launch<LoginActivity>(Intent(context, LoginActivity::class.java).putExtra("site", site.name)).use { scenario ->
                scenario.onActivity { it.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
                var state = JSONObject()
                repeat(30) {
                    if (state.optBoolean("visiblePassword")) return@repeat
                    Thread.sleep(1000)
                    val latch = CountDownLatch(1)
                    scenario.onActivity { activity ->
                        web(activity.window.decorView)!!.evaluateJavascript("""
                            JSON.stringify({ready:document.readyState,bodyLength:document.body?document.body.innerText.length:0,
                            visiblePassword:Array.from(document.querySelectorAll('input[type=password]')).some(e=>e.getBoundingClientRect().width>0&&e.getBoundingClientRect().height>0),
                            host:location.hostname,viewportWidth:innerWidth,viewportHeight:innerHeight})
                        """.trimIndent()) { value ->
                            state = runCatching { JSONObject(org.json.JSONTokener(value).nextValue() as String) }.getOrDefault(JSONObject())
                            latch.countDown()
                        }
                    }
                    latch.await(3, TimeUnit.SECONDS)
                }
                report.put(site.name, state)
                Thread.sleep(3000)
                scenario.onActivity { activity ->
                    val view = web(activity.window.decorView)!!
                    state.put("shown", view.isShown).put("hardware", view.isHardwareAccelerated).put("alpha", view.alpha)
                    val bitmap = android.graphics.Bitmap.createBitmap(view.width, view.height, android.graphics.Bitmap.Config.ARGB_8888)
                    view.draw(android.graphics.Canvas(bitmap))
                    java.io.File(context.getExternalFilesDir(null), "Login-${site.name}-draw.png").outputStream().use {
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }; bitmap.recycle()
                }
                // Empty disposable emulator only: capture the public page, never user credentials.
                scenario.onActivity { it.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
                Thread.sleep(400)
                val bounds = android.graphics.Rect()
                scenario.onActivity { web(it.window.decorView)!!.getGlobalVisibleRect(bounds) }
                getInstrumentation().uiAutomation.takeScreenshot()?.let { bitmap ->
                    var dark = 0; var light = 0
                    for (y in bounds.top.coerceAtLeast(0) until bounds.bottom.coerceAtMost(bitmap.height) step 4) {
                        for (x in bounds.left.coerceAtLeast(0) until bounds.right.coerceAtMost(bitmap.width) step 4) {
                            val pixel = bitmap.getPixel(x, y)
                            val brightness = (android.graphics.Color.red(pixel) + android.graphics.Color.green(pixel) + android.graphics.Color.blue(pixel)) / 3
                            if (brightness < 180) dark++
                            if (brightness > 230) light++
                        }
                    }
                    state.put("darkPixelSamples", dark).put("lightPixelSamples", light)
                    if (dark < 25 || light < 25) failures += "$site: WebView pixels are blank despite DOM load"
                    java.io.File(context.getExternalFilesDir(null), "Login-${site.name}.png").outputStream().use {
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }; bitmap.recycle()
                }
                if (!state.optBoolean("visiblePassword")) failures += "$site: $state"
            }
        }
        PlatformTest.save(context, "Login-Public-Pages", report)
        assertTrue("Login fields not visible: ${failures.joinToString()}", failures.isEmpty())
    }
}
