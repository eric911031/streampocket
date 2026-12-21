package tw.eric.streampocket

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.content.ContextWrapper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Uses an isolated test folder and key aliases, never the user's production session vaults. */
@RunWith(AndroidJUnit4::class)
class SessionStorageTest {
    private val context get() = object : ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
        override fun getNoBackupFilesDir() = File(super.getNoBackupFilesDir(), "session-storage-tests").apply { mkdirs() }
        override fun getCacheDir() = File(super.getCacheDir(), "session-storage-tests").apply { mkdirs() }
        override fun getPackageName() = super.getPackageName() + ".storage_test"
    }
    private val fakeFb = mapOf("c_user" to "synthetic-user", "xs" to "synthetic-secret-for-storage-test")
    private val fakeIg = mapOf("ds_user_id" to "synthetic-instagram", "sessionid" to "synthetic-instagram-secret")
    @Test fun encryptedSessionSurvivesRecreationAndCacheLoss() {
        val vault = SessionVault(context, LoginSite.FACEBOOK)
        vault.logout()
        try {
            assertTrue(vault.save(fakeFb, "StorageTest/1.0"))
            val bytes = File(context.noBackupFilesDir, "sessions/facebook.enc").readBytes()
            assertFalse(String(bytes, Charsets.ISO_8859_1).contains(fakeFb.getValue("xs")))
            val cache = File(context.cacheDir, "session-storage-fixture").apply { writeText("temporary") }
            assertTrue(cache.delete())
            val reopened = SessionVault(context, LoginSite.FACEBOOK).load()!!
            assertEquals(fakeFb, reopened.cookies)
            assertTrue(vault.isStored())
        } finally { vault.logout() }
    }
    @Test fun failedRefreshAndPlatformLogoutPreserveOtherSession() {
        val fb = SessionVault(context, LoginSite.FACEBOOK)
        val ig = SessionVault(context, LoginSite.INSTAGRAM)
        fb.logout(); ig.logout()
        try {
            assertTrue(fb.save(fakeFb, "StorageTest/1.0")); assertTrue(ig.save(fakeIg, "StorageTest/1.0"))
            val snapshot = fb.load()!!
            assertFalse(fb.save(emptyMap(), snapshot.userAgent, snapshot.generation))
            assertEquals(fakeFb, fb.load()!!.cookies)
            fb.logout()
            assertNull(fb.load())
            assertEquals(fakeIg, ig.load()!!.cookies)
            assertFalse("An old worker must never resurrect an explicitly logged-out session", fb.save(fakeFb, snapshot.userAgent, snapshot.generation))
            assertNull(fb.load())
        } finally { fb.logout(); ig.logout() }
    }
    @Test fun tamperedCiphertextIsRejectedAndRetained() {
        val vault = SessionVault(context, LoginSite.FACEBOOK)
        vault.logout()
        try {
            vault.save(fakeFb, "StorageTest/1.0")
            val file = File(context.noBackupFilesDir, "sessions/facebook.enc")
            val bytes = file.readBytes(); bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte(); file.writeBytes(bytes)
            try { vault.load(); fail("Tampered session accepted") }
            catch (expected: IllegalStateException) { assertEquals("SESSION_READ_FAILED", expected.message) }
            assertTrue("Do not automatically delete unreadable login data", vault.isStored())
        } finally { vault.logout() }
    }
    @Test fun cookieInjectionAndWrongGenerationCannotOverwriteSession() {
        val vault = SessionVault(context, LoginSite.FACEBOOK)
        vault.logout()
        try {
            vault.save(fakeFb, "StorageTest/1.0")
            assertFalse(vault.save(fakeFb + ("xs" to "abc; c_user=other"), "StorageTest/1.0"))
            assertFalse(vault.save(fakeFb + ("xs" to "replacement"), "StorageTest/1.0", "stale-generation"))
            assertEquals(fakeFb, vault.load()!!.cookies)
        } finally { vault.logout() }
    }
    @Test fun signingInAgainCannotBeOverwrittenByAnOlderWorker() {
        val vault = SessionVault(context, LoginSite.FACEBOOK)
        vault.logout()
        try {
            vault.save(fakeFb, "StorageTest/1.0")
            val old = vault.load()!!
            val replacement = fakeFb + ("xs" to "new-synthetic-session")
            assertTrue(vault.save(replacement, "StorageTest/1.0"))
            assertFalse(vault.save(old.cookies, old.userAgent, old.generation))
            assertEquals(replacement, vault.load()!!.cookies)
        } finally { vault.logout() }
    }
}
