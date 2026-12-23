//! Minimal Android FFI bridge for Ark (proof: search + signed-in/anonymous playback).
//! Reuses `src/innertube.rs`, `src/ytm.rs`, `src/ytmapi.rs`, `src/webmusic.rs`,
//! `src/jsc.rs`, and `src/locale.rs` directly via `#[path]` without copying or
//! modifying any Windows app file.

#![allow(dead_code, unused_imports, unused_variables)]

#[macro_export]
macro_rules! tr {
    ($key:expr $(, $($rest:tt)*)?) => {
        $key
    };
}

pub fn unix_ms() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .unwrap_or_default()
        .as_millis() as u64
}

pub fn unix_secs() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .unwrap_or_default()
        .as_secs()
}

mod shims;
pub use shims::{backend, hls, i18n, link, localzone, model, proxy, vault};

#[path = "../../../src/locale.rs"]
pub mod locale;

#[path = "../../../src/jsc.rs"]
pub mod jsc;

#[path = "../../../src/innertube.rs"]
pub mod innertube;

#[path = "../../../src/webmusic.rs"]
pub mod webmusic;

#[path = "../../../src/ytmapi.rs"]
pub mod ytmapi;

#[path = "../../../src/ytm.rs"]
pub mod ytm;

use std::path::PathBuf;
use std::sync::{Mutex, OnceLock};

use serde::Serialize;

#[derive(Serialize)]
pub struct TrackSummary {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub duration_secs: Option<u32>,
    pub thumbnail_url: Option<String>,
}

#[derive(Serialize)]
pub struct ResolvedStream {
    pub url: String,
    pub user_agent: String,
    pub size: u64,
    pub duration_ms: u64,
    pub opus: bool,
    pub itag: u32,
}

struct BridgeState {
    data_dir: PathBuf,
    api: ytmapi::Api,
    solver: jsc::Solver,
    session: Mutex<Option<webmusic::Session>>,
}

static STATE: OnceLock<BridgeState> = OnceLock::new();
static DATA_DIR: OnceLock<PathBuf> = OnceLock::new();

fn runtime() -> &'static tokio::runtime::Runtime {
    static RT: OnceLock<tokio::runtime::Runtime> = OnceLock::new();
    RT.get_or_init(|| {
        tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build()
            .expect("tokio runtime")
    })
}

pub fn init_data_dir(dir: &str) {
    let path = PathBuf::from(dir);
    let _ = std::fs::create_dir_all(&path);
    let _ = DATA_DIR.set(path);
}

fn state() -> &'static BridgeState {
    STATE.get_or_init(|| {
        let data_dir = DATA_DIR.get().cloned().unwrap_or_else(|| {
            let d = std::env::temp_dir().join("ark-ffi");
            let _ = std::fs::create_dir_all(&d);
            d
        });
        BridgeState {
            api: ytmapi::Api::new(&data_dir),
            solver: jsc::Solver::new(&data_dir),
            data_dir,
            session: Mutex::new(None),
        }
    })
}

/// Store the Google session cookie in memory only (never logged or persisted by Rust;
/// Kotlin encrypts it with Android Keystore). Pass empty string to sign out.
pub fn set_cookie(cookie: &str) {
    let st = state();
    let trimmed = cookie.trim();
    if trimmed.is_empty() {
        *st.session.lock().unwrap() = None;
        st.api.sign_out();
        return;
    }
    let session = webmusic::Session::new(trimmed.to_owned(), 0, None);
    let has_auth = session.has_auth_cookie();
    if has_auth {
        st.api.sign_in(session.clone());
        *st.session.lock().unwrap() = Some(session);
    } else {
        st.api.sign_out();
        *st.session.lock().unwrap() = None;
    }
}

pub fn search_songs_json(query: &str) -> anyhow::Result<String> {
    let st = state();
    let auth = st.session.lock().unwrap().is_some();
    let tracks = runtime().block_on(ytm::search_songs(&st.api, query, auth))?;
    let out: Vec<TrackSummary> = tracks
        .into_iter()
        .map(|t| {
            let thumbnail_url = model::pick(&t.thumbs, 226).map(str::to_owned);
            let artist = t.artist_line();
            TrackSummary {
                id: t.id,
                artist,
                title: t.title,
                duration_secs: t.duration,
                thumbnail_url,
            }
        })
        .collect();
    Ok(serde_json::to_string(&out)?)
}

