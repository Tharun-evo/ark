//! Android FFI bridge for Ark.
//! Reuses `src/innertube.rs`, `src/ytm.rs`, `src/ytmapi.rs`, `src/webmusic.rs`,
//! `src/jsc.rs`, `src/lyrics.rs`, `src/lyrics_cache.rs`, and `src/locale.rs`
//! directly via `#[path]` without copying or modifying any Windows app file.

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
pub use shims::{backend, cache, hls, i18n, link, localzone, model, proxy, turnstile, vault};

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

#[path = "../../../src/lyrics_cache.rs"]
pub mod lyrics_cache;

#[path = "../../../src/lyrics.rs"]
pub mod lyrics;

use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Mutex, OnceLock};

use serde::Serialize;

#[derive(Serialize)]
pub struct TrackSummary {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub duration_secs: Option<u32>,
    pub thumbnail_url: Option<String>,
    pub hi_res_thumbnail_url: Option<String>,
}

#[derive(Serialize)]
pub struct CardSummary {
    pub id: String,
    pub is_album: bool,
    pub title: String,
    pub subtitle: String,
    pub thumbnail_url: Option<String>,
}

#[derive(Serialize)]
pub struct HomeShelfSummary {
    pub title: String,
    pub tracks: Vec<TrackSummary>,
    pub cards: Vec<CardSummary>,
}

#[derive(Serialize)]
pub struct ChipOut {
    pub title: String,
    pub params: Option<String>,
    pub selected: bool,
}

#[derive(Serialize)]
pub struct HomePageOut {
    pub chips: Vec<ChipOut>,
    pub shelves: Vec<HomeShelfSummary>,
}

#[derive(Serialize)]
pub struct MoodOut {
    pub title: String,
    pub params: String,
    pub color: u32,
}

#[derive(Serialize)]
pub struct ExploreOut {
    pub top_tracks: Vec<TrackSummary>,
    pub new_releases: Vec<CardSummary>,
    pub playlists: Vec<CardSummary>,
    pub moods: Vec<MoodOut>,
}

#[derive(Serialize)]
pub struct LibrarySummary {
    pub playlists: Vec<CardSummary>,
    pub albums: Vec<CardSummary>,
}

#[derive(Serialize)]
pub struct CollectionSummary {
    pub id: String,
    pub title: String,
    pub subtitle: String,
    pub thumbnail_url: Option<String>,
    pub tracks: Vec<TrackSummary>,
}

#[derive(Serialize)]
pub struct ResolvedStream {
    pub url: String,
    pub user_agent: String,
    pub client: String,
    pub size: u64,
    pub duration_ms: u64,
    pub opus: bool,
    pub itag: u32,
}

#[derive(Serialize)]
pub struct LyricLineOut {
    pub start_ms: i32,
    pub dur_ms: i32,
    pub text: String,
    pub instrumental: bool,
}

#[derive(Serialize)]
pub struct LyricsOut {
    pub synced: bool,
    pub lines: Vec<LyricLineOut>,
}

struct BridgeState {
    data_dir: PathBuf,
    api: ytmapi::Api,
    solver: jsc::Solver,
    lyrics: lyrics::Client,
    session: Mutex<Option<webmusic::Session>>,
    guest_mode: AtomicBool,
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
        let api = ytmapi::Api::new(&data_dir);
        api.set_locale(locale::Locale { hl: "en", gl: "IN" });
        BridgeState {
            api,
            solver: jsc::Solver::new(&data_dir),
            lyrics: lyrics::Client::new(proxy::http(), &data_dir),
            data_dir,
            session: Mutex::new(None),
            guest_mode: AtomicBool::new(false),
        }
    })
}

fn track_summary(t: model::Track) -> TrackSummary {
    let thumbnail_url = model::pick(&t.thumbs, 226).map(|u| model::sized(u, 240));
    let hi_res_thumbnail_url = model::pick(&t.thumbs, 544).map(|u| model::sized(u, 800));
    let artist = t.artist_line();
    TrackSummary {
        id: t.id,
        artist,
        title: t.title,
        duration_secs: t.duration,
        thumbnail_url,
        hi_res_thumbnail_url,
    }
}

