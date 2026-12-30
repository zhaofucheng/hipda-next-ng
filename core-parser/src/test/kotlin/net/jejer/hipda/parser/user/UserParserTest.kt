package net.jejer.hipda.parser.user

import net.jejer.hipda.parser.SampleFixtures
import org.jsoup.Jsoup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class UserParserTest {

    @Test
    fun parseUserInfo_realSampleParsesAllFieldsWithoutMutatingDom() {
        val doc = SampleFixtures.parseSampleDocument(SAMPLE_USER_PROFILE)
        val before = doc.outerHtml()

        val profile = UserParser.parseUserInfo(doc)
        assertEquals(before, doc.outerHtml(), "UserParser.parseUserInfo must not mutate Document")
        assertEquals("10000", profile.uid)
        assertEquals("HiUser", profile.username)
        assertTrue(profile.isOnline)
        assertEquals(
            "https://img02.4d4y.com/forum/uc_server/data/avatar/000/01/00/00_avatar_middle.jpg",
            profile.avatarUrl,
        )
        assertEquals("00000000", profile.formhash)
        assertTrue(profile.meta.session.isLoggedIn)
        assertTrue(profile.detail.contains("用户组: 初级会员"))
        assertTrue(profile.detail.contains("注册日期: 2011-4-13"))
        assertTrue(profile.detail.contains("积分: 6"))
        assertFalse(profile.detail.contains("信用评价"))
        assertFalse(profile.detail.contains("注册 IP"))
        assertFalse(profile.detail.contains("上次访问 IP"))
        assertTrue(profile.detail.contains("上次访问:"))
        assertTrue(profile.detail.contains("在线时间:"))
        assertNull(profile.managementRole)
        assertFalse(profile.detail.contains("eccredit.php"))
    }

    @Test
    fun parseUserInfo_onlyRecognizesExplicitRoleAndOmitsPrivateAddresses() {
        fun read(group: String) = UserParser.parseUserInfo(
            """
                <div id="profilecontent"><div class="itemtitle">
                <h1>管理员</h1><ul><li>(UID: 1001)</li></ul></div>
                <h3 class="blocktitle">用户组：<a>$group</a></h3>
                <div class="s_clear"><ul class="commonlist">
                <li>注册IP：192.0.2.1</li><li>上次访问 ip: 192.0.2.2</li>
                <li>帖子: 310 篇</li><li>签名: 超级版主</li></ul></div>
                <h3 class="blocktitle">积分: 60000</h3></div>
            """.trimIndent(),
        )
        val ordinary = read("正式会员")
        assertNull(ordinary.managementRole)
        assertFalse(ordinary.detail.contains("192.0.2."))
        assertTrue(ordinary.detail.contains("帖子: 310 篇"))
        assertEquals("管理员", read("管理猿").managementRole)
        assertEquals("超级版主", read("超级版主").managementRole)
        val moderator = read("版主")
        assertEquals("版主", moderator.managementRole)
        assertFalse(moderator.detail.contains("用户组"))
    }

    @Test
    fun parseUserInfo_offlineAndMinimalPageReturnsNullOptionalFields() {
        val html = """
            <html><body>
              <div id="profilecontent">
                <div class="itemtitle">
                  <h1>OfflineUser<img src="images/default/offline_buddy.gif" /></h1>
                  <ul><li>(UID: 20202)</li></ul>
                </div>
              </div>
            </body></html>
        """.trimIndent()
        val profile = UserParser.parseUserInfo(html)
        assertEquals("20202", profile.uid)
        assertEquals("OfflineUser", profile.username)
        assertFalse(profile.isOnline)
        assertNull(profile.avatarUrl)
        assertNull(profile.formhash)
        assertEquals("", profile.detail)
    }

    @Test
    fun parseUserInfo_decodesDoubleEscapedEntitiesInProfileDetailSections() {
        // R-B9b S4：锁死 UserParser.parseUserInfo 在 blocktitle 与 commonlist li 两处的二次实体解码
        val html = """
            <html><body>
              <div id="profilecontent">
                <div class="itemtitle">
                  <h1>EmojiUser</h1>
                  <ul><li>(UID: 30303)</li></ul>
                </div>
              </div>
              <div class="main">
                <h3 class="blocktitle">个人简介 &amp;#128512;</h3>
                <div class="s_clear">
                  <ul class="commonlist">
                    <li>签名: 每日一果 &amp;#127822;</li>
                  </ul>
                </div>
                <h3 class="blocktitle">论坛统计</h3>
              </div>
            </body></html>
        """.trimIndent()

        val profile = UserParser.parseUserInfo(html)
        assertEquals("30303", profile.uid)
        assertEquals("EmojiUser", profile.username)
        assertTrue(profile.detail.contains("个人简介 😀"), "blocktitle double-escaped entity must be decoded")
        assertTrue(profile.detail.contains("签名: 每日一果 🍎"), "commonlist li double-escaped entity must be decoded")
        assertFalse(profile.detail.contains("&#128512;"))
        assertFalse(profile.detail.contains("&#127822;"))
    }

    @Test
    fun parseBlacklist_coversPopulatedDeduplicatedEmptyConfirmedAndInvalidPages() {
        val populatedHtml = """
            <html><body><ul class="commonlist"><li><a href="space.php?username=Ignore">其他</a></li></ul>
              <div class="blacklist">
                <ul class="commonlist">
                  <li><a href="space.php?username=Alice">Alice</a></li>
                  <li><a href="space.php?username=Bob&amp;extra=1">Bob</a></li>
                  <li><a href="space.php?username=Alice">Alice 重复</a></li>
                  <li><a href="space.php?uid=99999">无 username 参数应忽略</a></li>
                  <li><a href="space.php?uid=88">坛友</a></li>
                  <li><a href="other.php?username=Ignored">Ignored</a></li>
                </ul>
              </div>
            </body></html>
        """.trimIndent()
        val populatedDoc = Jsoup.parse(populatedHtml)
        val before = populatedDoc.outerHtml()
        val populated = UserParser.parseBlacklist(populatedDoc)
        assertEquals(before, populatedDoc.outerHtml())
        assertEquals(
            BlacklistParseResult.Success(usernames = listOf("Alice", "Bob", "坛友"), isEmptyConfirmed = false),
            populated,
        )

        val emptyConfirmedHtml = """
            <html><body>
              <div class="blacklist"><p class="nodata">暂无数据</p></div>
            </body></html>
        """.trimIndent()
        assertEquals(
            BlacklistParseResult.Success(usernames = emptyList(), isEmptyConfirmed = true),
            UserParser.parseBlacklist(emptyConfirmedHtml),
        )

        val encodedHtml = """
            <html><body>
              <div class="blacklist">
                <ul class="commonlist">
                  <li><a href="space.php?username=%D5%C5%C8%FD">张三</a></li>
                  <li><a href="space.php?username=%E6%9D%8E%E5%9B%9B">李四</a></li>
                  <li><a href="space.php?username=John%20Doe">John Doe</a></li>
                  <li><a href="space.php?username=Jane+Doe">Jane Doe</a></li>
                </ul>
              </div>
            </body></html>
        """.trimIndent()
        assertEquals(
            BlacklistParseResult.Success(
                usernames = listOf("张三", "李四", "John Doe", "Jane Doe"),
                isEmptyConfirmed = false,
            ),
            UserParser.parseBlacklist(encodedHtml),
        )

        val emptyUnconfirmedHtml = """
            <html><body>
              <div class="blacklist"><ul class="commonlist"></ul></div>
            </body></html>
        """.trimIndent()
        assertEquals(
            BlacklistParseResult.InvalidPage("黑名单数据解析错误"),
            UserParser.parseBlacklist(emptyUnconfirmedHtml),
        )

        val missingContainerHtml = "<html><body><div class=\"alert_error\">请先登录</div></body></html>"
        assertEquals(
            BlacklistParseResult.InvalidPage("页面解析错误"),
            UserParser.parseBlacklist(missingContainerHtml),
        )
    }

    @Test
    fun parseBlacklist_gbkAmbiguousUtf8ChineseUsernames_decodesAsGb18030() {
        val html = """
            <html><body>
              <div class="blacklist">
                <ul class="commonlist">
                  <li><a href="space.php?username=%C3%A8%C3%A8">猫猫</a></li>
                  <li><a href="space.php?username=%C3%AB%C3%AB">毛毛</a></li>
                  <li><a href="space.php?username=%C4%BE%C4%BE">木木</a></li>
                  <li><a href="space.php?username=%C5%A3%C5%A3">牛牛</a></li>
                  <li><a href="space.php?username=%C5%AF%C5%AF">暖暖</a></li>
                  <li><a href="space.php?username=%C5%B5%C5%B5">诺诺</a></li>
                </ul>
              </div>
            </body></html>
        """.trimIndent()
        assertEquals(
            BlacklistParseResult.Success(
                usernames = listOf("猫猫", "毛毛", "木木", "牛牛", "暖暖", "诺诺"),
                isEmptyConfirmed = false,
            ),
            UserParser.parseBlacklist(html),
        )
    }

    companion object {
        private const val SAMPLE_USER_PROFILE = "user_info/user_profile.html"
    }
}
