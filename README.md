# Jio Installer

Minimal, zero-setup Android / Android TV package installer that replaces blocked on-device `PackageInstaller` UIs (such as Jio STB's suppressed `InstallStart`) by installing `.apk`, `.apks`, `.apkm`, and `.xapk` packages directly over local Network ADB (`127.0.0.1:5555`).

## Features
- **Drop-in Installer Popup:** Registers for `VIEW`, `INSTALL_PACKAGE`, `SEND`, and `SEND_MULTIPLE` intents across `.apk`, `.apks`, `.apkm`, and `.xapk` bundles from file managers and browsers.
- **Zero Setup:** Automatically connects to local ADB (`service.adb.tcp.port` / `127.0.0.1:5555`) with mDNS (`NsdManager`) fallback. Only requires approving Android's standard *"Always allow from this computer"* RSA prompt once.
- **Smart Split-APK Selection:** Automatically chooses compatible ABI (`armeabi-v7a` / `arm64-v8a`), screen density, and locale splits inside `.apks`, `.xapk`, and ZIP-based `.apkm` bundles, and warns if a bundle lacks a compatible CPU ABI.
- **No Bloat / Optional Launcher Icon:** Only installs apps. Includes an optional TV/phone status screen to verify ADB connectivity and hide the launcher icon while keeping file-intent interception active.

## How It Works
On JioOS STB (`JMSB200A`), `/system/priv-app/PackageInstaller/PackageInstaller.apk` has `InstallStart.mSuppressAppInstall` hardcoded to `true`, immediately closing the stock install confirmation UI.

Jio Installer uses [`libadb-android`](https://github.com/MuntashirAkon/libadb-android) to authenticate over local TCP ADB (`uid=2000 shell`) and streams packages directly through Android's `pm install-create`, `pm install-write`, and `pm install-commit` session commands.

## Build
```bash
./gradlew assembleDebug testDebugUnitTest
```

## License
Licensed under **GPL-3.0-or-later**. See [LICENSE](LICENSE).
Inspired by the installer & ADB architecture of [MuntashirAkon/AppManager](https://github.com/MuntashirAkon/AppManager).
