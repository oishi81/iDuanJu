use super::helpers::{opt_str_field, str_field, str_vec};
use super::CoreEngine;
use crate::maccms_tvbox::{cms_site_key, normalize_maccms_api};
use crate::models::{
    InstalledPlugin, MacCmsSite, MediaItem, PluginArchive, PluginManifest, PluginSubscription,
    PluginSubscriptionEntry, PluginType,
};
use crate::plugin_runtime::{cookie_header_for_url, load_plugin_cookies};
use crate::proxy::{cover_pipeline_required, ProxyTicket};
use crate::security::{is_blocked_private_host, plugin_directory_name, validate_manifest};
use futures_util::stream::{self, StreamExt};
use serde_json::{json, Value};
use std::cmp::Ordering;
use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use url::Url;

const SUBSCRIPTION_CONCURRENCY: usize = 6;

pub(crate) fn compare_versions(a: &str, b: &str) -> Ordering {
    let parse_parts = |s: &str| -> Vec<u64> {
        let trimmed = s.trim().trim_start_matches(['v', 'V']);
        let main = trimmed.split(['-', '+']).next().unwrap_or(trimmed);
        main.split('.')
            .map(|seg| seg.trim().parse::<u64>().unwrap_or(0))
            .collect()
    };
    let pa = parse_parts(a);
    let pb = parse_parts(b);
    let max_len = pa.len().max(pb.len());
    for i in 0..max_len {
        let va = pa.get(i).copied().unwrap_or(0);
        let vb = pb.get(i).copied().unwrap_or(0);
        match va.cmp(&vb) {
            Ordering::Equal => continue,
            other => return other,
        }
    }
    Ordering::Equal
}

pub(crate) fn parse_subscription_entries(val: &Value, base_url: &Url) -> Vec<PluginSubscriptionEntry> {
    let Some(arr) = val.get("plugins").and_then(|v| v.as_array()) else {
        return Vec::new();
    };
    let mut entries = Vec::new();
    let mut seen_urls = HashSet::new();
    for entry in arr {
        let raw_url = entry
            .get("manifest")
            .or_else(|| entry.get("url"))
            .or_else(|| entry.get("downloadUrl"))
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .trim();
        if raw_url.is_empty() {
            continue;
        }
        let resolved_url = base_url
            .join(raw_url)
            .map(|u| u.to_string())
            .unwrap_or_else(|_| raw_url.to_string());
        if !seen_urls.insert(resolved_url.clone()) {
            continue;
        }
        let id = str_field(entry.get("id"));
        let name = str_field(entry.get("name"));
        let author = match entry.get("author") {
            Some(Value::String(s)) => s.trim().to_string(),
            Some(Value::Object(obj)) => str_field(obj.get("name")),
            _ => String::new(),
        };
        let fallback_id = if id.is_empty() {
            resolved_url.rsplit('/').next().unwrap_or("plugin").to_string()
        } else {
            id.clone()
        };
        entries.push(PluginSubscriptionEntry {
            id: fallback_id.clone(),
            name: if name.is_empty() { fallback_id } else { name },
            version: str_field(entry.get("version")),
            description: str_field(entry.get("description").or_else(|| entry.get("desc"))),
            plugin_type: str_field(entry.get("type").or_else(|| entry.get("kind"))),
            url: resolved_url,
            icon: opt_str_field(entry.get("icon")),
            author,
        });
    }
    entries
}

fn build_plugin_http_client() -> Result<reqwest::Client, (String, String)> {
    crate::net_proxy::apply_proxy_policy(
        reqwest::Client::builder()
            .connect_timeout(std::time::Duration::from_secs(10))
            .timeout(std::time::Duration::from_secs(25)),
    )
    .build()
    .map_err(|e| ("E_INTERNAL".into(), e.to_string()))
}

impl CoreEngine {
    // ==================== Image Proxy Helper ====================

    pub(super) fn plugin_dir_path(&self, plugin_id: &str) -> PathBuf {
        self.plugins_dir.join(plugin_directory_name(plugin_id))
    }

