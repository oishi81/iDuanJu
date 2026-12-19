//! 把合并结果写回桌面状态：赋值语义，合并结果里没有的条目从本机删除。
//!
//! 只改动与本机当前视图不同的键和条目，避免每轮同步都重写插件文件。

use super::apply_plugins::{merge_remote_cookies, remove_plugin, upsert_plugin};
use super::doc::{same, Fields, Items, SyncDoc};
use super::fragment::local_view;
use super::merge::{merge, TOMBSTONE_LIMIT};
use super::view::{
    project_portable, strip_home_prefix, CollectionSpec, COLLECTIONS, HOME_GROUP, HOME_KEYS, TOP_GROUP,
    TOP_KEYS,
};
use crate::library::LibraryStore;
use crate::models::{AppSettings, HomeFolderConfig, MacCmsSite, PluginSubscription};
use crate::telegram::models::TgChannel;
use serde_json::Value;
use std::collections::{BTreeMap, HashMap};

const DEFAULT_FOLDER_ICON: &str = "folder";

/// 本次写回本机的条目数，按集合名统计。
pub type ApplyCounts = HashMap<&'static str, usize>;

/// 三方合并 `portable` 配置并写回桌面；返回合并结果（含删除记录）和写回条目数。
pub fn restore_config(
    store: &mut LibraryStore,
    portable: &Value,
    local: &SyncDoc,
    base: Option<&SyncDoc>,
) -> (SyncDoc, ApplyCounts) {
    let now_ms = chrono::Utc::now().timestamp_millis();
    let remote_doc = project_portable(portable);
    let mut merged = merge(local, base, &remote_doc, now_ms);
    let current = local_view(store);
    apply_groups(&mut store.state.settings, &current, &merged);
    let counts = COLLECTIONS
        .iter()
        .map(|spec| (spec.name, apply_collection(store, spec, &current, &merged)))
        .collect();
    // 清理同 API 重复采集站（例如旧版桌面随机 cms_<uuid> 与手机端 MD5 key 并存）
    let dropped_cms = store.dedup_maccms_and_remap();
    if !dropped_cms.is_empty() {
        let remote_cms = remote_doc.collections.get("cmsSites");
        let base_cms = base.and_then(|b| b.collections.get("cmsSites"));
        for (dropped_key, _) in &dropped_cms {
            if let Some(items) = merged.collections.get_mut("cmsSites") {
                items.remove(dropped_key);
            }
            let existed_remotely = remote_cms.is_some_and(|m| m.contains_key(dropped_key))
                || base_cms.is_some_and(|m| m.contains_key(dropped_key));
            if existed_remotely {
                merged
                    .tombstones
                    .entry("cmsSites".to_string())
                    .or_default()
                    .insert(dropped_key.clone(), now_ms);
            }
        }
        if let Some(tombs) = merged.tombstones.get_mut("cmsSites") {
            if tombs.len() > TOMBSTONE_LIMIT {
                let mut kept: Vec<(String, i64)> = tombs.iter().map(|(k, v)| (k.clone(), *v)).collect();
                kept.sort_by(|a, b| b.1.cmp(&a.1).then_with(|| a.0.cmp(&b.0)));
                kept.truncate(TOMBSTONE_LIMIT);
                *tombs = kept.into_iter().collect();
            }
        }
    }
    merge_remote_cookies(store, portable);
    (merged, counts)
}

fn group_value<'a>(doc: &'a SyncDoc, group: &str, key: &str) -> Option<&'a Value> {
    doc.groups.get(group).and_then(|g| g.values.get(key))
}

fn apply_groups(settings: &mut AppSettings, current: &SyncDoc, merged: &SyncDoc) {
    let keys = HOME_KEYS
        .iter()
        .map(|k| (HOME_GROUP, *k))
        .chain(TOP_KEYS.iter().map(|k| (TOP_GROUP, *k)));
    for (group, key) in keys {
        let next = group_value(merged, group, key);
        if !same(group_value(current, group, key), next) {
            set_setting(settings, key, next);
        }
    }
}

