use super::helpers::{extract_headers_map, opt_str_field, parse_lyrics_value, str_field, str_vec};
use super::CoreEngine;
use crate::library::trim_btreemap_ts;
use crate::models::{
    InstalledPlugin, MusicChart, MusicPlaylist, MusicPluginConfig, MusicResolveResult, MusicTrack, PluginType,
};
use crate::music_runtime::{
    fetch_lrclib_lyrics, invoke_lx_source, invoke_musicfree, nas_fetch_tracks, nas_resolve_stream,
    parse_lx_header,
};
use crate::plugin_runtime::invoke_idj1;
use crate::proxy::ProxyTicket;
use crate::security::{is_blocked_private_host, is_safe_playback_url};
use crate::sync::music::{
    canonical_track_key, playback_play_mode_to_portable, track_to_portable, MAX_LOCAL_PLAYBACK_QUEUE,
};
use futures_util::future::join_all;
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use url::Url;

impl CoreEngine {
    // ==================== Unified Music Hub ====================

    pub(super) fn list_music_sources(&self) -> Value {
        let s = self.store.read();
        let mut out = Vec::new();
        for p in &s.state.plugins {
            if p.manifest.kind != PluginType::Music {
                continue;
            }
            let prof = s.state.account_profiles.get(&p.id);
            out.push(json!({
                "id": p.id,
                "name": p.manifest.name,
                "protocol": "idj1",
                "version": p.manifest.version,
                "author": p.manifest.author.name,
                "enabled": p.enabled,
                "capabilities": p.manifest.capabilities,
                "allowsLogin": p.manifest.permissions.login.unwrap_or(false),
                "supportsQrLogin": p.manifest.permissions.login.unwrap_or(false)
                    && p.manifest.capabilities.iter().any(|c| c == "authQrStart")
                    && p.manifest.capabilities.iter().any(|c| c == "authQrPoll"),
                "profile": prof
            }));
        }
        for m in &s.state.music_plugins {
            out.push(json!({
                "id": m.id,
                "name": m.name,
                "protocol": m.protocol,
                "version": m.version,
                "author": m.author,
                "enabled": m.enabled,
                "capabilities": m.capabilities,
                "allowsLogin": false,
                "supportsQrLogin": false,
                "profile": Value::Null
            }));
        }
        json!({ "sources": out })
    }

    pub(super) fn enabled_idj1_music_plugins(
        &self,
        cap: &str,
        filter_pid: Option<&str>,
    ) -> Vec<InstalledPlugin> {
        let s = self.store.read();
        s.state
            .plugins
            .iter()
            .filter(|p| {
                p.enabled
                    && p.manifest.kind == PluginType::Music
                    && (filter_pid.is_none() || filter_pid == Some(p.id.as_str()))
                    && (cap.is_empty() || p.manifest.capabilities.iter().any(|c| c == cap))
            })
            .cloned()
            .collect()
    }

    pub(super) fn parse_idj1_tracks(
        &self,
        raw: Option<&Value>,
        plugin: &InstalledPlugin,
        limit: usize,
    ) -> Vec<MusicTrack> {
        let mut out = Vec::new();
        let mut seen = HashSet::new();
        let Some(arr) = raw.and_then(|v| v.as_array()) else {
            return out;
        };
        for o in arr.iter().take(limit) {
            let sid = str_field(o.get("id"));
            let title = str_field(o.get("title").or_else(|| o.get("name")));
            if sid.is_empty() || title.is_empty() || !seen.insert(sid.clone()) {
                continue;
            }
            let artist = opt_str_field(o.get("artist").or_else(|| o.get("singer")))
                .unwrap_or_else(|| "未知歌手".to_string());
            let album = str_field(o.get("album").or_else(|| o.get("albumName")));
            let raw_cover = str_field(
                o.get("cover")
                    .or_else(|| o.get("artwork"))
                    .or_else(|| o.get("picUrl"))
                    .or_else(|| o.get("pic"))
                    .or_else(|| o.get("img"))
                    .or_else(|| o.get("coverUrl"))
                    .or_else(|| o.get("albumPic")),
            );
            let cover = self.proxy_image_if_needed(&plugin, &raw_cover, None, None);
            let dur_raw = o.get("duration").and_then(|v| v.as_f64()).unwrap_or(0.0);
            let duration_ms = if dur_raw > 10_000.0 {
                dur_raw as i64
            } else {
                (dur_raw * 1000.0) as i64
            };
            let quality_label = opt_str_field(o.get("quality")).unwrap_or_else(|| "标准".to_string());
            let ent = str_field(o.get("entitlement")).to_ascii_lowercase();
            let entitlement = if ent == "preview" || ent == "unavailable" {
                ent
            } else {
                "full".to_string()
            };
            let mut stream_headers = HashMap::new();
            if let Some(h) = o.get("headers").and_then(|v| v.as_object()) {
                for (k, v) in h {
                    if let Some(vs) = v.as_str() {
                        stream_headers.insert(k.clone(), vs.to_string());
                    }
                }
            }
            out.push(MusicTrack {
                id: sid,
                plugin_id: plugin.id.clone(),
                platform: plugin.manifest.name.clone(),
                title,
                artist,
                album,
                cover,
                duration_ms,
                quality_label,
                entitlement,
                extra_hash: opt_str_field(o.get("extraHash")),
                artist_id: opt_str_field(o.get("artistId")),
                album_id: opt_str_field(o.get("albumId")),
                lx_platform: opt_str_field(o.get("lxPlatform")).map(|s| s.to_ascii_lowercase()),
                stream_url: opt_str_field(o.get("url")),
                stream_headers,
                raw: Some(o.clone()),
            });
        }
        out
    }

    pub(super) async fn music_charts(&self, filter_pid: Option<&str>) -> Result<Value, (String, String)> {
        let targets = self.enabled_idj1_music_plugins("charts", filter_pid);
        let futs = targets.into_iter().map(|pl| async move {
            let Ok((_, script, dir)) = self.load_plugin_bundle(&pl.id) else {
                return Vec::new();
            };
            let Ok(raw) = invoke_idj1(
                pl.clone(),
                script,
                dir,
                "charts".into(),
                json!({ "limit": 10 }),
                self.log_sink(),
            )
            .await
            else {
                return Vec::new();
            };
            let arr = raw
                .get("items")
                .and_then(|v| v.as_array())
                .or_else(|| raw.as_array())
                .cloned()
                .unwrap_or_default();
            let mut charts = Vec::new();
            for o in arr.iter().take(10) {
                let cid = str_field(o.get("id"));
                let name = str_field(o.get("name"));
                if cid.is_empty() || name.is_empty() {
                    continue;
                }
                let tracks = self.parse_idj1_tracks(o.get("tracks"), &pl, 100);
                let mut covers = Vec::new();
                let main_cov = self.proxy_image_if_needed(&pl, &str_field(o.get("cover")), None, None);
                if !main_cov.is_empty() {
                    covers.push(main_cov);
                }
                for t in &tracks {
                    if !t.cover.is_empty() && !covers.contains(&t.cover) {
                        covers.push(t.cover.clone());
                        if covers.len() >= 4 {
                            break;
                        }
                    }
                }
                charts.push(MusicChart {
                    id: cid,
                    plugin_id: pl.id.clone(),
                    plugin_name: pl.manifest.name.clone(),
                    name,
                    subtitle: opt_str_field(o.get("subtitle").or_else(|| o.get("updateFrequency")))
                        .unwrap_or_else(|| pl.manifest.name.clone()),
                    updated_label: opt_str_field(o.get("updatedLabel"))
                        .unwrap_or_else(|| "实时更新".to_string()),
                    covers,
                    tracks,
                });
            }
            charts
        });
        let mut all: Vec<MusicChart> = join_all(futs).await.into_iter().flatten().collect();
        // MusicFree 插件的榜单（以前桌面端只读 idj1 插件，安卓端早就带了 MusicFree）
        let mf_targets = self.enabled_musicfree_plugins(filter_pid);
        all.extend(self.musicfree_charts(mf_targets).await);
        // 内置直连榜单（网易云 / QQ / 酷狗）：插件没覆盖到的平台补上，同平台同名榜单不重复
        let builtin = builtin_charts().await;
        let mut seen: HashSet<String> = HashSet::new();
        for c in &all {
            seen.insert(format!(
                "{}|{}",
                chart_tag(&c.plugin_name, &c.name),
                normalize_chart_name(&c.name)
            ));
        }
        for c in builtin {
            if !seen.insert(format!(
                "{}|{}",
                chart_tag(&c.plugin_name, &c.name),
                normalize_chart_name(&c.name)
            )) {
                continue;
            }
            all.push(c);
        }
        Ok(json!({ "charts": all }))
    }

    fn enabled_musicfree_plugins(&self, filter_pid: Option<&str>) -> Vec<MusicPluginConfig> {
        let s = self.store.read();
        s.state
            .music_plugins
            .iter()
            .filter(|m| {
                m.enabled
                    && m.protocol == "musicfree"
                    && (filter_pid.is_none() || filter_pid == Some(m.id.as_str()))
            })
            .cloned()
            .collect()
    }

    fn mf_track_from(&self, t: &Value, src: &MusicPluginConfig) -> Option<MusicTrack> {
        let id = str_field(t.get("id"));
        let title = str_field(t.get("title").or_else(|| t.get("name")));
        if id.is_empty() || title.is_empty() {
            return None;
        }
        let dur_raw = t.get("duration").and_then(|v| v.as_f64()).unwrap_or(0.0);
        let duration_ms = if dur_raw > 10_000.0 {
            dur_raw as i64
        } else {
            (dur_raw * 1000.0) as i64
        };
        let raw_c = str_field(
            t.get("artwork")
                .or_else(|| t.get("cover"))
                .or_else(|| t.get("picUrl"))
                .or_else(|| t.get("pic"))
                .or_else(|| t.get("img")),
        );
        let cover = if raw_c.starts_with("http://") || raw_c.starts_with("https://") {
            let mut hdrs = HashMap::new();
            hdrs.insert(
                "User-Agent".into(),
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36".into(),
            );
            self.proxy.register_image(ProxyTicket {
                url: raw_c,
                headers: hdrs,
                ..Default::default()
            })
        } else {
            raw_c
        };
        Some(MusicTrack {
            id,
            plugin_id: src.id.clone(),
            platform: src.name.clone(),
            title,
            artist: {
                let a = str_field(t.get("artist").or_else(|| t.get("singer")));
                if a.is_empty() { "未知歌手".into() } else { a }
            },
            album: str_field(t.get("album").or_else(|| t.get("albumName"))),
            cover,
            duration_ms,
            quality_label: "标准".into(),
            entitlement: "full".into(),
            raw: Some(t.clone()),
            ..Default::default()
        })
    }

    fn mf_tracks(&self, raw: Option<&Value>, src: &MusicPluginConfig, limit: usize) -> Vec<MusicTrack> {
        let Some(arr) = raw.and_then(|v| v.as_array()) else {
            return Vec::new();
        };
        arr.iter()
            .take(limit)
            .filter_map(|t| self.mf_track_from(t, src))
            .collect()
    }

    /// MusicFree 插件榜单：getTopLists → 取前几块 → getTopListDetail 取曲目。
    async fn musicfree_charts(&self, targets: Vec<MusicPluginConfig>) -> Vec<MusicChart> {
        let futs = targets.into_iter().map(|src| async move {
            let mut out = Vec::new();
            if !src.capabilities.iter().any(|c| c == "topLists") {
                return out;
            }
            let Ok(boards) = invoke_musicfree(src.clone(), "chartBoards".into(), json!({})).await else {
                return out;
            };
            let items = boards
                .get("items")
                .and_then(|v| v.as_array())
                .cloned()
                .unwrap_or_default();
            for board in items.iter().take(4) {
                let Ok(det) = invoke_musicfree(
                    src.clone(),
                    "chartDetail".into(),
                    json!({ "board": board }),
                )
                .await
                else {
                    continue;
                };
                let tracks = self.mf_tracks(det.get("tracks"), &src, 30);
                if tracks.is_empty() {
                    continue;
                }
                let b = det.get("board").unwrap_or(board);
                let name = str_field(b.get("title").or_else(|| b.get("name")));
                if name.is_empty() {
                    continue;
                }
                let raw_id = {
                    let v = str_field(b.get("id"));
                    if v.is_empty() { name.clone() } else { v }
                };
                let mut covers: Vec<String> = Vec::new();
                let main_cover = str_field(b.get("coverImg").or_else(|| b.get("artwork")));
                if !main_cover.is_empty() {
                    covers.push(main_cover);
                }
                for t in tracks.iter().take(3) {
                    if !t.cover.is_empty() && !covers.contains(&t.cover) {
                        covers.push(t.cover.clone());
                    }
                }
                out.push(MusicChart {
                    id: format!("mf:{}:{}", src.id, raw_id),
                    plugin_id: src.id.clone(),
                    plugin_name: src.name.clone(),
                    name,
                    subtitle: {
                        let d = str_field(b.get("description"));
                        if d.is_empty() { src.name.clone() } else { d }
                    },
                    updated_label: format!("{} · 实时榜单", src.name),
                    covers,
                    tracks,
                });
            }
            out
        });
        join_all(futs).await.into_iter().flatten().collect()
    }