/// Resolve a playable audio stream using the same order as the Windows app:
/// 1. Anonymous visionOS client with real `visitor_data` (retrying once with fresh visitor data).
/// 2. If signed in and visionOS fails (bot check / LOGIN_REQUIRED / Premium / age-restricted),
///    fall back to `webmusic::Session::audio_stream` + `jsc::Solver` (QuickJS).
pub fn resolve_stream_json(video_id: &str) -> anyhow::Result<String> {
    let st = state();
    let http = proxy::http();
    let session = st.session.lock().unwrap().clone();
    runtime().block_on(async {
        let vd = st.api.visitor_data(false).await.unwrap_or_default();
        let first = innertube::audio_stream(&http, video_id, &vd, innertube::Want::Play).await;
        let stream = match first {
            Ok(s) => Ok((s, innertube::UA)),
            Err(first_err) => {
                // Retry once with fresh visitor_data (matches Windows `visionos_stream`).
                let vd2 = st.api.visitor_data(true).await.unwrap_or_default();
                match innertube::audio_stream(&http, video_id, &vd2, innertube::Want::Play).await {
                    Ok(s) => Ok((s, innertube::UA)),
                    Err(second_err) => {
                        if let Some(sess) = session {
                            match sess.audio_stream(&http, &st.solver, video_id, innertube::Want::Play).await? {
                                webmusic::Audio::YouTube(s) => Ok((s, webmusic::UA)),
                                webmusic::Audio::Feed(f) => Ok((
                                    innertube::Stream {
                                        url: f.url,
                                        size: 0,
                                        duration_ms: f.duration_ms,
                                        loudness_db: None,
                                        opus: false,
                                        itag: 0,
                                        bitrate: None,
                                    },
                                    webmusic::UA,
                                )),
                            }
                        } else {
                            Err(second_err.context(format!("initial attempt: {first_err:#}")))
                        }
                    }
                }
            }
        }?;
        let (s, ua) = stream;
        Ok(serde_json::to_string(&ResolvedStream {
            url: s.url,
            user_agent: ua.to_owned(),
            size: s.size,
            duration_ms: s.duration_ms,
            opus: s.opus,
            itag: s.itag,
        })?)
    })
}

#[cfg(target_os = "android")]
mod android_jni {
    use jni::JNIEnv;
    use jni::objects::{JClass, JString};
    use jni::sys::jstring;

    fn into_jstring(env: JNIEnv, s: String) -> jstring {
        env.new_string(s).map(|j| j.into_raw()).unwrap_or(std::ptr::null_mut())
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_init(
        mut env: JNIEnv,
        _class: JClass,
        data_dir: JString,
    ) {
        if let Ok(d) = env.get_string(&data_dir) {
            let d: String = d.into();
            crate::init_data_dir(&d);
        }
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_setCookie(
        mut env: JNIEnv,
        _class: JClass,
        cookie: JString,
    ) {
        if let Ok(c) = env.get_string(&cookie) {
            let c: String = c.into();
            crate::set_cookie(&c);
        }
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_searchSongs(
        mut env: JNIEnv,
        _class: JClass,
        query: JString,
    ) -> jstring {
        let q: String = match env.get_string(&query) {
            Ok(s) => s.into(),
            Err(e) => return into_jstring(env, format!(r#"{{"error":{:?}}}"#, e.to_string())),
        };
        let out = crate::search_songs_json(&q)
            .unwrap_or_else(|e| serde_json::json!({ "error": format!("{e:#}") }).to_string());
        into_jstring(env, out)
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_resolveStream(
        mut env: JNIEnv,
        _class: JClass,
        video_id: JString,
    ) -> jstring {
        let id: String = match env.get_string(&video_id) {
            Ok(s) => s.into(),
            Err(e) => return into_jstring(env, format!(r#"{{"error":{:?}}}"#, e.to_string())),
        };
        let out = crate::resolve_stream_json(&id)
            .unwrap_or_else(|e| serde_json::json!({ "error": format!("{e:#}") }).to_string());
        into_jstring(env, out)
    }
}
