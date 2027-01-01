# KeySlate

<p align="center">
  <img src="https://img.shields.io/badge/version-v1.0.0-007AFF" alt="v1.0.0">
  <img src="https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white" alt="Android 9+">
  <img src="https://img.shields.io/badge/license-MIT-blue" alt="MIT">
  <img src="https://img.shields.io/badge/protocol-v1.0-orange" alt="Protocol v1.0">
</p>

<p align="center">
  <a href="README.md">简体中文</a> · <b>English</b>
</p>

**KeySlate** (`com.copydeep.keyslate`) is a minimalist **demo whiteboard** and **IME protocol test bench** built for Android.

Implemented with pure native Android Views, the app ships in a ~**690 KB** package and serves both clean screen-recording demos and professional input-method compatibility verification: it supports **instant hot-switching between Simplified Chinese and English**, includes a **multi-field protocol bench with 8 categories and 84 input cases**, and provides a **Protocol v1.0** synchronous RPC channel with a zero-dependency Python SDK/CLI for automation scripts, on-device tests, and AI agents.

| Item | Details |
|---|---|
| **Version** | `v1.0.0` |
| **Package** | `com.copydeep.keyslate` |
| **Android Support** | Android 9+ (`minSdk 28` / `targetSdk 36`) |
| **Build Target** | `compileSdk 37` / Java 17 / Gradle 9.x |
| **ABI** | `arm64-v8a` (universal pure DEX) |
| **Automation Protocol** | Protocol v1.0 (`content://com.copydeep.keyslate.test`) |
| **License** | [MIT License](LICENSE) |

> **Repository note**: This is the public source repository for KeySlate. It contains the complete Android app source, user guide, [Protocol v1.0 interface reference](docs/PROTOCOL_V1.md), architecture and automation docs, and the zero-dependency Python driver; official signed APKs are distributed via **GitHub Releases**.

---

## Previews

<p align="center">
  <img src="docs/screenshots/01-demo-light-deck.webp" alt="Light demo whiteboard with expanded top appearance deck" width="30%" />
  &nbsp;
  <img src="docs/screenshots/02-demo-dark-swatch.webp" alt="Dark demo whiteboard with terminal block cursor and expanded cursor swatch capsule" width="30%" />
  &nbsp;
  <img src="docs/screenshots/03-bench-light-inspector.webp" alt="Portrait protocol bench with sticky live event stream inspector" width="30%" />
</p>

<p align="center">
  <img src="docs/screenshots/04-bench-dark-landscape.webp" alt="Dark landscape protocol bench with left navigation and dual-column inspector" width="92%" />
</p>

<p align="center">
  <sub>Left to right: light ruled-paper whiteboard + floating control deck · dark whiteboard + terminal block cursor and 7-color swatch capsule · portrait 84-case protocol bench with live event stream inspector; bottom: dark landscape left navigation and dual-column inspector</sub>
</p>

---

## Highlights

- **Pure demo whiteboard (`DEMO`)**
  - Fullscreen distraction-free input canvas with **16–60 pt** font size adjustment (steppers, accelerating long-press, horizontal drag on the numeric value), 4 cursor shapes (rounded bar / thin bar / terminal block / terminal underline) + hidden cursor and handles, solid / ruled-paper background that scrolls 1:1 with text, and independent persisted light / dark appearance profiles (including a 3×7 customizable palette and a dual-mode "Swatch / RGB" color picker).
  - Strong DPI and system `fontScale` immunity (normalized by physical short-edge scale on phones, PPI-locked control sizing on tablets and foldables), keeping the same visual scale and tappable targets under `wm density` changes or extra-large system fonts.
  - Status bar hiding and top-space reclamation for clean demos and screen recording.
- **Zero-cursor-jump two-finger gestures**
  - **Two-finger pull-down**: pull down anywhere on the whiteboard or bench to summon the top floating control deck with 1:1 tracking; the second finger is intercepted the moment it lands, preventing cursor jumps and accidental selection changes.
  - **Two-finger swipe-up**: quickly unfocus and dismiss the soft keyboard (toggleable in More).
  - **Three-finger yield**: detects three-finger touches immediately and aborts the gesture so system three-finger screenshots still work.
  - The top control deck never takes focus; adjusting font size, changing colors, switching language or tools, and viewing About never dismisses the soft keyboard.
- **Live bilingual EN/ZH hot-switching**
  - The "More" page provides a three-way non-focusable **System / 简体中文 / English** language switch. Tapping switches instantly without recreating the page or dismissing the soft keyboard, covering all UI, modals, and the 84-case catalog.
  - "System" maps Simplified Chinese locales (`zh-Hans*` / `zh-CN` / `zh-SG`) to Simplified Chinese and all other locales (including `zh-TW` / `zh-HK`) to English.
