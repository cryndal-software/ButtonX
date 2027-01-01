# ButtonX

**Ultra-low-battery, notification-free physical button remapper for Android — works even with the screen off.**

Developed by **[Cryndal Software](https://cryndal.xyz)** · Package: `com.cryndal.buttonx` · Version: `1.0.1` · Min SDK: Android 7.0 (API 24)

---

## Overview

**ButtonX** remaps physical hardware buttons (Volume, Power, Camera, Headset, and OEM dedicated keys such as Infinix Folax / AI keys) to custom actions using **Root (`su`)** or **Shizuku** — without draining battery or cluttering your status bar with a persistent notification.

---

## Key Features

- **Screen-Off & Always-On Detection**
  - Listens directly to Linux `evdev` hardware input events (`getevent -lt`) via **Root (`su`)** or **Shizuku**.
  - Supports **Always Active**, **Screen Off Only** (pocket triggers), and **Screen On Only** scopes.
  - Captures vendor/OEM keys and unmapped hex codes (e.g., Infinix Folax / AI button, `KEY_PROG1`–`KEY_PROG4`, `0x`-prefixed codes) via **Record** mode or **Live Button Monitor**.

- **Notification-Free Stealth Mode & Anti-Freeze Protection**
  - Runs silently in the background with **no persistent notification** enabled by default.
  - Survives **Recents swipe** (`stopWithTask="false"` + `onTaskRemoved()` silent revival) and optional **Start on Boot**.
  - Includes a zero-event **Anti-Freeze Keep-Alive** (`KeepAliveAccessibilityService` subscribing to zero UI events and reading zero screen content) plus automatic Doze/AppOps exemptions (`deviceidle whitelist`, `RUN_ANY_IN_BACKGROUND`) when using Root or Shizuku so Android's Cached Apps Freezer never stalls button detection after 5–10 minutes.
  - Built-in **Stale Event Guard** discards buffered pipe lines older than 2.5s so queued presses never ghost-fire later.

- **Ultra-Low Battery Architecture (~0% Idle CPU)**
  - **Zero polling loops**: blocks natively on kernel `getevent -lt` until a physical key is pressed.
  - **Selective `/dev/input/event*` filtering**: scan hardware nodes and monitor only button devices while skipping touchscreen nodes.
  - **Event-driven WakeLock pulse**: acquires a short `PARTIAL_WAKE_LOCK` pulse (max 3.5s) only when a screen-off button event arrives — never holds a permanent wake lock.

- **Gesture Triggers & Timing Controls**
  - **Single Press** (`1×`)
  - **Double Press** (`2×`) with configurable tap window (`200ms–650ms`)
  - **Triple Press** (`3×`)
  - **Long Press** (`HOLD`) with configurable hold threshold (`250ms–1500ms`)

- **Built-In Actions**
  - **Hardware / Media / Audio**: Toggle Flashlight, Play/Pause Media, Next Track, Previous Track, Toggle Mute, Cycle Ringer Mode, Haptic Pulse.
  - **Apps**: Open Camera, Launch any installed app.
  - **Privileged (Root / Shizuku)**: Power / Lock Screen, Take Screenshot (`/sdcard/Pictures/ButtonX_*.png`), Expand Notifications, Custom Shell Command.

- **In-App GitHub Auto-Updater**
  - Silently checks `github.com/cryndal-software/ButtonX` Releases on app launch (toggleable in **Settings**).
  - Prompts an update dialog with changelog, live APK download progress bar, and direct Android installer launch via `FileProvider`.

- **Theme & Diagnostics**
  - Defaults to **System** theme, with **Dark (OLED)** and **Light** options.
  - **Activity Log** records trigger latency (`ms`), screen state (`SCR OFF` / `ON`), backend used (`ROOT` / `SHIZUKU` / `TEST`), and execution status locally in Room.

---

## Setup Guide

1. **Grant Privilege Backend**
   - Open the **Engine** tab and choose **Auto**, **Root (su)**, or **Shizuku**.
   - **Rooted devices**: Tap **Probe su Binary** and grant root permission in Magisk / KernelSU / APatch.
   - **Non-rooted devices**: Start **Shizuku** (via Wireless Debugging or ADB) and tap **Request Shizuku Access**.
2. **Prevent Android 5–10 Minute Background Freeze**
   - In **Engine** or **Settings**, verify **Anti-Freeze Keep-Alive** is active (auto-enabled by Root/Shizuku when starting the engine, or enable **ButtonX** once in Android Accessibility settings) and set battery usage to **Unrestricted**.
3. **Create Button Mappings**
   - Tap **New Map** on the **Mappings** tab (or pick a one-tap template), tap **Record** to capture any physical or OEM key, pick a gesture + screen scope + action, and save.
   - Tap **Start Engine** on the **Mappings** tab.

---

## Project Architecture

```text
app/src/main/java/com/example/
├── KeyForgeApp.kt                   # Application container & engine auto-revive
├── MainActivity.kt                  # Edge-to-edge Compose host, 4-tab nav & update dialog
├── data/
│   ├── local/
│   │   ├── Entities.kt              # Room entities (key_mappings, event_logs)
│   │   ├── Daos.kt                  # Reactive Room Flow DAOs
│   │   ├── KeyForgeDatabase.kt      # Local SQLite Room database
│   │   └── SettingsStore.kt         # Engine, Stealth, Theme & Updater preferences
│   ├── model/KeyMapperModels.kt     # Trigger/Scope/Action enums & hardware key presets
│   └── repository/KeyMapperRepository.kt
├── engine/
│   ├── EvdevParser.kt               # Linux evdev & OEM hex key parser + kernel timestamps
│   ├── PrivilegeManager.kt          # Root (su) & Shizuku Binder IPC + Doze/AppOps setup
│   ├── KeyTriggerEngine.kt          # Event-driven single/double/triple/long state machine
│   ├── ActionExecutor.kt            # Camera2 torch, AudioManager, app launch & shell exec
│   └── AppUpdater.kt                # GitHub Releases API checker, APK downloader & installer
├── service/
│   ├── KeyMapperService.kt          # Stealth background listener & stale-event guard
│   ├── KeepAliveAccessibilityService.kt # Zero-event OS keep-alive binding
│   ├── ServiceRestartReceiver.kt    # Recents-swipe silent revival receiver
│   └── BootReceiver.kt              # Optional start-on-boot receiver
└── ui/
    ├── KeyForgeViewModel.kt         # MVVM state management & live evdev monitor
    ├── components/                  # Theme badges, pulse indicators & update dialog
    ├── screens/                     # MappingsScreen, EngineScreen, LogsScreen, SettingsScreen, MappingEditorScreen
    └── theme/                       # System/Dark/Light Material 3 theme & local fonts
```

---

## Tech Stack

- **Language & UI**: Kotlin, Jetpack Compose, Material Design 3
- **Concurrency**: Kotlin Coroutines & `StateFlow`
- **Persistence**: Room (`key_mappings`, `event_logs`) + `SharedPreferences`
- **Testing**: JUnit 4, Robolectric, `EvdevParserTest`
- **CI**: GitHub Actions (`.github/workflows/build.yml`) builds `ButtonX-<version>-debug.apk` on pushes to `main`

---

## Building from Source

### Requirements
- JDK 21
- Android SDK (API 37 / `build-tools;37.0.0`)

### Commands

```bash
# Build debug APK
./gradlew assembleDebug

# Run unit tests (including EvdevParser tests)
./gradlew :app:testDebugUnitTest
```

---

## Links & Support

- **Developer**: Cryndal Software
- **Website**: [cryndal.xyz](https://cryndal.xyz)
- **Source**: [github.com/cryndal-software/ButtonX](https://github.com/cryndal-software/ButtonX)
- **Report Bugs / Feedback**: `report.cryndal@gmail.com`