    pub(crate) fn proxy_image_if_needed(
        &self,
        plugin: &InstalledPlugin,
        raw_url: &str,
        headers_val: Option<&Value>,
        transform_val: Option<&Value>,
    ) -> String {
        let u = raw_url.trim();
        if u.is_empty() || (!u.starts_with("http://") && !u.starts_with("https://")) {
            return u.to_string();
        }
        let mut headers = HashMap::new();
        if let Some(obj) = headers_val.and_then(|v| v.as_object()) {
            for (k, v) in obj {
                if let Some(vs) = v.as_str() {
                    headers.insert(k.clone(), vs.to_string());
                }
            }
        }
        let transform = transform_val.filter(|v| v.is_object()).cloned();
        let dir = self.plugin_dir_path(&plugin.id);
        let cookies = load_plugin_cookies(&dir);
        if !cookies.is_empty() {
            if let Ok(parsed) = Url::parse(u) {
                let share = plugin.manifest.permissions.cookie_share.as_deref().unwrap_or(&[]);
                if let Some(ck) = cookie_header_for_url(&cookies, &parsed, share) {
                    headers.entry("Cookie".to_string()).or_insert(ck);
                }
            }
        }
        // Anti-hotlink protection on Music / Comic CDNs rejects default Dart UA without browser UA/Referer.
        let lower_u = u.to_ascii_lowercase();
        let needs_anti_hotlink = plugin.manifest.kind == PluginType::Music
            || plugin.manifest.kind == PluginType::Comic
            || lower_u.contains("music.126.net")
            || lower_u.contains(".126.net/")
            || lower_u.contains("y.gtimg.cn")
            || lower_u.contains("kugou.com")
            || lower_u.contains("kgimg.com");
        if needs_anti_hotlink {
            if !headers.keys().any(|k| k.eq_ignore_ascii_case("user-agent")) {
                // Use Chromium desktop UA instead of Safari UA so dynamic CDNs never negotiate HEIC.
                headers.insert(
                    "User-Agent".to_string(),
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36".to_string(),
                );
            }
            if lower_u.contains("126.net") {
                headers
                    .entry("Referer".to_string())
                    .or_insert_with(|| "https://music.163.com/".to_string());
            } else if lower_u.contains("gtimg.cn") || lower_u.contains("qq.com") {
                headers
                    .entry("Referer".to_string())
                    .or_insert_with(|| "https://y.qq.com/".to_string());
            } else if lower_u.contains("kugou") || lower_u.contains("kgimg") {
                headers
                    .entry("Referer".to_string())
                    .or_insert_with(|| "https://www.kugou.com/".to_string());
            }
        }
        let prefers_direct = plugin.manifest.permissions.prefers_direct();
        let needs_cover_crypto = cover_pipeline_required(&lower_u);
        let force_proxy = if prefers_direct {
            crate::net_proxy::should_proxy_external_streams()
        } else {
            crate::net_proxy::should_proxy_external_media()
        };
        if headers.is_empty() && transform.is_none() && !needs_cover_crypto && !force_proxy {
            return u.to_string();
        }
        self.proxy.register_image(ProxyTicket {
            url: u.to_string(),
            headers,
            format: "image".into(),
            image_transform: transform,
            direct: prefers_direct,
            ..Default::default()
        })
    }

    pub(crate) fn proxy_plain_external_image_if_needed(&self, raw_url: &str) -> String {
        let u = raw_url.trim();
        if u.is_empty()
            || (!u.starts_with("http://") && !u.starts_with("https://"))
            || u.starts_with("http://127.0.0.1:")
            || u.starts_with("http://localhost:")
        {
            return u.to_string();
        }
        if !cover_pipeline_required(u) && !crate::net_proxy::should_proxy_external_media() {
            return u.to_string();
        }
        self.proxy.register_image(ProxyTicket {
            url: u.to_string(),
            format: "image".into(),
            ..Default::default()
        })
    }

    pub(super) fn decorate_history_covers(
        &self,
        plugins: &[InstalledPlugin],
        rows: &[crate::models::WatchProgress],
    ) -> Vec<crate::models::WatchProgress> {
        rows.iter()
            .map(|r| {
                let mut next = r.clone();
                if !next.cover.is_empty() && !next.cover.starts_with("http://127.0.0.1:") {
                    if let Some(pl) = plugins.iter().find(|p| p.id == next.plugin_id) {
                        next.cover = self.proxy_image_if_needed(pl, &next.cover, None, None);
                    } else {
                        next.cover = self.proxy_plain_external_image_if_needed(&next.cover);
                    }
                }
                next
            })
            .collect()
    }

