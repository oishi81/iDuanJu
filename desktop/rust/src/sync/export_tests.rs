//! 导出格式：音乐收藏便携格式、透传数据不过期、导出集合不丢条目、Cookie 字段。

use super::music::PORTABLE_REQUIRED_TEXT;
use super::test_support::{
    bundle_text, bundle_text_of_type, edit_portable, phone_archive, sub, sync_round, temp_store,
};
use crate::library::{decode_idjbackup, encode_idjbackup};
use crate::models::MusicTrack;
use crate::plugin_runtime::{save_plugin_cookies, StoredCookie};
use serde_json::{json, Value};

fn assert_ios_track(item: &Value) {
    for key in PORTABLE_REQUIRED_TEXT {
        assert!(
            item.get(key).is_some_and(Value::is_string),
            "iOS MusicTrackItem 缺少 {key}: {item}"
        );
    }
    assert!(
        item["durationSec"].is_number(),
        "iOS MusicTrackItem 缺少 durationSec: {item}"
    );
}

fn desktop_track(id: &str) -> MusicTrack {
    MusicTrack {
        id: id.into(),
        plugin_id: "mf_demo".into(),
        platform: "QQ音乐".into(),
        title: "晴天".into(),
        artist: "周杰伦".into(),
        duration_ms: 269_000,
        entitlement: "full".into(),
        ..Default::default()
    }
}

#[test]
fn music_favorites_export_in_ios_shape_and_round_trip() {
    let mut t = temp_store("music");
    t.store.state.music_favorites = vec![desktop_track("0039MnYb0qxYhV")];
    let legacy = serde_json::to_value(desktop_track("legacy01")).unwrap();
    let phone_item = json!({ "id": "kugou:abc", "source": "kugou", "sourceTrackId": "abc", "title": "夜曲",
        "artist": "周杰伦", "album": "十一月的萧邦", "coverURL": "", "durationSec": 226.0, "streamURL": "https://x" });
    let remote = phone_archive(json!({ "music": { "favorites": [legacy, phone_item] } }));
    let round = sync_round(&mut t.store, Some(&remote), None);

    let favs = round.upload["portable"]["music"]["favorites"].as_array().unwrap();
    favs.iter().for_each(assert_ios_track);
    assert_eq!(favs.len(), 3);
    assert!(
        favs.iter().any(|f| f["streamURL"] == "https://x"),
        "手机端字段原样保留"
    );
    assert!(favs
        .iter()
        .any(|f| f["id"] == "mf_demo:0039MnYb0qxYhV" && f["sourceTrackId"] == "0039MnYb0qxYhV"));

    let before = t.store.state.music_favorites.len();
    sync_round(&mut t.store, Some(&round.upload), Some(&round.base));
    assert_eq!(
        t.store.state.music_favorites.len(),
        before,
        "再导入自己的导出不能产生重复收藏"
    );
    assert!(t
        .store
        .state
        .music_favorites
        .iter()
        .any(|f| f.id == "0039MnYb0qxYhV" && f.plugin_id == "mf_demo"));
}