- **Multi-field input protocol test bench (`BENCH`)**
  - Defaults to the first "All" group with viewport-based lazy mounting; includes **84** standard and real-world edge `EditorInfo` fields (**38 core cases**), covering basic text, caps-conflict flags, semantic variants, password and privacy, number/phone/time, IME actions, malformed classless bitmasks, and host behavior sandboxes.
  - Sticky live `EditorInfo` / `InputConnection` fact inspector (in-group `‹ ›` stepping, hex bitmask decoding, 23 call counters, expandable event stream) paired with a zero-EditText ordered custom group picker.
  - Responsive landscape/tablet sidebar, dual-column inspector, two-column card grid, and symmetric cutout avoidance.
- **Real rotation/recreation test page (`ROTATION_RECREATE`)**
  - Dedicated page deliberately triggers real Activity destruction and recreation (`onFinishInput -> rebuild -> onStartInputView`) to verify IME composing state, cursor selection, and soft-keyboard restoration after rotation or recreation.
- **IME-agnostic automation fact layer (Protocol v1.0)**
  - The exported `ContentProvider` (`content://com.copydeep.keyslate.test`) exposes **15 synchronous RPC methods** (including `batch` and the `session_bridge` persistent fast channel), arbitrary custom `EditorInfo` bitmasks, 6 composable host quirks, method-level `icPolicy` injection, 12 event `triggers`, dual-slot real cross-field focus switching, and session-level language switching.
  - The signed **Release APK retains all 15 RPC methods and 61 stable View Resource IDs**, bundled with the zero-dependency Python SDK/CLI ([tools/keyslate_driver.py](tools/keyslate_driver.py)) in this repository.

---

## Installation & Setup

### Requirements

- **Android**: Android 9.0 (API 28) and above (targeted at Android 16 / API 36)
- **Python (optional, automation only)**: Python 3.9+ (standard library only, no `pip install` needed) and `adb`

### Install APK