    pub(super) fn decorate_favorite_covers(
        &self,
        plugins: &[InstalledPlugin],
        rows: &[crate::models::FavoriteMedia],
    ) -> Vec<crate::models::FavoriteMedia> {
        rows.iter()
            .map(|r| {
                let mut next = r.clone();
                if !next.cover.is_empty() && !next.cover.starts_with("http://127.0.0.1:") {
                    if let Some(pl) = plugins.iter().find(|p| p.id == next.plugin_id) {
                        next.cover = self.proxy_image_if_needed(pl, &next.cover, None, None);
                    } else {
                        next.cover = self.proxy_plain_external_image_if_needed(&next.cover);
                    }
                }
                next
            })
            .collect()
    }

    pub(super) fn normalize_media_items(
        &self,
        val: Option<&Value>,
        plugin: &InstalledPlugin,
    ) -> Vec<MediaItem> {
        let mut out = Vec::new();
        let mut seen = HashSet::new();
        if let Some(arr) = val.and_then(|v| v.as_array()) {
            for x in arr {
                let id = str_field(x.get("id"));
                let title = str_field(x.get("title"));
                if id.is_empty() || title.is_empty() || !seen.insert(id.clone()) {
                    continue;
                }
                let raw_cover = str_field(x.get("cover"));
                let cover = self.proxy_image_if_needed(
                    plugin,
                    &raw_cover,
                    x.get("coverHeaders"),
                    x.get("coverTransform"),
                );
                let remarks = str_field(x.get("remarks"));
                let subtitle = opt_str_field(x.get("subtitle")).or_else(|| {
                    if !remarks.is_empty() {
                        Some(remarks.clone())
                    } else {
                        None
                    }
                });
                let score = match x.get("score") {
                    Some(Value::String(s)) if !s.trim().is_empty() => Some(s.trim().to_string()),
                    Some(Value::Number(n)) => Some(n.to_string()),
                    _ => None,
                };
                out.push(MediaItem {
                    id,
                    plugin_id: plugin.id.clone(),
                    title,
                    cover,
                    remarks,
                    subtitle,
                    score,
                    year: opt_str_field(x.get("year")),
                    rank: x.get("rank").and_then(|v| v.as_i64()).map(|n| n as i32),
                    play_count: opt_str_field(x.get("playCount").or_else(|| x.get("hotText"))),
                    episode_count: x
                        .get("episodeCount")
                        .or_else(|| x.get("totalEps"))
                        .and_then(|v| v.as_i64())
                        .map(|n| n as i32),
                    is_new: x.get("isNew").and_then(|v| v.as_bool()).unwrap_or(false),
                    orientation: opt_str_field(x.get("orientation")),
                    tags: str_vec(x.get("tags")),
                    actors: str_vec(x.get("actors")),
                    badges: str_vec(x.get("badges")),
                    kind: Some(plugin.manifest.kind.clone()),
                });
            }
        }
        out
    }

    // ==================== Plugin Install / Subscription ====================