#[test]
fn music_playback_session_round_trips_and_keeps_newer_timestamp() {
    use super::music::{playback_play_mode_to_portable, track_to_portable};

    let mut t = temp_store("music_playback");
    // 两端播放模式口径：桌面 loop/single/shuffle → 跨端 loopAll/loopOne/shuffle
    assert_eq!(playback_play_mode_to_portable("loop"), "loopAll");
    assert_eq!(playback_play_mode_to_portable("single"), "loopOne");
    assert_eq!(playback_play_mode_to_portable("shuffle"), "shuffle");

    let local_track = desktop_track("0039MnYb0qxYhV");
    t.store.state.music_playback = Some(json!({
        "track": track_to_portable(&local_track),
        "queue": [track_to_portable(&local_track)],
        "index": 0,
        "positionMs": 53_000,
        "playMode": "loopOne",
        "updatedAtMs": 2_000,
    }));
    let phone_track = json!({ "id": "kugou:abc", "source": "kugou", "sourceTrackId": "abc", "title": "夜曲",
        "artist": "周杰伦", "album": "十一月的萧邦", "coverURL": "", "durationSec": 226.0 });
    let older_remote = json!({
        "track": phone_track,
        "queue": [phone_track],
        "index": 0,
        "positionMs": 10_000,
        "playMode": "shuffle",
        "updatedAtMs": 1_000,
    });
    let remote = phone_archive(json!({ "music": { "playback": older_remote } }));
    let round = sync_round(&mut t.store, Some(&remote), None);
    let exported = &round.upload["portable"]["music"]["playback"];
    assert_eq!(exported["track"]["id"], "mf_demo:0039MnYb0qxYhV");
    assert_eq!(exported["positionMs"], 53_000, "本机会话更新：云端旧会话不能覆盖");
    assert_eq!(exported["playMode"], "loopOne");
    assert_eq!(
        t.store.state.music_playback.as_ref().unwrap()["positionMs"],
        53_000
    );

    // 云端更新：采用云端会话（别的设备未播完的进度）
    let mut phone_newer = older_remote.clone();
    phone_newer["updatedAtMs"] = json!(9_000);
    phone_newer["positionMs"] = json!(45_000);
    let remote2 = phone_archive(json!({ "music": { "playback": phone_newer } }));
    let round2 = sync_round(&mut t.store, Some(&remote2), None);
    let exported2 = &round2.upload["portable"]["music"]["playback"];
    assert_eq!(exported2["track"]["id"], "kugou:abc");
    assert_eq!(exported2["positionMs"], 45_000);
    assert_eq!(exported2["playMode"], "shuffle");
    // 快照视图给 Dart：曲目转回桌面格式，播放模式回桌面口径
    let view = super::music::playback_session_to_desktop_view(&t.store.state.music_playback.clone().unwrap());
    assert_eq!(view["track"]["id"], "abc");
    assert_eq!(view["playMode"], "shuffle");
    assert_eq!(view["positionMs"], 45_000);
    assert_eq!(view["queue"].as_array().unwrap().len(), 1);
}

#[test]
fn music_playback_keeps_full_local_queue_but_sync_window_is_60() {
    use super::music::{playback_session_to_desktop_view, track_to_portable, MAX_PLAYBACK_QUEUE};

    let mut t = temp_store("music_playback_full_queue");
    // 本机会话存整张 300 首队列（重启后随机/列表模式仍覆盖全库）
    let queue: Vec<Value> = (0..300)
        .map(|i| track_to_portable(&desktop_track(&format!("t{i:03}"))))
        .collect();
    let full = json!({
        "track": queue[150],
        "queue": queue,
        "index": 150,
        "positionMs": 1_000,
        "playMode": "shuffle",
        "updatedAtMs": 5_000,
    });
    t.store.state.music_playback = Some(full.clone());

    // 快照给 Dart 的是全量队列（重启后恢复整张歌单）
    let view = playback_session_to_desktop_view(&full);
    assert_eq!(view["queue"].as_array().unwrap().len(), 300);
    assert_eq!(view["index"], 150);

    // 导出到同步归档：只带当前曲目附近 60 首，index 平移到窗口内；本机 state 仍是全量
    let round = sync_round(&mut t.store, None, None);
    let exported = &round.upload["portable"]["music"]["playback"];
    let win = exported["queue"].as_array().unwrap();
    assert_eq!(win.len(), MAX_PLAYBACK_QUEUE);
    assert_eq!(win[0]["sourceTrackId"], "t120");
    assert_eq!(win[59]["sourceTrackId"], "t179");
    assert_eq!(exported["index"], 30);
    assert_eq!(exported["track"]["sourceTrackId"], "t150");
    assert_eq!(
        t.store.state.music_playback.as_ref().unwrap()["queue"].as_array().unwrap().len(),
        300
    );

    // 自己的导出再同步回来（时间戳相同不采用）不能把本机全量队列截成 60
    let back = phone_archive(json!({ "music": { "playback": exported } }));
    sync_round(&mut t.store, Some(&back), Some(&round.base));
    assert_eq!(
        t.store.state.music_playback.as_ref().unwrap()["queue"].as_array().unwrap().len(),
        300
    );

    // 另一台设备更晚的会话（窗口 ≤60）仍按 LWW 采用，快照里就是那 60 首
    let mut phone_newer = exported.clone();
    phone_newer["updatedAtMs"] = json!(9_000);
    let remote2 = phone_archive(json!({ "music": { "playback": phone_newer } }));
    sync_round(&mut t.store, Some(&remote2), None);
    let adopted = t.store.state.music_playback.as_ref().unwrap();
    assert_eq!(adopted["updatedAtMs"], 9_000);
    assert_eq!(adopted["queue"].as_array().unwrap().len(), MAX_PLAYBACK_QUEUE);
}