    fn parse_idj1_playlists(&self, raw: &Value, pl: &InstalledPlugin, limit: usize) -> Vec<MusicPlaylist> {
        let arr = raw
            .get("items")
            .and_then(|v| v.as_array())
            .or_else(|| raw.as_array())
            .cloned()
            .unwrap_or_default();
        let mut list = Vec::new();
        for item in arr.iter().take(limit) {
            let rid = str_field(item.get("id"));
            let name = str_field(item.get("name"));
            if rid.is_empty() || name.is_empty() {
                continue;
            }
            let tracks = self.parse_idj1_tracks(item.get("tracks"), pl, 200);
            let cnt = item
                .get("trackCount")
                .and_then(|v| v.as_u64())
                .map(|n| n as usize)
                .unwrap_or(tracks.len());
            let play_count_text = str_field(item.get("playCountText"));
            let subtitle = opt_str_field(item.get("subtitle")).unwrap_or_else(|| {
                if play_count_text.is_empty() {
                    pl.manifest.name.clone()
                } else {
                    format!("{} · {}", pl.manifest.name, play_count_text)
                }
            });
            list.push(MusicPlaylist {
                id: rid,
                plugin_id: pl.id.clone(),
                plugin_name: pl.manifest.name.clone(),
                name,
                subtitle,
                cover: self.proxy_image_if_needed(pl, &str_field(item.get("cover")), None, None),
                track_count: cnt,
                play_count_text,
                is_subscribed: item
                    .get("isSubscribed")
                    .and_then(|v| v.as_bool())
                    .unwrap_or(false),
                created_at_ms: 0,
                tracks,
            });
        }
        list
    }

    pub(super) async fn music_playlists(&self, filter_pid: Option<&str>) -> Result<Value, (String, String)> {
        let targets = self.enabled_idj1_music_plugins("playlists", filter_pid);
        let futs = targets.into_iter().map(|pl| async move {
            let Ok((_, script, dir)) = self.load_plugin_bundle(&pl.id) else {
                return (Vec::new(), false);
            };
            let Ok(raw) = invoke_idj1(
                pl.clone(),
                script,
                dir,
                "playlists".into(),
                json!({ "limit": 12 }),
                self.log_sink(),
            )
            .await
            else {
                return (Vec::new(), false);
            };
            let personalized = raw.get("personalized").and_then(|v| v.as_bool()).unwrap_or(false);
            let list = self.parse_idj1_playlists(&raw, &pl, 12);
            (list, personalized)
        });
        let res = join_all(futs).await;
        let mut playlists = Vec::new();
        let mut personalized = false;
        for (l, p) in res {
            playlists.extend(l);
            personalized |= p;
        }
        // 内置推荐歌单（网易云公开推荐 / QQ 精选）：插件没给到的补上，按「平台 + 歌单 id」去重。
        let wants_builtin = match filter_pid {
            None => true,
            Some(pid) => pid.starts_with("builtin:"),
        };
        if wants_builtin {
            let builtin = builtin_playlists().await;
            let mut seen: HashSet<String> = HashSet::new();
            for pl in &playlists {
                seen.insert(format!(
                    "{}|{}",
                    chart_tag(&pl.plugin_name, &pl.name),
                    pl.id
                ));
            }
            for pl in builtin {
                let tag = chart_tag(&pl.plugin_name, &pl.name);
                if !seen.insert(format!("{}|{}", tag, pl.id)) {
                    continue;
                }
                playlists.push(pl);
            }
        }
        Ok(json!({ "playlists": playlists, "personalized": personalized }))
    }

    pub(super) async fn music_search_playlists(
        &self,
        query: &str,
        filter_pid: Option<&str>,
        limit: usize,
    ) -> Result<Value, (String, String)> {
        let q = query.trim();
        if q.is_empty() {
            return Ok(json!({ "playlists": [], "onlineSources": 0 }));
        }
        let per_limit = limit.clamp(4, 30);
        let targets = self.enabled_idj1_music_plugins("searchPlaylists", filter_pid);
        let online_sources = targets.len();
        let q_owned = q.to_string();
        let futs = targets.into_iter().map(|pl| {
            let kw = q_owned.clone();
            async move {
                let Ok((_, script, dir)) = self.load_plugin_bundle(&pl.id) else {
                    return Vec::new();
                };
                let Ok(raw) = invoke_idj1(
                    pl.clone(),
                    script,
                    dir,
                    "searchPlaylists".into(),
                    json!({ "keyword": kw, "page": 1, "limit": per_limit }),
                    self.log_sink(),
                )
                .await
                else {
                    return Vec::new();
                };
                self.parse_idj1_playlists(&raw, &pl, per_limit)
            }
        });
        let batches = join_all(futs).await;
        let mut playlists = Vec::new();
        let mut seen = HashSet::new();
        for batch in batches {
            for pl in batch {
                let key = format!("{}:{}", pl.plugin_id, pl.id);
                if seen.insert(key) {
                    playlists.push(pl);
                }
            }
        }
        Ok(json!({ "playlists": playlists, "onlineSources": online_sources }))
    }

    pub(super) async fn music_playlist_detail(&self, pid: &str, id: &str) -> Result<Value, (String, String)> {
        // 内置推荐歌单（rec:netease:… / rec:qq:…）：直连平台接口取曲目
        if pid.starts_with("builtin:") {
            let tracks = builtin_playlist_tracks(id).await;
            return Ok(json!({ "tracks": tracks }));
        }
        let (plugin, script, dir) = self.load_plugin_bundle(pid)?;
        let raw = invoke_idj1(
            plugin.clone(),
            script,
            dir,
            "playlistDetail".into(),
            json!({ "id": id }),
            self.log_sink(),
        )
        .await?;
        let arr_val = raw.get("tracks").or_else(|| raw.get("items")).or(Some(&raw));
        let tracks = self.parse_idj1_tracks(arr_val, &plugin, 500);
        Ok(json!({ "tracks": tracks }))
    }

    pub(super) async fn music_daily(&self) -> Result<Value, (String, String)> {
        let targets = self.enabled_idj1_music_plugins("daily", None);
        for pl in targets {
            if let Ok((_, script, dir)) = self.load_plugin_bundle(&pl.id) {
                if let Ok(raw) = invoke_idj1(
                    pl.clone(),
                    script,
                    dir,
                    "daily".into(),
                    json!({ "limit": 30 }),
                    self.log_sink(),
                )
                .await
                {
                    let tracks = self.parse_idj1_tracks(raw.get("items"), &pl, 30);
                    if !tracks.is_empty() {
                        let personalized = raw.get("personalized").and_then(|v| v.as_bool()).unwrap_or(false);
                        return Ok(json!({
                            "tracks": tracks,
                            "personalized": personalized,
                            "pluginName": pl.manifest.name
                        }));
                    }
                }
            }
        }
        Ok(json!({ "tracks": [], "personalized": false, "pluginName": "" }))
    }

    pub(super) async fn music_fm(&self) -> Result<Value, (String, String)> {
        let targets = self.enabled_idj1_music_plugins("fm", None);
        for pl in targets {
            if let Ok((_, script, dir)) = self.load_plugin_bundle(&pl.id) {
                if let Ok(raw) = invoke_idj1(
                    pl.clone(),
                    script,
                    dir,
                    "fm".into(),
                    json!({ "limit": 15 }),
                    self.log_sink(),
                )
                .await
                {
                    let tracks = self.parse_idj1_tracks(raw.get("items"), &pl, 15);
                    if !tracks.is_empty() {
                        let personalized = raw.get("personalized").and_then(|v| v.as_bool()).unwrap_or(false);
                        let label = opt_str_field(raw.get("sourceLabel"))
                            .unwrap_or_else(|| format!("{} 私人 FM", pl.manifest.name));
                        return Ok(json!({
                            "tracks": tracks,
                            "personalized": personalized,
                            "sourceLabel": label
                        }));
                    }
                }
            }
        }
        Ok(json!({ "tracks": [], "personalized": false, "sourceLabel": "私人 FM" }))
    }

    pub(super) async fn music_account_playlists(&self) -> Result<Value, (String, String)> {
        let targets = self.enabled_idj1_music_plugins("accountPlaylists", None);
        let mut all = Vec::new();
        for pl in targets {
            if !self.store.read().state.account_profiles.contains_key(&pl.id) {
                continue;
            }
            if let Ok((_, script, dir)) = self.load_plugin_bundle(&pl.id) {
                if let Ok(raw) = invoke_idj1(
                    pl.clone(),
                    script,
                    dir,
                    "accountPlaylists".into(),
                    json!({}),
                    self.log_sink(),
                )
                .await
                {
                    let arr = raw
                        .get("items")
                        .and_then(|v| v.as_array())
                        .or_else(|| raw.as_array())
                        .cloned()
                        .unwrap_or_default();
                    for item in arr.iter().take(60) {
                        let rid = str_field(item.get("id"));
                        let name = str_field(item.get("name"));
                        if rid.is_empty() || name.is_empty() {
                            continue;
                        }
                        let tracks = self.parse_idj1_tracks(item.get("tracks"), &pl, 200);
                        let cnt = item
                            .get("trackCount")
                            .and_then(|v| v.as_u64())
                            .map(|n| n as usize)
                            .unwrap_or(tracks.len());
                        all.push(MusicPlaylist {
                            id: rid,
                            plugin_id: pl.id.clone(),
                            plugin_name: pl.manifest.name.clone(),
                            name,
                            subtitle: format!("{} · 云端歌单 · {} 首", pl.manifest.name, cnt),
                            cover: self.proxy_image_if_needed(&pl, &str_field(item.get("cover")), None, None),
                            track_count: cnt,
                            play_count_text: String::new(),
                            is_subscribed: item
                                .get("isSubscribed")
                                .and_then(|v| v.as_bool())
                                .unwrap_or(false),
                            created_at_ms: 0,
                            tracks,
                        });
                    }
                }
            }
        }
        Ok(json!({ "playlists": all }))
    }

    pub(super) async fn music_artist(
        &self,
        pid: &str,
        id: &str,
        name: &str,
    ) -> Result<Value, (String, String)> {
        let (plugin, script, dir) = self.load_plugin_bundle(pid)?;
        let raw = invoke_idj1(
            plugin.clone(),
            script,
            dir,
            "artist".into(),
            json!({ "id": id, "name": name }),
            self.log_sink(),
        )
        .await?;
        let songs = self.parse_idj1_tracks(raw.get("hotSongs").or_else(|| raw.get("tracks")), &plugin, 100);
        let artist_cover = self.proxy_image_if_needed(&plugin, &str_field(raw.get("cover")), None, None);
        let albums = match raw.get("albums").and_then(|v| v.as_array()) {
            Some(arr) => Value::Array(
                arr.iter()
                    .map(|item| {
                        if let Some(obj) = item.as_object() {
                            let mut cloned = obj.clone();
                            let raw_c = str_field(cloned.get("cover"));
                            if !raw_c.is_empty() {
                                cloned.insert(
                                    "cover".to_string(),
                                    Value::String(self.proxy_image_if_needed(&plugin, &raw_c, None, None)),
                                );
                            }
                            Value::Object(cloned)
                        } else {
                            item.clone()
                        }
                    })
                    .collect(),
            ),
            None => json!([]),
        };
        Ok(json!({
            "id": opt_str_field(raw.get("id")).unwrap_or_else(|| id.to_string()),
            "name": opt_str_field(raw.get("name")).unwrap_or_else(|| name.to_string()),
            "cover": artist_cover,
            "bio": str_field(raw.get("bio")),
            "hotSongs": songs,
            "albums": albums
        }))
    }

    pub(super) async fn music_album(
        &self,
        pid: &str,
        id: &str,
        name: &str,
        artist: &str,
    ) -> Result<Value, (String, String)> {
        let (plugin, script, dir) = self.load_plugin_bundle(pid)?;
        let raw = invoke_idj1(
            plugin.clone(),
            script,
            dir,
            "album".into(),
            json!({ "id": id, "name": name, "artist": artist }),
            self.log_sink(),
        )
        .await?;
        let tracks = self.parse_idj1_tracks(raw.get("tracks").or_else(|| raw.get("items")), &plugin, 200);
        let album_cover = self.proxy_image_if_needed(&plugin, &str_field(raw.get("cover")), None, None);
        Ok(json!({
            "id": opt_str_field(raw.get("id")).unwrap_or_else(|| id.to_string()),
            "name": opt_str_field(raw.get("name")).unwrap_or_else(|| name.to_string()),
            "artist": opt_str_field(raw.get("artist")).unwrap_or_else(|| artist.to_string()),
            "cover": album_cover,
            "releaseDate": str_field(raw.get("releaseDate")),
            "description": str_field(raw.get("description")),
            "tracks": tracks
        }))
    }

