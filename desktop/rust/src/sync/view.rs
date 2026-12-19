//! 桌面参与三方合并的视图。
//!
//! 桌面只认 `portable` 段里自己能表示的键、条目和字段：
//! - 投影（`project_portable`）只取这些部分，云端、基线、本机三份文档都用同一套投影；
//! - 回写（`write_portable`）只覆盖这些部分，其余键、桌面不支持的条目和未知字段原样保留。

use super::doc::{Fields, Group, Items, SyncDoc, Tombstones};
use crate::models::PluginArchive;
use serde_json::{Map, Value};
use std::collections::{BTreeMap, HashMap, HashSet};

pub const HOME_GROUP: &str = "homePrefs";
pub const TOP_GROUP: &str = "portable";
/// 桌面能表示的 `portable.homePrefs` 键（`homeFolders` 是集合，单独处理）。
pub const HOME_KEYS: [&str; 8] = [
    "showTVBoxTab",
    "enableCMS",
    "homeOrder",
    "homeHidden",
    "homeAliases",
    "bottomTabOrder",
    "bottomTabLabels",
    "pinnedSearchSources",
];
/// 桌面能表示的 `portable` 顶层标量。
pub const TOP_KEYS: [&str; 1] = ["adultUnlocked"];
pub const TOMBSTONES_KEY: &str = "configTombstones";
const HOME_PREFS_KEY: &str = "homePrefs";
/// 旧版桌面写过的 `homeHidden` 别名。
const LEGACY_HIDDEN_KEY: &str = "hiddenHomeSources";

/// 集合条目在归档里的位置。
#[derive(Debug, Clone, Copy)]
pub enum Location {
    Portable(&'static str),
    HomePrefs(&'static str),
}

pub struct CollectionSpec {
    pub name: &'static str,
    pub id_field: &'static str,
    /// 参与比较的字段；`pluginBundles` 的 `cookies` 不在其中。
    pub fields: &'static [&'static str],
    pub location: Location,
    /// 旧版桌面使用的同义数组键，导出时一并写入。
    pub legacy_key: Option<&'static str>,
    accepts: fn(&Fields) -> bool,
}

pub const CMS_SITES: CollectionSpec = CollectionSpec {
    name: "cmsSites",
    id_field: "key",
    fields: &["key", "name", "api", "adult", "enabled", "origin"],
    location: Location::Portable("cmsSites"),
    legacy_key: None,
    accepts: accepts_cms_site,
};
pub const PLUGIN_SUBSCRIPTIONS: CollectionSpec = CollectionSpec {
    name: "pluginSubscriptions",
    id_field: "url",
    fields: &["url", "name"],
    location: Location::Portable("pluginSubscriptions"),
    legacy_key: Some("pluginSubs"),
    accepts: accepts_any,
};
pub const PLUGIN_BUNDLES: CollectionSpec = CollectionSpec {
    name: "pluginBundles",
    id_field: "id",
    fields: &[
        "id",
        "enabled",
        "origin",
        "bundleText",
        "storageJson",
        "settings",
        "extraDomains",
    ],
    location: Location::Portable("pluginBundles"),
    legacy_key: None,
    accepts: accepts_plugin_bundle,
};
pub const TG_CHANNELS: CollectionSpec = CollectionSpec {
    name: "tgChannels",
    id_field: "username",
    fields: &["username", "title", "isAdult", "adBlock"],
    location: Location::Portable("tgChannels"),
    legacy_key: None,
    accepts: accepts_tg_channel,
};
pub const HOME_FOLDERS: CollectionSpec = CollectionSpec {
    name: "homeFolders",
    id_field: "id",
    fields: &["id", "name", "icon", "sourceKeys", "lastActiveKey", "locked"],
    location: Location::HomePrefs("homeFolders"),
    legacy_key: None,
    accepts: accepts_home_folder,
};
pub const COLLECTIONS: [&CollectionSpec; 5] = [
    &CMS_SITES,
    &PLUGIN_SUBSCRIPTIONS,
    &PLUGIN_BUNDLES,
    &TG_CHANNELS,
    &HOME_FOLDERS,
];

fn str_field<'a>(f: &'a Fields, key: &str) -> Option<&'a str> {
    f.get(key)
        .and_then(Value::as_str)
        .filter(|s| !s.trim().is_empty())
}

