use crate::models::{
    CategoryDef, EpisodeItem, HomeResult, MacCmsSite, MediaDetail, MediaItem, PageResult, PlayLine,
    PluginType, TvChannel,
};
use crate::security::is_blocked_private_host;
use futures_util::future::join_all;
use md5::{Digest as _, Md5};
use once_cell::sync::Lazy;
use parking_lot::RwLock;
use regex::Regex;
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use url::Url;

const MACCMS_UA: &str = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
const MACCMS_SHARE_UA: &str = "Mozilla/5.0 (iPhone; CPU iPhone OS 17_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.0 Mobile/15E148 Safari/604.1";

static RE_M3U8_ABS: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r#"(?i)https?://[^\s"'<>\\]+?\.m3u8[^\s"'<>\\]*"#).expect("valid m3u8 abs regex")
});
static RE_M3U8_QUOTED: Lazy<Regex> = Lazy::new(|| {
    Regex::new(r#"(?i)["']([^"']*?\.m3u8[^"']*?)["']"#).expect("valid m3u8 quoted regex")
});
/// File extension of a direct media URL (query/fragment ignored), or empty when it looks like an HTML page.
fn direct_media_ext(url: &str) -> &'static str {
    let path = url.split('#').next().unwrap_or(url);
    let path = path.split('?').next().unwrap_or(path).to_ascii_lowercase();
    for ext in [".m3u8", ".mp4", ".flv", ".mkv", ".webm", ".mov", ".ts"] {
        if path.ends_with(ext) {
            return ext;
        }
    }
    ""
}

/// `true` when the URL points straight at a media file instead of a share/play web page.
pub fn is_direct_media_url(url: &str) -> bool {
    !direct_media_ext(url).is_empty()
}

/// Extracts the first playable `.m3u8` URL from a share/play page HTML
/// (ffzy `const url = "/2026…/index.m3u8?sign=…"`, jsyun `const vid = 'https://…/index.m3u8'`, …).
pub fn extract_m3u8_from_html(html: &str, page_url: &str) -> Option<String> {
    let text = html.replace("\\/", "/");
    if let Some(m) = RE_M3U8_ABS.find(&text) {
        return Some(m.as_str().trim_end_matches(&['\\', '"', '\''][..]).to_string());
    }
    let base = Url::parse(page_url).ok()?;
    for cap in RE_M3U8_QUOTED.captures_iter(&text) {
        let raw = cap.get(1)?.as_str().trim();
        if raw.is_empty() || raw.starts_with("data:") {
            continue;
        }
        let candidate = if raw.starts_with("//") {
            format!("https:{raw}")
        } else {
            raw.to_string()
        };
        if let Ok(joined) = base.join(&candidate) {
            if matches!(joined.scheme(), "http" | "https") {
                return Some(joined.to_string());
            }
        }
    }
    None
}

/// Resolves a MacCMS episode URL: direct media URLs pass through untouched, share/play web pages
/// are fetched once and mined for the embedded `.m3u8` (falls back to the original URL on failure).
pub async fn resolve_maccms_episode_url(url: &str) -> String {
    let trimmed = url.trim();
    if trimmed.is_empty() || is_direct_media_url(trimmed) {
        return trimmed.to_string();
    }
    let Ok(client) = maccms_client() else {
        return trimmed.to_string();
    };
    let referer = Url::parse(trimmed)
        .ok()
        .and_then(|u| {
            let host = u.host_str()?.to_string();
            Some(format!("{}://{}/", u.scheme(), host))
        })
        .unwrap_or_default();
    let mut req = client
        .get(trimmed)
        .header(reqwest::header::USER_AGENT, MACCMS_SHARE_UA);
    if !referer.is_empty() {
        req = req.header(reqwest::header::REFERER, referer);
    }
    let Ok(resp) = req.send().await else {
        return trimmed.to_string();
    };
    if !resp.status().is_success() {
        return trimmed.to_string();
    }
    let Ok(body) = resp.text().await else {
        return trimmed.to_string();
    };
    if body.len() > (2 << 20) {
        return trimmed.to_string();
    }
    extract_m3u8_from_html(&body, trimmed).unwrap_or_else(|| trimmed.to_string())
}

/// Cached parent `type_id` -> child `type_id`s per normalized MacCMS API URL.
/// Many MacCMS v10 sites return empty `list` when querying a parent category (e.g. `电影` id=1, `type_pid=0`),
/// because videos are attached only to leaf child categories (`动作片`, `喜剧片`, etc.).
static MACCMS_CHILDREN: Lazy<RwLock<HashMap<String, HashMap<String, Vec<String>>>>> =
    Lazy::new(|| RwLock::new(HashMap::new()));

/// Strips transient MacCMS query parameters (`ac`, `t`, `pg`, `wd`, `ids`, `h`) and fragment from a site API URL,
/// and upgrades public `http://` URLs to `https://` matching iOS `CMSStore.normalize` and Android `MacCMS.normalize`.
pub fn normalize_maccms_api(raw: &str) -> String {
    let trimmed = raw.trim();
    let Ok(mut u) = Url::parse(trimmed) else {
        return trimmed.to_string();
    };
    if u.scheme() == "http" && !u.host_str().is_some_and(is_blocked_private_host) {
        let _ = u.set_scheme("https");
    }
    let kept: Vec<(String, String)> = u
        .query_pairs()
        .filter(|(k, _)| !matches!(k.as_ref(), "ac" | "t" | "pg" | "wd" | "ids" | "h"))
        .map(|(k, v)| (k.into_owned(), v.into_owned()))
        .collect();
    u.set_fragment(None);
    if kept.is_empty() {
        u.set_query(None);
    } else {
        let mut ser = u.query_pairs_mut();
        ser.clear();
        for (k, v) in kept {
            ser.append_pair(&k, &v);
        }
    }
    u.to_string()
}

