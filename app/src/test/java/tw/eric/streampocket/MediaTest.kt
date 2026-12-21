package tw.eric.streampocket

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MediaTest {
    private fun format(json: String, duration: Double? = 10.0) = MediaFormat.parse(JSONObject(json), duration)!!
    @Test fun exactAndEstimatedSizesStayDistinct() {
        assertEquals(SizeEstimate(1000, false), format("""{"format_id":"v","filesize":1000}""").size)
        assertEquals(SizeEstimate(2000, true), format("""{"format_id":"v","filesize_approx":2000}""").size)
        assertEquals(SizeEstimate(125000, true), format("""{"format_id":"v","tbr":100}""").size)
        assertNull(format("""{"format_id":"v"}""").size.bytes)
        assertNull((SizeEstimate(1000, false) + SizeEstimate(null)).bytes)
    }
    @Test fun separatedVideoIncludesChosenAudioAndSize() {
        val video = format("""{"format_id":"137","ext":"mp4","height":1080,"fps":60,"vcodec":"avc1","acodec":"none","filesize":1000}""")
        val audio = format("""{"format_id":"140","ext":"m4a","vcodec":"none","acodec":"mp4a","abr":128,"filesize":200}""")
        val plan = MediaInfo("https://example.org/a", "test", "", "test", "", 10.0, listOf(video, audio)).plans().first()
        assertEquals("137+140", plan.selector); assertEquals(1200L, plan.size.bytes)
        assertTrue(plan.merge); assertTrue(plan.expectAudio); assertTrue(plan.size.estimated)
        assertEquals("mp4", plan.container)
    }
    @Test fun incompatibleAudioUsesMkvWithoutFakeMp4Label() {
        val v = format("""{"format_id":"1","ext":"mp4","height":720,"vcodec":"avc1","acodec":"none"}""")
        val a = format("""{"format_id":"2","ext":"webm","vcodec":"none","acodec":"opus"}""")
        val p = MediaInfo("", "", "", "", "", 10.0, listOf(v,a)).plans().first()
        assertEquals("mkv", p.container); assertEquals("1+2", p.selector)
    }
    @Test fun unavailableAudioCannotCreateSilentHighResolutionOption() {
        val v = format("""{"format_id":"1","ext":"mp4","height":1080,"vcodec":"avc1","acodec":"none"}""")
        val mux = format("""{"format_id":"18","ext":"mp4","height":360,"vcodec":"avc1","acodec":"aac"}""")
        val plans = MediaInfo("", "", "", "", "", 10.0, listOf(v,mux)).plans()
        assertFalse(plans.any { !it.audioOnly && it.height == 1080 })
    }
    @Test fun audioTranscodeIsEstimatedAtTargetBitrate() {
        val a = format("""{"format_id":"a","ext":"webm","vcodec":"none","acodec":"opus","filesize":200}""")
        val p = MediaInfo("", "", "", "", "", 10.0, listOf(a)).plans().first { it.container == "mp3" }
        assertEquals(240000L, p.size.bytes); assertTrue(p.convertAudio); assertTrue(p.size.estimated)
    }
    @Test fun linksPreserveFunctionalParametersAndStripKnownTracking() {
        assertEquals("https://www.bilibili.com/video/BV123?p=2", Links.extract("看看這個 https://www.bilibili.com/video/BV123?p=2&vd_source=abc。"))
        assertEquals("https://youtu.be/abc?list=123&sig=a%2Bb", Links.extract("youtu.be/abc?list=123&sig=a%2Bb&si=xx"))
        assertEquals("通用網站", Links.platform("https://youtube.com.evil.test/watch?v=a"))
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsMissingUrl() { Links.extract("沒有網址") }
    @Test(expected = IllegalArgumentException::class) fun rejectsCredentialsInUrl() { Links.extract("https://user:pass@example.org/test") }
    @Test fun drmFormatsAreNotShown() { assertNull(MediaFormat.parse(JSONObject("""{"format_id":"1","has_drm":true}"""), 10.0)) }
    @Test fun filenameCannotEscapeFolder() { assertFalse(Links.filename("../../a:b?c/\n").contains('/')) }
    @Test fun plansRoundTripWithoutLosingFormatSelection() {
        val p = DownloadPlan("137+140", "mp4", 1080, 60.0, "h264/aac", SizeEstimate(500, true), true)
        assertEquals(p, DownloadPlan.parse(p.json()))
    }
    @Test fun failureClassificationNeverReturnsRawSecrets() {
        val f = Failures.classify("HTTP 403 https://host/a?token=SECRET Cookie=PASSWORD")
        assertEquals("ACCESS_RESTRICTED", f.code); assertFalse(f.message.contains("SECRET")); assertFalse(f.retryable)
    }
}
