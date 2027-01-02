<div align="center">

<img src="docs/icon.png" width="84" height="84" alt="HiPDA NG+ 图标">

<h1>HiPDA NG+</h1>

<p><strong>把 HiPDA 调成你习惯的样子。</strong></p>
<p>为 HiPDA（4D4Y）坛友打造的非官方 Android 客户端。<br>
从侧栏里放什么，到标题有多粗、翻屏键在哪边，都能自己定。<br>
保留 NG 经典配色，适配手机、折叠屏、平板和墨水屏。</p>

<p>
  <a href="https://github.com/zhaofucheng/hipda-next-ng/releases/latest"><img src="https://img.shields.io/github/v/release/zhaofucheng/hipda-next-ng?style=flat-square&logo=github&label=Release" alt="最新正式版"></a>
  <img src="https://img.shields.io/badge/Android-7.0%2B-26835b?style=flat-square&logo=android&logoColor=white" alt="Android 7.0 及以上">
  <img src="https://img.shields.io/badge/Kotlin%20%2B%20Compose-Modern%20Android-007BAF?style=flat-square" alt="Kotlin 与 Jetpack Compose">
</p>

<p>
  <a href="https://github.com/zhaofucheng/hipda-next-ng/releases/latest"><strong>下载正式版 APK</strong></a>
  &nbsp; · &nbsp; <a href="docs/guides/README.md"><strong>操作图解</strong></a>
  &nbsp; · &nbsp; <a href="docs/guides/00-symbols.png">图标速查</a>
  &nbsp; · &nbsp; <a href="docs/README.md">安装与界面预览</a>
  &nbsp; · &nbsp; <a href="docs/usage-help.txt">文字版指南</a>
  &nbsp; · &nbsp; <a href="docs/release-notes.txt">更新记录</a>
</p>

</div>

## 逛论坛，先认这几个标记

**小蓝点 · 有新内容**　刷新后，点顶部「有新内容」找到第一条带点的未读帖。**`+3 ›` · 新增回复**　这帖你读过，后来又多了 3 条回复。

<p align="center">
  <a href="docs/guides/00-symbols.png"><img src="docs/guides/00-symbols.png" width="46%" alt="有新内容的小蓝点、缓存闪电、楼号箭头等 20 个图标速查"></a>
  <a href="docs/guides/01-forum.png"><img src="docs/guides/01-forum.png" width="46%" alt="同一条帖子，点标题继续读，点新增回复追新，点评论查看全部回复"></a>
</p>

- **在列表里看整帖评论**　点顶栏的摘要按钮，再点作者行的「评论 30」。上拉展开，点评论正文回复对方，点底部「参与评论」回复主题。只看评论会保留列表位置和 `+3 ›` 标记。[看评论面板](docs/guides/04-comments.png)
- **追新回复，顺手回看一楼**　点 `+3 ›` 进帖，再点分界线上的「查看主帖」。看完选「继续阅读」回到原处，有「看新增」时也可直达新回复。[看懂两个楼号](docs/guides/05-boundary.png)
- **单手点按翻屏**　在「设置 › 阅读与交互 › 悬浮与翻页」开启「点按翻屏」。点帖内阅读区左侧 1/3 看上一屏，右侧 2/3 看下一屏。也可改为上下分区，或只在墨水屏启用。[看分区示意](docs/guides/09-paging.png)
- **把搜索放到手边**　点侧栏「常用」里的四格「更多」就能找到搜索。点「常用」旁的＋可把搜索移到常用区。[看侧栏入口](docs/guides/11-sidebar.png)

[看全部操作图解](docs/guides/README.md) · [看完整更新记录](docs/release-notes.txt)

## 从三个地方开始定制