    pub(super) async fn import_music_url(&self, url_str: &str) -> Result<Value, (String, String)> {
        let parsed = Url::parse(url_str).map_err(|_| ("E_PARSE".into(), "音乐源链接无效".into()))?;
        if is_blocked_private_host(parsed.host_str().unwrap_or("")) {
            return Err(("E_PERMISSION".into(), "禁止内网地址".into()));
        }
        let client = crate::net_proxy::apply_proxy_policy(
            reqwest::Client::builder()
                .connect_timeout(std::time::Duration::from_secs(10))
                .timeout(std::time::Duration::from_secs(25)),
        )
        .build()
        .map_err(|e| ("E_INTERNAL".into(), e.to_string()))?;
        let text = client
            .get(parsed)
            .send()
            .await
            .map_err(|e| ("E_NETWORK".into(), e.to_string()))?
            .text()
            .await
            .map_err(|e| ("E_NETWORK".into(), e.to_string()))?;

        // Check if it's an idj1 music `.idjplugin` archive or subscription first
        if let Ok(val) = serde_json::from_str::<Value>(&text) {
            if val.get("manifest").is_some() && val.get("files").is_some() {
                return self.install_plugin_archive_text(&text, Some(url_str.to_string()));
            }
            if let Some(arr) = val.get("plugins").and_then(|v| v.as_array()) {
                let mut imported = Vec::new();
                for item in arr {
                    if let Some(u) = item.get("url").and_then(|v| v.as_str()) {
                        if let Ok(js_resp) = client.get(u).send().await {
                            if let Ok(js_text) = js_resp.text().await {
                                if let Ok(cfg) = self
                                    .install_music_script(&js_text, "musicfree", Some(u.to_string()))
                                    .await
                                {
                                    imported.push(cfg);
                                }
                            }
                        }
                    }
                }
                return Ok(json!({ "imported": imported }));
            }
        }
        let protocol = if text.contains("globalThis.lx") || text.contains("lx.on") {
            "lx"
        } else {
            "musicfree"
        };
        let one = self
            .install_music_script(&text, protocol, Some(url_str.to_string()))
            .await?;
        Ok(json!({ "imported": [one] }))
    }

    pub(super) async fn install_music_script(
        &self,
        script: &str,
        protocol: &str,
        source_url: Option<String>,
    ) -> Result<Value, (String, String)> {
        let cfg = if protocol == "lx" {
            let (name, ver, author, _) = parse_lx_header(script, "洛雪自定义音源");
            MusicPluginConfig {
                id: format!("lx_{}", uuid::Uuid::new_v4().simple()),
                protocol: "lx".into(),
                name,
                version: if ver.is_empty() { "1.0.0".into() } else { ver },
                author,
                source_url,
                script: script.to_string(),
                enabled: true,
                capabilities: vec!["mediaSource".into()],
                nas_config: None,
                added_at_ms: chrono::Utc::now().timestamp_millis(),
                last_error: None,
            }
        } else {
            let probe = MusicPluginConfig {
                id: format!("mf_{}", uuid::Uuid::new_v4().simple()),
                protocol: "musicfree".into(),
                name: "MusicFree 音源".into(),
                version: "1.0.0".into(),
                author: String::new(),
                source_url: source_url.clone(),
                script: script.to_string(),
                enabled: true,
                capabilities: vec![],
                nas_config: None,
                added_at_ms: chrono::Utc::now().timestamp_millis(),
                last_error: None,
            };
            let meta = invoke_musicfree(probe.clone(), "inspect".into(), json!({}))
                .await
                .map_err(|e| ("E_PARSE".into(), e))?;
            MusicPluginConfig {
                name: meta
                    .get("platform")
                    .and_then(|v| v.as_str())
                    .filter(|s| !s.is_empty())
                    .unwrap_or("MusicFree 音源")
                    .to_string(),
                version: meta
                    .get("version")
                    .and_then(|v| v.as_str())
                    .unwrap_or("1.0.0")
                    .to_string(),
                author: meta
                    .get("author")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .to_string(),
                capabilities: str_vec(meta.get("capabilities")),
                ..probe
            }
        };
        let mut s = self.store.write();
        s.state.music_plugins.push(cfg.clone());
        s.save().map_err(|e| ("E_INTERNAL".into(), e))?;
        self.push_log(
            "music",
            "OK",
            &format!("安装音乐源 {} ({})", cfg.name, cfg.protocol),
        );
        Ok(json!(cfg))
    }