#[test]
fn native_sections_only_come_from_the_same_round() {
    let mut t = temp_store("carry");
    let mut old = phone_archive(json!({}));
    old["defaultsPlistBase64"] = json!("T0xE");
    old["androidPrefsBase64"] = json!("T0xE");
    t.store
        .import_idjbackup(&encode_idjbackup(&old).unwrap())
        .unwrap();

    let manual = decode_idjbackup(&t.store.export_idjbackup().unwrap()).unwrap();
    assert!(
        manual.get("defaultsPlistBase64").is_none(),
        "手动导出不能带旧的手机原生段"
    );
    assert!(manual.get("androidPrefsBase64").is_none());
    for key in ["pluginFiles", "tvboxFiles", "novelFiles"] {
        assert!(manual[key].is_object(), "{key} 必须是对象，旧版 iOS 才能解码");
    }
    let state_json = std::fs::read_to_string(&t.store.state_path).unwrap();
    assert!(!state_json.contains("remoteCarryover"), "透传数据不再持久化");

    let mut fresh = phone_archive(json!({}));
    fresh["defaultsPlistBase64"] = json!("TkVX");
    let with_remote = sync_round(&mut t.store, Some(&fresh), None);
    assert_eq!(
        with_remote.upload["defaultsPlistBase64"],
        json!("TkVX"),
        "同一轮 GET 的原生段原样带上"
    );
    assert!(with_remote.upload.get("androidPrefsBase64").is_none());
    let without_remote = sync_round(&mut t.store, None, None);
    assert!(
        without_remote.upload.get("defaultsPlistBase64").is_none(),
        "云端没有文件时省略原生段"
    );
}

#[test]
fn exported_collections_keep_remote_entries_and_unknown_fields() {
    let mut t = temp_store("passthru");
    t.store.state.subscriptions = vec![sub("mine", "本机")];
    let foreign = json!({ "id": "ebook.x", "enabled": true, "bundleText": bundle_text_of_type("ebook.x", "1", "ebook") });
    let remote = phone_archive(json!({
        "pluginBundles": [foreign, { "id": "p1", "bundleText": bundle_text("p1", "1"), "futureField": 7 }],
        "cmsSites": [{ "key": "c1", "name": "C1", "api": "https://c1/api", "categories": [1, 2] }],
        "tgChannels": [{ "username": "AV16899", "title": "精选剧场", "subscribers": "88K" }],
        "legadoReplaceRulesJson": "[{\"name\":\"r1\"}]",
        "homePrefs": { "homeFolders": [{ "id": "empty", "name": "空", "sourceKeys": [] }] },
        "music": { "lxSources": [{ "id": "lx1", "name": "LX", "script": "s", "enabled": true, "addedAtMs": 1,
            "sources": { "kw": {} }, "homepage": "https://lx", "description": "d" }] }
    }));
    let first = sync_round(&mut t.store, Some(&remote), None);
    let p = &first.upload["portable"];
    let ids = |key: &str, id: &str| -> Vec<String> {
        p[key]
            .as_array()
            .unwrap()
            .iter()
            .map(|v| v[id].as_str().unwrap_or("").to_string())
            .collect()
    };
    assert_eq!(
        ids("pluginBundles", "id"),
        vec!["p1", "ebook.x"],
        "桌面不支持的插件也要原样带上"
    );
    assert_eq!(p["pluginBundles"][0]["futureField"], json!(7));
    assert_eq!(
        p["cmsSites"][0]["categories"],
        json!([1, 2]),
        "已移除的远端 cmsSites 未知段原样透传"
    );
    assert_eq!(t.store.state.tg_channels.len(), 1);
    assert_eq!(t.store.state.tg_channels[0].username, "AV16899");
    assert_eq!(t.store.state.tg_channels[0].title, "精选剧场");
    assert_eq!(
        p["tgChannels"][0]["subscribers"],
        json!("88K"),
        "TG 频道未知远端字段原样保留"
    );
    assert_eq!(
        p["legadoReplaceRulesJson"],
        json!("[{\"name\":\"r1\"}]"),
        "桌面未建模的顶层便携段原样透传"
    );
    assert_eq!(p["homePrefs"]["homeFolders"][0]["id"], json!("empty"));
    let lx = &p["music"]["lxSources"][0];
    assert_eq!(
        (lx["homepage"].as_str(), lx["sources"].is_object()),
        (Some("https://lx"), true)
    );

    let second = sync_round(&mut t.store, Some(&first.upload), Some(&first.base));
    assert!(
        second.upload["portable"].get("configTombstones").is_none(),
        "透传条目不能被当成本机删除"
    );
    assert_eq!(
        second.upload["portable"]["pluginBundles"]
            .as_array()
            .unwrap()
            .len(),
        2
    );
}