<table>
  <tr>
    <th width="33%"><a href="docs/guides/README.md#外观与配色">调色盘 · 换配色</a></th>
    <th width="33%"><a href="docs/guides/README.md#阅读设置">Aa · 调排版</a></th>
    <th width="34%"><a href="docs/guides/README.md#侧边栏">侧栏 ＋ · 排入口</a></th>
  </tr>
  <tr>
    <td valign="top"><a href="docs/guides/15-palette.png"><img src="docs/guides/15-palette.png" alt="选背景和主题色，单独调整新增回复的底色和字色"></a></td>
    <td valign="top"><a href="docs/guides/14-type.png"><img src="docs/guides/14-type.png" alt="关掉同步标题，示例中列表标题 17 sp，正文 19 sp"></a></td>
    <td valign="top"><a href="docs/guides/11-sidebar.png"><img src="docs/guides/11-sidebar.png" alt="在常用和更多之间移动入口，把搜索拖到第一行"></a></td>
  </tr>
  <tr>
    <td valign="top">喜欢清爽的列表？给新增回复换个字色，关掉数字底色，保留可点的箭头。</td>
    <td valign="top">标题想多放几个字，正文想看得大一点？关闭「同步标题」，分开调。</td>
    <td valign="top">常用搜索？点绿色加号把「搜索」放进常用，拖到第一行。</td>
  </tr>
</table>