    fn extract_search_track_array<'a>(raw: &'a Value) -> Option<&'a Value> {
        if raw.is_array() {
            return Some(raw);
        }
        let obj = raw.as_object()?;
        for key in ["items", "songs", "list", "data"] {
            if let Some(v) = obj.get(key) {
                if v.is_array() {
                    return Some(v);
                }
                if let Some(sub) = v.as_object() {
                    for sub_key in ["items", "songs", "list", "data"] {
                        if let Some(sv) = sub.get(sub_key) {
                            if sv.is_array() {
                                return Some(sv);
                            }
                        }
                    }
                }
            }
        }
        None
    }

    fn parse_search_has_more(raw: &Value, parsed_count: usize, limit: usize) -> bool {
        if parsed_count == 0 {
            return false;
        }
        if let Some(obj) = raw.as_object() {
            if let Some(hm) = obj.get("hasMore").and_then(|v| v.as_bool()) {
                return hm;
            }
            if let Some(is_end) = obj.get("isEnd").and_then(|v| v.as_bool()) {
                return !is_end;
            }
        }
        parsed_count >= limit.min(15)
    }

    pub(super) async fn search_music(
        &self,
        query: &str,
        filter_pid: Option<&str>,
        page: usize,
        limit: usize,
    ) -> Result<Value, (String, String)> {
        let q = query.trim();
        let page = page.max(1);
        let limit = limit.clamp(10, 100);
        if q.is_empty() {
            return Ok(json!({
                "tracks": [],
                "items": [],
                "hasMore": false,
                "queriedSources": 0,
                "page": page
            }));
        }
        // 1) All enabled idj1 `type: "music"` plugins concurrently
        let idj_targets = self.enabled_idj1_music_plugins("search", filter_pid);
        let idj_count = idj_targets.len();
        let idj_futs = idj_targets.into_iter().map(|pl| {
            let q = q.to_string();
            async move {
                let Ok((_, script, dir)) = self.load_plugin_bundle(&pl.id) else {
                    return (Vec::new(), false);
                };
                match invoke_idj1(
                    pl.clone(),
                    script,
                    dir,
                    "search".into(),
                    json!({ "keyword": q, "page": page, "limit": limit }),
                    self.log_sink(),
                )
                .await
                {
                    Ok(raw) => {
                        let arr = Self::extract_search_track_array(&raw);
                        let list = self.parse_idj1_tracks(arr, &pl, limit);
                        let has_more = Self::parse_search_has_more(&raw, list.len(), limit);
                        (list, has_more)
                    }
                    Err(_) => (Vec::new(), false),
                }
            }
        });

        // 2) MusicFree & Navidrome NAS concurrently
        let legacy_sources: Vec<MusicPluginConfig> = self
            .store
            .read()
            .state
            .music_plugins
            .iter()
            .filter(|m| m.enabled && (filter_pid.is_none() || filter_pid == Some(m.id.as_str())))
            .cloned()
            .collect();
        let legacy_searchable_count = legacy_sources
            .iter()
            .filter(|src| {
                (src.protocol == "nas" && src.nas_config.is_some())
                    || (src.protocol == "musicfree" && src.capabilities.iter().any(|c| c == "search"))
            })
            .count();
        let queried_sources = idj_count + legacy_searchable_count;

        let legacy_futs = legacy_sources.into_iter().map(|src| {
            let q = q.to_string();
            async move {
                let mut tracks = Vec::new();
                let mut has_more = false;
                if src.protocol == "nas" {
                    if page == 1 {
                        if let Some(ref ncfg) = src.nas_config {
                            if let Ok(mut list) = nas_fetch_tracks(ncfg, Some(&q), &src.id).await {
                                self.proxy_nas_track_covers(&mut list);
                                tracks.extend(list);
                            }
                        }
                    }
                } else if src.protocol == "musicfree"
                    && src.capabilities.iter().any(|c| c == "search")
                {
                    if let Ok(res) = invoke_musicfree(
                        src.clone(),
                        "search".into(),
                        json!({ "query": q, "page": page, "type": "music" }),
                    )
                    .await
                    {
                        if let Some(arr) =
                            Self::extract_search_track_array(&res).and_then(|v| v.as_array())
                        {
                            for t in arr.iter().take(limit) {
                                let id = str_field(t.get("id"));
                                let title = str_field(t.get("title").or_else(|| t.get("name")));
                                if id.is_empty() || title.is_empty() {
                                    continue;
                                }
                                let dur_raw =
                                    t.get("duration").and_then(|v| v.as_f64()).unwrap_or(0.0);
                                let duration_ms = if dur_raw > 10_000.0 {
                                    dur_raw as i64
                                } else {
                                    (dur_raw * 1000.0) as i64
                                };
                                tracks.push(MusicTrack {
                                    id,
                                    plugin_id: src.id.clone(),
                                    platform: src.name.clone(),
                                    title,
                                    artist: str_field(
                                        t.get("artist").or_else(|| t.get("singer")),
                                    ),
                                    album: str_field(
                                        t.get("album").or_else(|| t.get("albumName")),
                                    ),
                                    cover: {
                                        let raw_c = str_field(
                                            t.get("artwork")
                                                .or_else(|| t.get("cover"))
                                                .or_else(|| t.get("picUrl"))
                                                .or_else(|| t.get("pic"))
                                                .or_else(|| t.get("img")),
                                        );
                                        if raw_c.starts_with("http://") || raw_c.starts_with("https://") {
                                            let mut hdrs = HashMap::new();
                                            hdrs.insert("User-Agent".into(), "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36".into());
                                            self.proxy.register_image(ProxyTicket {
                                                url: raw_c,
                                                headers: hdrs,
                                                ..Default::default()
                                            })
                                        } else {
                                            raw_c
                                        }
                                    },
                                    duration_ms,
                                    quality_label: "标准".into(),
                                    entitlement: "full".into(),
                                    raw: Some(t.clone()),
                                    ..Default::default()
                                });
                            }
                        }
                        has_more = if tracks.is_empty() {
                            false
                        } else if res
                            .get("hasExplicitIsEnd")
                            .and_then(|v| v.as_bool())
                            .unwrap_or(false)
                        {
                            !res.get("isEnd").and_then(|v| v.as_bool()).unwrap_or(true)
                        } else if let Some(hm) = res.get("hasMore").and_then(|v| v.as_bool()) {
                            hm
                        } else {
                            tracks.len() >= limit.min(15)
                        };
                    }
                }
                (tracks, has_more)
            }
        });

        let (idj_res, legacy_res) =
            futures_util::future::join(join_all(idj_futs), join_all(legacy_futs)).await;
        let mut any_has_more = false;
        let mut buckets: Vec<Vec<MusicTrack>> = Vec::new();
        for (batch, hm) in idj_res.into_iter().chain(legacy_res.into_iter()) {
            if hm {
                any_has_more = true;
            }
            if !batch.is_empty() {
                buckets.push(batch);
            }
        }
        let max_len = buckets.iter().map(|b| b.len()).max().unwrap_or(0);
        let mut tracks: Vec<MusicTrack> = Vec::new();
        let mut seen: HashSet<(String, String)> = HashSet::new();
        for i in 0..max_len {
            for b in &buckets {
                if let Some(t) = b.get(i) {
                    if seen.insert((t.plugin_id.clone(), t.id.clone())) {
                        tracks.push(t.clone());
                    }
                }
            }
        }
        let has_more = any_has_more && !tracks.is_empty();
        Ok(json!({
            "tracks": tracks,
            "items": tracks,
            "hasMore": has_more,
            "queriedSources": queried_sources,
            "page": page
        }))
    }

    pub(super) fn proxy_nas_track_covers(&self, tracks: &mut [MusicTrack]) {
        let force_proxy = crate::net_proxy::should_proxy_external_media();
        for t in tracks.iter_mut() {
            if (!t.stream_headers.is_empty() || force_proxy)
                && (t.cover.starts_with("http://") || t.cover.starts_with("https://"))
            {
                t.cover = self.proxy.register_image(ProxyTicket {
                    url: t.cover.clone(),
                    headers: t.stream_headers.clone(),
                    ..Default::default()
                });
            }
        }
    }

    pub(super) async fn resolve_idj1_music_once(
        &self,
        plugin: &InstalledPlugin,
        song_id: &str,
        title: &str,
        artist: &str,
        quality: &str,
        extra_hash: &str,
    ) -> Option<MusicResolveResult> {
        if !plugin.manifest.capabilities.iter().any(|c| c == "play") {
            return None;
        }
        let (_, script, dir) = self.load_plugin_bundle(&plugin.id).ok()?;
        let raw = invoke_idj1(
            plugin.clone(),
            script,
            dir,
            "play".into(),
            json!({
                "id": song_id,
                "title": title,
                "artist": artist,
                "quality": quality,
                "extraHash": extra_hash
            }),
            self.log_sink(),
        )
        .await
        .ok()?;

        let mut cands: Vec<(String, HashMap<String, String>, String, String)> = Vec::new();
        let top_u = str_field(raw.get("url"));
        if !top_u.is_empty() {
            cands.push((
                top_u,
                extract_headers_map(raw.get("headers")),
                str_field(raw.get("quality")),
                str_field(raw.get("entitlement")).to_ascii_lowercase(),
            ));
        }
        if let Some(arr) = raw.get("streams").and_then(|v| v.as_array()) {
            for st in arr.iter().take(6) {
                let u = str_field(st.get("url"));
                if !u.is_empty() {
                    cands.push((
                        u,
                        extract_headers_map(st.get("headers")),
                        str_field(st.get("quality").or_else(|| st.get("name"))),
                        str_field(st.get("entitlement")).to_ascii_lowercase(),
                    ));
                }
            }
        }
        for (url, headers, q, ent) in cands {
            if !is_safe_playback_url(&url, true) {
                self.push_log(&plugin.id, "WARN", &format!("丢弃非公网/非法音乐流地址：{}", url));
                continue;
            }
            let proxied_url = if headers.is_empty() && !crate::net_proxy::should_proxy_external_streams() {
                Some(url.clone())
            } else {
                Some(self.proxy.register_stream(ProxyTicket {
                    url: url.clone(),
                    headers: headers.clone(),
                    format: "audio".into(),
                    ..Default::default()
                }))
            };
            let entitlement = if ent == "preview" { "preview" } else { "full" }.to_string();
            let q_label = if q.is_empty() {
                format!("{} · {}", quality, plugin.manifest.name)
            } else {
                format!("{} · {}", q, plugin.manifest.name)
            };
            let resolved_cover = opt_str_field(
                raw.get("cover")
                    .or_else(|| raw.get("artwork"))
                    .or_else(|| raw.get("picUrl"))
                    .or_else(|| raw.get("pic")),
            )
            .map(|c| self.proxy_image_if_needed(plugin, &c, None, None));
            let resolved_album = opt_str_field(raw.get("album").or_else(|| raw.get("albumName")));
            return Some(MusicResolveResult {
                url,
                proxied_url,
                headers,
                quality: q_label,
                entitlement,
                actual_source: plugin.manifest.name.clone(),
                cover: resolved_cover,
                album: resolved_album,
            });
        }
        None
    }

    pub(super) async fn resolve_music(
        &self,
        plugin_id: &str,
        track: Value,
        quality: String,
    ) -> Result<Value, (String, String)> {
        let song_id = str_field(track.get("id"));
        let title = str_field(track.get("title"));
        let artist = str_field(track.get("artist"));
        let extra_hash = str_field(track.get("extraHash"));
        let lx_platform = str_field(track.get("lxPlatform")).to_ascii_lowercase();
        let platform = str_field(track.get("platform"));

        // Fast-path: track already includes a direct streamUrl
        let direct_url = str_field(track.get("streamUrl"));
        if direct_url.starts_with("http://") || direct_url.starts_with("https://") {
            let hdrs = extract_headers_map(track.get("streamHeaders"));
            let proxied = if hdrs.is_empty() && !crate::net_proxy::should_proxy_external_streams() {
                Some(direct_url.clone())
            } else {
                Some(self.proxy.register_stream(ProxyTicket {
                    url: direct_url.clone(),
                    headers: hdrs.clone(),
                    format: "audio".into(),
                    ..Default::default()
                }))
            };
            return Ok(json!(MusicResolveResult {
                url: direct_url,
                proxied_url: proxied,
                headers: hdrs,
                quality: opt_str_field(track.get("qualityLabel")).unwrap_or(quality),
                entitlement: opt_str_field(track.get("entitlement")).unwrap_or_else(|| "full".into()),
                actual_source: str_field(track.get("platform")),
                cover: opt_str_field(track.get("cover"))
                    .map(|c| self.proxy_plain_external_image_if_needed(&c)),
                album: opt_str_field(track.get("album")),
            }));
        }

        let mut best_preview: Option<MusicResolveResult> = None;

        // 1) Try native idj1 `type: "music"` plugin first
        let idj_pl = self
            .store
            .read()
            .state
            .plugins
            .iter()
            .find(|p| p.id == plugin_id && p.manifest.kind == PluginType::Music)
            .cloned();
        if let Some(pl) = idj_pl {
            if let Some(res) = self
                .resolve_idj1_music_once(&pl, &song_id, &title, &artist, &quality, &extra_hash)
                .await
            {
                if res.entitlement == "full" {
                    return Ok(json!(res));
                }
                best_preview = Some(res);
            }
        }

        // 2) Try legacy `music_plugins` (NAS / MusicFree) if matched by plugin_id
        let legacy_pl = self
            .store
            .read()
            .state
            .music_plugins
            .iter()
            .find(|m| m.id == plugin_id)
            .cloned();
        if let Some(src) = legacy_pl {
            if src.protocol == "nas" {
                let ncfg = src
                    .nas_config
                    .as_ref()
                    .ok_or(("E_CONFIG".into(), "缺少 NAS 配置".into()))?;
                let mut res = nas_resolve_stream(ncfg, &song_id)
                    .await
                    .map_err(|e| ("E_INTERNAL".into(), e))?;
                if !res.headers.is_empty() {
                    res.proxied_url = Some(self.proxy.register_stream(ProxyTicket {
                        url: res.url.clone(),
                        headers: res.headers.clone(),
                        format: "audio".into(),
                        ..Default::default()
                    }));
                }
                return Ok(json!(res));
            } else if src.protocol == "musicfree" {
                let raw_track = track.get("raw").cloned().unwrap_or(track.clone());
                if let Ok(res) = invoke_musicfree(
                    src.clone(),
                    "mediaSource".into(),
                    json!({ "track": raw_track, "quality": quality }),
                )
                .await
                {
                    let url = str_field(res.get("url"));
                    if !url.is_empty() {
                        let headers = extract_headers_map(res.get("headers"));
                        let proxied_url =
                            if headers.is_empty() && !crate::net_proxy::should_proxy_external_streams() {
                                Some(url.clone())
                            } else {
                                Some(self.proxy.register_stream(ProxyTicket {
                                    url: url.clone(),
                                    headers: headers.clone(),
                                    format: "audio".into(),
                                    ..Default::default()
                                }))
                            };
                        return Ok(json!(MusicResolveResult {
                            url,
                            proxied_url,
                            headers,
                            quality: format!("{} · {}", quality, src.name),
                            entitlement: "full".into(),
                            actual_source: src.name,
                            cover: opt_str_field(res.get("artwork").or_else(|| res.get("cover")))
                                .map(|c| self.proxy_plain_external_image_if_needed(&c)),
                            album: opt_str_field(res.get("album")),
                        }));
                    }
                }
            }
        }

        // 3) Try installed enabled LX custom JS scripts (pairs seamlessly with `com.iduanju.music.catalog`)
        let lx_scripts: Vec<MusicPluginConfig> = self
            .store
            .read()
            .state
            .music_plugins
            .iter()
            .filter(|m| m.enabled && m.protocol == "lx")
            .cloned()
            .collect();
        // 识别不出平台就跳过洛雪（以前这里默认套 wy：拿别的平台 id 去网易撞号会解析出完全另一首歌）
        let lx_platform_code = lx_source_code(&lx_platform, plugin_id, &platform);
        if !lx_scripts.is_empty() && lx_platform_code.is_none() {
            self.push_log(
                "music",
                "LX",
                "曲目平台无法识别，跳过洛雪音源（避免拿错平台 id 解析出别的歌）",
            );
        }
        if !lx_scripts.is_empty() && lx_platform_code.is_some() {
            let platform_code = lx_platform_code.clone().unwrap_or_default();
            let lx_quality = match quality.as_str() {
                "hires" | "flac24bit" => "flac24bit",
                "lossless" | "flac" => "flac",
                "high" | "exhigh" | "320k" => "320k",
                _ => "128k",
            };
            let lx_hash = if extra_hash.is_empty() { song_id.as_str() } else { extra_hash.as_str() };
            // 内置直连曲目 id 形如 netease:123 / qq:xxxx / kugou:HASH，洛雪脚本只认裸 id
            let lx_song_id = strip_source_prefix(&song_id);
            let song_info = json!({
                "id": lx_song_id,
                "songmid": lx_song_id,
                "hash": lx_hash,
                "strMediaMid": lx_hash,
                "name": title,
                "singer": artist,
                "artist": artist,
                "albumName": "",
                "interval": "",
                "source": platform_code,
                "img": "",
                "meta": {
                    "songId": song_id,
                    "albumName": "",
                    "picUrl": "",
                    "hash": lx_hash,
                    "strMediaMid": lx_hash
                }
            });
            for lx in lx_scripts {
                match invoke_lx_source(
                    lx.script.clone(),
                    platform_code.clone(),
                    song_info.clone(),
                    lx_quality.to_string(),
                )
                .await
                {
                    Ok((u, lx_headers)) => {
                        if !lx_url_playable(&u, &lx_headers).await {
                            self.push_log(
                                "music",
                                "LX",
                                &format!(
                                    "洛雪音源 [{}] 返回的直链不可播（404/超时），继续尝试下一个音源",
                                    lx.name
                                ),
                            );
                            continue;
                        }
                        let proxied_url =
                            if lx_headers.is_empty() && !crate::net_proxy::should_proxy_external_streams() {
                                Some(u.clone())
                            } else {
                                Some(self.proxy.register_stream(ProxyTicket {
                                    url: u.clone(),
                                    headers: lx_headers.clone(),
                                    format: "audio".into(),
                                    ..Default::default()
                                }))
                            };
                        return Ok(json!(MusicResolveResult {
                            url: u,
                            proxied_url,
                            headers: lx_headers,
                            quality: format!("{} · {}", lx_quality, lx.name),
                            entitlement: "full".into(),
                            actual_source: lx.name,
                            cover: None,
                            album: None,
                        }));
                    }
                    Err(e) => {
                        self.push_log(
                            "music",
                            "LX",
                            &format!("洛雪音源 [{}] 解析失败：{}", lx.name, e),
                        );
                    }
                }
            }
        }

        // 4) Cross-source automatic fallback: prioritize LOGGED-IN music plugins first, then qishui -> netease -> qq -> kugou
        if !title.is_empty() {
            let logged_in_ids: HashSet<String> =
                self.store.read().state.account_profiles.keys().cloned().collect();
            let mut others = self.enabled_idj1_music_plugins("play", None);
            others.retain(|p| p.id != plugin_id && !p.id.contains("catalog"));
            others.sort_by_key(|p| {
                let auth_tier = if logged_in_ids.contains(&p.id) { 0 } else { 1 };
                let plat_tier = if p.id.contains("qishui") {
                    0
                } else if p.id.contains("netease") {
                    1
                } else if p.id.contains("qq") {
                    2
                } else {
                    3
                };
                (auth_tier, plat_tier)
            });
            let kw = if artist.is_empty() || artist == "未知歌手" {
                title.clone()
            } else {
                format!("{} {}", title, artist)
            };
            for alt in others {
                if !alt.manifest.capabilities.iter().any(|c| c == "search") {
                    continue;
                }
                let Ok((_, script, dir)) = self.load_plugin_bundle(&alt.id) else {
                    continue;
                };
                let Ok(sraw) = invoke_idj1(
                    alt.clone(),
                    script,
                    dir,
                    "search".into(),
                    json!({ "keyword": kw, "page": 1, "limit": 5 }),
                    self.log_sink(),
                )
                .await
                else {
                    continue;
                };
                let cand_tracks = self.parse_idj1_tracks(sraw.get("items").or(Some(&sraw)), &alt, 5);
                // 必须标题真的对上才算同一首：宁可这个源失败，也别把搜索第一条（可能是另一首歌）当结果播
                let picked = cand_tracks
                    .iter()
                    .find(|t| title_matches(&title, &t.title));
                if let Some(pt) = picked {
                    if let Some(res) = self
                        .resolve_idj1_music_once(
                            &alt,
                            &pt.id,
                            &pt.title,
                            &pt.artist,
                            &quality,
                            pt.extra_hash.as_deref().unwrap_or(""),
                        )
                        .await
                    {
                        if res.entitlement == "full" {
                            self.push_log(
                                "music",
                                "OK",
                                &format!("自动跨源换源成功：{} -> {}", title, alt.manifest.name),
                            );
                            return Ok(json!(res));
                        }
                        if best_preview.is_none() {
                            best_preview = Some(res);
                        }
                    }
                }
            }

            // 5) Cross-MusicFree automatic fallback
            let mf_sources: Vec<MusicPluginConfig> = self
                .store
                .read()
                .state
                .music_plugins
                .iter()
                .filter(|m| m.enabled && m.protocol == "musicfree" && m.id != plugin_id)
                .cloned()
                .collect();
            for mf in mf_sources {
                if let Ok(sraw) = invoke_musicfree(
                    mf.clone(),
                    "search".into(),
                    json!({ "query": kw, "page": 1, "type": "music" }),
                )
                .await
                {
                    let arr = sraw
                        .get("data")
                        .and_then(|v| v.as_array())
                        .or_else(|| sraw.as_array())
                        .cloned()
                        .unwrap_or_default();
                    let picked = arr.iter().find(|item| {
                        let cand = str_field(item.get("title").or_else(|| item.get("name")));
                        title_matches(&title, &cand)
                    });
                    if let Some(raw_item) = picked {
                        if let Ok(res) = invoke_musicfree(
                            mf.clone(),
                            "mediaSource".into(),
                            json!({ "track": raw_item, "quality": quality }),
                        )
                        .await
                        {
                            let url = str_field(res.get("url"));
                            if !url.is_empty() && is_safe_playback_url(&url, true) {
                                let headers = extract_headers_map(res.get("headers"));
                                let proxied_url = if headers.is_empty()
                                    && !crate::net_proxy::should_proxy_external_streams()
                                {
                                    Some(url.clone())
                                } else {
                                    Some(self.proxy.register_stream(ProxyTicket {
                                        url: url.clone(),
                                        headers: headers.clone(),
                                        format: "audio".into(),
                                        ..Default::default()
                                    }))
                                };
                                self.push_log(
                                    "music",
                                    "OK",
                                    &format!("自动跨源换源成功：{} -> {}", title, mf.name),
                                );
                                return Ok(json!(MusicResolveResult {
                                    url,
                                    proxied_url,
                                    headers,
                                    quality: format!("{} · {}", quality, mf.name),
                                    entitlement: "full".into(),
                                    actual_source: mf.name,
                                    cover: opt_str_field(res.get("artwork").or_else(|| res.get("cover")))
                                        .map(|c| self.proxy_plain_external_image_if_needed(&c)),
                                    album: opt_str_field(res.get("album")),
                                }));
                            }
                        }
                    }
                }
            }
        }

        if let Some(prev) = best_preview {
            return Ok(json!(prev));
        }
        Err((
            "E_NOT_FOUND".into(),
            "当前音源未能解析出可播放音频（可尝试在「音源」登录对应平台或导入洛雪音源）".into(),
        ))
    }

    pub(super) async fn music_alternatives(
        &self,
        plugin_id: &str,
        track: Value,
        quality: String,
    ) -> Result<Value, (String, String)> {
        let song_id = str_field(track.get("id"));
        let title = str_field(track.get("title"));
        let artist = str_field(track.get("artist"));
        let extra_hash = str_field(track.get("extraHash"));
        let lx_platform = str_field(track.get("lxPlatform")).to_ascii_lowercase();
        let platform = str_field(track.get("platform"));
        let kw = if artist.is_empty() || artist == "未知歌手" {
            title.clone()
        } else {
            format!("{} {}", title, artist)
        };
        let title_l = title.to_ascii_lowercase();

        let (lx_scripts, mf_plugins, nas_plugins) = {
            let s = self.store.read();
            let lx: Vec<MusicPluginConfig> = s
                .state
                .music_plugins
                .iter()
                .filter(|m| m.enabled && m.protocol == "lx")
                .cloned()
                .collect();
            let mf: Vec<MusicPluginConfig> = s
                .state
                .music_plugins
                .iter()
                .filter(|m| m.enabled && m.protocol == "musicfree")
                .cloned()
                .collect();
            let nas: Vec<MusicPluginConfig> = s
                .state
                .music_plugins
                .iter()
                .filter(|m| m.enabled && m.protocol == "nas")
                .cloned()
                .collect();
            (lx, mf, nas)
        };
        let idj_plugins = self.enabled_idj1_music_plugins("play", None);

        let mut alts: Vec<Value> = Vec::new();
        let mut seen_urls: HashSet<String> = HashSet::new();

        // 1) Each enabled LX custom source tested individually
        // 识别不出平台就跳过洛雪（以前这里默认套 wy：拿别的平台 id 去网易撞号会解析出完全另一首歌）
        let lx_platform_code = lx_source_code(&lx_platform, plugin_id, &platform);
        if !lx_scripts.is_empty() && lx_platform_code.is_none() {
            self.push_log(
                "music",
                "LX",
                "曲目平台无法识别，跳过洛雪音源（避免拿错平台 id 解析出别的歌）",
            );
        }
        if !lx_scripts.is_empty() && lx_platform_code.is_some() {
            let platform_code = lx_platform_code.clone().unwrap_or_default();
            let lx_quality = match quality.as_str() {
                "hires" | "flac24bit" => "flac24bit",
                "lossless" | "flac" => "flac",
                "high" | "exhigh" | "320k" => "320k",
                _ => "128k",
            };
            let lx_hash = if extra_hash.is_empty() { song_id.as_str() } else { extra_hash.as_str() };
            // 内置直连曲目 id 形如 netease:123 / qq:xxxx / kugou:HASH，洛雪脚本只认裸 id
            let lx_song_id = strip_source_prefix(&song_id);
            let song_info = json!({
                "id": lx_song_id,
                "songmid": lx_song_id,
                "hash": lx_hash,
                "strMediaMid": lx_hash,
                "name": title,
                "singer": artist,
                "artist": artist,
                "albumName": "",
                "interval": "",
                "source": platform_code,
                "img": "",
                "meta": {
                    "songId": song_id,
                    "albumName": "",
                    "picUrl": "",
                    "hash": lx_hash,
                    "strMediaMid": lx_hash
                }
            });
            let lx_futs = lx_scripts.into_iter().map(|lx| {
                let pc = platform_code.clone();
                let si = song_info.clone();
                let lq = lx_quality.to_string();
                async move {
                    let (u, hdrs) = invoke_lx_source(lx.script.clone(), pc, si, lq.clone())
                        .await
                        .ok()?;
                    if !lx_url_playable(&u, &hdrs).await {
                        return None;
                    }
                    Some((lx, lq, u, hdrs))
                }
            });
            for item in join_all(lx_futs).await.into_iter().flatten() {
                let (lx, lq, u, lx_headers) = item;
                if is_safe_playback_url(&u, true) && seen_urls.insert(u.clone()) {
                    let proxied_url = if lx_headers.is_empty() {
                        u.clone()
                    } else {
                        self.proxy.register_stream(ProxyTicket {
                            url: u.clone(),
                            headers: lx_headers.clone(),
                            format: "audio".into(),
                            ..Default::default()
                        })
                    };
                    alts.push(json!({
                        "id": format!("alt_lx_{}", lx.id),
                        "sourceLabel": format!("洛雪 · {}", lx.name),
                        "lxSourceId": lx.id,
                        "url": u,
                        "proxiedUrl": proxied_url,
                        "quality": format!("{} · {}", lq, lx.name),
                        "entitlement": "full",
                        "title": title,
                        "artist": artist
                    }));
                }
            }
        }

        // 2) Enabled idj1 music plugins
        for pl in idj_plugins {
            if pl.id.contains("catalog") {
                continue;
            }
            let cand = if pl.id == plugin_id {
                Some((song_id.clone(), title.clone(), artist.clone(), extra_hash.clone()))
            } else if !kw.is_empty() && pl.manifest.capabilities.iter().any(|c| c == "search") {
                if let Ok((_, script, dir)) = self.load_plugin_bundle(&pl.id) {
                    if let Ok(sraw) = invoke_idj1(
                        pl.clone(),
                        script,
                        dir,
                        "search".into(),
                        json!({ "keyword": kw, "page": 1, "limit": 5 }),
                        self.log_sink(),
                    )
                    .await
                    {
                        let cand_tracks = self.parse_idj1_tracks(sraw.get("items").or(Some(&sraw)), &pl, 5);
                        cand_tracks
                            .iter()
                            .find(|t| title_matches(&title, &t.title))
                            .map(|t| {
                                (
                                    t.id.clone(),
                                    t.title.clone(),
                                    t.artist.clone(),
                                    t.extra_hash.clone().unwrap_or_default(),
                                )
                            })
                    } else {
                        None
                    }
                } else {
                    None
                }
            } else {
                None
            };
            if let Some((cid, ct, ca, ch)) = cand {
                if let Some(res) = self
                    .resolve_idj1_music_once(&pl, &cid, &ct, &ca, &quality, &ch)
                    .await
                {
                    if seen_urls.insert(res.url.clone()) {
                        alts.push(json!({
                            "id": format!("alt_idj_{}_{}", pl.id, cid),
                            "sourceLabel": pl.manifest.name,
                            "url": res.url,
                            "proxiedUrl": res.proxied_url.unwrap_or_else(|| res.url.clone()),
                            "quality": res.quality,
                            "entitlement": res.entitlement,
                            "title": ct,
                            "artist": ca
                        }));
                    }
                }
            }
        }

        // 3) Enabled MusicFree plugins
        for mf in mf_plugins {
            let raw_cand = if mf.id == plugin_id {
                Some(track.get("raw").cloned().unwrap_or_else(|| track.clone()))
            } else if !kw.is_empty() {
                if let Ok(sraw) = invoke_musicfree(
                    mf.clone(),
                    "search".into(),
                    json!({ "query": kw, "page": 1, "type": "music" }),
                )
                .await
                {
                    let arr = sraw
                        .get("data")
                        .and_then(|v| v.as_array())
                        .or_else(|| sraw.as_array())
                        .cloned()
                        .unwrap_or_default();
                    arr.iter()
                        .find(|item| {
                            let cand = str_field(item.get("title").or_else(|| item.get("name")));
                            title_matches(&title, &cand)
                        })
                        .cloned()
                } else {
                    None
                }
            } else {
                None
            };
            if let Some(raw_item) = raw_cand {
                if let Ok(res) = invoke_musicfree(
                    mf.clone(),
                    "mediaSource".into(),
                    json!({ "track": raw_item, "quality": quality }),
                )
                .await
                {
                    let url = str_field(res.get("url"));
                    if !url.is_empty() && is_safe_playback_url(&url, true) && seen_urls.insert(url.clone()) {
                        let headers = extract_headers_map(res.get("headers"));
                        let proxied =
                            if headers.is_empty() && !crate::net_proxy::should_proxy_external_streams() {
                                url.clone()
                            } else {
                                self.proxy.register_stream(ProxyTicket {
                                    url: url.clone(),
                                    headers,
                                    format: "audio".into(),
                                    ..Default::default()
                                })
                            };
                        alts.push(json!({
                            "id": format!("alt_mf_{}", mf.id),
                            "sourceLabel": format!("MusicFree · {}", mf.name),
                            "url": url,
                            "proxiedUrl": proxied,
                            "quality": format!("{} · {}", quality, mf.name),
                            "entitlement": "full",
                            "title": title,
                            "artist": artist
                        }));
                    }
                }
            }
        }

        // 4) Enabled personal NAS matches
        if !title.is_empty() {
            for nas in nas_plugins {
                let Some(ncfg) = nas.nas_config.as_ref() else {
                    continue;
                };
                if let Ok(tracks) = nas_fetch_tracks(ncfg, Some(&title), &nas.id).await {
                    if let Some(hit) = tracks
                        .iter()
                        .find(|t| t.title.to_ascii_lowercase().contains(&title_l))
                    {
                        if let Ok(mut res) = nas_resolve_stream(ncfg, &hit.id).await {
                            if seen_urls.insert(res.url.clone()) {
                                let proxied = if res.headers.is_empty() {
                                    res.url.clone()
                                } else {
                                    self.proxy.register_stream(ProxyTicket {
                                        url: res.url.clone(),
                                        headers: res.headers.clone(),
                                        format: "audio".into(),
                                        ..Default::default()
                                    })
                                };
                                res.proxied_url = Some(proxied.clone());
                                alts.push(json!({
                                    "id": format!("alt_nas_{}_{}", nas.id, hit.id),
                                    "sourceLabel": format!("NAS · {}", nas.name),
                                    "url": res.url,
                                    "proxiedUrl": proxied,
                                    "quality": res.quality,
                                    "entitlement": "full",
                                    "title": hit.title,
                                    "artist": hit.artist
                                }));
                            }
                        }
                    }
                }
            }
        }

        Ok(json!({ "alternatives": alts }))
    }

    pub(super) async fn fetch_music_lyrics(
        &self,
        plugin_id: &str,
        song_id: &str,
        title: &str,
        artist: &str,
        extra_hash: &str,
    ) -> Result<Value, (String, String)> {
        // 1) Try track's native idj1 music plugin
        if !plugin_id.is_empty() && !song_id.is_empty() {
            if let Ok((pl, script, dir)) = self.load_plugin_bundle(plugin_id) {
                if pl.manifest.kind == PluginType::Music
                    && pl.manifest.capabilities.iter().any(|c| c == "lyrics")
                {
                    if let Ok(raw) = invoke_idj1(
                        pl.clone(),
                        script,
                        dir,
                        "lyrics".into(),
                        json!({
                            "id": song_id,
                            "title": title,
                            "artist": artist,
                            "extraHash": extra_hash
                        }),
                        self.log_sink(),
                    )
                    .await
                    {
                        if let Some(lrc_res) = parse_lyrics_value(&raw, &pl.manifest.name) {
                            return Ok(json!(lrc_res));
                        }
                    }
                }
            }
        }
        // 2) Fallback to LRCLIB
        fetch_lrclib_lyrics(title, artist)
            .await
            .map(|l| json!(l))
            .map_err(|e| ("E_NOT_FOUND".into(), e))
    }

    // ==================== 播放会话（跨端续播） ====================

    /// 保存播放会话：Dart 传桌面格式的 `track`/`queue`，转成便携格式（与手机端同一套 id 规则）后落盘；
    /// 同步时随 `portable.music.playback` 走 updatedAtMs 取胜（LWW）。`track` 为空表示清空会话。
    pub(super) fn music_save_playback(&self, p: Value) -> Result<Value, (String, String)> {
        let track_val = p.get("track").cloned().unwrap_or(Value::Null);
        if !track_val.is_object() {
            let mut s = self.store.write();
            if s.state.music_playback.take().is_some() {
                s.save().map_err(|e| ("E_INTERNAL".into(), e))?;
            }
            return Ok(json!({ "saved": false }));
        }
        let track: MusicTrack =
            serde_json::from_value(track_val).map_err(|e| ("E_PARSE".into(), e.to_string()))?;
        let queue: Vec<MusicTrack> = p
            .get("queue")
            .and_then(|v| v.as_array())
            .map(|arr| {
                arr.iter()
                    .filter_map(|v| serde_json::from_value::<MusicTrack>(v.clone()).ok())
                    .collect()
            })
            .unwrap_or_default();
        let mut queue_portable: Vec<Value> = if queue.is_empty() {
            vec![track_to_portable(&track)]
        } else {
            // 本机 state 存整个队列（超过 MAX_LOCAL_PLAYBACK_QUEUE 才居中截断并平移 index），
            // 重启后随机/列表模式仍能覆盖整张歌单；跨端同步归档里的 60 首窗口由 playback_for_sync 导出时再截
            queue.iter().map(track_to_portable).collect()
        };
        let track_portable = track_to_portable(&track);
        if !queue_portable.iter().any(|t| t.get("id") == track_portable.get("id")) {
            queue_portable.insert(0, track_portable.clone());
        }
        let mut index = p
            .get("index")
            .and_then(|v| v.as_i64())
            .unwrap_or(0)
            .max(0)
            .min(queue_portable.len().saturating_sub(1) as i64) as usize;
        if queue_portable.len() > MAX_LOCAL_PLAYBACK_QUEUE {
            let start = index
                .saturating_sub(MAX_LOCAL_PLAYBACK_QUEUE / 2)
                .min(queue_portable.len() - MAX_LOCAL_PLAYBACK_QUEUE);
            queue_portable = queue_portable[start..start + MAX_LOCAL_PLAYBACK_QUEUE].to_vec();
            index -= start;
        }
        let session = json!({
            "track": track_portable,
            "queue": queue_portable,
            "index": index as i64,
            "positionMs": p.get("positionMs").and_then(|v| v.as_i64()).unwrap_or(0).max(0),
            "playMode": playback_play_mode_to_portable(
                p.get("playMode").and_then(|v| v.as_str()).unwrap_or("loop")
            ),
            "updatedAtMs": chrono::Utc::now().timestamp_millis(),
        });
        let mut s = self.store.write();
        s.state.music_playback = Some(session);
        s.save().map_err(|e| ("E_INTERNAL".into(), e))?;
        Ok(json!({ "saved": true }))
    }

    // ==================== Desktop Local Custom Playlists ====================

    pub(super) fn music_local_playlists(&self) -> Value {
        let s = self.store.read();
        json!({ "playlists": s.state.music_local_playlists })
    }

    pub(super) fn music_create_playlist(
        &self,
        name: &str,
        initial_track: Option<MusicTrack>,
    ) -> Result<Value, (String, String)> {
        let trimmed = name.trim();
        if trimmed.is_empty() {
            return Err(("E_INVALID".into(), "歌单名称不能为空".into()));
        }
        let tracks: Vec<MusicTrack> = initial_track.into_iter().collect();
        let cover = tracks
            .iter()
            .find(|t| !t.cover.trim().is_empty())
            .map(|t| t.cover.trim().to_string())
            .unwrap_or_default();
        let now_ms = chrono::Utc::now().timestamp_millis();
        let pl = MusicPlaylist {
            id: uuid::Uuid::new_v4().to_string(),
            plugin_id: "local".into(),
            plugin_name: "本机歌单".into(),
            name: trimmed.to_string(),
            subtitle: format!("自建歌单 · {} 首", tracks.len()),
            cover,
            track_count: tracks.len(),
            play_count_text: String::new(),
            is_subscribed: false,
            created_at_ms: now_ms,
            tracks,
        };
        let mut s = self.store.write();
        s.state.deleted_music_playlists.remove(&pl.id);
        s.state.music_local_playlists.insert(0, pl.clone());
        s.save().map_err(|e| ("E_INTERNAL".into(), e))?;
        Ok(json!({
            "playlist": pl,
            "playlists": s.state.music_local_playlists
        }))
    }

    pub(super) fn music_rename_playlist(&self, id: &str, name: &str) -> Result<Value, (String, String)> {
        let trimmed = name.trim();
        if trimmed.is_empty() {
            return Err(("E_INVALID".into(), "歌单名称不能为空".into()));
        }
        let mut s = self.store.write();
        let Some(pl) = s.state.music_local_playlists.iter_mut().find(|p| p.id == id) else {
            return Err(("E_NOT_FOUND".into(), "本机歌单不存在".into()));
        };
        pl.name = trimmed.to_string();
        s.save().map_err(|e| ("E_INTERNAL".into(), e))?;
        Ok(json!({ "playlists": s.state.music_local_playlists }))
    }

    pub(super) fn music_delete_playlist(&self, id: &str) -> Result<Value, (String, String)> {
        let target_id = id.trim();
        if target_id.is_empty() {
            return Err(("E_INVALID".into(), "歌单 ID 不能为空".into()));
        }
        let mut s = self.store.write();
        let before = s.state.music_local_playlists.len();
        s.state.music_local_playlists.retain(|p| p.id != target_id);
        let removed = s.state.music_local_playlists.len() != before;
        let now_ms = chrono::Utc::now().timestamp_millis();
        let prev = s
            .state
            .deleted_music_playlists
            .get(target_id)
            .copied()
            .unwrap_or(0);
        s.state
            .deleted_music_playlists
            .insert(target_id.to_string(), now_ms.max(prev.saturating_add(1)));
        trim_btreemap_ts(&mut s.state.deleted_music_playlists, 500);
        s.save().map_err(|e| ("E_INTERNAL".into(), e))?;
        Ok(json!({
            "removed": removed,
            "playlists": s.state.music_local_playlists
        }))
    }

    pub(super) fn music_clone_playlist(
        &self,
        name: &str,
        tracks: Vec<MusicTrack>,
    ) -> Result<Value, (String, String)> {
        let trimmed = {
            let t = name.trim();
            if t.is_empty() {
                "克隆歌单"
            } else {
                t
            }
        };
        let dedup_sig = |t: &MusicTrack| -> (String, String) {
            (
                canonical_track_key(t),
                format!(
                    "{}|{}",
                    t.title.trim().to_ascii_lowercase(),
                    t.artist.trim().to_ascii_lowercase()
                ),
            )
        };
        let mut s = self.store.write();
        if let Some(existing) = s
            .state
            .music_local_playlists
            .iter_mut()
            .find(|p| p.name == trimmed)
        {
            let mut seen_keys: HashSet<String> = HashSet::new();
            let mut seen_sigs: HashSet<String> = HashSet::new();
            for t in &existing.tracks {
                let (k, sig) = dedup_sig(t);
                seen_keys.insert(k);
                seen_sigs.insert(sig);
            }
            let mut added = 0usize;
            let mut skipped = 0usize;
            for t in tracks {
                let (k, sig) = dedup_sig(&t);
                if seen_keys.contains(&k) || seen_sigs.contains(&sig) {
                    skipped += 1;
                } else {
                    seen_keys.insert(k);
                    seen_sigs.insert(sig);
                    existing.tracks.push(t);
                    added += 1;
                }
            }
            existing.track_count = existing.tracks.len();
            existing.subtitle = format!("自建歌单 · {} 首", existing.track_count);
            if existing.cover.trim().is_empty() {
                if let Some(c) = existing
                    .tracks
                    .iter()
                    .find(|t| !t.cover.trim().is_empty())
                    .map(|t| t.cover.trim().to_string())
                {
                    existing.cover = c;
                }
            }
            let cloned = existing.clone();
            s.save().map_err(|e| ("E_INTERNAL".into(), e))?;
            return Ok(json!({
                "playlist": cloned,
                "added": added,
                "skipped": skipped,
                "merged": true,
                "playlists": s.state.music_local_playlists
            }));
        }

        let mut seen_keys: HashSet<String> = HashSet::new();
        let mut seen_sigs: HashSet<String> = HashSet::new();
        let mut unique = Vec::new();
        let mut skipped = 0usize;
        for t in tracks {
            let (k, sig) = dedup_sig(&t);
            if seen_keys.contains(&k) || seen_sigs.contains(&sig) {
                skipped += 1;
            } else {
                seen_keys.insert(k);
                seen_sigs.insert(sig);
                unique.push(t);
            }
        }
        let added = unique.len();
        let cover = unique
            .iter()
            .find(|t| !t.cover.trim().is_empty())
            .map(|t| t.cover.trim().to_string())
            .unwrap_or_default();
        let pl = MusicPlaylist {
            id: uuid::Uuid::new_v4().to_string(),
            plugin_id: "local".into(),
            plugin_name: "本机歌单".into(),
            name: trimmed.to_string(),
            subtitle: format!("本地克隆歌单 · {} 首", added),
            cover,
            track_count: added,
            play_count_text: String::new(),
            is_subscribed: false,
            created_at_ms: chrono::Utc::now().timestamp_millis(),
            tracks: unique,
        };
        s.state.music_local_playlists.insert(0, pl.clone());
        s.save().map_err(|e| ("E_INTERNAL".into(), e))?;
        Ok(json!({
            "playlist": pl,
            "added": added,
            "skipped": skipped,
            "merged": false,
            "playlists": s.state.music_local_playlists
        }))
    }

    pub(super) fn music_add_track_to_playlist(
        &self,
        playlist_id: &str,
        track: MusicTrack,
    ) -> Result<Value, (String, String)> {
        let mut s = self.store.write();
        let Some(pl) = s
            .state
            .music_local_playlists
            .iter_mut()
            .find(|p| p.id == playlist_id)
        else {
            return Err(("E_NOT_FOUND".into(), "本机歌单不存在".into()));
        };
        let key = canonical_track_key(&track);
        let existed = pl
            .tracks
            .iter()
            .any(|t| t.id == track.id && t.plugin_id == track.plugin_id || canonical_track_key(t) == key);
        if !existed {
            pl.tracks.insert(0, track);
        }
        pl.track_count = pl.tracks.len();
        pl.subtitle = format!("自建歌单 · {} 首", pl.track_count);
        if pl.cover.trim().is_empty() {
            if let Some(c) = pl
                .tracks
                .iter()
                .find(|t| !t.cover.trim().is_empty())
                .map(|t| t.cover.trim().to_string())
            {
                pl.cover = c;
            }
        }
        s.save().map_err(|e| ("E_INTERNAL".into(), e))?;
        Ok(json!({
            "added": !existed,
            "playlists": s.state.music_local_playlists
        }))
    }

    pub(super) fn music_remove_track_from_playlist(
        &self,
        playlist_id: &str,
        track_id: &str,
    ) -> Result<Value, (String, String)> {
        let mut s = self.store.write();
        let Some(pl) = s
            .state
            .music_local_playlists
            .iter_mut()
            .find(|p| p.id == playlist_id)
        else {
            return Err(("E_NOT_FOUND".into(), "本机歌单不存在".into()));
        };
        let before = pl.tracks.len();
        pl.tracks.retain(|t| {
            t.id != track_id
                && format!("{}:{}", t.plugin_id, t.id) != track_id
                && canonical_track_key(t) != track_id
        });
        let removed = pl.tracks.len() != before;
        pl.track_count = pl.tracks.len();
        pl.subtitle = format!("自建歌单 · {} 首", pl.track_count);
        if removed {
            pl.cover = pl
                .tracks
                .iter()
                .find(|t| !t.cover.trim().is_empty())
                .map(|t| t.cover.trim().to_string())
                .unwrap_or_default();
        }
        s.save().map_err(|e| ("E_INTERNAL".into(), e))?;
        Ok(json!({
            "removed": removed,
            "playlists": s.state.music_local_playlists
        }))
    }
}