    pub(super) fn install_plugin_archive_text(
        &self,
        text: &str,
        origin_url: Option<String>,
    ) -> Result<Value, (String, String)> {
        let archive: PluginArchive = serde_json::from_str(text)
            .map_err(|e| ("E_PARSE".into(), format!("无效的 .idjplugin JSON：{}", e)))?;
        let errs = validate_manifest(&archive.manifest, &archive.files);
        if !errs.is_empty() {
            return Err(("E_MANIFEST".into(), errs.join("；")));
        }
        let id = archive.manifest.id.clone();
        let mut s = self.store.write();
        let prev = s.state.plugins.iter().find(|p| p.id == id).cloned();
        let prev_enabled = prev.as_ref().map(|p| p.enabled).unwrap_or(true);
        let prev_settings = prev.as_ref().map(|p| p.settings.clone()).unwrap_or_default();
        let prev_extra_domains = prev.as_ref().map(|p| p.extra_domains.clone()).unwrap_or_default();
        let prev_origin = prev.as_ref().and_then(|p| p.origin_url.clone());
        s.write_plugin_files(&id, text, &archive.files)
            .map_err(|e| ("E_IO".into(), e))?;
        let installed = InstalledPlugin {
            id: id.clone(),
            manifest: archive.manifest,
            enabled: prev_enabled,
            origin_url: origin_url.or(prev_origin),
            settings: prev_settings,
            extra_domains: prev_extra_domains,
            cached_categories: Vec::new(),
            installed_at_ms: chrono::Utc::now().timestamp_millis(),
            last_latency_ms: None,
            last_error: None,
        };
        s.state.plugins.retain(|p| p.id != id);
        s.state.plugins.push(installed.clone());
        s.save().map_err(|e| ("E_INTERNAL".into(), e))?;
        self.push_log(
            &id,
            "OK",
            &format!(
                "安装插件 {} v{}",
                installed.manifest.name, installed.manifest.version
            ),
        );
        Ok(json!({ "installed": [installed] }))
    }

    async fn fetch_plugin_url_text(&self, url_str: &str) -> Result<(Url, String), (String, String)> {
        let parsed =
            Url::parse(url_str).map_err(|_| ("E_PARSE".into(), "请输入有效的 HTTP/HTTPS 链接".into()))?;
        let allow_insecure = self.store.read().state.settings.allow_insecure_plugin_urls;
        if !allow_insecure && is_blocked_private_host(parsed.host_str().unwrap_or("")) {
            return Err(("E_PERMISSION".into(), "禁止从本机或内网地址导入插件".into()));
        }
        let client = build_plugin_http_client()?;
        let resp = client
            .get(parsed.clone())
            .send()
            .await
            .map_err(|e| ("E_NETWORK".into(), e.to_string()))?;
        if !resp.status().is_success() {
            return Err((
                "E_NETWORK".into(),
                format!("远端返回 HTTP {}", resp.status().as_u16()),
            ));
        }
        let text = resp
            .text()
            .await
            .map_err(|e| ("E_NETWORK".into(), e.to_string()))?;
        Ok((parsed, text))
    }

    pub(super) async fn install_single_plugin_url(&self, url_str: &str) -> Result<Value, (String, String)> {
        let (parsed, text) = self.fetch_plugin_url_text(url_str).await?;
        let val: Value = serde_json::from_str(&text)
            .map_err(|e| ("E_PARSE".into(), format!("远端内容不是有效 JSON：{}", e)))?;
        if val.get("manifest").is_some() && val.get("files").is_some() {
            return self.install_plugin_archive_text(&text, Some(url_str.to_string()));
        }
        if val.get("schema").is_some() && val.get("entry").is_some() {
            let manifest: PluginManifest =
                serde_json::from_value(val).map_err(|e| ("E_MANIFEST".into(), e.to_string()))?;
            let entry_url = parsed
                .join(&manifest.entry)
                .map_err(|e| ("E_PARSE".into(), e.to_string()))?;
            let (_, script) = self.fetch_plugin_url_text(entry_url.as_str()).await?;
            let mut files = HashMap::new();
            files.insert(manifest.entry.clone(), script);
            let archive = PluginArchive { manifest, files };
            let arch_text =
                serde_json::to_string(&archive).map_err(|e| ("E_INTERNAL".into(), e.to_string()))?;
            return self.install_plugin_archive_text(&arch_text, Some(url_str.to_string()));
        }
        Err(("E_PARSE".into(), "无法识别的插件包或 manifest 格式".into()))
    }