fn accepts_any(_: &Fields) -> bool {
    true
}

fn accepts_tg_channel(f: &Fields) -> bool {
    str_field(f, "username").is_some()
}

fn accepts_cms_site(f: &Fields) -> bool {
    str_field(f, "api").is_some() && f.get("name").is_some_and(Value::is_string)
}

fn accepts_plugin_bundle(f: &Fields) -> bool {
    let Some(text) = str_field(f, "bundleText") else {
        return false;
    };
    serde_json::from_str::<PluginArchive>(text)
        .is_ok_and(|a| Some(a.manifest.id.as_str()) == str_field(f, "id"))
}

fn accepts_home_folder(f: &Fields) -> bool {
    let has_key = f.get("sourceKeys").and_then(Value::as_array).is_some_and(|keys| {
        keys.iter()
            .filter_map(Value::as_str)
            .any(|k| !strip_home_prefix(k).is_empty())
    });
    has_key && f.get("name").is_some_and(Value::is_string)
}

/// 首页源 key 去掉移动端前缀（`site:` / `plugin:` / `cms:`）。
pub fn strip_home_prefix(key: &str) -> String {
    key.trim()
        .trim_start_matches("site:")
        .trim_start_matches("plugin:")
        .trim_start_matches("cms:")
        .to_string()
}

/// 搜索置顶源 key 去掉移动端前缀（`plugin:` / `cms:`）。
pub fn strip_search_prefix(key: &str) -> String {
    key.trim()
        .trim_start_matches("plugin:")
        .trim_start_matches("cms:")
        .to_string()
}

/// 读取集合数组；主键缺失时退回旧键。
pub fn items_at<'a>(portable: &'a Value, spec: &CollectionSpec) -> Option<&'a Vec<Value>> {
    portable.as_object().and_then(|m| items_in(m, spec))
}

fn items_in<'a>(portable: &'a Map<String, Value>, spec: &CollectionSpec) -> Option<&'a Vec<Value>> {
    let arr = match spec.location {
        Location::Portable(key) => portable.get(key),
        Location::HomePrefs(key) => portable.get(HOME_PREFS_KEY).and_then(|hp| hp.get(key)),
    };
    let legacy = || spec.legacy_key.and_then(|k| portable.get(k));
    arr.or_else(legacy).and_then(Value::as_array)
}

/// 条目投影到桌面认识的字段；`null` 视为缺失。桌面无法表示的条目返回 `None`。
pub fn project_item(item: &Value, spec: &CollectionSpec) -> Option<(String, Fields)> {
    let obj = item.as_object()?;
    let mut fields: Fields = spec
        .fields
        .iter()
        .filter_map(|k| {
            obj.get(*k)
                .filter(|v| !v.is_null())
                .map(|v| (k.to_string(), v.clone()))
        })
        .collect();
    if spec.name == HOME_FOLDERS.name {
        if let Some(arr) = fields.get("sourceKeys").and_then(Value::as_array) {
            let norm: Vec<Value> = arr
                .iter()
                .filter_map(Value::as_str)
                .map(strip_home_prefix)
                .filter(|s| !s.is_empty())
                .map(Value::String)
                .collect();
            fields.insert("sourceKeys".into(), Value::Array(norm));
        }
        if let Some(last) = fields.get("lastActiveKey").and_then(Value::as_str) {
            let norm = strip_home_prefix(last);
            if norm.is_empty() {
                fields.remove("lastActiveKey");
            } else {
                fields.insert("lastActiveKey".into(), Value::String(norm));
            }
        }
    }
    let raw_id = str_field(&fields, spec.id_field)?;
    let id = if spec.name == TG_CHANNELS.name {
        raw_id.to_ascii_lowercase()
    } else {
        raw_id.to_string()
    };
    (spec.accepts)(&fields).then_some((id, fields))
}

fn pick_values(source: Option<&Value>, keys: &[&str]) -> BTreeMap<String, Value> {
    keys.iter()
        .filter_map(|k| {
            let v = source?.get(*k).filter(|v| !v.is_null())?;
            Some((k.to_string(), v.clone()))
        })
        .collect()
}