/// 快速探测音频直链是否真的可播：只请求前 1 字节（Range），不整段下载。
/// 判据：HTTP 2xx 且不是 HTML / JSON 错误页；超时、连接失败、4xx/5xx 一律视为不可播。
/// 用来避免「洛雪音源解析出一个死链就直接返回，其他音源再也不试」的情况。
async fn lx_url_playable(url: &str, headers: &HashMap<String, String>) -> bool {
    if !is_safe_playback_url(url, true) {
        return false;
    }
    let Ok(client) = crate::net_proxy::apply_proxy_policy(
        reqwest::Client::builder()
            .connect_timeout(std::time::Duration::from_secs(4))
            .timeout(std::time::Duration::from_secs(8)),
    )
    .build()
    else {
        return true;
    };
    let mut req = client
        .get(url)
        .header(reqwest::header::RANGE, "bytes=0-0")
        .header(reqwest::header::ACCEPT, "*/*");
    for (k, v) in headers {
        if let (Ok(name), Ok(val)) = (
            reqwest::header::HeaderName::from_bytes(k.as_bytes()),
            reqwest::header::HeaderValue::from_str(v),
        ) {
            req = req.header(name, val);
        }
    }
    match req.send().await {
        Ok(resp) => {
            if !resp.status().is_success() {
                return false;
            }
            let ct = resp
                .headers()
                .get(reqwest::header::CONTENT_TYPE)
                .and_then(|v| v.to_str().ok())
                .unwrap_or("")
                .to_ascii_lowercase();
            !(ct.contains("text/html") || ct.contains("application/json"))
        }
        Err(_) => false,
    }
}

