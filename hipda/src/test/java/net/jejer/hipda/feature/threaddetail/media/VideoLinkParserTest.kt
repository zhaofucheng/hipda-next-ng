package net.jejer.hipda.feature.threaddetail.media

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class VideoLinkParserTest {
    private val bv = "BV1xx411c7mD"
    private val youtube = "dQw4w9WgXcQ"

    @Test
    fun bilibili_playerAndShareUrlsPreservePartAndSecondsWithoutForwardingOtherOptions() {
        val av42Bv = VideoLinkParser.avToBv(42L)
        assertEquals("BV17x411w7KC", VideoLinkParser.avToBv(170001L))
        val av59285781Bv = VideoLinkParser.avToBv(59285781L)
        assertEquals(12, av59285781Bv.length)
        assertEquals("BV1", av59285781Bv.take(3))
        for ((url, expectedParam, expectedEmbedId, expectedDeepLinkId) in listOf(
            listOf("https://WWW.BILIBILI.COM/video/$bv/?p=2&t=30&foo=1", "bvid", bv, bv),
            listOf("https://m.bilibili.com/video/av42?p=2&t=30", "bvid", av42Bv, "42"),
            listOf("https://PLAYER.BILIBILI.COM/player.html?bvid=$bv&aid=42&p=2&t=30&autoplay=0", "bvid", bv, bv),
            listOf("https://player.bilibili.com/player.html?aid=42&page=2&t=30", "bvid", av42Bv, "42"),
        )) {
            val video = requireNotNull(VideoLinkParser.parse(url))
            val embed = requireNotNull(video.embedUrl).toHttpUrl()
            assertEquals("player.bilibili.com", embed.host)
            assertEquals(expectedEmbedId, embed.queryParameter(expectedParam))
            assertEquals("2", embed.queryParameter("p"))
            assertEquals("30", embed.queryParameter("t"))
            assertEquals(listOf("true"), embed.queryParameterValues("autoplay"))
            assertEquals("true", embed.queryParameter("danmakuClosed"))
            assertNull(embed.queryParameter("foo"))
            assertEquals("bilibili://video/$expectedDeepLinkId?p=2&t=30", video.appDeepLink)
            assertEquals(url.toHttpUrl().toString(), video.originalUrl)
        }
    }

    @Test
    fun bilibili_playerKeepsExplicitCidAheadOfPartAndDiscardsTracking() {
        val src = "https://player.bilibili.com/player.html?bvid=$bv&cid=12345678901&p=2&t=9&share=abc"
        val embed = requireNotNull(VideoLinkParser.parse(src)?.embedUrl).toHttpUrl()
        assertEquals("12345678901", embed.queryParameter("cid"))
        assertNull(embed.queryParameter("p"))
        assertEquals("9", embed.queryParameter("t"))
        assertEquals(setOf("bvid", "cid", "t", "autoplay", "danmaku", "danmakuClosed"), embed.queryParameterNames)
        val invalid = requireNotNull(VideoLinkParser.parse(src.replace("12345678901", "-1"))?.embedUrl).toHttpUrl()
        assertNull(invalid.queryParameter("cid"))
        assertEquals("2", invalid.queryParameter("p"))
    }

    @Test
    fun bilibili_rejectsMalformedIdsAndDropsInvalidOffsets() {
        for (query in listOf("bvid=bad", "bvid=$bv%26x", "aid=0", "aid=1abc", "aid=-1")) {
            assertNull(VideoLinkParser.parse("https://player.bilibili.com/player.html?$query"))
        }
        assertNull(VideoLinkParser.parse("https://www.bilibili.com/search?bvid=$bv"))
        assertNull(VideoLinkParser.parse("https://player.bilibili.com.example.org/player.html?aid=42"))
        for (value in listOf("-1", "0", "2147483648", "1%26x%3D2", "%2B1", "2.5")) {
            val video = requireNotNull(VideoLinkParser.parse("https://bilibili.com/video/$bv?p=$value&t=$value"))
            val embed = requireNotNull(video.embedUrl).toHttpUrl()
            assertNull(embed.queryParameter("p"))
            assertNull(embed.queryParameter("t"))
            assertEquals("bilibili://video/$bv", video.appDeepLink)
        }
    }

    @Test
    fun bilibili_unresolvedLinksNeverGoDirectlyToWebView() {
        for (url in listOf(
            "https://b23.tv/abc?share_source=copy",
            "https://www.bilibili.com/bangumi/play/ep123?t=40",
            "https://m.bilibili.com/bangumi/play/ss42/",
            "https://live.bilibili.com/12345?spm_id_from=1",
            "https://live.bilibili.com/blanc/456",
        )) {
            val video = requireNotNull(VideoLinkParser.parse(url))
            assertEquals(VideoPlatform.BILIBILI, video.platform)
            assertFalse(video.supportsInlinePlay)
            assertEquals(if (url.startsWith("https://b23.tv/")) "abc" else null, video.shortCode)
            assertNull(video.appDeepLink)
            assertEquals(url, video.originalUrl)
        }
        assertNull(VideoLinkParser.parse("https://www.bilibili.com/bangumi/play/epabc"))
        assertNull(VideoLinkParser.parse("https://live.bilibili.com/"))
        assertNull(VideoLinkParser.parse("https://b23.tv.example.org/abc"))
        assertNull(VideoLinkParser.parse("https://b23.tv:8443/abc"))
        assertNull(VideoLinkParser.parse("https://b23.tv/abc/redirect"))
        assertNull(VideoLinkParser.parse("https://b23.tv/%2Fabc"))
    }

    @Test
    fun youtube_liveAndExistingFormsNormalizeTimestampsToSeconds() {
        for ((url, seconds) in listOf(
            "https://www.youtube.com/live/$youtube?t=1h2m3s" to "3723",
            "https://youtu.be/$youtube?t=90" to "90",
            "https://m.youtube.com/watch?v=$youtube&t=2m" to "120",
            "https://youtube.com/shorts/$youtube?t=45s" to "45",
            "https://www.youtube-nocookie.com/embed/$youtube?start=8" to "8",
            "https://youtube.com/embed/$youtube#t=3m2s" to "182",
        )) {
            val video = requireNotNull(VideoLinkParser.parse(url))
            val embed = requireNotNull(video.embedUrl).toHttpUrl()
            assertEquals("www.youtube-nocookie.com", embed.host)
            assertEquals("/embed/$youtube", embed.encodedPath)
            assertEquals(seconds, embed.queryParameter("start"))
            assertEquals(seconds, requireNotNull(video.appDeepLink).toHttpUrl().queryParameter("t"))
        }
        for (value in listOf("1s2m", "2147483648", "9999999999h", "1%26abc", "-5", "3.5")) {
            val link = requireNotNull(VideoLinkParser.parse("https://youtu.be/$youtube?t=$value"))
            assertNull(requireNotNull(link.embedUrl).toHttpUrl().queryParameter("start"))
        }
        assertNull(VideoLinkParser.parse("https://youtube.com/live/too-short"))
    }

    @Test
    fun directVideosRetainEncodedQueryAndRejectUnsafeUrls() {
        val url = "https://cdn.example.org/path/test.MP4?data=a%2Fb&sig=123"
        assertEquals(url, VideoLinkParser.parse(url)?.directVideoUrl)
        assertNull(VideoLinkParser.parse("file:///test.mp4"))
        assertNull(VideoLinkParser.parse("https://user@example.org/test.mp4"))
        assertNull(VideoLinkParser.parse("javascript:alert(1)"))
    }
}
