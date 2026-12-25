<div align="center">
  <img src="assets/icon/icon.png" alt="Ark app icon" width="96">
  <h1>Ark</h1>
  <p><strong>Ark, built by Tharun &amp; Mohith</strong></p>
  <p>Based on <a href="https://github.com/grapedjuice/ytm-rs">Aeri</a> by grapedjuice, GPL-3.0. Modified on 2026-12-23.</p>
  <p>See <a href="NOTICE.md">NOTICE.md</a> and <a href="LICENSE">LICENSE</a> for full license and copyright notices.</p>
</div>

## What is Ark

Ark is a native YouTube Music client for **Windows** and **Android** powered by a Rust core—no bundled browser, fast startup, synced lyrics, cover-reactive backgrounds, and offline downloads.

## Downloads

| Platform | Release | Asset |
| --- | --- | --- |
| **Windows** | [v1.0.0](https://github.com/Tharun-evo/ark/releases/tag/v1.0.0) | `ark-setup-1.0.0.exe` (with `ark-setup-1.0.0.exe.sig`) |
| **Android** (`arm64-v8a`) | [android-v1.0.4](https://github.com/Tharun-evo/ark/releases/tag/android-v1.0.4) | `ark-android-1.0.4-arm64-v8a.apk` |

## Installation

- **Windows**: Download and run `ark-setup-1.0.0.exe` from the [v1.0.0 release](https://github.com/Tharun-evo/ark/releases/tag/v1.0.0). It installs per-user without administrator access, and checks GitHub releases for Ed25519-signed updates.
- **Android**: Download and install `ark-android-1.0.4-arm64-v8a.apk` from the [android-v1.0.4 release](https://github.com/Tharun-evo/ark/releases/tag/android-v1.0.4) (Android 8.0+, `arm64-v8a`). Sign in with your Google account inside the app. Future updates are checked against `android-v*` releases.

## Building from source

Requires the [Rust toolchain](https://rustup.rs/).

### Windows

Install the MSVC C++ build tools, then run:

```powershell
cargo build --release
```

The executable is output to `target\release\ark.exe`.

### Android (`arm64-v8a`)

Requires Android SDK, NDK, JDK 21, and the `aarch64-linux-android` Rust target:

```powershell
# 1. Build the Rust FFI library in crates/ark-ffi with NDK clang & libclang
cargo build --manifest-path crates/ark-ffi/Cargo.toml --target aarch64-linux-android --release
New-Item -ItemType Directory -Force -Path android\app\src\main\jniLibs\arm64-v8a | Out-Null
Copy-Item crates\ark-ffi\target\aarch64-linux-android\release\libark_ffi.so android\app\src\main\jniLibs\arm64-v8a\libark_ffi.so -Force

# 2. Build the Android APK (requires Gradle 8.14.3)
cd android
gradle assembleRelease
```

`assembleRelease` produces an unsigned APK (`android\app\build\outputs\apk\release\app-release-unsigned.apk`) that must be signed (with `apksigner` or by setting `ARK_KEYSTORE_PATH`, `ARK_KEYSTORE_PASSWORD`, `ARK_KEY_ALIAS`, and `ARK_KEY_PASSWORD`) before installing.

## Credits

Ark, built by Tharun & Mohith. Based on [Aeri](https://github.com/grapedjuice/ytm-rs) by grapedjuice and its contributors, GPL-3.0.

Licensed under [GPL-3.0](LICENSE). Animated cover-reactive background adapted from Kawarp (MIT © Better Lyrics).