Download the latest official package `keyslate-v1.0.0-arm64-release.apk` from **[GitHub Releases](https://github.com/CopyDeep/keyslate/releases)**:

- Install directly on the phone, or via ADB from a computer (automatically adds the ColorOS-compatible `--no-streaming` flag):

```bash
python tools/keyslate_driver.py install keyslate-v1.0.0-arm64-release.apk
```

### Optional: Grant one-tap system light/dark switching

The in-app top control deck supports one-tap system light/dark switching (three-level fallback: Root → ADB grant → built-in command guide). For one-tap switching without Root, grant the following permission via ADB:

```bash
adb shell pm grant com.copydeep.keyslate android.permission.WRITE_SECURE_SETTINGS
```

### Build from Source

This repository contains the complete Android project source and can be built directly with Android Studio or command-line Gradle:

- **Android SDK**: `compileSdk = 37`, `targetSdk = 36`, `minSdk = 28`
- **JDK**: Java 17
- **Gradle**: 9.x (AGP 9.5.3)

```bash
# Run JVM unit tests
gradle testDebugUnitTest

# Build Debug APK and device test APK
gradle assembleDebug assembleDebugAndroidTest

# Build Release APK (R8 minification and resource shrinking enabled)
gradle assembleRelease

# Run on-device tests on a connected device (requires the Debug variant)
gradle connectedDebugAndroidTest
```

> Before the first build, generate `local.properties` through Android Studio (or configure `ANDROID_HOME`) to point to your local Android SDK. Release signing can be injected through environment variables or a local untracked configuration file; when no signing is configured, an unsigned Release APK is produced. `dist/`, `local.properties`, and signing files are ignored by `.gitignore` and never enter version control.

---

## Gestures & Quick Reference

| Scene | Action | Effect |
|---|---|---|
| Demo whiteboard / Bench | **Two-finger pull-down** | Summon the top control deck with 1:1 tracking (no cursor movement) |
| Demo whiteboard / Bench / Rotation recreate | **Two-finger swipe-up** | Unfocus and dismiss the soft keyboard (can be disabled in More) |
| Deck open | **Swipe panel horizontally / bottom bar** | Switch tabs with 1:1 tracking (Demo: `Appearance ↔ More ↔ About`; Bench: `Tools ↔ More ↔ About`) |
| Deck open | **Two-finger swipe-up / tap or swipe up empty background** | Collapse the top control deck |
| Appearance swatches | **Tap / long-press** | Tap expands the 7-color preset capsule; long-press opens the "Swatch / RGB" color picker to replace a swatch |
| Appearance font size | **Tap or long-press `−`/`+`, drag value horizontally** | Fine stepping, accelerating repeat, or drag-to-adjust (16–60 pt) |
| About link buttons | **Tap or long-press** | Copy the GitHub repository or Bilibili profile URL |
| More page language capsule | **Tap** | Instant hot-switch between System / 简体中文 / English (no page recreation, no keyboard dismissal) |
| Custom group chip on Bench | **Long-press chip** | Edit member order, rename, or delete the group |

---

## Automation Quick Start

```bash
# Check device connection, protocol self-description, and current default IME
python tools/keyslate_driver.py ping
python tools/keyslate_driver.py describe
python tools/keyslate_driver.py imes

# List built-in categories or inspect all test fields in a category
python tools/keyslate_driver.py groups list
python tools/keyslate_driver.py fields --group password_privacy

# Atomically prepare a case and wait for the input connection
python tools/keyslate_driver.py prepare --field text_email --text "Hello" --wait-ic

# Run the end-to-end on-device smoke suite (category sweep + dual-slot focus + groups/deck + rotation recreation)
python tools/examples/smoke_ime_suite.py
```

### Release Automation Permissions

The official Release APK includes caller authentication to prevent unrelated third-party apps on the device from silently reading or writing test data, while remaining transparent to standard automation flows:

| Caller | Release APK | Notes |
|---|---|---|
| **Manual testing** (open the app directly) | Fully supported | No permission restrictions |
| **PC / CI / Agent automation** (`tools/keyslate_driver.py`, `adb shell content call`, `am start`) | Fully supported | Runs as `SHELL_UID`, explicitly allowed by the auth guard |
| **External on-device `androidTest` / third-party app** | Requires the shell channel | Direct in-process `ContentResolver.call()` returns `PERMISSION_DENIED` due to signature mismatch; use `uiAutomation.executeShellCommand("content call ...")` to drive the Release APK directly |

For the full contract of all 15 RPC methods, error codes, 8 categories, quirk/policy/trigger parameters, and 61 stable View Resource IDs, see **[docs/PROTOCOL_V1.md](docs/PROTOCOL_V1.md)**.

---

## Repository Structure

```text
KeySlate/
├── README.md                           # Simplified Chinese guide, build, gestures, and automation quick start
├── README_EN.md                        # English README (kept in sync with the Chinese docs)
├── CHANGELOG.md                        # Release changelog
├── LICENSE                             # MIT License
├── build.gradle.kts                    # Root Gradle configuration
├── settings.gradle.kts                 # Module and repository configuration
├── gradle.properties                   # Gradle / Android build properties
├── app/
│   ├── build.gradle.kts                # App build, R8 shrinker, and optional Release signing
│   ├── proguard-rules.pro              # Release keep rules (RPC and stable IDs)
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml     # Activity and automation ContentProvider declarations
│       │   ├── java/com/copydeep/keyslate/
│       │   │   ├── CanvasActivity.kt   # Primary host Activity (demo whiteboard + bench)
│       │   │   ├── RotationRecreateActivity.kt
│       │   │   ├── design/             # Scaling metrics, visual tokens, squircles, modals
│       │   │   ├── i18n/               # Pure-Kotlin EN/ZH layer and 84-case catalog localization
│       │   │   ├── session/            # UDF state, config persistence, light/dark control
│       │   │   ├── protocol/           # 84-case input catalog, EditorInfo codec, telemetry models
│       │   │   ├── editor/             # ProtocolEditText, InputConnection pipeline, renderers
│       │   │   ├── feature/            # Stage, two-finger gestures, control deck, pickers, bench
│       │   │   └── automation/         # Protocol v1.0 RPC router, validation, wait engine
│       │   └── res/                    # Vector icons, themes, stable View Resource IDs
│       ├── test/                       # JVM unit tests
│       └── androidTest/                # On-device end-to-end test suite
├── docs/
│   ├── ARCHITECTURE.md                 # Layered architecture, DPI immunity, gestures, Release build
│   ├── PROTOCOL_V1.md                  # Protocol v1.0 interface reference and automation guide
│   ├── TEST_INTEGRATION.md             # Automation integration and RPC / View ID contract manual
│   └── screenshots/                    # Real-device WebP screenshots referenced by the README
└── tools/
    ├── keyslate_driver.py              # Zero-dependency Python SDK and CLI driver
    ├── test_keyslate_driver.py         # Offline driver unit tests (no device required)
    └── examples/
        └── smoke_ime_suite.py          # End-to-end on-device smoke test example
```

---

## Documentation

> The in-depth documents under `docs/` are currently written in Simplified Chinese.

- [docs/PROTOCOL_V1.md](docs/PROTOCOL_V1.md): Protocol v1.0 interface reference, 15 RPC contracts, error codes, telemetry structures, and 61 stable View IDs
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): Layered architecture, strong DPI immunity model, gesture arbitration, and Release build notes
- [docs/TEST_INTEGRATION.md](docs/TEST_INTEGRATION.md): Automation integration guide, RPC / View ID contracts, and telemetry fields
- [CHANGELOG.md](CHANGELOG.md): Release history and `v1.0.0` feature list

---

## License

- **License**: This repository is released under the [MIT License](LICENSE). Copyright © 2026 CopyDeep.
