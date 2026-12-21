package tw.eric.streampocket

import org.junit.Assert.*
import org.junit.Test

class ShareTextTest {
    @Test fun facebookMissingMediaHasSpecificHonestError() {
        val failure = Failures.classify("ERROR: [facebook] 100000000000001: Cannot parse data")
        assertEquals("FACEBOOK_UNAVAILABLE", failure.code)
        assertFalse(failure.retryable)
        assertTrue(failure.message.contains("可能"))
        assertFalse(failure.message.contains("100000000000001"))
        assertEquals("ENGINE_ERROR", Failures.classify("ERROR: [other] Cannot parse data").code)
    }
    @Test fun nestedBracketCaptionKeepsExactShortLink() {
        assertEquals("https://b23.tv/9qazEQP",
            Links.extract("【【游戏王】卡组碎片-单R4=削光手卡(道化一座新卡投入)(极低组件)-哔哩哔哩】 https://b23.tv/9qazEQP"))
    }
    @Test fun bilibiliClientIdentityIsScopedToRealDomains() {
        listOf("https://b23.tv/Wn2zqjO", "https://m.bilibili.com/video/BV1Syno6wE9U").forEach {
            assertEquals(listOf("--user-agent", "StreamPocket/${BuildConfig.VERSION_NAME} (Android)", "--http-chunk-size", "10M"), platformRequestArguments(it))
        }
        listOf("https://youtube.com/watch?v=abc", "https://bilibili.com.example.org/video/x", "https://example.org/?url=b23.tv").forEach {
            assertTrue(platformRequestArguments(it).isEmpty())
        }
    }
    private val shared = "【【游戏王ocg】2026.10.13~10.18环境速览，FTK杀不完啊杀不完-哔哩哔哩】 https://b23.tv/Wn2zqjO"
    @Test fun reportedBilibiliShareDropsEntireCaption() {
        assertEquals("https://b23.tv/Wn2zqjO", Links.extract(shared))
        assertEquals("https://b23.tv/Wn2zqjO", Links.fromShare(shared))
        assertEquals("https://b23.tv/Wn2zqjO", Links.forEditing(shared))
    }
    @Test fun chineseDelimitersAndUnicodeSpacesEndTheUrl() {
        listOf("【https://b23.tv/Wn2zqjO】標題", "連結：https://b23.tv/Wn2zqjO，快來看", "標題\nhttps://b23.tv/Wn2zqjO\u00a0複製連結", "“https://b23.tv/Wn2zqjO”", "https://b23.tv/Wn2zqjO\u200b").forEach {
            assertEquals(it, "https://b23.tv/Wn2zqjO", Links.extract(it))
        }
    }
    @Test fun sharedPlatformLinksKeepIdsAndDropKnownTracking() {
        val pairs = listOf(
            "分享 https://youtu.be/abc?si=tracking" to "https://youtu.be/abc",
            "Reel https://www.instagram.com/reel/abc/?igsh=x 複製" to "https://www.instagram.com/reel/abc/",
            "貼文 https://x.com/user/status/123?s=20" to "https://x.com/user/status/123?s=20",
            "分享 https://vm.tiktok.com/ABC/。" to "https://vm.tiktok.com/ABC/",
            "影片 https://www.bilibili.com/video/BV123?p=2&share_source=copy_link" to "https://www.bilibili.com/video/BV123?p=2",
            "分享 https://www.facebook.com/reel/123?fbclid=abc" to "https://www.facebook.com/reel/123",
            "分享 https://www.threads.net/@user/post/abc" to "https://www.threads.net/@user/post/abc")
        pairs.forEach { (input, expected) -> assertEquals(expected, Links.extract(input)) }
    }
    @Test fun bilibiliLocalizedPathIsCanonicalized() {
        assertEquals("https://www.bilibili.com/video/BV1KHymzzEVz/",
            Links.extract("https://www.bilibili.com/zh-Hans/video/BV1KHymzzEVz/?share_source=copy_web&vd_source=027bd9ee68990602600799a746cb412e"))
        assertEquals("https://m.bilibili.com/video/BV1KHymzzEVz?p=2", Links.extract("https://m.bilibili.com/zh-Hant/video/BV1KHymzzEVz?p=2"))
        assertEquals("https://example.org/zh-Hans/video/1", Links.extract("https://example.org/zh-Hans/video/1"))
    }
    @Test fun closingPunctuationDoesNotDamageBalancedUrlCharacters() {
        assertEquals("https://example.org/video_(1)?sig=a%2Bb", Links.extract("看看 (https://example.org/video_(1)?sig=a%2Bb)."))
        assertEquals("https://example.org/a?q=(x)", Links.extract("https://example.org/a?q=(x)"))
    }
    @Test fun knownPlatformIsPreferredOverAnAppPromotionLink() {
        assertEquals("https://b23.tv/Wn2zqjO", Links.extract("下載 App https://example.org/app 影片 https://b23.tv/Wn2zqjO"))
    }
    @Test fun manualQueryEditingIsNotEagerlyTruncated() {
        assertEquals("https://example.org/video?", Links.forEditing("https://example.org/video?"))
        assertEquals("https://example.org/video?p=", Links.forEditing("https://example.org/video?p="))
    }
    @Test fun malformedTextRemainsEditableAndErrorsDoNotExposeSecrets() {
        assertEquals("尚未輸入網址", Links.fromShare("尚未輸入網址"))
        try { Links.extract("https://user:SECRET@example.org") ; fail("Credentials must be rejected") }
        catch (e: IllegalArgumentException) { assertFalse(e.message.orEmpty().contains("SECRET")) }
    }
    @Test fun nativeInitializationFailureBecomesActionableException() {
        for (cause in listOf(ExceptionInInitializerError("fixture"), NoClassDefFoundError("fixture"), UnsatisfiedLinkError("fixture"))) {
            try { initializeEngineRuntime<Unit> { throw cause }; fail("Expected a safe initialization exception") }
            catch (e: IllegalStateException) {
                assertSame(cause, e.cause)
                assertEquals("ENGINE_INITIALIZATION", Failures.classify(e.message.orEmpty()).code)
            }
        }
    }
}
