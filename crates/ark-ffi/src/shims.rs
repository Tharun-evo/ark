//! Minimal Android/FFI shims for desktop-only modules referenced by `src/ytm.rs`,
//! `src/innertube.rs`, `src/ytmapi.rs`, `src/webmusic.rs`, and `src/locale.rs`.
//! No Windows app files are modified or copied.

pub mod i18n {
    pub fn content_language_name(code: &str) -> String {
        code.to_owned()
    }
}

pub mod localzone {
    pub fn get_iana_zone() -> Option<String> {
        None
    }
}

pub mod vault {
    use std::path::Path;

    pub fn get(_name: &str, _data_dir: &Path) -> Option<Vec<u8>> {
        None
    }

    pub fn set(_name: &str, _data_dir: &Path, _value: &[u8]) -> anyhow::Result<()> {
        Ok(())
    }

    pub fn delete(_name: &str, _data_dir: &Path) {}
}

pub mod turnstile {
    use std::path::PathBuf;

    pub fn obtain(_profile: PathBuf) -> anyhow::Result<String> {
        anyhow::bail!("Turnstile verification is not available on Android")
    }
}

pub mod cache {
    use std::path::Path;

    pub fn sweep_capped(_dir: &Path, _ttl: std::time::Duration, _max_bytes: u64) {}

    pub fn write_atomic(path: &Path, bytes: &[u8]) -> std::io::Result<()> {
        if let Some(p) = path.parent() {
            std::fs::create_dir_all(p)?;
        }
        std::fs::write(path, bytes)
    }

    pub fn touch(_path: &Path) {}

    pub fn trim(_dir: &Path, _ext: &str, _cap: u64, _keep: impl FnMut(&Path, u64) -> bool) -> (usize, u64) {
        (0, 0)
    }
}

pub mod proxy {
    pub const CONNECT: std::time::Duration = std::time::Duration::from_secs(10);

    #[derive(Debug)]
    pub struct BotCheck;

    impl std::fmt::Display for BotCheck {
        fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
            f.write_str("bot check")
        }
    }

    impl std::error::Error for BotCheck {}

    pub struct ActiveProxy;

    impl ActiveProxy {
        pub fn resolve(&self) -> Option<String> {
            None
        }
    }

    pub fn active() -> ActiveProxy {
        ActiveProxy
    }

    pub fn apply(builder: reqwest::ClientBuilder) -> reqwest::ClientBuilder {
        builder
    }

    pub fn http() -> reqwest::Client {
        reqwest::Client::builder()
            .user_agent("Ark-Android/0.1")
            .connect_timeout(CONNECT)
            .build()
            .expect("reqwest client")
    }

    pub fn can_switch_exit() -> bool {
        false
    }

    pub fn hit_bot_check(_e: &reqwest::Error) -> bool {
        false
    }

    pub async fn new_circuit<F>(_probe: F) -> bool {
        false
    }
}

pub mod hls {
    pub struct MediaPlaylist {
        pub segments: Vec<(f64, String)>,
    }

    pub fn media_playlist(_base: &url::Url, _media: &str) -> anyhow::Result<MediaPlaylist> {
        anyhow::bail!("HLS playlist parsing is not enabled in ark-ffi proof")
    }
}

pub mod link {
    pub fn page(_browse_id: &str) -> Option<crate::model::Target> {
        None
    }
}

pub mod model {
    #[derive(Clone, Debug, PartialEq, serde::Serialize, serde::Deserialize)]
    pub struct Thumb {
        pub url: String,
        pub width: u32,
        pub height: u32,
    }

    #[derive(Clone, Debug, PartialEq, serde::Serialize, serde::Deserialize)]
    pub struct Link {
        pub name: String,
        pub id: Option<String>,
    }

    #[derive(Clone, Debug, Default, PartialEq, serde::Serialize, serde::Deserialize)]
    pub struct Track {
        pub id: String,
        pub title: String,
        pub artists: Vec<Link>,
        pub album: Option<Link>,
        pub duration: Option<u32>,
        pub thumbs: Vec<Thumb>,
        pub track_nr: Option<u16>,
        pub plays: Option<u64>,
        #[serde(default)]
        pub music_video: bool,
        #[serde(default)]
        pub video: bool,
        #[serde(default)]
        pub explicit: bool,
        #[serde(default)]
        pub stands_for: Option<String>,
    }

    impl Track {
        pub fn artist_line(&self) -> String {
            self.artists.iter().map(|a| a.name.as_str()).collect::<Vec<_>>().join(", ")
        }
        pub fn has_video(&self) -> bool {
            self.video || self.music_video
        }
        pub fn first_artist_id(&self) -> Option<&str> {
            self.artists.iter().find_map(|a| a.id.as_deref())
        }
    }

    pub fn pick_thumb(thumbs: &[Thumb], min_px: u32) -> Option<&Thumb> {
        thumbs.iter().filter(|t| t.width >= min_px).min_by_key(|t| t.width).or_else(|| thumbs.iter().max_by_key(|t| t.width))
    }

