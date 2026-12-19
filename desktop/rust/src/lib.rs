#![warn(clippy::await_holding_lock)]

pub mod cenc;
pub mod crypto_host;
pub mod hls_ad_filter;
pub mod html_host;
pub mod library;
pub mod maccms_tvbox;
pub mod models;
pub mod music_runtime;
pub mod net_proxy;
pub mod novel;
pub mod plugin_runtime;
pub mod proxy;
pub mod season_parser;
pub mod security;
pub mod settings_patch;
pub mod state;
pub mod sync;
pub mod telegram;
pub mod updater;

use crate::models::RpcResponse;
use crate::state::CoreEngine;
use once_cell::sync::OnceCell;
use std::ffi::{CStr, CString};
use std::os::raw::c_char;
use std::path::PathBuf;

static ENGINE: OnceCell<CoreEngine> = OnceCell::new();

fn to_c_string(s: String) -> *mut c_char {
    CString::new(s.replace('\0', ""))
        .unwrap_or_else(|_| CString::new("{\"ok\":false}").unwrap())
        .into_raw()
}

/// Initializes the global Rust core engine (idempotent). Returns JSON `RpcResponse`.
#[allow(clippy::not_unsafe_ptr_arg_deref)]
#[no_mangle]
pub extern "C" fn idj_init(data_dir_ptr: *const c_char) -> *mut c_char {
    let dir_str = if data_dir_ptr.is_null() {
        String::new()
    } else {
        unsafe { CStr::from_ptr(data_dir_ptr).to_string_lossy().into_owned() }
    };
    let dir = if dir_str.trim().is_empty() {
        std::env::temp_dir().join("iduanju_desktop")
    } else {
        PathBuf::from(dir_str)
    };

    if let Some(eng) = ENGINE.get() {
        return to_c_string(
            serde_json::to_string(&eng.invoke("core.status", serde_json::json!({}))).unwrap(),
        );
    }
    match CoreEngine::init(dir) {
        Ok(eng) => {
            let status = eng.invoke("core.status", serde_json::json!({}));
            let _ = ENGINE.set(eng);
            to_c_string(serde_json::to_string(&status).unwrap())
        }
        Err(e) => to_c_string(serde_json::to_string(&RpcResponse::fail("E_INIT", e)).unwrap()),
    }
}

/// Invokes a named RPC command on the Rust core engine and returns a heap-allocated UTF-8 JSON string.
/// Caller MUST release the returned string via `idj_free_string`.
#[allow(clippy::not_unsafe_ptr_arg_deref)]
#[no_mangle]
pub extern "C" fn idj_invoke(method_ptr: *const c_char, params_ptr: *const c_char) -> *mut c_char {
    let Some(eng) = ENGINE.get() else {
        return to_c_string(
            serde_json::to_string(&RpcResponse::fail("E_UNINIT", "Core 尚未初始化")).unwrap(),
        );
    };
    let method = if method_ptr.is_null() {
        String::new()
    } else {
        unsafe { CStr::from_ptr(method_ptr).to_string_lossy().into_owned() }
    };
    let params_str = if params_ptr.is_null() {
        "{}".to_string()
    } else {
        unsafe { CStr::from_ptr(params_ptr).to_string_lossy().into_owned() }
    };
    let params: serde_json::Value =
        serde_json::from_str(&params_str).unwrap_or_else(|_| serde_json::json!({}));
    let resp = eng.invoke(&method, params);
    to_c_string(serde_json::to_string(&resp).unwrap())
}

/// Returns the local HTTP media decryption proxy port (0 if uninitialized).
#[no_mangle]
pub extern "C" fn idj_proxy_port() -> u16 {
    ENGINE.get().map(|e| e.proxy.port).unwrap_or(0)
}

