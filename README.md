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
  &nbsp; · &nbsp; <a href="docs/README.md">安装与界面预览</a>
  &nbsp; · &nbsp; <a href="docs/usage-help.txt">文字版指南</a>
  &nbsp; · &nbsp; <a href="docs/release-notes.txt">更新记录</a>
</p>

</div>

## 从三个地方开始定制

<table>
  <tr>
    <th width="33%"><a href="docs/guides/README.md#外观与配色">调色盘 · 换配色</a></th>
    <th width="33%"><a href="docs/guides/README.md#阅读设置">Aa · 调排版</a></th>
    <th width="34%"><a href="docs/guides/README.md#侧边栏">侧栏 ＋ · 排入口</a></th>
  </tr>
  <tr>
    <td valign="top"><img src="docs/guides/195-palette.png" alt="调色盘中选择背景、主题色、侧栏透明度和新增回复字色"></td>
    <td valign="top"><img src="docs/guides/195-type.png" alt="Aa 中关闭同步标题，列表标题 17sp、正文 19sp，标题使用粗体"></td>
    <td valign="top"><img src="docs/guides/195-links.png" alt="把历史和收藏关注收进更多"><br><img src="docs/guides/195-shortcuts.png" alt="调整快捷开关，添加头像和置顶开关"></td>
  </tr>
  <tr>
    <td valign="top">喜欢清爽的列表？给新增回复换个字色，关掉数字底色，保留可点的箭头。</td>
    <td valign="top">标题想多放几个字，正文想看得大一点？关闭「同步标题」，分开调。</td>
    <td valign="top">常看收藏？点绿色加号把「收藏关注」放回常用，拖到第一行。</td>
  </tr>
</table>

