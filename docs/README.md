# HiPDA NG+ 使用指南

[返回项目主页](../README.md) · [下载正式版](https://github.com/zhaofucheng/hipda-next-ng/releases/latest) · [常用操作](../hipda/src/main/assets/usage-help.txt) · [更新记录](../hipda/src/main/assets/release-notes.txt)

## 安装和更新

1. 用 Android 7.0 或更高版本的设备打开 [最新正式版](https://github.com/zhaofucheng/hipda-next-ng/releases/latest)，展开 **Assets**，下载 `HiPDA-NG-Plus-v*.apk`。其中 `update.json` 供客户端检查更新使用，源码压缩包也无需下载。
2. 打开 APK，按系统提示确认安装。首次从浏览器或文件管理器安装时，系统可能要求允许该来源安装应用。
3. 使用已有的 HiPDA 账号登录。NG+ 的应用包名为 `net.jejer.hipda.ngnext`，与 hipda-next 和 HiPDA·NG 各自保存数据。

以后可以在「设置 › 关于 › 检查更新」升级。应用会校验下载文件的 SHA-256 和签名，安装仍需系统确认。遇到签名不一致时，请先确认已装版本的来源，避免卸载导致本地数据丢失。

## 界面预览

以下截图使用示例帖子。配色、导航方式和可见区域会随主题、设置和窗口大小变化。

### 手机

<table>
  <tr>
    <td align="center" width="33%">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="screenshots/phone-forum-dark.png">
        <img src="screenshots/phone-forum-light.png" alt="论坛帖子列表">
      </picture>
      <br><sub>浏览版块</sub>
    </td>
    <td align="center" width="33%">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="screenshots/phone-thread-dark.png">
        <img src="screenshots/phone-thread-light.png" alt="包含图片和引用的帖子正文">
      </picture>
      <br><sub>看图与读帖</sub>
    </td>
    <td align="center" width="33%">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="screenshots/phone-appearance-oled.png">
        <img src="screenshots/phone-appearance-light.png" alt="外观设置界面">
      </picture>
      <br><sub>调整阅读外观</sub>
    </td>
  </tr>
</table>

手机默认使用侧边栏。想左右滑动切换版块，在侧边栏点「侧边栏」快捷开关，阅读提示后点「已知悉」。如需切回，打开「我的 › 设置 › 阅读与交互 › 版块切换」，选择「侧边栏」。

### 平板和折叠屏

<table>
  <tr>
    <td align="center" width="50%">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="screenshots/foldable-compact-3pane-dark.png">
        <img src="screenshots/foldable-compact-3pane-light.png" alt="紧凑三栏中的图标、列表与正文">
      </picture>
      <br><sub>展开后并排看列表和正文</sub>
    </td>
    <td align="center" width="50%">
      <picture>
        <source media="(prefers-color-scheme: dark)" srcset="screenshots/foldable-quick-reply-dark.png">
        <img src="screenshots/foldable-quick-reply-light.png" alt="正文底部的快速回复面板">
      </picture>
      <br><sub>在右栏回复，保留左侧列表</sub>
    </td>
  </tr>
</table>

<table>
  <tr>
    <td align="center" width="50%">
      <img src="screenshots/foldable-hinge-2pane-light.png" alt="折叠屏沿铰链分成两栏">
      <br><sub>半折时沿铰链分栏</sub>
    </td>
    <td align="center" width="50%">
      <img src="screenshots/foldable-drawer-overlay-light.png" alt="窄侧栏展开完整菜单">
      <br><sub>展开侧栏查看完整菜单</sub>
    </td>
  </tr>
</table>

<details>
<summary>查看早期版本的分栏与动效演示</summary>

[![分栏布局演示](media/hipda-next-demo.webp)](media/hipda-next-demo.mp4)

[打开 MP4 演示](media/hipda-next-demo.mp4) · 演示用于说明窗口变化，当前版本的菜单和按钮位置有所调整。

</details>

## 常见问题

### 翻一屏、翻一页、直达末页有什么区别？

| 想去哪里 | 在正文里怎么做 |
| --- | --- |
| 上一屏或下一屏 | 用悬浮翻页键，或开启音量键翻页 |
| 上一页或下一页 | 点页码两侧的上、下箭头 |
| 顶楼或最新回复 | 长按上、下箭头，或点带横线的箭头 |
| 指定页 | 多页帖点中间的页码，拖动滑块或输入页码，再点「跳转」 |
| 退出当前帖子 | 回到正文后按一次返回，翻过的页数不影响返回次数 |

单页帖显示「1」。读到末页时，点底部提示可检查新回复，检查时保留当前阅读位置。

### 为什么有的帖子只有日期？

版块列表和「今日新帖」默认显示最后回复时间。在「设置 › 外观 › 列表时间」改选「发帖时间」后，如果论坛列表只提供日期，就要等预加载或打开帖子首页，才能从首楼补全时分。

### 想减少看图时的流量消耗，怎么选？

打开「设置 › 图片与存储 › 帖内图片加载」，按需要选择加载方式。

| 选项 | 打开帖子时 |
| --- | --- |
| 自动高清 | 先显示可用的缩略图，停止滚动后加载高清图。有高清缓存时直接显示 |
| 仅缩略图 | 自动加载缩略图，点开大图看原图。没有缩略图时点按加载 |
| 点击加载 | 已缓存的图片直接显示，其余图片点按后加载，列表暂停预加载 |

打开「帖子预加载」后，列表停止滚动时最多预读屏幕内 8 个帖子的首页，非计费网络下还会预取少量缩略图。即使选择「点击加载」，进入多页帖后仍可预读下一页和末页的正文。计费网络下开启系统省流模式也会暂停列表预加载，图片需点按加载。

看到「缩略图 · 重试」时，点它可重试高清图。下载中途离开帖子后，能否接着下载取决于服务器是否支持续传，以及本地是否还保留未完成的数据。

### 在不同网络下访问不稳定怎么办？

在「设置 › 网络与 DNS（DoH） › 连接与服务器 › 连接方式」中可切换「仅 IPv4」「智能」或「跟随系统」。新安装默认选「仅 IPv4」，有 IPv4 地址时只用 IPv4，否则仍可用 IPv6。使用 VPN 或代理时，连接方式跟随系统。

如果论坛经常连不上，点「提供商」选择 Cloudflare、Google、Alibaba 或「自定义」。选「自定义」后点「自定义 URL」即可添加、编辑或删除地址。点「论坛连接测速」可分别对比主站和站内图片的连接，查看成功次数和三次解析及建连的中位耗时。测速会向服务商查询目标域名，不会发送登录信息或下载正文。主站连续 3 次测试成功后可手动启用，也可随时恢复默认。默认论坛仅覆盖 `www.4d4y.com` 和 `img02.4d4y.com`。外链图片和在线字体使用系统解析。更改论坛地址后需重新选择，范围仅限新论坛的 HTTPS 主机。

## 系统权限

| 权限 | 何时使用 |
| --- | --- |
| `INTERNET` | 访问论坛、加载图片和附件、提交帖子和回复、检查更新 |
| `ACCESS_NETWORK_STATE` | 判断当前网络及省流状态，调整预加载和图片加载方式 |
| `POST_NOTIFICATIONS` | Android 13 及以上，允许后可收到短消息和提醒通知 |
| `WRITE_EXTERNAL_STORAGE` | Android 9 及以下，保存图片和附件时使用 |
| `REQUEST_INSTALL_PACKAGES` | 应用内更新时请求系统安装已下载的 APK |