/// Frees any string returned by `idj_init` or `idj_invoke`.
#[allow(clippy::not_unsafe_ptr_arg_deref)]
#[no_mangle]
pub extern "C" fn idj_free_string(ptr: *mut c_char) {
    if !ptr.is_null() {
        unsafe {
            let _ = CString::from_raw(ptr);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn test_domain_policy_and_ssrf_block() {
        let policy = security::DomainPolicy::new(&["example.com".into(), "*.cdn.test".into()]);
        assert!(policy.allows_url("https://example.com/api"));
        assert!(policy.allows_url("https://img.cdn.test/a.jpg"));
        assert!(!policy.allows_url("https://evil.org/steal"));
        assert!(!policy.allows_url("http://127.0.0.1:8080/secret"));
        assert!(!policy.allows_url("http://192.168.1.1/admin"));
        assert!(!policy.allows_url("http://localhost/test"));

        assert_eq!(
            security::unauthorized_public_host(&policy, "https://api.mirror2026.invalid/v1"),
            Some("api.mirror2026.invalid".to_string())
        );
        assert_eq!(
            security::unauthorized_public_host(&policy, "https://example.com/api"),
            None
        );
        assert_eq!(
            security::unauthorized_public_host(&policy, "http://127.0.0.1/secret"),
            None
        );
        assert_eq!(
            security::unauthorized_public_host(&policy, "http://192.168.1.1/admin"),
            None
        );
        assert_eq!(
            security::unauthorized_public_host(&policy, "https://evil.org:8443/steal"),
            None
        );
        assert_eq!(
            security::DomainRule::suggested_wildcard("api.911bl2026.xyz").as_deref(),
            Some("*.911bl2026.xyz")
        );
        assert_eq!(security::DomainRule::suggested_wildcard("demo.pages.dev"), None);
        assert_eq!(
            security::DomainRule::suggested_wildcard("api.demo.pages.dev").as_deref(),
            Some("*.demo.pages.dev")
        );
    }

    #[test]
    fn test_crypto_and_m3u8() {
        let h = crypto_host::hash_bytes("sha256", b"iduanju").unwrap();
        assert_eq!(h.len(), 32);
        let key = b"0123456789abcdef";
        let iv = b"abcdef0123456789";
        let enc = crypto_host::aes_crypt(true, "cbc", key, Some(iv), b"hello pc", true).unwrap();
        let dec = crypto_host::aes_crypt(false, "cbc", key, Some(iv), &enc, true).unwrap();
        assert_eq!(dec, b"hello pc");

        let m3u8 = crypto_host::parse_m3u8(
            "#EXTM3U\n#EXTINF:4.0,\nseg1.ts\n#EXTINF:4.0,\nseg2.ts\n",
            "https://cdn.example.com/hls/index.m3u8",
        );
        assert_eq!(m3u8["segments"].as_array().unwrap().len(), 2);
        assert_eq!(m3u8["segments"][0]["url"], "https://cdn.example.com/hls/seg1.ts");

        // AES-GCM with AAD (Apple PluginCrypto parity)
        let gcm_iv = b"123456789012";
        let aad = b"auth-header";
        let ct = crypto_host::aes_crypt_aad(true, "gcm", key, Some(gcm_iv), b"secret-msg", true, Some(aad))
            .unwrap();
        let pt = crypto_host::aes_crypt_aad(false, "gcm", key, Some(gcm_iv), &ct, true, Some(aad)).unwrap();
        assert_eq!(pt, b"secret-msg");
        assert!(
            crypto_host::aes_crypt_aad(false, "gcm", key, Some(gcm_iv), &ct, true, Some(b"wrong-aad"))
                .is_err()
        );

        // PNG roUd chunk unwrapping (raw 0x00 and zlib 0x01)
        let make_roud_png = |payload: &[u8]| -> Vec<u8> {
            let mut png = vec![0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A];
            png.extend_from_slice(&(payload.len() as u32).to_be_bytes());
            png.extend_from_slice(b"roUd");
            png.extend_from_slice(payload);
            png.extend_from_slice(&[0u8; 4]); // CRC placeholder
            png
        };
        let raw_png = make_roud_png(b"\x00#EXTM3U\nseg.ts");
        assert_eq!(proxy::unwrap_roud_png(&raw_png, 1024), b"#EXTM3U\nseg.ts");

        use flate2::{write::ZlibEncoder, Compression};
        use std::io::Write;
        let mut enc_z = ZlibEncoder::new(Vec::new(), Compression::default());
        enc_z.write_all(b"#EXTM3U\ncompressed.ts").unwrap();
        let mut z_payload = vec![0x01u8];
        z_payload.extend_from_slice(&enc_z.finish().unwrap());
        let z_png = make_roud_png(&z_payload);
        assert_eq!(proxy::unwrap_roud_png(&z_png, 1024), b"#EXTM3U\ncompressed.ts");

        // Cover XOR transform
        let mut buf = b"hello world!".to_vec();
        proxy::apply_xor_transform(&mut buf, b"2019", Some(5));
        assert_ne!(&buf[..5], b"hello");
        assert_eq!(&buf[5..], b" world!");
        proxy::apply_xor_transform(&mut buf, b"2019", Some(5));
        assert_eq!(&buf, b"hello world!");

        // Playback SSRF guard
        assert!(!security::is_safe_playback_url(
            "http://127.0.0.1/stream.m3u8",
            true
        ));
        assert!(!security::is_safe_playback_url(
            "https://user:pass@cdn.example.com/a.mp4",
            true
        ));
        assert!(!security::is_safe_playback_url("https://1.1.1.1/a.mp4", true));
        assert!(security::is_safe_playback_url(
            "https://110.42.52.12/doapi/m3u8/x.m3u8",
            false
        ));
        assert!(!security::is_safe_playback_url("https://127.0.0.1/a.m3u8", false));
        assert!(!security::is_safe_playback_url(
            "https://192.168.1.2/a.m3u8",
            false
        ));
        assert!(!security::is_safe_playback_url("https://[::1]/a.m3u8", false));
        assert!(!security::is_safe_playback_url("file:///etc/passwd", false));

        // Parent-domain cookieShare matching (.qq.com shared from y.qq.com -> u.y.qq.com)
        let cookies = vec![plugin_runtime::StoredCookie {
            name: "qm_keyst".into(),
            value: "Q_H_L_token".into(),
            domain: ".qq.com".into(),
            path: "/".into(),
            secure: true,
            expires_ms: None,
        }];
        let share = vec![models::CookieShareRule {
            from: "y.qq.com".into(),
            to: vec!["api.example.test".into()],
            names: vec!["qm_keyst".into()],
        }];
        let target = url::Url::parse("https://api.example.test/v1").unwrap();
        let hdr = plugin_runtime::cookie_header_for_url(&cookies, &target, &share).unwrap();
        assert_eq!(hdr, "qm_keyst=Q_H_L_token");
    }

    #[test]
    fn test_idj1_quickjs_sandbox_end_to_end() {
        let tmp = std::env::temp_dir().join(format!("idj_test_{}", uuid::Uuid::new_v4().simple()));
        let eng = CoreEngine::init(tmp.clone()).unwrap();

        let archive = json!({
            "manifest": {
                "schema": 1,
                "id": "com.test.demo",
                "name": "测试影源",
                "version": "1.0.0",
                "author": { "name": "QA" },
                "type": "shortdrama",
                "adult": false,
                "minAppVersion": "1.5",
                "entry": "main.js",
                "permissions": { "http": ["example.com"], "storage": true },
                "capabilities": ["home", "detail", "play", "search"]
            },
            "files": {
                "main.js": r#"
                    export default {
                      async home() {
                        host.storage.set('seen', 'yes');
                        const doc = host.html.parse('<div class="item" data-id="42">测试剧集</div>');
                        const el = doc.selectFirst('.item');
                        const md5 = host.crypto.md5('ok');
                        return {
                          categories: [{ id: 'hot', name: '热门' }],
                          items: [{ id: el.attr('data-id'), title: el.text() + '_' + md5.slice(0, 4) }]
                        };
                      },
                      async detail(arg) {
                        return {
                          title: '测试剧集',
                          cover: '',
                          desc: '存储=' + host.storage.get('seen'),
                          lines: [{ name: '线路1', episodes: [{ id: 'ep1', name: '第1集' }] }]
                        };
                      },
                      async play() {
                        return { streams: [{ name: '1080P', url: 'https://example.com/v.mp4', format: 'mp4' }] };
                      }
                    };
                "#
            }
        });

        let install = eng.invoke("plugin.install_text", json!({ "text": archive.to_string() }));
        assert!(install.ok, "install failed: {:?}", install.error);

        let home = eng.invoke("plugin.home", json!({ "pluginId": "com.test.demo" }));
        assert!(home.ok, "home failed: {:?}", home.error);
        let items = home.data.unwrap()["items"].as_array().unwrap().clone();
        assert_eq!(items.len(), 1);
        assert!(items[0]["title"].as_str().unwrap().starts_with("测试剧集_"));

        let detail = eng.invoke(
            "plugin.detail",
            json!({ "pluginId": "com.test.demo", "id": "42" }),
        );
        assert!(detail.ok, "detail failed: {:?}", detail.error);
        assert_eq!(detail.data.unwrap()["desc"], "存储=yes");

        let play = eng.invoke(
            "plugin.play",
            json!({ "pluginId": "com.test.demo", "id": "42", "episodeId": "ep1", "line": "线路1" }),
        );
        assert!(play.ok, "play failed: {:?}", play.error);
        let play_data = play.data.unwrap();
        assert_eq!(play_data["streams"][0]["url"], "https://example.com/v.mp4");
        let proxied = play_data["streams"][0]["proxiedUrl"].as_str().unwrap_or("");
        assert!(
            proxied.starts_with("http://127.0.0.1:"),
            "expected local proxy URL for prebuffering, got {}",
            proxied
        );

        // Verify new AppSettings fields & homePrefs backup round-trip
        let upd = eng.invoke(
            "settings.update",
            json!({
                "darkMode": true,
                "danmakuFontSize": 22.0,
                "prebufferEpisodes": 3,
                "fontPreset": "bundled",
                "closeToTray": true,
                "onboardingCompleted": true,
                "homeSourceOrder": ["com.test.demo", "site.b"],
                "hiddenHomeSources": ["site.b"]
            }),
        );
        assert!(upd.ok, "settings.update failed: {:?}", upd.error);

        // Verify .idjbackup round-trip preserves homeOrder + hiddenHomeSources
        let bpath = tmp.join("test.idjbackup");
        let exp = eng.invoke("backup.export_file", json!({ "path": bpath.to_string_lossy() }));
        assert!(exp.ok);

        let tmp2 = std::env::temp_dir().join(format!("idj_test2_{}", uuid::Uuid::new_v4().simple()));
        let eng2 = CoreEngine::init(tmp2.clone()).unwrap();
        let imp = eng2.invoke("backup.import_file", json!({ "path": bpath.to_string_lossy() }));
        assert!(imp.ok);
        let s2 = eng2.invoke("settings.get", json!({})).data.unwrap();
        assert_eq!(s2["homeSourceOrder"], json!(["com.test.demo", "site.b"]));
        assert_eq!(s2["hiddenHomeSources"], json!(["site.b"]));

        // Verify proxy.clear_cache RPC responds cleanly
        assert!(eng.invoke("proxy.clear_cache", json!({})).ok);

        let _ = std::fs::remove_dir_all(tmp);
        let _ = std::fs::remove_dir_all(tmp2);
    }

    #[test]
    fn test_idj1_novel_plugin_end_to_end() {
        let tmp = std::env::temp_dir().join(format!("idj_novel_{}", uuid::Uuid::new_v4().simple()));
        let eng = CoreEngine::init(tmp.clone()).unwrap();

        let archive = json!({
            "manifest": {
                "schema": 1,
                "id": "com.test.novel",
                "name": "测试书源",
                "version": "1.0.0",
                "author": { "name": "QA" },
                "type": "novel",
                "adult": false,
                "minAppVersion": "1.6.50",
                "entry": "main.js",
                "permissions": { "http": ["books.example.com"], "media": ["cdn.example.com"] },
                "capabilities": ["home", "category", "search", "detail", "chapters", "content", "reviews", "paragraphComments", "audioPlay", "accountBookshelf", "accountSetBookshelf", "accountReportNovelProgress"]
            },
            "files": {
                "main.js": r#"
                    export default {
                      async home() {
                        return {
                          categories: [{ id: 'wuxia', name: '武侠', group: '分类' }],
                          items: [{ id: 'b1', title: '江湖行', author: '某人', tags: ['武侠'], status: 'ongoing', chapterCount: 2 }]
                        };
                      },
                      async category(a) { return { items: [{ id: 'b1', title: '江湖行' }], page: a.page, hasMore: false }; },
                      async search(a) { return { items: [{ id: 'b1', title: '江湖行', author: '某人' }], page: a.page, hasMore: false }; },
                      async detail(a) {
                        return {
                          id: a.id, title: '江湖行', author: '某人', desc: '一部长篇武侠小说。',
                          status: 'ongoing', wordCount: '12000', score: '9.1',
                          tags: ['武侠', '连载'], chapterCount: 2, latestChapter: '第二章 夜雨',
                          supportsAudio: true
                        };
                      },
                      async chapters(a) {
                        return {
                          chapters: [
                            { id: 'c1', title: '第一章 出山', index: 0, isVip: false, wordCount: 800 },
                            { id: 'c2', title: '第二章 夜雨', index: 1, isVip: true }
                          ],
                          hasMore: false
                        };
                      },
                      async content(a) {
                        return {
                          title: '第一章 出山',
                          paragraphs: [
                            { index: 0, text: '少年提剑下山。', commentCount: 2 },
                            { index: 1, text: '风很冷。' }
                          ],
                          authorNote: '求收藏'
                        };
                      },
                      async reviews() { return { items: [{ id: 'r1', author: '书友', content: '好看', likes: 3, createdAtMs: 1700000000000 }], hasMore: false }; },
                      async paragraphComments(a) {
                        return { items: [{ id: 'p1', author: '路过的', content: '这句好', likes: 1 }], hasMore: false };
                      },
                      async accountBookshelf() {
                        return {
                          groups: [{ id: 'g1', name: '在读', count: 1 }],
                          items: [{
                            id: 'b1', title: '江湖行', author: '某人', groupId: 'g1', groupName: '在读',
                            pinned: true, chapterId: 'c2', chapterIndex: 1, progressRatio: 0.5,
                            addedAtMs: 1700000000000, updatedAtMs: 1700000100000, readAtMs: 1700000100000
                          }],
                          hasMore: false
                        };
                      },
                      async accountSetBookshelf(a) { return { ok: true, message: a.inShelf ? '已加入云端书架' : '已移出云端书架' }; },
                      async accountReportNovelProgress(a) { return { ok: true, message: '第' + (a.chapterIndex + 1) + '章已同步' }; },
                      async audioPlay(a) {
                        return {
                          url: 'https://cdn.example.com/tts/' + a.chapterId + '.m4a',
                          headers: { 'Referer': 'https://books.example.com/' },
                          format: 'm4a', durationMs: 123000,
                          tones: [{ id: 't1', name: '男声' }, { id: 't2', name: '女声' }]
                        };
                      }
                    };
                "#
            }
        });

        let install = eng.invoke("plugin.install_text", json!({ "text": archive.to_string() }));
        assert!(install.ok, "install failed: {:?}", install.error);

        // Type-gated capability check: removing `chapters` must be rejected at install time.
        let mut bad = archive.clone();
        bad["manifest"]["capabilities"] = json!(["detail", "content"]);
        let rejected = eng.invoke("plugin.install_text", json!({ "text": bad.to_string() }));
        assert!(!rejected.ok, "novel plugin without `chapters` must be rejected");

        let home = eng.invoke("novel.home", json!({ "pluginId": "com.test.novel" }));
        assert!(home.ok, "novel.home failed: {:?}", home.error);
        let home = home.data.unwrap();
        assert_eq!(home["categories"][0]["name"], "武侠");
        assert_eq!(home["items"][0]["title"], "江湖行");

        let cat = eng.invoke(
            "novel.category",
            json!({ "pluginId": "com.test.novel", "categoryId": "wuxia", "page": 1 }),
        );
        assert!(cat.ok, "novel.category failed: {:?}", cat.error);
        assert_eq!(cat.data.unwrap()["items"][0]["id"], "b1");

        let search = eng.invoke(
            "novel.search",
            json!({ "pluginId": "com.test.novel", "keyword": "江湖", "page": 1 }),
        );
        assert!(search.ok, "novel.search failed: {:?}", search.error);
        assert_eq!(search.data.unwrap()["hasMore"], json!(false));

        let detail = eng.invoke(
            "novel.detail",
            json!({ "pluginId": "com.test.novel", "bookId": "b1" }),
        );
        assert!(detail.ok, "novel.detail failed: {:?}", detail.error);
        let detail = detail.data.unwrap();
        assert_eq!(detail["title"], "江湖行");
        assert_eq!(detail["status"], "连载中");
        assert_eq!(detail["chapterCount"], json!(2));
        assert_eq!(detail["supportsAudio"], json!(true));

        let chapters = eng.invoke(
            "novel.chapters",
            json!({ "pluginId": "com.test.novel", "bookId": "b1" }),
        );
        assert!(chapters.ok, "novel.chapters failed: {:?}", chapters.error);
        let chapters = chapters.data.unwrap();
        assert_eq!(chapters["chapters"][1]["id"], "c2");
        assert_eq!(chapters["chapters"][1]["isVip"], json!(true));

        let content = eng.invoke(
            "novel.content",
            json!({ "pluginId": "com.test.novel", "bookId": "b1", "chapterId": "c1" }),
        );
        assert!(content.ok, "novel.content failed: {:?}", content.error);
        let content = content.data.unwrap();
        assert_eq!(content["paragraphs"][0]["text"], "少年提剑下山。");
        assert_eq!(content["paragraphs"][0]["commentCount"], json!(2));
        assert_eq!(content["authorNote"], "求收藏");

        // 章节正文落地到 data_dir/novels，重复打开不再走插件；clear_cache 能按插件清掉。
        let cache_dir = tmp.join("novels");
        let cached = std::fs::read_dir(&cache_dir)
            .map(|it| {
                it.flatten()
                    .filter(|e| e.path().extension().and_then(|x| x.to_str()) == Some("json"))
                    .count()
            })
            .unwrap_or(0);
        assert_eq!(cached, 1, "one chapter body should be cached once");
        let again = eng.invoke(
            "novel.content",
            json!({ "pluginId": "com.test.novel", "bookId": "b1", "chapterId": "c1" }),
        );
        assert!(again.ok);
        assert_eq!(again.data.unwrap()["paragraphs"][0]["text"], "少年提剑下山。");
        let cleared = eng.invoke("novel.clear_cache", json!({ "pluginId": "com.test.novel" }));
        assert!(cleared.ok, "novel.clear_cache failed: {:?}", cleared.error);
        assert_eq!(cleared.data.unwrap()["removed"], json!(1));
        let left = std::fs::read_dir(&cache_dir)
            .map(|it| {
                it.flatten()
                    .filter(|e| e.path().extension().and_then(|x| x.to_str()) == Some("json"))
                    .count()
            })
            .unwrap_or(0);
        assert_eq!(left, 0, "clear_cache must remove plugin cache files");

        let reviews = eng.invoke(
            "novel.reviews",
            json!({ "pluginId": "com.test.novel", "bookId": "b1", "page": 1 }),
        );
        assert!(reviews.ok, "novel.reviews failed: {:?}", reviews.error);
        assert_eq!(reviews.data.unwrap()["items"][0]["content"], "好看");

        let comments = eng.invoke(
            "novel.paragraph_comments",
            json!({
                "pluginId": "com.test.novel", "bookId": "b1", "chapterId": "c1", "paraIndex": 0
            }),
        );
        assert!(
            comments.ok,
            "novel.paragraph_comments failed: {:?}",
            comments.error
        );
        assert_eq!(comments.data.unwrap()["items"][0]["id"], "p1");

        // Cloud shelf + progress reporting
        let shelf = eng.invoke(
            "novel.bookshelf",
            json!({ "pluginId": "com.test.novel", "page": 1 }),
        );
        assert!(shelf.ok, "novel.bookshelf failed: {:?}", shelf.error);
        let shelf = shelf.data.unwrap();
        assert_eq!(shelf["groups"][0]["name"], "在读");
        assert_eq!(shelf["items"][0]["chapterId"], "c2");
        assert_eq!(shelf["items"][0]["pinned"], json!(true));

        let set = eng.invoke(
            "novel.set_bookshelf",
            json!({ "pluginId": "com.test.novel", "bookId": "b1", "inShelf": false }),
        );
        assert!(set.ok, "novel.set_bookshelf failed: {:?}", set.error);
        assert_eq!(set.data.unwrap()["ok"], json!(true));

        let audio = eng.invoke(
            "novel.audio",
            json!({
                "pluginId": "com.test.novel", "bookId": "b1", "chapterId": "c1", "toneId": "t2"
            }),
        );
        assert!(audio.ok, "novel.audio failed: {:?}", audio.error);
        let audio = audio.data.unwrap();
        assert_eq!(audio["url"], "https://cdn.example.com/tts/c1.m4a");
        assert_eq!(audio["format"], "m4a");
        assert_eq!(audio["durationMs"], json!(123000));
        assert_eq!(audio["tones"].as_array().unwrap().len(), 2);
        assert_eq!(audio["headers"]["Referer"], "https://books.example.com/");

        let report = eng.invoke(
            "novel.report_progress",
            json!({
                "pluginId": "com.test.novel", "bookId": "b1", "chapterId": "c2", "chapterIndex": 1,
                "progressRatio": 0.42, "readAtMs": 1700000200000i64
            }),
        );
        assert!(report.ok, "novel.report_progress failed: {:?}", report.error);
        // Plugin-reported ok=false must surface as an error, never a silent success.
        assert_eq!(report.data.unwrap()["message"], "第2章已同步");

        let _ = std::fs::remove_dir_all(tmp);
    }

    #[test]
    fn test_novel_shelf_upsert_merge_and_persist() {
        let tmp = std::env::temp_dir().join(format!("idj_novel_shelf_{}", uuid::Uuid::new_v4().simple()));
        let eng = CoreEngine::init(tmp.clone()).unwrap();
        let up = |idx: i64, ratio: f64, at: i64| {
            json!({
                "pluginId": "com.test.novel", "bookId": "b1", "title": "江湖行", "author": "某人",
                "chapterId": format!("c{}", idx + 1), "chapterIndex": idx, "chapterTitle": format!("第{}章", idx + 1),
                "chapterCount": 3, "progressRatio": ratio, "updatedAtMs": at
            })
        };
        assert!(eng.invoke("novel.shelf_upsert", up(0, 0.1, 1_700_000_000_000)).ok);
        assert!(eng.invoke("novel.shelf_upsert", up(1, 0.5, 1_700_000_100_000)).ok);
        let list = eng.invoke("novel.shelf", json!({})).data.unwrap();
        let rows = list.as_array().unwrap().clone();
        assert_eq!(rows.len(), 1, "same plugin+book must merge into one shelf row");
        assert_eq!(rows[0]["chapterIndex"], json!(1));
        assert_eq!(rows[0]["chapterCount"], json!(3));
        // Rejects rows that would be unopenable.
        assert!(
            !eng.invoke(
                "novel.shelf_upsert",
                json!({ "pluginId": "com.test.novel", "bookId": "", "title": "x" })
            )
            .ok
        );

        drop(eng);
        let eng2 = CoreEngine::init(tmp.clone()).unwrap();
        let again = eng2.invoke("novel.shelf", json!({})).data.unwrap();
        assert_eq!(again.as_array().unwrap().len(), 1, "shelf must survive a restart");
        assert_eq!(again[0]["chapterIndex"], json!(1));

        let removed = eng2.invoke(
            "novel.shelf_remove",
            json!({ "pluginId": "com.test.novel", "bookId": "b1" }),
        );
        assert!(removed.ok);
        assert_eq!(removed.data.unwrap()["removed"], json!(true));
        assert!(eng2
            .invoke("novel.shelf", json!({}))
            .data
            .unwrap()
            .as_array()
            .unwrap()
            .is_empty());
        let _ = std::fs::remove_dir_all(tmp);
    }

    #[test]
    fn test_musicfree_sandbox() {
    fn test_m3u_and_musicfree_sandbox() {
        let m3u = "#EXTM3U\n#EXTINF:-1 group-title=\"央视\" tvg-logo=\"https://a/1.png\",CCTV-4K\nhttps://live.example.com/cctv4k.m3u8\n";
        let chs = maccms_tvbox::parse_m3u(m3u);
        assert_eq!(chs.len(), 1);
        assert_eq!(chs[0].group, "央视");
        assert_eq!(chs[0].name, "CCTV-4K");

        // Xiuguo multi-repo `pingtai` JSON with relative addresses
        let pingtai = r#"{
            "pingtai": [
                {"address": "jsonkawayi.txt", "xinimg": "http://cdn.example/k.jpg", "Number": "89", "title": "卡哇伊"},
                {"address": "jsonkawayi.txt", "Number": "10", "title": "重复"},
                {"address": "https://other.example/live.txt", "Number": 0, "title": "外部源"}
            ]
        }"#;
        let (sites, lives) =
            maccms_tvbox::parse_tvbox_json_with_base(pingtai, Some("http://api.hclyz.com:81/mf/json.txt"))
                .unwrap();
        assert!(sites.is_empty());
        assert_eq!(lives.len(), 2);
        assert_eq!(lives[0].0, "卡哇伊 (89)");
        assert_eq!(lives[0].1, "http://api.hclyz.com:81/mf/jsonkawayi.txt");
        assert_eq!(lives[1].0, "外部源");
        assert_eq!(lives[1].1, "https://other.example/live.txt");

        // Xiuguo `zhubo` JSON + TVBox TXT `#genre#` live channel parsing
        let zhubo = r#"{"zhubo":[{"address":"http://live.example/a.flv#http://live.example/b.flv","img":"https://img.example/1.jpg","title":"熙熙儿"}]}"#;
        let zchs = maccms_tvbox::parse_live_channels(zhubo);
        assert_eq!(zchs.len(), 1);
        assert_eq!(zchs[0].name, "熙熙儿");
        assert_eq!(zchs[0].url, "http://live.example/a.flv");
        assert_eq!(zchs[0].logo.as_deref(), Some("https://img.example/1.jpg"));

        let txt_live = "央视_pw,#genre#\nCCTV1,http://a.example/1.m3u8$线路1#http://a.example/2.m3u8\n";
        let tchs = maccms_tvbox::parse_live_channels(txt_live);
        assert_eq!(tchs.len(), 1);
        assert_eq!(tchs[0].group, "央视");
        assert_eq!(tchs[0].name, "CCTV1");
        assert_eq!(tchs[0].url, "http://a.example/1.m3u8");

        let depot = maccms_tvbox::extract_tvbox_depot_urls(
            r#"{"urls":[{"name":"子仓","url":"sub/a.json"}]}"#,
            Some("https://tv.example/dir/depot.json"),
        );
        assert_eq!(
            depot,
            vec![(
                "子仓".to_string(),
                "https://tv.example/dir/sub/a.json".to_string()
            )]
        );

        let tmp = std::env::temp_dir().join(format!("idj_mf_{}", uuid::Uuid::new_v4().simple()));
        let eng = CoreEngine::init(tmp.clone()).unwrap();
        let imp_zhubo = eng.invoke(
            "tvbox.import_json",
            json!({ "content": zhubo, "name": "秀果测试" }),
        );
        assert!(imp_zhubo.ok, "zhubo import failed: {:?}", imp_zhubo.error);
        assert_eq!(imp_zhubo.data.unwrap()["addedLives"], json!(1));
        let snap_live = eng.invoke("library.snapshot", json!({})).data.unwrap()["liveSources"]
            .as_array()
            .unwrap()
            .clone();
        assert_eq!(snap_live.len(), 1);
        assert_eq!(snap_live[0]["name"], "秀果测试");
        assert_eq!(snap_live[0]["channels"].as_array().unwrap().len(), 1);
        let mf_js = r#"
            module.exports = {
              platform: "测试音乐源",
              version: "1.2.0",
              author: "QA",
              async search(query) {
                return { isEnd: true, data: [{ id: "t1", title: query + " - Live", artist: "Tester", album: "Demo", duration: 240 }] };
              },
              async getMediaSource(track) {
                return { url: "https://audio.example.com/" + track.id + ".flac" };
              }
            };
        "#;
        let inst = eng.invoke(
            "music.import_script",
            json!({ "script": mf_js, "protocol": "musicfree" }),
        );
        assert!(inst.ok, "mf import failed: {:?}", inst.error);
        let search = eng.invoke("music.search", json!({ "query": "富士山下" }));
        assert!(search.ok, "mf search failed: {:?}", search.error);
        let tracks = search.data.unwrap()["tracks"].as_array().unwrap().clone();
        assert_eq!(tracks.len(), 1);
        assert_eq!(tracks[0]["title"], "富士山下 - Live");
        let _ = std::fs::remove_dir_all(tmp);
    }

    #[test]
    fn test_cookie_import_parent_domain_and_json() {
        let tmp = std::env::temp_dir().join(format!("idj_ck_{}", uuid::Uuid::new_v4().simple()));
        std::fs::create_dir_all(&tmp).unwrap();

        // Raw Cookie header on y.qq.com must promote to .qq.com so u.y.qq.com receives it
        let n = plugin_runtime::import_raw_cookies(
            &tmp,
            "https://y.qq.com/portal/profile.html",
            "Cookie: uin=12345; qm_keyst=Q_H_L_abc",
            &["y.qq.com".into(), "u.y.qq.com".into()],
        )
        .unwrap();
        assert_eq!(n, 2);
        let jar = plugin_runtime::load_plugin_cookies(&tmp);
        let api_url = url::Url::parse("https://u.y.qq.com/cgi-bin/musicu.fcg").unwrap();
        let hdr = plugin_runtime::cookie_header_for_url(&jar, &api_url, &[]).unwrap();
        assert!(
            hdr.contains("qm_keyst=Q_H_L_abc"),
            "expected sibling domain match: {hdr}"
        );

        // JSON array export from Cookie-Editor
        let json_ck =
            r#"[{"name":"MUSIC_U","value":"token_163","domain":".music.163.com","path":"/","secure":true}]"#;
        let n2 = plugin_runtime::import_raw_cookies(&tmp, "https://music.163.com/", json_ck, &[]).unwrap();
        assert_eq!(n2, 1);
        let jar2 = plugin_runtime::load_plugin_cookies(&tmp);
        let wy_url = url::Url::parse("https://interface.music.163.com/api/v1").unwrap();
        let hdr2 = plugin_runtime::cookie_header_for_url(&jar2, &wy_url, &[]).unwrap();
        assert!(
            hdr2.contains("MUSIC_U=token_163"),
            "expected 163 cookie match: {hdr2}"
        );

        let _ = std::fs::remove_dir_all(tmp);
    }

    #[test]
    fn test_mobile_idjbackup_raw_deflate_and_legacy_zlib_interop() {
        use flate2::{
            write::{DeflateEncoder, ZlibEncoder},
            Compression,
        };
        use std::io::{Read, Write};

        let tmp = std::env::temp_dir().join(format!("idj_bk_mob_{}", uuid::Uuid::new_v4().simple()));
        let eng = CoreEngine::init(tmp.clone()).unwrap();

        // Construct an EXACT iOS/Android `.idjbackup` (IDJB\x01 + RFC 1951 raw deflate, Double createdAt,
        // `pluginSubscriptions`, `homeHidden`, `nasConfigs` with Emby + fnOS, mobile `MusicTrackItem` favorites)
        let mobile_archive = json!({
            "magic": "idjbackup-v1",
            "version": 1,
            "createdAt": 786240000.0,
            "appVersion": "1.0.3",
            "defaultsPlistBase64": "YnBsaXN0MDA=",
            "portable": {
                "pluginSubscriptions": [{ "url": "https://example.com/sub.json", "name": "精选订阅" }],
                "homePrefs": {
                    "homeOrder": ["com.a", "com.b"],
                    "homeHidden": ["com.b"],
                    "enableCMS": true
                },
                "music": {
                    "nasConfigs": [
                        { "id": "n1", "kind": "emby", "name": "客厅 Emby", "serverURL": "https://emby.home.local:8096", "username": "u", "password": "p", "enabled": true },
                        { "id": "n2", "kind": "fnos", "name": "飞牛 NAS", "serverURL": "http://192.168.1.9:5666", "username": "admin", "password": "pw", "enabled": true }
                    ],
                    "favorites": [
                        { "id": "netease:1001", "source": "netease", "sourceId": "1001", "title": "夜曲", "artist": "周杰伦", "album": "十一月的萧邦", "coverURL": "https://img.example.com/1.jpg", "durationSec": 226.0, "qualityLabel": "FLAC" }
                    ]
                }
            }
        });
        let raw_json = serde_json::to_vec(&mobile_archive).unwrap();
        let mut enc = DeflateEncoder::new(Vec::new(), Compression::default());
        enc.write_all(&raw_json).unwrap();
        let mut raw_deflate_blob = b"IDJB\x01".to_vec();
        raw_deflate_blob.extend_from_slice(&enc.finish().unwrap());

        let bk_file = tmp.join("mobile_raw_deflate.idjbackup");
        std::fs::write(&bk_file, &raw_deflate_blob).unwrap();
        let imp = eng.invoke("backup.import_file", json!({ "path": bk_file.to_string_lossy() }));
        assert!(
            imp.ok,
            "mobile raw-deflate .idjbackup must import cleanly: {:?}",
            imp.error
        );
        let snap = eng.invoke("library.snapshot", json!({})).data.unwrap();
        assert_eq!(snap["subscriptions"].as_array().unwrap().len(), 1);
        assert_eq!(snap["musicPlugins"].as_array().unwrap().len(), 2);
        assert_eq!(snap["musicFavorites"].as_array().unwrap().len(), 1);
        assert_eq!(snap["musicFavorites"][0]["title"], "夜曲");
        assert_eq!(snap["settings"]["hiddenHomeSources"], json!(["com.b"]));

        // Verify PC export uses RFC 1951 raw deflate + Double `createdAt` (iOS JSONDecoder compatible!)
        let exp_file = tmp.join("pc_export.idjbackup");
        assert!(
            eng.invoke(
                "backup.export_file",
                json!({ "path": exp_file.to_string_lossy() })
            )
            .ok
        );
        let exported = std::fs::read(&exp_file).unwrap();
        assert!(exported.starts_with(b"IDJB\x01"));
        let mut dec_buf = Vec::new();
        flate2::read::DeflateDecoder::new(&exported[5..])
            .read_to_end(&mut dec_buf)
            .unwrap();
        let exported_json: serde_json::Value = serde_json::from_slice(&dec_buf).unwrap();
        assert!(
            exported_json["createdAt"].is_f64(),
            "createdAt must be Apple reference Double"
        );
        // 手动导出拿不到同一轮同步的云端归档，不能把导入时的旧 iOS 原生段带出去
        assert!(exported_json.get("defaultsPlistBase64").is_none());
        assert_eq!(
            exported_json["portable"]["music"]["nasConfigs"]
                .as_array()
                .unwrap()
                .len(),
            2
        );

        // Also verify legacy v1.0.3 Zlib-framed PC backup still imports cleanly via fallback!
        let mut zenc = ZlibEncoder::new(Vec::new(), Compression::default());
        zenc.write_all(&raw_json).unwrap();
        let mut zlib_blob = b"IDJB\x01".to_vec();
        zlib_blob.extend_from_slice(&zenc.finish().unwrap());
        let legacy_file = tmp.join("legacy_zlib.idjbackup");
        std::fs::write(&legacy_file, &zlib_blob).unwrap();
        assert!(
            eng.invoke(
                "backup.import_file",
                json!({ "path": legacy_file.to_string_lossy() })
            )
            .ok
        );

        let _ = std::fs::remove_dir_all(tmp);
    }

    #[test]
    fn test_desktop_first_export_carries_ios_required_sections() {
        use flate2::read::DeflateDecoder;
        use std::io::Read;

        let tmp = std::env::temp_dir().join(format!("idj_bk_first_{}", uuid::Uuid::new_v4().simple()));
        let eng = CoreEngine::init(tmp.clone()).unwrap();
        let path = tmp.join("desktop_first.idjbackup");
        assert!(
            eng.invoke("backup.export_file", json!({ "path": path.to_string_lossy() }))
                .ok
        );

        let exported = std::fs::read(&path).unwrap();
        assert!(exported.starts_with(b"IDJB\x01"));
        let mut buf = Vec::new();
        DeflateDecoder::new(&exported[5..]).read_to_end(&mut buf).unwrap();
        let v: serde_json::Value = serde_json::from_slice(&buf).unwrap();

        // A desktop-first backup has no peer carryover to inherit these from, and iOS
        // `AppBackup.Archive` declares them non-optional, so they must be emitted as empty objects.
        for key in ["pluginFiles", "tvboxFiles", "novelFiles"] {
            assert!(
                v.get(key).map(|x| x.is_object()).unwrap_or(false),
                "{key} must be an empty object so iOS can decode a desktop-first archive"
            );
        }

        let _ = std::fs::remove_dir_all(tmp);
    }

    #[test]
    fn test_detail_blocks_and_is_home_category() {
        let tmp = std::env::temp_dir().join(format!("idj_blocks_{}", uuid::Uuid::new_v4().simple()));
        let eng = CoreEngine::init(tmp.clone()).unwrap();

        let archive = json!({
            "manifest": {
                "schema": 1,
                "id": "com.test.richblocks",
                "name": "图文视频测试源",
                "version": "1.0.0",
                "author": { "name": "QA" },
                "type": "video",
                "adult": false,
                "minAppVersion": "1.0.0",
                "entry": "main.js",
                "permissions": { "http": ["example.com"], "media": ["example.com"] },
                "capabilities": ["home", "detail", "play"]
            },
            "files": {
                "main.js": r#"
                    export default {
                      async home() {
                        return {
                          categories: [
                            { id: 'home', name: '首页', isHome: true },
                            { id: 'hot', name: '热门' }
                          ],
                          items: [{ id: 'p1', title: '测试图文', cover: 'https://example.com/c.jpg' }]
                        };
                      },
                      async detail({ id, page = 1, cursor }) {
                      async detail({ id }) {
                        if (id === 'col1') {
                          if (page === 1) {
                            const items = [];
                            for (let i = 1; i <= 150; i++) {
                              items.push({ id: `p${i}`, title: `子条目 ${i}`, cover: 'https://example.com/c.jpg' });
                            }
                            items.splice(1, 0, { id: 'p1', title: '子条目1重复' });
                            return {
                              title: '专题合集',
                              mode: 'list',
                              total: 281,
                              hasMore: true,
                              nextCursor: 'cur_p2',
                              items
                            };
                          }
                          return {
                            title: '专题合集',
                            mode: 'list',
                            total: 281,
                            hasMore: false,
                            items: [
                              { id: `p151_${cursor || 'none'}`, title: '第二页条目' }
                              { id: 'p1', title: '子条目一', cover: 'https://example.com/c.jpg' },
                              { id: 'p1', title: '子条目一重复' },
                              { id: 'p2', title: '子条目二' }
                            ]
                          };
                        }
                        return {
                          title: '测试图文',
                          cover: 'https://example.com/c.jpg',
                          blocks: [
                            { type: 'text', text: '章节小标题', style: 'heading' },
                            { type: 'text', text: '第一段\n第二行' },
                            { type: 'image', url: 'https://example.com/1.jpg', caption: '图1' },
                            { type: 'image', url: 'https://unlisted.invalid/x.jpg' },
                            { type: 'video', url: 'https://example.com/v.m3u8', format: 'hls', poster: 'https://example.com/p.jpg', caption: '视频1' },
                            { type: 'video', url: 'http://127.0.0.1/local.mp4' }
                          ]
                        };
                      },
                      async play() { return { streams: [] }; }
                    };
                "#
            }
        });

        let install = eng.invoke("plugin.install_text", json!({ "text": archive.to_string() }));
        assert!(install.ok, "install failed: {:?}", install.error);

        let home = eng.invoke("plugin.home", json!({ "pluginId": "com.test.richblocks" }));
        assert!(home.ok, "home failed: {:?}", home.error);
        let cats = home.data.unwrap()["categories"].as_array().unwrap().clone();
        assert_eq!(cats[0]["isHome"], true);
        assert_eq!(cats[1]["isHome"], false);

        let detail = eng.invoke(
            "plugin.detail",
            json!({ "pluginId": "com.test.richblocks", "id": "p1" }),
        );
        assert!(detail.ok, "detail failed: {:?}", detail.error);
        let blocks = detail.data.unwrap()["blocks"].as_array().unwrap().clone();
        assert_eq!(
            blocks.len(),
            4,
            "disallowed domain image and local video must be skipped: {:?}",
            blocks
        );
        assert_eq!(blocks[0]["type"], "text");
        assert_eq!(blocks[0]["style"], "heading");
        assert_eq!(blocks[1]["text"], "第一段\n第二行");
        assert_eq!(blocks[2]["type"], "image");
        assert_eq!(blocks[2]["caption"], "图1");
        assert_eq!(blocks[3]["type"], "video");
        assert_eq!(blocks[3]["format"], "hls");
        assert!(blocks[3]["proxiedUrl"]
            .as_str()
            .unwrap_or("")
            .starts_with("http://127.0.0.1:"));

        let list_detail = eng.invoke(
            "plugin.detail",
            json!({ "pluginId": "com.test.richblocks", "id": "col1" }),
        );
        assert!(list_detail.ok, "list detail failed: {:?}", list_detail.error);
        let list_data = list_detail.data.unwrap();
        let nested = list_data["nestedItems"].as_array().unwrap().clone();
        assert_eq!(
            nested.len(),
            150,
            "must keep >120 unique items and dedupe duplicates"
        );
        let nested = list_detail.data.unwrap()["nestedItems"]
            .as_array()
            .unwrap()
            .clone();
        assert_eq!(nested.len(), 2, "duplicate nested items must be deduped");
        assert_eq!(nested[0]["id"], "p1");
        assert_eq!(nested[149]["id"], "p150");
        assert_eq!(list_data["nestedHasMore"], true);
        assert_eq!(list_data["nestedTotal"], 281);
        assert_eq!(list_data["nestedNextPage"], 2);
        assert_eq!(list_data["nestedNextCursor"], "cur_p2");
        assert_eq!(list_data["episodeLabel"], "共 281 部作品");

        let list_page2 = eng.invoke(
            "plugin.detail",
            json!({ "pluginId": "com.test.richblocks", "id": "col1", "page": 2, "cursor": "cur_p2" }),
        );
        assert!(list_page2.ok, "list detail page 2 failed: {:?}", list_page2.error);
        let p2_data = list_page2.data.unwrap();
        let p2_nested = p2_data["nestedItems"].as_array().unwrap().clone();
        assert_eq!(p2_nested.len(), 1);
        assert_eq!(p2_nested[0]["id"], "p151_cur_p2");
        assert_eq!(p2_data["nestedHasMore"], false);
        assert_eq!(p2_data["nestedTotal"], 281);
        assert_eq!(nested[1]["id"], "p2");

        let _ = std::fs::remove_dir_all(tmp);
    }

    #[test]
    fn account_sync_with_cover_url_does_not_deadlock_and_preserves_metadata() {
        let tmp = std::env::temp_dir().join(format!(
            "idj_core_sync_test_{}",
            chrono::Utc::now().timestamp_nanos_opt().unwrap_or(2)
        ));
        let eng = CoreEngine::init(tmp.clone()).expect("init core");
        let archive = json!({
            "manifest": {
                "schema": 1,
                "id": "com.test.syncdeadlock",
                "name": "SyncTest",
                "version": "1.0.0",
                "author": { "name": "QA" },
                "type": "shortdrama",
                "adult": false,
                "minAppVersion": "1.0.0",
                "entry": "main.js",
                "permissions": {
                    "http": ["example.com"],
                    "media": ["img.example.com"],
                    "login": true
                },
                "capabilities": ["home", "category", "detail", "play", "accountHistory", "accountFavorites"]
            },
            "files": {
                "main.js": r#"
                    export default {
                        async home() { return { categories: [], items: [] }; },
                        async category() { return { items: [], hasMore: false }; },
                        async detail() { return { title: "x", lines: [] }; },
                        async play() { return { streams: [] }; },
                        async accountHistory() {
                            return {
                                items: [
                                    {
                                        seriesId: "745001",
                                        title: "745001",
                                        cover: "",
                                        episodeNumber: 5,
                                        positionMs: 12000,
                                        durationMs: 60000,
                                        updatedAtMs: 2000000
                                    },
                                    {
                                        seriesId: "745002",
                                        title: "有封面的剧",
                                        cover: "https://img.example.com/poster.jpg",
                                        episodeNumber: 2,
                                        positionMs: 5000,
                                        durationMs: 60000,
                                        updatedAtMs: 2000001
                                    }
                                ]
                            };
                        },
                        async accountFavorites() {
                            return {
                                items: [
                                    {
                                        id: "745002",
                                        title: "有封面的剧",
                                        cover: "https://img.example.com/fav.jpg",
                                        updatedAtMs: 2000002
                                    }
                                ]
                            };
                        }
                    };
                "#
            }
        });
        let inst = eng.invoke("plugin.install_text", json!({ "text": archive.to_string() }));
        assert!(inst.ok, "install failed: {:?}", inst.error);
        // Seed local history for 745001 with real title + cover at an older timestamp.
        assert!(
            eng.invoke(
                "history.upsert",
                json!({
                    "sid": "com.test.syncdeadlock:745001",
                    "pluginId": "com.test.syncdeadlock",
                    "title": "本地已解析的真实剧名",
                    "cover": "https://img.example.com/local.jpg",
                    "epIndex": 1,
                    "ep": 2,
                    "sec": 3.0,
                    "dur": 60.0,
                    "updatedAtMs": 1000000
                })
            )
            .ok
        );

        // Must return cleanly without RwLock deadlock even when cover URLs are valid HTTP(S).
        let sync = eng.invoke(
            "plugin.account_sync",
            json!({ "pluginId": "com.test.syncdeadlock" }),
        );
        assert!(sync.ok, "account_sync failed: {:?}", sync.error);

        let snap = eng.invoke("library.snapshot", json!({})).data.unwrap();
        let hist = snap["history"].as_array().unwrap();
        let h1 = hist
            .iter()
            .find(|h| h["sid"] == "com.test.syncdeadlock:745001")
            .expect("745001 present");
        assert_eq!(h1["ep"], 5, "newer episode progress must be adopted");
        assert_eq!(
            h1["title"], "本地已解析的真实剧名",
            "placeholder numeric title must not overwrite real local title"
        );
        assert_eq!(
            h1["cover"], "https://img.example.com/local.jpg",
            "empty cloud cover must not wipe local cover"
        );
        let h2 = hist
            .iter()
            .find(|h| h["sid"] == "com.test.syncdeadlock:745002")
            .expect("745002 present");
        assert_eq!(h2["title"], "有封面的剧");
        assert!(!h2["cover"].as_str().unwrap_or("").is_empty());

        let _ = std::fs::remove_dir_all(tmp);
    }

    #[test]
    fn account_sync_zero_timestamps_preserve_local_newest_and_cloud_order() {
        let tmp = std::env::temp_dir().join(format!("idj-zero-ts-test-{}", uuid::Uuid::new_v4()));
        let eng = CoreEngine::init(tmp.clone()).expect("init core");
        let archive = json!({
            "manifest": {
                "schema": 1,
                "id": "com.test.zerots",
                "name": "无时间戳历史测试源",
                "version": "1.0.0",
                "author": { "name": "QA" },
                "type": "shortdrama",
                "adult": false,
                "minAppVersion": "1.0.0",
                "entry": "main.js",
                "permissions": {
                    "http": ["example.com"],
                    "media": ["img.example.com"],
                    "login": true
                },
                "capabilities": ["home", "category", "detail", "play", "accountHistory"]
            },
            "files": {
                "main.js": r#"
                    export default {
                        async home() { return { categories: [], items: [] }; },
                        async category() { return { items: [], hasMore: false }; },
                        async detail() { return { title: "x", lines: [] }; },
                        async play() { return { streams: [] }; },
                        async accountHistory() {
                            return {
                                items: [
                                    { seriesId: "8001", title: "云端第1新", cover: "", episodeNumber: 3, positionMs: 5000, durationMs: 60000, updatedAtMs: 0 },
                                    { seriesId: "8002", title: "云端第2", cover: "", episodeNumber: 1, positionMs: 2000, durationMs: 60000, updatedAtMs: 0 },
                                    { seriesId: "8003", title: "云端最老", cover: "", episodeNumber: 1, positionMs: 1000, durationMs: 60000 }
                                ]
                            };
                        }
                    };
                "#
            }
        });
        assert!(
            eng.invoke("plugin.install_text", json!({ "text": archive.to_string() }))
                .ok
        );
        assert!(
            eng.invoke(
                "history.upsert",
                json!({
                    "sid": "com.test.zerots:9999",
                    "pluginId": "com.test.zerots",
                    "title": "本机刚看的剧",
                    "cover": "",
                    "epIndex": 0,
                    "ep": 1,
                    "sec": 12.0,
                    "dur": 60.0,
                    "updatedAtMs": 1_765_000_500_000_i64
                })
            )
            .ok
        );

        assert!(
            eng.invoke("plugin.account_sync", json!({ "pluginId": "com.test.zerots" }))
                .ok
        );
        let snap = eng.invoke("library.snapshot", json!({})).data.unwrap();
        let sids: Vec<&str> = snap["history"]
            .as_array()
            .unwrap()
            .iter()
            .filter_map(|h| h["sid"].as_str())
            .collect();
        assert_eq!(
            sids,
            vec![
                "com.test.zerots:9999",
                "com.test.zerots:8001",
                "com.test.zerots:8002",
                "com.test.zerots:8003"
            ]
        );
        let _ = std::fs::remove_dir_all(tmp);
    }

    #[test]
    fn account_sync_after_clear_preserves_episodes_and_report_progress_updates_note() {
        let tmp = std::env::temp_dir().join(format!("idj-report-prog-test-{}", uuid::Uuid::new_v4()));
        let eng = CoreEngine::init(tmp.clone()).expect("init core");
        let archive = json!({
            "manifest": {
                "schema": 1,
                "id": "com.test.hgsync",
                "name": "进度回传测试源",
                "version": "1.0.0",
                "author": { "name": "QA" },
                "type": "shortdrama",
                "adult": false,
                "minAppVersion": "1.0.0",
                "entry": "main.js",
                "permissions": {
                    "http": ["example.com"],
                    "media": ["img.example.com"],
                    "storage": true,
                    "login": true
                },
                "capabilities": ["home", "category", "detail", "play", "accountProfile", "accountHistory", "accountReportProgress"]
            },
            "files": {
                "main.js": r#"
                    export default {
                        async home() { return { categories: [], items: [] }; },
                        async category() { return { items: [], hasMore: false }; },
                        async detail() { return { title: "x", lines: [] }; },
                        async play() { return { streams: [] }; },
                        async accountProfile() {
                            return { loggedIn: true, id: "10001", nickname: "测试号", avatar: "", subtitle: "已登录" };
                        },
                        async accountHistory() {
                            return {
                                items: [
                                    { seriesId: "71001", title: "剧甲", cover: "", episodeNumber: 36, positionMs: 18000, durationMs: 60000, updatedAtMs: 1765000800000 },
                                    { seriesId: "71002", title: "剧乙", cover: "", episodeNumber: "47", positionMs: "25000", durationMs: "60000", updatedAtMs: "1765000500000" }
                                ]
                            };
                        },
                        async accountReportProgress(arg) {
                            host.storage.set("lastReport", JSON.stringify(arg));
                            if (arg && arg.seriesId === "71002" && arg.episodeId === "99047" && arg.episodeNumber === 47 && arg.accumulatedMs >= 1000) {
                                return { ok: true, message: "已同步第 47 集到红果" };
                            }
                            return { ok: false, message: "参数不完整" };
                        }
                    };
                "#
            }
        });
        assert!(
            eng.invoke("plugin.install_text", json!({ "text": archive.to_string() }))
                .ok
        );
        assert!(
            eng.invoke("plugin.account_profile", json!({ "pluginId": "com.test.hgsync" }))
                .ok
        );

        // Clear local history and resync: exact episode numbers must be restored (never reset to 1)
        assert!(eng.invoke("history.clear", json!({})).ok);
        assert!(
            eng.invoke("plugin.account_sync", json!({ "pluginId": "com.test.hgsync" }))
                .ok
        );
        let snap = eng.invoke("library.snapshot", json!({})).data.unwrap();
        let hist = snap["history"].as_array().unwrap();
        assert_eq!(hist.len(), 2);
        assert_eq!(hist[0]["ep"], 36);
        assert_eq!(hist[0]["epTitle"], "第36集");
        assert_eq!(hist[1]["ep"], 47);
        assert_eq!(hist[1]["epTitle"], "第47集");

        // Report progress with accumulatedMs: returns ok=true and updates account profile lastSyncNote
        let rep = eng.invoke(
            "plugin.account_report_progress",
            json!({
                "pluginId": "com.test.hgsync",
                "seriesId": "71002",
                "episodeId": "99047",
                "episodeNumber": 47,
                "positionMs": 12000,
                "durationMs": 60000,
                "accumulatedMs": 8500
            }),
        );
        assert!(rep.ok);
        assert_eq!(rep.data.as_ref().unwrap()["ok"], json!(true));
        let snap2 = eng.invoke("library.snapshot", json!({})).data.unwrap();
        assert_eq!(
            snap2["accountProfiles"]["com.test.hgsync"]["lastSyncNote"],
            json!("已同步第 47 集到红果")
        );

        let _ = std::fs::remove_dir_all(tmp);
    }

    #[test]
    fn music_search_playlists_invokes_idj1_plugin_and_proxies_heic_covers() {
        let tmp = std::env::temp_dir().join(format!("idj_music_pl_search_{}", uuid::Uuid::new_v4()));
        let eng = state::CoreEngine::init(tmp.clone()).unwrap();
        let archive = json!({
            "manifest": {
                "schema": 1,
                "id": "com.test.musicpl",
                "name": "测试音乐源",
                "version": "1.0.0",
                "author": { "name": "test" },
                "type": "music",
                "adult": false,
                "minAppVersion": "1.0.0",
                "entry": "main.js",
                "permissions": {
                    "http": ["example.com"],
                    "media": ["p6-novel.byteimg.com", "img.example.com"],
                    "storage": false
                },
                "capabilities": ["play", "playlists", "searchPlaylists", "playlistDetail"]
            },
            "files": {
                "main.js": r#"
                    export default {
                        async play() { return { url: "https://img.example.com/a.mp3" }; },
                        async playlists() { return { items: [] }; },
                        async searchPlaylists({ keyword, limit }) {
                            return {
                                items: [
                                    {
                                        id: "pl-101",
                                        name: keyword + " 精选歌单",
                                        subtitle: "在线歌单 · 42 首",
                                        cover: "https://p6-novel.byteimg.com/origin/a~tplv-noop.heic",
                                        trackCount: 42,
                                        playCountText: "120万"
                                    }
                                ].slice(0, limit || 10)
                            };
                        },
                        async playlistDetail({ id }) {
                            return {
                                tracks: [
                                    { id: "t1", title: "晴天", artist: "周杰伦", album: "叶惠美", cover: "", duration: 269 }
                                ]
                            };
                        }
                    };
                "#
            }
        });
        assert!(
            eng.invoke("plugin.install_text", json!({ "text": archive.to_string() }))
                .ok
        );
        let res = eng.invoke(
            "music.search_playlists",
            json!({ "query": "周杰伦", "limit": 10 }),
        );
        assert!(res.ok, "music.search_playlists failed: {:?}", res.error);
        let data = res.data.unwrap();
        assert_eq!(data["onlineSources"], json!(1));
        let pls = data["playlists"].as_array().unwrap();
        assert_eq!(pls.len(), 1);
        assert_eq!(pls[0]["id"], json!("pl-101"));
        assert_eq!(pls[0]["name"], json!("周杰伦 精选歌单"));
        assert_eq!(pls[0]["trackCount"], json!(42));
        // HEIC cover from music playlist search must automatically route through local PNG proxy
        let cover = pls[0]["cover"].as_str().unwrap();
        assert!(
            cover.starts_with("http://127.0.0.1:"),
            "expected proxied cover URL for HEIC playlist cover, got: {cover}"
        );

        let det = eng.invoke(
            "music.playlist_detail",
            json!({ "pluginId": "com.test.musicpl", "id": "pl-101" }),
        );
        assert!(det.ok);
        assert_eq!(det.data.unwrap()["tracks"].as_array().unwrap().len(), 1);

        let _ = std::fs::remove_dir_all(tmp);
    }

    #[test]
    fn music_search_supports_pagination_fallback_keys_and_has_more() {
        let tmp = std::env::temp_dir().join(format!("idj_ms_pg_{}", uuid::Uuid::new_v4().simple()));
        let eng = CoreEngine::init(tmp.clone()).unwrap();

        // 0 enabled sources -> queriedSources: 0, hasMore: false
        let empty = eng.invoke("music.search", json!({ "query": "晴天" }));
        assert!(empty.ok);
        let empty_data = empty.data.unwrap();
        assert_eq!(empty_data["queriedSources"], json!(0));
        assert_eq!(empty_data["hasMore"], json!(false));
        assert_eq!(empty_data["tracks"].as_array().unwrap().len(), 0);
        assert_eq!(empty_data["items"].as_array().unwrap().len(), 0);

        // Install an idj1 music plugin that returns >20 songs under fallback `songs`/`list` keys
        let archive = json!({
            "manifest": {
                "schema": 1,
                "id": "com.test.musicsearch",
                "name": "分页搜歌插件",
                "version": "1.0.0",
                "author": { "name": "test" },
                "type": "music",
                "adult": false,
                "minAppVersion": "1.0.0",
                "entry": "main.js",
                "permissions": {
                    "http": ["example.com"],
                    "media": ["example.com"],
                    "storage": false
                },
                "capabilities": ["search", "play"]
            },
            "files": {
                "main.js": r#"
                    export default {
                        async play() { return { url: "https://example.com/a.mp3" }; },
                        async search({ keyword, page, limit }) {
                            if (page === 1) {
                                const songs = [];
                                for (let i = 1; i <= Math.min(limit, 35); i++) {
                                    songs.push({ id: "s" + i, title: keyword + " #" + i, artist: "Tester", duration: 200 });
                                }
                                return { songs, hasMore: true };
                            }
                            return {
                                list: [
                                    { id: "s36", title: keyword + " #36", artist: "Tester", duration: 210 }
                                ],
                                isEnd: true
                            };
                        }
                    };
                "#
            }
        });
        let inst = eng.invoke("plugin.install_text", json!({ "text": archive.to_string() }));
        assert!(inst.ok, "plugin.install_text failed: {:?}", inst.error);

        let p1 = eng.invoke("music.search", json!({ "query": "稻香", "page": 1, "limit": 50 }));
        assert!(p1.ok, "page 1 failed: {:?}", p1.error);
        let p1_data = p1.data.unwrap();
        assert_eq!(p1_data["queriedSources"], json!(1));
        assert_eq!(p1_data["hasMore"], json!(true));
        assert_eq!(p1_data["tracks"].as_array().unwrap().len(), 35);
        assert_eq!(p1_data["items"].as_array().unwrap().len(), 35);

        let p2 = eng.invoke("music.search", json!({ "query": "稻香", "page": 2, "limit": 50 }));
        assert!(p2.ok, "page 2 failed: {:?}", p2.error);
        let p2_data = p2.data.unwrap();
        assert_eq!(p2_data["hasMore"], json!(false));
        assert_eq!(p2_data["tracks"].as_array().unwrap().len(), 1);
        assert_eq!(p2_data["tracks"][0]["id"], json!("s36"));

        // Install a MusicFree plugin returning `isEnd: false` on page 1 and `isEnd: true` on page 2
        let mf_js = r#"
            module.exports = {
              platform: "MF分页源",
              version: "1.0.0",
              async search(query, page) {
                if (page === 1) {
                  return { isEnd: false, data: [{ id: "mf1", title: query + " MF1", artist: "MF", duration: 180 }] };
                }
                return { isEnd: true, data: [{ id: "mf2", title: query + " MF2", artist: "MF", duration: 185 }] };
              }
            };
        "#;
        assert!(
            eng.invoke(
                "music.import_script",
                json!({ "script": mf_js, "protocol": "musicfree" })
            )
            .ok
        );

        let multi_p1 = eng.invoke("music.search", json!({ "query": "稻香", "page": 1, "limit": 50 }));
        assert!(multi_p1.ok);
        let multi_p1_data = multi_p1.data.unwrap();
        assert_eq!(multi_p1_data["queriedSources"], json!(2));
        assert_eq!(multi_p1_data["hasMore"], json!(true));
        assert_eq!(multi_p1_data["tracks"].as_array().unwrap().len(), 36);

        let multi_p2 = eng.invoke("music.search", json!({ "query": "稻香", "page": 2, "limit": 50 }));
        assert!(multi_p2.ok);
        let multi_p2_data = multi_p2.data.unwrap();
        assert_eq!(multi_p2_data["hasMore"], json!(false));
        assert_eq!(multi_p2_data["tracks"].as_array().unwrap().len(), 2);

        let _ = std::fs::remove_dir_all(tmp);
    }

    #[test]
    fn live_plugin_detail_synthesizes_playable_line_without_detail_cap_and_when_detail_empty() {
        let tmp = std::env::temp_dir().join(format!("idj_live_detail_{}", uuid::Uuid::new_v4()));
        let eng = state::CoreEngine::init(tmp.clone()).unwrap();

        // 1) Detail-less type: "live" plugin (only home + play)
        let no_detail_live = json!({
            "manifest": {
                "schema": 1,
                "id": "com.test.tvlive",
                "name": "测试电视直播",
                "version": "1.0.0",
                "author": { "name": "test" },
                "type": "live",
                "adult": false,
                "minAppVersion": "1.0.0",
                "entry": "main.js",
                "permissions": {
                    "http": ["example.com"],
                    "media": ["live.example.com"],
                    "storage": false
                },
                "capabilities": ["home", "play"]
            },
            "files": {
                "main.js": r#"
                    export default {
                        async home() {
                            return {
                                categories: [{ id: "cctv", name: "央视" }],
                                items: [{ id: "cctv1", title: "CCTV-1 综合", cover: "https://live.example.com/cctv1.png" }]
                            };
                        },
                        async play({ id, episodeId }) {
                            return {
                                streams: [{ name: "高清", url: "https://live.example.com/" + (episodeId || id) + ".m3u8", format: "hls" }]
                            };
                        }
                    };
                "#
            }
        });
        assert!(
            eng.invoke(
                "plugin.install_text",
                json!({ "text": no_detail_live.to_string() })
            )
            .ok
        );

        let det = eng.invoke(
            "plugin.detail",
            json!({
                "pluginId": "com.test.tvlive",
                "id": "cctv1",
                "title": "CCTV-1 综合",
                "cover": "https://live.example.com/cctv1.png"
            }),
        );
        assert!(det.ok, "detail-less live plugin.detail failed: {:?}", det.error);
        let d = det.data.unwrap();
        assert_eq!(d["title"], json!("CCTV-1 综合"));
        assert_eq!(d["totalEps"], json!(1));
        assert_eq!(d["episodeLabel"], json!("直播"));
        let lines = d["lines"].as_array().unwrap();
        assert_eq!(lines.len(), 1);
        assert_eq!(lines[0]["name"], json!("直播频道"));
        let eps = lines[0]["episodes"].as_array().unwrap();
        assert_eq!(eps.len(), 1);
        assert_eq!(eps[0]["id"], json!("cctv1"));
        assert_eq!(eps[0]["name"], json!("CCTV-1 综合"));

        let play = eng.invoke(
            "plugin.play",
            json!({ "pluginId": "com.test.tvlive", "id": "cctv1", "episodeId": "cctv1", "line": "直播频道" }),
        );
        assert!(play.ok, "live plugin.play failed: {:?}", play.error);
        let streams = play.data.unwrap()["streams"].as_array().unwrap().clone();
        assert_eq!(streams.len(), 1);
        assert_eq!(streams[0]["format"], json!("hls"));

        // 2) Live plugin declaring "detail" cap that returns empty lines
        let empty_lines_live = json!({
            "manifest": {
                "schema": 1,
                "id": "com.test.tvlive.emptydetail",
                "name": "空线路直播",
                "version": "1.0.0",
                "author": { "name": "test" },
                "type": "live",
                "adult": false,
                "minAppVersion": "1.0.0",
                "entry": "main.js",
                "permissions": { "http": ["example.com"], "storage": false },
                "capabilities": ["detail", "play"]
            },
            "files": {
                "main.js": r#"
                    export default {
                        async detail({ id }) {
                            return { title: "CCTV-5 体育", desc: "体育频道", lines: [] };
                        },
                        async play({ id }) {
                            return { url: "https://live.example.com/" + id + ".m3u8" };
                        }
                    };
                "#
            }
        });
        assert!(
            eng.invoke(
                "plugin.install_text",
                json!({ "text": empty_lines_live.to_string() })
            )
            .ok
        );
        let det2 = eng.invoke(
            "plugin.detail",
            json!({ "pluginId": "com.test.tvlive.emptydetail", "id": "cctv5" }),
        );
        assert!(det2.ok, "empty-lines live plugin.detail failed: {:?}", det2.error);
        let d2 = det2.data.unwrap();
        assert_eq!(d2["title"], json!("CCTV-5 体育"));
        assert_eq!(d2["desc"], json!("体育频道"));
        assert_eq!(d2["lines"][0]["name"], json!("直播频道"));
        assert_eq!(d2["lines"][0]["episodes"][0]["id"], json!("cctv5"));
        assert_eq!(d2["lines"][0]["episodes"][0]["name"], json!("CCTV-5 体育"));

        let play2 = eng.invoke(
            "plugin.play",
            json!({ "pluginId": "com.test.tvlive.emptydetail", "id": "cctv5", "episodeId": "cctv5" }),
        );
        assert!(play2.ok, "single-url live play failed: {:?}", play2.error);
        assert_eq!(play2.data.unwrap()["streams"].as_array().unwrap().len(), 1);

        let _ = std::fs::remove_dir_all(tmp);
    }

    #[test]
    fn local_music_playlists_crud_clone_and_tombstone_persistence() {
        let tmp = std::env::temp_dir().join(format!("idj_local_pl_{}", uuid::Uuid::new_v4()));
        let eng = state::CoreEngine::init(tmp.clone()).unwrap();

        let track_a = json!({
            "id": "s1",
            "pluginId": "netease",
            "platform": "netease",
            "title": "晴天",
            "artist": "周杰伦",
            "album": "叶惠美",
            "cover": "https://img.example.com/a.jpg",
            "durationMs": 269000
        });
        let track_b = json!({
            "id": "s2",
            "pluginId": "netease",
            "platform": "netease",
            "title": "稻香",
            "artist": "周杰伦",
            "album": "魔杰座",
            "cover": "https://img.example.com/b.jpg",
            "durationMs": 223000
        });

        // Create with initial track
        let created = eng.invoke(
            "music.create_playlist",
            json!({ "name": "  深夜听歌  ", "track": track_a }),
        );
        assert!(created.ok, "create_playlist failed: {:?}", created.error);
        let cdata = created.data.unwrap();
        let pid = cdata["playlist"]["id"].as_str().unwrap().to_string();
        assert_eq!(cdata["playlist"]["name"], json!("深夜听歌"));
        assert_eq!(cdata["playlist"]["pluginId"], json!("local"));
        assert_eq!(cdata["playlist"]["trackCount"], json!(1));
        assert_eq!(cdata["playlist"]["cover"], json!("https://img.example.com/a.jpg"));

        // Rename
        let renamed = eng.invoke("music.rename_playlist", json!({ "id": pid, "name": "通勤精选" }));
        assert!(renamed.ok);
        assert_eq!(renamed.data.unwrap()["playlists"][0]["name"], json!("通勤精选"));

        // Add duplicate track (must dedup) + new track (must insert at front)
        let dup_add = eng.invoke(
            "music.add_track_to_playlist",
            json!({ "playlistId": pid, "track": track_a }),
        );
        assert!(dup_add.ok);
        let dup_data = dup_add.data.unwrap();
        assert_eq!(dup_data["added"], json!(false));
        assert_eq!(dup_data["playlists"][0]["trackCount"], json!(1));

        let add2 = eng.invoke(
            "music.add_track_to_playlist",
            json!({ "playlistId": pid, "track": track_b }),
        );
        assert!(add2.ok);
        let add2_data = add2.data.unwrap();
        assert_eq!(add2_data["added"], json!(true));
        assert_eq!(add2_data["playlists"][0]["trackCount"], json!(2));
        assert_eq!(add2_data["playlists"][0]["tracks"][0]["id"], json!("s2"));

        // Remove track
        let rem = eng.invoke(
            "music.remove_track_from_playlist",
            json!({ "playlistId": pid, "trackId": "s2" }),
        );
        assert!(rem.ok);
        let rem_data = rem.data.unwrap();
        assert_eq!(rem_data["removed"], json!(true));
        assert_eq!(rem_data["playlists"][0]["trackCount"], json!(1));
        assert_eq!(rem_data["playlists"][0]["tracks"][0]["id"], json!("s1"));

        // Clone online playlist with dedup
        let cloned = eng.invoke(
            "music.clone_playlist",
            json!({ "name": "热歌榜", "tracks": [track_a, track_a, track_b] }),
        );
        assert!(cloned.ok);
        let cl_data = cloned.data.unwrap();
        assert_eq!(cl_data["added"], json!(2));
        assert_eq!(cl_data["skipped"], json!(1));
        assert_eq!(cl_data["playlists"].as_array().unwrap().len(), 2);

        // Snapshot includes musicLocalPlaylists
        let snap = eng.invoke("library.snapshot", json!({})).data.unwrap();
        assert_eq!(snap["musicLocalPlaylists"].as_array().unwrap().len(), 2);

        // Delete first playlist & verify tombstone persists across restart
        let del = eng.invoke("music.delete_playlist", json!({ "id": pid }));
        assert!(del.ok);
        assert_eq!(del.data.unwrap()["playlists"].as_array().unwrap().len(), 1);

        let reopened = library::LibraryStore::open(tmp.clone()).unwrap();
        assert_eq!(reopened.state.music_local_playlists.len(), 1);
        assert_eq!(reopened.state.music_local_playlists[0].name, "热歌榜");
        assert!(
            reopened
                .state
                .deleted_music_playlists
                .get(&pid)
                .copied()
                .unwrap_or(0)
                > 0,
            "deleted playlist tombstone must persist in state.json"
        );

        let _ = std::fs::remove_dir_all(tmp);
    }
}
