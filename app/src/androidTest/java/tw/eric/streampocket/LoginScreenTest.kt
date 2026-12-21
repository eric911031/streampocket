package tw.eric.streampocket

import android.content.Intent
import android.view.WindowManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LoginScreenTest {
    @Test fun officialLoginWindowsAreProtectedWithoutChangingSavedSessions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val result = JSONObject()
        for (site in LoginSite.entries) {
            val before = SessionVault(context, site).isStored()
            ActivityScenario.launch<LoginActivity>(Intent(context, LoginActivity::class.java).putExtra("site", site.name)).use { scenario ->
                scenario.onActivity { activity ->
                    assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                }
                Thread.sleep(1500)
            }
            if (before) assertTrue(SessionVault(context, site).isStored())
            result.put(site.name, JSONObject().put("secureWindow", true).put("sessionPreserved", true))
        }
        PlatformTest.save(context, "Login-Screens", result)
    }
}
