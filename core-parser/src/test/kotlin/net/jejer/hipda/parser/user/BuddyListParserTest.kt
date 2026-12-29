package net.jejer.hipda.parser.user

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BuddyListParserTest {

    @Test
    fun parse_realSamples_extractsCommentedAndEmptyItems_ignoresMalformedInputAndEmptyCells() {
        val html = """
            <html><body>
              <div id="umenu"><a href="space.php?uid=1">Me</a></div>
              <div class="threadlist datalist">
                <div class="itemtitle s_clear">
                  <h1>我的好友</h1>
                  <ul>
                    <li class="current"><a href="my.php?item=buddylist"><span>好友</span></a></li>
                    <li><a href="my.php?item=buddylist&amp;type=fans"><span>关注</span></a></li>
                  </ul>
                </div>
                <div class="datalist">
                  <table cellspacing="0" cellpadding="0" class="datatable">
                    <tr>
                      <td valign="top">
                        <div class="friendavatar">
                          <a href="space.php?uid=609"><img src="https://img02.4d4y.com/forum/uc_server/data/avatar/000/00/06/09_avatar_small.jpg" /></a>
                        </div>
                        <div class="friendinfo">
                          <h5 class="buddyname"><a href="space.php?uid=609">OK</a></h5>
                          <p>
                            <span id="commenthide_609">vr</span>
                            <span id="commentedit_609">[<a href="javascript:;">+编辑备注</a>]</span>
                            <span id="commentbox_609" style="display:none">
                              <input name="comment_609" value="wrong_from_input" id="comment_609" onBlur="updatecomment(609)"/ size="30">
                            </span>
                          </p>
                        </div>
                      </td>
                      <td valign="top">
                        <div class="friendavatar">
                          <a href="space.php?uid=634860"><img src="https://img02.4d4y.com/forum/uc_server/images/noavatar_small.gif" /></a>
                        </div>
                        <div class="friendinfo">
                          <h5 class="buddyname"><a href="space.php?uid=634860">虾仁菜脯</a></h5>
                          <p><span id="commenthide_634860"></span></p>
                        </div>
                      </td>
                    </tr>
                    <tr>
                      <td valign="top">
                        <div class="friendinfo">
                          <h5 class="buddyname"><a href="space.php?uid=507214">milanxu</a></h5>
                        </div>
                      </td>
                      <td></td>
                    </tr>
                    <tr></tr>
                  </table>
                </div>
              </div>
            </body></html>
        """.trimIndent()

        val result = BuddyListParser.parse(html, avatarBaseUrl = "https://www.4d4y.com/forum/uc_server/data/avatar/")
        assertTrue(result is BuddyListParseResult.Success)
        val items = (result as BuddyListParseResult.Success).items
        assertEquals(3, items.size)

        assertEquals("609", items[0].uid)
        assertEquals("OK", items[0].username)
        assertEquals("vr", items[0].comment)
        assertEquals("https://img02.4d4y.com/forum/uc_server/data/avatar/000/00/06/09_avatar_middle.jpg", items[0].avatarUrl)

        assertEquals("634860", items[1].uid)
        assertEquals("虾仁菜脯", items[1].username)
        assertEquals("", items[1].comment)
        assertEquals("https://www.4d4y.com/forum/uc_server/data/avatar/000/63/48/60_avatar_middle.jpg", items[1].avatarUrl)

        assertEquals("507214", items[2].uid)
        assertEquals("milanxu", items[2].username)
        assertEquals("", items[2].comment)
    }

    @Test
    fun parse_loginPage_returnsLoginRequired() {
        val html = """<html><body><form action="logging.php?action=login"></form></body></html>"""
        assertEquals(BuddyListParseResult.LoginRequired, BuddyListParser.parse(html))
    }

    @Test
    fun parse_emptyTable_returnsEmptySuccess() {
        val html = """<html><body><div id="umenu"><a href="space.php?uid=1">Me</a></div><table class="datatable"><tr></tr></table></body></html>"""
        assertEquals(BuddyListParseResult.Success(emptyList()), BuddyListParser.parse(html))
    }
}