**想单手看长帖？** 在 [Aa › 悬浮按钮](docs/guides/README.md#悬浮按钮) 里调大按钮、抬高回复键，把翻屏键拖到拇指旁。更喜欢用实体键，也可以开启音量键翻页。

## 1.9.5 有哪些新用法？

- **少刷到不想看的内容**　长按帖子速览，点右上角的眨眼星光，从版块、新帖和热帖隐藏这一条。主动搜索时仍能找到。误点可撤销，也可在「不感兴趣」里搜索和恢复。
- **顺着讨论读，一次回几楼**　点楼层下的回复数查看讨论。长按正文选「多选」，勾选几楼就能在同一条回复里分段写。[查看回复与草稿](docs/guides/README.md#回复与草稿)
- **快速找人、找帖、找楼层**　搜索里可指定作者，也可在「TA 的帖子」里搜标题。双击正文，在手指附近打开阅读进度。
- **直接进入消息列表**　短消息和提醒分别计数，点哪项就进入哪个列表。收起提示会保留未读。

升级时侧栏排列重置一次，已关注的版块保留。「历史」「收藏关注」「不感兴趣」默认在「常用 › 更多」。[查看完整更新记录](docs/release-notes.txt)

## 逛版块，先看清再决定

- **找新帖和热帖**　点顶栏时间或下拉箭头。新帖可选最近 1、4、8 或 24 小时，热帖可选近一天、近两天或近一周。
- **长按速览首楼**　长按标题或正文选字复制。点楼主头像或昵称查看资料、发私信。底栏可关注、收藏、加入待读或直达末楼。点图片放大，返回后仍停在速览。
- **识别列表标记**　点「有新内容」查看刷新后出现的未读主题，也可能是有新回复的旧帖。圆点标出这些主题，闪电表示帖子第一页已有缓存。标题变淡表示读过，回复数前的 `+3 ›` 表示又多了 3 条回复。
- **自定义顶栏**　点「更多」里的图钉，最多固定 5 个按钮。版块、新帖和热帖共用一组，帖内单独设置。窄屏放不下的按钮仍在「更多」里。
- **留到稍后读**　点帖内的书签，加入待读并退出帖子。待读默认保留 30 条，点齿轮可选 10、20、30 或 50 条。左右滑动移出单条。[看懂列表标记和待读](docs/guides/README.md#逛版块)

## 追长帖，读得连贯也找得准

点首楼下方的「最新」，保留首楼，回复从新到旧排列。向上看更新的回复，向下看更早的回复。退出帖子后恢复默认顺序。

- **翻屏与翻页**　悬浮单箭头翻一屏，页码旁双箭头翻一页。长按双箭头或点带横线的箭头可到顶部或底部。开启预加载后，默认顺序预读下一页和末页，倒序只预读更早的一页。
- **找人和找原文**　点「楼主」筛选楼主发言，点「查看原楼」回到引用出处。点「更多 › 帖内搜索」可按正文或作者查找，点结果定位楼层。点「更多 › 跳转楼层」或多页帖底部的页码，都能打开阅读进度面板。
- **标题与定位**　点帖内标题查看或复制完整标题，长按回顶。从 `+N ›` 进入后，分界线标出新增回复的起点，滚动后收起。
- **看图与视频**　自动高清模式下先显示缩略图，停下后加载高清图。论坛持续响应慢或多张图片卡住时，点图可单独加载高清。可原地播放哔哩哔哩和 YouTube 视频，什么值得买分享卡片支持尝试打开应用。

## 回复与用户备注

点回复箭头直接回复这一楼，点楼层号选「引用回复」可附上原文。写到一半还想引用其他楼层，点「引用 › 去帖子里选」可跨页挑选。完整编辑器的「更多 › 显示代码」可编辑正文 BBCode。`Tt` 支持加粗、字号、颜色、引用和链接。遇到「发送结果未确认」时会保留草稿，可先核对末页，避免重复发帖。

点帖内备注可查看原 ID 或修改备注。在「设置 › 用户与过滤」里可集中管理备注、导入导出 JSON，或查看黑名单。

## 手机单手读，展开大屏并排看

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/hero-wide-3pane-dark.png">
  <img width="100%" src="docs/screenshots/hero-wide-3pane-light.png" alt="大屏三栏布局示意，左侧选版块，中间看列表，右侧读正文">
</picture>

<sub>大屏布局示例来自早期版本，当前菜单见<a href="docs/guides/README.md#侧边栏">新版侧栏图解</a>。</sub>

- **自定义侧边栏**　展开侧边栏，点分组右侧的＋。可调整「常用」顺序，在「版块」增减新帖和热帖，或编辑快捷开关。点待读顶部齿轮左侧的按钮，可把待读放到侧边栏的版块下方。
- **页面布局**　在「设置 › 页面布局」里预览单栏、侧栏单栏和三栏。宽屏可收起侧栏只留图标，手机可选侧栏或标签行。
- **阅读排版**　Aa 支持本地字体、一键大字阅读和楼层分隔线。深色背景可选纯黑，墨水屏可切黑底或白底。
- **滑动翻屏**　默认关闭。开启后单指上下翻屏，双指一起滑动可连续滚动。墨水屏可在「设置 › 墨水屏」切换白底黑字或黑底白字，调节文字加粗和接读线。

## 看帖时断网怎么办？

留在原页即可。应用检测到网络恢复后，会尝试重新加载失败的内容一次。仍未加载成功时，点原处的「重试」。发帖、回复和私信不会因重连而再次发送。

点侧边栏「版块」旁的读数或打开「设置 › 网络」，可查看论坛响应和建议，直接选择连接方式。默认跟随系统。加密 DNS、节点测速和论坛地址在「DNS 和更多」中。[了解连接选项和测速范围](docs/README.md#在不同网络下访问不稳定怎么办)

## 安装、更新与反馈

1. 前往 [最新正式版](https://github.com/zhaofucheng/hipda-next-ng/releases/latest)，展开 **Assets** 下载 `HiPDA-NG-Plus-v*.apk`（Android 7.0+）。包名为 `net.jejer.hipda.ngnext`，可与 hipda-next、HiPDA·NG 并存安装。
2. 登录论坛后，可在「设置 › 关于 › 检查更新」升级。支持转后台下载和断线续传，校验 SHA-256 与签名后提示安装。若下载停滞，可直达反馈帖 1 楼取附件。
3. 「设置 › 帮助」支持离线阅读、选字和复制全文。想看截图，打开「设置 › 关于 › 操作图解」。遇到问题可在「设置 › 关于 › 问题反馈」公开回复论坛反馈帖，或点「查看原帖」浏览已有讨论（请勿填写隐私信息）。

更多截图、权限说明与常见问题见 [使用指南](docs/README.md)。

## 致谢

本项目基于 [hipda-next](https://github.com/mailwmj/hipda-next) 的 Kotlin 与 Jetpack Compose 实现，沿用其自适应分栏和毛玻璃界面。感谢 [HiPDA·NG](https://github.com/GreenSkinMonster/hipda) 和原作者 jejer 的 HiPDA 简洁版留下的经典设计，也感谢 [LinDo](https://github.com/lucaslus/LinDo) 与 [kudo-android](https://github.com/woliubang256/kudo-android) 带来的交互灵感。

感谢 [Backdrop](https://github.com/Kyant0/AndroidLiquidGlass)、[Shapes](https://github.com/Kyant0/Shapes)、[OkHttp](https://github.com/square/okhttp)、[Jsoup](https://jsoup.org/)、[Coil](https://github.com/coil-kt/coil) 和 [Android Jetpack](https://developer.android.com/jetpack) 等开源项目。详见 [第三方许可](docs/license.txt)。
