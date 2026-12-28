<div align="center">

<img src="hipda/src/main/res/mipmap-xxxhdpi/ic_launcher.png" width="84" height="84" alt="HiPDA NG+ 图标">

<h1>HiPDA NG+</h1>

<p><strong>为 HiPDA（4D4Y）坛友打造的非官方 Android 客户端</strong></p>
<p>保留 NG 经典界面，支持首楼速览、长帖续读和图片断点续传。<br>
手机上单手翻页，宽屏上并排看列表和正文。</p>

<p>
  <a href="https://github.com/zhaofucheng/hipda-next-ng/releases/latest"><img src="https://img.shields.io/github/v/release/zhaofucheng/hipda-next-ng?style=flat-square&logo=github&label=APK" alt="最新正式版"></a>
  <img src="https://img.shields.io/badge/Android-7.0%2B-26835b?style=flat-square&logo=android&logoColor=white" alt="Android 7.0 及以上">
</p>

<p>
  <a href="https://github.com/zhaofucheng/hipda-next-ng/releases/latest"><strong>下载最新版 APK</strong></a>
  &nbsp; · &nbsp; <a href="docs/README.md">安装与界面预览</a>
  &nbsp; · &nbsp; <a href="hipda/src/main/assets/usage-help.txt">操作指南</a>
  &nbsp; · &nbsp; <a href="hipda/src/main/assets/release-notes.txt">更新记录</a>
</p>

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/hero-wide-3pane-dark.png">
  <img width="90%" src="docs/screenshots/hero-wide-3pane-light.png" alt="宽屏三栏并排显示侧边栏、帖子列表和正文">
</picture>

</div>

## 逛版块

- **首楼速览**　长按帖子就能在列表里读首楼，点头像或昵称可查看楼主资料。经常追更的话，可以把长按改成「直达末页」。
- **提前读帖**　开启预加载后，停下滚动时会预读屏幕内的帖子。闪电标记表示已经预加载，点顶栏的摘要按钮就能展开已有摘要。
- **按习惯浏览**　默认从侧边栏切换版块，也可以改用顶部标签，左右滑动切换。列表默认显示最后回复时间，可改看发帖时间，排序保持不变。
- **整理列表**　点「置顶帖」就能收起这一版块的置顶内容。当天的日期可以显示为「今天」。切换版块时先展示缓存，关闭自动回顶刷新后，切回来还能接着看。

## 追长帖

- **连续阅读**　再次打开长帖，可以从上次读到的楼层接着看。开启预加载后，进帖会预读下一页和末页。
- **翻页与返回**　滑动即可跨页，点页码可跳页，长按下箭头直达最新回复。无论翻了多少页，在正文按一次返回就能退出当前帖子。
- **跟上讨论**　可以只看楼主或某位坛友，点引用里的「查看原楼」可前往原文。回复时能核对楼层和作者，发送成功后可定位到自己的回复。
- **找回好帖**　把常看的帖子固定到侧边栏，或按标题、作者、版块搜索浏览历史。值得留存的帖子可以导出为 PDF 或 Markdown。

## 看多图帖

可选「自动高清」「仅缩略图」和「点击加载」。自动高清会先显示可用的缩略图，停下滚动再加载高清图。再次打开帖子时，已缓存的高清图可以直接显示。

滑过一张还没加载完的图，下载会继续。退出帖子时，未完成的下载会停止。如果服务器支持断点续传，短时间内重进帖子可以接着下载。点开大图可查看加载进度和已知的原图大小。

## 按屏幕和阅读习惯调整界面

宽屏下，版块、帖子列表和正文可以并排显示。拖动分隔线就能给正文多留一点空间，也能切到全屏专心阅读。折叠屏半开时，双栏布局会避开分隔屏幕的铰链。

- **NG 经典外观**　白底亮蓝，作者在上、标题顶格。夜间可选深色或 OLED 纯黑。阅读字体可以在线下载或从本地导入，字号与行距可单独调整。
- **墨水屏模式**　在侧边栏一键开启高对比度显示，滚动时固定顶栏、底部导航和帖内工具栏，减少滚动时的闪动。
- **触感与动画**　可以只为常用操作保留触感，例如打开帖子或切换版块。界面动画可单独关闭。

## 论坛连接

如果论坛时快时慢，可以在「设置 › 网络与 DNS（DoH）」中对比默认策略与六个内置服务，也能添加、导入或导出自定义服务。测速后由你选择是否启用。自选解析仅用于论坛及指定的站内图片，外链图片和字体下载不受影响。

## 搜索、发帖和消息

在「标题」和「全文」之间切换，全文搜索可直达匹配的楼层并高亮关键词。已有帖子链接或编号时，粘贴到搜索框，点下方的直达入口即可打开。发帖和回复支持插图、表情与草稿，多账号可快捷切换，短消息和提醒可集中查看。

遇到问题，可以从「设置 › 关于 › 问题反馈」直接回复，也可以点「查看原帖」先读已有讨论。回复是公开的，请勿填写隐私信息。

## 安装与更新

在 [最新正式版](https://github.com/zhaofucheng/hipda-next-ng/releases/latest) 的 **Assets** 中下载以 `.apk` 结尾的文件。需要 Android 7.0 或更高版本和已有的论坛账号。独立包名 `net.jejer.hipda.ngnext`，可与 hipda-next、HiPDA·NG 共存。

已安装的用户可在「设置 › 关于 › 检查更新」升级。更多说明见 [安装、权限与常见问题](docs/README.md)。

## 致谢

本项目基于 [hipda-next](https://github.com/mailwmj/hipda-next) 的 Kotlin 与 Jetpack Compose 实现，沿用其自适应分栏和毛玻璃界面。感谢 [HiPDA·NG](https://github.com/GreenSkinMonster/hipda) 和原作者 jejer 的 HiPDA 简洁版留下的经典设计，也感谢 [LinDo](https://github.com/lucaslus/LinDo) 与 [kudo-android](https://github.com/woliubang256/kudo-android) 带来的交互灵感。

感谢 [Backdrop](https://github.com/Kyant0/AndroidLiquidGlass)、[Shapes](https://github.com/Kyant0/Shapes)、[OkHttp](https://github.com/square/okhttp)、[Jsoup](https://jsoup.org/)、[Coil](https://github.com/coil-kt/coil)、[Telephoto](https://github.com/saket/telephoto) 和 [Android Jetpack](https://developer.android.com/jetpack) 等开源项目。详见 [第三方许可](hipda/src/main/assets/license.txt)。