/// 洛雪音源平台码（wy/tx/kg/kw/mg/qs）：与安卓端 `lxSourceKey` 对齐。
/// 识别不出来就返回 None —— 以前这里默认套 "wy"，拿别的平台 id 去网易撞号会解析出完全另一首歌。
fn lx_source_code(lx_platform: &str, plugin_id: &str, platform: &str) -> Option<String> {
    let explicit = lx_platform.trim().to_ascii_lowercase();
    if !explicit.is_empty() {
        return Some(explicit);
    }
    let hint = format!("{} {}", plugin_id, platform).to_ascii_lowercase();
    if hint.contains("netease") || hint.contains("网易") {
        return Some("wy".into());
    }
    if hint.contains("qq") || hint.contains("tx") {
        return Some("tx".into());
    }
    if hint.contains("kugou") || hint.contains("酷狗") {
        return Some("kg".into());
    }
    if hint.contains("kuwo") || hint.contains("酷我") {
        return Some("kw".into());
    }
    if hint.contains("migu") || hint.contains("咪咕") {
        return Some("mg".into());
    }
    if hint.contains("qishui") || hint.contains("汽水") {
        return Some("qs".into());
    }
    None
}

/// 标题归一化：去掉括号及其内容（Live/翻唱等版本后缀）与标点空白，转小写。
fn norm_music_title(raw: &str) -> String {
    let mut out = String::new();
    let mut depth = 0i32;
    for ch in raw.chars() {
        match ch {
            '(' | '（' | '[' | '【' => depth += 1,
            ')' | '）' | ']' | '】' => depth = (depth - 1).max(0),
            _ if depth > 0 => {}
            _ if ch.is_alphanumeric() => {
                for lc in ch.to_lowercase() {
                    out.push(lc);
                }
            }
            _ => {}
        }
    }
    out
}

