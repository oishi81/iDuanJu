use crate::maccms_tvbox::{cms_site_key, is_legacy_random_cms_key, normalize_maccms_api};
use crate::models::{
    AppSettings, FavoriteMedia, InstalledPlugin, LivePlaylistSource, MacCmsSite, MusicPlaylist,
    MusicPluginConfig, MusicTrack, NasMusicConfig, NovelShelfEntry, PluginAccountProfile,
    PluginSubscription, WatchProgress, APP_VERSION,
};
use crate::security::{is_safe_plugin_component, is_safe_plugin_entry, plugin_directory_name};
use crate::sync::doc::{SyncDoc, Tombstones};
use crate::sync::music::{
    canonical_track_key, dedup_local_music_favorites, dedup_local_music_playlists,
    export_favorites_with_cleanup, export_playlists, overlay_by_id, playback_for_sync,
    playlist_from_portable, portable_track_id, track_from_portable,
};
use crate::sync::view::write_portable;
use crate::telegram::models::{TgChannel, TgRule};
use base64::{
    engine::general_purpose::{STANDARD as B64, URL_SAFE_NO_PAD as B64_URL},
    Engine as _,
};
use flate2::{
    read::{DeflateDecoder, GzDecoder, ZlibDecoder},
    write::DeflateEncoder,
    Compression,
};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::collections::{BTreeMap, HashMap, HashSet};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};

const IDJB_HEADER: &[u8; 5] = b"IDJB\x01";
const MAX_BACKUP_DECOMPRESSED_BYTES: usize = 128 * 1024 * 1024;

fn default_tg_filter_mode() -> String {
    "fold".to_string()
}

fn default_tg_heuristics() -> bool {
    true
}

