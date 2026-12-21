package tw.eric.streampocket

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BrowserMediaTest {
    @Test fun targetIdFromReelVideoAndWatchUrls() {
        assertEquals("100000000000003", BrowserMedia.targetVideoId("https://www.facebook.com/reel/100000000000003?s=yWDuG2&fs=e&share_url=x"))
        assertEquals("100000000000003", BrowserMedia.targetVideoId("https://m.facebook.com/reel/100000000000003/"))
        assertEquals("123456789012", BrowserMedia.targetVideoId("https://www.facebook.com/reels/123456789012"))
        assertEquals("987654321098", BrowserMedia.targetVideoId("https://www.facebook.com/somepage/videos/987654321098/"))
        assertEquals("987654321098", BrowserMedia.targetVideoId("https://www.facebook.com/somepage/videos/a-title/987654321098"))
        assertEquals("555555555555", BrowserMedia.targetVideoId("https://www.facebook.com/watch/?v=555555555555&ref=share"))
        assertEquals("555555555555", BrowserMedia.targetVideoId("https://m.facebook.com/watch?mibextid=x&v=555555555555"))
        assertEquals("444444444444", BrowserMedia.targetVideoId("https://www.facebook.com/video.php?v=444444444444"))
    }
    @Test fun noTargetIdForShareLinksPermalinksAndOtherSites() {
        assertNull(BrowserMedia.targetVideoId("https://www.facebook.com/share/v/EXAMPLE2/"))
        assertNull(BrowserMedia.targetVideoId("https://www.facebook.com/groups/123456789/permalink/987654321/"))
        assertNull(BrowserMedia.targetVideoId("https://www.facebook.com/watch/?v=abc"))
        assertNull(BrowserMedia.targetVideoId("https://www.facebook.com/somepage/posts/987654321098"))
        assertNull(BrowserMedia.targetVideoId("http://www.facebook.com/reel/100000000000003"))
        assertNull(BrowserMedia.targetVideoId("https://facebook.com.example.org/reel/100000000000003"))
        assertNull(BrowserMedia.targetVideoId("https://www.instagram.com/reel/100000000000003/"))
    }
    @Test fun sanitizedFormatsKeepOnlyAllowListedHostsAndFields() {
        val page = listOf(
            JSONObject("""{"format_id":"browser-dash-v0","url":"https://video.xx.fbcdn.net/v/a.mp4?oh=1","ext":"mp4","vcodec":"avc1.64001F","acodec":"none","width":720,"height":1280,"fps":30,"tbr":1200.5,"http_headers":{"Cookie":"x"},"format_note":"DASH 影像"}"""),
            JSONObject("""{"format_id":"browser-dash-a0","url":"https://video.xx.fbcdn.net/v/b.mp4?oh=2","ext":"m4a","vcodec":"none","acodec":"mp4a.40.5"}"""),
            JSONObject("""{"format_id":"browser-x","url":"https://evil.example.org/a.mp4"}"""),
            JSONObject("""{"format_id":"browser-y","url":"http://video.xx.fbcdn.net/a.mp4"}"""),
            JSONObject("""{"format_id":"bad id","url":"https://video.xx.fbcdn.net/c.mp4"}"""),
            JSONObject("""{"format_id":"browser-dup","url":"https://video.xx.fbcdn.net/v/a.mp4?oh=1"}"""),
            JSONObject("""{"format_id":"browser-z","url":"https://video.xx.fbcdn.net/d.mp4","ext":"exe","height":99999}"""))
        val clean = BrowserMedia.sanitizeFormats(page)
        assertEquals(listOf("browser-dash-v0", "browser-dash-a0", "browser-z"), clean.map { it.getString("format_id") })
        assertFalse(clean[0].has("http_headers"))
        assertEquals(1280, clean[0].getInt("height")); assertEquals("none", clean[0].getString("acodec"))
        assertEquals("m4a", clean[1].getString("ext")); assertEquals("mp4", clean[2].getString("ext"))
        assertFalse(clean[2].has("height"))
        assertTrue(clean.all { it.getString("protocol") == "https" })
    }
    @Test fun dashVideoAndAudioBecomeMergedPlanWithAudioExpected() {
        val formats = BrowserMedia.sanitizeFormats(listOf(
            JSONObject("""{"format_id":"browser-dash-v0","url":"https://video.xx.fbcdn.net/v.mp4","ext":"mp4","vcodec":"avc1.640028","acodec":"none","width":720,"height":1280,"tbr":1500}"""),
            JSONObject("""{"format_id":"browser-dash-v1","url":"https://video.xx.fbcdn.net/w.mp4","ext":"mp4","vcodec":"avc1.64001F","acodec":"none","width":540,"height":960,"tbr":700}"""),
            JSONObject("""{"format_id":"browser-dash-a0","url":"https://video.xx.fbcdn.net/a.mp4","ext":"m4a","vcodec":"none","acodec":"mp4a.40.5","tbr":64}""")))
        val info = JSONObject().put("duration", 21.4).put("formats", org.json.JSONArray(formats))
        val plans = MediaInfo.parse(info, "https://www.facebook.com/reel/100000000000003").plans()
        val best = plans.first()
        assertEquals("browser-dash-v0+browser-dash-a0", best.selector)
        assertTrue(best.selector.startsWith("browser-"))
        assertTrue(best.merge); assertTrue(best.expectAudio); assertEquals("mp4", best.container); assertEquals(1280, best.height)
        assertEquals("browser-dash-v1+browser-dash-a0", plans[1].selector)
    }
    @Test fun scriptCallPassesTargetAsParameterNotGlobal() {
        val script = "(() => { return typeof TARGET_ID; })()\n"
        assertEquals("((TARGET_ID) => (() => { return typeof TARGET_ID; })())(\"100000000000003\")", BrowserMedia.scriptCall(script, "100000000000003"))
        assertEquals("((TARGET_ID) => (() => { return typeof TARGET_ID; })())(null)", BrowserMedia.scriptCall(script, null))
        assertTrue(BrowserMedia.scriptCall(script, "1\");alert(1);//").endsWith("(null)"))
        assertFalse(BrowserMedia.scriptCall(script, "123456789").contains("const "))
    }
    @Test fun facebookEngineKeepsDesktopPageInstagramKeepsSessionAgent() {
        val ua = "Mozilla/5.0 (Linux; Android 16; wv) Mobile Safari/537.36"
        assertTrue(sessionUserAgentArguments(LoginSite.FACEBOOK, ua).isEmpty())
        assertEquals(listOf("--user-agent", ua), sessionUserAgentArguments(LoginSite.INSTAGRAM, ua))
    }
    @Test fun timeoutCodeCarriesOnlySafeReason() {
        assertEquals("BROWSER_SOURCE_TIMEOUT", BrowserMedia.timeoutCode(null))
        assertEquals("BROWSER_SOURCE_TIMEOUT:blob_no_json", BrowserMedia.timeoutCode("blob_no_json"))
        assertEquals("BROWSER_SOURCE_TIMEOUT", BrowserMedia.timeoutCode("x; rm -rf"))
    }
    @Test fun newBrowserFailuresAreClassifiedBeforeGenericTimeout() {
        assertEquals("BROWSER_SOURCE_MSE_ONLY", Failures.classify("BROWSER_SOURCE_MSE_ONLY").code)
        assertEquals("BROWSER_LOGIN_REQUIRED", Failures.classify("BROWSER_SOURCE_TIMEOUT:login").code)
        assertEquals("BROWSER_LOGIN_REQUIRED", Failures.classify("BROWSER_SOURCE_TIMEOUT:verification").code)
        assertEquals("BROWSER_SOURCE_MOVED", Failures.classify("BROWSER_SOURCE_TIMEOUT:other_reel").code)
        assertEquals("BROWSER_SOURCE_UNAVAILABLE", Failures.classify("BROWSER_SOURCE_TIMEOUT:blob_unknown_target").code)
        assertEquals("BROWSER_SOURCE_UNAVAILABLE", Failures.classify("BROWSER_SOURCE_TIMEOUT").code)
        assertEquals("BROWSER_SOURCE_UNAVAILABLE", Failures.classify("BROWSER_SOURCE_UNAVAILABLE").code)
    }
}
