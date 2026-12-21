package tw.eric.streampocket

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Read-only with respect to user credentials; exports only booleans, never cookies or account IDs. */
@RunWith(AndroidJUnit4::class)
class LiveSessionTest {
    @Test fun inspectBrowserSavedState() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val result = JSONObject()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val jar = android.webkit.CookieManager.getInstance()
            for (site in LoginSite.entries) {
                val names = listOf(site.domain, "www.${site.domain}", "m.${site.domain}").flatMap { host ->
                    sessionCookies(site, jar.getCookie("https://$host/").orEmpty()).keys
                }.toSet()
                result.put(site.name, JSONObject().put("browserRequiredCookiesPresent", names.containsAll(site.required))
                    .put("vaultFileExists", File(context.noBackupFilesDir, "sessions/${site.name.lowercase()}.enc").exists()))
            }
        }
        PlatformTest.save(context, "Login-Browser-State", result)
    }
    @Test fun inspectSavedState() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val result = JSONObject()
        for (site in LoginSite.entries) {
            val vault = SessionVault(context, site)
            val saved = vault.load()
            result.put(site.name, JSONObject().put("stored", vault.isStored()).put("readable", saved != null)
                .put("requiredCookiesPresent", saved?.cookies?.keys?.containsAll(site.required) == true))
        }
        PlatformTest.save(context, "Login-State", result)
    }
    @Test fun checkpointForProcessRestart() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val generations = JSONObject()
        for (site in LoginSite.entries) SessionVault(context, site).load()?.let { generations.put(site.name, it.generation) }
        assertTrue("At least one user login is required", generations.length() > 0)
        // Random generation IDs contain no account identity or credential values; keep them device-private.
        File(context.noBackupFilesDir, "session-restart-check.json").writeText(generations.toString())
    }
    @Test fun verifyAfterProcessRestart() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val checkpoint = File(context.noBackupFilesDir, "session-restart-check.json")
        val expected = JSONObject(checkpoint.readText())
        val report = JSONObject().put("version", BuildConfig.VERSION_NAME)
        for (name in expected.keys()) {
            val site = LoginSite.valueOf(name)
            val actual = SessionVault(context, site).load()
            assertNotNull("Saved login was removed: $name", actual)
            assertEquals(expected.getString(name), actual!!.generation)
            report.put(name, JSONObject().put("retained", true).put("readable", true))
        }
        PlatformTest.save(context, "Login-Restart", report)
        checkpoint.delete()
    }
}