#[test]
fn tg_channels_three_way_sync_case_insensitive_id_and_tombstones() {
    use crate::telegram::models::TgChannel;

    let mut t = temp_store("tg_sync");
    let mut local_ch = TgChannel::new("AV16899");
    local_ch.title = "短剧精选".into();
    local_ch.is_adult = false;
    local_ch.ad_block = true;
    t.store.state.tg_channels = vec![local_ch, TgChannel::new("DramaDaily")];

    let remote = phone_archive(json!({
        "tgChannels": [
            { "username": "av16899", "title": "短剧精选", "isAdult": true, "adBlock": true },
            { "username": "PhoneOnly", "title": "手机频道", "isAdult": false, "adBlock": false }
        ]
    }));
    let first = sync_round(&mut t.store, Some(&remote), None);
    assert_eq!(
        t.store.state.tg_channels.len(),
        3,
        "大小写不同的同一频道 username 不能翻倍"
    );
    let av = t
        .store
        .state
        .tg_channels
        .iter()
        .find(|c| c.username.eq_ignore_ascii_case("av16899"))
        .unwrap();
    assert!(av.is_adult, "无基线首次合并取远端 isAdult");

    // 桌面删除 DramaDaily 并修改 av16899 的 adBlock -> false
    t.store
        .state
        .tg_channels
        .retain(|c| !c.username.eq_ignore_ascii_case("dramadaily"));
    t.store
        .state
        .tg_channels
        .iter_mut()
        .find(|c| c.username.eq_ignore_ascii_case("av16899"))
        .unwrap()
        .ad_block = false;

    let second = sync_round(&mut t.store, Some(&first.upload), Some(&first.base));
    assert!(t
        .store
        .state
        .tg_channels
        .iter()
        .all(|c| !c.username.eq_ignore_ascii_case("dramadaily")));
    assert!(
        second.upload["portable"]["configTombstones"]["tgChannels"]["dramadaily"].is_i64(),
        "删除频道需写入小写 username 墓碑"
    );
    let av_uploaded = second.upload["portable"]["tgChannels"]
        .as_array()
        .unwrap()
        .iter()
        .find(|v| {
            v["username"]
                .as_str()
                .unwrap_or("")
                .eq_ignore_ascii_case("av16899")
        })
        .unwrap();
    assert_eq!(av_uploaded["adBlock"], json!(false));
}

#[test]
fn plugin_cookies_carry_expires_ms() {
    let mut t = temp_store("cookie");
    let remote =
        phone_archive(json!({ "pluginBundles": [{ "id": "p1", "bundleText": bundle_text("p1", "1") }] }));
    let first = sync_round(&mut t.store, Some(&remote), None);
    let cookie = StoredCookie {
        name: "sid".into(),
        value: "v".into(),
        domain: "example.com".into(),
        path: "/".into(),
        secure: true,
        expires_ms: Some(4_102_444_800_000),
    };
    save_plugin_cookies(&t.store.plugin_dir("p1"), &[cookie], true);
    let round = sync_round(&mut t.store, Some(&first.upload), Some(&first.base));
    let ck = &round.upload["portable"]["pluginBundles"][0]["cookies"][0];
    assert_eq!(
        ck["expiresMs"],
        json!(4_102_444_800_000_i64),
        "iOS PortableCookie 只读 expiresMs"
    );
    assert!(ck["expiresEpoch"].is_number());
    let phone = edit_portable(&round.upload, |p| {
        p["pluginBundles"][0]["cookies"] = json!([]);
    });
    let third = sync_round(&mut t.store, Some(&phone), Some(&round.base));
    assert!(
        third.upload["portable"].get("configTombstones").is_none(),
        "Cookie 不参与三方比较"
    );
}