    pub fn pick(thumbs: &[Thumb], min_px: u32) -> Option<&str> {
        pick_thumb(thumbs, min_px).map(|t| t.url.as_str())
    }

    pub fn ytimg_max(url: &str) -> Option<String> {
        let id = url.split_once("i.ytimg.com/vi/")?.1.split('/').next().filter(|id| !id.is_empty())?;
        Some(format!("https://i.ytimg.com/vi/{id}/maxresdefault.jpg"))
    }

    pub fn sized(url: &str, px: u32) -> String {
        if (url.contains("googleusercontent.com") || url.contains("ggpht.com"))
            && let Some(i) = url.rfind('=')
        {
            return format!("{}=w{px}-h{px}-l90-rj", &url[..i]);
        }
        ytimg_max(url).unwrap_or_else(|| url.to_owned())
    }

    #[derive(Clone, Debug, PartialEq, serde::Serialize, serde::Deserialize)]
    pub enum Target {
        Song(Track),
        Album(String),
        Playlist(String),
        Artist(String),
    }

    #[derive(Clone, Debug, PartialEq, serde::Serialize, serde::Deserialize)]
    pub struct Card {
        pub title: String,
        pub subtitle: String,
        pub thumbs: Vec<Thumb>,
        pub target: Target,
        pub round: bool,
        pub links: Vec<Link>,
        #[serde(default)]
        pub album: Option<String>,
    }

    #[derive(Clone, Debug, PartialEq, serde::Serialize, serde::Deserialize)]
    pub enum ShelfKind {
        Cards(Vec<Card>),
        Songs {
            tracks: Vec<Track>,
            rows: usize,
            #[serde(default)]
            episodes: bool,
        },
    }

    #[derive(Clone, Debug, PartialEq, serde::Serialize, serde::Deserialize)]
    pub struct Shelf {
        pub title: String,
        pub strapline: Option<String>,
        pub strap_thumb: Option<String>,
        #[serde(default)]
        pub own: bool,
        #[serde(default)]
        pub speed_dial: bool,
        pub kind: ShelfKind,
    }

    #[derive(Clone, Debug, PartialEq, serde::Serialize, serde::Deserialize)]
    pub struct Chip {
        pub title: String,
        pub params: Option<String>,
        pub selected: bool,
    }
}

pub mod backend {
    use crate::model::{self, Card, Thumb, Track};

    pub const LIKE_GAP: std::time::Duration = std::time::Duration::from_millis(400);

    #[derive(Clone, Debug, Default)]
    pub struct PlaylistSort {
        pub name: String,
        pub on: bool,
        pub manual: bool,
        pub actions: serde_json::Value,
    }

    #[derive(Clone, Debug, Default)]
    pub struct Collection {
        pub id: String,
        pub is_album: bool,
        pub save_id: Option<String>,
        pub mix: Option<String>,
        pub title: String,
        pub subtitle: String,
        pub artists: Vec<model::Link>,
        pub description: Option<String>,
        pub thumbs: Vec<Thumb>,
        pub tracks: Vec<Track>,
        pub album_credit_videos: Vec<Option<String>>,
        pub set_ids: Vec<Option<String>>,
        pub count: Option<u64>,
        pub owned: bool,
        pub sorts: Vec<PlaylistSort>,
        pub suggestions_token: Option<String>,
    }

    #[derive(Clone, Debug, PartialEq, Eq)]
    pub struct ArtistReleaseSource {
        pub browse_id: String,
        pub params: String,
        pub continuation: Option<String>,
        pub single: bool,
    }

    pub type ArtistReleasePage = (Vec<Card>, Option<String>);

    #[derive(Clone, Debug)]
    pub enum ArtistReleaseLoad {
        Ready(ArtistReleaseSource),
        Loading(ArtistReleaseSource),
        Failed(ArtistReleaseSource),
        Exhausted,
    }

    #[derive(Clone, Debug)]
    pub struct ArtistReleaseShelf {
        pub title: String,
        pub cards: Vec<Card>,
        pub load: ArtistReleaseLoad,
    }

    #[derive(Clone, Debug)]
    pub struct ArtistPage {
        pub id: String,
        pub name: String,
        pub banner: Vec<Thumb>,
        pub subscribers: Option<u64>,
        pub monthly_audience: Option<u64>,
        pub subscribed: bool,
        pub channel_id: Option<String>,
        pub mix: Option<String>,
        pub asked: std::time::Instant,
        pub description: Option<String>,
        pub top: Vec<Track>,
        pub top_playlist: Option<String>,
        pub releases: Vec<ArtistReleaseShelf>,
        pub videos: Vec<Card>,
        pub library: Vec<Card>,
        pub library_list: Option<String>,
        pub playlists: Vec<Card>,
        pub similar: Vec<Card>,
    }
}
