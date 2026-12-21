package tw.eric.streampocket

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Open only the requested page normally. No challenge interaction, screenshots or field values. */
@RunWith(AndroidJUnit4::class)
class AuthenticatedPageTest {
    private fun web(view: View): WebView? {
        if (view is WebView) return view
        if (view is ViewGroup) for (i in 0 until view.childCount) web(view.getChildAt(i))?.let { return it }
        return null
    }
    @Test fun facebookReportedPageAvailability() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(SessionVault(context, LoginSite.FACEBOOK).load() != null)
        ActivityScenario.launch<LoginActivity>(Intent(context, LoginActivity::class.java).putExtra("site", "FACEBOOK")).use { scenario ->
            scenario.onActivity { web(it.window.decorView)!!.loadUrl(InstrumentationRegistry.getArguments().getString("facebookShareUrl") ?: "https://www.facebook.com/share/v/EXAMPLE/") }
            Thread.sleep(15000)
            val latch = CountDownLatch(1)
            scenario.onActivity { activity ->
                web(activity.window.decorView)!!.evaluateJavascript("""
                    JSON.stringify({host:location.hostname,path:location.pathname.replace(/\d+/g,'{id}'),
                    ready:document.readyState,videoCount:document.querySelectorAll('video').length,
                    playableVideos:Array.from(document.querySelectorAll('video')).filter(v=>v.readyState>=2).length,
                    httpVideoSources:Array.from(document.querySelectorAll('video')).filter(v=>/^https:/.test(v.currentSrc)).length,
                    markers:['This content isn’t available','This content is not available','This content is no longer available',
                    'temporarily blocked','security check','Confirm your identity','Log into Facebook','Log in to Facebook',
                    '此內容目前無法顯示','這個內容目前無法顯示','驗證你的身分','安全驗證','登入 Facebook'].filter(t=>document.body.innerText.includes(t))})
                """.trimIndent()) { value ->
                    val report = JSONObject(JSONTokener(value).nextValue() as String)
                    PlatformTest.save(context, "Facebook-Browser-Availability", report)
                    latch.countDown()
                }
            }
            check(latch.await(10, TimeUnit.SECONDS)) { "Browser status timeout" }
        }
    }
}
