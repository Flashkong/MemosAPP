# Memos Android

**English** | [简体中文](README.zh-CN.md)

A lightweight Android client for self-hosted [Memos](https://github.com/usememos/memos). It keeps the full functionality of the Memos web app and adds image/video caching, native file uploads, audio recording, location, downloads, system theme integration, and gesture support.

[Download latest release](https://github.com/Flashkong/MemosAPP/releases/latest) · [Report an issue](https://github.com/Flashkong/MemosAPP/issues) · [GPL-3.0 License](LICENSE)

> This is an independent open-source client and is not affiliated with the Memos project.

## Why Use It

- **No built-in server address**: On first launch you enter your own Memos server URL. The app does not store your account, password, or token; login is completed entirely in the web page.
- **Better on mobile**: Native enhancements for WebView include multi-file uploads, Android Motion Photo / Apple Live Photo pairing, audio recording, location autofill, attachment downloads, and an error page with retry.
- **Media caching that saves bandwidth**:
  - Thumbnails, original images, and avatars are stored in an app-specific disk cache. Scrolling the feed, opening original images, and restarting the app all read from the local cache first, with a **512MB** limit and **30-day** expiry.
  - Video and audio are cached by the actual downloaded `Range` segments: merely scrolling past a video card or generating a thumbnail caches only a small segment instead of the whole video; after full playback, the segments needed for playback are kept so future opens hit the cache directly.
- **Settings and cache at hand**: A settings gear in the top-right corner opens a smooth bottom sheet where you can clear the cache, reload the page, or switch servers.
- **Native-like experience**: The status bar and navigation bar automatically match the Memos Light / Dark / Paper theme, and swiping right in the top-left area opens the native Memos sidebar.

## Download & Installation

Download the latest APK from **[GitHub Releases](https://github.com/Flashkong/MemosAPP/releases/latest)**.

- Requirement: **Android 8.0 (API 26) or later**.
- The APK is a universal build that supports both `arm64-v8a` and `armeabi-v7a` (the app is Java + WebView with no native libraries, so no separate ABI builds are needed).
- Installing a newer version over an older one keeps your login state and existing data (make sure the APK comes from the same source and uses the same signing key).
- If Android warns about installing unknown apps on first launch, allow installation from unknown sources in system settings.

## Quick Start

1. Install and open **Memos Android**.
2. On the setup screen, enter your Memos server URL, for example `https://memos.example.com` or `http://192.168.1.10:5230`, then tap **Connect** (`连接`).
3. Sign in with your account on the Memos login page.
4. You can now write memos, upload attachments, add locations, or record audio just like in the Memos web app.

> The server URL is stored only on this device. You can switch servers at any time in Settings; you will need to sign in again after switching.

## Usage

| Task | How to do it |
| --- | --- |
| Open Settings | Tap the settings gear in the top-right corner of the page, or long-press the top title area of the Memos page |
| Switch server | Open Settings → enter the new URL → **Save & Switch** (`保存并切换`); you can also long-press the app icon on the home screen and choose **Switch Server** |
| Reload the page | Open Settings → **Reload** (`重新加载`) |
| Clear cache | Open Settings → **Clear Cache** (`清除缓存`). This clears the image cache, video/audio segment cache, and WebView cache **without signing you out** |
| Sign out | Open Settings → **Sign Out** (`退出登录`); after confirmation, the web login state and local web data are cleared |
| Open the left sidebar | Swipe right from the **top-left area** of the screen (within 32dp of the left edge and 200dp from the top); the rest of the left edge keeps the system back gesture |
| Go back | Use the system back gesture or back button; swiping left in the middle of the left edge does not trigger the sidebar by mistake |
| Upload images/videos/files | Tap the attachment button in the Memos editor and select multiple files in the system file picker; for Live Photos, select the image and video with the same name prefix together |
| Add location | Choose location in Memos, grant location permission when prompted, and the coordinates and address are filled in automatically |
| Record audio | Tap record in Memos and grant microphone permission when prompted |
| Download attachments | Tap download in the web page; the file is saved to the system **Downloads** folder |

## Features

### Native Enhancements

- Multi-file upload for any file, image, or video; original file bytes are uploaded directly without compression or transcoding.
- Supports Android Motion Photo (JPEG with embedded video) and Apple Live Photo pairing (select the image and video with the same name prefix).
- Location uses the system location service to obtain coordinates and automatically fills in latitude, longitude, and address.
- Microphone recording support with runtime permission prompts.
- Attachment downloads are handled by the system Download Manager and work with Android 10+ scoped storage.
- When loading fails, a native error page lets you retry or switch server addresses with one tap.

### Media Cache

- The cache directory is separate from WebView's small built-in cache, lives in app-private storage, and is isolated by server, URL, and login cookies.
- Images (thumbnails, originals, and avatars) are cached in full; video/audio caches only the byte ranges actually downloaded and can resume filling missing ranges later.
- Total cache limit is **512MB**, entries expire after **30 days**, and cleanup is based on recent usage.
- Tap **Clear Cache** in Settings to free space at any time; memos and login state are not affected.

### Appearance & Interaction

- Automatically follows the Memos Light / Dark / Paper theme, including status bar and navigation bar colors and icon brightness.
- The settings bottom sheet slides up from the bottom when opened.
- The settings gear hides automatically when the sidebar, a dialog, or a media preview is open, so it never covers page controls.
- Home screen long-press shortcut opens **Switch Server** directly.

## Permissions

| Permission | Why it is used |
| --- | --- |
| Internet / network state | Connecting to your Memos server |
| Precise / approximate location | Requested only when you add a location in Memos |
| Microphone | Requested only when you record audio in Memos |
| Modify audio settings | Used for WebView audio recording |
| Storage (Android 9 and below only) | Saving downloaded files to the shared Downloads folder; Android 10+ uses the system Download Manager and needs no extra storage permission |

## FAQ

**Can't connect to the server?**

Make sure the URL includes `http://` or `https://` and the correct port, and that the phone and server can reach each other. You can first try opening the same URL in the phone's browser. If using HTTPS, make sure the certificate is valid; self-hosted HTTP servers also work.

**What happens after switching servers?**

Switching servers clears cookies, web storage, and cache for the old site to avoid mixing sessions between servers. You can sign in to the new server normally afterward.

**Does clearing the cache sign me out?**

No. **Clear Cache** in Settings only clears image/video caches and WebView cache; only **Sign Out** clears the login state and local web data.

**Why is the video cache sometimes only a few MB and sometimes almost the whole video?**

When you merely scroll to a video or generate a thumbnail, the client reads and caches only a small segment needed for the thumbnail. After you play the video to the end, the segments read during playback are kept, so opening it again later uses the local cache directly.

**Why is there only one APK?**

The app is pure Java + WebView with no CPU-specific native libraries, so the same APK runs on both `arm64-v8a` and `armeabi-v7a` devices. There is no need to publish separate armv7 / armv8 APKs.

**Is this the official Memos client?**

No. This is a third-party open-source client that provides an Android shell and native enhancements; it does not modify your Memos server.

## Build from Source

Requirements:

- JDK 17
- Android SDK (`compileSdk 35`)
- Bundled Gradle Wrapper (Gradle 8.11.1)

```bash
# Run unit tests
./gradlew testDebugUnitTest

# Build Debug APK
./gradlew assembleDebug

# Build Release APK
./gradlew assembleRelease
```

Build outputs are placed under `target/`:

- Debug: `target/app/outputs/apk/debug/Memos-debug.apk`
- Release: `target/app/outputs/apk/release/Memos-release.apk`

Without a configured release keystore, Release builds fall back to the debug key and are suitable only for local testing. Official releases are built automatically by GitHub Actions: push a `v*` tag (for example `v0.1.0`) or manually run the **Android Release** workflow on the Actions page. The workflow runs unit tests, builds and signs the universal APK using the release keystore in repository Secrets, and uploads the APK and `SHA256SUMS.txt` to GitHub Release. Release notes are generated automatically in English first and then Chinese, grouped by commit type; you can place a curated bilingual note at `.github/release-notes/<tag>.md` to override the generated text, and checksum information is appended automatically.

To use the official release key locally, set these environment variables:

- `MEMOS_RELEASE_STORE_FILE`: path to the keystore file
- `MEMOS_RELEASE_STORE_PASSWORD`
- `MEMOS_RELEASE_KEY_ALIAS`
- `MEMOS_RELEASE_KEY_PASSWORD`

## Privacy

- No server address is built in, and your Memos account, password, and token are never uploaded or stored by the app.
- Only the server URL and proxy port are stored locally; web login cookies are kept by WebView in the app's private directory.
- Android automatic backup is disabled (`allowBackup=false`).
- No analytics, ads, or third-party tracking SDKs are included.

## License

This project is licensed under the [GNU General Public License v3.0](LICENSE).