    pub(super) async fn install_from_url(&self, url_str: &str) -> Result<Value, (String, String)> {
        let (parsed, text) = self.fetch_plugin_url_text(url_str).await?;
        let val: Value = serde_json::from_str(&text)
            .map_err(|e| ("E_PARSE".into(), format!("远端内容不是有效 JSON：{}", e)))?;

        // Case 1: Single `.idjplugin` archive
        if val.get("manifest").is_some() && val.get("files").is_some() {
            return self.install_plugin_archive_text(&text, Some(url_str.to_string()));
        }
        // Case 2: Single `manifest.json`
        if val.get("schema").is_some() && val.get("entry").is_some() {
            let manifest: PluginManifest =
                serde_json::from_value(val).map_err(|e| ("E_MANIFEST".into(), e.to_string()))?;
            let entry_url = parsed
                .join(&manifest.entry)
                .map_err(|e| ("E_PARSE".into(), e.to_string()))?;
            let (_, script) = self.fetch_plugin_url_text(entry_url.as_str()).await?;
            let mut files = HashMap::new();
            files.insert(manifest.entry.clone(), script);
            let archive = PluginArchive { manifest, files };
            let arch_text =
                serde_json::to_string(&archive).map_err(|e| ("E_INTERNAL".into(), e.to_string()))?;
            return self.install_plugin_archive_text(&arch_text, Some(url_str.to_string()));
        }
        // Case 3: Subscription JSON `{ name, plugins: [...], cms: [...] }`
        if val.get("plugins").and_then(|v| v.as_array()).is_some()
            || val.get("cms").and_then(|v| v.as_array()).is_some()
        {
            let sub_name = val
                .get("name")
                .and_then(|v| v.as_str())
                .filter(|s| !s.trim().is_empty())
                .unwrap_or("插件订阅")
                .trim()
                .to_string();
            let entries = parse_subscription_entries(&val, &parsed);
            let entry_urls: Vec<String> = entries.iter().map(|e| e.url.clone()).collect();
            let results: Vec<Result<Value, (String, String)>> = stream::iter(entry_urls)
                .map(|u| async move { self.install_single_plugin_url(&u).await })
                .buffer_unordered(SUBSCRIPTION_CONCURRENCY)
                .collect()
                .await;
            let mut installed_list = Vec::new();
            for res in results {
                if let Ok(v) = res {
                    if let Some(arr) = v.get("installed").and_then(|x| x.as_array()) {
                        installed_list.extend(arr.clone());
                    }
                }
            }
            let mut cms_added = 0usize;
            if let Some(cms_arr) = val.get("cms").and_then(|v| v.as_array()) {
                let mut s = self.store.write();
                let allow_insecure = s.state.settings.allow_insecure_plugin_urls;
                for c in cms_arr {
                    let api = normalize_maccms_api(&str_field(c.get("api")));
                    let Ok(u) = Url::parse(&api) else { continue };
                    if !allow_insecure && is_blocked_private_host(u.host_str().unwrap_or("")) {
                        continue;
                    }
                    let raw_key = str_field(c.get("key"));
                    let key = if raw_key.is_empty() {
                        cms_site_key(&api)
                    } else {
                        raw_key
                    };
                    if s.state
                        .maccms_sites
                        .iter()
                        .any(|x| x.key == key || normalize_maccms_api(&x.api) == api)
                    {
                        continue;
                    }
                    let name = str_field(c.get("name"));
                    s.state.maccms_sites.push(MacCmsSite {
                        key,
                        name: if name.is_empty() {
                            u.host_str().unwrap_or("采集站").to_string()
                        } else {
                            name
                        },
                        api,
                        adult: c.get("adult").and_then(|v| v.as_bool()).unwrap_or(false),
                        enabled: true,
                        origin: Some(sub_name.clone()),
                    });
                    cms_added += 1;
                }
                let _ = s.save();
            }
            let sub = PluginSubscription {
                url: url_str.to_string(),
                name: sub_name,
                updated_at_ms: chrono::Utc::now().timestamp_millis(),
                plugin_count: entries.len(),
                entries,
                last_error: None,
                cms_count: cms_added,
            };
            {
                let mut s = self.store.write();
                s.state.subscriptions.retain(|x| x.url != url_str);
                s.state.subscriptions.push(sub.clone());
                let _ = s.save();
            }
            return Ok(json!({ "installed": installed_list, "subscription": sub }));
        }
        Err(("E_PARSE".into(), "无法识别的插件或订阅格式".into()))
    }

