<div align="center">

<img src="docs/images/app-icon.png" alt="Tab Quick Panel Icon" width="88" />

# COS Tab Quick Panel

**Large-screen Dual Shade & 8-Column Quick Panel for ColorOS 17 (Android 17) Tablets**

**English** · [한국어](README.ko.md)

<p>
  <a href="https://github.com/CyberK1911/COS-tab-quickpanel"><img src="https://img.shields.io/badge/ColorOS-17%20(Android%2017)-00B483?style=for-the-badge&logo=android&logoColor=white" alt="ColorOS 17" /></a>
  <a href="https://github.com/CyberK1911/COS-tab-quickpanel"><img src="https://img.shields.io/badge/Xposed-LSPosed%20%2F%20Vector-387AFF?style=for-the-badge&logo=android&logoColor=white" alt="LSPosed / Vector" /></a>
  <a href="https://github.com/CyberK1911/COS-tab-quickpanel/releases"><img src="https://img.shields.io/badge/Release-v0.1.0-0EA5E9?style=for-the-badge" alt="Release v0.1.0" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-GPL--3.0-22C55E?style=for-the-badge" alt="License GPL-3.0" /></a>
</p>

<p>
  <a href="https://github.com/CyberK1911/COS-tab-quickpanel/stargazers"><img src="https://img.shields.io/github/stars/CyberK1911/COS-tab-quickpanel?style=flat-square&logo=github&color=F59E0B" alt="GitHub Stars" /></a>
  <a href="https://github.com/CyberK1911/COS-tab-quickpanel/issues"><img src="https://img.shields.io/github/issues/CyberK1911/COS-tab-quickpanel?style=flat-square&color=6366F1" alt="GitHub Issues" /></a>
  <img src="https://img.shields.io/badge/Languages-English%20%7C%20%ED%95%9C%EA%B5%AD%EC%96%B4-64748B?style=flat-square" alt="Languages" />
</p>

<p>
  <a href="#before-vs-after">Before vs. After</a> ·
  <a href="#landscape-vs-portrait">Landscape vs. Portrait</a> ·
  <a href="#features">Features</a> ·
  <a href="#compatibility">Compatibility</a> ·
  <a href="#installation">Installation</a> ·
  <a href="#contributing">Contributing</a> ·
  <a href="#privacy--security">Privacy</a> ·
  <a href="#license">License</a>
</p>

</div>

---