fn string_list(value: Option<&Value>, normalize: fn(&str) -> String) -> Vec<String> {
    let items = value
        .and_then(Value::as_array)
        .map(Vec::as_slice)
        .unwrap_or_default();
    items
        .iter()
        .filter_map(Value::as_str)
        .map(normalize)
        .filter(|s| !s.is_empty())
        .collect()
}

fn keep_as_is(s: &str) -> String {
    s.to_string()
}

fn strip_search_prefix(s: &str) -> String {
    s.trim_start_matches("plugin:")
        .trim_start_matches("cms:")
        .to_string()
}

fn home_aliases(value: Option<&Value>) -> HashMap<String, String> {
    let Some(obj) = value.and_then(Value::as_object) else {
        return HashMap::new();
    };
    obj.iter()
        .filter_map(|(k, v)| Some((strip_home_prefix(k), v.as_str()?.trim().to_string())))
        .filter(|(k, v)| !k.is_empty() && !v.is_empty())
        .collect()
}

fn trim_as_is(s: &str) -> String {
    s.trim().to_string()
}

fn bottom_tab_labels(value: Option<&Value>) -> BTreeMap<String, String> {
    let Some(obj) = value.and_then(Value::as_object) else {
        return BTreeMap::new();
    };
    obj.iter()
        .filter_map(|(k, v)| {
            let nk = k.trim();
            let nv = v.as_str()?.trim();
            (!nk.is_empty() && !nv.is_empty()).then(|| (nk.to_string(), nv.to_string()))
        })
        .collect()
}

/// 赋值语义：缺失的值回到默认（开关关闭、列表清空）。
fn set_setting(settings: &mut AppSettings, key: &str, value: Option<&Value>) {
    let flag = value.and_then(Value::as_bool).unwrap_or(false);
    match key {
        "showTVBoxTab" => settings.enable_tvbox = flag,
        "enableCMS" => settings.enable_maccms = flag,
        "adultUnlocked" => settings.show_adult = flag,
        "homeOrder" => settings.home_source_order = string_list(value, keep_as_is),
        "homeHidden" => settings.hidden_home_sources = string_list(value, keep_as_is),
        "homeAliases" => settings.home_aliases = home_aliases(value),
        "bottomTabOrder" => settings.bottom_tab_order = string_list(value, trim_as_is),
        "bottomTabLabels" => settings.bottom_tab_labels = bottom_tab_labels(value),
        "pinnedSearchSources" => settings.pinned_search_sources = string_list(value, strip_search_prefix),
        _ => {}
    }
}

fn apply_collection(
    store: &mut LibraryStore,
    spec: &CollectionSpec,
    current: &SyncDoc,
    merged: &SyncDoc,
) -> usize {
    let empty = Items::new();
    let cur = current.collections.get(spec.name).unwrap_or(&empty);
    let next = merged.collections.get(spec.name).unwrap_or(&empty);
    for id in cur.keys().filter(|id| !next.contains_key(*id)) {
        remove_item(store, spec.name, id);
    }
    let mut applied = 0;
    for (id, fields) in next {
        if cur.get(id) != Some(fields) && upsert_item(store, spec.name, id, fields, cur.get(id)) {
            applied += 1;
        }
    }
    applied
}

fn remove_item(store: &mut LibraryStore, collection: &str, id: &str) {
    let state = &mut store.state;
    match collection {
        "cmsSites" => state.maccms_sites.retain(|s| s.key != id),
        "pluginSubscriptions" => state.subscriptions.retain(|s| s.url != id),
        "homeFolders" => state.settings.home_folders.retain(|f| f.id != id),
        "pluginBundles" => remove_plugin(store, id),
        "tgChannels" => state.tg_channels.retain(|c| !c.username.eq_ignore_ascii_case(id)),
        _ => {}
    }
}