/// Deterministic 10-char lowercase hex MD5 key for a normalized MacCMS API URL,
/// matching iOS `CMSSite.key(for:)` and Android `CMSSite.key(api)`.
pub fn cms_site_key(api: &str) -> String {
    let norm = normalize_maccms_api(api);
    let digest = Md5::digest(norm.as_bytes());
    hex::encode(digest)[..10].to_string()
}

/// Legacy desktop random UUID CMS key (`cms_<32 hex chars>`).
pub fn is_legacy_random_cms_key(key: &str) -> bool {
    key.strip_prefix("cms_")
        .is_some_and(|rest| rest.len() == 32 && rest.bytes().all(|b| b.is_ascii_hexdigit()))
}

fn maccms_client() -> Result<reqwest::Client, String> {
    crate::net_proxy::apply_proxy_policy(
        reqwest::Client::builder()
            .timeout(std::time::Duration::from_secs(15))
            .user_agent(MACCMS_UA),
    )
    .build()
    .map_err(|e| e.to_string())
}

fn val_to_string(v: Option<&Value>) -> String {
    match v {
        Some(Value::String(s)) => s.trim().to_string(),
        Some(Value::Number(n)) => n.to_string(),
        _ => String::new(),
    }
}

fn parse_pagecount(resp: &Value) -> i32 {
    match resp.get("pagecount") {
        Some(Value::Number(n)) => n.as_i64().unwrap_or(1) as i32,
        Some(Value::String(s)) => s.trim().parse::<i32>().unwrap_or(1),
        _ => 1,
    }
}

fn strip_cdata(raw: &str) -> String {
    let t = raw.trim();
    if let Some(rest) = t.strip_prefix("<![CDATA[") {
        if let Some(inner) = rest.strip_suffix("]]>") {
            return inner.trim().to_string();
        }
    }
    t.replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
}