**COS Tab Quick Panel** is a **ColorOS 17 (Android 17)** port of [oneui-tab-quickpanel](https://github.com/hyeok-yoo/oneui-tab-quickpanel). It redesigns ColorOS 17's tablet Quick Settings and Notification Shade to make full use of large tablet displays — showing **notifications on the left** and an **8-column Quick Settings panel on the right** simultaneously from a single pull-down, while preserving ColorOS's native frosted blur, Dark/Light mode styling, and vertical sliders.

---

## Before vs. After

### ❌ Before — Stock ColorOS 17 on a Large Tablet

Even on a large tablet display, stock ColorOS 17 Separate mode forces a cramped **single-side popover**:

- **Over half the screen goes unused** — Quick Settings and Notifications are squeezed into narrow panels on one side at a time.
- **No simultaneous view** — Notifications and Quick Settings are locked into separate pull-downs (`OplusPanelViewPager`); checking both requires switching sides.
- **Cramped 4-column landscape grid** — Landscape mode is limited to 4 columns in Quick Settings.

![Stock ColorOS 17 Before](docs/images/before-stock.jpg)

---

### ⚡ What Changes at a Glance

| Aspect | Stock ColorOS 17 | COS Tab Quick Panel |
| :--- | :--- | :--- |
| **Screen Utilization** | Single-side narrow panel | **Dual-panel layout across left & right** |
| **Notifications + Quick Settings** | Separate pull-downs only | **Both open together from either pull-down side** |
| **Quick Panel Grid (Landscape)** | Cramped 4 columns | **Spacious 8 columns (supports large & small tiles across all 8 columns)** |
| **Landscape / Portrait Layouts** | Shared 4-col layout | **8-col landscape + comfortable portrait dual shade** |
| **Touch & Collapse Behavior** | Independent single-panel swipe | **Unified dual-shade open & collapse from either side** |

---

### ✅ After — COS Tab Quick Panel (Dark Mode)

One pull from either side opens **notifications on the left** alongside a spacious **8-column Quick Settings panel on the right**, with full tile editing support across all 8 columns.

![Dual Shade Dark Mode](docs/images/after-dual-dark.jpg)

### ✅ After — COS Tab Quick Panel (Light Mode)

Native Light Mode and system blur styling apply seamlessly across both panels.

![Dual Shade Light Mode](docs/images/after-dual-light.jpg)

---

## Landscape vs. Portrait

| Behavior | Landscape | Portrait |
| :--- | :--- | :--- |
| **Dual Shade (Left + Right)** | Enabled (Notification shade on left, 8-col QS on right) | Enabled (Notification shade on left, QS on right) |
| **Quick Panel Grid** | **8 columns** (supports adding large & small tiles) | **Stock 4 columns** |
| **Notification Layout** | Clean single-column notification card on left | Clean single-column notification card on left |
| **Master Switch** | Shared across both orientations | Shared across both orientations |

### Portrait Mode — Dual Shade

In portrait orientation, both panels remain accessible simultaneously with balanced left/right placement.

<p align="center">
  <img src="docs/images/after-portrait.jpg" alt="Dual Shade Portrait Mode" width="640" />
</p>

---

## Settings UI

Includes a tablet settings interface with a real-time preview canvas, **Master ON/OFF switch**, **Instant** vs. **Restart** badges, and a one-tap **Restart System UI** button.

![Settings UI Light Mode](docs/images/en/settings-light.png)

![Settings UI Dark Mode](docs/images/en/settings-dark.png)

---

## Features

- **Dual Shade (One-Pull Simultaneous View)**
  - Pull down from either side to open Notifications (left) and Quick Settings (right) together via `OplusPanelViewPagerController` / `OplusSeparateQSManager` hooks.
  - Prevents ColorOS anti-overlap auto-collapse and eliminates QS collapse flash when dismissing.
  - Supports collapsing both panels cleanly when swiping up on either side.
- **8-Column Landscape Quick Panel**
  - Expands `CellCalculatorManager` width and `GridInfoEntity` column count from 4 to **8 columns** in landscape.
  - Hooks `DataConvertorKt.mergeTwoCols` and `GridInfoEntity.getGridCol()` so large tiles (2x1 / 2x2) and small tiles can be added and arranged across all 8 columns in the editor.
- **Header & Tile Scaling**
  - Scales header action buttons (`1.3x`) and landscape round tiles (`1.2x`) when enabled.
- **Crash-Loop Safe Mode**
  - Automatically bypasses all hooks if `com.android.systemui` restarts 4+ times within 30 seconds.
  - Disabling the module cleanly restores your stock Quick Settings layout.

---

## Compatibility

| Item | Requirement |
| :--- | :--- |
| **Device** | Large-screen ColorOS 17 tablets (verified on Galaxy Tab S9 Ultra `SM-X916B` running ColorOS 17 port `OPD2514_17.0.0.101`) |
| **OS** | **ColorOS 17 (Android 17)** with `OplusPanelViewPagerController` |
| **Xposed Framework** | LSPosed / Vector (Xposed API 93+ with `xposedsharedprefs`) |
| **Target Scope** | `com.android.systemui` only |
| **Stock Prerequisite** | Enable **Split / Separate** notifications & quick settings in stock Quick Settings |

---

## Installation

1. Install the APK from [Releases](https://github.com/CyberK1911/COS-tab-quickpanel/releases) (or build from source below).
2. Open **LSPosed** or **Vector**, enable **COS Tab Quick Panel**, and ensure **System UI** (`com.android.systemui`) is checked.
3. Launch **COS Tab Quick Panel** and confirm the status card shows **Xposed preferences ready**.
4. Tap **Restart System UI** inside the app (or reboot / restart `com.android.systemui`).

### Safe Mode & Recovery
- If an OS update causes System UI crashes, **Crash-Loop Safe Mode** automatically activates after 4 restarts in 30 seconds and skips all hooks.
- You can also flip the **Master Switch** off in the app (or disable the module in LSPosed/Vector) and restart System UI to restore stock behavior immediately.

---

## Building from Source

Requires **JDK 17+** and **Android SDK (`compileSdk 35`)**.

```bash
# Debug APK
./gradlew assembleDebug

# Release APK (signed when keystore config is provided)
./gradlew assembleRelease
```

### Release Signing (Optional)

Create a gitignored `keystore.properties` file in the project root:

```properties
storeFile=/path/to/release.jks
storePassword=***
keyAlias=***
keyPassword=***
```

Or pass environment variables: `TABQP_KEYSTORE_PATH`, `TABQP_KEYSTORE_PASSWORD`, `TABQP_KEY_ALIAS`, `TABQP_KEY_PASSWORD`.

---

## Architecture

| Class | Responsibility |
| :--- | :--- |
| `MainHook` | Entry point, crash-loop safe mode guard, ColorOS 17 `OplusPanelViewPagerController` detection |
| `DualShade` | Simultaneous left/right shade coordination, left-aligned notification/QS constraints, anti-overlap & collapse-flash guards |
| `TwoColumn` | Safe notification layout guard (keeps clean single-column notifications on ColorOS 17 where `NotificationShelf.updateState` is absent) |
| `LandscapeArranger` | 8-column landscape grid sizing (`CellCalculatorManager`) and `GridInfoEntity` / `mergeTwoCols` hooks for tile placement |
| `HeaderButtons` | Scales header action buttons (`1.3x`) and landscape round tiles (`1.2x`) |
| `Prefs` / `SettingsActivity` / `DualShadePreviewView` | `xposedsharedprefs` bridge and tablet settings UI with live preview |

---

## Contributing

**Bug reports, feature ideas, translations, and Pull Requests are welcome!**

- **Bug Reports:** Please open an [Issue](https://github.com/CyberK1911/COS-tab-quickpanel/issues) with your **device model**, **ColorOS / Android version**, **LSPosed or Vector version**, steps to reproduce, and relevant `TabQP` module logs (please redact any personal info from screenshots/logs).
- **Pull Requests:** Feel free to open an issue first for larger layout/hook changes so we can align on design.

---

## Privacy & Security

- **100% Offline & Zero Permissions:** COS Tab Quick Panel declares **no Android permissions** (not even `INTERNET`), contains no analytics or tracking SDKs, and never reads, logs, or transmits notification content.
- **Minimal Root Scope:** Root (`su`) is requested only when you explicitly tap **Restart System UI** and confirm the prompt.
- Read the full policy in [PRIVACY.md](PRIVACY.md).

---

## License

Based on [oneui-tab-quickpanel](https://github.com/hyeok-yoo/oneui-tab-quickpanel) — Copyright © 2026 **Hyeok Yoo**.  
ColorOS 17 port maintained by **CyberK1911**.

Licensed under the **[GNU General Public License v3.0 (GPL-3.0)](LICENSE)**. You are free to use, study, modify, and share this project, provided that any redistributed or derivative work remains open-source under **GPL-3.0** with proper attribution. Incorporating this code into closed-source or proprietary software without complying with GPL-3.0 is prohibited.

---

## Disclaimer

This is an independent, unofficial open-source project and is **not affiliated with, endorsed by, or sponsored by OPPO, OnePlus, or Samsung Electronics**. Modifying System UI via Xposed is performed at your own risk; this software is provided *"as is"*, without warranty of any kind under GPL-3.0.
