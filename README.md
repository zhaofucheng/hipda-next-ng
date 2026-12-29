<div align="center">

<img src="hipda/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="84" height="84" alt="HiPDA NG+ 图标">

<h1>HiPDA NG+</h1>

<p><strong>专注 HiPDA，灵动好用。</strong></p>
<p>为 HiPDA（4D4Y）坛友打造的开源非官方 Android 客户端，保留熟悉的 NG 经典质感。<br>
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
  &nbsp; · &nbsp; <a href="hipda/src/main/assets/usage-help.txt">文字版指南</a>
  &nbsp; · &nbsp; <a href="hipda/src/main/assets/release-notes.txt">更新记录</a>
</p>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/hero-wide-3pane-dark.png">
  <img width="90%" src="docs/screenshots/hero-wide-3pane-light.png" alt="宽屏三栏并排显示侧边栏、帖子列表和正文">
</picture>

</div>

## 核心特性一览

| 场景 | 你能直接用上的功能 |
| --- | --- |
| **逛版追新** | 小蓝点新帖提示、闪电预加载标记、`+N` 新增回复、长按速览首楼、可折叠置顶帖、标签行/侧边栏双导航 |
| **稍后待读** | 最多 6 条待读（默认跟随主题色紧凑圆标），直接拖到屏幕任意位置，列表点 `↑` 调排位，打开自动预刷新并显示 `+N`；读到末页智能提示移出 |
| **长帖阅读** | 断点续读、只看楼主、引用预览原楼、全帖逐页搜索、截断标题点看全文/长按回顶、单次返回退帖；三档「滑动翻屏」（墨水屏默认开启） |
| **发帖与备注** | 完整编辑与快速回复均支持 `Tt` 常用格式（加粗、字号、颜色、引用、链接）实时预览；独立「用户与过滤」管理备注与黑名单，黑名单默认明显标注且楼层默认展开 |
| **自由悬浮** | 「Aa › 悬浮按钮」一键开关悬浮刷新/翻屏并统一调节透明度和大小；所有悬浮按钮均支持拖动停放到屏幕任意位置 |
| **布局与护眼** | 独立「设置 › 页面布局」实时预览、点选即生效（竖屏手机选三栏自动横屏体验）；NG 经典、OLED 纯黑、墨水屏模式 |
| **图片与网络** | 自动高清/仅缩略图/点击加载、断线续传；默认「跟随系统」，内置节点一键测速对比、低频温和提示与连续异常建议 |

## 逛版块，先看清再决定

- **长按速览首楼**：不离开列表就能读首楼、放大看图、点头像看资料、发私信或加入/移出待读。看完大图或个人资料按返回，速览仍停在原处。
- **一眼看出新帖和新回复**：刷新后小圆点标出新未读帖，读过标题自动变淡，回复数旁 `+3` 表示比上次多 3 条回复，闪电表示已预加载首页，点顶栏摘要按钮即可展开已有首楼摘要。
- **稍后待读随时接续**：顶栏书签未加入时收进待读并退出，已在待读时再次点击直接移出并留在当前页。悬浮圆标默认跟随主题色（浮窗齿轮内可换 7 种配色与开启「重新进入后自动移出」），直接拖到任意位置不遮正文。

## 追长帖，读得连贯也找得准

再次打开帖子自动续读上次楼层。点页码旁箭头翻页，长按直达顶楼或最新回复。开启预加载后，多页帖会自动预读下一页和末页。无论翻过多少页，正文按一次返回即可退出帖子。

- **顺着引用看原文**：点「查看原楼」或信息图标预览原文，点「楼主」只看楼主，再点恢复原阅读位置。
- **全帖逐页搜索**：在「更多 › 帖内搜索」搜索正文或作者，先显示已加载结果再逐页查询，点结果精准定位楼层；长标题点按查看/复制全文，长按顶栏标题回顶。
- **舒适看图与原地播放**：默认「自动高清」先出缩略图、停滚再载高清图，离开帖子自动暂停下载并支持断线续传；支持哔哩哔哩（含短链、分集与起播时间）和 YouTube 等视频卡片原地播放及原链接复制。

## 发帖回复所见即所得，备注不占地

- **完整编辑与快速回复共享 `Tt` 格式面板**：选中文字加粗、斜体、下划线、删除线、调色、调字号、插引用/代码/回复可见或链接弹窗时，编辑框实时渲染效果，并可随时点「预览」核对。
- **发送更安心**：回复前可核对目标作者和楼层；遇到超时或「发送结果未确认」时保留草稿，可先核对末页避免重复发帖。
- **本机共享用户备注**：帖内以小标签单行显示备注名，点击弹出「原 ID · 资料 · 编辑」轻量浮层；管理页展示头像、支持 JSON 导入导出，点击查看资料返回后保持原位置。黑名单按论坛账号自动同步。

## 手机单手操作，折叠屏与平板各得其所

