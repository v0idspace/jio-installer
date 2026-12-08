<div align="center">

# Jio Installer

**Zero-setup Android / Android TV drop-in `PackageInstaller` replacement using loopback Network ADB (`127.0.0.1:5555`).**

[![Release](https://img.shields.io/github/v/release/v0idspace/jio-installer?color=2E7D32&label=Release)](https://github.com/v0idspace/jio-installer/releases)
[![APK Size](https://img.shields.io/badge/APK%20Size-1.01%20MiB%20(1%2C036.8%20KiB)-388E3C)](https://github.com/v0idspace/jio-installer/releases/tag/v1.0.0)
[![Min SDK](https://img.shields.io/badge/API-24%2B%20(Android%207.0%E2%80%9315)-informational)](app/build.gradle.kts)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0.21-7F52FF)](gradle/libs.versions.toml)
[![Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4)](gradle/libs.versions.toml)
[![License](https://img.shields.io/badge/License-GPL--3.0--or--later-blue.svg)](LICENSE)

*Built for locked-down Android TV / JioOS Set-Top Boxes (`JMSB200A` and similar firmware) where the system package installer UI is suppressed.*

[Download v1.0.0 (1.01 MiB)](https://github.com/v0idspace/jio-installer/releases/tag/v1.0.0) · [Technical Architecture](#technical-architecture) · [APK Optimization Metrics](#apk-size--optimization-metrics) · [Build & Verify](#build--verification)

</div>

---

## Overview

On JioFiber / JioAirFiber Android TV set-top boxes, `/system/priv-app/PackageInstaller/PackageInstaller.apk` (`com.android.packageinstaller`) hardcodes `InstallStart.mSuppressAppInstall = true`, causing every on-device APK install intent to exit silently without UI. Stock file managers, browsers, and downloaders appear broken whenever a user clicks an `.apk`, `.apks`, `.apkm`, or `.xapk` file.

**Jio Installer** restores standard click-to-install behavior with **zero manual configuration**:

- Intercepts `VIEW`, `INSTALL_PACKAGE`, `SEND`, and `SEND_MULTIPLE` intents for `.apk`, `.apks`, `.apkm`, and `.xapk`.
- Automatically authenticates over loopback Network ADB (`127.0.0.1:5555`, reading `service.adb.tcp.port` with `NsdManager` mDNS fallback) using an on-device 2048-bit RSA keypair and self-signed X.509 certificate.
- Parses standalone APKs and multi-APK bundles in memory, auto-selects compatible `ABI` / `DENSITY` / `LOCALE` splits, and streams payloads into Android's `PackageInstaller` session manager via `pm install-create`, `pm install-write`, and `pm install-commit`.
- Ships inside an optimized **1.01 MiB** (`1,061,642` bytes) single-DEX universal release APK with no bloat, no analytics, and an optional launcher icon toggle.

---

## Screenshots

| ADB Status & Launcher Toggle | Single APK Prompt |
| :---: | :---: |
| ![Status Screen](docs/screenshots/status.png) | ![Single APK Confirmation](docs/screenshots/confirm-single.png) |

| Split Bundle Selector (`.apkm`) | Streaming Install & Completion |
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
3. Optional: flip **Show launcher icon** off inside the status screen to keep the app drawer clean—intent interception for file managers and browsers stays active.

---

## Technical Architecture

### 1. Why Stock Installation Fails on JioSTB

Inspection of `/system/priv-app/PackageInstaller/PackageInstaller.apk` (`com.android.packageinstaller`, `JMSB200A`, Android 11) via `dexdump` shows:

- `com.android.packageinstaller.InstallStart.<init>()` sets `const/4 v0, 1` on boolean field `mSuppressAppInstall`.
- `InstallStart.onCreate()` branches directly to `finish()` when `mSuppressAppInstall == true`, terminating the install flow before parsing any URI or displaying confirmation UI.
- Meanwhile, `adbd` runs with `service.adb.tcp.port=5555` enabled at boot (`uid=2000 shell`), which holds `INSTALL_PACKAGES`, `DELETE_PACKAGES`, and full external storage read privileges.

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

### 3. Loopback ADB Transport, Auth & Protocol Edge Cases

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

Key engineering details inside [`LocalAdbManager.kt`](app/src/main/java/io/github/v0idspace/jioinstaller/adb/LocalAdbManager.kt) and [`AdbSessionInstaller.kt`](app/src/main/java/io/github/v0idspace/jioinstaller/installer/AdbSessionInstaller.kt):

- **Minimal ADB Chunking (`4096` bytes):** `libadb-android`'s `AdbStream.write()` batches packets without pacing against `MAX_PAYLOAD` if a write exceeds `maxData`. Keeping write buffers capped at `4096` bytes guarantees one `WRTE`/`OKAY` round-trip per chunk.
- **Workaround for `libadb-android` `3.1.1` EOF Bugs:**
  1. `AdbStream.read()` throws `IOException("Stream closed.")` on normal remote `CLSE` while waiting for data.
  2. If `CLSE` arrives while unread chunks remain in `mReadQueue`, `notifyClose(true)` sets `mPendingClose = true` while leaving `mIsClosed = false`; once the reader drains the queue, a subsequent `read()` blocks forever in `mReadQueue.wait()`. `LocalAdbManager.readOrEof()` inspects `mPendingClose` alongside `stream.available() == 0` and maps `"Stream closed"` to clean EOF.
- **Scoped Storage `file://` Bypass:** Older TV file managers and browsers still emit `file:///sdcard/...` URIs, which throw `EACCES` on Android 11+ (`targetSdk 35`). `BundleParser` automatically falls back to `LocalAdbManager.pullFile()`, validating exact byte count via `wc -c` before streaming via `exec:cat`.
- **Pure-JDK X.509 Certificate Builder ([`SelfSignedX509Generator.kt`](app/src/main/java/io/github/v0idspace/jioinstaller/adb/SelfSignedX509Generator.kt)):** Generates a valid RFC 5280 X.509 v3 DER certificate signed with `SHA256withRSA` directly using `java.security.Signature` and `CertificateFactory`, eliminating the entire `bcpkix` library.
- **Binary AXML & Split Heuristic ([`AxmlManifestParser.kt`](app/src/main/java/io/github/v0idspace/jioinstaller/apk/AxmlManifestParser.kt), [`SplitSelector.kt`](app/src/main/java/io/github/v0idspace/jioinstaller/apk/SplitSelector.kt)):** Parses binary `AndroidManifest.xml` headers across nested APKs without invoking `aapt`, selecting one best-matching ABI (`Build.SUPPORTED_ABIS` preference order), closest density bucket (`densityDpi`), and active locales. Flags ABI-incompatible bundles before transfer and surfaces one-click **Uninstall & Install** on `INSTALL_FAILED_UPDATE_INCOMPATIBLE`.

---

## Code Utilization

The entire production codebase spans **2,727 lines of Kotlin across 13 source files** (plus 220 lines of JUnit tests across 4 files and 144 lines of XML resources across 14 files):

```mermaid
pie showData
    title Production Kotlin LOC by Layer (2,727 lines total)
    "UI & TV D-Pad Dialog (ui/)" : 1090
    "APK/Bundle & AXML Parsing (apk/)" : 867
    "Loopback ADB & X.509 Auth (adb/)" : 473
    "PM Session Installer (installer/)" : 297
```

| Module / Layer | Files | Lines | Share | Primary Responsibilities |
| :--- | :---: | :---: | :---: | :--- |
| [`ui/`](app/src/main/java/io/github/v0idspace/jioinstaller/ui) | 5 | 1,090 | 40.0% | `InstallerActivity`, `StatusActivity`, `InstallerViewModel` (intent queue & lifecycle), Compose TV D-pad UI, Material 3 theme |
| [`apk/`](app/src/main/java/io/github/v0idspace/jioinstaller/apk) | 4 | 867 | 31.8% | `AxmlManifestParser`, `BundleParser` (`.apk`/`.apks`/`.apkm`/`.xapk` + `.obb`), `SplitSelector`, `PackageBundle` |
| [`adb/`](app/src/main/java/io/github/v0idspace/jioinstaller/adb) | 2 | 473 | 17.3% | `LocalAdbManager` (`127.0.0.1` + `AdbMdns`, RSA auth, `exec:cat` pull, `mPendingClose` fix), `SelfSignedX509Generator` |
| [`installer/`](app/src/main/java/io/github/v0idspace/jioinstaller/installer) | 2 | 297 | 10.9% | `AdbSessionInstaller` (`pm install-create/write/commit/abandon`), `PmOutputParser` |
| [`test/`](app/src/test/java/io/github/v0idspace/jioinstaller) | 4 | 220 | — | `SelfSignedX509GeneratorTest`, `AxmlManifestParserTest`, `PmOutputParserTest`, `SplitSelectorTest` |
| [`res/`](app/src/main/res) | 14 | 144 | — | Vector launcher/icon drawables (`#388E3C` AOSP green), TV banner, strings, transparent dialog theme |

---

## APK Size & Optimization Metrics

By removing runtime Conscrypt JNI binaries (since `libadb-android` falls back to Android's platform TLSv1.3 on API 29+ and local TCP ADB needs no TLS), replacing `bcpkix` certificate generation with pure-JDK ASN.1 DER encoding, replacing `material-icons-extended` with inline 24dp vector drawables, excluding unused BouncyCastle Picnic `.bin.properties` tables, restricting `resourceConfigurations` to `en`, and tightening R8 rules, the universal release APK dropped **96.2% vs Debug** and **90.2% vs Baseline R8**:

```mermaid
xychart-beta
    title "APK Footprint Reduction (MiB)"
    x-axis ["Debug Build", "Baseline R8", "Optimized v1.0.0"]
    y-axis "Size (MiB)" 0 --> 30
    bar [26.84, 10.36, 1.01]
```

| Build Stage | Total Bytes | Size | DEX Files | What Was Removed / Optimized |
| :--- | :---: | :---: | :---: | :--- |
| **Debug (`assembleDebug`)** | `28,147,889` | `26.84 MiB` | 9 | Unminified Compose, debug symbols, 4-ABI Conscrypt, BouncyCastle, `material-icons-extended` |
| **Baseline R8 (`assembleRelease`)** | `10,858,565` | `10.36 MiB` | 1 | R8 shrinking + resource shrinking (still carried `8.16 MB` `libconscrypt_jni.so` & `1.24 MB` `.bin.properties`) |
| **Optimized `v1.0.0` Release** | **`1,061,642`** | **`1.01 MiB`** | **1** | Removed `conscrypt-android`, `bcpkix`, `core-ktx`, `material-icons-extended`, `ui-tooling-preview`, `JioInstallerApp`, `BuildConfig`, VCS/dependency metadata, `.kotlin_builtins`, BouncyCastle `.properties`, non-`en` locales, and tightened R8 rules |

### `v1.0.0` Universal APK Internal Breakdown (`1,061,642` bytes)

```mermaid
pie showData
    title Release APK Composition (1,061,642 bytes total)
    "classes.dex (Single DEX)" : 802664
    "Native Libs (4 ABIs)" : 171756
    "ZIP Headers & v2/v3 Signing Block" : 66791
    "Resources, Assets & Manifest" : 20431
```

| Artifact / Section | Compressed Size | Notes |
| :--- | :---: | :--- |
| `classes.dex` | `802,664 B` (`783.9 KiB`) | `1` DEX file: `11,625` methods, `2,129` classes, `6,844` fields, `8,149` strings |
| `lib/` (all 4 ABIs) | `171,756 B` (`167.7 KiB`) | `x86` (`51,440 B`), `x86_64` (`45,888 B`), `arm64-v8a` (`38,288 B`), `armeabi-v7a` (`36,140 B`) |
| `resources.arsc` | `9,556 B` (`9.3 KiB`) | Shrunk with `isShrinkResources = true` and `resourceConfigurations += "en"` |
| `res/` | `4,078 B` (`4.0 KiB`) | Vector drawables & XML themes/adaptive icons only |
| `assets/dexopt/` | `3,759 B` (`3.7 KiB`) | Baseline ART profile for fast cold start |
| `META-INF/` + `AndroidManifest.xml` | `6,796 B` (`6.6 KiB`) | Signed with APK Signature Scheme v2/v3 only (`enableV1Signing = false`) |

---

## Build & Verification

Requires **JDK 17** and Android SDK (`compileSdk 35`):

```bash
# Run unit tests & lint
./gradlew testDebugUnitTest lintDebug

# Build unsigned release APK
./gradlew assembleRelease

# Build signed release APK
RELEASE_STORE_FILE=/path/to/keystore.jks \
RELEASE_STORE_PASSWORD=... \
RELEASE_KEY_ALIAS=... \
RELEASE_KEY_PASSWORD=... \
./gradlew assembleRelease
```

### Verification Summary (`v1.0.0`)
- **Unit Tests:** `6/6` passed (`SelfSignedX509GeneratorTest`, `AxmlManifestParserTest`, `PmOutputParserTest`, `SplitSelectorTest`), 0 failures, 0 skipped.
- **Static Checks:** `lintDebug` & `lintVitalRelease` (including Slack Compose Lint `1.4.2`) passed with 0 errors.
- **Live Hardware Test (`Jio JMSB200A`, Android 11, `armeabi-v7a`):** Verified the signed `1.01 MiB` release APK end-to-end—RSA key authorization (`127.0.0.1:5555`), launcher alias visibility toggle, Scoped Storage `file://` fallback via `exec:cat`, and multi-split `.apkm` installation (`4 of 28 APKs`, `31 MB`) committed via `pm install-commit`.

---

## Attribution & License

- Architecture and local ADB session-install design adapted from **[MuntashirAkon/AppManager](https://github.com/MuntashirAkon/AppManager)** and **[MuntashirAkon/libadb-android](https://github.com/MuntashirAkon/libadb-android)**.
- Stock Package Installer iconography based on AOSP `PackageInstaller`.
- Licensed under **GPL-3.0-or-later** — see [LICENSE](LICENSE).