    async fn refresh_one_subscription(
        &self,
        url_str: &str,
        install_all: bool,
    ) -> (usize, usize, Option<String>) {
        let now_ms = chrono::Utc::now().timestamp_millis();
        let fetched = match self.fetch_plugin_url_text(url_str).await {
            Ok(ok) => ok,
            Err((_, msg)) => {
                let mut s = self.store.write();
                if let Some(sub) = s.state.subscriptions.iter_mut().find(|x| x.url == url_str) {
                    sub.last_error = Some(msg.clone());
                    sub.updated_at_ms = now_ms;
                    let _ = s.save();
                }
                return (0, 1, Some(msg));
            }
        };
        let (parsed, text) = fetched;
        let val: Value = match serde_json::from_str(&text) {
            Ok(v) => v,
            Err(e) => {
                let msg = format!("订阅 JSON 解析失败：{}", e);
                let mut s = self.store.write();
                if let Some(sub) = s.state.subscriptions.iter_mut().find(|x| x.url == url_str) {
                    sub.last_error = Some(msg.clone());
                    sub.updated_at_ms = now_ms;
                    let _ = s.save();
                }
                return (0, 1, Some(msg));
            }
        };
        if val.get("plugins").and_then(|v| v.as_array()).is_none() {
            let msg = "订阅文件缺少 plugins 列表".to_string();
            let mut s = self.store.write();
            if let Some(sub) = s.state.subscriptions.iter_mut().find(|x| x.url == url_str) {
                sub.last_error = Some(msg.clone());
                sub.updated_at_ms = now_ms;
                let _ = s.save();
            }
            return (0, 1, Some(msg));
        }

        let sub_name = val
            .get("name")
            .and_then(|v| v.as_str())
            .filter(|s| !s.trim().is_empty())
            .map(|s| s.trim().to_string());
        let entries = parse_subscription_entries(&val, &parsed);
        let installed_versions: HashMap<String, String> = {
            let mut s = self.store.write();
            if let Some(sub) = s.state.subscriptions.iter_mut().find(|x| x.url == url_str) {
                if let Some(n) = sub_name {
                    sub.name = n;
                }
                sub.entries = entries.clone();
                sub.plugin_count = entries.len();
                sub.updated_at_ms = now_ms;
                sub.last_error = None;
            } else {
                s.state.subscriptions.push(PluginSubscription {
                    url: url_str.to_string(),
                    name: sub_name.unwrap_or_else(|| "插件订阅".to_string()),
                    updated_at_ms: now_ms,
                    plugin_count: entries.len(),
                    entries: entries.clone(),
                    last_error: None,
                    cms_count: 0,
                });
            }
            let _ = s.save();
            s.state
                .plugins
                .iter()
                .map(|p| (p.id.clone(), p.manifest.version.clone()))
                .collect()
        };

        let to_install: Vec<String> = entries
            .iter()
            .filter(|e| !e.url.is_empty())
            .filter(|e| {
                if install_all {
                    match installed_versions.get(&e.id) {
                        None => true,
                        Some(cur_ver) => {
                            e.version.is_empty() || compare_versions(&e.version, cur_ver) == Ordering::Greater
                        }
                    }
                } else if let Some(cur_ver) = installed_versions.get(&e.id) {
                    !e.version.is_empty() && compare_versions(&e.version, cur_ver) == Ordering::Greater
                } else {
                    false
                }
            })
            .map(|e| e.url.clone())
            .collect();

        if to_install.is_empty() {
            return (0, 0, None);
        }

        let results: Vec<Result<Value, (String, String)>> = stream::iter(to_install)
            .map(|u| async move { self.install_single_plugin_url(&u).await })
            .buffer_unordered(SUBSCRIPTION_CONCURRENCY)
            .collect()
            .await;

        let mut updated = 0usize;
        let mut failed = 0usize;
        for r in results {
            match r {
                Ok(_) => updated += 1,
                Err(_) => failed += 1,
            }
        }
        (updated, failed, None)
    }