fn home_values(portable: &Value) -> BTreeMap<String, Value> {
    let home = portable.get(HOME_PREFS_KEY);
    let mut values = pick_values(home, &HOME_KEYS);
    if !values.contains_key("homeHidden") {
        if let Some(v) = home
            .and_then(|h| h.get(LEGACY_HIDDEN_KEY))
            .filter(|v| !v.is_null())
        {
            values.insert("homeHidden".into(), v.clone());
        }
    }
    // 归一化移动端前缀，保证三方比较时桌面裸 key 与移动端前缀 key 一致、不产生伪 diff
    if let Some(aliases) = values.get("homeAliases").and_then(Value::as_object) {
        let norm: Map<String, Value> = aliases
            .iter()
            .filter_map(|(k, v)| {
                let nk = strip_home_prefix(k);
                let nv = v.as_str()?.trim();
                (!nk.is_empty() && !nv.is_empty()).then(|| (nk, Value::String(nv.to_string())))
            })
            .collect();
        values.insert("homeAliases".into(), Value::Object(norm));
    }
    if let Some(pinned) = values.get("pinnedSearchSources").and_then(Value::as_array) {
        let norm: Vec<Value> = pinned
            .iter()
            .filter_map(Value::as_str)
            .map(strip_search_prefix)
            .filter(|s| !s.is_empty())
            .map(Value::String)
            .collect();
        values.insert("pinnedSearchSources".into(), Value::Array(norm));
    }
    if let Some(order) = values.get("bottomTabOrder").and_then(Value::as_array) {
        let norm: Vec<Value> = order
            .iter()
            .filter_map(Value::as_str)
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(|s| Value::String(s.to_string()))
            .collect();
        values.insert("bottomTabOrder".into(), Value::Array(norm));
    }
    if let Some(labels) = values.get("bottomTabLabels").and_then(Value::as_object) {
        let norm: Map<String, Value> = labels
            .iter()
            .filter_map(|(k, v)| {
                let nk = k.trim();
                let nv = v.as_str()?.trim();
                (!nk.is_empty() && !nv.is_empty()).then(|| (nk.to_string(), Value::String(nv.to_string())))
            })
            .collect();
        values.insert("bottomTabLabels".into(), Value::Object(norm));
    }
    values
}

fn read_tombstones(portable: &Value) -> Tombstones {
    let Some(all) = portable.get(TOMBSTONES_KEY).and_then(Value::as_object) else {
        return Tombstones::new();
    };
    COLLECTIONS
        .iter()
        .filter_map(|spec| {
            let ids = all.get(spec.name)?.as_object()?;
            let parsed: BTreeMap<String, i64> = ids
                .iter()
                .filter_map(|(id, at)| {
                    Some((id.clone(), at.as_i64().or_else(|| at.as_f64().map(|f| f as i64))?))
                })
                .collect();
            (!parsed.is_empty()).then(|| (spec.name.to_string(), parsed))
        })
        .collect()
}

/// 从 `portable` 段投影出桌面视图文档。分组都不是完整快照。
pub fn project_portable(portable: &Value) -> SyncDoc {
    let mut doc = SyncDoc::default();
    let groups = [
        (HOME_GROUP, home_values(portable)),
        (TOP_GROUP, pick_values(Some(portable), &TOP_KEYS)),
    ];
    for (name, values) in groups {
        if !values.is_empty() {
            doc.groups.insert(
                name.to_string(),
                Group {
                    complete: false,
                    values,
                },
            );
        }
    }
    for spec in COLLECTIONS {
        let items: Items = items_at(portable, spec)
            .map(|arr| arr.iter().filter_map(|it| project_item(it, spec)).collect())
            .unwrap_or_default();
        if !items.is_empty() {
            doc.collections.insert(spec.name.to_string(), items);
        }
    }
    doc.tombstones = read_tombstones(portable);
    doc
}