- **独立「设置 › 页面布局」**：识别当前设备形态（竖屏手机 / 横屏矮屏 / 物理铰链半折 / 折叠屏内屏 / 宽屏平板），实时线框预览，点选布局即刻生效，竖屏手机选「三栏」自动横屏体验。
- **自由停靠与统一通透感**：悬浮刷新、悬浮翻屏（长按拖动）与稍后待读（直接拖动）均可停放在屏幕任意安全位置。打开「Aa › 悬浮按钮」即可开关悬浮刷新/翻屏并统一调节 80%–120% 大小与 0%–80% 背景透明度，按下自动变清晰。
- **配色、字体与墨水屏**：内置 NG 经典白底亮蓝、暖纸、淡绿、深灰、暗黑与 OLED 纯黑；阅读字体支持在线下载或导入本地 TTF/OTF/TTC；侧边栏快捷开关一键进入墨水屏模式，滚动时固定顶栏与工具栏减少残影。

## 论坛连接慢时，先测再选

侧边栏「版块」旁的毫秒数来自最近两分钟内真实打开列表与正文的响应中位数（≤ 500ms 良好）。点读数或进入「设置 › 网络与 DNS（DoH）」，可单独测速或全部对比默认策略、内置节点与自定义节点；点名称才会启用，外链图片、字体下载与应用更新不受影响。

## v1.9 正式版亮点

> **首次升级提示**：v1.9 首次启动会自动将应用设置恢复为推荐默认值以清理旧版本混乱配置（账号登录信息、用户备注、稍后待读、浏览记录、草稿与本地字体完整保留）。

- **网络体验重构**：默认连接方式改为「跟随系统」，改善失败切换与重试节奏，避免短时波动误报故障；访问变慢或连续异常时低频温和提醒，给出可一键切换的建议；自动重登连续失败时暂停退避。
- **手指滑动整屏翻页与墨水屏打磨**：「阅读与交互 › 滑动翻屏」支持关闭 / 仅墨水屏（默认）/ 始终开启，竖滑抬手整屏翻页并支持顶部下拉刷新；全面补齐墨水屏弹窗、编辑器、账户管理与提示条的线框和高对比度样式。
- **稍后待读升级**：最多 6 条稍后待读悬浮圆标（自由拖动、`↑` 调排位、自动预刷新 `+N`、7 色与自动移出设置）；未开启自动移出时，读到最新末页底部轻卡片提示是否移出。
- **精简编辑器与实时预览**：完整编辑与快速回复只保留最常用的加粗、字号、颜色、引用与链接，输入即看样式效果，预览直接呈现排版画面。
- **用户备注与黑名单**：「设置 › 用户与过滤」独立分组；黑名单默认改为「明显标注」且楼层默认展开；帖子列表被拉黑用户也能显示备注，黑名单管理页点用户可查看资料并返回原位。
- **帖子顶栏菜单升级**：点击右上角「…」查看全部操作与统一图标，点右侧图钉即可固定或移出顶栏（最多 3 个）。
- **页面布局与细节**：「设置 › 页面布局」点选即生效（竖屏选三栏自动横屏体验）；悬浮按钮支持停放屏幕任意位置并在「Aa › 悬浮按钮」补齐开关与透明度预览；「操作图解」和「发布页」默认走应用内网页。

## 安装、更新与反馈

1. 前往 [最新正式版](https://github.com/zhaofucheng/hipda-next-ng/releases/latest)，展开 **Assets** 下载 `HiPDA-NG-Plus-v*.apk`（Android 7.0+）。包名为 `net.jejer.hipda.ngnext`，可与 hipda-next、HiPDA·NG 并存安装。
2. 已安装用户可在「设置 › 关于 › 检查更新」升级（自动校验 SHA-256 与签名，支持断线续传；失败可直达反馈帖查看附件）。
3. 初次上手推荐在「设置 › 关于 › 操作图解」或直接打开 [四张操作图解](docs/guides/README.md) 快速了解。遇到问题可在「设置 › 关于 › 问题反馈」公开回复论坛反馈帖，或点「查看原帖」浏览已有讨论（请勿填写隐私信息）。

更多截图、权限说明与常见问题见 [使用指南](docs/README.md)。

## 致谢

本项目基于 [hipda-next](https://github.com/mailwmj/hipda-next) 的 Kotlin 与 Jetpack Compose 实现，沿用其自适应分栏和毛玻璃界面。感谢 [HiPDA·NG](https://github.com/GreenSkinMonster/hipda) 和原作者 jejer 的 HiPDA 简洁版留下的经典设计，也感谢 [LinDo](https://github.com/lucaslus/LinDo) 与 [kudo-android](https://github.com/woliubang256/kudo-android) 带来的交互灵感。

感谢 [Backdrop](https://github.com/Kyant0/AndroidLiquidGlass)、[Shapes](https://github.com/Kyant0/Shapes)、[OkHttp](https://github.com/square/okhttp)、[Jsoup](https://jsoup.org/)、[Coil](https://github.com/coil-kt/coil) 和 [Android Jetpack](https://developer.android.com/jetpack) 等开源项目。详见 [第三方许可](hipda/src/main/assets/license.txt)。
