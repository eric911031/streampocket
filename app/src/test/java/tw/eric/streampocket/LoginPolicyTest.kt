package tw.eric.streampocket

import org.junit.Assert.*
import org.junit.Test

class LoginPolicyTest {
    @Test fun explicitStoryDoesNotSelectOtherStoriesFromTheSameAccount() {
        assertFalse(inspectAsPlaylist("https://www.instagram.com/stories/example_user/3000000000000000003/", true))
        assertTrue(inspectAsPlaylist("https://www.instagram.com/stories/example_user/", true))
        assertTrue(inspectAsPlaylist("https://www.instagram.com/stories/highlights/123/", true))
        assertTrue(inspectAsPlaylist("https://www.bilibili.com/video/BV1bK411W797", true))
    }
    @Test fun officialHttpsOnlyAndNoLookalikeDomains() {
        assertTrue(LoginSite.FACEBOOK.permits("https://www.facebook.com/login/"))
        assertTrue(LoginSite.INSTAGRAM.permits("https://www.instagram.com/accounts/login/"))
        listOf("http://facebook.com/", "https://facebook.com.evil.org/", "https://evilfacebook.com/",
            "https://user@facebook.com/", "https://facebook.com:8443/", "javascript:alert(1)", "file:///private").forEach {
            assertFalse(it, LoginSite.FACEBOOK.permits(it))
        }
        assertFalse(LoginSite.FACEBOOK.permits("https://www.instagram.com/"))
    }
    @Test fun cookieScopeExcludesOtherAccountsAndPasswords() {
        val values = sessionCookies(LoginSite.FACEBOOK, "c_user=123; xs=a=b; password=never; sessionid=other-site; xs=latest")
        assertEquals(mapOf("c_user" to "123", "xs" to "latest"), values)
        assertTrue(sessionCookies(LoginSite.INSTAGRAM, "c_user=123; xs=abc").isEmpty())
    }
    @Test fun bilibiliLoginUsesOfficialPageAndStoresOnlyPlaybackCookies() {
        assertTrue(LoginSite.BILIBILI.permits(LoginSite.BILIBILI.loginUrl))
        assertTrue(LoginSite.BILIBILI.permits("https://m.bilibili.com/"))
        listOf("http://www.bilibili.com/", "https://bilibili.com.evil.org/", "https://evilbilibili.com/", "bilibili://root").forEach {
            assertFalse(it, LoginSite.BILIBILI.permits(it))
        }
        val values = sessionCookies(LoginSite.BILIBILI, "SESSDATA=a%2Cb; DedeUserID=1; bili_jct=csrf; sid=x; buvid3=device; xs=other")
        assertEquals(mapOf("SESSDATA" to "a%2Cb", "DedeUserID" to "1"), values)
        assertTrue(LoginSite.entries.all { site -> site.browserOnly.none { it in site.allowed } && site.allowed.containsAll(site.required) })
    }
    @Test fun bilibiliKeepsAppIdentityWhenSignedIn() {
        assertTrue(sessionUserAgentArguments(LoginSite.BILIBILI, "Mozilla/5.0 wv").isEmpty())
        assertTrue(platformRequestArguments("https://www.bilibili.com/video/BV1KHymzzEVz").contains("StreamPocket/${BuildConfig.VERSION_NAME} (Android)"))
    }
    @Test fun qualityHintDependsOnSavedLogin() {
        assertTrue(bilibiliQualityHint(false).contains("登入 Bilibili"))
        assertNotEquals(bilibiliQualityHint(false), bilibiliQualityHint(true))
    }
    @Test fun controlCharactersAndEmptyCookiesAreRejected() {
        assertTrue(sessionCookies(LoginSite.INSTAGRAM, "sessionid=\r\nsecret; ds_user_id=").isEmpty())
    }
    @Test fun sessionDescriptionAndErrorsCannotExposeSecrets() {
        val snapshot = SessionSnapshot("test", mapOf("xs" to "private-secret"), "test-agent")
        assertFalse(snapshot.toString().contains("private-secret"))
        assertEquals("SESSION_STORAGE", Failures.classify("SESSION_READ_FAILED").code)
    }
    @Test fun authIsSelectedOnlyForSupportedPlatformHosts() {
        assertEquals(LoginSite.FACEBOOK, LoginSite.forUrl("https://fb.watch/abc"))
        assertEquals(LoginSite.INSTAGRAM, LoginSite.forUrl("https://www.instagram.com/stories/example/123/"))
        assertNull(LoginSite.forUrl("https://facebook.com.evil.org/"))
        assertEquals(LoginSite.BILIBILI, LoginSite.forUrl("https://b23.tv/test"))
        assertEquals(LoginSite.BILIBILI, LoginSite.forUrl("https://www.bilibili.com/video/BV1KHymzzEVz"))
        assertNull(LoginSite.forUrl("https://bilibili.com.evil.org/video/BV1"))
        assertNull(LoginSite.forUrl("https://www.youtube.com/watch?v=abc"))
    }
}
