# VGallery — Scroll Your Photos Like Reels

**Your camera roll, reimagined as Reels.**  
VGallery is a free, **offline-first** photo & video gallery for **Android** and **Windows**. Scroll through your own files vertically like Instagram Reels or TikTok — no accounts, no uploads, no tracking.

<p>
  <a href="https://github.com/realmjunaid/VGallery/releases/latest">
    <img src="https://img.shields.io/badge/Download-Android_APK-7C3AED?style=for-the-badge&logo=android&logoColor=white" alt="Download Android APK">
  </a>
  <a href="https://github.com/realmjunaid/VGallery/releases/tag/v1.5.10">
    <img src="https://img.shields.io/badge/Download-Windows_Setup-0078D4?style=for-the-badge&logo=windows&logoColor=white" alt="Download Windows Installer">
  </a>
</p>

<p>
  <img src="https://img.shields.io/badge/Android-9.0%2B-3DDC84?logo=android&logoColor=white" alt="Android 9.0+">
  <img src="https://img.shields.io/badge/Windows-10%2F11-0078D4?logo=windows&logoColor=white" alt="Windows 10/11">
  <img src="https://img.shields.io/badge/Android-1.5.10-7C3AED" alt="Android 1.5.10">
  <img src="https://img.shields.io/badge/License-MIT-yellow.svg" alt="MIT License">
  <img src="https://img.shields.io/badge/Offline-First-22c55e" alt="Offline First">
</p>

## ✨ Features (Android + Windows)

- **Reels-style continuous feed** — scroll your photos and videos vertically in one flowing strip. Multiple items visible at once.
- **Global zoom (1×–10×)** — pinch or Ctrl+wheel zooms the **entire feed** together (like Google Drive PDF viewer). Horizontal pan while zoomed, vertical scroll always works.
- **Auto gallery** — instantly shows every photo & video from your folders. No import needed.
- **Photos & Videos tabs** + grid/list view.
- **Group similar folders** — WhatsApp Images + Video under one heading, Camera + Camera Roll together, etc.
- **Autoplay** — hands-free playback. Photos hold for your chosen time (1–15s), videos play to their end.
- **Subtitles & extra audio** (Windows) — sidecar `.srt`/`.vtt` and `.m4a`/`.mp3` next to videos, with track picker.
- **Trash** — delete goes to restorable Trash (30 days). Restore or delete forever.
- **Explorer "Open with"** (Windows) — right-click photos/videos → Open with VGallery.
- **Themes** — System / Dark / Light + accent colours + pure black AMOLED.
- **Private by design** — nothing leaves your device. No ads, no analytics.

## 📱 Android highlights (1.5.10)

### Gallery
- Edge-to-edge glass chrome (no double status-bar gap)
- **Tag folders** — app-only labels (create in Settings). Long-press media/folders → Add to tag. Home shows non-empty tags; opening a tag shows **folders** inside it, not a flat file dump
- Multi-select share / info / delete / add to tag

### In-app browser (Chrome-style)
- Top chrome: Home · omnibox · tab count · ⋮ (no bottom browser nav)
- **⋮ menu:** quick Back/Forward/Bookmark/Download/Reload row + History, Clear data, Downloads, Bookmarks, Share, Find in page…
- **New tab page** — Google logo + search + shortcuts (no AI Mode / Incognito)
- **Tab switcher** — blue `+`, search tabs, square card grid, Close all
- Pull down at page top to reload; HTML5 video fullscreen on streaming sites
- Long-press links → Open in new tab / Copy / Download / Share
- **Popup sites** with downloads; browser stays alive across Photos/Video tabs

### Downloads (all-in-one manager)
- Tabs: All / Active / Finished / Failed, with search, sorting, Pause all and Retry failed
- **+ FAB** — Add link, Gallery album (multi-page post → one folder)
- Each gallery album is one card: open it to see its files, or pause, resume, retry and remove it as a whole
- The browser's download button saves MEGA links
- HTTP parallel downloads (lightweight — BitTorrent removed)
- Background continue when minimized (foreground service); full close → pause; Resume from offset
- Original filenames; Wi‑Fi only; speed limit; Properties sheet; → `Download/VGallery` (albums under post title)

### Settings & backup
- Appearance, autoplay, group similar folders, Trash, Tag folders, updates
- **Backup** — export / import a local JSON of theme, library prefs, tags, bookmarks, history, saved pages, popup hosts, download prefs, and more

## 📥 Download & Install

