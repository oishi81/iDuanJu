use serde::{Deserialize, Serialize};
use std::collections::{BTreeMap, HashMap};

pub const APP_VERSION: &str = "1.0.36";
pub const PLUGIN_COMPAT_VERSION: &str = "1.6.50";

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "lowercase")]
pub enum PluginType {
    Video,
    Shortdrama,
    Comic,
    Live,
    Music,
    Novel,
}

impl PluginType {
    /// idj1 `capabilities` every plugin of this type must declare (SPEC_ZH §6.6 for novel).
    pub fn required_capabilities(&self) -> &'static [&'static str] {
        match self {
            PluginType::Video | PluginType::Shortdrama => &["detail", "play"],
            PluginType::Comic => &["detail", "pages"],
            PluginType::Live | PluginType::Music => &["play"],
            PluginType::Novel => &["detail", "chapters", "content"],
        }
    }

    pub fn label(&self) -> &'static str {
        match self {
            PluginType::Video => "长视频",
            PluginType::Shortdrama => "短剧",
            PluginType::Comic => "漫画",
            PluginType::Live => "直播",
            PluginType::Music => "音乐",
            PluginType::Novel => "小说",
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PluginAuthor {
    pub name: String,
    #[serde(default)]
    pub contact: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CookieShareRule {
    pub from: String,
    pub to: Vec<String>,
    pub names: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginPermissions {
    #[serde(default)]
    pub http: Vec<String>,
    #[serde(default)]
    pub media: Option<Vec<String>>,
    #[serde(default)]
    pub cloudflare: Option<bool>,
    #[serde(default)]
    pub storage: Option<bool>,
    #[serde(default)]
    pub login: Option<bool>,
    #[serde(default)]
    pub cookie_share: Option<Vec<CookieShareRule>>,
    /// Optional proxy policy: `"system"` (default) or `"direct"` (bypass system/manual proxy).
    #[serde(default)]
    pub proxy: Option<String>,
}

impl PluginPermissions {
    pub fn prefers_direct(&self) -> bool {
        self.proxy
            .as_deref()
            .is_some_and(|p| p.trim().eq_ignore_ascii_case("direct"))
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PluginSettingSpec {
    pub key: String,
    pub name: String,
    #[serde(rename = "type")]
    pub kind: String,
    #[serde(default)]
    pub default: Option<String>,
    #[serde(default)]
    pub options: Option<Vec<String>>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PluginUpdateSpec {
    #[serde(default)]
    pub url: Option<String>,
    #[serde(default)]
    pub channel: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(untagged)]
pub enum PluginIntegrity {
    Structured {
        #[serde(default)]
        files: Option<HashMap<String, String>>,
        #[serde(default)]
        signature: Option<serde_json::Value>,
    },
    Hash(String),
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PluginManifest {
    pub schema: i32,
    pub id: String,
    pub name: String,
    pub version: String,
    pub author: PluginAuthor,
    #[serde(default)]
    pub description: Option<String>,
    #[serde(rename = "type")]
    pub kind: PluginType,
    #[serde(default)]
    pub adult: bool,
    #[serde(default)]
    pub language: Option<Vec<String>>,
    #[serde(default = "default_min_ver")]
    pub min_app_version: String,
    pub entry: String,
    #[serde(default)]
    pub icon: Option<String>,
    #[serde(default)]
    pub login_url: Option<String>,
    pub permissions: PluginPermissions,
    #[serde(default)]
    pub capabilities: Vec<String>,
    #[serde(default)]
    pub settings: Option<Vec<PluginSettingSpec>>,
    #[serde(default)]
    pub update: Option<PluginUpdateSpec>,
    #[serde(default)]
    pub integrity: Option<PluginIntegrity>,
}

fn default_min_ver() -> String {
    "1.0".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct PluginArchive {
    pub manifest: PluginManifest,
    pub files: HashMap<String, String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct InstalledPlugin {
    pub id: String,
    pub manifest: PluginManifest,
    pub enabled: bool,
    #[serde(default)]
    pub origin_url: Option<String>,
    #[serde(default)]
    pub settings: HashMap<String, String>,
    #[serde(default)]
    pub extra_domains: Vec<String>,
    #[serde(default)]
    pub cached_categories: Vec<CategoryDef>,
    pub installed_at_ms: i64,
    #[serde(default)]
    pub last_latency_ms: Option<u64>,
    #[serde(default)]
    pub last_error: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct PluginSubscriptionEntry {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub version: String,
    #[serde(default)]
    pub description: String,
    #[serde(default, rename = "type")]
    pub plugin_type: String,
    pub url: String,
    #[serde(default)]
    pub icon: Option<String>,
    #[serde(default)]
    pub author: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct PluginSubscription {
    pub url: String,
    pub name: String,
    pub updated_at_ms: i64,
    pub plugin_count: usize,
    #[serde(default)]
    pub entries: Vec<PluginSubscriptionEntry>,
    #[serde(default)]
    pub last_error: Option<String>,
    #[serde(default)]
    pub cms_count: usize,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CategoryDef {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub is_rank: bool,
    #[serde(default)]
    pub group: Option<String>,
    #[serde(default)]
    pub is_home: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct MediaItem {
    pub id: String,
    pub plugin_id: String,
    pub title: String,
    #[serde(default)]
    pub cover: String,
    #[serde(default)]
    pub remarks: String,
    #[serde(default)]
    pub subtitle: Option<String>,
    #[serde(default)]
    pub score: Option<String>,
    #[serde(default)]
    pub year: Option<String>,
    #[serde(default)]
    pub rank: Option<i32>,
    #[serde(default)]
    pub play_count: Option<String>,
    #[serde(default)]
    pub episode_count: Option<i32>,
    #[serde(default)]
    pub is_new: bool,
    #[serde(default)]
    pub orientation: Option<String>,
    #[serde(default)]
    pub tags: Vec<String>,
    #[serde(default)]
    pub actors: Vec<String>,
    #[serde(default)]
    pub badges: Vec<String>,
    #[serde(default)]
    pub kind: Option<PluginType>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct HomeResult {
    pub categories: Vec<CategoryDef>,
    pub items: Vec<MediaItem>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PageResult {
    pub items: Vec<MediaItem>,
    pub page: i32,
    pub has_more: bool,
    #[serde(default)]
    pub next_offset: Option<i32>,
    #[serde(default)]
    pub session_id: Option<String>,
    #[serde(default)]
    pub next_cursor: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FilterOption {
    pub id: String,
    pub name: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FilterRow {
    #[serde(rename = "type")]
    pub kind: String,
    pub name: String,
    #[serde(default)]
    pub select_type: Option<i32>,
    pub items: Vec<FilterOption>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FilterPanelResult {
    pub rows: Vec<FilterRow>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct CelebrityItem {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub avatar: String,
    #[serde(default)]
    pub role: String,
    #[serde(default)]
    pub intro: String,
    #[serde(default)]
    pub plugin_id: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RankedActorItem {
    pub rank: i32,
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub avatar: String,
    #[serde(default)]
    pub score: String,
    #[serde(default)]
    pub intro: String,
    #[serde(default)]
    pub sub_titles: Vec<String>,
    #[serde(default)]
    pub change: i32,
    #[serde(default)]
    pub change_num: i32,
    #[serde(default)]
    pub gender: String, // "all" | "male" | "female"
    #[serde(default)]
    pub plugin_id: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ActorRankPage {
    pub actors: Vec<RankedActorItem>,
    #[serde(default)]
    pub rank_date: String,
    pub has_more: bool,
    pub next_offset: i32,
    #[serde(default)]
    pub session_id: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ActorProfileResult {
    pub actor: CelebrityItem,
    #[serde(default)]
    pub related: Vec<CelebrityItem>,
    #[serde(default)]
    pub works: Vec<MediaItem>,
    #[serde(default)]
    pub total: usize,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct EpisodeItem {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub duration: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PlayLine {
    pub name: String,
    pub episodes: Vec<EpisodeItem>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComicChapter {
    pub id: String,
    pub name: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct DetailBlock {
    #[serde(rename = "type")]
    pub kind: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub text: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub style: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub url: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub proxied_url: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub format: Option<String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub poster: Option<String>,
    #[serde(default, skip_serializing_if = "HashMap::is_empty")]
    pub headers: HashMap<String, String>,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub caption: Option<String>,
}

fn default_nested_next_page() -> i32 {
    2
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct MediaDetail {
    pub id: String,
    pub plugin_id: String,
    pub title: String,
    #[serde(default)]
    pub cover: String,
    #[serde(default)]
    pub desc: String,
    #[serde(default)]
    pub author: Option<String>,
    #[serde(default)]
    pub rating: f64,
    #[serde(default)]
    pub rating_count: String,
    #[serde(default)]
    pub hot_text: String,
    #[serde(default)]
    pub favorite_count: i64,
    #[serde(default)]
    pub episode_label: String,
    #[serde(default)]
    pub release_time: i64,
    #[serde(default)]
    pub total_eps: usize,
    #[serde(default)]
    pub tags: Vec<String>,
    #[serde(default)]
    pub actors: Vec<String>,
    #[serde(default)]
    pub cast: Vec<CelebrityItem>,
    #[serde(default)]
    pub seasons: Vec<MediaItem>,
    #[serde(default)]
    pub recommendations: Vec<MediaItem>,
    #[serde(default)]
    pub lines: Vec<PlayLine>,
    #[serde(default)]
    pub chapters: Vec<ComicChapter>,
    #[serde(default)]
    pub blocks: Vec<DetailBlock>,
    #[serde(default)]
    pub nested_items: Vec<MediaItem>,
    #[serde(default)]
    pub nested_has_more: bool,
    #[serde(default)]
    pub nested_total: usize,
    #[serde(default = "default_nested_next_page")]
    pub nested_next_page: i32,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub nested_next_cursor: Option<String>,
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    pub unauthorized_media_domains: Vec<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct PluginAccountProfile {
    #[serde(default)]
    pub id: String,
    pub nickname: String,
    #[serde(default)]
    pub avatar_url: String,
    #[serde(default)]
    pub subtitle: String,
    #[serde(default)]
    pub vip_label: String,
    #[serde(default)]
    pub level: Option<i32>,
    #[serde(default)]
    pub playlist_count: Option<usize>,
    #[serde(default)]
    pub cookie_count: usize,
    #[serde(default)]
    pub last_synced_at_ms: Option<i64>,
    #[serde(default)]
    pub last_sync_note: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StreamItem {
    pub name: String,
    pub url: String,
    #[serde(default)]
    pub proxied_url: Option<String>,
    #[serde(default = "default_fmt")]
    pub format: String,
    #[serde(default)]
    pub headers: HashMap<String, String>,
    #[serde(default)]
    pub key: Option<String>,
    #[serde(default)]
    pub proxy: Option<serde_json::Value>,
}

fn default_fmt() -> String {
    "mp4".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct SubtitleItem {
    pub url: String,
    #[serde(default)]
    pub lang: String,
    #[serde(default)]
    pub format: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DanmakuItem {
    pub time: f64,
    pub text: String,
    #[serde(default = "default_dm_color")]
    pub color: String,
    #[serde(default = "default_dm_mode")]
    pub mode: String,
    #[serde(default)]
    pub likes: i64,
}

fn default_dm_color() -> String {
    "#FFFFFF".to_string()
}

fn default_dm_mode() -> String {
    "scroll".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PlayResult {
    pub streams: Vec<StreamItem>,
    #[serde(default)]
    pub subtitles: Vec<SubtitleItem>,
    #[serde(default)]
    pub danmaku: Vec<DanmakuItem>,
    #[serde(default)]
    pub expires_at: Option<i64>,
    #[serde(default)]
    pub skip_intro_end: Option<f64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComicImageItem {
    pub url: String,
    #[serde(default)]
    pub proxied_url: Option<String>,
    #[serde(default)]
    pub headers: HashMap<String, String>,
    #[serde(default)]
    pub transform: Option<serde_json::Value>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct ComicPagesResult {
    pub images: Vec<ComicImageItem>,
}

// ==================== idj1 novel plugins (type: "novel", SPEC_ZH §6.6) ====================

/// A book as returned by `home` / `category` / `search`.
#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct NovelItem {
    pub id: String,
    pub plugin_id: String,
    pub title: String,
    #[serde(default)]
    pub author: String,
    #[serde(default)]
    pub cover: String,
    #[serde(default)]
    pub desc: String,
    #[serde(default)]
    pub remarks: String,
    #[serde(default)]
    pub tags: Vec<String>,
    #[serde(default)]
    pub status: String,
    #[serde(default)]
    pub chapter_count: Option<i32>,
    #[serde(default)]
    pub score: Option<String>,
    #[serde(default)]
    pub latest_chapter: Option<String>,
}

/// One TOC row (`chapters`), old → new.
#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct NovelChapterItem {
    pub id: String,
    pub title: String,
    #[serde(default)]
    pub index: i32,
    #[serde(default)]
    pub volume: Option<String>,
    #[serde(default)]
    pub is_vip: bool,
    #[serde(default)]
    pub word_count: Option<i64>,
    #[serde(default)]
    pub updated_at_ms: Option<i64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NovelDetail {
    pub id: String,
    pub plugin_id: String,
    pub title: String,
    #[serde(default)]
    pub author: String,
    #[serde(default)]
    pub cover: String,
    #[serde(default)]
    pub desc: String,
    #[serde(default)]
    pub status: String,
    #[serde(default)]
    pub word_count: String,
    #[serde(default)]
    pub score: Option<String>,
    #[serde(default)]
    pub tags: Vec<String>,
    #[serde(default)]
    pub chapter_count: Option<i32>,
    #[serde(default)]
    pub latest_chapter: Option<String>,
    #[serde(default)]
    pub supports_audio: bool,
    #[serde(default)]
    pub chapters: Vec<NovelChapterItem>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NovelChapterPage {
    pub chapters: Vec<NovelChapterItem>,
    #[serde(default)]
    pub has_more: bool,
    #[serde(default)]
    pub next_cursor: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NovelParagraph {
    pub index: i32,
    pub text: String,
    #[serde(default)]
    pub comment_count: i32,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct NovelContent {
    #[serde(default)]
    pub title: String,
    #[serde(default)]
    pub paragraphs: Vec<NovelParagraph>,
    #[serde(default)]
    pub text: String,
    #[serde(default)]
    pub images: Vec<ComicImageItem>,
    #[serde(default)]
    pub author_note: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct NovelReview {
    pub id: String,
    #[serde(default)]
    pub author: String,
    #[serde(default)]
    pub avatar: String,
    #[serde(default)]
    pub rating: Option<f64>,
    pub content: String,
    #[serde(default)]
    pub likes: i64,
    #[serde(default)]
    pub created_at_ms: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct NovelReviewPage {
    pub items: Vec<NovelReview>,
    #[serde(default)]
    pub has_more: bool,
    #[serde(default)]
    pub next_cursor: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct NovelAudioTone {
    pub id: String,
    pub name: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct NovelAudio {
    pub url: String,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub proxied_url: Option<String>,
    #[serde(default)]
    pub headers: HashMap<String, String>,
    #[serde(default)]
    pub format: String,
    #[serde(default)]
    pub duration_ms: i64,
    #[serde(default)]
    pub tones: Vec<NovelAudioTone>,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct NovelBookshelfGroup {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub count: Option<i32>,
}

/// Cloud shelf row (`accountBookshelf`); read progress is merged LWW against the local shelf.
#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct NovelBookshelfItem {
    pub id: String,
    pub title: String,
    #[serde(default)]
    pub author: String,
    #[serde(default)]
    pub cover: String,
    #[serde(default)]
    pub group_id: Option<String>,
    #[serde(default)]
    pub group_name: Option<String>,
    #[serde(default)]
    pub pinned: bool,
    #[serde(default)]
    pub sort_order: Option<i32>,
    #[serde(default)]
    pub latest_chapter: Option<String>,
    #[serde(default)]
    pub chapter_id: Option<String>,
    #[serde(default)]
    pub chapter_index: Option<i32>,
    #[serde(default)]
    pub progress_ratio: Option<f64>,
    #[serde(default)]
    pub added_at_ms: i64,
    #[serde(default)]
    pub updated_at_ms: i64,
    #[serde(default)]
    pub read_at_ms: i64,
}

/// PC-local novel shelf row (a book opened through a `type: "novel"` plugin). Mirrors the mobile shelf:
/// identity is `pluginId + bookId`, the read position is the last opened chapter.
#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct NovelShelfEntry {
    pub plugin_id: String,
    pub book_id: String,
    pub title: String,
    #[serde(default)]
    pub author: String,
    #[serde(default)]
    pub cover: String,
    #[serde(default)]
    pub chapter_id: String,
    #[serde(default)]
    pub chapter_index: i32,
    #[serde(default)]
    pub chapter_title: String,
    #[serde(default)]
    pub chapter_count: i32,
    #[serde(default)]
    pub progress_ratio: f64,
    #[serde(default)]
    pub updated_at_ms: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct NovelBookshelf {
    #[serde(default)]
    pub groups: Vec<NovelBookshelfGroup>,
    pub items: Vec<NovelBookshelfItem>,
    #[serde(default)]
    pub has_more: bool,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MusicPluginConfig {
    pub id: String,
    pub protocol: String, // "musicfree" | "lx" | "idj1" | "nas"
    pub name: String,
    pub version: String,
    pub author: String,
    #[serde(default)]
    pub source_url: Option<String>,
    #[serde(default)]
    pub script: String,
    pub enabled: bool,
    #[serde(default)]
    pub capabilities: Vec<String>,
    #[serde(default)]
    pub nas_config: Option<NasMusicConfig>,
    pub added_at_ms: i64,
    #[serde(default)]
    pub last_error: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct NasMusicConfig {
    pub kind: String, // "navidrome" | "emby" | "jellyfin" | "fnos"
    pub server_url: String,
    pub username: String,
    pub password: String,
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct MusicTrack {
    pub id: String,
    pub plugin_id: String,
    pub platform: String,
    pub title: String,
    pub artist: String,
    #[serde(default)]
    pub album: String,
    #[serde(default)]
    pub cover: String,
    #[serde(default)]
    pub duration_ms: i64,
    #[serde(default)]
    pub quality_label: String,
    #[serde(default = "default_entitlement")]
    pub entitlement: String, // "full" | "preview" | "unavailable"
    #[serde(default)]
    pub extra_hash: Option<String>,
    #[serde(default)]
    pub artist_id: Option<String>,
    #[serde(default)]
    pub album_id: Option<String>,
    #[serde(default)]
    pub lx_platform: Option<String>,
    #[serde(default)]
    pub stream_url: Option<String>,
    #[serde(default)]
    pub stream_headers: HashMap<String, String>,
    #[serde(default)]
    pub raw: Option<serde_json::Value>,
}

fn default_entitlement() -> String {
    "full".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MusicChart {
    pub id: String,
    pub plugin_id: String,
    pub plugin_name: String,
    pub name: String,
    #[serde(default)]
    pub subtitle: String,
    #[serde(default)]
    pub updated_label: String,
    #[serde(default)]
    pub covers: Vec<String>,
    #[serde(default)]
    pub tracks: Vec<MusicTrack>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MusicPlaylist {
    pub id: String,
    #[serde(default)]
    pub plugin_id: String,
    #[serde(default)]
    pub plugin_name: String,
    pub name: String,
    #[serde(default)]
    pub subtitle: String,
    #[serde(default)]
    pub cover: String,
    #[serde(default)]
    pub track_count: usize,
    #[serde(default)]
    pub play_count_text: String,
    #[serde(default)]
    pub is_subscribed: bool,
    #[serde(default)]
    pub created_at_ms: i64,
    #[serde(default)]
    pub tracks: Vec<MusicTrack>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MusicResolveResult {
    pub url: String,
    #[serde(default)]
    pub proxied_url: Option<String>,
    #[serde(default)]
    pub headers: HashMap<String, String>,
    #[serde(default)]
    pub quality: String,
    #[serde(default = "default_entitlement")]
    pub entitlement: String,
    #[serde(default)]
    pub actual_source: String,
    #[serde(default)]
    pub cover: Option<String>,
    #[serde(default)]
    pub album: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LyricsResult {
    #[serde(default)]
    pub lrc: String,
    #[serde(default)]
    pub trans: Option<String>,
    #[serde(default)]
    pub roma: Option<String>,
    #[serde(default)]
    pub source: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MacCmsSite {
    pub key: String,
    pub name: String,
    pub api: String,
    #[serde(default)]
    pub adult: bool,
    pub enabled: bool,
    #[serde(default)]
    pub origin: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct TvChannel {
    pub id: String,
    pub group: String,
    pub name: String,
    pub url: String,
    #[serde(default)]
    pub logo: Option<String>,
    #[serde(default)]
    pub epg_id: Option<String>,
    #[serde(default)]
    pub latency_ms: Option<u64>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct LivePlaylistSource {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub url: Option<String>,
    pub channels: Vec<TvChannel>,
    pub updated_at_ms: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WatchProgress {
    pub sid: String,
    pub plugin_id: String,
    pub title: String,
    pub cover: String,
    pub ep_index: usize,
    pub ep: usize,
    pub sec: f64,
    pub dur: f64,
    pub updated_at_ms: i64,
    #[serde(default)]
    pub ep_title: Option<String>,
    #[serde(default)]
    pub ep_group: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct FavoriteMedia {
    pub sid: String,
    pub plugin_id: String,
    pub title: String,
    pub cover: String,
    pub updated_at_ms: i64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct WebDavConfig {
    pub url: String,
    pub username: String,
    pub password: String,
    #[serde(default = "default_remote_path")]
    pub remote_path: String,
    #[serde(default)]
    pub auto_sync: bool,
    #[serde(default)]
    pub last_sync_ms: Option<i64>,
}

fn default_remote_path() -> String {
    "iDuanJu/sync.idjbackup".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
pub struct HomeFolderConfig {
    pub id: String,
    pub name: String,
    #[serde(default = "default_folder_icon")]
    pub icon: String,
    #[serde(default)]
    pub source_keys: Vec<String>,
    #[serde(default)]
    pub last_active_key: Option<String>,
    #[serde(default)]
    pub locked: bool,
}

fn default_folder_icon() -> String {
    "folder".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AppSettings {
    #[serde(default = "default_true")]
    pub dark_mode: bool,
    /// `"system"` | `"light"` | `"dark"` (empty string falls back to `dark_mode` for backward compatibility).
    #[serde(default)]
    pub theme_mode: String,
    #[serde(default)]
    pub enable_tvbox: bool,
    #[serde(default)]
    pub enable_maccms: bool,
    #[serde(default = "default_true")]
    pub enable_telegram: bool,
    #[serde(default)]
    pub show_adult: bool,
    #[serde(default = "default_true")]
    pub hardware_decode: bool,
    #[serde(default = "default_true")]
    pub danmaku_enabled: bool,
    #[serde(default = "default_dm_opacity")]
    pub danmaku_opacity: f64,
    #[serde(default = "default_dm_area")]
    pub danmaku_top_ratio: f64,
    #[serde(default = "default_dm_font_size")]
    pub danmaku_font_size: f64,
    #[serde(default = "default_dm_speed")]
    pub danmaku_speed: f64,
    #[serde(default = "default_true")]
    pub danmaku_avoid_subtitles: bool,
    #[serde(default = "default_true")]
    pub hls_ad_filter: bool,
    #[serde(default = "default_playback_speed")]
    pub default_playback_speed: f64,
    #[serde(default = "default_video_volume")]
    pub video_volume: f64,
    #[serde(default = "default_music_volume")]
    pub music_volume: f64,
    #[serde(default = "default_true")]
    pub auto_next_episode: bool,
    #[serde(default = "default_true")]
    pub auto_continue_next_drama: bool,
    #[serde(default = "default_prebuffer_episodes")]
    pub prebuffer_episodes: u32,
    #[serde(default = "default_font_preset")]
    pub font_preset: String, // "bundled" | "system"
    #[serde(default = "default_novel_font_size")]
    pub novel_font_size: f64,
    #[serde(default = "default_novel_line_height")]
    pub novel_line_height: f64,
    #[serde(default = "default_novel_theme")]
    pub novel_theme: String, // "default" | "paper" | "green" | "dark"
    #[serde(default = "default_music_eq")]
    pub music_eq_preset: String, // "flat" | "bass" | "pop" | "rock" | "jazz" | "surround" | "vocal"
    #[serde(default = "default_music_quality")]
    pub music_preferred_quality: String, // "standard" | "high" | "lossless" | "hires"
    #[serde(default = "default_music_play_mode")]
    pub music_play_mode: String, // "loop" | "single" | "shuffle"
    #[serde(default)]
    pub close_to_tray: bool,
    #[serde(default)]
    pub onboarding_completed: bool,
    #[serde(default)]
    pub home_source_order: Vec<String>,
    #[serde(default)]
    pub hidden_home_sources: Vec<String>,
    #[serde(default)]
    pub home_folders: Vec<HomeFolderConfig>,
    #[serde(default)]
    pub home_aliases: HashMap<String, String>,
    #[serde(default)]
    pub bottom_tab_order: Vec<String>,
    #[serde(default)]
    pub bottom_tab_labels: BTreeMap<String, String>,
    #[serde(default)]
    pub pinned_search_sources: Vec<String>,
    #[serde(default = "default_audio_resume")]
    pub music_resume_policy: String, // "smart" | "always" | "manual"
    #[serde(default = "default_true")]
    pub auto_check_update: bool,
    #[serde(default = "default_true")]
    pub auto_refresh_subscriptions: bool,
    #[serde(default)]
    pub last_auto_refresh_subs_ms: i64,
    #[serde(default)]
    pub update_mirror_prefix: String,
    #[serde(default)]
    pub ignored_update_tag: String,
    #[serde(default)]
    pub last_update_check_ms: i64,
    #[serde(default = "default_proxy_mode")]
    pub proxy_mode: String, // "system" | "manual" | "direct"
    #[serde(default)]
    pub proxy_url: String,
    /// Drama aspect preference: "" follows the source type, "vertical" = 9:16, "landscape" = 16:9.
    #[serde(default)]
    pub drama_aspect_mode: String,
    /// Last mini-window bounds (0 = never recorded) so 9:16 小窗 reopens where it was closed.
    #[serde(default)]
    pub mini_window_width: i32,
    #[serde(default)]
    pub mini_window_height: i32,
    #[serde(default)]
    pub mini_window_x: i32,
    #[serde(default)]
    pub mini_window_y: i32,
    /// Opt-in for self-hosted reverse proxies: plugin/subscription URLs may use http, custom
    /// ports, credentials, IP literals and LAN/loopback hosts.
    #[serde(default)]
    pub allow_insecure_plugin_urls: bool,
    #[serde(default)]
    pub webdav: Option<WebDavConfig>,
}

fn default_true() -> bool {
    true
}
fn default_dm_opacity() -> f64 {
    0.86
}
fn default_dm_area() -> f64 {
    0.24
}
fn default_dm_font_size() -> f64 {
    20.0
}
fn default_dm_speed() -> f64 {
    1.0
}
fn default_playback_speed() -> f64 {
    1.0
}
fn default_video_volume() -> f64 {
    1.0
}
fn default_music_volume() -> f64 {
    1.0
}
fn default_prebuffer_episodes() -> u32 {
    2
}
fn default_font_preset() -> String {
    "bundled".to_string()
}
fn default_novel_font_size() -> f64 {
    16.0
}
fn default_novel_line_height() -> f64 {
    1.85
}
fn default_novel_theme() -> String {
    "default".to_string()
}
fn default_music_eq() -> String {
    "flat".to_string()
}
fn default_music_quality() -> String {
    "high".to_string()
}
fn default_music_play_mode() -> String {
    "loop".to_string()
}
fn default_audio_resume() -> String {
    "smart".to_string()
}
fn default_proxy_mode() -> String {
    "system".to_string()
}

impl Default for AppSettings {
    fn default() -> Self {
        Self {
            dark_mode: true,
            theme_mode: "dark".to_string(),
            enable_tvbox: false,
            enable_maccms: false,
            enable_telegram: true,
            show_adult: false,
            hardware_decode: true,
            danmaku_enabled: true,
            danmaku_opacity: default_dm_opacity(),
            danmaku_top_ratio: default_dm_area(),
            danmaku_font_size: default_dm_font_size(),
            danmaku_speed: default_dm_speed(),
            danmaku_avoid_subtitles: true,
            hls_ad_filter: true,
            default_playback_speed: default_playback_speed(),
            video_volume: default_video_volume(),
            music_volume: default_music_volume(),
            auto_next_episode: true,
            auto_continue_next_drama: true,
            prebuffer_episodes: default_prebuffer_episodes(),
            font_preset: default_font_preset(),
            novel_font_size: default_novel_font_size(),
            novel_line_height: default_novel_line_height(),
            novel_theme: default_novel_theme(),
            music_eq_preset: default_music_eq(),
            music_preferred_quality: default_music_quality(),
            music_play_mode: default_music_play_mode(),
            close_to_tray: false,
            onboarding_completed: false,
            home_source_order: Vec::new(),
            hidden_home_sources: Vec::new(),
            home_folders: Vec::new(),
            home_aliases: HashMap::new(),
            bottom_tab_order: Vec::new(),
            bottom_tab_labels: BTreeMap::new(),
            pinned_search_sources: Vec::new(),
            music_resume_policy: default_audio_resume(),
            auto_check_update: true,
            auto_refresh_subscriptions: true,
            last_auto_refresh_subs_ms: 0,
            update_mirror_prefix: String::new(),
            ignored_update_tag: String::new(),
            last_update_check_ms: 0,
            proxy_mode: default_proxy_mode(),
            proxy_url: String::new(),
            drama_aspect_mode: String::new(),
            mini_window_width: 0,
            mini_window_height: 0,
            mini_window_x: 0,
            mini_window_y: 0,
            allow_insecure_plugin_urls: false,
            webdav: None,
        }
    }
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct CoreLogEntry {
    pub ts_ms: i64,
    pub scope: String,
    pub level: String,
    pub message: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RpcResponse {
    pub ok: bool,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub data: Option<serde_json::Value>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub error: Option<RpcError>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct RpcError {
    pub code: String,
    pub message: String,
}

impl RpcResponse {
    pub fn success(data: impl Serialize) -> Self {
        Self {
            ok: true,
            data: Some(serde_json::to_value(data).unwrap_or(serde_json::Value::Null)),
            error: None,
        }
    }

    pub fn fail(code: impl Into<String>, message: impl Into<String>) -> Self {
        Self {
            ok: false,
            data: None,
            error: Some(RpcError {
                code: code.into(),
                message: message.into(),
            }),
        }
    }
}