#[test]
fn history_and_favorites_preserve_mobile_portable_sids_and_heal_doubled_remote() {
    use crate::models::{FavoriteMedia, WatchProgress};
    use base64::{engine::general_purpose::URL_SAFE_NO_PAD as B64_URL, Engine as _};

    let count = 168usize;
    let mut remote_prog = Vec::with_capacity(count);
    let mut remote_favs = Vec::with_capacity(count);
    for i in 0..count {
        let sid = match i % 3 {
            0 => format!("{}", 7_450_000_000_000u64 + i as u64), // 红果纯数字
            1 => format!("plugin:com.example.drama:{}", B64_URL.encode(format!("ep_{i}"))), // 插件 base64url
            _ => format!("cms:a1b2c3d4e5:{}", 1000 + i),         // 历史遗留 cms:
        };
        remote_prog.push(json!({
            "sid": sid,
            "title": format!("剧集 {i}"),
            "cover": format!("https://img.example/{i}.jpg"),
            "epIndex": 1,
            "ep": 2,
            "sec": 30.0,
            "dur": 120.0,
            "updatedAtMs": 1_750_000_000_000i64 + i as i64
        }));
        remote_favs.push(json!({
            "sid": sid,
            "title": format!("剧集 {i}"),
            "cover": format!("https://img.example/{i}.jpg"),
            "updatedAtMs": 1_750_000_000_000i64 + i as i64
        }));
    }

    let mut t = temp_store("sid_roundtrip_168");

    // 第 1 轮：手机 168 条同步到 PC，PC 写回云端的 sid 必须与手机便携格式完全一致
    let remote = phone_archive(json!({
        "progress": remote_prog,
        "favorites": remote_favs,
        "cmsSites": [{ "key": "a1b2c3d4e5", "name": "测试站", "api": "https://cms.example/api", "enabled": true }]
    }));
    let r1 = sync_round(&mut t.store, Some(&remote), None);
    assert_eq!(t.store.state.history.len(), count);
    assert_eq!(t.store.state.favorites.len(), count);
    let up_prog = r1.upload["portable"]["progress"].as_array().unwrap();
    let up_favs = r1.upload["portable"]["favorites"].as_array().unwrap();
    assert_eq!(up_prog.len(), count);
    assert_eq!(up_favs.len(), count);
    for item in up_prog.iter().chain(up_favs.iter()) {
        let sid = item["sid"].as_str().unwrap();
        assert!(
            crate::library::is_valid_portable_sid(sid),
            "PC 导出的 sid 必须是手机便携格式，不能泄漏桌面格式: {sid}"
        );
    }
    let cms_hist = t
        .store
        .state
        .history
        .iter()
        .find(|h| h.plugin_id == "a1b2c3d4e5")
        .unwrap();
    assert!(cms_hist.sid.starts_with("a1b2c3d4e5:"));

    // PC 本机新增的插件/红果/CMS 收藏与历史也要导出为手机便携格式
    t.store.state.favorites.push(FavoriteMedia {
        sid: "com.example.new:vid_88".into(),
        plugin_id: "com.example.new".into(),
        title: "PC新收藏".into(),
        cover: String::new(),
        updated_at_ms: 1_760_000_000_000,
    });
    t.store.state.history.push(WatchProgress {
        sid: "a1b2c3d4e5:9999".into(),
        plugin_id: "a1b2c3d4e5".into(),
        title: "PC新CMS进度".into(),
        cover: String::new(),
        ep_index: 0,
        ep: 1,
        sec: 10.0,
        dur: 60.0,
        updated_at_ms: 1_760_000_000_000,
        ep_title: None,
        ep_group: None,
    });
    let r2 = sync_round(&mut t.store, Some(&r1.upload), Some(&r1.base));
    let expected_new_plugin_sid = format!("plugin:com.example.new:{}", B64_URL.encode("vid_88"));
    assert!(r2.upload["portable"]["favorites"]
        .as_array()
        .unwrap()
        .iter()
        .any(|f| f["sid"] == json!(expected_new_plugin_sid)));
    assert!(r2.upload["portable"]["progress"]
        .as_array()
        .unwrap()
        .iter()
        .any(|p| p["sid"] == json!("cms:a1b2c3d4e5:9999")));

    // 场景 2：云端已被旧版 PC 翻倍成 336 条（168 便携 + 168 桌面泄漏格式），PC 同步后自愈回 168 并写删除墓碑治愈手机，且下一轮不误删
    let mut doubled_prog = remote_prog.clone();
    let mut doubled_favs = remote_favs.clone();
    for i in 0..count {
        let leaked = match i % 3 {
            0 => format!("com.iduanju.hongguo:{}", 7_450_000_000_000u64 + i as u64),
            1 => format!("com.example.drama:ep_{i}"),
            _ => format!("a1b2c3d4e5:{}", 1000 + i),
        };
        doubled_prog.push(json!({
            "sid": leaked,
            "title": format!("剧集 {i}"),
            "cover": "",
            "epIndex": 1,
            "ep": 2,
            "sec": 30.0,
            "dur": 120.0,
            "updatedAtMs": 1_750_000_000_000i64 + i as i64
        }));
        doubled_favs.push(json!({
            "sid": leaked,
            "title": format!("剧集 {i}"),
            "cover": "",
            "updatedAtMs": 1_750_000_000_000i64 + i as i64
        }));
    }
    assert_eq!(doubled_prog.len(), count * 2);
    assert_eq!(doubled_favs.len(), count * 2);
    let mut t_heal = temp_store("sid_heal_336");
    let doubled = phone_archive(json!({
        "progress": doubled_prog,
        "favorites": doubled_favs
    }));
    let healed = sync_round(&mut t_heal.store, Some(&doubled), None);
    assert_eq!(t_heal.store.state.history.len(), count);
    assert_eq!(t_heal.store.state.favorites.len(), count);
    assert_eq!(
        healed.upload["portable"]["progress"].as_array().unwrap().len(),
        count
    );
    assert_eq!(
        healed.upload["portable"]["favorites"].as_array().unwrap().len(),
        count
    );
    assert_eq!(
        healed.upload["portable"]["progressMeta"]["deleted"]
            .as_object()
            .unwrap()
            .len(),
        count,
        "应为 168 条泄漏的旧桌面 sid 写入删除墓碑"
    );
    assert_eq!(
        healed.upload["portable"]["favoritesMeta"]["deleted"]
            .as_object()
            .unwrap()
            .len(),
        count
    );

    // 下一轮用自愈后的归档再同步，不能被刚才写入的旧桌面 sid 墓碑误删
    let next = sync_round(&mut t_heal.store, Some(&healed.upload), Some(&healed.base));
    assert_eq!(t_heal.store.state.history.len(), count, "下一轮不能误删存活历史");
    assert_eq!(
        t_heal.store.state.favorites.len(),
        count,
        "下一轮不能误删存活收藏"
    );
    assert_eq!(
        next.upload["portable"]["favorites"].as_array().unwrap().len(),
        count
    );
}