### Android
1. Go to the [latest release](https://github.com/realmjunaid/VGallery/releases/latest) (current: **v1.5.10**)
2. Download `vgallery_v1.5.10-arm64-v8a-release.apk` (or the `armeabi-v7a` one for older phones)
3. Install and allow photo access (and notifications if you want download progress in the shade). Requires **Android 9+**.

### Windows
**Recommended:** Download the installer from the [latest release](https://github.com/realmjunaid/VGallery/releases/latest)

Download `VGallery_1.5.10_x64-setup.exe`, run it, and VGallery opens. Requires **Windows 10/11** with WebView2 (already on most systems).

> **Note:** Both platforms are at **1.5.10** — the Android app is much smaller (about 17 MB instead of 75 MB): downloading videos from YouTube, Facebook, TikTok, Instagram and X was removed from it and stays available on Windows. A gallery album is now one card in Android's download list, and its browser blocks more ads and popups. Windows has no changes in this version. 1.5.9 before it: files in a TeleDrive folder now follow the same order as the Local folder, and after closing the app the browser opens on a new blank tab with the tabs from last time kept. 1.5.8 before it: social video downloads start much sooner: the app reads the video when its page opens and fetches the original streams itself. The download managers gained search, sorting, pause all, retry failed and plain error messages, and servers that allow only one connection now work. The browsers gained a proper error page with a retry button; on Windows also shortcuts inside pages, full-screen video and tab dragging, on Android an address bar that hides on scroll and undo for closed tabs. 1.5.7 before it: the video quality window opens at once, downloads take the highest-bitrate original stream at the size you pick (never re-encoded), and the list shows the size of the saved file. 1.5.6 before it: on Android the address bar now opens a Chrome-style screen, TeleDrive folder covers show, and the video quality window has a new design and usually opens sooner; on Windows the address bar no longer draws a double border. 1.5.5 before it: download YouTube, Facebook, TikTok, Instagram and X videos with a choice of resolution or audio only (M4A / MP3). On Windows a Download button sits under the video; the first use fetches yt-dlp, ffmpeg and Deno (about 160 MB). On Android the browser's download button now handles these sites and MEGA links only. Both apps have a step-by-step guide for the Telegram API key. 1.5.4 before it: the Update button works even when GitHub's hourly limit is reached, and on Windows the Local and TeleDrive headers fit on one line. The Android browser now blocks ads with EasyList, EasyPrivacy and uBlock Origin's filters (downloaded from easylist.to and ublockorigin.github.io, refreshed every few days), selects and copies text like Chrome, shows site logos on shortcuts and has a new link menu. 1.5.3 (Android) before it: TeleDrive now shows folder covers and video thumbnails and uses the same Photos/Videos bar as Local. 1.5.2 before it: TeleDrive has multi-select permanent delete, and on Android its folders and full view now match the Local tab. 1.5.1 before it: TeleDrive photos open full-screen in the same reels viewer as local files, tabs keep their scroll position, cards and buttons get a light rounded corner, folders sync from the phone with their names, video seeking is swipe-only. 1.5.0 before it: TeleDrive sync is fixed (one shared channel, new files from the other device appear within seconds and play), the browser gained search-engine choice, tab restore and more (Windows: find in page, zoom, reader view, mobile site, save images and videos), and Android Settings shows every section again.

If you prefer a portable build or the source, build it yourself (see below).

## ☁️ Connect Telegram (TeleDrive)

TeleDrive stores your photos and videos in your own Telegram account. You need your own `api_id` and `api_hash`. You get them once, for free, and the same pair works on Android and Windows. This guide is also inside the app's settings.

1. Open [my.telegram.org](https://my.telegram.org) and enter your phone number with the country code (`+880…`).
2. Telegram sends a code to your **Telegram app**, not by SMS. Enter it on the site.
3. Click **API development tools**.
4. First time only: set **App title** to `VGallery Drive`, pick any **Short name** (letters and numbers, 5–32), choose a platform, then click **Create application**.
5. Copy **App api_id** and **App api_hash**.
6. In VGallery, open **Settings** and find the Telegram (TeleDrive) section. Paste both and save.
7. Sign in with your phone number, the Telegram code, and your two-step password if you have one. On Windows you sign in from the **TeleDrive** tab.

If the site only shows `ERROR`, turn off your VPN or try another browser. Keep `api_hash` private: don't post it or share screenshots of it.

## 🖥 VGallery for Windows

The Windows version is written in **Rust + Tauri**. Light, fast, and native-feeling.

- Same continuous feed + global 1×–10× zoom
- Photos / Videos / Browser / Downloads dock (parity with Android primary surfaces)
- Browser hub (NTP, bookmarks, history) + download manager → `Downloads\VGallery`
- Tag folders + local JSON backup
- Full keyboard support (arrows, space, T/C for tracks, Ctrl+0 to reset zoom)
- Subtitles & alternate audio tracks
- Explorer integration
- In-app updates — download, install, and restart without leaving the app
- ~3 MB installer

Full details and data locations are in [`windows/README.md`](windows/README.md).

## 🔒 Privacy

- Gallery & media stay on-device (except an update you start yourself)
- Browser / downloads use the network only when you browse or download
- Your photos are never uploaded by VGallery
- No accounts, no tracking, no ads

## 🛠 Build from Source

### Windows
```powershell
cd windows
npm install
npx tauri build
```
The installer will be in:
`windows\src-tauri\target\release\bundle\nsis\VGallery_1.5.10_x64-setup.exe`

### Android
```bash
cd android
./gradlew :app:assembleRelease
```
APK will be in `android/app/build/outputs/apk/release/` (e.g. `vgallery_v1.5.10-arm64-v8a-release.apk`).

## 📄 License

MIT — see [LICENSE](LICENSE).

The Android APKs of 1.5.5 to 1.5.9 bundle [youtubedl-android](https://github.com/yausername/youtubedl-android) (with yt-dlp, Python and FFmpeg), which is licensed under **GPL-3.0**. Those APKs as a whole are therefore distributed under the GPL-3.0; their source is this repository. Later APKs no longer contain these tools. The Windows installer does not bundle these tools — it downloads them from their official releases on first use.

---

**Made with ❤️ by one developer.**  
Report issues or ideas on [GitHub](https://github.com/realmjunaid/VGallery/issues).
