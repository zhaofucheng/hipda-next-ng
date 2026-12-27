package net.jejer.hipda.parser.search

import net.jejer.hipda.parser.SampleFixtures
import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SearchParserTest {

    @Test
    fun parseTitleSearch_realSampleParsesSearchIdMaxPageItemsDoubleEscapedEmojiWithoutMutatingDom() {
        val doc = SampleFixtures.parseSampleDocument(SAMPLE_SEARCH_RESULT)
        val before = doc.outerHtml()

        val page = SearchParser.parseTitleSearch(doc)
        assertEquals(before, doc.outerHtml(), "SearchParser must not mutate Document")
        assertEquals("511", page.searchId)
        assertEquals(5, page.maxPage)
        assertTrue(page.meta.session.isLoggedIn)
        assertEquals("10000", page.meta.session.uid)
        assertEquals("HiUser", page.meta.session.username)
        assertEquals("00000000", page.meta.formhash)
        assertTrue(page.items.size >= 50, "Expected >= 50 threads in search_result.html, got ${page.items.size}")

        val first = page.items[0]
        assertEquals("3478055", first.tid)
        assertNull(first.pid)
        assertEquals("送2堆puzzle解密解压拼图玩具", first.title)
        assertNull(first.snippet)
        assertEquals("insnct", first.author)
        assertEquals("638199", first.authorUid)
        assertEquals("000/63/81/99_avatar_middle.jpg", first.avatarUrl)
        assertEquals("2026-11-25", first.time)
        assertEquals("Buy & Sell 交易服务区", first.forumName)
        assertNull(first.titleColor)
        assertFalse(first.isTitleBold)

        // 真机样本第 1000 行版主高亮：style="font-weight: bold;color: #3C9D40"
        val highlightedItem = page.items.firstOrNull { it.tid == "3477742" }
        assertTrue(highlightedItem != null, "Expected highlighted thread 3477742 in search_result.html")
        assertEquals("#3C9D40", highlightedItem!!.titleColor)
        assertTrue(highlightedItem.isTitleBold)

        // 真机样本第 944 行双重转义补充平面 Emoji：&amp;#127822; -> 🍎
        val emojiItem = page.items.firstOrNull { it.tid == "3477944" }
        assertTrue(emojiItem != null, "Expected thread 3477944 in search_result.html")
        assertEquals("Apple Music 100 best albums 🍎 史上百大专辑", emojiItem!!.title)

        // 传入 avatarBaseUrl 时自动拼接规范化地址
        val withBase = SearchParser.parseTitleSearch(doc, avatarBaseUrl = "https://img02.4d4y.com/forum/uc_server/data/avatar/")
        assertEquals(
            "https://img02.4d4y.com/forum/uc_server/data/avatar/000/63/81/99_avatar_middle.jpg",
            withBase.items[0].avatarUrl,
        )
    }

    @Test
    fun parseFullTextSearch_syntheticFixtureParsesFiveSpanMetadataSnippetAndDoubleEscapedEmoji() {
        val html = """
            <html><body>
              <div id="umenu"><cite><a href="space.php?uid=10000" class="noborder">HiUser</a></cite></div>
              <div class="pages_btns s_clear">
                <div class="pages">
                  <strong>1</strong>
                  <a href="search.php?searchid=7788&amp;orderby=lastpost&amp;page=2">2</a>
                  <a href="search.php?searchid=7788&amp;orderby=lastpost&amp;page=9" class="last">... 9</a>
                  <a href="search.php?searchid=7788&amp;orderby=lastpost&amp;page=2" class="next">下一页</a>
                </div>
              </div>
              <table class="datatable">
                <tr>
                  <td>
                    <div class="sp_title"><a href="gotopost.php?pid=12345">全文标题 &amp;#128512;</a></div>
                    <div class="sp_content">命中的 <em>关键字</em> 摘要 &amp;#128076;</div>
                    <div class="sp_theard">
                      <span class="sp_w200">版块: <a href="forumdisplay.php?fid=2">Discovery</a></span>
                      <span>作者: <a href="space.php?uid=189027">tsonglin</a></span>
                      <span>查看: 1988</span>
                      <span>回复: 56</span>
                      <span class="sp_w200">最后发表: 2015-4-4 21:58</span>
                    </div>
                  </td>
                </tr>
                <tr>
                  <td>
                    <div class="sp_title"><a href="gotopost.php?pid=">缺失 pid 应跳过</a></div>
                    <div class="sp_content">ignored</div>
                    <div class="sp_theard">
                      <span>版块: <a href="forumdisplay.php?fid=2">Discovery</a></span>
                      <span>作者: <a href="space.php?uid=1">A</a></span>
                      <span>查看: 1</span>
                      <span>回复: 1</span>
                      <span>最后发表: 2020-1-1 00:00</span>
                    </div>
                  </td>
                </tr>
                <tr>
                  <td>
                    <div class="sp_title"><a href="gotopost.php?pid=99999">元数据不全的楼层</a></div>
                    <div class="sp_theard">
                      <span>版块: <a href="forumdisplay.php?fid=2">Discovery</a></span>
                      <span>作者: <a href="space.php?uid=2">B</a></span>
                    </div>
                  </td>
                </tr>
              </table>
            </body></html>
        """.trimIndent()

        val doc = Jsoup.parse(html)
        val before = doc.outerHtml()
        val page = SearchParser.parse(doc, fullText = true, avatarBaseUrl = "https://img.example.invalid/avatar")

        assertEquals(before, doc.outerHtml())
        assertEquals("7788", page.searchId)
        assertEquals(9, page.maxPage)
        assertEquals(listOf("12345", "99999"), page.items.map { it.pid })
        val partial = page.items.last()
        assertEquals(2, partial.fid)
        assertEquals("B", partial.author)
        assertNull(partial.viewCount)
        assertNull(partial.replyCount)
        assertNull(partial.time)

        val item = page.items.first()
        assertNull(item.tid)
        assertEquals("12345", item.pid)
        assertEquals("全文标题 😀", item.title)
        assertEquals("命中的 关键字 摘要 👌", item.snippet)
        assertEquals("tsonglin", item.author)
        assertEquals("189027", item.authorUid)
        assertEquals("https://img.example.invalid/avatar/000/18/90/27_avatar_middle.jpg", item.avatarUrl)
        assertEquals("2015-4-4 21:58", item.time)
        assertEquals("Discovery", item.forumName)
    }

    @Test
    fun parseFullTextSearch_keepsMissingAndExtraFieldsWithoutShiftingMetadata() {
        val html = """
            <table class="datatable">
              <tr><td>
                <div class="sp_title"><a href="gotopost.php?pid=21">已注销</a></div>
                <div class="sp_theard">
                  <span><a href="forumdisplay.php?fid=6">交易</a></span>
                  <span>查看: 208</span><span>回复: 0</span><span>最后发表：2026-12-22 03:20</span>
                </div>
              </td></tr>
              <tr><td>
                <div class="sp_title"><a href="gotopost.php?pid=22">扩展模板</a></div>
                <div class="sp_theard">
                  <span>评分: 88</span><span>回复: 4</span>
                  <span><a href="space.php?uid=13">Alice</a></span>
                  <span>最后发表: 2026-12-23 09:01</span><span>查看: 56</span>
                  <span><a href="forumdisplay.php?fid=2">Discovery</a></span>
                </div>
              </td></tr>
              <tr><td><div class="sp_title"><a href="gotopost.php?pid=23">无附加信息</a></div></td></tr>
              <tr><td><div class="sp_title"><a href="gotopost.php?pid=0">无效楼层</a></div></td></tr>
            </table>
        """.trimIndent()
        val items = SearchParser.parseFullTextSearch(html).items
        assertEquals(listOf("21", "22", "23"), items.map { it.pid })
        val (missing, extra, bare) = items
        assertNull(missing.author)
        assertNull(missing.authorUid)
        assertEquals(208, missing.viewCount)
        assertEquals(0, missing.replyCount)
        assertEquals("2026-12-22 03:20", missing.time)
        assertEquals("13", extra.authorUid)
        assertEquals("Alice", extra.author)
        assertEquals(2, extra.fid)
        assertEquals("Discovery", extra.forumName)
        assertEquals(56, extra.viewCount)
        assertEquals(4, extra.replyCount)
        assertEquals("2026-12-23 09:01", extra.time)
        assertNull(bare.fid)
        assertNull(bare.author)
        assertNull(bare.replyCount)
    }

    @Test
    fun parseTitleSearch_emptyPageAndSinglePageStrongFallback() {
        val emptyPage = SearchParser.parseTitleSearch("<html><body><p>没有找到相关主题</p></body></html>")
        assertNull(emptyPage.searchId)
        assertEquals(1, emptyPage.maxPage)
        assertTrue(emptyPage.items.isEmpty())

        val lastPageHtml = """
            <html><body>
              <div class="pages_btns"><div class="pages">
                <a href="search.php?searchid=900&amp;page=2">2</a>
                <strong>3</strong>
              </div></div>
            </body></html>
        """.trimIndent()
        val lastPage = SearchParser.parseTitleSearch(lastPageHtml)
        assertEquals("900", lastPage.searchId)
        assertEquals(3, lastPage.maxPage)

        // 无 div.pages_btns 时兜底 div.pages，以及全文搜索带 tid、缺 div.sp_content 容错
        val fallbackPagesFullText = """
            <html><body>
              <div class="pages"><a href="search.php?searchid=901&amp;page=2">2</a><strong>2</strong></div>
              <table class="datatable">
                <tr><td>
                  <div class="sp_title"><a href="redirect.php?goto=findpost&amp;pid=555&amp;ptid=444">无摘要帖</a></div>
                  <div class="sp_theard">
                    <span>版块: <a href="forumdisplay.php?fid=2">Discovery</a></span>
                    <span>作者: <a href="space.php?uid=12345">Tester</a></span>
                    <span>查看: 1</span>
                    <span>回复: 0</span>
                    <span>最后发表: 2026-11-25 19:00</span>
                  </div>
                </td></tr>
              </table>
            </body></html>
        """.trimIndent()
        val parsed = SearchParser.parse(fallbackPagesFullText, fullText = true)
        assertEquals("901", parsed.searchId)
        assertEquals(2, parsed.maxPage)
        assertEquals(1, parsed.items.size)
        assertEquals("444", parsed.items[0].tid)
        assertEquals("555", parsed.items[0].pid)
        assertNull(parsed.items[0].snippet)
        assertNull(parsed.items[0].titleColor)
        assertFalse(parsed.items[0].isTitleBold)
    }

    @Test
    fun parseTitleAndFullTextSearch_parsesHighlightStyleAndBoundariesWithoutMutatingDom() {
        val titleHtml = """
            <html><body><table>
              <tbody><tr>
                <th class="subject"><a href="viewthread.php?tid=501" style="font-weight: 700; color: #EE1B2E !important">数值 700 红字</a></th>
                <td class="author"><cite><a href="space.php?uid=1">u1</a></cite><em>2026-11-30</em></td>
                <td class="forum">Discovery</td>
              </tr></tbody>
              <tbody><tr>
                <th class="subject"><a href="viewthread.php?tid=502" style="font-weight: 600; color: #3C9D40">数值 600 绿字</a></th>
                <td class="author"><cite><a href="space.php?uid=2">u2</a></cite><em>2026-11-30</em></td>
                <td class="forum">Discovery</td>
              </tr></tbody>
              <tbody><tr>
                <th class="subject"><a href="viewthread.php?tid=503" style="FONT-WEIGHT: bolder; COLOR: #2B65B7">bolder 蓝字</a></th>
                <td class="author"><cite><a href="space.php?uid=3">u3</a></cite><em>2026-11-30</em></td>
                <td class="forum">Discovery</td>
              </tr></tbody>
              <tbody><tr>
                <th class="subject"><a href="viewthread.php?tid=504" style="font-weight: bold !important">仅加粗 important</a></th>
                <td class="author"><cite><a href="space.php?uid=4">u4</a></cite><em>2026-11-30</em></td>
                <td class="forum">Discovery</td>
              </tr></tbody>
              <tbody><tr>
                <th class="subject"><a href="viewthread.php?tid=505" style="font-weight: normal; color: #8F2A90">normal 不加粗</a></th>
                <td class="author"><cite><a href="space.php?uid=5">u5</a></cite><em>2026-11-30</em></td>
                <td class="forum">Discovery</td>
              </tr></tbody>
              <tbody><tr>
                <th class="subject"><a href="viewthread.php?tid=506" style="font-weight: 400; color: ">400 与空色</a></th>
                <td class="author"><cite><a href="space.php?uid=6">u6</a></cite><em>2026-11-30</em></td>
                <td class="forum">Discovery</td>
              </tr></tbody>
              <tbody><tr>
                <th class="subject"><a href="viewthread.php?tid=507" style=";;;bad-style">畸形样式</a></th>
                <td class="author"><cite><a href="space.php?uid=7">u7</a></cite><em>2026-11-30</em></td>
                <td class="forum">Discovery</td>
              </tr></tbody>
            </table></body></html>
        """.trimIndent()
        val titleDoc = Jsoup.parse(titleHtml)
        val titleBefore = titleDoc.outerHtml()
        val titlePage = SearchParser.parseTitleSearch(titleDoc)
        assertEquals(titleBefore, titleDoc.outerHtml(), "SearchParser.parseTitleSearch must not mutate Document")
        val titleByTid = titlePage.items.associateBy { it.tid }

        assertEquals("#EE1B2E", titleByTid.getValue("501").titleColor)
        assertTrue(titleByTid.getValue("501").isTitleBold)
        assertEquals("#3C9D40", titleByTid.getValue("502").titleColor)
        assertTrue(titleByTid.getValue("502").isTitleBold)
        assertEquals("#2B65B7", titleByTid.getValue("503").titleColor)
        assertTrue(titleByTid.getValue("503").isTitleBold)
        assertNull(titleByTid.getValue("504").titleColor)
        assertTrue(titleByTid.getValue("504").isTitleBold)
        assertEquals("#8F2A90", titleByTid.getValue("505").titleColor)
        assertFalse(titleByTid.getValue("505").isTitleBold)
        assertNull(titleByTid.getValue("506").titleColor)
        assertFalse(titleByTid.getValue("506").isTitleBold)
        assertNull(titleByTid.getValue("507").titleColor)
        assertFalse(titleByTid.getValue("507").isTitleBold)

        val fullTextHtml = """
            <html><body>
              <table class="datatable">
                <tr><td>
                  <div class="sp_title"><a href="gotopost.php?pid=8001&amp;tid=9001" style="font-weight: bold !important; color: #EE1B2E !important">全文高亮红字加粗</a></div>
                  <div class="sp_content">摘要一</div>
                  <div class="sp_theard">
                    <span>版块: <a href="forumdisplay.php?fid=2">Discovery</a></span>
                    <span>作者: <a href="space.php?uid=11">alice</a></span>
                    <span>查看: 10</span>
                    <span>回复: 2</span>
                    <span>最后发表: 2026-11-30 12:00</span>
                  </div>
                </td></tr>
                <tr><td>
                  <div class="sp_title"><a href="gotopost.php?pid=8002&amp;tid=9002" style="font-weight: 400; color: #3C9D40">全文绿字常规字重</a></div>
                  <div class="sp_content">摘要二</div>
                  <div class="sp_theard">
                    <span>版块: <a href="forumdisplay.php?fid=2">Discovery</a></span>
                    <span>作者: <a href="space.php?uid=12">bob</a></span>
                    <span>查看: 10</span>
                    <span>回复: 2</span>
                    <span>最后发表: 2026-11-30 12:01</span>
                  </div>
                </td></tr>
              </table>
            </body></html>
        """.trimIndent()
        val fullDoc = Jsoup.parse(fullTextHtml)
        val fullBefore = fullDoc.outerHtml()
        val fullPage = SearchParser.parseFullTextSearch(fullDoc)
        assertEquals(fullBefore, fullDoc.outerHtml(), "SearchParser.parseFullTextSearch must not mutate Document")
        assertEquals(2, fullPage.items.size)
        assertEquals("#EE1B2E", fullPage.items[0].titleColor)
        assertTrue(fullPage.items[0].isTitleBold)
        assertEquals("#3C9D40", fullPage.items[1].titleColor)
        assertFalse(fullPage.items[1].isTitleBold)
    }

    @Test
    fun parseTitleAndFullTextSearch_parsesMetadataSummaryAndCleansBbcodeSnippet() {
        val titleHtml = """
            <html><body>
              <div class="searchlist threadlist datatable">
                <h1>结果: 找到 “ iphone ” 相关主题 25992 个,仅显示前1000条记录,耗时 0.012 秒</h1>
              </div>
              <table>
                <tbody><tr>
                  <th class="subject">
                    <a href="viewthread.php?tid=3480196&amp;highlight=">出个<em style="color:red;">iphone</em> se3</a>
                    <img src="https://img02.4d4y.com/forum/images/attachicons/image_s.gif" alt="图片附件" class="attach" />
                  </th>
                  <td class="forum"><a href="forumdisplay.php?fid=6">Buy &amp; Sell 交易服务区</a></td>
                  <td class="author"><cite><a href="space.php?uid=7836">游泳的鱼</a></cite><em>2026-12-10</em></td>
                  <td class="nums"><strong>27</strong> / <em>5696</em></td>
                  <td class="lastpost"><cite><a href="space.php?username=AutoZero">AutoZero</a></cite><em><a href="redirect.php?tid=3480196">2026-12-23 13:25</a></em></td>
                </tr></tbody>
              </table>
            </body></html>
        """.trimIndent()
        val titlePage = SearchParser.parseTitleSearch(titleHtml)
        assertEquals(25992, titlePage.totalCount)
        assertTrue(titlePage.isTruncatedTo1000)
        val item = titlePage.items.single()
        assertEquals(6, item.fid)
        assertEquals(27, item.replyCount)
        assertEquals(5696, item.viewCount)
        assertEquals("2026-12-23 13:25", item.lastPostTime)
        assertTrue(item.hasImage)
        assertFalse(item.hasAttachment)

        val fullTextHtml = """
            <html><body>
              <div class="searchlist"><h1>结果: 找到 “ iphone ” 相关主题 340724 个,仅显示前1000条记录,耗时 秒</h1></div>
              <table class="datatable">
                <tr><td>
                  <div class="sp_title"><span>标题: </span><a href="gotopost.php?pid=75067271" target="_blank">RE:264803一个悲伤的故事</a></div>
                  <div class="sp_content">[quote]满电恢复到 372，维修过可以超充。	<em style="color:red;">iPhone</em> 3gs ~
[size=2][color=#999999]chenpei 发表于 2026-12-25 23:07[/color] [url=https://www.4d4y.com/forum/redirect.php?goto=findpost&amp;pid=75067111&amp;ptid=3467764][img]https://www.4d4y.com/forum/images/common/back.gif[/img][/url][/size ... </div>
                  <div class="sp_theard">
                    <span class="sp_w200">版块: <a href="forumdisplay.php?fid=2">Discovery</a></span>
                    <span>作者: <a href="space.php?uid=715673">多舊魚</a></span>
                    <span>查看: 13026</span>
                    <span>回复: 217</span>
                    <span class="sp_w200">最后发表: 2026-12-26 08:04</span>
                  </div>
                </td></tr>
              </table>
            </body></html>
        """.trimIndent()
        val ftPage = SearchParser.parseFullTextSearch(fullTextHtml)
        assertEquals(340724, ftPage.totalCount)
        assertTrue(ftPage.isTruncatedTo1000)
        val ftItem = ftPage.items.single()
        assertEquals("264803一个悲伤的故事", ftItem.title)
        assertEquals(2, ftItem.fid)
        assertEquals(13026, ftItem.viewCount)
        assertEquals(217, ftItem.replyCount)
        assertEquals("「引用」满电恢复到 372，维修过可以超充。 iPhone 3gs ~ ...", ftItem.snippet)
        assertFalse(ftItem.snippet.orEmpty().contains("[quote"))
        assertFalse(ftItem.snippet.orEmpty().contains("[size"))
        assertFalse(ftItem.snippet.orEmpty().contains("[url"))
        assertFalse(ftItem.snippet.orEmpty().contains("[img"))
    }

    companion object {
        private const val SAMPLE_SEARCH_RESULT = "search/search_result.html"
    }
}