#[test]
fn music_favorites_colon_ids_and_cross_platform_prefixes_do_not_double() {
    let mut t = temp_store("music_dedup_168");
    // PC 端已有 MusicFree、idj1 音乐插件、Navidrome、飞牛音乐收藏
    t.store.state.music_favorites = vec![
        MusicTrack {
            id: "s1".into(),
            plugin_id: "mf_src".into(),
            platform: "某音源".into(),
            title: "歌1".into(),
            artist: "歌手1".into(),
            ..Default::default()
        },
        MusicTrack {
            id: "p_song_1".into(),
            plugin_id: "com.music.demo".into(),
            platform: "演示音乐".into(),
            title: "歌2".into(),
            artist: "歌手2".into(),
            ..Default::default()
        },
        MusicTrack {
            id: "nav_1".into(),
            plugin_id: "nas_deadbeef".into(),
            platform: "Navidrome".into(),
            title: "歌3".into(),
            artist: "歌手3".into(),
            ..Default::default()
        },
        MusicTrack {
            id: "fn_1".into(),
            plugin_id: "nas_cafebabe".into(),
            platform: "飞牛音乐".into(),
            title: "歌4".into(),
            artist: "歌手4".into(),
            ..Default::default()
        },
    ];

    // 手机端同步同 4 首歌（带 mf:/plugin:/navidrome:/fnos: 前缀）+ 1 首 sourceTrackId 含冒号的歌
    let remote = phone_archive(json!({
        "music": {
            "favorites": [
                { "id": "mf:mf_src:s1", "source": "plugin", "sourceTrackId": "s1", "pluginId": "mf:mf_src",
                  "title": "歌1", "artist": "歌手1", "album": "", "coverURL": "", "durationSec": 200.0 },
                { "id": "plugin:com.music.demo:p_song_1", "source": "plugin", "sourceTrackId": "p_song_1", "pluginId": "com.music.demo",
                  "title": "歌2", "artist": "歌手2", "album": "", "coverURL": "", "durationSec": 210.0 },
                { "id": "navidrome:nav_1", "source": "navidrome", "sourceTrackId": "nav_1",
                  "title": "歌3", "artist": "歌手3", "album": "", "coverURL": "", "durationSec": 220.0 },
                { "id": "fnos:fn_1", "source": "fnos", "sourceTrackId": "fn_1",
                  "title": "歌4", "artist": "歌手4", "album": "", "coverURL": "", "durationSec": 230.0 },
                { "id": "mf:mf_src:qq:999", "source": "plugin", "sourceTrackId": "qq:999", "pluginId": "mf:mf_src",
                  "title": "含冒号歌", "artist": "歌手5", "album": "", "coverURL": "", "durationSec": 240.0 }
            ]
        }
    }));
    let r1 = sync_round(&mut t.store, Some(&remote), None);
    assert_eq!(
        t.store.state.music_favorites.len(),
        5,
        "跨端不同前缀不应导致音乐收藏翻倍"
    );
    let up_favs = r1.upload["portable"]["music"]["favorites"].as_array().unwrap();
    assert_eq!(up_favs.len(), 5, "sourceTrackId 含冒号与前缀差异均不得翻倍导出");
    assert!(up_favs.iter().any(|f| f["id"] == "mf:mf_src:qq:999"));

    // 再同步一轮仍保持 5 首
    let r2 = sync_round(&mut t.store, Some(&r1.upload), Some(&r1.base));
    assert_eq!(t.store.state.music_favorites.len(), 5);
    assert_eq!(
        r2.upload["portable"]["music"]["favorites"]
            .as_array()
            .unwrap()
            .len(),
        5
    );
}