fn card_summary(c: model::Card) -> Option<CardSummary> {
    let (id, is_album) = match c.target {
        model::Target::Album(id) => (id, true),
        model::Target::Playlist(id) => (id, false),
        _ => return None,
    };
    let thumbnail_url = model::pick(&c.thumbs, 300).map(str::to_owned);
    Some(CardSummary {
        id,
        is_album,
        title: c.title,
        subtitle: c.subtitle,
        thumbnail_url,
    })
}

pub fn set_guest_mode(guest: bool) {
    let st = state();
    st.guest_mode.store(guest, Ordering::Relaxed);
    if guest {
        *st.session.lock().unwrap() = None;
        st.api.sign_out();
    }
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
    if session.has_auth_cookie() {
        st.guest_mode.store(false, Ordering::Relaxed);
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
    let out: Vec<TrackSummary> = tracks.into_iter().map(track_summary).collect();
    Ok(serde_json::to_string(&out)?)
}

fn convert_shelves(shelves: Vec<model::Shelf>) -> Vec<HomeShelfSummary> {
    shelves
        .into_iter()
        .filter_map(|s| {
            let (tracks, cards) = match s.kind {
                model::ShelfKind::Songs { tracks, .. } => (tracks.into_iter().map(track_summary).collect(), Vec::new()),
                model::ShelfKind::Cards(cs) => {
                    let mut tracks = Vec::new();
                    let mut cards = Vec::new();
                    for c in cs {
                        match c.target {
                            model::Target::Song(t) => tracks.push(track_summary(t)),
                            _ => {
                                if let Some(csum) = card_summary(c) {
                                    cards.push(csum);
                                }
                            }
                        }
                    }
                    (tracks, cards)
                }
            };
            if tracks.is_empty() && cards.is_empty() {
                None
            } else {
                Some(HomeShelfSummary { title: s.title, tracks, cards })
            }
        })
        .collect()
}

pub fn home_feed_json(params: Option<&str>) -> anyhow::Result<String> {
    let st = state();
    let auth = st.session.lock().unwrap().is_some();
    let page = runtime().block_on(ytm::home(&st.api, params, auth, false))?;
    let chips = page
        .chips
        .into_iter()
        .map(|c| ChipOut {
            title: c.title,
            params: c.params,
            selected: c.selected,
        })
        .collect();
    let shelves = convert_shelves(page.shelves);
    Ok(serde_json::to_string(&HomePageOut { chips, shelves })?)
}

pub fn explore_json() -> anyhow::Result<String> {
    let st = state();
    st.api.set_locale(locale::Locale { hl: "en", gl: "IN" });
    let auth = st.session.lock().unwrap().is_some();
    let (charts_res, moods_res, releases_res) = runtime().block_on(async {
        tokio::join!(
            ytm::charts(&st.api),
            ytm::moods(&st.api, auth),
            ytm::new_albums(&st.api, auth),
        )
    });
    let charts = charts_res?;
    let mut top_tracks: Vec<TrackSummary> = charts.top.into_iter().map(track_summary).collect();
    let playlists: Vec<CardSummary> = charts.playlists.into_iter().filter_map(card_summary).collect();
    // If IN charts returns playlist cards without inline tracks, load the first chart playlist's songs.
    if top_tracks.is_empty()
        && let Some(first) = playlists.first()
        && let Ok(col) = runtime().block_on(ytm::playlist(&st.api, &first.id, auth, Some(20)))
    {
        top_tracks = col.tracks.into_iter().map(track_summary).collect();
    }
    let moods = moods_res
        .unwrap_or_default()
        .into_iter()
        .flat_map(|g| g.moods)
        .map(|m| MoodOut {
            title: m.title,
            params: m.params,
            color: m.color,
        })
        .collect();
    let new_releases = releases_res
        .unwrap_or_default()
        .into_iter()
        .filter_map(card_summary)
        .collect();
    Ok(serde_json::to_string(&ExploreOut {
        top_tracks,
        new_releases,
        playlists,
        moods,
    })?)
}

pub fn set_like_json(video_id: &str, like: bool) -> anyhow::Result<String> {
    let st = state();
    anyhow::ensure!(
        !st.guest_mode.load(Ordering::Relaxed) && st.session.lock().unwrap().is_some(),
        "Sign in to like songs"
    );
    runtime().block_on(ytm::set_like(&st.api, video_id, like))?;
    Ok(serde_json::json!({ "liked": like }).to_string())
}

pub fn liked_ids_json() -> anyhow::Result<String> {
    let st = state();
    if st.guest_mode.load(Ordering::Relaxed) || st.session.lock().unwrap().is_none() {
        return Ok("[]".to_owned());
    }
    let col = runtime().block_on(ytm::playlist(&st.api, ytm::LIBRARY_SONGS, true, Some(200)))?;
    let ids: Vec<String> = col.tracks.into_iter().map(|t| t.id).collect();
    Ok(serde_json::to_string(&ids)?)
}

pub fn mood_page_json(params: &str) -> anyhow::Result<String> {
    let st = state();
    let auth = st.session.lock().unwrap().is_some();
    let page = runtime().block_on(ytm::mood(&st.api, params, auth))?;
    Ok(serde_json::to_string(&convert_shelves(page.shelves))?)
}

pub fn library_json() -> anyhow::Result<String> {
    let st = state();
    if st.guest_mode.load(Ordering::Relaxed) || st.session.lock().unwrap().is_none() {
        return Ok(serde_json::to_string(&LibrarySummary {
            playlists: Vec::new(),
            albums: Vec::new(),
        })?);
    }
    let (playlists, albums) = runtime().block_on(async {
        let (p, a) = tokio::join!(ytm::saved_playlists(&st.api), ytm::saved_albums(&st.api));
        (p.unwrap_or_default(), a.unwrap_or_default())
    });
    Ok(serde_json::to_string(&LibrarySummary {
        playlists: playlists.into_iter().filter_map(card_summary).collect(),
        albums: albums.into_iter().filter_map(card_summary).collect(),
    })?)
}

pub fn open_collection_json(id: &str, is_album: bool) -> anyhow::Result<String> {
    let st = state();
    let auth = st.session.lock().unwrap().is_some();
    let col = runtime().block_on(async {
        if is_album {
            ytm::album(&st.api, id).await
        } else {
            ytm::playlist(&st.api, id, auth, Some(100)).await
        }
    })?;
    Ok(serde_json::to_string(&CollectionSummary {
        id: col.id,
        title: col.title,
        subtitle: col.subtitle,
        thumbnail_url: model::pick(&col.thumbs, 400).map(str::to_owned),
        tracks: col.tracks.into_iter().map(track_summary).collect(),
    })?)
}

pub fn fetch_lyrics_json(video_id: &str, title: &str, artist: &str, duration_secs: Option<u32>) -> anyhow::Result<String> {
    let st = state();
    let tmp_track = model::Track {
        id: video_id.to_owned(),
        title: title.to_owned(),
        artists: if artist.is_empty() {
            Vec::new()
        } else {
            vec![model::Link { name: artist.to_owned(), id: None }]
        },
        duration: duration_secs,
        ..Default::default()
    };
    let (bare_song, main_artist) = ytm::lyrics_names(&tmp_track);
    let q = lyrics::Query {
        video_id,
        song: title,
        artist,
        album: None,
        duration: duration_secs,
        bare_song: &bare_song,
        main_artist: &main_artist,
    };
    let set = runtime().block_on(st.lyrics.fetch(&q, async { Ok(None) }))?;
    let chosen = set
        .sources
        .iter()
        .find(|l| lyrics::usable(l) && l.sync != lyrics::Sync::None)
        .or_else(|| set.sources.iter().find(|l| lyrics::usable(l)));
    let out = match chosen {
        Some(l) => LyricsOut {
            synced: l.sync != lyrics::Sync::None,
            lines: l
                .lines
                .iter()
                .map(|ln| LyricLineOut {
                    start_ms: ln.start,
                    dur_ms: ln.dur,
                    text: lyrics::line_words(ln),
                    instrumental: ln.instrumental,
                })
                .collect(),
        },
        None => LyricsOut { synced: false, lines: Vec::new() },
    };
    Ok(serde_json::to_string(&out)?)
}

async fn resolve_via_webmusic(
    http: &reqwest::Client,
    solver: &jsc::Solver,
    sess: &webmusic::Session,
    video_id: &str,
) -> anyhow::Result<(innertube::Stream, &'static str, &'static str)> {
    match sess.audio_stream(http, solver, video_id, innertube::Want::Play).await? {
        webmusic::Audio::YouTube(s) => Ok((s, webmusic::UA, "WEB_REMIX")),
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
            "WEB_REMIX (feed)",
        )),
    }
}