fn upsert_item(
    store: &mut LibraryStore,
    collection: &str,
    id: &str,
    fields: &Fields,
    current: Option<&Fields>,
) -> bool {
    let state = &mut store.state;
    match collection {
        "cmsSites" => upsert_by(&mut state.maccms_sites, cms_site(id, fields), |s| s.key == id),
        "pluginSubscriptions" => upsert_subscription(&mut state.subscriptions, id, fields),
        "homeFolders" => upsert_by(&mut state.settings.home_folders, home_folder(id, fields), |f| {
            f.id == id
        }),
        "pluginBundles" => return upsert_plugin(store, id, fields, current),
        "tgChannels" => upsert_tg_channel(&mut state.tg_channels, id, fields),
        _ => return false,
    }
    true
}

fn upsert_by<T>(list: &mut Vec<T>, item: T, matches: impl Fn(&T) -> bool) {
    match list.iter_mut().find(|x| matches(x)) {
        Some(slot) => *slot = item,
        None => list.push(item),
    }
}

fn text(fields: &Fields, key: &str) -> Option<String> {
    fields.get(key).and_then(Value::as_str).map(str::to_string)
}

fn flag(fields: &Fields, key: &str, default: bool) -> bool {
    fields.get(key).and_then(Value::as_bool).unwrap_or(default)
}

fn cms_site(key: &str, f: &Fields) -> MacCmsSite {
    MacCmsSite {
        key: key.to_string(),
        name: text(f, "name").unwrap_or_default(),
        api: text(f, "api").unwrap_or_default(),
        adult: flag(f, "adult", false),
        enabled: flag(f, "enabled", true),
        origin: text(f, "origin"),
    }
}

fn upsert_subscription(list: &mut Vec<PluginSubscription>, url: &str, f: &Fields) {
    let name = text(f, "name")
        .filter(|n| !n.trim().is_empty())
        .unwrap_or_else(|| url.to_string());
    match list.iter_mut().find(|s| s.url == url) {
        Some(sub) => sub.name = name,
        None => list.push(PluginSubscription {
            url: url.to_string(),
            name,
            updated_at_ms: chrono::Utc::now().timestamp_millis(),
            plugin_count: 0,
            entries: Vec::new(),
            last_error: None,
            cms_count: 0,
        }),
    }
}

fn home_folder(id: &str, f: &Fields) -> HomeFolderConfig {
    HomeFolderConfig {
        id: id.to_string(),
        name: text(f, "name").unwrap_or_default(),
        icon: text(f, "icon")
            .filter(|s| !s.trim().is_empty())
            .unwrap_or_else(|| DEFAULT_FOLDER_ICON.to_string()),
        source_keys: string_list(f.get("sourceKeys"), strip_home_prefix),
        last_active_key: text(f, "lastActiveKey")
            .map(|k| strip_home_prefix(&k))
            .filter(|k| !k.is_empty()),
        locked: flag(f, "locked", false),
    }
}

fn upsert_tg_channel(list: &mut Vec<TgChannel>, id: &str, f: &Fields) {
    let username = text(f, "username")
        .filter(|u| !u.trim().is_empty())
        .unwrap_or_else(|| id.to_string());
    let title = text(f, "title").unwrap_or_default();
    let is_adult = flag(f, "isAdult", false);
    let ad_block = flag(f, "adBlock", true);
    match list.iter_mut().find(|c| c.username.eq_ignore_ascii_case(id)) {
        Some(ch) => {
            ch.username = username;
            ch.title = title;
            ch.is_adult = is_adult;
            ch.ad_block = ad_block;
        }
        None => {
            let mut ch = TgChannel::new(username);
            ch.title = title;
            ch.is_adult = is_adult;
            ch.ad_block = ad_block;
            list.push(ch);
        }
    }
}