#[test]
fn library_open_auto_cleans_preexisting_duplicates() {
    use crate::library::LibraryStore;
    use crate::models::{FavoriteMedia, WatchProgress};

    let t = temp_store("open_cleanup");
    let mkey = "a1b2c3d4e5".to_string();
    let mut store = LibraryStore::open(t.store.data_dir.clone()).unwrap();
    store.state.history = vec![
        WatchProgress {
            sid: format!("cms:{mkey}:77"),
            plugin_id: format!("cms:{mkey}"),
            title: "测试".into(),
            cover: String::new(),
            ep_index: 0,
            ep: 1,
            sec: 10.0,
            dur: 60.0,
            updated_at_ms: 100,
            ep_title: None,
            ep_group: None,
        },
        WatchProgress {
            sid: format!("{mkey}:77"),
            plugin_id: mkey.clone(),
            title: "测试".into(),
            cover: "https://img/1.jpg".into(),
            ep_index: 1,
            ep: 2,
            sec: 20.0,
            dur: 60.0,
            updated_at_ms: 200,
            ep_title: None,
            ep_group: None,
        },
    ];
    store.state.favorites = vec![
        FavoriteMedia {
            sid: "7451234567890".into(),
            plugin_id: String::new(),
            title: "红果剧".into(),
            cover: String::new(),
            updated_at_ms: 100,
        },
        FavoriteMedia {
            sid: "com.iduanju.hongguo:7451234567890".into(),
            plugin_id: "com.iduanju.hongguo".into(),
            title: "红果剧".into(),
            cover: "https://img/hg.jpg".into(),
            updated_at_ms: 200,
        },
    ];
    store.state.music_favorites = vec![
        MusicTrack {
            id: "s1".into(),
            plugin_id: "mf_1".into(),
            platform: "音源".into(),
            title: "歌".into(),
            artist: "人".into(),
            ..Default::default()
        },
        MusicTrack {
            id: "s1".into(),
            plugin_id: "mf:mf_1".into(),
            platform: "plugin".into(),
            title: "歌".into(),
            artist: "人".into(),
            ..Default::default()
        },
    ];
    store.save().unwrap();

    // 重新打开应自动去重并写回 state.json
    let reopened = LibraryStore::open(t.store.data_dir.clone()).unwrap();
    assert_eq!(reopened.state.history.len(), 1);
    assert_eq!(reopened.state.history[0].ep, 2);
    assert_eq!(reopened.state.history[0].plugin_id, mkey);
    assert_eq!(reopened.state.favorites.len(), 1);
    assert_eq!(reopened.state.favorites[0].cover, "https://img/hg.jpg");
    assert_eq!(reopened.state.music_favorites.len(), 1);
}

