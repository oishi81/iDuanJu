//! 桌面状态导出为 `portable` 形状的配置片段：首页设置、开关、采集站、订阅、插件、首页文件夹。
//!
//! 片段既用来写归档，也用 `view::project_portable` 投影成本机文档，两边共用一份数据。

use super::doc::SyncDoc;
use super::view::project_portable;
use crate::library::LibraryStore;
use crate::models::{AppSettings, HomeFolderConfig, InstalledPlugin};
use crate::models::{AppSettings, HomeFolderConfig, InstalledPlugin, MacCmsSite};
use crate::plugin_runtime::load_plugin_cookies;
use crate::telegram::models::TgChannel;
use serde_json::{json, Map, Value};
use std::collections::{BTreeMap, HashSet};

const MS_PER_SECOND: f64 = 1000.0;
const SECRET_SETTING_KIND: &str = "secret";
pub const BUNDLE_FILE: &str = "bundle.idjplugin";
pub const STORAGE_FILE: &str = "storage.json";

/// 桌面当前配置的 `portable` 片段。
pub fn desktop_fragment(store: &LibraryStore) -> Value {
    let settings = &store.state.settings;
    json!({
        "homePrefs": home_prefs(settings),
        "adultUnlocked": settings.show_adult,
        "cmsSites": store.state.maccms_sites.iter().map(cms_site).collect::<Vec<_>>(),
        "pluginSubscriptions": store
            .state
            .subscriptions
            .iter()
            .map(|s| json!({ "url": s.url, "name": s.name }))
            .collect::<Vec<_>>(),
        "pluginBundles": store
            .state
            .plugins
            .iter()
            .filter_map(|p| plugin_bundle(store, p))
            .collect::<Vec<_>>(),
        "tgChannels": store.state.tg_channels.iter().map(tg_channel).collect::<Vec<_>>(),
    })
}

/// 本机文档：桌面片段的投影。
pub fn local_view(store: &LibraryStore) -> SyncDoc {
    project_portable(&desktop_fragment(store))
}

fn home_prefs(s: &AppSettings) -> Value {
    json!({
        "showTVBoxTab": s.enable_tvbox,
        "enableCMS": s.enable_maccms,
        "homeOrder": s.home_source_order,
        "homeHidden": s.hidden_home_sources,
        "homeAliases": s.home_aliases.iter().collect::<BTreeMap<_, _>>(),
        "bottomTabOrder": s.bottom_tab_order,
        "bottomTabLabels": s.bottom_tab_labels,
        "pinnedSearchSources": s.pinned_search_sources,
        "homeFolders": s.home_folders.iter().map(home_folder).collect::<Vec<_>>(),
    })
}

fn home_folder(f: &HomeFolderConfig) -> Value {
    let mut item = json!({
        "id": f.id,
        "name": f.name,
        "icon": f.icon,
        "sourceKeys": f.source_keys,
        "locked": f.locked
    });
    if let (Some(obj), Some(last)) = (item.as_object_mut(), &f.last_active_key) {
        obj.insert("lastActiveKey".into(), json!(last));
    }
    item
}

fn cms_site(s: &MacCmsSite) -> Value {
    let mut item = json!({
        "key": s.key,
        "name": s.name,
        "api": s.api,
        "adult": s.adult,
        "enabled": s.enabled
    });
    if let (Some(obj), Some(origin)) = (item.as_object_mut(), &s.origin) {
        obj.insert("origin".into(), json!(origin));
    }
    item
}

fn tg_channel(c: &TgChannel) -> Value {
    json!({
        "username": c.username,
        "title": c.title,
        "isAdult": c.is_adult,
        "adBlock": c.ad_block
    })
}

/// 非 secret 类型的插件设置；secret 只留在本机。
pub fn shareable_settings(p: &InstalledPlugin) -> BTreeMap<String, String> {
    let secret_keys: HashSet<&str> = p
        .manifest
        .settings
        .as_deref()
        .unwrap_or(&[])
        .iter()
        .filter(|s| s.kind.eq_ignore_ascii_case(SECRET_SETTING_KIND))
        .map(|s| s.key.as_str())
        .collect();
    p.settings
        .iter()
        .filter(|(k, _)| !secret_keys.contains(k.as_str()))
        .map(|(k, v)| (k.clone(), v.clone()))
        .collect()
}

/// Cookie 同时写 `expiresMs`（iOS / Android 读取）和 `expiresEpoch`（旧版桌面读取）。
fn portable_cookies(dir: &std::path::Path) -> Vec<Value> {
    load_plugin_cookies(dir)
        .into_iter()
        .map(|c| {
            json!({
                "name": c.name,
                "value": c.value,
                "domain": c.domain,
                "path": c.path,
                "secure": c.secure,
                "expiresMs": c.expires_ms,
                "expiresEpoch": c.expires_ms.map(|ms| ms as f64 / MS_PER_SECOND)
            })
        })
        .collect()
}

fn plugin_bundle(store: &LibraryStore, p: &InstalledPlugin) -> Option<Value> {
    let dir = store.plugin_dir(&p.id);
    let bundle_text = std::fs::read_to_string(dir.join(BUNDLE_FILE)).ok()?;
    let mut item = Map::new();
    item.insert("id".into(), json!(p.id));
    item.insert("enabled".into(), json!(p.enabled));
    item.insert("bundleText".into(), json!(bundle_text));
    if let Some(origin) = &p.origin_url {
        item.insert("origin".into(), json!(origin));
    }
    if let Ok(storage) = std::fs::read_to_string(dir.join(STORAGE_FILE)) {
        item.insert("storageJson".into(), json!(storage));
    }
    let settings = shareable_settings(p);
    // 始终导出 settings 与 extraDomains（为空时为 {} / []），使清空操作能通过三方合并传到其他端
    item.insert("settings".into(), json!(settings));
    item.insert("extraDomains".into(), json!(p.extra_domains));
    let cookies = portable_cookies(&dir);
    if !cookies.is_empty() {
        item.insert("cookies".into(), json!(cookies));
    }
    Some(Value::Object(item))
}
