package dev.ark.proof

/**
 * JNI bridge to `crates/ark-ffi` (libark_ffi.so).
 * Rust reuses `src/ytm.rs`, `src/innertube.rs`, `src/webmusic.rs`, `src/jsc.rs`, and `src/lyrics.rs` directly.
 */
object ArkBridge {
    init {
        System.loadLibrary("ark_ffi")
    }

    external fun init(dataDir: String)
    external fun setCookie(cookie: String)
    external fun setGuestMode(guest: Boolean)
    external fun searchSongs(query: String): String
    external fun homeFeed(params: String): String
    external fun explore(): String
    external fun moodPage(params: String): String
    external fun library(): String
    external fun openCollection(id: String, isAlbum: Boolean): String
    external fun fetchLyrics(videoId: String, title: String, artist: String, durationSecs: Int): String
    external fun setLike(videoId: String, like: Boolean): String
    external fun likedIds(): String
    external fun resolveStream(videoId: String): String
    external fun resolveStreamWithFallback(videoId: String, preferFallback: Boolean): String
    external fun resolveStreamStage(videoId: String, stage: Int): String
}