/// 跨源搜索结果是否就是同一首：归一化后互相包含才算（空标题一律返回 false）。
fn title_matches(target: &str, candidate: &str) -> bool {
    let t = norm_music_title(target);
    let c = norm_music_title(candidate);
    !t.is_empty() && !c.is_empty() && (c.contains(&t) || t.contains(&c))
}

// ==================== 内置直连榜单 / 推荐歌单（网易云 / QQ / 酷狗） ====================
//
// 桌面端音乐板块原来是「只认插件」：插件没给到的平台（尤其是酷狗）在「探索」里没有榜单，
// 推荐歌单也一条都没有。这里直接请求平台公开接口（与安卓 `MusicProviderHub.fetch*Charts` 同源同参数），
// 按「平台 + 榜单名」去重后补进插件结果：插件已有的同名榜单优先，插件没覆盖的平台整块补上。

const BUILTIN_UA: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";

/// 平台标签：从插件名 / 榜单名里认出平台（与安卓 `musicPlatformTagOf` 对齐）。
fn chart_tag(plugin_name: &str, chart_name: &str) -> &'static str {
    let s = format!("{} {}", plugin_name, chart_name).to_lowercase();
    if s.trim().is_empty() {
        return "-";
    }
    if s.contains("酷狗") || s.contains("kugou") || s.contains("kugoo") {
        return "kugou";
    }
    if s.contains("网易") || s.contains("netease") || s.contains("163") {
        return "netease";
    }
    if s.contains("qq") || s.contains("腾讯") {
        return "qq";
    }
    if s.contains("汽水") || s.contains("qishui") {
        return "qishui";
    }
    "-"
}

/// 榜单名归一化：去空格、平台前缀与「榜」字，用来判断两端是不是同一个榜。
fn normalize_chart_name(raw: &str) -> String {
    let mut s = raw.to_lowercase().replace(' ', "").replace('　', "");
    for t in [
        "qq音乐", "网易云音乐", "网易云", "网易", "酷狗音乐", "酷狗", "netease", "kugou", "qq", "音乐", "榜",
    ] {
        s = s.replace(t, "");
    }
    s
}

fn builtin_client() -> Option<reqwest::Client> {
    crate::net_proxy::apply_proxy_policy(
        reqwest::Client::builder()
            .connect_timeout(std::time::Duration::from_secs(8))
            .timeout(std::time::Duration::from_secs(15)),
    )
    .build()
    .ok()
}

fn https_url(raw: &str) -> String {
    let s = raw.trim();
    if let Some(rest) = s.strip_prefix("http://") {
        format!("https://{rest}")
    } else {
        s.to_string()
    }
}

/// 平台返回的歌名里偶尔带 HTML 实体（QQ 最常见），做最小解码。
/// 去掉便携格式的源前缀：netease:123 → 123（洛雪脚本只认裸 id）。
fn strip_source_prefix(id: &str) -> &str {
    for p in ["netease:", "qq:", "kugou:", "qishui:"] {
        if let Some(rest) = id.strip_prefix(p) {
            return rest;
        }
    }
    id
}

fn decode_html_basic(s: &str) -> String {
    s.replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
}

fn joined_names(val: Option<&Value>, key: &str) -> String {
    val.and_then(|v| v.as_array())
        .map(|arr| {
            arr.iter()
                .filter_map(|a| a.get(key).and_then(|n| n.as_str()))
                .map(|s| s.trim().to_string())
                .filter(|s| !s.is_empty())
                .collect::<Vec<_>>()
                .join(" / ")
        })
        .unwrap_or_default()
}

fn parse_netease_builtin_track(t: &Value) -> Option<MusicTrack> {
    let tid = t.get("id").and_then(|v| v.as_i64())?;
    let title = str_field(t.get("name"));
    if title.is_empty() {
        return None;
    }
    let artist = {
        let a = joined_names(t.get("ar"), "name");
        if a.is_empty() { "未知歌手".to_string() } else { a }
    };
    let al = t.get("al");
    let album = al.and_then(|a| a.get("name")).and_then(|n| n.as_str()).unwrap_or("").to_string();
    let cover = https_url(al.and_then(|a| a.get("picUrl")).and_then(|n| n.as_str()).unwrap_or(""));
    let duration_ms = t.get("dt").and_then(|v| v.as_f64()).unwrap_or(0.0) as i64;
    let fee = t.get("fee").and_then(|v| v.as_i64()).unwrap_or(0);
    let entitlement = if fee == 0 || fee == 8 { "full" } else { "preview" };
    let quality_label = if t.get("sq").map(|v| !v.is_null()).unwrap_or(false) {
        "FLAC"
    } else if t.get("h").map(|v| !v.is_null()).unwrap_or(false) {
        "HQ 320k"
    } else {
        "128k"
    };
    Some(MusicTrack {
        id: format!("netease:{tid}"),
        plugin_id: "builtin:netease".into(),
        platform: "网易云音乐".into(),
        title,
        artist,
        album,
        cover,
        duration_ms,
        quality_label: quality_label.into(),
        entitlement: entitlement.into(),
        artist_id: t.pointer("/ar/0/id").and_then(|v| v.as_i64()).map(|v| v.to_string()),
        album_id: al.and_then(|a| a.get("id")).and_then(|v| v.as_i64()).map(|v| v.to_string()),
        lx_platform: Some("wy".into()),
        raw: Some(t.clone()),
        ..Default::default()
    })
}

fn parse_qq_builtin_track(s: &Value) -> Option<MusicTrack> {
    let mid = str_field(s.get("mid"));
    if mid.is_empty() {
        return None;
    }
    let title_raw = {
        let t = str_field(s.get("title"));
        if t.is_empty() { str_field(s.get("name")) } else { t }
    };
    if title_raw.is_empty() {
        return None;
    }
    let title = decode_html_basic(&title_raw);
    let artist = {
        let a = joined_names(s.get("singer"), "name");
        if a.is_empty() { "未知歌手".to_string() } else { a }
    };
    let alb = s.get("album");
    let album = alb.and_then(|a| a.get("name")).and_then(|n| n.as_str()).unwrap_or("").to_string();
    let album_mid = alb.and_then(|a| a.get("mid")).and_then(|n| n.as_str()).unwrap_or("").to_string();
    let cover = if album_mid.is_empty() {
        String::new()
    } else {
        format!("https://y.gtimg.cn/music/photo_new/T002R500x500M000{album_mid}.jpg")
    };
    let duration_ms = (s.get("interval").and_then(|v| v.as_f64()).unwrap_or(0.0) * 1000.0) as i64;
    let has_flac = s.pointer("/file/size_flac").and_then(|v| v.as_i64()).unwrap_or(0) > 0;
    Some(MusicTrack {
        id: format!("qq:{mid}"),
        plugin_id: "builtin:qq".into(),
        platform: "QQ 音乐".into(),
        title,
        artist,
        album,
        cover,
        duration_ms,
        quality_label: if has_flac { "FLAC" } else { "HQ" }.into(),
        entitlement: "full".into(),
        artist_id: s.pointer("/singer/0/mid").and_then(|v| v.as_str()).map(|v| v.to_string()),
        album_id: if album_mid.is_empty() { None } else { Some(album_mid) },
        lx_platform: Some("tx".into()),
        raw: Some(s.clone()),
        ..Default::default()
    })
}

fn parse_kugou_builtin_track(item: &Value) -> Option<MusicTrack> {
    let hash = str_field(item.get("hash"));
    if hash.is_empty() {
        return None;
    }
    let raw_name = str_field(item.get("filename"));
    if raw_name.is_empty() {
        return None;
    }
    let (artist, title) = match raw_name.split_once(" - ") {
        Some((a, t)) => (a.trim().to_string(), t.trim().to_string()),
        None => ("未知歌手".to_string(), raw_name.trim().to_string()),
    };
    let cover_raw = item
        .get("trans_param")
        .and_then(|p| p.get("union_cover"))
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .replace("{size}", "400");
    let duration_ms = (item.get("duration").and_then(|v| v.as_f64()).unwrap_or(0.0) * 1000.0) as i64;
    let has_sq = !str_field(item.get("sqhash")).is_empty();
    Some(MusicTrack {
        id: format!("kugou:{hash}"),
        plugin_id: "builtin:kugou".into(),
        platform: "酷狗音乐".into(),
        title,
        artist,
        album: str_field(item.get("remark")),
        cover: https_url(&cover_raw),
        duration_ms,
        quality_label: if has_sq { "SQ" } else { "HQ" }.into(),
        entitlement: "full".into(),
        extra_hash: Some(hash.clone()),
        lx_platform: Some("kg".into()),
        raw: Some(item.clone()),
        ..Default::default()
    })
}