    pub(super) async fn refresh_subscriptions_concurrent(
        &self,
        single_url: Option<&str>,
        install_all: bool,
    ) -> Result<Value, (String, String)> {
        let urls: Vec<String> = if let Some(u) = single_url.filter(|s| !s.trim().is_empty()) {
            vec![u.trim().to_string()]
        } else {
            self.store
                .read()
                .state
                .subscriptions
                .iter()
                .map(|x| x.url.clone())
                .collect()
        };

        let outcomes: Vec<(usize, usize, Option<String>)> = stream::iter(urls)
            .map(|u| async move { self.refresh_one_subscription(&u, install_all).await })
            .buffer_unordered(SUBSCRIPTION_CONCURRENCY)
            .collect()
            .await;

        let mut total_refreshed = 0usize;
        let mut total_failed = 0usize;
        let mut first_error: Option<String> = None;
        for (ok, fail, err) in outcomes {
            total_refreshed += ok;
            total_failed += fail;
            if first_error.is_none() {
                first_error = err;
            }
        }
        let now_ms = chrono::Utc::now().timestamp_millis();
        let subs_snapshot = {
            let mut s = self.store.write();
            if single_url.is_none() {
                s.state.settings.last_auto_refresh_subs_ms = now_ms;
                let _ = s.save();
            }
            s.state.subscriptions.clone()
        };
        Ok(json!({
            "refreshed": total_refreshed,
            "failed": total_failed,
            "error": first_error,
            "lastAutoRefreshSubsMs": now_ms,
            "subscriptions": subs_snapshot,
        }))
    }

    pub(super) async fn check_plugin_updates(&self) -> Result<Value, (String, String)> {
        let (plugins, sub_entries_by_id): (Vec<InstalledPlugin>, HashMap<String, PluginSubscriptionEntry>) = {
            let s = self.store.read();
            let mut best: HashMap<String, PluginSubscriptionEntry> = HashMap::new();
            for sub in &s.state.subscriptions {
                for entry in &sub.entries {
                    if entry.id.is_empty() || entry.url.is_empty() || entry.version.is_empty() {
                        continue;
                    }
                    let replace = match best.get(&entry.id) {
                        None => true,
                        Some(prev) => compare_versions(&entry.version, &prev.version) == Ordering::Greater,
                    };
                    if replace {
                        best.insert(entry.id.clone(), entry.clone());
                    }
                }
            }
            (s.state.plugins.clone(), best)
        };

        let results: Vec<Option<Value>> = stream::iter(plugins)
            .map(|pl| {
                let sub_entry = sub_entries_by_id.get(&pl.id).cloned();
                async move {
                    let mut best_ver = pl.manifest.version.clone();
                    let mut best_url = String::new();
                    let mut best_changelog = String::new();

                    if let Some(entry) = sub_entry {
                        if compare_versions(&entry.version, &best_ver) == Ordering::Greater {
                            best_ver = entry.version;
                            best_url = entry.url;
                            best_changelog = entry.description;
                        }
                    }

                    if let Some(update_url) = pl
                        .manifest
                        .update
                        .as_ref()
                        .and_then(|u| u.url.as_deref())
                        .map(str::trim)
                        .filter(|u| !u.is_empty())
                    {
                        if let Ok((parsed, text)) = self.fetch_plugin_url_text(update_url).await {
                            if let Ok(val) = serde_json::from_str::<Value>(&text) {
                                let candidate = extract_update_candidate(&pl.id, &val, &parsed, update_url);
                                if let Some((ver, dl_url, notes)) = candidate {
                                    if compare_versions(&ver, &best_ver) == Ordering::Greater
                                        && !dl_url.is_empty()
                                    {
                                        best_ver = ver;
                                        best_url = dl_url;
                                        best_changelog = notes;
                                    }
                                }
                            }
                        }
                    }

                    if compare_versions(&best_ver, &pl.manifest.version) == Ordering::Greater
                        && !best_url.is_empty()
                    {
                        Some(json!({
                            "id": pl.id,
                            "name": pl.manifest.name,
                            "currentVersion": pl.manifest.version,
                            "latestVersion": best_ver,
                            "downloadUrl": best_url,
                            "changelog": best_changelog,
                        }))
                    } else {
                        None
                    }
                }
            })
            .buffer_unordered(SUBSCRIPTION_CONCURRENCY)
            .collect()
            .await;

        let updates: Vec<Value> = results.into_iter().flatten().collect();
        Ok(json!(updates))
    }

