package tw.eric.streampocket

import android.os.Build
import android.webkit.CookieManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Synthetic browser-cookie test, strictly restricted to the disposable Android emulator. */
@RunWith(AndroidJUnit4::class)
class BrowserSessionPersistenceTest {
    @Test fun browserSessionRestoresAndLogoutIsPlatformScoped() {
        check(Build.HARDWARE == "ranchu") { "Synthetic browser sessions are forbidden on physical devices" }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val fb = SessionVault(context, LoginSite.FACEBOOK)
        val ig = SessionVault(context, LoginSite.INSTAGRAM)
        assertFalse("Refuse to overwrite an existing session", fb.isStored() || ig.isStored())
        fun onMain(action: () -> Unit) = instrumentation.runOnMainSync(action)
        fun put(site: LoginSite, name: String, value: String) {
            val latch = CountDownLatch(1)
            onMain { CookieManager.getInstance().setCookie("https://${site.domain}/",
                "$name=$value; Domain=.${site.domain}; Path=/; Secure") { latch.countDown() } }
            assertTrue(latch.await(5, TimeUnit.SECONDS))
        }
        try {
            put(LoginSite.FACEBOOK, "c_user", "synthetic-user"); put(LoginSite.FACEBOOK, "xs", "synthetic-facebook")
            put(LoginSite.INSTAGRAM, "ds_user_id", "synthetic-user"); put(LoginSite.INSTAGRAM, "sessionid", "synthetic-instagram")
            onMain { assertTrue(fb.captureBrowser("StorageTest/1.0")); assertTrue(ig.captureBrowser("StorageTest/1.0")) }
            onMain { fb.clearBrowser() }
            assertTrue("Removing browser state must not remove the encrypted saved session", fb.isStored())
            onMain { fb.restoreBrowser() }
            onMain {
                assertEquals("synthetic-facebook", sessionCookies(LoginSite.FACEBOOK,
                    CookieManager.getInstance().getCookie("https://www.facebook.com/").orEmpty())["xs"])
            }
            onMain { fb.logout(); fb.clearBrowser() }
            assertFalse(fb.isStored()); assertTrue(ig.isStored())
            onMain {
                assertFalse(sessionCookies(LoginSite.FACEBOOK,
                    CookieManager.getInstance().getCookie("https://www.facebook.com/").orEmpty()).containsKey("xs"))
                assertEquals("synthetic-instagram", sessionCookies(LoginSite.INSTAGRAM,
                    CookieManager.getInstance().getCookie("https://www.instagram.com/").orEmpty())["sessionid"])
            }
        } finally { onMain { fb.logout(); fb.clearBrowser(); ig.logout(); ig.clearBrowser() } }
    }
}