async fn builtin_netease_charts(c: &reqwest::Client) -> Vec<MusicChart> {
    const SPECS: [(&str, &str, &str); 4] = [
        ("3778678", "热歌榜", "每日更新 · 网易云最热单曲"),
        ("19723756", "飙升榜", "实时热度飙升 TOP30"),
        ("3779629", "新歌榜", "最新发行华语 / 欧美单曲"),
        ("2884035", "原创榜", "独立音乐人精选原创"),
    ];
    let futs = SPECS.iter().map(|(id, name, sub)| {
        let c = c.clone();
        let (id, name, sub) = (*id, *name, *sub);
        async move {
            let url = format!("https://music.163.com/api/v6/playlist/detail?id={id}&n=30&s=0");
            let text = c
                .get(&url)
                .header("Referer", "https://music.163.com/")
                .header("User-Agent", BUILTIN_UA)
                .send()
                .await
                .ok()?
                .text()
                .await
                .ok()?;
            let v: Value = serde_json::from_str(&text).ok()?;
            let arr = v.pointer("/playlist/tracks")?.as_array()?;
            let tracks: Vec<MusicTrack> = arr
                .iter()
                .take(30)
                .filter_map(parse_netease_builtin_track)
                .collect();
            if tracks.is_empty() {
                return None;
            }
            Some(MusicChart {
                id: format!("builtin:netease:{id}"),
                plugin_id: "builtin:netease".into(),
                plugin_name: "网易云音乐".into(),
                name: name.into(),
                subtitle: sub.into(),
                updated_label: "网易云 · 今日更新".into(),
                covers: tracks
                    .iter()
                    .filter(|t| !t.cover.is_empty())
                    .map(|t| t.cover.clone())
                    .take(4)
                    .collect(),
                tracks,
            })
        }
    });
    join_all(futs).await.into_iter().flatten().collect()
}

async fn builtin_qq_charts(c: &reqwest::Client) -> Vec<MusicChart> {
    const SPECS: [(i64, &str, &str); 4] = [
        (26, "QQ 热歌榜", "全站热门单曲风向标"),
        (62, "QQ 飙升榜", "24 小时热度增速最快"),
        (4, "QQ 流行指数榜", "全网社交流行热曲"),
        (27, "QQ 新歌榜", "华语与国际新歌速递"),
    ];
    let futs = SPECS.iter().map(|(top_id, name, sub)| {
        let c = c.clone();
        let (top_id, name, sub) = (*top_id, *name, *sub);
        async move {
            let payload = json!({
                "detail": {
                    "module": "musicToplist.ToplistInfoServer",
                    "method": "GetDetail",
                    "param": { "topId": top_id, "offset": 0, "num": 30 }
                }
            });
            let text = c
                .post("https://u.y.qq.com/cgi-bin/musicu.fcg")
                .header("Referer", "https://y.qq.com/")
                .header("Origin", "https://y.qq.com")
                .header("User-Agent", BUILTIN_UA)
                .json(&payload)
                .send()
                .await
                .ok()?
                .text()
                .await
                .ok()?;
            let v: Value = serde_json::from_str(&text).ok()?;
            let arr = v.pointer("/detail/data/songInfoList")?.as_array()?;
            let tracks: Vec<MusicTrack> = arr
                .iter()
                .take(30)
                .filter_map(parse_qq_builtin_track)
                .collect();
            if tracks.is_empty() {
                return None;
            }
            Some(MusicChart {
                id: format!("builtin:qq:{top_id}"),
                plugin_id: "builtin:qq".into(),
                plugin_name: "QQ 音乐".into(),
                name: name.into(),
                subtitle: sub.into(),
                updated_label: "QQ 音乐 · 每日更新".into(),
                covers: tracks
                    .iter()
                    .filter(|t| !t.cover.is_empty())
                    .map(|t| t.cover.clone())
                    .take(4)
                    .collect(),
                tracks,
            })
        }
    });
    join_all(futs).await.into_iter().flatten().collect()
}

async fn builtin_kugou_charts(c: &reqwest::Client) -> Vec<MusicChart> {
    // NOTE: mobilecdnbj.kugou.com 的 https 证书域名不匹配，只能走 http（与安卓端一致）。
    const SPECS: [(i64, &str, &str); 8] = [
        (8888, "酷狗 TOP500", "国民传唱金曲总榜"),
        (6666, "酷狗飙升榜", "每日飙升黑马单曲"),
        (74534, "酷狗新歌榜", "最新发行单曲速递"),
        (85432, "酷狗百万收藏榜", "百万收藏人气金曲"),
        (31308, "酷狗内地榜", "华语内地热度排行"),
        (33165, "酷狗粤语金曲榜", "粤语经典与热播"),
        (82831, "酷狗网络热歌榜", "全网刷屏热曲"),
        (24971, "酷狗 DJ 热歌榜", "夜店与短视频热单"),
    ];
    let futs = SPECS.iter().map(|(rank_id, name, sub)| {
        let c = c.clone();
        let (rank_id, name, sub) = (*rank_id, *name, *sub);
        async move {
            let url = format!(
                "http://mobilecdnbj.kugou.com/api/v3/rank/song?rankid={rank_id}&page=1&pagesize=30&plat=0&version=9108"
            );
            let text = c
                .get(&url)
                .header("User-Agent", BUILTIN_UA)
                .send()
                .await
                .ok()?
                .text()
                .await
                .ok()?;
            let v: Value = serde_json::from_str(&text).ok()?;
            let arr = v.pointer("/data/info")?.as_array()?;
            let tracks: Vec<MusicTrack> = arr
                .iter()
                .take(30)
                .filter_map(parse_kugou_builtin_track)
                .collect();
            if tracks.is_empty() {
                return None;
            }
            Some(MusicChart {
                id: format!("builtin:kugou:{rank_id}"),
                plugin_id: "builtin:kugou".into(),
                plugin_name: "酷狗音乐".into(),
                name: name.into(),
                subtitle: sub.into(),
                updated_label: "酷狗 · 实时更新".into(),
                covers: tracks
                    .iter()
                    .filter(|t| !t.cover.is_empty())
                    .map(|t| t.cover.clone())
                    .take(4)
                    .collect(),
                tracks,
            })
        }
    });
    join_all(futs).await.into_iter().flatten().collect()
}

/// 三个平台的内置榜单一起拉（任一平台失败不影响其它）。
async fn builtin_charts() -> Vec<MusicChart> {
    let Some(c) = builtin_client() else {
        return Vec::new();
    };
    let (ne, qq, kg) = futures_util::join!(
        builtin_netease_charts(&c),
        builtin_qq_charts(&c),
        builtin_kugou_charts(&c)
    );
    let mut out = Vec::with_capacity(ne.len() + qq.len() + kg.len());
    out.extend(ne);
    out.extend(qq);
    out.extend(kg);
    out
}

/// 内置推荐歌单（网易云公开推荐 + QQ 精选歌单）：桌面端之前一条都没有。
async fn builtin_playlists() -> Vec<MusicPlaylist> {
    let Some(c) = builtin_client() else {
        return Vec::new();
    };
    let mut out: Vec<MusicPlaylist> = Vec::new();
    // 网易云：/api/personalized/playlist（免登录公开推荐）
    if let Ok(resp) = c
        .get("https://music.163.com/api/personalized/playlist?limit=10")
        .header("Referer", "https://music.163.com/")
        .header("User-Agent", BUILTIN_UA)
        .send()
        .await
    {
        if let Ok(text) = resp.text().await {
            if let Ok(v) = serde_json::from_str::<Value>(&text) {
                if let Some(arr) = v.get("result").and_then(|x| x.as_array()) {
                    for it in arr.iter().take(10) {
                        let rid = it.get("id").and_then(|x| x.as_i64()).unwrap_or(0);
                        let name = str_field(it.get("name"));
                        if rid <= 0 || name.is_empty() {
                            continue;
                        }
                        let cnt = it.get("trackCount").and_then(|x| x.as_u64()).unwrap_or(0) as usize;
                        out.push(MusicPlaylist {
                            id: format!("rec:netease:{rid}"),
                            plugin_id: "builtin:netease".into(),
                            plugin_name: "网易云音乐".into(),
                            name,
                            subtitle: format!("网易云推荐歌单 · {} 首", cnt),
                            cover: https_url(&str_field(it.get("picUrl"))),
                            track_count: cnt,
                            play_count_text: String::new(),
                            is_subscribed: false,
                            created_at_ms: 0,
                            tracks: Vec::new(),
                        });
                    }
                }
            }
        }
    }
    // QQ：fcg_get_diss_by_tag（免登录精选歌单）
    let qq_url = "https://c.y.qq.com/splcloud/fcgi-bin/fcg_get_diss_by_tag.fcg?picmid=1&rnd=0.5&g_tk=5381&loginUin=0&hostUin=0&format=json&inCharset=utf8&outCharset=utf-8&notice=0&platform=yqq.json&needNewCode=0&categoryId=10000000&sortId=5&sin=0&ein=5";
    if let Ok(resp) = c
        .get(qq_url)
        .header("Referer", "https://y.qq.com/")
        .header("User-Agent", BUILTIN_UA)
        .send()
        .await
    {
        if let Ok(text) = resp.text().await {
            if let Ok(v) = serde_json::from_str::<Value>(&text) {
                if let Some(arr) = v.pointer("/data/list").and_then(|x| x.as_array()) {
                    for it in arr.iter().take(6) {
                        let rid = str_field(it.get("dissid"));
                        let name = str_field(it.get("dissname"));
                        if rid.is_empty() || name.is_empty() {
                            continue;
                        }
                        out.push(MusicPlaylist {
                            id: format!("rec:qq:{rid}"),
                            plugin_id: "builtin:qq".into(),
                            plugin_name: "QQ 音乐".into(),
                            name,
                            subtitle: "QQ 音乐精选歌单".into(),
                            cover: https_url(&str_field(it.get("imgurl"))),
                            track_count: 0,
                            play_count_text: String::new(),
                            is_subscribed: false,
                            created_at_ms: 0,
                            tracks: Vec::new(),
                        });
                    }
                }
            }
        }
    }
    out
}

/// 内置推荐歌单的曲目：`rec:netease:<id>` / `rec:qq:<dissid>`。
async fn builtin_playlist_tracks(id: &str) -> Vec<MusicTrack> {
    let Some(c) = builtin_client() else {
        return Vec::new();
    };
    if let Some(rid) = id.strip_prefix("rec:netease:") {
        let url = format!("https://music.163.com/api/v6/playlist/detail?id={rid}&n=100&s=0");
        let Ok(resp) = c
            .get(&url)
            .header("Referer", "https://music.163.com/")
            .header("User-Agent", BUILTIN_UA)
            .send()
            .await
        else {
            return Vec::new();
        };
        let Ok(text) = resp.text().await else {
            return Vec::new();
        };
        let Ok(v) = serde_json::from_str::<Value>(&text) else {
            return Vec::new();
        };
        let Some(arr) = v.pointer("/playlist/tracks").and_then(|x| x.as_array()) else {
            return Vec::new();
        };
        return arr.iter().take(100).filter_map(parse_netease_builtin_track).collect();
    }
    if let Some(dissid) = id.strip_prefix("rec:qq:") {
        let Ok(disstid) = dissid.parse::<i64>() else {
            return Vec::new();
        };
        let payload = json!({
            "comm": { "ct": 24, "cv": 0, "format": "json" },
            "req": {
                "module": "music.srfDissInfo.aiDissInfo",
                "method": "uniform_get_Dissinfo",
                "param": { "disstid": disstid, "song_begin": 0, "song_num": 100, "onlysonglist": 0 }
            }
        });
        let Ok(resp) = c
            .post("https://u.y.qq.com/cgi-bin/musicu.fcg")
            .header("Referer", "https://y.qq.com/")
            .header("User-Agent", BUILTIN_UA)
            .json(&payload)
            .send()
            .await
        else {
            return Vec::new();
        };
        let Ok(text) = resp.text().await else {
            return Vec::new();
        };
        let Ok(v) = serde_json::from_str::<Value>(&text) else {
            return Vec::new();
        };
        let Some(arr) = v.pointer("/req/data/songlist").and_then(|x| x.as_array()) else {
            return Vec::new();
        };
        return arr.iter().take(100).filter_map(parse_qq_builtin_track).collect();
    }
    Vec::new()
}


