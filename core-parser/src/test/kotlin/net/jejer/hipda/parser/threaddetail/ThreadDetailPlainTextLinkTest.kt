package net.jejer.hipda.parser.threaddetail

import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ThreadDetailPlainTextLinkTest {
    private fun spans(html: String): List<InlineSpan> {
        val blocks = ThreadDetailParser.parseContentBlocks(Jsoup.parseBodyFragment(html).body())
        return (blocks.single() as ContentBlock.Text).spans
    }

    @Test
    fun bilibiliPlayerBecomesALinkWithoutRenderingForeignFrameContent() {
        val link = "https://player.bilibili.com/player.html?bvid=BV1B7411m7LV&cid=239"
        for (tag in listOf("iframe", "embed")) {
            val src = link.removePrefix("https:").replace("&", "&amp;")
            val html = """<$tag src="$src"></$tag><iframe src="https://player.bilibili.com.invalid/player.html?aid=12"></iframe>"""
            assertEquals(listOf(InlineSpan.Link(link, link)), spans(html))
        }
    }

    @Test
    fun wrappersAndPunctuationRemainInTheOriginalText() {
        val first = "https://b23.tv/abc"
        val second = "HTTPS://Shop.Example.TECHNOLOGY:8443/path"
        assertEquals(
            listOf(
                InlineSpan.Plain("前文("),
                InlineSpan.Link(first, first),
                InlineSpan.Plain(").,;!?]后文【"),
                InlineSpan.Link(second, second),
                InlineSpan.Plain("】，结束。"),
            ),
            spans("前文($first).,;!?]后文【$second】，结束。"),
        )
    }

    @Test
    fun balancedDelimitersAndQueryPunctuationSurviveEvenAtTheEnd() {
        for (url in listOf(
            "https://en.wikipedia.org/wiki/Foo_(bar_(baz))",
            "https://example.com/search?ids[]=1,2;3&to=a+b%40mail.org&tag=~x!y#part(2)",
            "https://example.com?next=https://example.org/a?x=1&key=a=b==",
            "https://example.com/path?q=(foo,bar)&arr[0]",
            "https://example.com/?q=%E4%B8%AD%E6%96%87&email=a@b.co",
        )) {
            assertEquals(
                listOf(InlineSpan.Plain("看["), InlineSpan.Link(url, url), InlineSpan.Plain("]。后文")),
                spans("看[${url.replace("&", "&amp;")}]。后文"),
                url,
            )
        }
    }

    @Test
    fun adjacentLinksDoNotAbsorbEachOtherOrChineseProse() {
        val first = "https://a.com/a"
        val second = "http://b.org/b?x=1"
        val third = "https://c.net/z"
        assertEquals(
            listOf(
                InlineSpan.Link(first, first), InlineSpan.Plain(","),
                InlineSpan.Link(second, second), InlineSpan.Plain("之后（"),
                InlineSpan.Link(third, third), InlineSpan.Plain("）继续"),
            ),
            spans("$first,${second}之后（$third）继续"),
        )
        assertEquals(
            listOf(InlineSpan.Link(first, first), InlineSpan.Plain("(说明)和更多内容")),
            spans("$first(说明)和更多内容"),
        )
    }

    @Test
    fun legacyBareHostsProtocolRelativeUrlsAndEmailKeepTheirTypes() {
        assertEquals(
            listOf(
                InlineSpan.Link("www.test.org/path", "https://www.test.org/path"),
                InlineSpan.Plain("、"),
                InlineSpan.Link("hi-pda.com", "https://hi-pda.com"),
                InlineSpan.Plain("、"),
                InlineSpan.Link("//3.cn/-aB12", "https://3.cn/-aB12"),
                InlineSpan.Plain("；邮箱("),
                InlineSpan.Email("A.b+tag@Mail.Example.TECHNOLOGY"),
                InlineSpan.Plain(")。"),
            ),
            spans("www.test.org/path、hi-pda.com、//3.cn/-aB12；邮箱(A.b+tag@Mail.Example.TECHNOLOGY)。"),
        )
    }

    @Test
    fun smallFontReplacementChangesOnlyTheTargetAndExplicitHrefsKeepPunctuation() {
        val old = "https://www.hi-pda.com/forum/viewthread.php?tid=42"
        val format = TextFormat(smallFont = true)
        assertEquals(
            listOf(
                InlineSpan.Plain("(", format),
                InlineSpan.Link(old, old.replace("hi-pda", "4d4y"), isSmallFont = true),
                InlineSpan.Plain(")", format),
                InlineSpan.Link(old, old),
                InlineSpan.Link("原链接", "https://example.com/q?text=wow!"),
            ),
            spans("""<font size="1">($old)</font>$old<a href="https://example.com/q?text=wow!">原链接</a>"""),
        )
    }

    @Test
    fun longLabelsAreNotTruncatedIntoDifferentHosts() {
        val longDomain = List(3) { "a".repeat(60) }.joinToString(".") + "." + "B".repeat(63)
        val url = "https://$longDomain/index"
        assertEquals(listOf(InlineSpan.Link(url, url)), spans(url))
        val invalid = "https://example.${"a".repeat(64)}/ 版本1.2.3 ftp://example.com/file"
        assertEquals(listOf(InlineSpan.Plain(invalid)), spans(invalid))
    }
}
