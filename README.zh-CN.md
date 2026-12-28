# Memos Android

[English](README.md) | **简体中文**

为自托管 [Memos](https://github.com/usememos/memos) 打造的轻量 Android 客户端：保留 Memos 网页版的完整功能，并补上图片/视频缓存、原生文件上传、录音、定位、下载、系统主题联动和手势交互。

[下载最新版本](https://github.com/Flashkong/MemosAPP/releases/latest) · [问题反馈](https://github.com/Flashkong/MemosAPP/issues) · [GPL-3.0 许可证](LICENSE)

> 本项目是第三方开源客户端，与 Memos 官方没有隶属关系。

## 为什么用它

- **不内置任何服务器地址**：首次启动由你自己填写 Memos 地址，不保存账号、密码或令牌，登录完全在网页内完成。
- **手机上更顺手**：针对 WebView 做了原生增强，支持多选文件上传、Android Motion Photo / Apple Live Photo 配对、语音录制、定位回填、附件下载和错误页重试。
- **媒体缓存更省流量**：
  - 缩略图、原图和头像写入 App 独立磁盘缓存，翻信息流、打开原图和重启 App 后优先读本地缓存，缓存上限 **512MB**、**30 天过期**。
  - 视频/音频按实际下载的 `Range` 分片缓存：只是划过视频卡片、生成封面时只缓存小段，不会拉完整段视频；完整播放后保留播放所需分片，后续打开直接命中缓存。
- **设置和缓存随手管理**：右上角设置齿轮、流畅的底部弹层，可一键清除缓存、重新加载或切换服务器。
- **贴近原生体验**：状态栏/导航栏随 Memos Light / Dark / Paper 主题自动同色，支持顶部左侧区域右滑打开 Memos 原生侧边栏。

## 下载安装

前往 **[GitHub Releases](https://github.com/Flashkong/MemosAPP/releases/latest)** 下载最新 APK。

- 系统要求：**Android 8.0（API 26）及以上**。
- 当前 APK 为通用包，同时支持 `arm64-v8a` 和 `armeabi-v7a`（项目使用 Java + WebView，不含 native 库，无需单独下载 ABI 版本）。
- 安装新版本时直接覆盖安装即可保留登录状态和已有数据（请确保 APK 来源和签名一致）。
- 首次启动若系统提示“未知来源应用”，请在系统设置中允许安装未知应用。

## 快速开始

1. 安装并打开 **Memos Android**。
2. 在引导页输入你的 Memos 服务器地址，例如 `https://memos.example.com` 或 `http://192.168.1.10:5230`，点击“连接”。
3. 在加载出的 Memos 登录页输入账号并登录。
4. 之后就可以像使用 Memos 网页版一样写 Memo、上传附件、添加位置或录制语音。

> 服务器地址只保存在本机；你可以随时通过设置切换服务器，切换后需要重新登录。

## 使用指南

| 想做什么 | 操作方式 |
| --- | --- |
| 打开设置 | 点击页面右上角的设置齿轮；或长按 Memos 页面顶部标题栏区域 |
| 切换服务器 | 打开设置 → 输入新地址 → “保存并切换”；也可在桌面长按应用图标选择“切换服务器” |
| 重新加载页面 | 打开设置 → “重新加载” |
| 清除缓存 | 打开设置 → “清除缓存”。会清理图片缓存、视频/音频分片缓存和 WebView 缓存，**不会退出登录** |
| 退出登录 | 打开设置 → “退出登录”，确认后会清除网页登录状态与本地网页数据 |
| 打开左侧边栏 | 从屏幕**顶部左侧区域**（左边缘 32dp 内、顶部 200dp 内）向右滑动，其余左缘区域保留系统返回手势 |
| 返回上一页 | 使用系统返回手势或返回键；左缘中部左滑不会误触侧边栏 |
| 上传图片/视频/文件 | 在 Memos 编辑器点击附件按钮，通过系统文件选择器多选上传；Live Photo 可同时选择同名前缀的图片和视频 |
| 添加位置 | 在 Memos 中选择位置，按提示授予定位权限后自动回填坐标与地址 |
| 录制语音 | 在 Memos 中点击录音，按提示授予麦克风权限 |
| 下载附件 | 在网页中点击附件下载，文件保存到系统“下载”目录 |

## 功能说明

### 原生增强

- 多选文件上传，支持任意文件、图片、视频；原始文件字节直接上传，不压缩、不转码。
- 支持 Android Motion Photo（内嵌视频的 JPEG）与 Apple Live Photo 配对（图片 + 视频同名多选）。
- 定位通过系统定位服务获取坐标，支持自动回填经纬度与地址。
- 麦克风录音适配，带运行时权限提示。
- 附件下载交给系统下载管理器，兼容 Android 10+ 分区存储。
- 加载失败时显示原生错误页，可一键“重试”或“切换”服务器地址。

### 媒体缓存

- 缓存目录独立于 WebView 自带的小容量缓存，位于 App 私有存储中，按服务器、URL 和登录 Cookies 隔离。
- 图片（缩略图、原图、头像）完整缓存；视频/音频只缓存实际下载到的字节区间，支持中断后继续补齐。
- 总缓存上限 **512MB**，条目 **30 天**过期，自动按最近使用情况清理。
- 在设置中点击“清除缓存”可以随时释放空间；笔记内容、登录状态不会受影响。

### 外观与交互

- 自动跟随 Memos 的 Light / Dark / Paper 主题，同步状态栏和导航栏颜色与图标明暗。
- 打开设置时底部弹层从下向上滑入。
- 打开侧边栏、对话框或媒体预览时，设置齿轮自动隐藏，避免遮挡页面控件。
- 支持桌面长按快捷方式直接进入“切换服务器”。

## 权限说明

| 权限 | 使用场景 |
| --- | --- |
| 网络访问 / 网络状态 | 连接你的 Memos 服务器 |
| 精确/粗略位置 | 仅在你在 Memos 中添加位置时申请 |
| 麦克风 | 仅在你在 Memos 中录音时申请 |
| 修改音频设置 | 配合 WebView 录音使用 |
| 存储（仅 Android 9 及以下） | 保存下载到公共“下载”目录的文件；Android 10+ 使用系统下载管理器，无需额外存储权限 |

## 常见问题

**无法连接服务器？**

确认地址包含 `http://` 或 `https://` 及正确端口，手机和服务器网络互通；可以先用手机浏览器尝试打开同一地址。若使用 HTTPS，请确保证书有效；自托管 HTTP 服务同样可以使用。

**更换服务器后会怎样？**

切换服务器会清理旧站点的 Cookie、网页存储和缓存，避免会话串站；登录新服务器后即可正常使用。

**清除缓存会退出登录吗？**

不会。设置里的“清除缓存”只清理图片/视频缓存和 WebView 缓存；只有“退出登录”才会清除登录状态与本地网页数据。

**为什么视频缓存有时只有几 MB，有时接近整段？**

只是滑到视频位置或生成封面时，客户端只读取并缓存封面所需的小段；当你完整播放视频后，播放过程中读取的分片会被保存下来，后续再次打开直接使用本地缓存。

**为什么只提供一个 APK？**

项目是纯 Java + WebView 应用，不包含按 CPU 架构编译的 native 库，因此同一个 APK 可以在 `arm64-v8a` 和 `armeabi-v7a` 设备上运行，不需要拆分 armv7 / armv8 安装包。

**这是 Memos 官方客户端吗？**

不是。这是第三方开源客户端，只提供 Android 壳与原生增强，不修改你的 Memos 服务端。

## 从源码构建

环境要求：

- JDK 17
- Android SDK（`compileSdk 35`）
- 仓库自带 Gradle Wrapper（Gradle 8.11.1）

```bash
# 运行单元测试
./gradlew testDebugUnitTest

# 构建 Debug APK
./gradlew assembleDebug

# 构建 Release APK
./gradlew assembleRelease
```

产物位置统一在 `target/` 下：

- Debug：`target/app/outputs/apk/debug/Memos-debug.apk`
- Release：`target/app/outputs/apk/release/Memos-release.apk`

本地没有配置 release keystore 时，Release 构建会回退使用 debug key，仅适合本地自测。正式发布由 GitHub Actions 自动完成：推送 `v*` 标签（例如 `v0.1.0`）或在 Actions 页面手动运行 **Android Release** 工作流，工作流会运行单元测试、使用仓库 Secrets 中的 release keystore 签名构建，并把通用 APK 与 `SHA256SUMS.txt` 上传到 GitHub Release。发布说明默认按“先英文、后中文”自动生成并按提交类型分类；也可以在 `.github/release-notes/<tag>.md` 放置人工整理的双语版本说明覆盖自动内容，校验信息会自动附加在末尾。

如需在本地使用正式 release key，可设置以下环境变量：

- `MEMOS_RELEASE_STORE_FILE`：keystore 文件路径
- `MEMOS_RELEASE_STORE_PASSWORD`
- `MEMOS_RELEASE_KEY_ALIAS`
- `MEMOS_RELEASE_KEY_PASSWORD`

## 隐私

- 不内置服务器地址，不上传或保存你的 Memos 账号、密码与令牌。
- 仅在本机保存服务器地址和代理端口；网页登录 Cookies 由 WebView 保存在 App 私有目录。
- 已关闭 Android 自动备份（`allowBackup=false`）。
- 不集成统计、广告或第三方追踪 SDK。

## 许可证

本项目基于 [GNU General Public License v3.0](LICENSE) 开源。