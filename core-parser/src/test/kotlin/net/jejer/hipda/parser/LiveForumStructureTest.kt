package net.jejer.hipda.parser

import net.jejer.hipda.parser.common.DiscuzCommonParser
import net.jejer.hipda.parser.search.SearchParser
import net.jejer.hipda.parser.simplelist.SimpleListParser
import net.jejer.hipda.parser.threaddetail.ContentBlock
import net.jejer.hipda.parser.threaddetail.ThreadDetailParser
import net.jejer.hipda.parser.threadlist.ThreadListParser
import net.jejer.hipda.parser.user.UserParser
import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** 只保留线上模板形状，不保存登录页面和真实用户内容。 */
class LiveForumStructureTest {
    @Test
    fun pidOnlyResultsExposeLimitEvenWhenSummaryOmitsIt() {
        val rows = (1..50).joinToString("") { i ->
            """<tr><td><div class="sp_list">
                <div class="sp_title"><a href="gotopost.php?pid=$i">RE:显示屏</a></div>
                <div class="sp_content">样本 $i</div>
                <div class="sp_theard"><span>版块: <a href="forumdisplay.php?fid=2">版块</a></span>
                <span>作者: <a href="space.php?uid=1">作者</a></span><span>查看: 320</span>
                <span>回复: 20</span><span>最后发表: 2026-12-26 13:34</span></div>
                </div></td></tr>"""
        }
        val html = """<div class="searchlist"><h1>结果: 找到相关主题 19196 个</h1></div>
            <div class="pages"><strong>1</strong><a href="search.php?srchtype=fulltext&amp;page=20">... 20</a></div>
            <table class="datatable">$rows</table>"""
        val page = SearchParser.parse(html, fullText = true)
        assertNull(page.searchId)
        assertEquals(50, page.items.map { it.pid }.distinct().size)
        assertEquals(20, page.maxPage)
        assertTrue(page.isTruncatedTo1000)
        assertFalse(SearchParser.parse(html.replace("19196", "1000"), true).isTruncatedTo1000)
        assertFalse(SearchParser.parse(html.replace("... 20", "... 384"), true).isTruncatedTo1000)
    }

    @Test
    fun ordinaryDownloadInImagesFolderIsNotAPictureAndLabelDoesNotStealTitle() {
        val html = """<table class="datatable"><tbody><tr>
            <th class="subject"><label><a href="forumdisplay.php?fid=6">分类</a></label>
            <a href="viewthread.php?tid=81&amp;highlight=x">资料</a>
            <img class="attach" src="images/attachicons/zip.gif" alt="附件"></th>
            <td class="author"><cite><a href="space.php?uid=2">作者</a></cite></td>
            </tr></tbody></table>"""
        val item = SearchParser.parse(html).items.single()
        assertEquals("81", item.tid)
        assertEquals("资料", item.title)
        assertTrue(item.hasAttachment)
        assertFalse(item.hasImage)
    }

    @Test
    fun inlineOriginalAndTrailingPictureSkipDecorativeIcon() {
        val html = """<div id="wrap"><div id="postlist"><div id="post_1"><table><tr>
            <td class="postauthor"><div class="postinfo"><a href="space.php?uid=1">作者</a></div></td>
            <td class="postcontent"><div class="postinfo"><strong><a><em>1</em></a></strong>
            <div class="posterinfo"><div class="authorinfo"><em>发表于 2026-12-26 12:00</em></div></div></div>
            <div class="defaultpost"><div class="postmessage"><div class="t_msgfontfix">
            <table><tr><td class="t_msgfont" id="postmessage_1">
            <img id="aimg_1" src="attachments/day_1/direct.jpg"></td></tr></table>
            <div class="postattachlist"><dl class="t_attachlist attachimg">
            <dt><img src="images/attachicons/image.gif"><em>(3 KB)</em></dt>
            <dd><p><img id="aimg_2" src="images/common/none.gif" file="attachments/day_1/end.png"></p></dd>
            </dl></div></div></div></div></td></tr></table></div></div></div>"""
        val images = ThreadDetailParser.parse(html, forumBaseUrl = "https://example.org/forum/")
            .floors.single().blocks.filterIsInstance<ContentBlock.Image>()
        assertEquals(listOf("direct.jpg", "end.png"), images.map { it.fullUrl.substringAfterLast('/') })
        assertTrue(images.all { it.thumbUrl == null })
    }

    @Test
    fun listSelectorsStayWithinEachRowAcrossStickySeparatorAndMalformedRows() {
        fun row(id: Int, picture: Boolean) = """<tbody id="normalthread_$id"><tr>
            <th class="subject"><span><a href="viewthread.php?tid=$id">主题$id</a></span>
                ${if (picture) "<img class='attach' src='images/attachicons/image_s.gif'>" else ""}</th>
            <td class="author"><cite><a href="space.php?uid=$id">作者$id</a></cite><em>时间$id</em></td>
            <td class="nums"><strong>$id</strong>/<em>80</em></td>
            <td class="lastpost"><cite>回复$id</cite><em><a>更新$id</a></em></td>
        </tr></tbody>"""
        val html = "<table>" + row(1, true) + "<tbody><tr><th class='subject'>版块主题</th></tr></tbody>" +
            "<tbody id='broken'><tr><td>跳过</td></tr></tbody>" + row(2, false) + row(3, true) + "</table>"
        val items = ThreadListParser.parse(html).threads
        assertEquals(listOf("1", "2", "3"), items.map { it.tid })
        assertEquals(listOf(true, false, false), items.map { it.isSticky })
        assertEquals(listOf(true, false, true), items.map { it.withPic })
        assertEquals(listOf("回复1", "回复2", "回复3"), items.map { it.lastPostAuthor })
    }

    @Test
    fun suppliedHeaderIsReusedByBusinessParsers() {
        val doc = Jsoup.parse("<div id=umenu></div>")
        val meta = DiscuzCommonParser.parsePageMeta(doc)
        assertSame(meta, SearchParser.parse(doc, meta = meta).meta)
        assertSame(meta, SearchParser.parse(doc, fullText = true, meta = meta).meta)
        assertSame(meta, ThreadListParser.parse(doc, meta = meta).meta)
        assertSame(meta, ThreadDetailParser.parse(doc, meta = meta).meta)
        assertSame(meta, SimpleListParser.parseMyThreads(doc, meta).meta)
        assertSame(meta, SimpleListParser.parseMyReplies(doc, meta).meta)
        assertSame(meta, SimpleListParser.parseFavoritesList(doc, meta).meta)
        assertSame(meta, UserParser.parseUserInfo(doc, meta).meta)
    }
}
