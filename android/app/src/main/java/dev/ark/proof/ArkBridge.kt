package dev.ark.proof

/**
 * JNI bridge to `crates/ark-ffi` (libark_ffi.so).
 * Rust reuses `src/ytm.rs`, `src/innertube.rs`, `src/webmusic.rs`, and `src/jsc.rs` directly.
 */
object ArkBridge {
    init {
        System.loadLibrary("ark_ffi")
    }

    external fun init(dataDir: String)
    external fun setCookie(cookie: String)
    external fun searchSongs(query: String): String
    external fun resolveStream(videoId: String): String
}