/// Resolve a playable audio stream using multi-stage fallback matching Windows:
/// - stage 0: visionOS -> fresh visitorData visionOS -> WEB_REMIX -> iOS Producer
/// - stage 1 (first 403 fallback): iOS Producer -> WEB_REMIX -> visionOS
/// - stage >= 2 (second 403 fallback): WEB_REMIX -> iOS Producer -> visionOS
pub fn resolve_stream_stage_json(video_id: &str, stage: u8) -> anyhow::Result<String> {
    let st = state();
    let http = proxy::http();
    let session = st.session.lock().unwrap().clone();
    runtime().block_on(async {
        let vd = st.api.visitor_data(stage > 0).await.unwrap_or_default();
        let stream: anyhow::Result<(innertube::Stream, &str, &str)> = match stage {
            1 => match innertube::ios_producer_audio_stream(&http, video_id, &vd).await {
                Ok(s) => Ok((s, innertube::IOS_PRODUCER_UA, "iOS Producer (stage 1)")),
                Err(ios_err) => {
                    if let Some(sess) = session.as_ref() {
                        match resolve_via_webmusic(&http, &st.solver, sess, video_id).await {
                            Ok((s, ua, _)) => Ok((s, ua, "WEB_REMIX (stage 1)")),
                            Err(web_err) => Err(ios_err.context(format!("WEB_REMIX fallback: {web_err:#}"))),
                        }
                    } else {
                        match innertube::audio_stream(&http, video_id, &vd, innertube::Want::Play).await {
                            Ok(s) => Ok((s, innertube::UA, "visionOS (stage 1)")),
                            Err(vis_err) => Err(ios_err.context(format!("visionOS fallback: {vis_err:#}"))),
                        }
                    }
                }
            },
            s if s >= 2 => {
                if let Some(sess) = session.as_ref() {
                    match resolve_via_webmusic(&http, &st.solver, sess, video_id).await {
                        Ok((s, ua, _)) => Ok((s, ua, "WEB_REMIX (stage 2)")),
                        Err(web_err) => match innertube::ios_producer_audio_stream(&http, video_id, &vd).await {
                            Ok(s) => Ok((s, innertube::IOS_PRODUCER_UA, "iOS Producer (stage 2)")),
                            Err(ios_err) => Err(web_err.context(format!("iOS Producer fallback: {ios_err:#}"))),
                        },
                    }
                } else {
                    match innertube::ios_producer_audio_stream(&http, video_id, &vd).await {
                        Ok(s) => Ok((s, innertube::IOS_PRODUCER_UA, "iOS Producer (stage 2)")),
                        Err(ios_err) => match innertube::audio_stream(&http, video_id, &vd, innertube::Want::Play).await {
                            Ok(s) => Ok((s, innertube::UA, "visionOS (stage 2)")),
                            Err(vis_err) => Err(ios_err.context(format!("visionOS fallback: {vis_err:#}"))),
                        },
                    }
                }
            }
            _ => {
                let first = innertube::audio_stream(&http, video_id, &vd, innertube::Want::Play).await;
                match first {
                    Ok(s) => Ok((s, innertube::UA, "visionOS")),
                    Err(first_err) => {
                        let vd2 = st.api.visitor_data(true).await.unwrap_or_default();
                        match innertube::audio_stream(&http, video_id, &vd2, innertube::Want::Play).await {
                            Ok(s) => Ok((s, innertube::UA, "visionOS (fresh visitorData)")),
                            Err(second_err) => {
                                if let Some(sess) = session.as_ref() {
                                    match resolve_via_webmusic(&http, &st.solver, sess, video_id).await {
                                        Ok(res) => Ok(res),
                                        Err(web_err) => match innertube::ios_producer_audio_stream(&http, video_id, &vd2).await {
                                            Ok(s) => Ok((s, innertube::IOS_PRODUCER_UA, "iOS Producer")),
                                            Err(_) => Err(web_err),
                                        },
                                    }
                                } else {
                                    match innertube::ios_producer_audio_stream(&http, video_id, &vd2).await {
                                        Ok(s) => Ok((s, innertube::IOS_PRODUCER_UA, "iOS Producer")),
                                        Err(_) => Err(second_err.context(format!("initial attempt: {first_err:#}"))),
                                    }
                                }
                            }
                        }
                    }
                }
            }
        };
        let (s, ua, client) = stream?;
        Ok(serde_json::to_string(&ResolvedStream {
            url: s.url,
            user_agent: ua.to_owned(),
            client: client.to_owned(),
            size: s.size,
            duration_ms: s.duration_ms,
            opus: s.opus,
            itag: s.itag,
        })?)
    })
}