**想单手看长帖？** 在 [Aa › 悬浮按钮](docs/guides/README.md#悬浮按钮) 里调大按钮、抬高回复键，把翻屏键拖到拇指旁。更喜欢用实体键，也可以开启音量键翻页。

## 逛版块，先看清再决定

- **找新帖和热帖**　点顶栏时间或下拉箭头。新帖可选最近 1、4、8 或 24 小时，热帖可选近一天、近两天或近一周。
- **长按速览首楼**　长文右侧有细滚动条。长按标题或正文选字复制，点图片放大，点楼主头像看资料。底栏可关注、收藏、加入待读或直达末楼。
- **少刷到不想看的内容**　点速览右上角的「隐藏」，这条帖子就从版块、新帖和热帖中移出。主动搜索仍能找到。误点可撤销，也可在「不感兴趣」里恢复。
- **闪电和淡色标题**　闪电表示第一页已有缓存，图片仍可能联网。读过的标题会变淡，深浅可在「设置 › 外观」里调。
- **自定义顶栏**　点「更多」里的图钉，最多固定 5 个按钮。版块、新帖和热帖共用一组，帖内单独设置。窄屏放不下的按钮仍在「更多」里。
- **留到稍后读**　点帖内书签，加入待读并退出帖子。待读默认保留 30 条。点齿轮可调整上限或关闭「末页提醒移出待读」。左右滑动移出单条。[看懂待读里的书签和齿轮](docs/guides/README.md#稍后待读)

## 追长帖，读得连贯也找得准

点首楼下方的「最新」，保留首楼，回复从新到旧排列。向上看更新的回复，向下看更早的回复。退出帖子后恢复默认顺序。

- **翻屏与翻页**　悬浮单箭头翻一屏，页码旁双箭头翻一页。长按双箭头或点带横线的箭头可到顶部或底部。开启预加载后，默认顺序预读下一页和末页，倒序只预读更早的一页。
- **找人和找原文**　点「楼主」筛选楼主发言，「更多 › 帖内搜索」可按正文或作者查找。点「回复 #19」前往原楼，点旁边的「预览」可原地展开或收起。点顶栏的返回提示可回到刚才的位置。
- **标题与进度**　点帖内标题查看或复制完整标题，长按回顶。默认双击正文可打开阅读进度。点按翻屏生效时双击暂停，可用「更多 › 跳转楼层」或多页帖底部的页码。
- **看图与视频**　自动高清模式下先显示缩略图，停下后加载高清图。论坛持续响应慢或多张图片卡住时，点图可单独加载高清。可原地播放哔哩哔哩和 YouTube 视频，什么值得买分享卡片支持尝试打开应用。

## 回复与用户备注

点楼层下的回复数看这一楼的讨论，点箭头回复这一楼。点楼号选「引用回复」可附上原文。想一次回几楼，长按正文选「多选」，也可写到一半点「引用 › 去帖子里选」跨页挑选。[查看回复与草稿](docs/guides/README.md#回复与草稿)

帖内回复成功后会自动定位，点「重试查看」只重新加载。在评论区回复后，可选「留在评论区」或「前往查看」。看到「发送结果未确认」时草稿会保留，先核对末页再决定是否重发。

点帖内备注可查看原 ID 或修改备注。在「设置 › 用户与过滤」里可集中管理备注、导入导出 JSON，或查看黑名单。

## 手机单手读，展开大屏并排看

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/hero-wide-3pane-dark.png">
  <img width="100%" src="docs/screenshots/hero-wide-3pane-light.png" alt="大屏三栏布局示意，左侧选版块，中间看列表，右侧读正文">
</picture>

<sub>大屏布局示例来自早期版本，当前菜单见<a href="docs/guides/README.md#侧边栏">新版侧栏图解</a>。</sub>

- **自定义侧边栏**　点分组右侧的＋可调整顺序或增减入口。「常用」和「更多」在原位切换，按各自的入口数量调整高度。入口多时会缩小下方的版块区，仍放不下时各区可单独滚动。
- **快捷开关**　原有布局保留。点「快捷开关」旁的＋，可添加滑动翻屏、点按翻屏、墨水屏配色、列表斑马格和大字阅读。两种翻屏可分别开关，普通模式下也能预设下次用的墨水屏配色。
- **页面布局**　在「设置 › 页面布局」里预览单栏、侧栏单栏和三栏。宽屏可收起侧栏只留图标，手机可选侧栏或标签行。
- **阅读排版**　Aa 支持本地字体、一键大字阅读和楼层分隔线。深色背景可选纯黑。
- **滑动翻屏**　默认关闭。开启后单指上下翻屏，普通屏还可用双指连续滚动。在「设置 › 墨水屏」可切换白底黑字或黑底白字，调节文字加粗和接读线。

## 看帖时断网怎么办？

已加载的内容可以继续看。浏览版块、热帖或帖子时，请求发出 5 秒仍无响应会自动重试一次，两次合计最多等待 30 秒。可在「设置 › 网络」关闭「自动重试」。

断网后留在原页，检测到网络恢复时会尝试接着加载一次。仍未成功可点原处的「重试」。发帖、回复和私信不会自动重发。

点侧边栏「版块」旁的读数或打开「设置 › 网络」，可查看论坛响应和建议，直接选择连接方式。默认跟随系统。加密 DNS、节点测速和论坛地址在「DNS 和更多」中。[了解连接选项和测速范围](docs/README.md#在不同网络下访问不稳定怎么办)

## 安装、更新与反馈

1. 前往 [最新正式版](https://github.com/zhaofucheng/hipda-next-ng/releases/latest)，展开 **Assets** 下载 `HiPDA-NG-Plus-v*.apk`（Android 7.0+）。包名为 `net.jejer.hipda.ngnext`，可与 hipda-next、HiPDA·NG 并存安装。
2. 登录论坛后，可在「设置 › 关于 › 检查更新」升级。支持转后台下载和断线续传，校验 SHA-256 与签名后提示安装。若下载停滞，可直达反馈帖 1 楼取附件。
3. 「设置 › 帮助」支持离线阅读、选字和复制全文。想查图标和手势，打开「设置 › 关于 › 操作图解」。遇到问题可在「设置 › 关于 › 问题反馈」公开回复论坛反馈帖，或点「查看原帖」浏览已有讨论（请勿填写隐私信息）。

更多截图、权限说明与常见问题见 [使用指南](docs/README.md)。

## 致谢

感谢提供建议、测试和支持的坛友。在「设置 › 关于」里可以查看「致谢」。如愿公开署名，可在赞赏时自愿备注论坛 ID，供后续正式版列名。

本项目基于 [hipda-next](https://github.com/mailwmj/hipda-next) 的 Kotlin 与 Jetpack Compose 实现，沿用其自适应分栏和毛玻璃界面。感谢 [HiPDA·NG](https://github.com/GreenSkinMonster/hipda) 和原作者 jejer 的 HiPDA 简洁版留下的经典设计，也感谢 [LinDo](https://github.com/lucaslus/LinDo) 与 [kudo-android](https://github.com/woliubang256/kudo-android) 带来的交互灵感。

感谢 [Backdrop](https://github.com/Kyant0/AndroidLiquidGlass)、[Shapes](https://github.com/Kyant0/Shapes)、[OkHttp](https://github.com/square/okhttp)、[Jsoup](https://jsoup.org/)、[Coil](https://github.com/coil-kt/coil) 和 [Android Jetpack](https://developer.android.com/jetpack) 等开源项目。详见 [第三方许可](docs/license.txt)。