/// 本机条目覆盖到云端同 id 条目上：桌面认识的字段以本机为准（本机没有就删掉），其余字段保留。
/// 云端里桌面无法表示的条目原样追加。
fn overlay_items(remote: &[Value], local: &[Value], spec: &CollectionSpec) -> Vec<Value> {
    let id_of = |v: &Value| {
        v.get(spec.id_field).and_then(Value::as_str).map(|s| {
            if spec.name == TG_CHANNELS.name {
                s.to_ascii_lowercase()
            } else {
                s.to_string()
            }
        })
    };
    let local_ids: HashSet<String> = local.iter().filter_map(id_of).collect();
    let mut out: Vec<Value> = local
        .iter()
        .map(|item| {
            let id = id_of(item);
            let found = remote.iter().find(|r| id.is_some() && id_of(r) == id);
            let mut merged = found.and_then(Value::as_object).cloned().unwrap_or_default();
            spec.fields.iter().for_each(|k| {
                merged.remove(*k);
            });
            merged.extend(item.as_object().cloned().unwrap_or_default());
            Value::Object(merged)
        })
        .collect();
    let foreign = remote
        .iter()
        .filter(|r| project_item(r, spec).is_none() && id_of(r).is_none_or(|id| !local_ids.contains(&id)));
    out.extend(foreign.cloned());
    out
}

fn write_scalars(target: &mut Map<String, Value>, source: Option<&Value>, keys: &[&str]) {
    for key in keys {
        match source.and_then(|s| s.get(*key)).filter(|v| !v.is_null()) {
            Some(v) => target.insert(key.to_string(), v.clone()),
            None => target.remove(*key),
        };
    }
}

fn write_collection(portable: &mut Map<String, Value>, fragment: &Value, spec: &CollectionSpec) {
    let remote = items_in(portable, spec).cloned().unwrap_or_default();
    let local = items_at(fragment, spec).cloned().unwrap_or_default();
    let merged = Value::Array(overlay_items(&remote, &local, spec));
    match spec.location {
        Location::Portable(key) => {
            portable.insert(key.to_string(), merged.clone());
        }
        Location::HomePrefs(key) => {
            if let Some(hp) = portable.get_mut(HOME_PREFS_KEY).and_then(Value::as_object_mut) {
                hp.insert(key.to_string(), merged.clone());
            }
        }
    }
    if let Some(legacy) = spec.legacy_key {
        portable.insert(legacy.to_string(), merged);
    }
}

fn write_tombstones(portable: &mut Map<String, Value>, tombstones: &Tombstones) {
    let mut all = portable
        .get(TOMBSTONES_KEY)
        .and_then(Value::as_object)
        .cloned()
        .unwrap_or_default();
    for spec in COLLECTIONS {
        match tombstones.get(spec.name) {
            Some(ids) => all.insert(spec.name.to_string(), serde_json::json!(ids)),
            None => all.remove(spec.name),
        };
    }
    if all.is_empty() {
        portable.remove(TOMBSTONES_KEY);
    } else {
        portable.insert(TOMBSTONES_KEY.into(), Value::Object(all));
    }
}

/// 记录云端原本携带移动端前缀的源 key，写回时还原前缀，避免破坏移动端的 `plugin:` 区分。
/// 记录云端原本携带移动端前缀的源 key，写回时还原前缀，避免破坏移动端的 `site:cms:` / `plugin:` 区分。
struct PrefixMap {
    home: HashMap<String, String>,
    search: HashMap<String, String>,
    cms_keys: HashSet<String>,
}

