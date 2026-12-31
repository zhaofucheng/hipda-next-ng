<div align="center">

<img src="docs/icon.png" width="84" height="84" alt="HiPDA NG+ 图标">

<h1>HiPDA NG+</h1>

<p><strong>专注 HiPDA，灵动好用。</strong></p>
<p>为 HiPDA（4D4Y）坛友打造的非官方 Android 客户端，保留熟悉的 NG 经典质感。<br>
长按速览首楼、稍后待读随时接续、全帖逐页搜索、实时所见即所得发帖，并原生适配手机、折叠屏、平板与墨水屏。</p>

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

<p>下方为 v1.9.3 功能预览。正在使用 v1.9.2？<a href="https://github.com/zhaofucheng/hipda-next-ng/blob/1139390cffd57e5c72cac9fbe90f0d25d9781f18/docs/README.md">查看当前正式版指南</a></p>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/hero-wide-3pane-dark.png">
  <img width="90%" src="docs/screenshots/hero-wide-3pane-light.png" alt="宽屏三栏并排显示侧边栏、帖子列表和正文">
</picture>

</div>

## 常用功能

[看懂列表标记](docs/guides/README.md#逛版块)　·　[定位与翻页](docs/guides/README.md#读帖子)　·　[整理侧栏和待读](docs/guides/README.md#侧边栏)　·　[字号和墨水屏](docs/guides/README.md#阅读设置)

| 场景 | 你能直接用上的功能 |
| --- | --- |
| **逛版追新** | 从侧栏或标签行进入新帖、热帖，点顶栏时间切换范围。星形代表收藏，爱心代表关注 |
| **长帖阅读** | 点标题、头像或统计继续读，点 `+N ›` 直达新增回复。支持最新回复优先、只看楼主、引用预览和帖内搜索 |
| **消息提醒** | 点底部提示预览未读。点提醒链接重新请求帖子。论坛提醒数归零后，提醒角标同步清除，短消息单独计数 |
| **稍后待读** | 默认 30 条，可在齿轮里改为 10、20 或 50 条。从浮动球或侧边栏查看阅读进度和新增回复。左右滑动移出单条，点「管理」调整顺序 |
| **发帖回复** | 快速回复和完整编辑器共享 `Tt` 格式面板。编辑旧帖可核对图片和附件，删除原附件前会再次确认 |
| **阅读设置** | 在 Aa 中调字号、行距、分隔线和底部按钮高度。支持本地字体、深色主题、OLED 纯黑和墨水屏 |
| **图片与网络** | 自动高清、仅缩略图或点击加载。侧栏查看论坛响应时间，点读数可进入网络设置测速 |

## 逛版块，先看清再决定

- **找新帖和热帖**　点顶栏时间或下拉箭头。新帖可选最近 1、4、8 或 24 小时，热帖可选近一天、近两天或近一周。
- **长按速览首楼**　点楼主头像或昵称查看资料、发私信。底栏可关注、收藏、加入待读或直达末楼。点图片放大，返回后仍停在速览。
- **识别列表标记**　点「有新内容」查看刷新后出现的未读主题，也可能是有新回复的旧帖。圆点标出这些主题，闪电表示首页已预加载。标题变淡表示读过，回复数前的 `+3 ›` 表示又多了 3 条回复。
- **自定义顶栏**　点「更多」里的图钉，最多固定 5 个按钮。版块、新帖和热帖共用一组，帖内单独设置。窄屏放不下的按钮仍在「更多」里。
- **留到稍后读**　点帖内的书签，加入待读并退出帖子。顶栏看不到书签时，可在「更多」里找到「稍后待读」。已加入时再次点书签，只会移出待读。悬浮书签可拖到顺手的位置。

## 追长帖，读得连贯也找得准

点首楼下方的「最新」，保留首楼，回复从新到旧排列。向上看更新的回复，向下看更早的回复。退出帖子后恢复默认顺序。

- **翻屏与翻页**　悬浮单箭头翻一屏，页码旁双箭头翻一页。长按双箭头或点带横线的箭头可到顶部或底部。开启预加载后，默认顺序预读下一页和末页，倒序只预读更早的一页。
- **找人和找原文**　点「楼主」筛选楼主发言，点「查看原楼」回到引用出处。点「更多 › 帖内搜索」可按正文或作者查找，点结果定位楼层。点「更多 › 跳转楼层」或多页帖底部的页码，都能打开阅读进度面板。
- **标题与定位**　点帖内标题查看或复制完整标题，长按回顶。从 `+N ›` 进入后，分界线标出新增回复的起点，滚动后收起。
- **看图与视频**　自动高清模式下先显示缩略图，停下后加载高清图。论坛持续响应慢或多张图片卡住时，点图可单独加载高清。可原地播放哔哩哔哩和 YouTube 视频，什么值得买分享卡片支持尝试打开应用。

## 回复与用户备注

点回复箭头直接回复这一楼，点楼层号选「引用回复」可附上原文。`Tt` 支持加粗、字号、颜色、引用和链接。遇到「发送结果未确认」时会保留草稿，可先核对末页，避免重复发帖。

点帖内备注可查看原 ID 或修改备注。在「设置 › 用户与过滤」里可集中管理备注、导入导出 JSON，或查看黑名单。

## 手机单手操作，折叠屏与平板各得其所

- **自定义侧边栏**　展开侧边栏，点分组右侧的＋。可在「常用」和「我的」之间拖动入口，或增减快捷开关。点待读顶部齿轮左侧的按钮，可把待读放到侧边栏的版块下方。
- **页面布局**　在「设置 › 页面布局」里预览单栏、侧栏单栏和三栏。宽屏可收起侧栏只留图标，手机可选侧栏或标签行。
- **单手操作**　打开「Aa › 悬浮按钮」，调高底部间距可把翻页胶囊和回复按钮一起上移。悬浮刷新、翻屏和待读可直接拖动。
- **滑动翻屏**　默认关闭。开启后单指上下翻屏，双指一起滑动可连续滚动。墨水屏可在「设置 › 墨水屏」切换白底黑字或黑底白字，调节文字加粗和接读线。

## 论坛连接慢时，先测再选

侧边栏「版块」旁的毫秒数来自最近两分钟内真实打开列表与正文的响应中位数（≤ 500ms 良好）。点读数或进入「设置 › 网络与 DNS（DoH）」，可单独测速或全部对比默认策略、内置节点与自定义节点；点名称才会启用，外链图片、字体下载与应用更新不受影响。

## 安装、更新与反馈

1. 前往 [最新正式版](https://github.com/zhaofucheng/hipda-next-ng/releases/latest)，展开 **Assets** 下载 `HiPDA-NG-Plus-v*.apk`（Android 7.0+）。包名为 `net.jejer.hipda.ngnext`，可与 hipda-next、HiPDA·NG 并存安装。
2. 已安装用户可在「设置 › 关于 › 检查更新」升级（自动校验 SHA-256 与签名，支持断线续传；失败可直达反馈帖查看附件）。
3. 初次上手推荐在「设置 › 关于 › 操作图解」或直接打开 [四张操作图解](docs/guides/README.md) 快速了解。遇到问题可在「设置 › 关于 › 问题反馈」公开回复论坛反馈帖，或点「查看原帖」浏览已有讨论（请勿填写隐私信息）。

更多截图、权限说明与常见问题见 [使用指南](docs/README.md)。

## 致谢

本项目基于 [hipda-next](https://github.com/mailwmj/hipda-next) 的 Kotlin 与 Jetpack Compose 实现，沿用其自适应分栏和毛玻璃界面。感谢 [HiPDA·NG](https://github.com/GreenSkinMonster/hipda) 和原作者 jejer 的 HiPDA 简洁版留下的经典设计，也感谢 [LinDo](https://github.com/lucaslus/LinDo) 与 [kudo-android](https://github.com/woliubang256/kudo-android) 带来的交互灵感。

感谢 [Backdrop](https://github.com/Kyant0/AndroidLiquidGlass)、[Shapes](https://github.com/Kyant0/Shapes)、[OkHttp](https://github.com/square/okhttp)、[Jsoup](https://jsoup.org/)、[Coil](https://github.com/coil-kt/coil) 和 [Android Jetpack](https://developer.android.com/jetpack) 等开源项目。详见 [第三方许可](docs/license.txt)。