#[test]
fn music_local_playlists_export_in_ios_shape_and_sync_tombstones() {
    use crate::models::MusicPlaylist;

    let mut t = temp_store("music_playlists_v2");
    t.store.state.music_local_playlists = vec![MusicPlaylist {
        id: "pl-desktop-1".into(),
        plugin_id: "local".into(),
        plugin_name: "本机歌单".into(),
        name: "桌面收藏".into(),
        subtitle: "自建歌单 · 1 首".into(),
        cover: "https://img.example.com/c1.jpg".into(),
        track_count: 1,
        play_count_text: String::new(),
        is_subscribed: false,
        created_at_ms: 1_700_000_000_000,
        tracks: vec![desktop_track("0039MnYb0qxYhV")],
    }];

    let phone_pl = json!({
        "id": "pl-phone-1",
        "name": "手机歌单",
        "subtitle": "自建歌单 · 1 首",
        "createdAtMs": 1_700_000_001_000i64,
        "coverURL": "https://img.example.com/p1.jpg",
        "tracks": [{
            "id": "kugou:abc",
            "source": "kugou",
            "sourceTrackId": "abc",
            "title": "夜曲",
            "artist": "周杰伦",
            "album": "十一月的萧邦",
            "coverURL": "",
            "durationSec": 226.0,
            "streamURL": "https://x"
        }]
    });
    let remote = phone_archive(json!({ "music": { "playlists": [phone_pl] } }));
    let r1 = sync_round(&mut t.store, Some(&remote), None);

    // Local store now contains both Desktop + phone playlists
    assert_eq!(t.store.state.music_local_playlists.len(), 2);
    let exported_pls = r1.upload["portable"]["music"]["playlists"].as_array().unwrap();
    assert_eq!(exported_pls.len(), 2);
    for pl in exported_pls {
        assert!(pl["id"].is_string());
        assert!(pl["name"].is_string());
        assert!(pl["subtitle"].is_string());
        assert!(pl["createdAtMs"].is_i64());
        let tracks = pl["tracks"].as_array().unwrap();
        tracks.iter().for_each(assert_ios_track);
    }
    // Mobile track field `streamURL` preserved on round-trip
    let exported_phone = exported_pls.iter().find(|p| p["id"] == "pl-phone-1").unwrap();
    assert_eq!(exported_phone["tracks"][0]["streamURL"], json!("https://x"));

    // Idempotent second sync round: no duplicate playlists or tracks
    let r2 = sync_round(&mut t.store, Some(&r1.upload), Some(&r1.base));
    assert_eq!(t.store.state.music_local_playlists.len(), 2);
    assert_eq!(
        r2.upload["portable"]["music"]["playlists"]
            .as_array()
            .unwrap()
            .len(),
        2
    );

    // Deleting pl-phone-1 locally with tombstone removes it from next upload & emits deletedPlaylists
    t.store
        .state
        .music_local_playlists
        .retain(|p| p.id != "pl-phone-1");
    t.store
        .state
        .deleted_music_playlists
        .insert("pl-phone-1".into(), 1_700_000_050_000);
    let r3 = sync_round(&mut t.store, Some(&r2.upload), Some(&r2.base));
    let remaining = r3.upload["portable"]["music"]["playlists"].as_array().unwrap();
    assert_eq!(remaining.len(), 1);
    assert_eq!(remaining[0]["id"], json!("pl-desktop-1"));
    assert_eq!(
        r3.upload["portable"]["music"]["syncMeta"]["deletedPlaylists"]["pl-phone-1"],
        json!(1_700_000_050_000i64)
    );
}

/// 内置直连榜单/推荐歌单曲目（plugin_id = builtin:<源>，platform 是中文展示名）导出的便携源与跨端键
/// 仍按内置源算：否则安卓端那张「酷狗 TOP500」会被当成未知插件曲目。
#[test]
fn builtin_direct_track_exports_as_builtin_source() {
    let t = MusicTrack {
        id: "kugou:ABCDEF".into(),
        plugin_id: "builtin:kugou".into(),
        platform: "酷狗音乐".into(),
        title: "夜曲".into(),
        artist: "周杰伦".into(),
        duration_ms: 226_000,
        entitlement: "full".into(),
        ..Default::default()
    };
    let p = super::music::track_to_portable(&t);
    assert_eq!(p["source"], "kugou");
    assert_eq!(p["id"], "kugou:ABCDEF");
    assert_eq!(p["sourceTrackId"], "ABCDEF");
    assert_eq!(super::music::canonical_track_key(&t), "kugou:ABCDEF");

    // 插件曲目即使展示名里带「QQ音乐」也仍按插件源走（不能被误判成内置源）
    let plugin = MusicTrack {
        id: "0039MnYb0qxYhV".into(),
        plugin_id: "mf_demo".into(),
        platform: "QQ音乐".into(),
        title: "晴天".into(),
        artist: "周杰伦".into(),
        duration_ms: 269_000,
        entitlement: "full".into(),
        ..Default::default()
    };
    let pp = super::music::track_to_portable(&plugin);
    assert_eq!(pp["source"], "plugin");
    assert_eq!(pp["sourceTrackId"], "0039MnYb0qxYhV");
}