pub fn resolve_stream_with_fallback_json(video_id: &str, prefer_fallback: bool) -> anyhow::Result<String> {
    resolve_stream_stage_json(video_id, if prefer_fallback { 1 } else { 0 })
}

pub fn resolve_stream_json(video_id: &str) -> anyhow::Result<String> {
    resolve_stream_with_fallback_json(video_id, false)
}

#[cfg(target_os = "android")]
mod android_jni {
    use jni::JNIEnv;
    use jni::objects::{JClass, JString};
    use jni::sys::{jboolean, jint, jstring};

    fn into_jstring(env: JNIEnv, s: String) -> jstring {
        env.new_string(s).map(|j| j.into_raw()).unwrap_or(std::ptr::null_mut())
    }

    fn get_str(env: &mut JNIEnv, s: &JString) -> anyhow::Result<String> {
        Ok(env.get_string(s)?.into())
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_init(mut env: JNIEnv, _class: JClass, data_dir: JString) {
        if let Ok(d) = get_str(&mut env, &data_dir) {
            crate::init_data_dir(&d);
        }
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_setCookie(mut env: JNIEnv, _class: JClass, cookie: JString) {
        if let Ok(c) = get_str(&mut env, &cookie) {
            crate::set_cookie(&c);
        }
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_setGuestMode(_env: JNIEnv, _class: JClass, guest: jboolean) {
        crate::set_guest_mode(guest != 0);
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_searchSongs(mut env: JNIEnv, _class: JClass, query: JString) -> jstring {
        let out = match get_str(&mut env, &query) {
            Ok(q) => crate::search_songs_json(&q).unwrap_or_else(|e| serde_json::json!({ "error": format!("{e:#}") }).to_string()),
            Err(e) => serde_json::json!({ "error": format!("{e:#}") }).to_string(),
        };
        into_jstring(env, out)
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_homeFeed(
        mut env: JNIEnv,
        _class: JClass,
        params: JString,
    ) -> jstring {
        let p = get_str(&mut env, &params).ok().filter(|s| !s.is_empty());
        let out = crate::home_feed_json(p.as_deref())
            .unwrap_or_else(|e| serde_json::json!({ "error": format!("{e:#}") }).to_string());
        into_jstring(env, out)
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_explore(env: JNIEnv, _class: JClass) -> jstring {
        let out = crate::explore_json()
            .unwrap_or_else(|e| serde_json::json!({ "error": format!("{e:#}") }).to_string());
        into_jstring(env, out)
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_moodPage(
        mut env: JNIEnv,
        _class: JClass,
        params: JString,
    ) -> jstring {
        let out = match get_str(&mut env, &params) {
            Ok(p) => crate::mood_page_json(&p)
                .unwrap_or_else(|e| serde_json::json!({ "error": format!("{e:#}") }).to_string()),
            Err(e) => serde_json::json!({ "error": format!("{e:#}") }).to_string(),
        };
        into_jstring(env, out)
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_library(env: JNIEnv, _class: JClass) -> jstring {
        let out = crate::library_json().unwrap_or_else(|e| serde_json::json!({ "error": format!("{e:#}") }).to_string());
        into_jstring(env, out)
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_openCollection(
        mut env: JNIEnv,
        _class: JClass,
        id: JString,
        is_album: jboolean,
    ) -> jstring {
        let out = match get_str(&mut env, &id) {
            Ok(cid) => crate::open_collection_json(&cid, is_album != 0)
                .unwrap_or_else(|e| serde_json::json!({ "error": format!("{e:#}") }).to_string()),
            Err(e) => serde_json::json!({ "error": format!("{e:#}") }).to_string(),
        };
        into_jstring(env, out)
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_fetchLyrics(
        mut env: JNIEnv,
        _class: JClass,
        video_id: JString,
        title: JString,
        artist: JString,
        duration_secs: jint,
    ) -> jstring {
        let out = match (get_str(&mut env, &video_id), get_str(&mut env, &title), get_str(&mut env, &artist)) {
            (Ok(id), Ok(t), Ok(a)) => {
                let dur = if duration_secs > 0 { Some(duration_secs as u32) } else { None };
                crate::fetch_lyrics_json(&id, &t, &a, dur)
                    .unwrap_or_else(|e| serde_json::json!({ "error": format!("{e:#}") }).to_string())
            }
            (Err(e), _, _) | (_, Err(e), _) | (_, _, Err(e)) => serde_json::json!({ "error": format!("{e:#}") }).to_string(),
        };
        into_jstring(env, out)
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_setLike(
        mut env: JNIEnv,
        _class: JClass,
        video_id: JString,
        like: jboolean,
    ) -> jstring {
        let out = match get_str(&mut env, &video_id) {
            Ok(id) => crate::set_like_json(&id, like != 0)
                .unwrap_or_else(|e| serde_json::json!({ "error": format!("{e:#}") }).to_string()),
            Err(e) => serde_json::json!({ "error": format!("{e:#}") }).to_string(),
        };
        into_jstring(env, out)
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_likedIds(env: JNIEnv, _class: JClass) -> jstring {
        let out = crate::liked_ids_json()
            .unwrap_or_else(|e| serde_json::json!({ "error": format!("{e:#}") }).to_string());
        into_jstring(env, out)
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_resolveStream(
        mut env: JNIEnv,
        _class: JClass,
        video_id: JString,
    ) -> jstring {
        let out = match get_str(&mut env, &video_id) {
            Ok(id) => crate::resolve_stream_json(&id)
                .unwrap_or_else(|e| serde_json::json!({ "error": format!("{e:#}") }).to_string()),
            Err(e) => serde_json::json!({ "error": format!("{e:#}") }).to_string(),
        };
        into_jstring(env, out)
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_resolveStreamWithFallback(
        mut env: JNIEnv,
        _class: JClass,
        video_id: JString,
        prefer_fallback: jboolean,
    ) -> jstring {
        let out = match get_str(&mut env, &video_id) {
            Ok(id) => crate::resolve_stream_with_fallback_json(&id, prefer_fallback != 0)
                .unwrap_or_else(|e| serde_json::json!({ "error": format!("{e:#}") }).to_string()),
            Err(e) => serde_json::json!({ "error": format!("{e:#}") }).to_string(),
        };
        into_jstring(env, out)
    }

    #[unsafe(no_mangle)]
    pub extern "system" fn Java_dev_ark_proof_ArkBridge_resolveStreamStage(
        mut env: JNIEnv,
        _class: JClass,
        video_id: JString,
        stage: jint,
    ) -> jstring {
        let out = match get_str(&mut env, &video_id) {
            Ok(id) => crate::resolve_stream_stage_json(&id, stage.max(0) as u8)
                .unwrap_or_else(|e| serde_json::json!({ "error": format!("{e:#}") }).to_string()),
            Err(e) => serde_json::json!({ "error": format!("{e:#}") }).to_string(),
        };
        into_jstring(env, out)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn guest_mode_blocks_protected_operations() {
        set_guest_mode(true);
        assert!(set_like_json("dQw4w9WgXcQ", true).is_err());
        assert_eq!(liked_ids_json().unwrap(), "[]");
        assert_eq!(library_json().unwrap(), r#"{"playlists":[],"albums":[]}"#);
        set_guest_mode(false);
    }
}
