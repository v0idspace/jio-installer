<div align="center">

# Jio Installer

**Zero-setup Android / Android TV drop-in `PackageInstaller` replacement using on-demand loopback Network ADB (`127.0.0.1:5555`).**

[![Release](https://img.shields.io/github/v/release/v0idspace/jio-installer?color=2E7D32&label=Release)](https://github.com/v0idspace/jio-installer/releases)
[![APK Size](https://img.shields.io/badge/APK%20Size-1.01%20MiB-388E3C)](https://github.com/v0idspace/jio-installer/releases/tag/v1.0.0)
[![Min SDK](https://img.shields.io/badge/API-24%2B%20(Android%207.0%E2%80%9315)-informational)](app/build.gradle.kts)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF)](gradle/libs.versions.toml)
[![Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4)](gradle/libs.versions.toml)
[![License](https://img.shields.io/badge/License-GPL--3.0--or--later-blue.svg)](LICENSE)

*Built for locked-down Android TV / JioOS Set-Top Boxes (`JMSB200A` and similar firmware) where the stock package installer UI is suppressed.*

[Download v1.0.0 (1.01 MiB)](https://github.com/v0idspace/jio-installer/releases/tag/v1.0.0) · [Screenshots](#screenshots) · [Technical Architecture](#technical-architecture) · [Build & Verification](#build--verification)

</div>

---

## Overview

On JioFiber / JioAirFiber Android TV set-top boxes, `/system/priv-app/PackageInstaller/PackageInstaller.apk` (`com.android.packageinstaller`) hardcodes `InstallStart.mSuppressAppInstall = true`, causing every on-device install intent to exit immediately without showing UI. Clicking an `.apk`, `.apks`, `.apkm`, or `.xapk` in a file manager, browser, or downloader silently does nothing.

**Jio Installer** restores native click-to-install behavior with **zero setup**:

- Intercepts `VIEW`, `INSTALL_PACKAGE`, `SEND`, and `SEND_MULTIPLE` intents for `.apk`, `.apks`, `.apkm`, and `.xapk`.
- Connects automatically to local `adbd` (`127.0.0.1:5555`, reading `service.adb.tcp.port` with `NsdManager` mDNS fallback) using an on-device 2048-bit RSA keypair and self-signed X.509 certificate.
- Parses standalone APKs and split bundles in memory, auto-selects compatible `ABI` / `DENSITY` / `LOCALE` splits, and installs via `pm install-create`, `pm install-write`, and `pm install-commit`.
- Ships as an optimized **1.01 MiB** (`1,061,642` bytes) single-DEX universal release APK with an optional launcher icon toggle.

---

## Why Jio Installer Avoids Background Daemons (vs. Shizuku / Boot Scripts)

Because Jio STB keeps `127.0.0.1:5555` (`service.adb.tcp.port=5555`) open permanently across reboots, **Jio Installer doesn't need any `BOOT_COMPLETED` receiver or 24/7 background daemon at all**:

- **Zero idle footprint:** It isn't running until you click an `.apk` / `.apks` / `.apkm` / `.xapk`.
- **On-demand auth:** Android opens `InstallerActivity` in the foreground, it connects to `127.0.0.1:5555` for a few seconds to run `pm install-create` / `install-write` / `install-commit`, and disconnects when done.
- **No reboot races or killed services:** Unlike persistent Binder daemons, vendor memory optimizers (such as `JioMemoryManager` / `JioAppOptimizer`) cannot break subsequent installs by killing a background service.
- **Standalone:** Works directly with normal file managers, browsers, and stores (`ACTION_VIEW` / `ACTION_INSTALL_PACKAGE`) without requiring a companion daemon app.

---

## Screenshots

| ADB Status & Launcher Toggle | Single APK Prompt |
| :---: | :---: |
| ![Status Screen](docs/screenshots/status.png) | ![Single APK Confirmation](docs/screenshots/confirm-single.png) |

| Split Bundle Selector (`.apkm`) | Install Complete |
| :---: | :---: |
| ![Split Selector](docs/screenshots/splits-selector.png) | ![Install Complete](docs/screenshots/complete.png) |

<details>
<summary>Streaming progress view during chunked ADB write</summary>

![Streaming Progress](docs/screenshots/progress.png)

</details>

---

## Quick Start

1. Sideload `jio-installer-v1.0.0.apk` once via external ADB (`adb install jio-installer-v1.0.0.apk`).
2. Open **Jio Installer** once from your launcher (or click any `.apk` / `.apkm` in your file manager) and check **Always allow from this computer** + **ALLOW** on Android's one-time RSA authorization dialog.
3. Optional: flip **Show launcher icon** off inside the status screen to hide the drawer icon—intent interception for file managers and browsers remains active.

---

## Technical Architecture

### 1. Stock `PackageInstaller` Root Cause

Inspection of `/system/priv-app/PackageInstaller/PackageInstaller.apk` (`com.android.packageinstaller`, `JMSB200A`, Android 11) via `dexdump` shows:

- `com.android.packageinstaller.InstallStart.<init>()` sets `const/4 v0, 1` on boolean field `mSuppressAppInstall`.
- `InstallStart.onCreate()` branches directly to `finish()` when `mSuppressAppInstall == true`, exiting before parsing any URI or launching `PackageInstallerActivity`.
- Meanwhile, `adbd` runs with `service.adb.tcp.port=5555` (`uid=2000 shell`), retaining `INSTALL_PACKAGES`, `DELETE_PACKAGES`, and external storage read permissions.

### 2. End-to-End Execution Pipeline

```mermaid
flowchart LR
    A["File Manager / Browser<br/>ACTION_VIEW / INSTALL_PACKAGE / SEND"] --> B["InstallerActivity<br/>Intent & URI Queue"]
    B --> C{"URI Readable via<br/>ContentResolver / File?"}
    C -- Yes --> D["Copy to Session Cache"]
    C -- "EACCES (file:// on API 30+)" --> E["LocalAdbManager.pullFile()<br/>wc -c + exec:cat"]
    E --> D
    D --> F["BundleParser + AxmlManifestParser<br/>In-Memory Binary XML"]
    F --> G["SplitSelector<br/>Rank ABI / DPI / Locale Splits"]
    G --> H["InstallerDialogScreen<br/>TV D-Pad Confirmation"]
    H --> I["AdbSessionInstaller<br/>pm install-create → install-write → install-commit"]
```

### 3. Loopback ADB Transport & Session Protocol

```mermaid
sequenceDiagram
    participant App as Jio Installer (unprivileged uid)
    participant ADBD as Local adbd (127.0.0.1:5555, uid=2000)
    participant PM as PackageManagerService

    App->>App: Load/generate 2048-bit RSA + DER X.509 (SelfSignedX509Generator)
    App->>ADBD: TCP connect 127.0.0.1:service.adb.tcp.port (fallback: AdbMdns)
    ADBD-->>App: AUTH TOKEN (one-time user prompt -> persisted in /data/misc/adb/adb_keys)
    App->>ADBD: AUTH SIGNATURE -> CNXN
    App->>ADBD: shell:pm install-create -r -t [-d] -S <totalBytes>
    ADBD->>PM: Create staged install session
    ADBD-->>App: Success: created install session [<id>]
    loop Each selected base/split APK in 4096-byte chunks
        App->>ADBD: exec:pm install-write -S <splitSize> <id> <name> -
        ADBD->>PM: Stream APK payload
    end
    App->>ADBD: shell:pm install-commit <id>
    PM-->>App: Success | Failure [INSTALL_FAILED_*]
```

### 4. Implementation Notes & Optimizations

- **Chunked Stream Pacing (`4096` bytes):** [`AdbSessionInstaller.kt`](app/src/main/java/io/github/v0idspace/jioinstaller/installer/AdbSessionInstaller.kt) caps each `AdbStream.write()` to `4096` bytes so `libadb-android` waits cleanly for `OKAY` per packet without exceeding `MAX_PAYLOAD`.
- **`libadb-android` `3.1.1` EOF Workarounds:** [`LocalAdbManager.kt`](app/src/main/java/io/github/v0idspace/jioinstaller/adb/LocalAdbManager.kt) handles both `IOException("Stream closed.")` on remote `CLSE` and the `mPendingClose` race where `AdbStream.read()` can otherwise block indefinitely in `mReadQueue.wait()`.
- **Scoped Storage `file://` Fallback:** When legacy file managers pass `file:///sdcard/...` URIs that fail with `EACCES` on Android 11+, [`BundleParser.kt`](app/src/main/java/io/github/v0idspace/jioinstaller/apk/BundleParser.kt) pulls bytes via verified `wc -c` + `exec:cat` over local ADB.
- **Pure-JDK X.509 Cert Builder:** [`SelfSignedX509Generator.kt`](app/src/main/java/io/github/v0idspace/jioinstaller/adb/SelfSignedX509Generator.kt) encodes RFC 5280 v3 DER certificates via `SHA256withRSA`, removing `bcpkix` and `BouncyCastleProvider`.
- **Tiny Single-DEX Footprint (`1.01 MiB`):** Dropping `conscrypt-android` (`libadb-android` falls back to platform TLSv1.3 on API 29+), `bcpkix`, `material-icons-extended`, `core-ktx`, BouncyCastle `.properties`, non-`en` locale strings, and tightening R8 keeps cut the universal release APK from `26.84 MiB` (Debug) / `10.36 MiB` (Baseline R8) down to **`1,061,642` bytes** (`classes.dex`: `802,664 B`).

---

## Build & Verification

Requires **JDK 17** and Android SDK (`compileSdk 35`):

```bash
# Run unit tests & lint
./gradlew testDebugUnitTest lintDebug

# Build signed release APK
RELEASE_STORE_FILE=/path/to/keystore.jks \
RELEASE_STORE_PASSWORD=... \
RELEASE_KEY_ALIAS=... \
RELEASE_KEY_PASSWORD=... \
./gradlew assembleRelease
```

### Verification (`v1.0.0`)
- **Unit Tests:** `6/6` passing (`SelfSignedX509GeneratorTest`, `AxmlManifestParserTest`, `PmOutputParserTest`, `SplitSelectorTest`).
- **Lint:** `lintDebug` & `lintVitalRelease` (with Slack Compose Lint `1.4.2`) passed with 0 errors.
- **On-Device (`Jio JMSB200A`, Android 11, `armeabi-v7a`):** Verified the signed `1.01 MiB` release APK end-to-end—one-time RSA authorization (`127.0.0.1:5555`), launcher icon toggle, Scoped Storage `file://` pull, and multi-split `.apkm` session commit (`4 of 28 APKs`, `31 MB`).

---

## Attribution & License

- Architecture and local ADB session-install design adapted from **[MuntashirAkon/AppManager](https://github.com/MuntashirAkon/AppManager)** and **[MuntashirAkon/libadb-android](https://github.com/MuntashirAkon/libadb-android)**.
- Stock Package Installer iconography based on AOSP `PackageInstaller`.
- Licensed under **GPL-3.0-or-later** — see [LICENSE](LICENSE).
