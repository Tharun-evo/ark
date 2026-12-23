## Ark 1.0.0

- First standalone release of **Ark**, built by Tharun.
- Rebranded as Ark with its own installer, executable (`ark.exe`), and data folder, so it installs separately from Aeri.
- Removed upstream services (Listen Together relay, lyrics cache proxy, theme store, Discord invite/images, website links, and Ko-fi).
- Better Lyrics now connects directly without the upstream caching proxy.
- Added Ed25519 signature verification for automatic updates — unsigned or invalid updates are rejected.
- Updated the About page and update notifications with "Update now" and "Later" actions.