    pub(crate) fn load_plugin_bundle(
        &self,
        pid: &str,
    ) -> Result<(InstalledPlugin, String, PathBuf), (String, String)> {
        let s = self.store.read();
        let pl = s
            .state
            .plugins
            .iter()
            .find(|x| x.id == pid)
            .cloned()
            .ok_or(("E_NOT_FOUND".into(), format!("插件 {} 不存在", pid)))?;
        let script = s.read_plugin_entry(&pl).map_err(|e| ("E_IO".into(), e))?;
        let dir = s.plugin_dir(&pl.id);
        Ok((pl, script, dir))
    }
}

fn extract_update_candidate(
    plugin_id: &str,
    val: &Value,
    base_url: &Url,
    source_url: &str,
) -> Option<(String, String, String)> {
    // 1. Archive `.idjplugin` (`{ manifest: { version }, files }`)
    if let Some(manifest) = val.get("manifest").and_then(|v| v.as_object()) {
        let ver = manifest
            .get("version")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .trim()
            .to_string();
        if !ver.is_empty() {
            let notes = manifest
                .get("changelog")
                .or_else(|| manifest.get("description"))
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .trim()
                .to_string();
            return Some((ver, source_url.to_string(), notes));
        }
    }
    // 2. Manifest or update descriptor (`{ version, url/downloadUrl/manifest, changelog }`)
    if let Some(ver) = val
        .get("version")
        .and_then(|v| v.as_str())
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        let dl_raw = val
            .get("downloadUrl")
            .or_else(|| val.get("url"))
            .or_else(|| val.get("manifest"))
            .and_then(|v| v.as_str())
            .map(str::trim)
            .filter(|s| !s.is_empty());
        let dl_url = match dl_raw {
            Some(raw) => base_url
                .join(raw)
                .map(|u| u.to_string())
                .unwrap_or_else(|_| raw.to_string()),
            None => source_url.to_string(),
        };
        let notes = val
            .get("changelog")
            .or_else(|| val.get("releaseNotes"))
            .or_else(|| val.get("notes"))
            .or_else(|| val.get("description"))
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .trim()
            .to_string();
        return Some((ver.to_string(), dl_url, notes));
    }
    // 3. Subscription JSON containing `plugins` array
    if val.get("plugins").and_then(|v| v.as_array()).is_some() {
        let entries = parse_subscription_entries(val, base_url);
        if let Some(hit) = entries
            .into_iter()
            .find(|e| e.id == plugin_id && !e.version.is_empty())
        {
            return Some((hit.version, hit.url, hit.description));
        }
    }
    None
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn compares_semver_versions_accurately() {
        assert_eq!(compare_versions("1.2.0", "1.1.9"), Ordering::Greater);
        assert_eq!(compare_versions("v2.0", "1.9.9"), Ordering::Greater);
        assert_eq!(compare_versions("1.0.10", "1.0.2"), Ordering::Greater);
        assert_eq!(compare_versions("1.2", "1.2.0"), Ordering::Equal);
        assert_eq!(compare_versions("1.0.0", "1.0.1"), Ordering::Less);
    }

    #[test]
    fn parses_subscription_entries_with_relative_urls() {
        let base = Url::parse("https://plugins.example.com/feed/subscription.json").unwrap();
        let val = json!({
            "name": "测试订阅",
            "plugins": [
                {
                    "id": "com.demo.a",
                    "name": "短剧A",
                    "version": "1.3.0",
                    "type": "shortdrama",
                    "description": "热门短剧",
                    "manifest": "a/manifest.json",
                    "author": { "name": "Alice" }
                },
                {
                    "id": "com.demo.b",
                    "name": "长剧B",
                    "version": "2.0.1",
                    "type": "video",
                    "url": "https://cdn.example.com/b.idjplugin",
                    "author": "Bob"
                }
            ]
        });
        let entries = parse_subscription_entries(&val, &base);
        assert_eq!(entries.len(), 2);
        assert_eq!(entries[0].url, "https://plugins.example.com/feed/a/manifest.json");
        assert_eq!(entries[0].author, "Alice");
        assert_eq!(entries[0].plugin_type, "shortdrama");
        assert_eq!(entries[1].url, "https://cdn.example.com/b.idjplugin");
        assert_eq!(entries[1].author, "Bob");
    }
}