/// Minimal MacCMS v10 XML (`?at=xml` or default XML endpoints) decoder into JSON-compatible structure.
fn parse_maccms_xml(text: &str) -> Option<Value> {
    if !text.contains("<rss") && !text.contains("<list") && !text.contains("<class") {
        return None;
    }
    let re_ty = Regex::new(r#"(?s)<ty\b([^>]*)>(.*?)</ty>"#).ok()?;
    let re_id = Regex::new(r#"\bid\s*=\s*["']([^"']+)["']"#).ok()?;
    let re_pid = Regex::new(r#"\bpid\s*=\s*["']([^"']+)["']"#).ok()?;
    let re_list_attrs = Regex::new(r#"(?s)<list\b([^>]*)>"#).ok()?;
    let re_pagecount = Regex::new(r#"\bpagecount\s*=\s*["'](\d+)["']"#).ok()?;
    let re_video = Regex::new(r#"(?s)<video>(.*?)</video>"#).ok()?;
    let re_dd = Regex::new(r#"(?s)<dd\b([^>]*)>(.*?)</dd>"#).ok()?;
    let re_flag = Regex::new(r#"\bflag\s*=\s*["']([^"']+)["']"#).ok()?;

    let mut classes = Vec::new();
    for cap in re_ty.captures_iter(text) {
        let attrs = cap.get(1).map(|m| m.as_str()).unwrap_or("");
        let name = strip_cdata(cap.get(2).map(|m| m.as_str()).unwrap_or(""));
        let id = re_id
            .captures(attrs)
            .and_then(|c| c.get(1))
            .map(|m| m.as_str().trim().to_string())
            .unwrap_or_default();
        let pid = re_pid
            .captures(attrs)
            .and_then(|c| c.get(1))
            .map(|m| m.as_str().trim().to_string())
            .unwrap_or_default();
        if !id.is_empty() && !name.is_empty() {
            classes.push(json!({ "type_id": id, "type_pid": pid, "type_name": name }));
        }
    }

    let pagecount = re_list_attrs
        .captures(text)
        .and_then(|c| c.get(1))
        .and_then(|attrs| re_pagecount.captures(attrs.as_str()))
        .and_then(|c| c.get(1))
        .and_then(|m| m.as_str().parse::<i64>().ok())
        .unwrap_or(1);

    let xml_tag = |block: &str, tag: &str| -> String {
        let pat = format!(r"(?s)<{0}\b[^>]*>(.*?)</{0}>", tag);
        Regex::new(&pat)
            .ok()
            .and_then(|r| r.captures(block))
            .and_then(|c| c.get(1))
            .map(|m| strip_cdata(m.as_str()))
            .unwrap_or_default()
    };

    let mut list = Vec::new();
    for cap in re_video.captures_iter(text) {
        let block = cap.get(1).map(|m| m.as_str()).unwrap_or("");
        let id = xml_tag(block, "id");
        let name = xml_tag(block, "name");
        if id.is_empty() || name.is_empty() {
            continue;
        }
        let mut flags = Vec::new();
        let mut urls = Vec::new();
        for dcap in re_dd.captures_iter(block) {
            let dattrs = dcap.get(1).map(|m| m.as_str()).unwrap_or("");
            let flag = re_flag
                .captures(dattrs)
                .and_then(|c| c.get(1))
                .map(|m| m.as_str().trim().to_string())
                .unwrap_or_else(|| "默认线路".to_string());
            let body = strip_cdata(dcap.get(2).map(|m| m.as_str()).unwrap_or(""));
            if !body.is_empty() {
                flags.push(flag);
                urls.push(body);
            }
        }
        list.push(json!({
            "vod_id": id,
            "vod_name": name,
            "vod_pic": xml_tag(block, "pic"),
            "vod_remarks": xml_tag(block, "note"),
            "vod_year": xml_tag(block, "year"),
            "vod_actor": xml_tag(block, "actor"),
            "vod_director": xml_tag(block, "director"),
            "vod_content": xml_tag(block, "des"),
            "type_name": xml_tag(block, "type"),
            "vod_class": xml_tag(block, "type"),
            "vod_play_from": flags.join("$$$"),
            "vod_play_url": urls.join("$$$"),
        }));
    }

    if classes.is_empty() && list.is_empty() {
        return None;
    }
    Some(json!({
        "code": 1,
        "pagecount": pagecount,
        "class": classes,
        "list": list,
    }))
}

async fn maccms_fetch(client: &reqwest::Client, api: &str, params: &[(&str, &str)]) -> Result<Value, String> {
    let clean_api = normalize_maccms_api(api);
    let resp = client
        .get(&clean_api)
        .query(params)
        .send()
        .await
        .map_err(|e| e.to_string())?;
    if !resp.status().is_success() {
        return Err(format!("采集站 HTTP {}", resp.status().as_u16()));
    }
    let body = resp.text().await.map_err(|e| e.to_string())?;
    let cleaned = body.trim_start_matches('\u{FEFF}').trim();
    if cleaned.starts_with('<') {
        if let Some(v) = parse_maccms_xml(cleaned) {
            return Ok(v);
        }
    }
    match serde_json::from_str::<Value>(cleaned) {
        Ok(v) => Ok(v),
        Err(json_err) => parse_maccms_xml(cleaned).ok_or_else(|| json_err.to_string()),
    }
}

fn parse_maccms_classes(resp: &Value) -> (Vec<CategoryDef>, HashMap<String, Vec<String>>) {
    let mut categories = Vec::new();
    let mut seen_ids = HashSet::new();
    let mut children_map: HashMap<String, Vec<String>> = HashMap::new();
    if let Some(cls) = resp.get("class").and_then(|v| v.as_array()) {
        for c in cls {
            let id = val_to_string(c.get("type_id"));
            let pid = val_to_string(c.get("type_pid"));
            let name = c
                .get("type_name")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .trim()
                .to_string();
            if id.is_empty() || name.is_empty() {
                continue;
            }
            if !pid.is_empty() && pid != "0" && pid != id {
                let entry = children_map.entry(pid).or_default();
                if !entry.contains(&id) {
                    entry.push(id.clone());
                }
            }
            if seen_ids.insert(id.clone()) {
                categories.push(CategoryDef {
                    id,
                    name,
                    is_rank: false,
                    group: None,
                    is_home: false,
                });
            }
        }
    }
    (categories, children_map)
}

/// Parses standard M3U / M3U8 IPTV live playlists into grouped channels.
pub fn parse_m3u(text: &str) -> Vec<TvChannel> {
    let re_group = Regex::new(r#"group-title="([^"]*)""#).unwrap();
    let re_logo = Regex::new(r#"tvg-logo="([^"]*)""#).unwrap();
    let re_id = Regex::new(r#"tvg-id="([^"]*)""#).unwrap();

    let mut channels = Vec::new();
    let mut pending_meta: Option<(String, String, Option<String>, Option<String>)> = None;

    for raw in text.lines() {
        let line = raw.trim();
        if line.is_empty() {
            continue;
        }
        if line.starts_with("#EXTINF:") {
            let group = re_group
                .captures(line)
                .and_then(|c| c.get(1))
                .map(|m| m.as_str().trim().to_string())
                .filter(|s| !s.is_empty())
                .unwrap_or_else(|| "默认频道".to_string());
            let logo = re_logo
                .captures(line)
                .and_then(|c| c.get(1))
                .map(|m| m.as_str().trim().to_string())
                .filter(|s| !s.is_empty());
            let epg_id = re_id
                .captures(line)
                .and_then(|c| c.get(1))
                .map(|m| m.as_str().trim().to_string())
                .filter(|s| !s.is_empty());
            let name = line.rsplit(',').next().unwrap_or("未命名频道").trim().to_string();
            pending_meta = Some((group, name, logo, epg_id));
        } else if !line.starts_with('#')
            && (line.starts_with("http://") || line.starts_with("https://") || line.starts_with("rtmp://"))
        {
            let (group, name, logo, epg_id) = pending_meta.take().unwrap_or_else(|| {
                (
                    "默认频道".to_string(),
                    format!("频道 {}", channels.len() + 1),
                    None,
                    None,
                )
            });
            channels.push(TvChannel {
                id: format!("ch_{}", channels.len() + 1),
                group,
                name,
                url: line.to_string(),
                logo,
                epg_id,
                latency_ms: None,
            });
        }
    }
    channels
}

fn is_stream_url(u: &str) -> bool {
    let lower = u.to_ascii_lowercase();
    lower.starts_with("http://")
        || lower.starts_with("https://")
        || lower.starts_with("rtmp://")
        || lower.starts_with("rtsp://")
        || lower.starts_with("rtp://")
        || lower.starts_with("udp://")
        || lower.starts_with("mms://")
}

/// Splits `url#url2` (only treating `#` as separator when another scheme follows).
fn split_live_urls(raw: &str) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    for part in raw.split('#') {
        if part.contains("://") || out.is_empty() {
            out.push(part.trim().to_string());
        } else if let Some(last) = out.last_mut() {
            last.push('#');
            last.push_str(part);
        }
    }
    out.into_iter().filter(|u| is_stream_url(u)).collect()
}

fn first_non_empty_str(obj: &Value, keys: &[&str]) -> String {
    for k in keys {
        let s = val_to_string(obj.get(*k));
        if !s.is_empty() {
            return s;
        }
    }
    String::new()
}

fn parse_zhubo_array(arr: &[Value]) -> Vec<TvChannel> {
    let mut channels = Vec::new();
    for item in arr {
        let title = first_non_empty_str(item, &["title", "name"]);
        let raw_addr = first_non_empty_str(item, &["address", "url"]);
        let urls = split_live_urls(&raw_addr);
        if title.is_empty() || urls.is_empty() {
            continue;
        }
        let group = first_non_empty_str(item, &["group", "category"]);
        let group = if group.is_empty() {
            "默认频道".to_string()
        } else {
            group
        };
        let logo = {
            let l = first_non_empty_str(item, &["img", "logo", "xinimg"]);
            if l.is_empty() {
                None
            } else {
                Some(l)
            }
        };
        channels.push(TvChannel {
            id: format!("ch_{}", channels.len() + 1),
            group,
            name: title,
            url: urls[0].clone(),
            logo,
            epg_id: None,
            latency_ms: None,
        });
    }
    channels
}

fn parse_json_live_groups(arr: &[Value]) -> Vec<TvChannel> {
    let mut channels = Vec::new();
    for g in arr {
        let Some(ch_arr) = g
            .get("channels")
            .or_else(|| g.get("channel"))
            .and_then(|v| v.as_array())
        else {
            continue;
        };
        let group = first_non_empty_str(g, &["group", "name"]);
        let group = if group.is_empty() {
            "默认频道".to_string()
        } else {
            group
        };
        for c in ch_arr {
            let name = first_non_empty_str(c, &["name", "title"]);
            if name.is_empty() {
                continue;
            }
            let url = if let Some(u_arr) = c.get("urls").and_then(|v| v.as_array()) {
                u_arr
                    .iter()
                    .filter_map(|v| v.as_str())
                    .map(|s| s.trim().to_string())
                    .find(|s| is_stream_url(s))
            } else {
                let raw = first_non_empty_str(c, &["urls", "url", "address"]);
                split_live_urls(&raw).into_iter().next()
            };
            let Some(url) = url else { continue };
            let logo = {
                let l = first_non_empty_str(c, &["logo", "img"]);
                if l.is_empty() {
                    None
                } else {
                    Some(l)
                }
            };
            let epg_id = {
                let id = first_non_empty_str(c, &["tvgId", "tvgName"]);
                if id.is_empty() {
                    None
                } else {
                    Some(id)
                }
            };
            channels.push(TvChannel {
                id: format!("ch_{}", channels.len() + 1),
                group: group.clone(),
                name,
                url,
                logo,
                epg_id,
                latency_ms: None,
            });
        }
    }
    channels
}

/// Parses M3U/M3U8, TVBox TXT (`分组,#genre#`), Xiuguo `zhubo` JSON, and TVBox JSON channel lists.
pub fn parse_live_channels(text: &str) -> Vec<TvChannel> {
    let t = text.trim_start_matches('\u{FEFF}').trim();
    if t.is_empty() {
        return Vec::new();
    }
    if t.starts_with('{') || t.starts_with('[') {
        if let Ok(val) = serde_json::from_str::<Value>(t) {
            if let Some(arr) = val.get("zhubo").and_then(|v| v.as_array()) {
                let chs = parse_zhubo_array(arr);
                if !chs.is_empty() {
                    return chs;
                }
            }
            let groups_arr = val.as_array().or_else(|| {
                val.get("groups")
                    .or_else(|| val.get("lives"))
                    .or_else(|| val.get("data"))
                    .and_then(|v| v.as_array())
            });
            if let Some(arr) = groups_arr {
                let chs = parse_json_live_groups(arr);
                if !chs.is_empty() {
                    return chs;
                }
            }
        }
        return Vec::new();
    }
    let upper = t.chars().take(16).collect::<String>().to_ascii_uppercase();
    if upper.starts_with("#EXTM3U") || t.contains("#EXTINF:") || t.contains("#extinf:") {
        let chs = parse_m3u(t);
        if !chs.is_empty() {
            return chs;
        }
    }

    // TVBox TXT format: `分组,#genre#` + `频道名,url#url2`
    let mut channels = Vec::new();
    let mut group = "默认频道".to_string();
    for raw in t.lines() {
        let line = raw.trim();
        if line.is_empty() || line.starts_with('#') {
            continue;
        }
        let lower = line.to_ascii_lowercase();
        if lower.starts_with("ua=")
            || lower.starts_with("referer=")
            || lower.starts_with("origin=")
            || lower.starts_with("header=")
            || lower.starts_with("parse=")
            || lower.starts_with("click=")
            || lower.starts_with("format=")
        {
            continue;
        }
        let Some((left, right)) = line.split_once(',') else {
            continue;
        };
        let left = left.trim();
        let right = right.trim();
        if right.to_ascii_lowercase().contains("#genre#") {
            let clean_group = match left.rsplit_once('_') {
                Some((g, _)) if !g.trim().is_empty() => g.trim(),
                _ => left,
            };
            group = if clean_group.is_empty() {
                "默认频道".to_string()
            } else {
                clean_group.to_string()
            };
            continue;
        }
        if left.is_empty() {
            continue;
        }
        let urls = split_live_urls(right);
        if let Some(first_url) = urls.first() {
            let clean_url = first_url.split('$').next().unwrap_or(first_url).trim();
            if is_stream_url(clean_url) {
                channels.push(TvChannel {
                    id: format!("ch_{}", channels.len() + 1),
                    group: group.clone(),
                    name: left.to_string(),
                    url: clean_url.to_string(),
                    logo: None,
                    epg_id: None,
                    latency_ms: None,
                });
            }
        }
    }
    channels
}

fn resolve_http_url(base_url: Option<&str>, raw: &str) -> Option<String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return None;
    }
    let lower = trimmed.to_ascii_lowercase();
    if lower.starts_with("http://") || lower.starts_with("https://") {
        return Some(trimmed.to_string());
    }
    let base = base_url.and_then(|b| Url::parse(b.trim()).ok())?;
    let joined = base.join(trimmed).ok()?;
    if matches!(joined.scheme(), "http" | "https") {
        Some(joined.to_string())
    } else {
        None
    }
}

fn parse_positive_count(v: Option<&Value>) -> i64 {
    match v {
        Some(Value::Number(n)) => n.as_i64().unwrap_or(0).max(0),
        Some(Value::String(s)) => s.trim().parse::<i64>().unwrap_or(0).max(0),
        _ => 0,
    }
}

/// Extracts TVBox multi-repo (`storeHouse` / `urls`) sub-config addresses when no direct `sites` are present.
pub fn extract_tvbox_depot_urls(text: &str, base_url: Option<&str>) -> Vec<(String, String)> {
    let cleaned = text.trim_start_matches('\u{FEFF}').trim();
    let Ok(val) = serde_json::from_str::<Value>(cleaned) else {
        return Vec::new();
    };
    let has_store = val.get("storeHouse").and_then(|v| v.as_array()).is_some();
    if !has_store && val.get("sites").is_some() {
        return Vec::new();
    }
    let mut out = Vec::new();
    let mut seen = HashSet::new();
    if let Some(arr) = val.get("storeHouse").and_then(|v| v.as_array()) {
        for item in arr {
            let raw = first_non_empty_str(item, &["sourceUrl", "url"]);
            if let Some(u) = resolve_http_url(base_url, &raw) {
                if seen.insert(u.clone()) {
                    let name = first_non_empty_str(item, &["sourceName", "name"]);
                    out.push((
                        if name.is_empty() {
                            "多仓线路".to_string()
                        } else {
                            name
                        },
                        u,
                    ));
                }
            }
        }
    }
    if let Some(arr) = val.get("urls").and_then(|v| v.as_array()) {
        for item in arr {
            let (name, raw) = if let Some(s) = item.as_str() {
                (String::new(), s.trim().to_string())
            } else {
                (
                    first_non_empty_str(item, &["name", "title"]),
                    first_non_empty_str(item, &["url", "sourceUrl"]),
                )
            };
            if let Some(u) = resolve_http_url(base_url, &raw) {
                if seen.insert(u.clone()) {
                    out.push((
                        if name.is_empty() {
                            "多仓线路".to_string()
                        } else {
                            name
                        },
                        u,
                    ));
                }
            }
        }
    }
    out
}

/// Extracts safe public HTTPS MacCMS (`type: 1`) sites and IPTV/Xiuguo live URLs from a TVBox JSON config.
pub fn parse_tvbox_json(text: &str) -> Result<(Vec<MacCmsSite>, Vec<(String, String)>), String> {
    parse_tvbox_json_with_base(text, None)
}

/// Variant of `parse_tvbox_json` that also resolves relative live / site URLs against `base_url`
/// and supports Xiuguo multi-repo live configs (`{"pingtai": [{"address": "jsonkawayi.txt", "title": "...", "Number": "89"}]}`).
pub fn parse_tvbox_json_with_base(
    text: &str,
    base_url: Option<&str>,
) -> Result<(Vec<MacCmsSite>, Vec<(String, String)>), String> {
    let cleaned = text.trim_start_matches('\u{FEFF}').trim();
    let val: Value = serde_json::from_str(cleaned).map_err(|e| format!("TVBox JSON 格式无效：{}", e))?;
    let mut sites = Vec::new();
    let mut seen_apis = HashSet::new();

    if let Some(arr) = val.get("sites").and_then(|v| v.as_array()) {
        for s in arr {
            if sites.len() >= 50 {
                break;
            }
            let stype = s.get("type").and_then(|v| v.as_i64()).unwrap_or(-1);
            if stype != 1 {
                continue;
            }
            let raw_api = s.get("api").and_then(|v| v.as_str()).unwrap_or("");
            let resolved_api = resolve_http_url(base_url, raw_api).unwrap_or_else(|| raw_api.to_string());
            let api = normalize_maccms_api(&resolved_api);
            let Ok(u) = Url::parse(&api) else { continue };
            if u.scheme() != "https" || is_blocked_private_host(u.host_str().unwrap_or("")) {
                continue;
            }
            if !seen_apis.insert(api.clone()) {
                continue;
            }
            let name = s
                .get("name")
                .and_then(|v| v.as_str())
                .unwrap_or("TVBox 站点")
                .trim()
                .to_string();
            let key = cms_site_key(&api);
            sites.push(MacCmsSite {
                key,
                name,
                api,
                adult: false,
                enabled: true,
                origin: Some("TVBox".to_string()),
            });
        }
    }

    let mut live_urls = Vec::new();
    let mut seen_lives = HashSet::new();
    if let Some(lives) = val.get("lives").and_then(|v| v.as_array()) {
        for (i, l) in lives.iter().enumerate() {
            if l.get("group").and_then(|v| v.as_str()) == Some("redirect") {
                if let Some(chs) = l.get("channels").and_then(|v| v.as_array()) {
                    for ch in chs {
                        let cname = first_non_empty_str(ch, &["name", "title"]);
                        if let Some(u_arr) = ch.get("urls").and_then(|v| v.as_array()) {
                            for u_val in u_arr {
                                if let Some(raw_u) = u_val.as_str() {
                                    if let Some(resolved) = resolve_http_url(base_url, raw_u) {
                                        if seen_lives.insert(resolved.clone()) {
                                            let label = if cname.is_empty() {
                                                format!("TVBox 直播 {}", i + 1)
                                            } else {
                                                cname.clone()
                                            };
                                            live_urls.push((label, resolved));
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                continue;
            }
            let raw_u = first_non_empty_str(l, &["url", "address"]);
            if let Some(resolved) = resolve_http_url(base_url, &raw_u) {
                if seen_lives.insert(resolved.clone()) {
                    let name = first_non_empty_str(l, &["name", "title"]);
                    live_urls.push((
                        if name.is_empty() {
                            "TVBox 直播源".to_string()
                        } else {
                            name
                        },
                        resolved,
                    ));
                }
            }
        }
    }

    if let Some(pingtai) = val.get("pingtai").and_then(|v| v.as_array()) {
        for (i, item) in pingtai.iter().enumerate() {
            let raw_addr = first_non_empty_str(item, &["address", "url"]);
            let Some(resolved) = resolve_http_url(base_url, &raw_addr) else {
                continue;
            };
            if !seen_lives.insert(resolved.clone()) {
                continue;
            }
            let raw_title = first_non_empty_str(item, &["title", "name"]);
            let title = if raw_title.is_empty() {
                Url::parse(&resolved)
                    .ok()
                    .and_then(|u| u.path_segments()?.next_back().map(|s| s.to_string()))
                    .map(|s| s.split('.').next().unwrap_or(&s).to_string())
                    .filter(|s| !s.is_empty())
                    .unwrap_or_else(|| format!("直播 {}", i + 1))
            } else {
                raw_title
            };
            let count = parse_positive_count(item.get("Number").or_else(|| item.get("number")));
            let display_name = if count > 0 {
                format!("{} ({})", title, count)
            } else {
                title
            };
            live_urls.push((display_name, resolved));
        }
    }

    Ok((sites, live_urls))
}

/// Fetches MacCMS `/api.php/provide/vod/` home categories + items.
pub async fn maccms_home(site: &MacCmsSite) -> Result<HomeResult, String> {
    let client = maccms_client()?;
    let norm_api = normalize_maccms_api(&site.api);
    let cat_resp = maccms_fetch(&client, &norm_api, &[("ac", "list")]).await?;
    let (mut parsed_cats, mut children_map) = parse_maccms_classes(&cat_resp);

    let list_resp = maccms_fetch(&client, &norm_api, &[("ac", "detail"), ("pg", "1")]).await?;
    let mut items = extract_maccms_items(&list_resp, &site.key);
    if items.is_empty() {
        if let Ok(alt) = maccms_fetch(&client, &norm_api, &[("ac", "videolist"), ("pg", "1")]).await {
            items = extract_maccms_items(&alt, &site.key);
        }
    }
    if parsed_cats.is_empty() {
        let (fallback_cats, fallback_children) = parse_maccms_classes(&list_resp);
        parsed_cats = fallback_cats;
        children_map = fallback_children;
    }
    if !children_map.is_empty() {
        MACCMS_CHILDREN.write().insert(norm_api, children_map);
    }

    // Prepend a "最新" (unfiltered latest) tab matching iOS MacCMSProvider so the default home view
    // and the refresh button always reload the latest stream rather than querying a possibly-empty parent `type_id`.
    let mut categories = Vec::with_capacity(parsed_cats.len() + 1);
    categories.push(CategoryDef {
        id: "__latest__".to_string(),
        name: "最新".to_string(),
        is_rank: false,
        group: None,
        is_home: true,
    });
    categories.extend(parsed_cats);

    Ok(HomeResult { categories, items })
}

async fn fetch_maccms_category_single(
    client: &reqwest::Client,
    norm_api: &str,
    site_key: &str,
    type_id: &str,
    page: i32,
) -> Result<(Vec<MediaItem>, i32), String> {
    let pg = page.to_string();
    let is_latest = type_id.is_empty() || type_id == "__latest__";
    let resp = if is_latest {
        maccms_fetch(client, norm_api, &[("ac", "detail"), ("pg", &pg)]).await?
    } else {
        maccms_fetch(client, norm_api, &[("ac", "detail"), ("t", type_id), ("pg", &pg)]).await?
    };
    let mut items = extract_maccms_items(&resp, site_key);
    let mut pagecount = parse_pagecount(&resp);

    // Fallback to `ac=videolist` for MacCMS deployments that only return category feeds under `videolist`.
    if items.is_empty() {
        let alt_res = if is_latest {
            maccms_fetch(client, norm_api, &[("ac", "videolist"), ("pg", &pg)]).await
        } else {
            maccms_fetch(
                client,
                norm_api,
                &[("ac", "videolist"), ("t", type_id), ("pg", &pg)],
            )
            .await
        };
        if let Ok(alt) = alt_res {
            let alt_items = extract_maccms_items(&alt, site_key);
            if !alt_items.is_empty() {
                items = alt_items;
                pagecount = parse_pagecount(&alt);
            }
        }
    }
    Ok((items, pagecount))
}

pub async fn maccms_category(site: &MacCmsSite, type_id: &str, page: i32) -> Result<PageResult, String> {
    let client = maccms_client()?;
    let norm_api = normalize_maccms_api(&site.api);
    let (mut items, mut pagecount) =
        fetch_maccms_category_single(&client, &norm_api, &site.key, type_id, page).await?;

    // If a parent category (e.g. `电影` id=1, `电视剧` id=2) has zero direct items,
    // aggregate its child categories (where `type_pid == type_id`) so clicking top-level categories works.
    if items.is_empty() && !type_id.is_empty() && type_id != "__latest__" {
        let mut children = MACCMS_CHILDREN
            .read()
            .get(&norm_api)
            .and_then(|m| m.get(type_id))
            .cloned();

        if children.is_none() {
            if let Ok(cat_resp) = maccms_fetch(&client, &norm_api, &[("ac", "list")]).await {
                let (_, map) = parse_maccms_classes(&cat_resp);
                children = map.get(type_id).cloned();
                if !map.is_empty() {
                    MACCMS_CHILDREN.write().insert(norm_api.clone(), map);
                }
            }
        }

        if let Some(child_ids) = children.filter(|v| !v.is_empty()) {
            let futs = child_ids.iter().take(4).map(|cid| {
                let c = client.clone();
                let api = norm_api.clone();
                let key = site.key.clone();
                let cid_owned = cid.clone();
                async move { fetch_maccms_category_single(&c, &api, &key, &cid_owned, page).await }
            });
            let results = join_all(futs).await;
            let mut buckets: Vec<Vec<MediaItem>> = Vec::new();
            let mut max_pages = 1;
            for r in results {
                if let Ok((c_items, c_pc)) = r {
                    if c_pc > max_pages {
                        max_pages = c_pc;
                    }
                    if !c_items.is_empty() {
                        buckets.push(c_items);
                    }
                }
            }
            // Round-robin interleave child feeds for balanced variety and deduplicate by `vod_id`.
            let mut seen = HashSet::new();
            let mut merged = Vec::new();
            let max_len = buckets.iter().map(|b| b.len()).max().unwrap_or(0);
            for idx in 0..max_len {
                for b in &buckets {
                    if let Some(it) = b.get(idx) {
                        if seen.insert(it.id.clone()) {
                            merged.push(it.clone());
                        }
                    }
                }
            }
            items = merged;
            pagecount = max_pages;
        }
    }

    Ok(PageResult {
        has_more: !items.is_empty() && page < pagecount,
        items,
        page,
        next_offset: None,
        session_id: None,
        next_cursor: None,
    })
}

pub async fn maccms_search(site: &MacCmsSite, keyword: &str, page: i32) -> Result<PageResult, String> {
    let client = maccms_client()?;
    let norm_api = normalize_maccms_api(&site.api);
    let pg = page.to_string();
    let resp = maccms_fetch(
        &client,
        &norm_api,
        &[("ac", "detail"), ("wd", keyword), ("pg", &pg)],
    )
    .await?;
    let mut items = extract_maccms_items(&resp, &site.key);
    let mut pagecount = parse_pagecount(&resp);
    if items.is_empty() {
        if let Ok(alt) = maccms_fetch(
            &client,
            &norm_api,
            &[("ac", "videolist"), ("wd", keyword), ("pg", &pg)],
        )
        .await
        {
            let alt_items = extract_maccms_items(&alt, &site.key);
            if !alt_items.is_empty() {
                items = alt_items;
                pagecount = parse_pagecount(&alt);
            }
        }
    }
    Ok(PageResult {
        has_more: !items.is_empty() && page < pagecount,
        items,
        page,
        next_offset: None,
        session_id: None,
        next_cursor: None,
    })
}

pub async fn maccms_detail(site: &MacCmsSite, vod_id: &str) -> Result<MediaDetail, String> {
    let client = maccms_client()?;
    let norm_api = normalize_maccms_api(&site.api);
    let resp = maccms_fetch(&client, &norm_api, &[("ac", "detail"), ("ids", vod_id)]).await?;
    let first = resp
        .get("list")
        .and_then(|v| v.as_array())
        .and_then(|a| a.first())
        .ok_or("未找到该剧集详情")?;

    let froms: Vec<&str> = first
        .get("vod_play_from")
        .and_then(|v| v.as_str())
        .unwrap_or("默认线路")
        .split("$$$")
        .collect();
    let urls: Vec<&str> = first
        .get("vod_play_url")
        .and_then(|v| v.as_str())
        .unwrap_or("")
        .split("$$$")
        .collect();

    let mut lines = Vec::new();
    for (idx, group_str) in urls.iter().enumerate() {
        let line_name = froms.get(idx).copied().unwrap_or("线路").trim().to_string();
        let mut episodes = Vec::new();
        for seg in group_str.split('#') {
            let trimmed = seg.trim();
            if trimmed.is_empty() {
                continue;
            }
            let (ep_name, ep_url) = match trimmed.split_once('$') {
                Some((n, u)) => (n.trim().to_string(), u.trim().to_string()),
                None => (format!("第{}集", episodes.len() + 1), trimmed.to_string()),
            };
            if ep_url.starts_with("http://") || ep_url.starts_with("https://") {
                episodes.push(EpisodeItem {
                    id: ep_url,
                    name: ep_name,
                    duration: 0,
                });
            }
        }
        if !episodes.is_empty() {
            lines.push(PlayLine {
                name: line_name,
                episodes,
            });
        }
    }
    // Prefer direct `.m3u8` lines first so the default (index 0) line is playable without the
    // share/play page resolution round-trip (e.g. 非凡 feifan / 极速 jsyun are HTML pages).
    lines.sort_by_key(|l| {
        if l.episodes
            .iter()
            .any(|e| is_direct_media_url(&e.id) && direct_media_ext(&e.id) == ".m3u8")
        {
            0
        } else if l.episodes.iter().all(|e| is_direct_media_url(&e.id)) {
            1
        } else {
            2
        }
    });

    Ok(MediaDetail {
        id: vod_id.to_string(),
        plugin_id: site.key.clone(),
        title: first
            .get("vod_name")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string(),
        cover: first
            .get("vod_pic")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string(),
        desc: first
            .get("vod_content")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .replace("<p>", "")
            .replace("</p>", ""),
        tags: first
            .get("vod_class")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .split(',')
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .collect(),
        actors: first
            .get("vod_actor")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .split(',')
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty())
            .collect(),
        lines,
        chapters: Vec::new(),
        ..Default::default()
    })
}

fn extract_maccms_items(resp: &Value, plugin_id: &str) -> Vec<MediaItem> {
    let mut out = Vec::new();
    if let Some(list) = resp.get("list").and_then(|v| v.as_array()) {
        for x in list {
            let id = val_to_string(x.get("vod_id"));
            let title = val_to_string(x.get("vod_name"));
            if id.is_empty() || title.is_empty() {
                continue;
            }
            let raw_cover = val_to_string(x.get("vod_pic"));
            let cover = if raw_cover.starts_with("//") {
                format!("https:{}", raw_cover)
            } else {
                raw_cover
            };
            let score_s = val_to_string(x.get("vod_score"));
            let year_s = val_to_string(x.get("vod_year"));
            out.push(MediaItem {
                id,
                plugin_id: plugin_id.to_string(),
                title,
                cover,
                remarks: val_to_string(x.get("vod_remarks")),
                score: if score_s.is_empty() { None } else { Some(score_s) },
                year: if year_s.is_empty() { None } else { Some(year_s) },
                tags: x
                    .get("vod_class")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .split(',')
                    .map(|s| s.trim().to_string())
                    .filter(|s| !s.is_empty())
                    .collect(),
                actors: Vec::new(),
                badges: Vec::new(),
                kind: Some(PluginType::Video),
                ..Default::default()
            });
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn extracts_m3u8_from_share_and_play_pages() {
        // 非凡 feifan `/share/<hash>`: relative `const url = "/…/index.m3u8?sign=…"`
        let ffzy = r#"<script>
        const vid = "177540c7bcb8db31697b601642eac8d4";
        const url = "/20260912/3053_177540c7/index.m3u8?sign=09c63ec4a3deb49fa9c395a165c605a6";
        </script>"#;
        assert_eq!(
            extract_m3u8_from_html(ffzy, "https://vod.ffzy-bofang.com/share/177540c7bcb8db31697b601642eac8d4"),
            Some("https://vod.ffzy-bofang.com/20260912/3053_177540c7/index.m3u8?sign=09c63ec4a3deb49fa9c395a165c605a6".to_string())
        );
        // 极速 jsyun `/play/<id>`: absolute `const vid = 'https://…/index.m3u8'`
        let jsyun = "<script>\n        const vid = 'https://vv.jisuzyv.com/play/dBB1KLkd/index.m3u8';\n</script>";
        assert_eq!(
            extract_m3u8_from_html(jsyun, "https://vv.jisuzyv.com/play/dBB1KLkd"),
            Some("https://vv.jisuzyv.com/play/dBB1KLkd/index.m3u8".to_string())
        );
        // Escaped slashes in JSON-ish payload
        let escaped = r#"{"url":"https:\/\/cdn.example.com\/a\/index.m3u8?t=1"}"#;
        assert_eq!(
            extract_m3u8_from_html(escaped, "https://example.com/share/x"),
            Some("https://cdn.example.com/a/index.m3u8?t=1".to_string())
        );
        assert_eq!(extract_m3u8_from_html("<html>no video here</html>", "https://example.com/p"), None);
    }

    #[test]
    fn direct_media_detection_ignores_query_and_fragment() {
        assert!(is_direct_media_url("https://cdn.example.com/a/index.m3u8?sign=abc"));
        assert!(is_direct_media_url("https://cdn.example.com/a.mp4#t=10"));
        assert!(!is_direct_media_url("https://vod.ffzy-bofang.com/share/177540c7"));
        assert!(!is_direct_media_url("https://vv.jisuzyv.com/play/dBB1KLkd"));
    }

    #[test]
    fn normalize_strips_transient_maccms_params() {
        assert_eq!(
            normalize_maccms_api("https://cms.example.com/api.php/provide/vod/?ac=list&t=1&pg=2#frag"),
            "https://cms.example.com/api.php/provide/vod/"
        );
        assert_eq!(
            normalize_maccms_api("https://cms.example.com/api.php/provide/vod/?at=json&ac=detail&wd=abc"),
            "https://cms.example.com/api.php/provide/vod/?at=json"
        );
        assert_eq!(
            normalize_maccms_api("http://cms.example.com/api.php/provide/vod/?ac=list"),
            "https://cms.example.com/api.php/provide/vod/"
        );
        assert_eq!(
            normalize_maccms_api("http://127.0.0.1:8080/api.php/provide/vod/?ac=list"),
            "http://127.0.0.1:8080/api.php/provide/vod/"
        );
        // Deterministic 10-char MD5 hex matching iOS CMSSite.key(for:) & Android CMSSite.key(api)
        let k1 = cms_site_key("http://cms.example.com/api.php/provide/vod/?ac=list");
        let k2 = cms_site_key("https://cms.example.com/api.php/provide/vod/");
        assert_eq!(k1.len(), 10);
        assert_eq!(k1, k2);
        assert!(!is_legacy_random_cms_key(&k1));
        assert!(is_legacy_random_cms_key("cms_0123456789abcdef0123456789abcdef"));
    }

    #[test]
    fn parse_maccms_classes_builds_parent_children_map() {
        let resp = json!({
            "class": [
                {"type_id": 1, "type_pid": 0, "type_name": "电影"},
                {"type_id": 2, "type_pid": 0, "type_name": "电视剧"},
                {"type_id": 6, "type_pid": 1, "type_name": "动作片"},
                {"type_id": 7, "type_pid": 1, "type_name": "喜剧片"},
                {"type_id": 13, "type_pid": 2, "type_name": "国产剧"}
            ]
        });
        let (cats, children) = parse_maccms_classes(&resp);
        assert_eq!(cats.len(), 5);
        assert_eq!(children.get("1"), Some(&vec!["6".to_string(), "7".to_string()]));
        assert_eq!(children.get("2"), Some(&vec!["13".to_string()]));
        assert!(!children.contains_key("0"));
    }

    #[test]
    fn parse_pagecount_handles_int_and_string() {
        assert_eq!(parse_pagecount(&json!({"pagecount": 42})), 42);
        assert_eq!(parse_pagecount(&json!({"pagecount": "128"})), 128);
        assert_eq!(parse_pagecount(&json!({})), 1);
    }

    #[test]
    fn parse_maccms_xml_parses_classes_and_videos() {
        let xml = r#"<rss version="5.1"><list page="1" pagecount="9"><video><id>101</id><name><![CDATA[测试剧]]></name><pic>https://img.example/a.jpg</pic><note>全12集</note><type>国产剧</type></video></list><class><ty id="1" pid="0">电影</ty><ty id="6" pid="1">动作片</ty></class></rss>"#;
        let v = parse_maccms_xml(xml).expect("valid xml");
        assert_eq!(parse_pagecount(&v), 9);
        let (cats, children) = parse_maccms_classes(&v);
        assert_eq!(cats.len(), 2);
        assert_eq!(children.get("1"), Some(&vec!["6".to_string()]));
        let items = extract_maccms_items(&v, "cms_test");
        assert_eq!(items.len(), 1);
        assert_eq!(items[0].id, "101");
        assert_eq!(items[0].title, "测试剧");
    }
}

/// Probes an IPTV stream URL latency via HEAD/GET connect timing.
pub async fn probe_stream_latency(url: &str) -> Option<u64> {
    let client = crate::net_proxy::apply_proxy_policy(
        reqwest::Client::builder().timeout(std::time::Duration::from_secs(5)),
    )
    .build()
    .ok()?;
    let t0 = std::time::Instant::now();
    let resp = client.head(url).send().await.ok()?;
    if resp.status().is_success() || resp.status().as_u16() == 405 {
        Some(t0.elapsed().as_millis() as u64)
    } else {
        None
    }
}