impl PrefixMap {
    fn from_remote(portable: &Map<String, Value>, _fragment: &Value) -> Self {
    fn from_remote(portable: &Map<String, Value>, fragment: &Value) -> Self {
        let mut home = HashMap::new();
        let mut search = HashMap::new();
        let record_home = |map: &mut HashMap<String, String>, raw: &str| {
            let bare = strip_home_prefix(raw);
            if !bare.is_empty() && bare != raw {
                map.entry(bare).or_insert_with(|| raw.to_string());
            }
        };
        if let Some(hp) = portable.get(HOME_PREFS_KEY).and_then(Value::as_object) {
            if let Some(aliases) = hp.get("homeAliases").and_then(Value::as_object) {
                for k in aliases.keys() {
                    record_home(&mut home, k);
                }
            }
            if let Some(folders) = hp.get("homeFolders").and_then(Value::as_array) {
                for f in folders {
                    if let Some(keys) = f.get("sourceKeys").and_then(Value::as_array) {
                        for k in keys.iter().filter_map(Value::as_str) {
                            record_home(&mut home, k);
                        }
                    }
                    if let Some(last) = f.get("lastActiveKey").and_then(Value::as_str) {
                        record_home(&mut home, last);
                    }
                }
            }
            if let Some(pinned) = hp.get("pinnedSearchSources").and_then(Value::as_array) {
                for raw in pinned.iter().filter_map(Value::as_str) {
                    let bare = strip_search_prefix(raw);
                    if !bare.is_empty() && bare != raw {
                        search.entry(bare).or_insert_with(|| raw.to_string());
                    }
                }
            }
        }
        Self { home, search }
        let mut cms_keys = HashSet::new();
        for src in [items_in(portable, &CMS_SITES), items_at(fragment, &CMS_SITES)] {
            if let Some(arr) = src {
                for s in arr {
                    if let Some(k) = s.get("key").and_then(Value::as_str) {
                        cms_keys.insert(k.to_string());
                    }
                }
            }
        }
        Self {
            home,
            search,
            cms_keys,
        }
    }

    fn restore_home(&self, raw: &str) -> String {
        let bare = strip_home_prefix(raw);
        if let Some(orig) = self.home.get(&bare) {
            return orig.clone();
        }
        if !self.home.is_empty() && bare == raw && self.cms_keys.contains(&bare) {
            return format!("site:cms:{bare}");
        }
        raw.to_string()
    }

    fn restore_search(&self, raw: &str) -> String {
        let bare = strip_search_prefix(raw);
        if let Some(orig) = self.search.get(&bare) {
            return orig.clone();
        }
        if !self.search.is_empty() && bare == raw && self.cms_keys.contains(&bare) {
            return format!("cms:{bare}");
        }
        raw.to_string()
    }

    fn restore_in_home_prefs(&self, home: &mut Map<String, Value>) {
        if self.home.is_empty() && self.search.is_empty() {
            return;
        }
        if let Some(aliases) = home.get("homeAliases").and_then(Value::as_object).cloned() {
            let mapped: Map<String, Value> = aliases
                .into_iter()
                .map(|(k, v)| (self.restore_home(&k), v))
                .collect();
            home.insert("homeAliases".into(), Value::Object(mapped));
        }
        if let Some(pinned) = home.get("pinnedSearchSources").and_then(Value::as_array).cloned() {
            let mapped: Vec<Value> = pinned
                .into_iter()
                .map(|v| match v.as_str() {
                    Some(s) => Value::String(self.restore_search(s)),
                    None => v,
                })
                .collect();
            home.insert("pinnedSearchSources".into(), Value::Array(mapped));
        }
        if let Some(folders) = home.get_mut("homeFolders").and_then(Value::as_array_mut) {
            for f in folders {
                if let Some(obj) = f.as_object_mut() {
                    if let Some(keys) = obj.get("sourceKeys").and_then(Value::as_array).cloned() {
                        let mapped: Vec<Value> = keys
                            .into_iter()
                            .map(|v| match v.as_str() {
                                Some(s) => Value::String(self.restore_home(s)),
                                None => v,
                            })
                            .collect();
                        obj.insert("sourceKeys".into(), Value::Array(mapped));
                    }
                    if let Some(last) = obj
                        .get("lastActiveKey")
                        .and_then(Value::as_str)
                        .map(str::to_string)
                    {
                        obj.insert("lastActiveKey".into(), Value::String(self.restore_home(&last)));
                    }
                }
            }
        }
    }
}

/// 把桌面导出（`fragment`，形状同 `portable`）写进归档的 `portable` 段。
pub fn write_portable(portable: &mut Map<String, Value>, fragment: &Value, tombstones: &Tombstones) {
    let prefixes = PrefixMap::from_remote(portable, fragment);
    let mut home = portable
        .get(HOME_PREFS_KEY)
        .and_then(Value::as_object)
        .cloned()
        .unwrap_or_default();
    home.remove(LEGACY_HIDDEN_KEY);
    write_scalars(&mut home, fragment.get(HOME_PREFS_KEY), &HOME_KEYS);
    portable.insert(HOME_PREFS_KEY.into(), Value::Object(home));
    write_scalars(portable, Some(fragment), &TOP_KEYS);
    for spec in COLLECTIONS {
        write_collection(portable, fragment, spec);
    }
    if let Some(hp) = portable.get_mut(HOME_PREFS_KEY).and_then(Value::as_object_mut) {
        prefixes.restore_in_home_prefs(hp);
    }
    write_tombstones(portable, tombstones);
}
