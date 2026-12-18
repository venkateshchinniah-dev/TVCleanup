# Live TV for Android TV / Google TV 📺

A modern, lightweight native Android TV application built with **Kotlin**, **Jetpack Compose for TV**, and **AndroidX Media3 ExoPlayer**, tailored for Mi TV and Mi TV Stick devices.

---

## 🌟 Key Features

1. **10-Foot Television Experience**:
   - Modern dark-themed dashboard (`#08090C` / `#111219`).
   - Category Sidebar: **All Channels**, **News**, **Sports**, **Entertainment**, and **Favorites**.
   - Channel grid with real-time "LIVE" status badges, logos, and favorite stars.

2. **D-Pad Remote Optimization**:
   - Smooth focus scale animations (1.0x → 1.08x) with electric blue glowing focus rings (`#3B82F6`).
   - Native TV remote sound effects on clicks and navigation.
   - Remote hotkeys supported:
     - `DPAD_CENTER` / `OK`: Select channel / Toggle player controls
     - `DPAD_DOWN`: Open playback HUD overlay
     - `DPAD_UP`: Close playback HUD overlay
     - `DPAD_LEFT` / `DPAD_RIGHT`: Instant previous / next channel zap
     - `CHANNEL_UP` / `CHANNEL_DOWN`: Quick channel zap
     - `MEDIA_PLAY_PAUSE`: Play / pause stream
     - `BACK`: Close overlay first, or return to channel grid

3. **Media3 ExoPlayer Live Streaming**:
   - Supports **HLS (`.m3u8`)**, **DASH (`.mpd`)**, and direct **MP4/HTTP** streams.
   - Built-in **auto-reconnect with exponential backoff** (up to 3 automatic retries on buffering drops or network jitters).
   - Low-latency buffer tuning (2s initial start buffer for fast channel switching).
   - `FLAG_KEEP_SCREEN_ON` enabled to prevent TV sleep while watching.

4. **IPTV Playlist Support (M3U & JSON)**:
   - Built-in `#EXTM3U` playlist parser (`M3uParser.kt`) extracting `tvg-id`, `tvg-name`, `tvg-logo`, and `group-title`.
   - Local and remote playlist support.
   - Bundled with default high-uptime public streams in `app/src/main/res/raw/sample_channels.m3u` (Bloomberg TV, DW News, France 24, Red Bull TV, NASA TV, Euronews, Al Jazeera, etc.).
   - Persistent favorites saved across TV reboots via `SharedPreferences`.

---

## 📁 Project Architecture

```
LiveTvApp/
├── app/
│   ├── build.gradle.kts
│   ├── proguard-rules.pro
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/livetv/app/
│       │   ├── MainActivity.kt               # Entry activity with TV window flags & remote key interceptors
│       │   ├── data/
│       │   │   ├── model/
│       │   │   │   ├── Channel.kt            # Data model (id, name, streamUrl, logo, category, streamType)
│       │   │   │   └── Category.kt           # Category enum (All, News, Sports, Entertainment, Favorites)
│       │   │   ├── parser/
│       │   │   │   ├── M3uParser.kt          # Robust M3U / M3U8 regex & attribute parser
│       │   │   │   └── JsonPlaylistParser.kt # Lightweight JSON playlist parser
│       │   │   └── repository/
│       │   │       └── ChannelRepository.kt  # Channel data source, remote fetcher, and favorites manager
│       │   ├── player/
│       │   │   ├── LivePlayerManager.kt      # Media3 ExoPlayer wrapper with auto-retry & buffer tuning
│       │   │   └── PlaybackState.kt          # State sealed class (Idle, Buffering, Playing, Retrying, Error)
│       │   └── ui/
│       │       ├── theme/                    # 10-foot TV dark color palette & typography
│       │       ├── components/
│       │       │   ├── DpadFocusableCard.kt  # D-pad animated channel card with LIVE pill & logo
│       │       │   ├── SidebarNav.kt         # TV category sidebar with focus states
│       │       │   ├── PlayerOverlay.kt      # Transparent on-screen playback HUD controls
│       │       │   ├── BufferingOverlay.kt   # Reconnecting & buffering spinner
│       │       │   └── ErrorBanner.kt        # Retry & fallback banner on stream loss
│       │       ├── screens/
│       │       │   ├── DashboardScreen.kt    # Main split layout (Sidebar + Grid)
│       │       │   └── LivePlayerScreen.kt   # Fullscreen player with key event dispatching
│       │       └── viewmodel/
│       │           └── MainViewModel.kt      # StateFlow coordination between UI and Player
│       └── res/
│           ├── drawable/ic_tv_banner.xml     # Leanback launcher TV banner
│           ├── raw/sample_channels.m3u       # Bundled default channels
│           └── values/                       # Strings, colors, and full-screen TV styles
├── build.gradle.kts
├── settings.gradle.kts
└── gradlew.bat
```

---

## 🛠️ How to Build & Install

### Prerequisites
- JDK 17 or JDK 20
- Android SDK Platform 34 & Build-Tools 34.0.0

### 1. Build the Release APK
Open PowerShell in the `LiveTvApp` directory:
```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-20'
$env:ANDROID_HOME = 'D:\TVDebloater\android-sdk'
.\gradlew.bat assembleRelease
```
The compiled APK will be generated at:
`LiveTvApp/app/build/outputs/apk/release/app-release.apk`

### 2. Install on Mi TV / TV Stick over ADB
```powershell
# Sideload to Main Mi TV (192.168.1.13)
adb -s 192.168.1.13:5555 install -r app/build/outputs/apk/release/app-release.apk

# Sideload to Mi TV Stick (192.168.1.23)
adb -s 192.168.1.23:5555 install -r app/build/outputs/apk/release/app-release.apk
```

---

## 📋 Adding Your Custom Playlist

### Option A: Replace the Embedded M3U File
Edit `app/src/main/res/raw/sample_channels.m3u` with your custom IPTV channel links:
```text
#EXTM3U
#EXTINF:-1 tvg-id="mychannel" tvg-name="My Channel HD" tvg-logo="https://example.com/logo.png" group-title="Sports",My Channel HD
https://example.com/live/stream.m3u8
```

### Option B: Load Remote M3U URL Dynamically
In `MainViewModel.kt` or your settings screen:
```kotlin
viewModelScope.launch {
    repository.loadRemotePlaylist("https://your-server.com/playlist.m3u8")
}
```
