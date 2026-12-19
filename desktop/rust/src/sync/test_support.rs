//! 同步测试共用的夹具。

use super::doc::SyncDoc;
use super::flow::{merge_round, MergedRound};
use super::fragment::local_view;
use crate::library::LibraryStore;
use crate::models::PluginSubscription;
use serde_json::{json, Value};
use std::path::PathBuf;

/// 同步守卫是进程级的，集成测试之间串行执行。
pub static SERIAL: tokio::sync::Mutex<()> = tokio::sync::Mutex::const_new(());

pub struct TempStore {
    pub store: LibraryStore,
    dir: PathBuf,
}

impl Drop for TempStore {
    fn drop(&mut self) {
        if let Err(e) = std::fs::remove_dir_all(&self.dir) {
            eprintln!("清理测试目录失败 {}: {e}", self.dir.display());
        }
    }
}

pub fn temp_store(tag: &str) -> TempStore {
    let dir = std::env::temp_dir().join(format!("idj_sync_{tag}_{}", uuid::Uuid::new_v4().simple()));
    let store = LibraryStore::open(dir.clone()).expect("打开测试目录");
    TempStore { store, dir }
}

/// 一个桌面能识别的插件包；`version` 不同即脚本不同。
pub fn bundle_text(id: &str, version: &str) -> String {
    bundle_text_of_type(id, version, "video")
}

pub fn bundle_text_of_type(id: &str, version: &str, kind: &str) -> String {
    json!({
        "manifest": {
            "schema": 1,
            "id": id,
            "name": format!("插件 {id}"),
            "version": version,
            "author": { "name": "QA" },
            "type": kind,
            "entry": "main.js",
            "permissions": { "http": ["example.com"] },
            "capabilities": ["detail", "play"]
        },
        "files": { "main.js": format!("// {id} {version}\nexport default {{}};") }
    })
    .to_string()
}

pub fn sub(key: &str, name: &str) -> PluginSubscription {
    PluginSubscription {
        url: format!("https://{key}.example.com/subscription.json"),
        name: name.into(),
        updated_at_ms: 0,
        plugin_count: 0,
        entries: Vec::new(),
        last_error: None,
        cms_count: 0,
    }
}

/// 手机端风格的归档。
pub fn phone_archive(portable: Value) -> Value {
    json!({
        "magic": "idjbackup-v1",
        "version": 1,
        "createdAt": 786240000.0,
        "appVersion": "1.0.11",
        "pluginFiles": {},
        "tvboxFiles": {},
        "novelFiles": {},
        "portable": portable
    })
}

/// 模拟一轮双向同步（不走网络）：本机视图 + 基线 + 云端归档。
pub fn sync_round(store: &mut LibraryStore, remote: Option<&Value>, base: Option<&SyncDoc>) -> MergedRound {
    let local = local_view(store);
    merge_round(store, remote, base, &local).expect("合并一轮")
}

/// 修改上一轮上传内容的 `portable`，模拟另一台设备随后上传的版本。
pub fn edit_portable(upload: &Value, edit: impl FnOnce(&mut serde_json::Map<String, Value>)) -> Value {
    let mut next = upload.clone();
    if let Some(p) = next.get_mut("portable").and_then(Value::as_object_mut) {
        edit(p);
    }
    next
}