fn default_tg_base_url() -> String {
    "https://t.me".to_string()
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct PersistedState {
    #[serde(default)]
    pub plugins: Vec<InstalledPlugin>,
    #[serde(default)]
    pub subscriptions: Vec<PluginSubscription>,
    #[serde(default)]
    pub music_plugins: Vec<MusicPluginConfig>,
    #[serde(default)]
    pub maccms_sites: Vec<MacCmsSite>,
    #[serde(default)]
    pub live_sources: Vec<LivePlaylistSource>,
    #[serde(default)]
    pub history: Vec<WatchProgress>,
    #[serde(default)]
    pub favorites: Vec<FavoriteMedia>,
    #[serde(default)]
    pub music_favorites: Vec<MusicTrack>,
    #[serde(default)]
    pub music_local_playlists: Vec<MusicPlaylist>,
    #[serde(default)]
    pub deleted_music_playlists: BTreeMap<String, i64>,
    /// 音乐播放会话（便携格式：`track`/`queue`/`index`/`positionMs`/`playMode`/`updatedAtMs`），
    /// 本机重启续播 + `portable.music.playback` 跨端续播（按 `updatedAtMs` 取胜）。
    #[serde(default)]
    pub music_playback: Option<Value>,
    #[serde(default)]
    pub account_profiles: HashMap<String, PluginAccountProfile>,
    /// PC novel shelf (`type: "novel"` plugin books opened on this device).
    #[serde(default)]
    pub novel_shelf: Vec<NovelShelfEntry>,
    #[serde(default)]
    pub tg_channels: Vec<TgChannel>,
    #[serde(default)]
    pub tg_rules: Vec<TgRule>,
    #[serde(default = "default_tg_filter_mode")]
    pub tg_filter_mode: String,
    #[serde(default = "default_tg_heuristics")]
    pub tg_heuristics: bool,
    #[serde(default = "default_tg_base_url")]
    pub tg_base_url: String,
    #[serde(default)]
    pub settings: AppSettings,
}

impl Default for PersistedState {
    fn default() -> Self {
        Self {
            plugins: Vec::new(),
            subscriptions: Vec::new(),
            music_plugins: Vec::new(),
            maccms_sites: Vec::new(),
            live_sources: Vec::new(),
            history: Vec::new(),
            favorites: Vec::new(),
            music_favorites: Vec::new(),
            music_local_playlists: Vec::new(),
            deleted_music_playlists: BTreeMap::new(),
            music_playback: None,
            account_profiles: HashMap::new(),
            novel_shelf: Vec::new(),
            tg_channels: Vec::new(),
            tg_rules: Vec::new(),
            tg_filter_mode: default_tg_filter_mode(),
            tg_heuristics: default_tg_heuristics(),
            tg_base_url: default_tg_base_url(),
            settings: AppSettings::default(),
        }
    }
}

pub struct LibraryStore {
    pub data_dir: PathBuf,
    pub state_path: PathBuf,
    pub plugins_dir: PathBuf,
    pub state: PersistedState,
}

impl LibraryStore {
    pub fn open(data_dir: PathBuf) -> Result<Self, String> {
        std::fs::create_dir_all(&data_dir).map_err(|e| e.to_string())?;
        let plugins_dir = data_dir.join("plugins");
        std::fs::create_dir_all(&plugins_dir).map_err(|e| e.to_string())?;
        let state_path = data_dir.join("state.json");
        let existed = state_path.exists();
        let state: PersistedState = if existed {
            std::fs::read(&state_path)
                .ok()
                .and_then(|b| serde_json::from_slice(&b).ok())
                .unwrap_or_default()
        } else {
            PersistedState::default()
        };
        let mut store = Self {
            data_dir,
            state_path,
            plugins_dir,
            state,
        };
        // Repair legacy/portable SIDs and clean up any pre-existing cross-platform sync duplicates
        // (watch history, favorites, music favorites, music plugins, telegram channels).
        // (duplicate MacCMS sites, watch history, favorites, music favorites, music plugins, live sources).
        let cleaned = store.cleanup_duplicates();
        if existed && cleaned {
            let _ = store.save();
        }
        Ok(store)
    }

    /// Cleans up pre-existing duplicate entries across all synced collections.
    /// Returns `true` if any item was removed or normalized.
    pub fn cleanup_duplicates(&mut self) -> bool {
        let mut changed = false;
        let mut changed = !self.dedup_maccms_and_remap().is_empty();
        if self.normalize_and_dedup_history() {
            changed = true;
        }
        if self.normalize_and_dedup_favorites() {
            changed = true;
        }
        if dedup_local_music_favorites(&mut self.state.music_favorites) {
            changed = true;
        }
        if dedup_local_music_playlists(&mut self.state.music_local_playlists) {
            changed = true;
        }
        if self.dedup_music_plugins() {
            changed = true;
        }
        if self.dedup_live_sources() {
            changed = true;
        }
        if self.dedup_tg_channels() {
            changed = true;
        }
        changed
    }

    pub fn dedup_tg_channels(&mut self) -> bool {
        if self.state.tg_channels.len() <= 1 {
            return false;
        }
        let before = self.state.tg_channels.len();
        let mut seen = HashSet::new();
        self.state
            .tg_channels
            .retain(|c| seen.insert(c.username.to_ascii_lowercase()));
        self.state.tg_channels.len() != before
    }

    /// Deduplicates `maccms_sites` sharing the same normalized API URL (preferring mobile MD5 key
    /// over legacy desktop `cms_<uuid>` keys), and remaps references in settings/history/favorites.
    pub fn dedup_maccms_and_remap(&mut self) -> Vec<(String, String)> {
        if self.state.maccms_sites.len() <= 1 {
            return Vec::new();
        }
        let mut groups: HashMap<String, Vec<usize>> = HashMap::new();
        let mut group_order: Vec<String> = Vec::new();
        for (idx, site) in self.state.maccms_sites.iter().enumerate() {
            let norm_api = normalize_maccms_api(&site.api);
            let entry = groups.entry(norm_api.clone()).or_insert_with(|| {
                group_order.push(norm_api);
                Vec::new()
            });
            entry.push(idx);
        }
        let mut keep_indices: HashSet<usize> = HashSet::new();
        let mut remaps: Vec<(String, String)> = Vec::new();
        for norm_api in group_order {
            let indices = &groups[&norm_api];
            if indices.len() == 1 {
                keep_indices.insert(indices[0]);
                continue;
            }
            let expected_key = cms_site_key(&norm_api);
            let winner_idx = *indices
                .iter()
                .max_by_key(|&&i| {
                    let k = &self.state.maccms_sites[i].key;
                    let rank = if *k == expected_key {
                        2u8
                    } else if !is_legacy_random_cms_key(k) {
                        1u8
                    } else {
                        0u8
                    };
                    // Higher rank wins; ties keep earlier index.
                    (rank, std::cmp::Reverse(i))
                })
                .unwrap();
            keep_indices.insert(winner_idx);
            let kept_key = self.state.maccms_sites[winner_idx].key.clone();
            for &i in indices {
                if i != winner_idx {
                    let dropped_key = self.state.maccms_sites[i].key.clone();
                    if dropped_key != kept_key {
                        remaps.push((dropped_key, kept_key.clone()));
                    }
                }
            }
        }
        if keep_indices.len() == self.state.maccms_sites.len() {
            return Vec::new();
        }
        let mut kept = Vec::with_capacity(keep_indices.len());
        for (idx, site) in self.state.maccms_sites.drain(..).enumerate() {
            if keep_indices.contains(&idx) {
                kept.push(site);
            }
        }
        self.state.maccms_sites = kept;
        if !remaps.is_empty() {
            let remap_map: HashMap<&str, &str> = remaps
                .iter()
                .map(|(old, new)| (old.as_str(), new.as_str()))
                .collect();
            remap_string_list(&mut self.state.settings.home_source_order, &remap_map);
            remap_string_list(&mut self.state.settings.hidden_home_sources, &remap_map);
            remap_string_list(&mut self.state.settings.pinned_search_sources, &remap_map);
            for (old, new) in &remaps {
                if let Some(alias) = self.state.settings.home_aliases.remove(old) {
                    self.state
                        .settings
                        .home_aliases
                        .entry(new.clone())
                        .or_insert(alias);
                }
            }
            for folder in &mut self.state.settings.home_folders {
                remap_string_list(&mut folder.source_keys, &remap_map);
                if let Some(last) = &folder.last_active_key {
                    if let Some(&new) = remap_map.get(last.as_str()) {
                        folder.last_active_key = Some(new.to_string());
                    }
                }
            }
            for h in &mut self.state.history {
                let (_, pid) = normalize_desktop_sid(&h.sid, &h.plugin_id);
                if let Some(&new) = remap_map.get(pid.as_str()) {
                    if let Some((_, vid)) = h.sid.strip_prefix("cms:").unwrap_or(&h.sid).split_once(':') {
                        h.sid = format!("{new}:{vid}");
                        h.plugin_id = new.to_string();
                    }
                }
            }
            for f in &mut self.state.favorites {
                let (_, pid) = normalize_desktop_sid(&f.sid, &f.plugin_id);
                if let Some(&new) = remap_map.get(pid.as_str()) {
                    if let Some((_, vid)) = f.sid.strip_prefix("cms:").unwrap_or(&f.sid).split_once(':') {
                        f.sid = format!("{new}:{vid}");
                        f.plugin_id = new.to_string();
                    }
                }
            }
            self.normalize_and_dedup_history();
            self.normalize_and_dedup_favorites();
        }
        remaps
    }

    pub fn normalize_and_dedup_history(&mut self) -> bool {
        let mut changed = false;
        let mut out: Vec<WatchProgress> = Vec::with_capacity(self.state.history.len());
        let mut idx_by_sid: HashMap<String, usize> = HashMap::new();
        for mut h in self.state.history.drain(..) {
            let (norm_sid, norm_pid) = normalize_desktop_sid(&h.sid, &h.plugin_id);
            if norm_sid.is_empty() {
                changed = true;
                continue;
            }
            if h.sid != norm_sid || h.plugin_id != norm_pid {
                h.sid = norm_sid.clone();
                h.plugin_id = norm_pid;
                changed = true;
            }
            if let Some(&idx) = idx_by_sid.get(&h.sid) {
                changed = true;
                merge_watch_progress(&mut out[idx], h);
            } else {
                idx_by_sid.insert(h.sid.clone(), out.len());
                out.push(h);
            }
        }
        self.state.history = out;
        changed
    }

    pub fn normalize_and_dedup_favorites(&mut self) -> bool {
        let mut changed = false;
        let mut out: Vec<FavoriteMedia> = Vec::with_capacity(self.state.favorites.len());
        let mut idx_by_sid: HashMap<String, usize> = HashMap::new();
        for mut f in self.state.favorites.drain(..) {
            let (norm_sid, norm_pid) = normalize_desktop_sid(&f.sid, &f.plugin_id);
            if norm_sid.is_empty() {
                changed = true;
                continue;
            }
            if f.sid != norm_sid || f.plugin_id != norm_pid {
                f.sid = norm_sid.clone();
                f.plugin_id = norm_pid;
                changed = true;
            }
            if let Some(&idx) = idx_by_sid.get(&f.sid) {
                changed = true;
                merge_favorite_media(&mut out[idx], f);
            } else {
                idx_by_sid.insert(f.sid.clone(), out.len());
                out.push(f);
            }
        }
        self.state.favorites = out;
        changed
    }

    fn dedup_music_plugins(&mut self) -> bool {
        let mut out: Vec<MusicPluginConfig> = Vec::with_capacity(self.state.music_plugins.len());
        let mut changed = false;
        for cfg in self.state.music_plugins.drain(..) {
            if out.iter().any(|existing| same_music_plugin(existing, &cfg)) {
                changed = true;
            } else {
                out.push(cfg);
            }
        }
        self.state.music_plugins = out;
        changed
    }

    fn dedup_live_sources(&mut self) -> bool {
        let mut out: Vec<LivePlaylistSource> = Vec::with_capacity(self.state.live_sources.len());
        let mut changed = false;
        for src in self.state.live_sources.drain(..) {
            if out
                .iter()
                .any(|l| l.id == src.id || (src.url.is_some() && l.url == src.url))
            {
                changed = true;
            } else {
                out.push(src);
            }
        }
        self.state.live_sources = out;
        changed
    }

    pub fn save(&self) -> Result<(), String> {
        let bytes = serde_json::to_vec_pretty(&self.state).map_err(|e| e.to_string())?;
        let tmp = self.state_path.with_extension("json.tmp");
        std::fs::write(&tmp, bytes).map_err(|e| e.to_string())?;
        std::fs::rename(&tmp, &self.state_path).map_err(|e| e.to_string())
    }

    pub fn plugin_dir(&self, plugin_id: &str) -> PathBuf {
        self.plugins_dir.join(plugin_directory_name(plugin_id))
    }

    pub fn write_plugin_files(
        &self,
        plugin_id: &str,
        archive_json: &str,
        files: &HashMap<String, String>,
    ) -> Result<(), String> {
        if !is_safe_plugin_component(plugin_id) {
            return Err("插件 id 不是安全的目录名".to_string());
        }
        let dir = self.plugin_dir(plugin_id);
        std::fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
        std::fs::write(dir.join("bundle.idjplugin"), archive_json).map_err(|e| e.to_string())?;
        for (name, content) in files {
            if !is_safe_plugin_component(name) {
                continue;
            }
            std::fs::write(dir.join(name), content).map_err(|e| e.to_string())?;
        }
        Ok(())
    }

    pub fn read_plugin_entry(&self, plugin: &InstalledPlugin) -> Result<String, String> {
        if !is_safe_plugin_component(&plugin.id) || !is_safe_plugin_entry(&plugin.manifest.entry) {
            return Err("插件 id 或入口文件名不安全".to_string());
        }
        let path = self.plugin_dir(&plugin.id).join(&plugin.manifest.entry);
        std::fs::read_to_string(&path).map_err(|e| format!("读取插件脚本失败：{}", e))
    }

    pub fn remove_plugin_dir(&self, plugin_id: &str) {
        if !is_safe_plugin_component(plugin_id) {
            return;
        }
        let dir = self.plugin_dir(plugin_id);
        let _ = std::fs::remove_dir_all(dir);
    }

    /// Exports a cross-platform `.idjbackup` archive compatible with iOS/Android `AppBackup`.
    /// 手动导出拿不到同一轮同步的云端归档，所以不带手机原生段，只带桌面数据和 iOS 必需的空字典。
    pub fn export_idjbackup(&self) -> Result<Vec<u8>, String> {
        let fragment = crate::sync::fragment::desktop_fragment(self);
        encode_idjbackup(&self.build_archive(None, &fragment, &Tombstones::new()))
    }

    /// 生成归档。`remote` 是同一轮同步 GET 到的云端归档：以它为底，手机原生段、桌面不认识的键和条目原样保留；
    /// `fragment` 是桌面配置片段，`tombstones` 写入 `portable.configTombstones`。
    pub fn build_archive(&self, remote: Option<&Value>, fragment: &Value, tombstones: &Tombstones) -> Value {
        let portable_accounts: HashMap<String, Value> = self
            .state
            .account_profiles
            .iter()
            .map(|(pid, acc)| {
                (
                    pid.clone(),
                    json!({
                        "id": acc.id,
                        "nickname": acc.nickname,
                        "avatarURL": acc.avatar_url,
                        "subtitle": acc.subtitle
                    }),
                )
            })
            .collect();
        let portable_mf_plugins: Vec<Value> = self
            .state
            .music_plugins
            .iter()
            .filter(|m| m.protocol == "musicfree")
            .map(|m| {
                json!({
                    "id": m.id,
                    "name": m.name,
                    "version": m.version,
                    "author": m.author,
                    "srcUrl": m.source_url,
                    "sourceURL": m.source_url,
                    "script": m.script,
                    "enabled": m.enabled,
                    "capabilities": m.capabilities,
                    "addedAtMs": m.added_at_ms
                })
            })
            .collect();
        let portable_lx_sources: Vec<Value> = self
            .state
            .music_plugins
            .iter()
            .filter(|m| m.protocol == "lx")
            .map(|m| {
                json!({
                    "id": m.id,
                    "name": m.name,
                    "version": m.version,
                    "author": m.author,
                    "sourceURL": m.source_url,
                    "script": m.script,
                    "enabled": m.enabled,
                    "addedAtMs": m.added_at_ms
                })
            })
            .collect();
        let portable_nas_configs: Vec<Value> = self
            .state
            .music_plugins
            .iter()
            .filter(|m| m.protocol == "nas")
            .filter_map(|m| {
                let n = m.nas_config.as_ref()?;
                Some(json!({
                    "id": m.id,
                    "kind": n.kind,
                    "name": m.name,
                    "serverURL": n.server_url,
                    "username": n.username,
                    "password": n.password,
                    "enabled": m.enabled
                }))
            })
            .collect();
        let mut cms_keys: HashSet<String> = HashSet::new();
        let mut cms_keys: HashSet<String> = self.state.maccms_sites.iter().map(|s| s.key.clone()).collect();
        if let Some(arr) = remote
            .and_then(|r| r.get("portable"))
            .and_then(|p| p.get("cmsSites"))
            .and_then(|v| v.as_array())
        {
            for item in arr {
                if let Some(k) = item.get("key").and_then(|v| v.as_str()).filter(|s| !s.is_empty()) {
                    cms_keys.insert(k.to_string());
                }
            }
        }
        let remote_portable = remote.and_then(|r| r.get("portable"));
        let (remote_sid_map, corrupted_progress_sids, corrupted_fav_sids, prefer_hongguo_plugin_sid) =
            collect_remote_sid_context(remote_portable);

        let mut emitted_progress_sids: HashSet<String> = HashSet::new();
        let mut portable_progress: Vec<Value> = Vec::with_capacity(self.state.history.len());
        for h in &self.state.history {
            let sid = to_portable_sid(
                &h.sid,
                &h.plugin_id,
                &cms_keys,
                &remote_sid_map,
                prefer_hongguo_plugin_sid,
            );
            if sid.is_empty() || !emitted_progress_sids.insert(sid.clone()) {
                continue;
            }
            let mut item = json!({
                "sid": sid,
                "title": h.title,
                "cover": h.cover,
                "epIndex": h.ep_index,
                "ep": h.ep,
                "sec": h.sec,
                "dur": h.dur,
                "updatedAtMs": h.updated_at_ms
            });
            if let Some(obj) = item.as_object_mut() {
                if let Some(ref ep_title) = h.ep_title {
                    obj.insert("epTitle".into(), json!(ep_title));
                }
                if let Some(ref ep_group) = h.ep_group {
                    obj.insert("epGroup".into(), json!(ep_group));
                }
            }
            portable_progress.push(item);
        }

        let mut emitted_fav_sids: HashSet<String> = HashSet::new();
        let mut portable_favs: Vec<Value> = Vec::with_capacity(self.state.favorites.len());
        for f in &self.state.favorites {
            let sid = to_portable_sid(
                &f.sid,
                &f.plugin_id,
                &cms_keys,
                &remote_sid_map,
                prefer_hongguo_plugin_sid,
            );
            if sid.is_empty() || !emitted_fav_sids.insert(sid.clone()) {
                continue;
            }
            portable_favs.push(json!({
                "sid": sid,
                "title": f.title,
                "cover": f.cover,
                "updatedAtMs": f.updated_at_ms
            }));
        }
        // PC novel shelf (idj1 `type: "novel"`); phones ignore the key, PC merges it on import.
        let portable_novels: Vec<Value> = self
            .state
            .novel_shelf
            .iter()
            .map(|r| {
                json!({
                    "pluginId": r.plugin_id,
                    "bookId": r.book_id,
                    "title": r.title,
                    "author": r.author,
                    "cover": r.cover,
                    "chapterId": r.chapter_id,
                    "chapterIndex": r.chapter_index,
                    "chapterTitle": r.chapter_title,
                    "chapterCount": r.chapter_count,
                    "progressRatio": r.progress_ratio,
                    "updatedAtMs": r.updated_at_ms
                })
            })
            .collect();

        // 只用同一轮同步拿到的云端归档；不再持久化旧副本，避免把过期的手机原生段推回云端
        let mut archive = remote
            .filter(|v| v.is_object())
            .cloned()
            .unwrap_or_else(|| json!({}));
        if let Some(obj) = archive.as_object_mut() {
            // iOS `AppBackup.Archive` declares these sections as non-optional dictionaries. Swift's
            // synthesized Codable ignores property defaults, so a missing key throws `keyNotFound`
            // and the phone reports 「备份文件已损坏或版本不受支持」. A desktop-first backup has no
            // peer carryover to inherit them from, so seed empty maps instead of omitting them.
            for key in ["pluginFiles", "tvboxFiles", "novelFiles"] {
                if !obj.contains_key(key) {
                    obj.insert(key.into(), json!({}));
                }
            }
            obj.insert("magic".into(), json!("idjbackup-v1"));
            obj.insert("version".into(), json!(1));
            // Match iOS Swift JSONDecoder Date & Android AppBackup.kt (seconds since 2001-01-01 Apple reference date)
            let apple_ref_sec = (chrono::Utc::now().timestamp_millis() as f64 / 1000.0) - 978_307_200.0;
            obj.insert("createdAt".into(), json!(apple_ref_sec));
            obj.insert("appVersion".into(), json!(format!("{}-desktop", APP_VERSION)));
            let mut portable = obj
                .get("portable")
                .cloned()
                .filter(|v| v.is_object())
                .unwrap_or_else(|| json!({}));
            if let Some(pobj) = portable.as_object_mut() {
                let now_ms = chrono::Utc::now().timestamp_millis();
                pobj.insert("progress".into(), json!(portable_progress));
                if !corrupted_progress_sids.is_empty() {
                    record_portable_deleted_tombstones(
                        pobj,
                        "progressMeta",
                        &corrupted_progress_sids,
                        &emitted_progress_sids,
                        now_ms,
                        false,
                    );
                }
                pobj.insert("favorites".into(), json!(portable_favs));
                if !corrupted_fav_sids.is_empty() {
                    record_portable_deleted_tombstones(
                        pobj,
                        "favoritesMeta",
                        &corrupted_fav_sids,
                        &emitted_fav_sids,
                        now_ms,
                        true,
                    );
                }
                pobj.insert("novelShelf".into(), json!(portable_novels));
                write_portable(pobj, fragment, tombstones);
                if !portable_accounts.is_empty() {
                    pobj.insert("pluginAccounts".into(), json!(portable_accounts));
                }
                let mut music_obj = pobj
                    .get("music")
                    .cloned()
                    .filter(|v| v.is_object())
                    .unwrap_or_else(|| json!({}));
                if let Some(mobj) = music_obj.as_object_mut() {
                    let sources = [
                        ("musicFreePlugins", portable_mf_plugins),
                        ("lxSources", portable_lx_sources),
                        ("nasConfigs", portable_nas_configs),
                    ];
                    for (key, local) in sources {
                        let merged = overlay_by_id(mobj.get(key).and_then(|v| v.as_array()), local, "id");
                        if !merged.is_empty() {
                            mobj.insert(key.into(), json!(merged));
                        }
                    }
                    let remote_favs = mobj.get("favorites").and_then(|v| v.as_array());
                    let (favorites, dropped_music_ids) =
                        export_favorites_with_cleanup(remote_favs, &self.state.music_favorites);
                    if !favorites.is_empty() {
                        mobj.insert("favorites".into(), json!(favorites));
                    }
                    if !dropped_music_ids.is_empty() {
                        record_music_fav_deleted_tombstones(mobj, &dropped_music_ids, now_ms);
                    }
                    let remote_pls = mobj.get("playlists").and_then(|v| v.as_array());
                    if !self.state.music_local_playlists.is_empty()
                        || remote_pls.is_some()
                        || !self.state.deleted_music_playlists.is_empty()
                    {
                        let exported_pls = export_playlists(
                            remote_pls,
                            &self.state.music_local_playlists,
                            &self.state.deleted_music_playlists,
                        );
                        if !exported_pls.is_empty() || remote_pls.is_some() {
                            mobj.insert("playlists".into(), json!(exported_pls));
                        }
                    }
                    if !self.state.deleted_music_playlists.is_empty() {
                        merge_music_playlist_deleted_tombstones(mobj, &self.state.deleted_music_playlists);
                    }
                    // 播放会话（跨端续播）：时间戳新的那份留下；恢复阶段已按 LWW 写回 state
                    if let Some(pb) = self.state.music_playback.as_ref().filter(|v| v.is_object()) {
                        let local_ts = pb.get("updatedAtMs").and_then(|v| v.as_i64()).unwrap_or(0);
                        let remote_ts = mobj
                            .get("playback")
                            .and_then(|v| v.get("updatedAtMs"))
                            .and_then(|v| v.as_i64())
                            .unwrap_or(0);
                        if local_ts >= remote_ts {
                            // 本机 state 存全量队列，导出归档只带当前曲目附近最多 60 首（控制归档体积）
                            mobj.insert("playback".into(), playback_for_sync(pb));
                        }
                    }
                }
                pobj.insert("music".into(), music_obj);
                pobj.insert("desktopMusicPlugins".into(), json!(self.state.music_plugins));
                pobj.insert("desktopLiveSources".into(), json!(self.state.live_sources));
            }
            obj.insert("portable".into(), portable);
        }
        archive
    }

    /// Smart-merges an `.idjbackup` binary (iOS/Android raw-deflate or legacy PC zlib) or plain JSON payload.
    /// 手动导入没有基线：配置按「云端优先、本机独有保留、删除记录生效」合并。
    pub fn import_idjbackup(&mut self, raw: &[u8]) -> Result<Value, String> {
        let archive = decode_idjbackup(raw)?;
        let local = crate::sync::fragment::local_view(self);
        self.restore_archive(&archive, &local, None)
            .map(|(summary, _)| summary)
    }

    /// 恢复归档：配置（`portable` 里的首页设置、开关、采集站、订阅、插件）走三方合并，
    /// 观看进度、收藏、音乐、小说等按时间戳并集合并。返回导入统计和配置的合并结果。
    pub fn restore_archive(
        &mut self,
        archive: &Value,
        local: &SyncDoc,
        base: Option<&SyncDoc>,
    ) -> Result<(Value, SyncDoc), String> {
        let empty_portable = json!({});
        let portable_root = archive.get("portable").unwrap_or(&empty_portable);
        let (merged_config, applied) = crate::sync::apply::restore_config(self, portable_root, local, base);

        let mut merged_history = 0usize;
        let mut merged_favs = 0usize;
        let mut merged_music = 0usize;
        let mut merged_novels = 0usize;

        if let Some(portable) = archive.get("portable") {
            if let Some(acc_map) = portable.get("pluginAccounts").and_then(|v| v.as_object()) {
                for (pid, val) in acc_map {
                    let nickname = val
                        .get("nickname")
                        .and_then(|v| v.as_str())
                        .unwrap_or("")
                        .to_string();
                    if nickname.is_empty() {
                        continue;
                    }
                    let prof = PluginAccountProfile {
                        id: val.get("id").and_then(|v| v.as_str()).unwrap_or("").to_string(),
                        nickname,
                        avatar_url: val
                            .get("avatarURL")
                            .or_else(|| val.get("avatarUrl"))
                            .and_then(|v| v.as_str())
                            .unwrap_or("")
                            .to_string(),
                        subtitle: val
                            .get("subtitle")
                            .and_then(|v| v.as_str())
                            .unwrap_or("")
                            .to_string(),
                        ..Default::default()
                    };
                    self.state.account_profiles.entry(pid.clone()).or_insert(prof);
                }
            }
            if let Some(arr) = portable.get("progress").and_then(|v| v.as_array()) {
                for item in arr {
                    let raw_sid = item.get("sid").and_then(|v| v.as_str()).unwrap_or("").to_string();
                    if raw_sid.is_empty() {
                        continue;
                    }
                    let (sid, plugin_id) = normalize_desktop_sid(&raw_sid, "");
                    let updated = item.get("updatedAtMs").and_then(|v| v.as_i64()).unwrap_or(0);
                    let entry = WatchProgress {
                        sid: sid.clone(),
                        plugin_id,
                        title: item
                            .get("title")
                            .and_then(|v| v.as_str())
                            .unwrap_or("")
                            .to_string(),
                        cover: item
                            .get("cover")
                            .and_then(|v| v.as_str())
                            .unwrap_or("")
                            .to_string(),
                        ep_index: item.get("epIndex").and_then(|v| v.as_u64()).unwrap_or(0) as usize,
                        ep: item.get("ep").and_then(|v| v.as_u64()).unwrap_or(1) as usize,
                        sec: item.get("sec").and_then(|v| v.as_f64()).unwrap_or(0.0),
                        dur: item.get("dur").and_then(|v| v.as_f64()).unwrap_or(0.0),
                        updated_at_ms: updated,
                        ep_title: item
                            .get("epTitle")
                            .and_then(|v| v.as_str())
                            .map(|s| s.to_string()),
                        ep_group: item
                            .get("epGroup")
                            .and_then(|v| v.as_str())
                            .map(|s| s.to_string()),
                    };
                    if let Some(ex) = self.state.history.iter_mut().find(|h| h.sid == sid) {
                        if merge_watch_progress(ex, entry) {
                            merged_history += 1;
                        }
                    } else {
                        self.state.history.push(entry);
                        merged_history += 1;
                    }
                }
            }
            if let Some(meta) = portable.get("progressMeta").and_then(|v| v.as_object()) {
                let cleared_at = meta.get("clearedAt").and_then(|v| v.as_i64()).unwrap_or(0);
                let deleted = parse_portable_tombstone_map(meta.get("deleted"));
                if cleared_at > 0 || !deleted.is_empty() {
                    self.state.history.retain(|h| {
                        let del_ts = deleted.get(&h.sid).copied().unwrap_or(0).max(cleared_at);
                        del_ts <= 0 || h.updated_at_ms > del_ts
                    });
                }
            }
            self.normalize_and_dedup_history();
            self.state
                .history
                .sort_by(|a, b| b.updated_at_ms.cmp(&a.updated_at_ms));

            if let Some(arr) = portable.get("favorites").and_then(|v| v.as_array()) {
                for item in arr {
                    let raw_sid = item.get("sid").and_then(|v| v.as_str()).unwrap_or("").to_string();
                    if raw_sid.is_empty() {
                        continue;
                    }
                    let (sid, plugin_id) = normalize_desktop_sid(&raw_sid, "");
                    let incoming = FavoriteMedia {
                        sid: sid.clone(),
                        plugin_id,
                        title: item
                            .get("title")
                            .and_then(|v| v.as_str())
                            .unwrap_or("")
                            .to_string(),
                        cover: item
                            .get("cover")
                            .and_then(|v| v.as_str())
                            .unwrap_or("")
                            .to_string(),
                        updated_at_ms: item.get("updatedAtMs").and_then(|v| v.as_i64()).unwrap_or(0),
                    };
                    if let Some(ex) = self.state.favorites.iter_mut().find(|f| f.sid == sid) {
                        merge_favorite_media(ex, incoming);
                    } else {
                        self.state.favorites.push(incoming);
                        merged_favs += 1;
                    }
                }
            }
            if let Some(meta) = portable.get("favoritesMeta").and_then(|v| v.as_object()) {
                let cleared_at = meta.get("clearedAt").and_then(|v| v.as_i64()).unwrap_or(0);
                let added = parse_portable_tombstone_map(meta.get("added"));
                let deleted = parse_portable_tombstone_map(meta.get("deleted"));
                if cleared_at > 0 || !deleted.is_empty() {
                    self.state.favorites.retain(|f| {
                        let add_ts = f.updated_at_ms.max(added.get(&f.sid).copied().unwrap_or(0));
                        let del_ts = deleted.get(&f.sid).copied().unwrap_or(0);
                        if del_ts > 0 {
                            add_ts > del_ts && add_ts > cleared_at
                        } else if cleared_at > 0 {
                            add_ts > cleared_at
                        } else {
                            true
                        }
                    });
                }
            }
            self.normalize_and_dedup_favorites();
            if let Some(music) = portable.get("music").and_then(|v| v.as_object()) {
                if let Some(mf_arr) = music.get("musicFreePlugins").and_then(|v| v.as_array()) {
                    for item in mf_arr {
                        let id = item.get("id").and_then(|v| v.as_str()).unwrap_or("").to_string();
                        let name = item
                            .get("name")
                            .and_then(|v| v.as_str())
                            .unwrap_or("")
                            .to_string();
                        let script = item
                            .get("script")
                            .and_then(|v| v.as_str())
                            .unwrap_or("")
                            .to_string();
                        if id.is_empty() || script.is_empty() {
                            continue;
                        }
                        let src_url = item
                            .get("sourceURL")
                            .or_else(|| item.get("srcUrl"))
                            .and_then(|v| v.as_str())
                            .map(|s| s.to_string());
                        let added_at = item.get("addedAtMs").and_then(|v| v.as_i64()).unwrap_or(0);
                        let cfg = MusicPluginConfig {
                            id: id.clone(),
                            protocol: "musicfree".into(),
                            name: if name.is_empty() { id.clone() } else { name.clone() },
                            version: item
                                .get("version")
                                .and_then(|v| v.as_str())
                                .unwrap_or("1.0")
                                .to_string(),
                            author: item
                                .get("author")
                                .and_then(|v| v.as_str())
                                .unwrap_or("")
                                .to_string(),
                            source_url: src_url.clone(),
                            script,
                            enabled: item.get("enabled").and_then(|v| v.as_bool()).unwrap_or(true),
                            capabilities: item
                                .get("capabilities")
                                .and_then(|v| v.as_array())
                                .map(|a| {
                                    a.iter()
                                        .filter_map(|x| x.as_str().map(|s| s.to_string()))
                                        .collect()
                                })
                                .unwrap_or_default(),
                            nas_config: None,
                            added_at_ms: added_at,
                            last_error: None,
                        };
                        let existing_idx = self.state.music_plugins.iter().position(|m| {
                            m.protocol == "musicfree"
                                && (m.id == cfg.id
                                    || (src_url.is_some() && m.source_url == src_url)
                                    || m.name.eq_ignore_ascii_case(&cfg.name))
                        });
                        if let Some(i) = existing_idx {
                            if added_at >= self.state.music_plugins[i].added_at_ms {
                                self.state.music_plugins[i] = cfg;
                            }
                        } else {
                            self.state.music_plugins.push(cfg);
                            merged_music += 1;
                        }
                    }
                }
                if let Some(lx_arr) = music.get("lxSources").and_then(|v| v.as_array()) {
                    for item in lx_arr {
                        let id = item.get("id").and_then(|v| v.as_str()).unwrap_or("").to_string();
                        let script = item
                            .get("script")
                            .and_then(|v| v.as_str())
                            .unwrap_or("")
                            .to_string();
                        if id.is_empty() || script.is_empty() {
                            continue;
                        }
                        if !self
                            .state
                            .music_plugins
                            .iter()
                            .any(|m| m.protocol == "lx" && m.id == id)
                        {
                            self.state.music_plugins.push(MusicPluginConfig {
                                id: id.clone(),
                                protocol: "lx".into(),
                                name: item
                                    .get("name")
                                    .and_then(|v| v.as_str())
                                    .unwrap_or(&id)
                                    .to_string(),
                                version: item
                                    .get("version")
                                    .and_then(|v| v.as_str())
                                    .unwrap_or("1.0")
                                    .to_string(),
                                author: item
                                    .get("author")
                                    .and_then(|v| v.as_str())
                                    .unwrap_or("")
                                    .to_string(),
                                source_url: item
                                    .get("sourceURL")
                                    .and_then(|v| v.as_str())
                                    .map(|s| s.to_string()),
                                script,
                                enabled: item.get("enabled").and_then(|v| v.as_bool()).unwrap_or(true),
                                capabilities: vec!["resolve".into()],
                                nas_config: None,
                                added_at_ms: item.get("addedAtMs").and_then(|v| v.as_i64()).unwrap_or(0),
                                last_error: None,
                            });
                            merged_music += 1;
                        }
                    }
                }
                if let Some(nas_arr) = music.get("nasConfigs").and_then(|v| v.as_array()) {
                    for item in nas_arr {
                        let server_url = item
                            .get("serverURL")
                            .or_else(|| item.get("serverUrl"))
                            .and_then(|v| v.as_str())
                            .unwrap_or("")
                            .trim()
                            .to_string();
                        if server_url.is_empty() {
                            continue;
                        }
                        let kind = item
                            .get("kind")
                            .and_then(|v| v.as_str())
                            .unwrap_or("navidrome")
                            .to_ascii_lowercase();
                        let name = item
                            .get("name")
                            .and_then(|v| v.as_str())
                            .filter(|s| !s.trim().is_empty())
                            .unwrap_or(&kind)
                            .to_string();
                        let username = item
                            .get("username")
                            .and_then(|v| v.as_str())
                            .unwrap_or("")
                            .to_string();
                        let password = item
                            .get("password")
                            .and_then(|v| v.as_str())
                            .unwrap_or("")
                            .to_string();
                        let enabled = item.get("enabled").and_then(|v| v.as_bool()).unwrap_or(true);
                        let id = item
                            .get("id")
                            .and_then(|v| v.as_str())
                            .filter(|s| !s.is_empty())
                            .map(|s| s.to_string())
                            .unwrap_or_else(|| format!("nas_{}", uuid::Uuid::new_v4().simple()));
                        let dup = self.state.music_plugins.iter().any(|m| {
                            m.protocol == "nas"
                                && (m.id == id
                                    || m.nas_config.as_ref().is_some_and(|n| {
                                        n.kind.eq_ignore_ascii_case(&kind)
                                            && n.server_url.trim_end_matches('/')
                                                == server_url.trim_end_matches('/')
                                    }))
                        });
                        if !dup {
                            self.state.music_plugins.push(MusicPluginConfig {
                                id,
                                protocol: "nas".into(),
                                name,
                                version: "1.0.0".into(),
                                author: format!("个人 NAS · {}", kind),
                                source_url: Some(server_url.clone()),
                                script: String::new(),
                                enabled,
                                capabilities: vec!["search".into(), "mediaSource".into(), kind.clone()],
                                nas_config: Some(NasMusicConfig {
                                    kind,
                                    server_url,
                                    username,
                                    password,
                                }),
                                added_at_ms: chrono::Utc::now().timestamp_millis(),
                                last_error: None,
                            });
                            merged_music += 1;
                        }
                    }
                }
                let mut alive_remote_music_keys: HashSet<String> = HashSet::new();
                if let Some(fav_arr) = music.get("favorites").and_then(|v| v.as_array()) {
                    // 兼容旧版桌面直接序列化的 `MusicTrack` 和手机端便携格式（`MusicTrackItem`），按跨端规范键去重
                    for tr in fav_arr.iter().filter_map(track_from_portable) {
                        if tr.id.is_empty() {
                            continue;
                        }
                        let ckey = canonical_track_key(&tr);
                        alive_remote_music_keys.insert(ckey.clone());
                        if !self
                            .state
                            .music_favorites
                            .iter()
                            .any(|f| canonical_track_key(f) == ckey)
                        {
                            self.state.music_favorites.push(tr);
                        }
                    }
                }
                if let Some(sync_meta) = music.get("syncMeta").and_then(|v| v.as_object()) {
                    let fav_added = parse_raw_ts_map(sync_meta.get("favAdded"));
                    let fav_deleted = parse_raw_ts_map(sync_meta.get("favDeleted"));
                    if !fav_deleted.is_empty() {
                        self.state.music_favorites.retain(|tr| {
                            let pid = portable_track_id(tr);
                            let ckey = canonical_track_key(tr);
                            // 云端仍活跃的曲目（例如只删除了旧版重复 id）不能误删
                            if alive_remote_music_keys.contains(&ckey) {
                                let del_exact = fav_deleted.get(&pid).copied().unwrap_or(0);
                                let add_exact = fav_added.get(&pid).copied().unwrap_or(0);
                                return del_exact <= 0 || add_exact > del_exact;
                            }
                            let del_ts = fav_deleted
                                .get(&pid)
                                .copied()
                                .unwrap_or(0)
                                .max(fav_deleted.get(&ckey).copied().unwrap_or(0));
                            let add_ts = fav_added
                                .get(&pid)
                                .copied()
                                .unwrap_or(0)
                                .max(fav_added.get(&ckey).copied().unwrap_or(0));
                            del_ts <= 0 || add_ts > del_ts
                        });
                    }
                    let remote_del_pls = parse_raw_ts_map(sync_meta.get("deletedPlaylists"));
                    for (pl_id, ts) in remote_del_pls {
                        if ts <= 0 {
                            continue;
                        }
                        let entry = self.state.deleted_music_playlists.entry(pl_id).or_insert(0);
                        if ts > *entry {
                            *entry = ts;
                        }
                    }
                    trim_btreemap_ts(&mut self.state.deleted_music_playlists, 500);
                }
                if let Some(pl_arr) = music.get("playlists").and_then(|v| v.as_array()) {
                    for pl in pl_arr.iter().filter_map(playlist_from_portable) {
                        let del_ts = self
                            .state
                            .deleted_music_playlists
                            .get(&pl.id)
                            .copied()
                            .unwrap_or(0);
                        if del_ts > 0 && pl.created_at_ms <= del_ts {
                            continue;
                        }
                        if let Some(existing) = self
                            .state
                            .music_local_playlists
                            .iter_mut()
                            .find(|p| p.id == pl.id)
                        {
                            let mut seen: HashSet<String> =
                                existing.tracks.iter().map(canonical_track_key).collect();
                            for tr in pl.tracks {
                                if seen.insert(canonical_track_key(&tr)) {
                                    existing.tracks.push(tr);
                                }
                            }
                            existing.track_count = existing.tracks.len();
                            existing.subtitle = format!("自建歌单 · {} 首", existing.track_count);
                            if existing.cover.trim().is_empty() {
                                existing.cover = pl.cover;
                            }
                            if existing.created_at_ms <= 0 && pl.created_at_ms > 0 {
                                existing.created_at_ms = pl.created_at_ms;
                            }
                        } else {
                            self.state.music_local_playlists.push(pl);
                        }
                    }
                }
                if !self.state.deleted_music_playlists.is_empty() {
                    let deleted = &self.state.deleted_music_playlists;
                    self.state.music_local_playlists.retain(|pl| {
                        let del_ts = deleted.get(&pl.id).copied().unwrap_or(0);
                        del_ts <= 0 || pl.created_at_ms > del_ts
                    });
                }
                dedup_local_music_favorites(&mut self.state.music_favorites);
                dedup_local_music_playlists(&mut self.state.music_local_playlists);
                // 播放会话（曲目/队列/进度/播放模式）：两端都按 updatedAtMs 取胜（LWW），本机较新则保留本机
                if let Some(pb) = music.get("playback").filter(|v| v.is_object()) {
                    let inc_ts = pb.get("updatedAtMs").and_then(|v| v.as_i64()).unwrap_or(0);
                    let cur_ts = self
                        .state
                        .music_playback
                        .as_ref()
                        .and_then(|v| v.get("updatedAtMs"))
                        .and_then(|v| v.as_i64())
                        .unwrap_or(0);
                    let usable = pb
                        .get("track")
                        .and_then(|t| t.get("id"))
                        .and_then(|v| v.as_str())
                        .is_some_and(|s| !s.trim().is_empty());
                    if usable && inc_ts > cur_ts {
                        self.state.music_playback = Some(pb.clone());
                    }
                }
            }
            if let Some(arr) = portable.get("desktopMusicPlugins").and_then(|v| v.as_array()) {
                for item in arr {
                    if let Ok(cfg) = serde_json::from_value::<MusicPluginConfig>(item.clone()) {
                        if !self
                            .state
                            .music_plugins
                            .iter()
                            .any(|m| same_music_plugin(m, &cfg))
                        {
                            self.state.music_plugins.push(cfg);
                            merged_music += 1;
                        }
                    }
                }
            }
            if let Some(arr) = portable.get("desktopLiveSources").and_then(|v| v.as_array()) {
                for item in arr {
                    if let Ok(src) = serde_json::from_value::<LivePlaylistSource>(item.clone()) {
                        if !self
                            .state
                            .live_sources
                            .iter()
                            .any(|l| l.id == src.id || (src.url.is_some() && l.url == src.url))
                        {
                            self.state.live_sources.push(src);
                        }
                    }
                }
            }
        }
        // Novel shelf merge: identity (pluginId, bookId), newest read position wins.
        if let Some(arr) = archive
            .get("portable")
            .and_then(|p| p.get("novelShelf"))
            .and_then(|v| v.as_array())
        {
            for item in arr {
                let plugin_id = item
                    .get("pluginId")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .trim()
                    .to_string();
                let book_id = item
                    .get("bookId")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .trim()
                    .to_string();
                let title = item
                    .get("title")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .trim()
                    .to_string();
                if plugin_id.is_empty() || book_id.is_empty() || title.is_empty() {
                    continue;
                }
                let incoming = NovelShelfEntry {
                    plugin_id: plugin_id.clone(),
                    book_id: book_id.clone(),
                    title,
                    author: item
                        .get("author")
                        .and_then(|v| v.as_str())
                        .unwrap_or("")
                        .to_string(),
                    cover: item
                        .get("cover")
                        .and_then(|v| v.as_str())
                        .unwrap_or("")
                        .to_string(),
                    chapter_id: item
                        .get("chapterId")
                        .and_then(|v| v.as_str())
                        .unwrap_or("")
                        .to_string(),
                    chapter_index: item.get("chapterIndex").and_then(|v| v.as_i64()).unwrap_or(0) as i32,
                    chapter_title: item
                        .get("chapterTitle")
                        .and_then(|v| v.as_str())
                        .unwrap_or("")
                        .to_string(),
                    chapter_count: item.get("chapterCount").and_then(|v| v.as_i64()).unwrap_or(0) as i32,
                    progress_ratio: item.get("progressRatio").and_then(|v| v.as_f64()).unwrap_or(0.0),
                    updated_at_ms: item.get("updatedAtMs").and_then(|v| v.as_i64()).unwrap_or(0),
                };
                match self
                    .state
                    .novel_shelf
                    .iter_mut()
                    .find(|r| r.plugin_id == plugin_id && r.book_id == book_id)
                {
                    Some(cur) => {
                        if incoming.updated_at_ms >= cur.updated_at_ms {
                            *cur = incoming;
                            merged_novels += 1;
                        }
                    }
                    None => {
                        self.state.novel_shelf.push(incoming);
                        merged_novels += 1;
                    }
                }
            }
        }
        self.save()?;
        let summary = json!({
            "plugins": applied.get("pluginBundles").copied().unwrap_or(0),
            "subscriptions": applied.get("pluginSubscriptions").copied().unwrap_or(0),
            "history": merged_history,
            "favorites": merged_favs,
            "cmsSites": applied.get("cmsSites").copied().unwrap_or(0),
            "musicPlugins": merged_music,
            "novelShelf": merged_novels,
            "tgChannels": applied.get("tgChannels").copied().unwrap_or(0)
        });
        Ok((summary, merged_config))
    }
}

/// 解出 `.idjbackup` 归档 JSON：iOS / Android 的 raw deflate、旧版 PC 的 zlib、gzip 或纯 JSON。
pub fn decode_idjbackup(raw: &[u8]) -> Result<Value, String> {
    let json_bytes = if let Some(payload) = raw.strip_prefix(IDJB_HEADER) {
        inflate_payload(payload)?
    } else if raw.starts_with(&[0x1f, 0x8b]) {
        read_limited(GzDecoder::new(raw), MAX_BACKUP_DECOMPRESSED_BYTES)
            .map_err(|e| format!("Gzip 备份解压失败：{}", e))?
    } else {
        // Strip optional UTF-8 BOM from plain JSON backups
        raw.strip_prefix(&[0xEF, 0xBB, 0xBF]).unwrap_or(raw).to_vec()
    };
    if json_bytes.len() > MAX_BACKUP_DECOMPRESSED_BYTES {
        return Err("备份解压后超过 128 MiB 上限".to_string());
    }
    let archive: Value =
        serde_json::from_slice(&json_bytes).map_err(|e| format!("备份 JSON 解析失败：{}", e))?;
    if archive.get("magic").and_then(|v| v.as_str()) != Some("idjbackup-v1") {
        return Err("不是有效的 .idjbackup 备份文件".to_string());
    }
    Ok(archive)
}

fn inflate_payload(payload: &[u8]) -> Result<Vec<u8>, String> {
    // 1) Try RFC 1951 raw deflate first (iOS AppBackup.swift + Android AppBackup.kt + PC v1.0.4+)
    if let Ok(buf) = read_limited(DeflateDecoder::new(payload), MAX_BACKUP_DECOMPRESSED_BYTES) {
        if !buf.is_empty() {
            return Ok(buf);
        }
    }
    // 2) Fallback: zlib-wrapped deflate (PC v1.0.3 legacy backups)
    if let Ok(zbuf) = read_limited(ZlibDecoder::new(payload), MAX_BACKUP_DECOMPRESSED_BYTES) {
        if !zbuf.is_empty() {
            return Ok(zbuf);
        }
    }
    // 3) Fallback: gzip
    let gbuf = read_limited(GzDecoder::new(payload), MAX_BACKUP_DECOMPRESSED_BYTES)
        .map_err(|e| format!("备份文件解压失败（已尝试 raw-deflate / zlib / gzip）：{}", e))?;
    Ok(gbuf)
}

fn read_limited<R: Read>(reader: R, limit: usize) -> Result<Vec<u8>, String> {
    let mut out = Vec::new();
    reader
        .take(limit as u64 + 1)
        .read_to_end(&mut out)
        .map_err(|e| e.to_string())?;
    if out.len() > limit {
        return Err(format!("解压内容超过 {} MiB 上限", limit / (1024 * 1024)));
    }
    Ok(out)
}

#[cfg(test)]
mod backup_limit_tests {
    use super::*;

    #[test]
    fn bounded_backup_reader_rejects_expansion_past_limit() {
        let mut encoder = DeflateEncoder::new(Vec::new(), Compression::default());
        encoder.write_all(&vec![b'x'; 1024]).unwrap();
        let compressed = encoder.finish().unwrap();
        assert!(read_limited(DeflateDecoder::new(compressed.as_slice()), 100).is_err());
    }
}

/// 编码归档：`IDJB\x01` + RFC 1951 raw deflate，与 iOS `NSData.compressed(using: .zlib)`、Android `Deflater(nowrap = true)` 一致。
pub fn encode_idjbackup(archive: &Value) -> Result<Vec<u8>, String> {
    let json_bytes = serde_json::to_vec(archive).map_err(|e| e.to_string())?;
    let mut encoder = DeflateEncoder::new(Vec::new(), Compression::default());
    encoder.write_all(&json_bytes).map_err(|e| e.to_string())?;
    let compressed = encoder.finish().map_err(|e| e.to_string())?;
    let mut out = Vec::with_capacity(IDJB_HEADER.len() + compressed.len());
    out.extend_from_slice(IDJB_HEADER);
    out.extend_from_slice(&compressed);
    Ok(out)
}

pub fn read_file_bytes(path: &Path) -> Result<Vec<u8>, String> {
    std::fs::read(path).map_err(|e| format!("读取文件失败：{}", e))
}

/// Normalizes cross-platform portable watch-history/favorite SIDs into Desktop's `<pluginId>:<rawId>` form.
/// Handles:
/// - iOS/Android portable plugin SID: `plugin:<pluginId>:<base64url(rawId)>` -> `<pluginId>:<rawId>`
/// - Legacy bare numeric Hongguo SID: `7451234567890` -> `com.iduanju.hongguo:7451234567890`
/// - iOS/Android MacCMS SID: `cms:<cmsKey>:<vodId>` -> `<cmsKey>:<vodId>` (matching Desktop's `MediaItem.sid`)
/// - Legacy iOS `hg:` and slash-separated `tg:` SIDs
/// - Already-normalized Desktop SID: `<pluginId>:<rawId>`
pub fn normalize_desktop_sid(raw_sid: &str, existing_plugin_id: &str) -> (String, String) {
    let trimmed = raw_sid.trim();
    if let Some(rest) = trimmed.strip_prefix("plugin:") {
        let mut parts = rest.splitn(2, ':');
        if let (Some(pid), Some(b64_id)) = (parts.next(), parts.next()) {
            if !pid.is_empty() && !b64_id.is_empty() {
                if let Ok(bytes) = B64_URL.decode(b64_id).or_else(|_| B64.decode(b64_id)) {
                    if let Ok(decoded) = String::from_utf8(bytes) {
                        if !decoded.is_empty() {
                            return (format!("{}:{}", pid, decoded), pid.to_string());
                        }
                    }
                }
                return (format!("{}:{}", pid, b64_id), pid.to_string());
            }
        }
    }
    if !trimmed.is_empty() && trimmed.chars().all(|c| c.is_ascii_digit()) {
        let pid = "com.iduanju.hongguo".to_string();
        return (format!("{}:{}", pid, trimmed), pid);
    }
    if let Some(rest) = trimmed.strip_prefix("cms:") {
        if let Some((key, vod_raw)) = rest.split_once(':') {
            let vod = vod_raw.split('#').next().unwrap_or(vod_raw);
            if !key.is_empty() && !vod.is_empty() {
                return (format!("{}:{}", key, vod), key.to_string());
            }
        }
    }
    if let Some(rest) = trimmed.strip_prefix("hg:") {
        let norm = format!("huangguo:{}", rest.replace('/', "~"));
        return (norm, "huangguo".to_string());
    }
    if let Some(rest) = trimmed.strip_prefix("tg:") {
        let slash_parts: Vec<&str> = rest.split('/').collect();
        if slash_parts.len() == 3
            && slash_parts[1].parse::<i64>().is_ok()
            && slash_parts[2].parse::<i64>().is_ok()
        {
            return (
                format!("tg:{}:{}:{}", slash_parts[0], slash_parts[1], slash_parts[2]),
                "tg".to_string(),
            );
        }
        return (trimmed.to_string(), "tg".to_string());
    }
    if trimmed.starts_with("tvb:") || trimmed.starts_with("tvl:") || trimmed.starts_with("huangguo:") {
        let pid = trimmed.split(':').next().unwrap_or("").to_string();
        return (trimmed.to_string(), pid);
    }
    let clean_existing = existing_plugin_id
        .strip_prefix("cms:")
        .unwrap_or(existing_plugin_id);
    let pid = if !clean_existing.is_empty() && clean_existing != "plugin" {
        clean_existing.to_string()
    } else {
        trimmed.split(':').next().unwrap_or("").to_string()
    };
    (trimmed.to_string(), pid)
}

/// Whether `raw_sid` is already in a valid mobile portable SID format (as opposed to a leaked desktop `<pid>:<rawId>`).
pub fn is_valid_portable_sid(raw_sid: &str) -> bool {
    let trimmed = raw_sid.trim();
    if trimmed.is_empty() {
        return false;
    }
    if trimmed.chars().all(|c| c.is_ascii_digit()) {
        return true;
    }
    if let Some(rest) = trimmed.strip_prefix("plugin:") {
        if let Some((pid, b64)) = rest.split_once(':') {
            return !pid.is_empty() && !b64.is_empty();
        }
        return false;
    }
    if let Some(rest) = trimmed.strip_prefix("cms:") {
        if let Some((key, vod)) = rest.split_once(':') {
            return !key.is_empty() && !vod.is_empty();
        }
        return false;
    }
    trimmed.starts_with("tvb:")
        || trimmed.starts_with("tvl:")
        || trimmed.starts_with("huangguo:")
        || trimmed.starts_with("hg:")
        || trimmed.starts_with("tg:")
}

fn normalize_portable_sid_str(raw_sid: &str) -> String {
    let trimmed = raw_sid.trim();
    if let Some(rest) = trimmed.strip_prefix("hg:") {
        return format!("huangguo:{}", rest.replace('/', "~"));
    }
    if let Some(rest) = trimmed.strip_prefix("tg:") {
        let slash_parts: Vec<&str> = rest.split('/').collect();
        if slash_parts.len() == 3
            && slash_parts[1].parse::<i64>().is_ok()
            && slash_parts[2].parse::<i64>().is_ok()
        {
            return format!("tg:{}:{}:{}", slash_parts[0], slash_parts[1], slash_parts[2]);
        }
    }
    trimmed.to_string()
}

/// Converts a Desktop `<pluginId>:<rawId>` SID back to the cross-platform mobile portable SID format
/// so iOS / Android recognize and deduplicate it without doubling entries.
pub fn to_portable_sid(
    desktop_sid: &str,
    plugin_id: &str,
    cms_keys: &HashSet<String>,
    remote_sid_map: &HashMap<String, String>,
    prefer_hongguo_plugin_sid: bool,
) -> String {
    let (norm_sid, norm_pid) = normalize_desktop_sid(desktop_sid, plugin_id);
    if norm_sid.is_empty() {
        return String::new();
    }
    if let Some(remote_orig) = remote_sid_map.get(&norm_sid) {
        return remote_orig.clone();
    }
    if norm_sid.starts_with("tvb:")
        || norm_sid.starts_with("tvl:")
        || norm_sid.starts_with("huangguo:")
        || norm_sid.starts_with("tg:")
        || norm_sid.starts_with("cms:")
        || norm_sid.starts_with("plugin:")
    {
        return norm_sid;
    }
    let split = if !norm_pid.is_empty() {
        norm_sid
            .strip_prefix(&format!("{norm_pid}:"))
            .map(|raw| (norm_pid.as_str(), raw))
    } else {
        None
    }
    .or_else(|| norm_sid.split_once(':'));

    let Some((pid, raw_id)) = split else {
        return norm_sid;
    };
    if raw_id.is_empty() {
        return norm_sid;
    }
    if cms_keys.contains(pid) {
        return format!("cms:{pid}:{raw_id}");
    }
    if pid == "com.iduanju.hongguo" && raw_id.chars().all(|c| c.is_ascii_digit()) {
        if prefer_hongguo_plugin_sid {
            return format!("plugin:com.iduanju.hongguo:{}", B64_URL.encode(raw_id));
        }
        return raw_id.to_string();
    }
    format!("plugin:{pid}:{}", B64_URL.encode(raw_id))
}

fn collect_remote_sid_context(
    remote_portable: Option<&Value>,
) -> (
    HashMap<String, String>,
    HashMap<String, i64>,
    HashMap<String, i64>,
    bool,
) {
    let mut sid_map: HashMap<String, String> = HashMap::new();
    let mut corrupted_progress: HashMap<String, i64> = HashMap::new();
    let mut corrupted_favs: HashMap<String, i64> = HashMap::new();
    let mut has_hg_plugin = false;
    let mut has_hg_bare = false;

    let mut scan = |field: &str, corrupted: &mut HashMap<String, i64>| {
        let Some(arr) = remote_portable
            .and_then(|p| p.get(field))
            .and_then(|v| v.as_array())
        else {
            return;
        };
        for item in arr {
            let Some(raw_sid) = item.get("sid").and_then(|v| v.as_str()).map(str::trim) else {
                continue;
            };
            if raw_sid.is_empty() {
                continue;
            }
            let (desktop_sid, _) = normalize_desktop_sid(raw_sid, "");
            if is_valid_portable_sid(raw_sid) {
                let norm = normalize_portable_sid_str(raw_sid);
                if norm.starts_with("plugin:com.iduanju.hongguo:") {
                    has_hg_plugin = true;
                } else if norm.chars().all(|c| c.is_ascii_digit()) {
                    has_hg_bare = true;
                }
                sid_map.entry(desktop_sid).or_insert(norm);
            } else {
                let ts = item.get("updatedAtMs").and_then(|v| v.as_i64()).unwrap_or(0);
                let slot = corrupted.entry(raw_sid.to_string()).or_insert(ts);
                *slot = (*slot).max(ts);
            }
        }
    };
    scan("progress", &mut corrupted_progress);
    scan("favorites", &mut corrupted_favs);
    (
        sid_map,
        corrupted_progress,
        corrupted_favs,
        has_hg_plugin && !has_hg_bare,
    )
}

fn record_portable_deleted_tombstones(
    pobj: &mut serde_json::Map<String, Value>,
    meta_key: &str,
    corrupted: &HashMap<String, i64>,
    emitted: &HashSet<String>,
    now_ms: i64,
    strip_added: bool,
) {
    let mut meta = pobj
        .get(meta_key)
        .and_then(|v| v.as_object())
        .cloned()
        .unwrap_or_default();
    let mut deleted = meta
        .get("deleted")
        .and_then(|v| v.as_object())
        .cloned()
        .unwrap_or_default();
    let mut added = if strip_added {
        meta.get("added").and_then(|v| v.as_object()).cloned()
    } else {
        None
    };
    let mut changed = false;
    for (bad_sid, &bad_ts) in corrupted {
        if emitted.contains(bad_sid) {
            continue;
        }
        let prev = deleted.get(bad_sid).and_then(|v| v.as_i64()).unwrap_or(0);
        let prev_add = added
            .as_ref()
            .and_then(|m| m.get(bad_sid))
            .and_then(|v| v.as_i64())
            .unwrap_or(0);
        let ts = now_ms
            .max(bad_ts.saturating_add(1))
            .max(prev_add.saturating_add(1))
            .max(prev);
        deleted.insert(bad_sid.clone(), json!(ts));
        if let Some(ref mut a) = added {
            a.remove(bad_sid);
        }
        changed = true;
    }
    if !changed {
        return;
    }
    trim_ts_map(&mut deleted, 500);
    meta.insert("deleted".into(), Value::Object(deleted));
    if let Some(a) = added {
        meta.insert("added".into(), Value::Object(a));
    }
    pobj.insert(meta_key.into(), Value::Object(meta));
}

fn record_music_fav_deleted_tombstones(
    mobj: &mut serde_json::Map<String, Value>,
    dropped_ids: &[String],
    now_ms: i64,
) {
    let mut meta = mobj
        .get("syncMeta")
        .and_then(|v| v.as_object())
        .cloned()
        .unwrap_or_default();
    let mut deleted = meta
        .get("favDeleted")
        .and_then(|v| v.as_object())
        .cloned()
        .unwrap_or_default();
    let mut added = meta.get("favAdded").and_then(|v| v.as_object()).cloned();
    for bad_id in dropped_ids {
        let prev = deleted.get(bad_id).and_then(|v| v.as_i64()).unwrap_or(0);
        let prev_add = added
            .as_ref()
            .and_then(|m| m.get(bad_id))
            .and_then(|v| v.as_i64())
            .unwrap_or(0);
        let ts = now_ms.max(prev_add.saturating_add(1)).max(prev);
        deleted.insert(bad_id.clone(), json!(ts));
        if let Some(ref mut a) = added {
            a.remove(bad_id);
        }
    }
    trim_ts_map(&mut deleted, 500);
    meta.insert("favDeleted".into(), Value::Object(deleted));
    if let Some(a) = added {
        meta.insert("favAdded".into(), Value::Object(a));
    }
    mobj.insert("syncMeta".into(), Value::Object(meta));
}

fn merge_music_playlist_deleted_tombstones(
    mobj: &mut serde_json::Map<String, Value>,
    local_deleted: &BTreeMap<String, i64>,
) {
    let mut meta = mobj
        .get("syncMeta")
        .and_then(|v| v.as_object())
        .cloned()
        .unwrap_or_default();
    let mut deleted = meta
        .get("deletedPlaylists")
        .and_then(|v| v.as_object())
        .cloned()
        .unwrap_or_default();
    for (id, &ts) in local_deleted {
        if id.trim().is_empty() || ts <= 0 {
            continue;
        }
        let prev = deleted.get(id).and_then(|v| v.as_i64()).unwrap_or(0);
        if ts > prev {
            deleted.insert(id.clone(), json!(ts));
        }
    }
    trim_ts_map(&mut deleted, 500);
    meta.insert("deletedPlaylists".into(), Value::Object(deleted));
    mobj.insert("syncMeta".into(), Value::Object(meta));
}

pub(crate) fn trim_btreemap_ts(map: &mut BTreeMap<String, i64>, limit: usize) {
    if map.len() <= limit {
        return;
    }
    let mut entries: Vec<(String, i64)> = map.iter().map(|(k, &v)| (k.clone(), v)).collect();
    entries.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
    entries.truncate(limit);
    *map = entries.into_iter().collect();
}

fn trim_ts_map(map: &mut serde_json::Map<String, Value>, limit: usize) {
    if map.len() <= limit {
        return;
    }
    let mut entries: Vec<(String, i64)> = map
        .iter()
        .map(|(k, v)| (k.clone(), v.as_i64().unwrap_or(0)))
        .collect();
    entries.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
    entries.truncate(limit);
    *map = entries.into_iter().map(|(k, v)| (k, json!(v))).collect();
}

/// Parses a `deleted` / `added` tombstone map, only honoring valid portable SIDs so tombstones
/// emitted to heal corrupted old-PC SIDs never suppress the surviving canonical item on PC.
fn parse_portable_tombstone_map(val: Option<&Value>) -> HashMap<String, i64> {
    let mut out = HashMap::new();
    let Some(obj) = val.and_then(|v| v.as_object()) else {
        return out;
    };
    for (raw_k, v) in obj {
        if !is_valid_portable_sid(raw_k) {
            continue;
        }
        let Some(ts) = v.as_i64() else { continue };
        let (sid, _) = normalize_desktop_sid(raw_k, "");
        let slot = out.entry(sid).or_insert(ts);
        *slot = (*slot).max(ts);
    }
    out
}

fn parse_raw_ts_map(val: Option<&Value>) -> HashMap<String, i64> {
    let mut out = HashMap::new();
    let Some(obj) = val.and_then(|v| v.as_object()) else {
        return out;
    };
    for (k, v) in obj {
        if let Some(ts) = v.as_i64() {
            out.insert(k.clone(), ts);
        }
    }
    out
}

fn is_placeholder_title(title: &str, sid: &str) -> bool {
    let t = title.trim();
    if t.is_empty() || t == sid {
        return true;
    }
    sid.split_once(':').is_some_and(|(_, raw)| t == raw)
}

fn merge_watch_progress(existing: &mut WatchProgress, mut incoming: WatchProgress) -> bool {
    if incoming.updated_at_ms >= existing.updated_at_ms {
        if is_placeholder_title(&incoming.title, &incoming.sid)
            && !is_placeholder_title(&existing.title, &existing.sid)
        {
            incoming.title = existing.title.clone();
        }
        if incoming.cover.trim().is_empty() && !existing.cover.trim().is_empty() {
            incoming.cover = existing.cover.clone();
        }
        let changed = existing.updated_at_ms != incoming.updated_at_ms
            || existing.ep != incoming.ep
            || existing.ep_index != incoming.ep_index
            || (existing.sec - incoming.sec).abs() > 0.01
            || existing.title != incoming.title
            || existing.cover != incoming.cover;
        *existing = incoming;
        changed
    } else {
        let mut changed = false;
        if is_placeholder_title(&existing.title, &existing.sid)
            && !is_placeholder_title(&incoming.title, &incoming.sid)
        {
            existing.title = incoming.title;
            changed = true;
        }
        if existing.cover.trim().is_empty() && !incoming.cover.trim().is_empty() {
            existing.cover = incoming.cover;
            changed = true;
        }
        changed
    }
}

fn merge_favorite_media(existing: &mut FavoriteMedia, mut incoming: FavoriteMedia) {
    if incoming.updated_at_ms >= existing.updated_at_ms {
        if is_placeholder_title(&incoming.title, &incoming.sid)
            && !is_placeholder_title(&existing.title, &existing.sid)
        {
            incoming.title = existing.title.clone();
        }
        if incoming.cover.trim().is_empty() && !existing.cover.trim().is_empty() {
            incoming.cover = existing.cover.clone();
        }
        *existing = incoming;
    } else {
        if is_placeholder_title(&existing.title, &existing.sid)
            && !is_placeholder_title(&incoming.title, &incoming.sid)
        {
            existing.title = incoming.title;
        }
        if existing.cover.trim().is_empty() && !incoming.cover.trim().is_empty() {
            existing.cover = incoming.cover;
        }
    }
}

fn remap_string_list(list: &mut Vec<String>, remap: &HashMap<&str, &str>) {
    let mut seen: HashSet<String> = HashSet::with_capacity(list.len());
    let mut out: Vec<String> = Vec::with_capacity(list.len());
    for item in list.drain(..) {
        let mapped = remap.get(item.as_str()).map(|s| (*s).to_string()).unwrap_or(item);
        if seen.insert(mapped.clone()) {
            out.push(mapped);
        }
    }
    *list = out;
}

fn same_music_plugin(a: &MusicPluginConfig, b: &MusicPluginConfig) -> bool {
    if a.id == b.id {
        return true;
    }
    if a.protocol != b.protocol {
        return false;
    }
    match a.protocol.as_str() {
        "musicfree" => {
            (a.source_url.is_some() && a.source_url == b.source_url) || a.name.eq_ignore_ascii_case(&b.name)
        }
        "nas" => match (&a.nas_config, &b.nas_config) {
            (Some(na), Some(nb)) => {
                na.kind.eq_ignore_ascii_case(&nb.kind)
                    && na.server_url.trim_end_matches('/') == nb.server_url.trim_end_matches('/')
            }
            _ => false,
        },
        _ => false,
    }
}

#[cfg(test)]
mod sid_tests {
    use super::*;

    #[test]
    fn normalizes_portable_plugin_and_legacy_hongguo_sids() {
        let b64 = B64_URL.encode("7451234567890");
        let portable = format!("plugin:com.iduanju.hongguo:{}", b64);
        assert_eq!(
            normalize_desktop_sid(&portable, "plugin"),
            (
                "com.iduanju.hongguo:7451234567890".into(),
                "com.iduanju.hongguo".into()
            )
        );
        assert_eq!(
            normalize_desktop_sid("7451234567890", ""),
            (
                "com.iduanju.hongguo:7451234567890".into(),
                "com.iduanju.hongguo".into()
            )
        );
        assert_eq!(
            normalize_desktop_sid("com.iduanju.hongguo:7451234567890", "com.iduanju.hongguo"),
            (
                "com.iduanju.hongguo:7451234567890".into(),
                "com.iduanju.hongguo".into()
            )
        );
        assert_eq!(
            normalize_desktop_sid("cms:a1b2c3d4e5:998#1", ""),
            ("a1b2c3d4e5:998".into(), "a1b2c3d4e5".into())
        );
        assert_eq!(
            normalize_desktop_sid("hg:foo/bar", ""),
            ("huangguo:foo~bar".into(), "huangguo".into())
        );
        assert_eq!(
            normalize_desktop_sid("tg:chan/12/3", ""),
            ("tg:chan:12:3".into(), "tg".into())
        );
        let cms_keys: HashSet<String> = ["a1b2c3d4e5".to_string()].into_iter().collect();
        let empty_map = HashMap::new();
        assert_eq!(
            to_portable_sid("a1b2c3d4e5:998", "a1b2c3d4e5", &cms_keys, &empty_map, false),
            "cms:a1b2c3d4e5:998"
        );
        assert_eq!(
            to_portable_sid(
                "com.iduanju.hongguo:7451234567890",
                "com.iduanju.hongguo",
                &cms_keys,
                &empty_map,
                false
            ),
            "7451234567890"
        );
        assert_eq!(
            to_portable_sid(
                "com.example.foo:vid_1",
                "com.example.foo",
                &cms_keys,
                &empty_map,
                false
            ),
            format!("plugin:com.example.foo:{}", B64_URL.encode("vid_1"))
        );
    }
}
