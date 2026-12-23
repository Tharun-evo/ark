# Ark Android v1.0.0

First Android release of **Ark**, built by Tharun & Mohith, based on Aeri by grapedjuice (GPL-3.0).

## Highlights
- Powered by the Rust YouTube Music core (`ark-ffi`, `arm64-v8a`)
- Google account sign-in stored encrypted with Android Keystore
- Background playback with Media3 `MediaSessionService`, queue management, and lock screen / notification controls
- Home, Explore (India charts, Moods & genres, New releases), Search, and Library
- Liked Songs toggling, synced lyrics, and high-resolution artwork
- Cover-reactive moving backdrop (AGSL shader on Android 13+, animated gradient fallback) with cover-tinted accents and frosted-glass mini player
- Offline downloads in private app storage with foreground progress notification, Wi-Fi-only option, and offline playback
- In-app GitHub release update checker (`android-v*` tags)
