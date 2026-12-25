use crate::crypto_host::{aes_crypt, decode_bytes, encode_bytes, gunzip_bytes, hash_bytes, hmac_bytes};
use crate::models::{LyricsResult, MusicPluginConfig, MusicResolveResult, MusicTrack, NasMusicConfig};
use crate::security::is_blocked_private_host;
use regex::Regex;
use rquickjs::{Context, Function, Runtime};
use serde_json::{json, Value};
use std::collections::HashMap;
use url::Url;

/// Parses MusicFree JS or `plugins.json` subscription, or LX Music custom JS header metadata.
pub fn parse_lx_header(script: &str, fallback_name: &str) -> (String, String, String, String) {
    let extract = |tag: &str| -> String {
        let pat = format!(r"(?i)@{}\s+([^\r\n\*]+)", tag);
        Regex::new(&pat)
            .ok()
            .and_then(|re| re.captures(script))
            .and_then(|c| c.get(1))
            .map(|m| m.as_str().trim().to_string())
            .unwrap_or_default()
    };
    let name = extract("name");
    (
        if name.is_empty() {
            fallback_name.to_string()
        } else {
            name
        },
        extract("version"),
        extract("author"),
        extract("description"),
    )
}

/// Evaluates a MusicFree CommonJS plugin in QuickJS with axios/crypto-js/cheerio-lite shims.
pub async fn invoke_musicfree(
    plugin: MusicPluginConfig,
    action: String,
    args: Value,
) -> Result<Value, String> {
    let rt_handle = tokio::runtime::Handle::current();
    tokio::task::spawn_blocking(move || {
        let client = crate::net_proxy::apply_proxy_policy(
            reqwest::Client::builder().timeout(std::time::Duration::from_secs(18)),
        )
        .build()
        .map_err(|e| e.to_string())?;

        let runtime = Runtime::new().map_err(|e| e.to_string())?;
        runtime.set_memory_limit(48 * 1024 * 1024);
        let ctx = Context::full(&runtime).map_err(|e| e.to_string())?;

        ctx.with(|ctx| -> Result<(), String> {
            let client_c = client.clone();
            let rt_c = rt_handle.clone();
            let http_fn = Function::new(ctx.clone(), move |req_json: String| -> String {
                let req_v: Value = serde_json::from_str(&req_json).unwrap_or(json!({}));
                let url = req_v.get("url").and_then(|v| v.as_str()).unwrap_or("").to_string();
                let Ok(parsed) = Url::parse(&url) else {
                    return json!({ "error": "invalid url" }).to_string();
                };
                if is_blocked_private_host(parsed.host_str().unwrap_or("")) {
                    return json!({ "error": "blocked private host" }).to_string();
                }
                let method = req_v
                    .get("method")
                    .and_then(|v| v.as_str())
                    .unwrap_or("GET")
                    .to_ascii_uppercase();
                let m = reqwest::Method::from_bytes(method.as_bytes()).unwrap_or(reqwest::Method::GET);
                let mut b = client_c.request(m, parsed);
                if let Some(hdrs) = req_v.get("headers").and_then(|v| v.as_object()) {
                    for (k, v) in hdrs {
                        b = b.header(k.as_str(), v.as_str().unwrap_or(&v.to_string()));
                    }
                }
                if let Some(params) = req_v.get("params").and_then(|v| v.as_object()) {
                    let pairs: Vec<(String, String)> = params
                        .iter()
                        .map(|(k, v)| (k.clone(), v.as_str().map(|s| s.to_string()).unwrap_or_else(|| v.to_string())))
                        .collect();
                    b = b.query(&pairs);
                }
                if let Some(data) = req_v.get("data") {
                    if data.is_string() {
                        b = b.body(data.as_str().unwrap_or("").to_string());
                    } else if !data.is_null() {
                        b = b.json(data);
                    }
                }
                rt_c.block_on(async move {
                    match b.send().await {
                        Ok(resp) => {
                            let status = resp.status().as_u16();
                            let mut headers = serde_json::Map::new();
                            for (k, v) in resp.headers() {
                                if let Ok(s) = v.to_str() {
                                    headers.insert(k.as_str().to_ascii_lowercase(), json!(s));
                                }
                            }
                            let bytes = resp.bytes().await.unwrap_or_default();
                            let text = String::from_utf8_lossy(&bytes).into_owned();
                            let data_val: Value = serde_json::from_str(&text).unwrap_or(json!(text));
                            json!({ "status": status, "headers": headers, "data": data_val }).to_string()
                        }
                        Err(e) => json!({ "error": e.to_string() }).to_string(),
                    }
                })
            })
            .map_err(|e| e.to_string())?;

            let crypto_fn = Function::new(ctx.clone(), move |op: String, payload: String| -> String {
                let v: Value = serde_json::from_str(&payload).unwrap_or(json!({}));
                let s = |k: &str| v.get(k).and_then(|x| x.as_str()).unwrap_or("");
                let res = match op.as_str() {
                    "md5" | "sha1" | "sha256" => hash_bytes(&op, s("data").as_bytes())
                        .and_then(|b| encode_bytes(&b, Some("hex"))),
                    "hmac" => hmac_bytes(s("alg"), s("key").as_bytes(), s("data").as_bytes())
                        .and_then(|b| encode_bytes(&b, Some("hex"))),
                    "aes" => {
                        let key = decode_bytes(s("key"), Some(s("keyEnc"))).unwrap_or_default();
                        let iv = if s("iv").is_empty() { None } else { decode_bytes(s("iv"), Some(s("ivEnc"))).ok() };
                        let data = decode_bytes(s("data"), Some(s("inEnc"))).unwrap_or_default();
                        aes_crypt(s("dir") == "enc", s("mode"), &key, iv.as_deref(), &data, true)
                            .and_then(|b| encode_bytes(&b, Some(s("outEnc"))))
                    }
                    "gunzip" => decode_bytes(s("data"), Some("base64"))
                        .and_then(|b| gunzip_bytes(&b))
                        .map(|b| String::from_utf8_lossy(&b).into_owned()),
                    _ => Err("unsupported".into()),
                };
                match res {
                    Ok(out) => json!({ "ok": true, "val": out }).to_string(),
                    Err(e) => json!({ "ok": false, "err": e }).to_string(),
                }
            })
            .map_err(|e| e.to_string())?;

            ctx.globals().set("__mf_http", http_fn).map_err(|e| e.to_string())?;
            ctx.globals().set("__mf_crypto", crypto_fn).map_err(|e| e.to_string())?;

            let shim = r#"
                const __axios = async function(cfg) {
                  const res = JSON.parse(__mf_http(JSON.stringify(cfg || {})));
                  if (res.error) throw new Error(res.error);
                  return res;
                };
                __axios.get = (url, cfg) => __axios(Object.assign({}, cfg || {}, { url, method: 'GET' }));
                __axios.post = (url, data, cfg) => __axios(Object.assign({}, cfg || {}, { url, data, method: 'POST' }));
                __axios.default = __axios;
                const __cryptoJs = {
                  MD5: (s) => ({ toString: () => JSON.parse(__mf_crypto('md5', JSON.stringify({ data: String(s) }))).val || '' }),
                  SHA1: (s) => ({ toString: () => JSON.parse(__mf_crypto('sha1', JSON.stringify({ data: String(s) }))).val || '' }),
                  SHA256: (s) => ({ toString: () => JSON.parse(__mf_crypto('sha256', JSON.stringify({ data: String(s) }))).val || '' }),
                  enc: { Utf8: { parse: (s) => String(s) }, Base64: { stringify: (s) => String(s) }, Hex: { stringify: (s) => String(s) } }
                };
                const module = { exports: {} };
                const exports = module.exports;
                function require(name) {
                  if (name === 'axios') return __axios;
                  if (name === 'crypto-js') return __cryptoJs;
                  if (name === 'he') return { decode: (s) => String(s || '') };
                  if (name === 'dayjs') return () => ({ format: () => '' });
                  return {};
                }
            "#;

            let full = format!(
                "{}\n{}\n;globalThis.__mf_mod = module.exports;",
                shim, plugin.script
            );
            let _: rquickjs::Value = ctx.eval(full.as_str()).map_err(|e| format!("MusicFree 加载失败：{}", e))?;

            let driver = format!(
                r#"
                globalThis.__mf_out = null;
                globalThis.__mf_err = null;
                (async function() {{
                  try {{
                    const m = globalThis.__mf_mod || {{}};
                    const a = {args};
                    let r = null;
                    if ({act} === 'inspect') {{
                      r = {{
                        platform: m.platform || m.name || '',
                        version: m.version || '1.0.0',
                        author: m.author || '',
                        capabilities: [
                          typeof m.search === 'function' ? 'search' : null,
                          typeof m.getMediaSource === 'function' ? 'mediaSource' : null,
                          typeof m.getLyric === 'function' ? 'lyric' : null,
                          typeof m.getTopLists === 'function' ? 'topLists' : null,
                          typeof m.getRecommendSheetTags === 'function' ? 'recommendSheets' : null,
                        ].filter(Boolean)
                      }};
                    }} else if ({act} === 'search' && typeof m.search === 'function') {{
                      const rawRes = await m.search(a.query || '', a.page || 1, a.type || 'music');
                      if (Array.isArray(rawRes)) {{
                        r = {{ data: rawRes, isEnd: false, hasExplicitIsEnd: false }};
                      }} else if (rawRes && typeof rawRes === 'object') {{
                        const data = Array.isArray(rawRes.data) ? rawRes.data
                          : (Array.isArray(rawRes.items) ? rawRes.items
                            : (Array.isArray(rawRes.songs) ? rawRes.songs
                              : (Array.isArray(rawRes.list) ? rawRes.list : [])));
                        const hasExplicitIsEnd = typeof rawRes.isEnd === 'boolean';
                        r = {{ data, isEnd: Boolean(rawRes.isEnd), hasExplicitIsEnd }};
                      }} else {{
                        r = {{ data: [], isEnd: true, hasExplicitIsEnd: true }};
                      }}
                    }} else if ({act} === 'mediaSource' && typeof m.getMediaSource === 'function') {{
                      r = await m.getMediaSource(a.track || {{}}, a.quality || 'high');
                    }} else if ({act} === 'lyric' && typeof m.getLyric === 'function') {{
                      r = await m.getLyric(a.track || {{}});
                    }} else if ({act} === 'topLists' && typeof m.getTopLists === 'function') {{
                      r = await m.getTopLists();
                    }} else if ({act} === 'chartBoards' && typeof m.getTopLists === 'function') {{
                      const g = await m.getTopLists();
                      const flat = [];
                      for (const grp of (Array.isArray(g) ? g : [])) {{
                        if (grp && Array.isArray(grp.data)) {{ for (const it of grp.data) flat.push(it); }}
                        else if (grp && (grp.id || grp.title)) flat.push(grp);
                      }}
                      r = {{ items: flat }};
                    }} else if ({act} === 'chartDetail' && typeof m.getTopListDetail === 'function') {{
                      const det = await m.getTopListDetail(a.board || {{}}, a.page || 1);
                      const tracks = Array.isArray(det && det.musicList) ? det.musicList
                        : (Array.isArray(det && det.data) ? det.data : (Array.isArray(det) ? det : []));
                      r = {{ board: (det && det.topListItem) || a.board || {{}}, tracks }};
                    }} else {{
                      throw new Error('插件不支持操作: ' + {act});
                    }}
                    globalThis.__mf_out = JSON.stringify(r === undefined ? null : r);
                  }} catch (e) {{
                    globalThis.__mf_err = String(e && e.message ? e.message : e);
                  }}
                }})();
                "#,
                act = serde_json::to_string(&action).unwrap(),
                args = serde_json::to_string(&args).unwrap()
            );
            let _: rquickjs::Value = ctx.eval(driver.as_str()).map_err(|e| e.to_string())?;
            Ok(())
        })?;

        while runtime.is_job_pending() {
            let _ = runtime.execute_pending_job();
        }

        ctx.with(|ctx| -> Result<Value, String> {
            let err_val: rquickjs::Value = ctx
                .globals()
                .get("__mf_err")
                .unwrap_or(rquickjs::Value::new_null(ctx.clone()));
            if let Some(es) = err_val.as_string().and_then(|s| s.to_string().ok()) {
                return Err(es);
            }
            let out_val: rquickjs::Value = ctx
                .globals()
                .get("__mf_out")
                .unwrap_or(rquickjs::Value::new_null(ctx.clone()));
            let os = out_val
                .as_string()
                .and_then(|s| s.to_string().ok())
                .unwrap_or_else(|| "null".to_string());
            serde_json::from_str(&os).map_err(|e| e.to_string())
        })
    })
    .await
    .map_err(|e| e.to_string())?
}

/// Fetches synced karaoke/LRC lyrics from free public LRCLIB as serverless fallback.
pub async fn fetch_lrclib_lyrics(title: &str, artist: &str) -> Result<LyricsResult, String> {
    let client = crate::net_proxy::apply_proxy_policy(
        reqwest::Client::builder()
            .timeout(std::time::Duration::from_secs(10))
            .user_agent("iDuanJu-Desktop/1.0.0"),
    )
    .build()
    .map_err(|e| e.to_string())?;
    let resp = client
        .get("https://lrclib.net/api/search")
        .query(&[("track_name", title), ("artist_name", artist)])
        .send()
        .await
        .map_err(|e| e.to_string())?;
    let list: Vec<Value> = resp.json().await.unwrap_or_default();
    if let Some(first) = list.first() {
        let synced = first
            .get("syncedLyrics")
            .and_then(|v| v.as_str())
            .or_else(|| first.get("plainLyrics").and_then(|v| v.as_str()))
            .unwrap_or("")
            .to_string();
        if !synced.is_empty() {
            return Ok(LyricsResult {
                lrc: synced,
                trans: None,
                roma: None,
                source: "LRCLIB".to_string(),
            });
        }
    }
    Err("未找到匹配歌词".to_string())
}

/// Direct personal NAS connectors (1:1 parity with iOS `MusicProviders.swift`):
/// supports Navidrome (OpenSubsonic), Emby, Jellyfin, and 飞牛音乐 (fnOS).
pub async fn nas_fetch_tracks(
    cfg: &NasMusicConfig,
    query: Option<&str>,
    plugin_id: &str,
) -> Result<Vec<MusicTrack>, String> {
    match cfg.kind.to_ascii_lowercase().as_str() {
        "emby" => emby_fetch_tracks(cfg, query, plugin_id, false).await,
        "jellyfin" => emby_fetch_tracks(cfg, query, plugin_id, true).await,
        "fnos" => fnos_fetch_tracks(cfg, query, plugin_id).await,
        _ => navidrome_fetch_tracks(cfg, query, plugin_id).await,
    }
}

pub async fn nas_resolve_stream(cfg: &NasMusicConfig, track_id: &str) -> Result<MusicResolveResult, String> {
    match cfg.kind.to_ascii_lowercase().as_str() {
        "emby" => emby_resolve_stream(cfg, track_id, false).await,
        "jellyfin" => emby_resolve_stream(cfg, track_id, true).await,
        "fnos" => fnos_resolve_stream(cfg, track_id).await,
        _ => navidrome_stream_url(cfg, track_id),
    }
}

fn nas_url_encode(s: &str) -> String {
    url::form_urlencoded::byte_serialize(s.as_bytes()).collect()
}

fn nas_http_client() -> Result<reqwest::Client, String> {
    crate::net_proxy::apply_proxy_policy(
        reqwest::Client::builder().timeout(std::time::Duration::from_secs(16)),
    )
    .build()
    .map_err(|e| e.to_string())
}

/// Navidrome / OpenSubsonic: supports keyword search AND full-library fetch (with `getRandomSongs` fallback).
async fn navidrome_fetch_tracks(
    cfg: &NasMusicConfig,
    query: Option<&str>,
    plugin_id: &str,
) -> Result<Vec<MusicTrack>, String> {
    let base = cfg.server_url.trim().trim_end_matches('/');
    if base.is_empty() || cfg.username.trim().is_empty() {
        return Err("请填写完整的 Navidrome 服务器地址与用户名".into());
    }
    let salt = crate::crypto_host::random_hex(6);
    let token = encode_bytes(
        &hash_bytes("md5", format!("{}{}", cfg.password, salt).as_bytes())?,
        Some("hex"),
    )?;
    let client = nas_http_client()?;

    let parse_songs = |songs: &[Value]| -> Vec<MusicTrack> {
        let mut out = Vec::new();
        for s in songs {
            let id = s.get("id").and_then(|v| v.as_str()).unwrap_or("").to_string();
            if id.is_empty() {
                continue;
            }
            let cover_id = s.get("coverArt").and_then(|v| v.as_str()).unwrap_or(&id);
            let cover = format!(
                "{}/rest/getCoverArt.view?u={}&t={}&s={}&v=1.16.1&c=iDuanJuPC&id={}&size=500",
                base,
                nas_url_encode(&cfg.username),
                token,
                salt,
                nas_url_encode(cover_id)
            );
            let suffix = s
                .get("suffix")
                .and_then(|v| v.as_str())
                .unwrap_or("FLAC")
                .to_ascii_uppercase();
            let br = s.get("bitRate").and_then(|v| v.as_i64()).unwrap_or(0);
            let quality_label = if br > 0 {
                format!("{} {}k", suffix, br)
            } else {
                format!("{} 无损", suffix)
            };
            out.push(MusicTrack {
                id: id.clone(),
                plugin_id: plugin_id.to_string(),
                platform: "Navidrome".to_string(),
                title: s.get("title").and_then(|v| v.as_str()).unwrap_or("").to_string(),
                artist: s
                    .get("artist")
                    .and_then(|v| v.as_str())
                    .unwrap_or("未知歌手")
                    .to_string(),
                album: s.get("album").and_then(|v| v.as_str()).unwrap_or("").to_string(),
                cover,
                duration_ms: s.get("duration").and_then(|v| v.as_i64()).unwrap_or(0) * 1000,
                quality_label,
                entitlement: "full".to_string(),
                raw: Some(s.clone()),
                ..Default::default()
            });
        }
        out
    };

    let q_str = query.unwrap_or("").trim();
    let song_count = if q_str.is_empty() { "200" } else { "50" };
    let resp: Value = client
        .get(format!("{}/rest/search3.view", base))
        .query(&[
            ("u", cfg.username.as_str()),
            ("t", token.as_str()),
            ("s", salt.as_str()),
            ("v", "1.16.1"),
            ("c", "iDuanJuPC"),
            ("f", "json"),
            ("query", q_str),
            ("songCount", song_count),
            ("albumCount", "0"),
            ("artistCount", "0"),
        ])
        .send()
        .await
        .map_err(|e| format!("连接 Navidrome 失败：{}", e))?
        .json()
        .await
        .map_err(|e| format!("解析 Navidrome 响应失败：{}", e))?;

    if resp.pointer("/subsonic-response/status").and_then(|v| v.as_str()) == Some("failed") {
        let msg = resp
            .pointer("/subsonic-response/error/message")
            .and_then(|v| v.as_str())
            .unwrap_or("账号或密码错误");
        return Err(format!("Navidrome 认证失败：{}", msg));
    }

    let songs = resp
        .pointer("/subsonic-response/searchResult3/song")
        .and_then(|v| v.as_array())
        .cloned()
        .unwrap_or_default();
    let tracks = parse_songs(&songs);
    if !tracks.is_empty() || !q_str.is_empty() {
        return Ok(tracks);
    }

    // Fallback for servers that reject empty search3 query
    let fb: Value = client
        .get(format!("{}/rest/getRandomSongs.view", base))
        .query(&[
            ("u", cfg.username.as_str()),
            ("t", token.as_str()),
            ("s", salt.as_str()),
            ("v", "1.16.1"),
            ("c", "iDuanJuPC"),
            ("f", "json"),
            ("size", "200"),
        ])
        .send()
        .await
        .map_err(|e| e.to_string())?
        .json()
        .await
        .map_err(|e| e.to_string())?;
    let fb_songs = fb
        .pointer("/subsonic-response/randomSongs/song")
        .and_then(|v| v.as_array())
        .cloned()
        .unwrap_or_default();
    Ok(parse_songs(&fb_songs))
}

pub fn navidrome_stream_url(cfg: &NasMusicConfig, track_id: &str) -> Result<MusicResolveResult, String> {
    let salt = crate::crypto_host::random_hex(6);
    let token = encode_bytes(
        &hash_bytes("md5", format!("{}{}", cfg.password, salt).as_bytes())?,
        Some("hex"),
    )?;
    let base = cfg.server_url.trim().trim_end_matches('/');
    let url = format!(
        "{}/rest/stream.view?u={}&t={}&s={}&v=1.16.1&c=iDuanJuPC&id={}&format=raw",
        base,
        nas_url_encode(&cfg.username),
        token,
        salt,
        nas_url_encode(track_id)
    );
    Ok(MusicResolveResult {
        url,
        proxied_url: None,
        headers: HashMap::new(),
        quality: "Navidrome 无损".to_string(),
        entitlement: "full".to_string(),
        actual_source: "Navidrome NAS".to_string(),
        cover: None,
        album: None,
    })
}

async fn emby_authenticate(
    client: &reqwest::Client,
    base: &str,
    cfg: &NasMusicConfig,
    is_jellyfin: bool,
) -> Result<(String, String), String> {
    if !cfg.username.trim().is_empty() {
        let auth_hdr = if is_jellyfin {
            "MediaBrowser Client=\"iDuanJu\", Device=\"Desktop\", DeviceId=\"idj-desktop\", Version=\"1.0.4\""
        } else {
            "Emby Client=\"iDuanJu\", Device=\"Desktop\", DeviceId=\"idj-desktop\", Version=\"1.0.4\""
        };
        let resp = client
            .post(format!("{}/Users/AuthenticateByName", base))
            .header("X-Emby-Authorization", auth_hdr)
            .json(&json!({
                "Username": cfg.username.trim(),
                "Pw": cfg.password
            }))
            .send()
            .await
            .map_err(|e| {
                format!(
                    "连接 {} 失败：{}",
                    if is_jellyfin { "Jellyfin" } else { "Emby" },
                    e
                )
            })?;
        if resp.status().is_success() {
            let root: Value = resp.json().await.map_err(|e| e.to_string())?;
            if let Some(tok) = root
                .get("AccessToken")
                .and_then(|v| v.as_str())
                .filter(|s| !s.is_empty())
            {
                let uid = root
                    .pointer("/User/Id")
                    .and_then(|v| v.as_str())
                    .unwrap_or("")
                    .to_string();
                return Ok((tok.to_string(), uid));
            }
        } else {
            return Err(format!(
                "{} 登录失败 (HTTP {})，请核对用户名密码或留空用户名改填 API Key",
                if is_jellyfin { "Jellyfin" } else { "Emby" },
                resp.status().as_u16()
            ));
        }
    }
    let raw_key = cfg.password.trim();
    if raw_key.is_empty() {
        return Err("请填写密码或 API Key".into());
    }
    Ok((raw_key.to_string(), String::new()))
}

async fn emby_fetch_tracks(
    cfg: &NasMusicConfig,
    query: Option<&str>,
    plugin_id: &str,
    is_jellyfin: bool,
) -> Result<Vec<MusicTrack>, String> {
    let base = cfg.server_url.trim().trim_end_matches('/');
    if base.is_empty() {
        return Err("请填写服务器地址".into());
    }
    let client = nas_http_client()?;
    let (token, uid) = emby_authenticate(&client, base, cfg, is_jellyfin).await?;
    let label = if is_jellyfin { "Jellyfin" } else { "Emby" };
    let path_prefix = if uid.is_empty() {
        format!("{}/Items", base)
    } else {
        format!("{}/Users/{}/Items", base, uid)
    };
    let enc_tok = nas_url_encode(&token);
    let q_str = query.unwrap_or("").trim();
    let endpoint = if !q_str.is_empty() {
        format!(
            "{}?IncludeItemTypes=Audio&Recursive=true&Limit=50&Fields=MediaSources&SearchTerm={}&api_key={}",
            path_prefix,
            nas_url_encode(q_str),
            enc_tok
        )
    } else {
        format!(
            "{}?IncludeItemTypes=Audio&Recursive=true&SortBy=Album,ParentIndexNumber,IndexNumber,SortName&SortOrder=Ascending&StartIndex=0&Limit=250&Fields=MediaSources&api_key={}",
            path_prefix, enc_tok
        )
    };
    let resp = client
        .get(&endpoint)
        .header("X-Emby-Token", &token)
        .send()
        .await
        .map_err(|e| format!("拉取 {} 曲库失败：{}", label, e))?;
    if !resp.status().is_success() {
        return Err(format!("{} 返回 HTTP {}", label, resp.status().as_u16()));
    }
    let root: Value = resp.json().await.map_err(|e| e.to_string())?;
    let items = root
        .get("Items")
        .and_then(|v| v.as_array())
        .cloned()
        .unwrap_or_default();
    let mut hdrs = HashMap::new();
    hdrs.insert("X-Emby-Token".to_string(), token.clone());
    let mut out = Vec::new();
    for it in items {
        let id = it.get("Id").and_then(|v| v.as_str()).unwrap_or("").to_string();
        let title = it.get("Name").and_then(|v| v.as_str()).unwrap_or("").to_string();
        if id.is_empty() || title.is_empty() {
            continue;
        }
        let artists_arr: Vec<&str> = it
            .get("Artists")
            .and_then(|v| v.as_array())
            .map(|a| {
                a.iter()
                    .filter_map(|x| x.as_str())
                    .filter(|s| !s.is_empty())
                    .collect()
            })
            .unwrap_or_default();
        let album_artist = it
            .get("AlbumArtist")
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .trim();
        let artist = if !artists_arr.is_empty() {
            artists_arr.join(" / ")
        } else if !album_artist.is_empty() {
            album_artist.to_string()
        } else {
            "未知歌手".to_string()
        };
        let album = it.get("Album").and_then(|v| v.as_str()).unwrap_or("").to_string();
        let ticks = it.get("RunTimeTicks").and_then(|v| v.as_i64()).unwrap_or(0);
        let duration_ms = ticks / 10_000;
        let mut q_label = format!("{} 原流", label);
        if let Some(first_ms) = it.pointer("/MediaSources/0") {
            let container = first_ms
                .get("Container")
                .and_then(|v| v.as_str())
                .unwrap_or("")
                .to_ascii_uppercase();
            let br = first_ms.get("Bitrate").and_then(|v| v.as_i64()).unwrap_or(0) / 1000;
            if !container.is_empty() && br > 0 {
                q_label = format!("{} {}k", container, br);
            } else if !container.is_empty() {
                q_label = format!("{} 原流", container);
            }
        }
        let cover = format!(
            "{}/Items/{}/Images/Primary?maxWidth=500&api_key={}",
            base,
            nas_url_encode(&id),
            enc_tok
        );
        let stream_url = format!(
            "{}/Audio/{}/stream?static=true&api_key={}",
            base,
            nas_url_encode(&id),
            enc_tok
        );
        out.push(MusicTrack {
            id,
            plugin_id: plugin_id.to_string(),
            platform: label.to_string(),
            title,
            artist,
            album,
            cover,
            duration_ms,
            quality_label: q_label,
            entitlement: "full".to_string(),
            stream_url: Some(stream_url),
            stream_headers: hdrs.clone(),
            raw: Some(it),
            ..Default::default()
        });
    }
    Ok(out)
}

async fn emby_resolve_stream(
    cfg: &NasMusicConfig,
    track_id: &str,
    is_jellyfin: bool,
) -> Result<MusicResolveResult, String> {
    let base = cfg.server_url.trim().trim_end_matches('/');
    let client = nas_http_client()?;
    let (token, _) = emby_authenticate(&client, base, cfg, is_jellyfin).await?;
    let label = if is_jellyfin { "Jellyfin" } else { "Emby" };
    let url = format!(
        "{}/Audio/{}/stream?static=true&api_key={}",
        base,
        nas_url_encode(track_id),
        nas_url_encode(&token)
    );
    let mut headers = HashMap::new();
    headers.insert("X-Emby-Token".to_string(), token);
    Ok(MusicResolveResult {
        url,
        proxied_url: None,
        headers,
        quality: format!("{} 原流", label),
        entitlement: "full".to_string(),
        actual_source: format!("{} NAS", label),
        cover: None,
        album: None,
    })
}

async fn fnos_login(client: &reqwest::Client, base: &str, cfg: &NasMusicConfig) -> Result<String, String> {
    if cfg.username.trim().is_empty() {
        return Err("请填写飞牛音乐账号".into());
    }
    let pw_hash = encode_bytes(&hash_bytes("sha256", cfg.password.as_bytes())?, Some("hex"))?;
    let resp = client
        .post(format!("{}/music/api/v1/user/password-login", base))
        .header("X-Music-API", "v1")
        .json(&json!({
            "username": cfg.username.trim(),
            "password": pw_hash,
            "deviceId": "iduanju0000000000000000000000001"
        }))
        .send()
        .await
        .map_err(|e| format!("连接飞牛音乐失败：{}", e))?;
    if !resp.status().is_success() {
        return Err(format!("飞牛音乐登录返回 HTTP {}", resp.status().as_u16()));
    }
    let root: Value = resp.json().await.map_err(|e| e.to_string())?;
    root.pointer("/data/userToken")
        .and_then(|v| v.as_str())
        .filter(|s| !s.is_empty())
        .map(|s| s.to_string())
        .ok_or_else(|| {
            let msg = root
                .get("message")
                .or_else(|| root.get("msg"))
                .and_then(|v| v.as_str())
                .unwrap_or("用户名或密码错误");
            format!("飞牛音乐登录失败：{}", msg)
        })
}

async fn fnos_fetch_tracks(
    cfg: &NasMusicConfig,
    query: Option<&str>,
    plugin_id: &str,
) -> Result<Vec<MusicTrack>, String> {
    let base = cfg.server_url.trim().trim_end_matches('/');
    if base.is_empty() {
        return Err("请填写飞牛音乐服务器地址".into());
    }
    let client = nas_http_client()?;
    let token = fnos_login(&client, base, cfg).await?;
    let cookie_val = format!("music-token={}", token);
    let q_str = query.unwrap_or("").trim();
    let endpoint = if !q_str.is_empty() {
        format!(
            "{}/music/api/v1/search/track?q={}&page=1&pageSize=50",
            base,
            nas_url_encode(q_str)
        )
    } else {
        format!("{}/music/api/v1/track/list?page=1&pageSize=200", base)
    };
    let resp = client
        .get(&endpoint)
        .header("Cookie", &cookie_val)
        .header("X-Music-API", "v1")
        .send()
        .await
        .map_err(|e| format!("拉取飞牛音乐曲库失败：{}", e))?;
    if !resp.status().is_success() {
        return Err(format!("飞牛音乐返回 HTTP {}", resp.status().as_u16()));
    }
    let root: Value = resp.json().await.map_err(|e| e.to_string())?;
    let list = root
        .pointer("/data/list")
        .or_else(|| root.pointer("/data/tracks"))
        .and_then(|v| v.as_array())
        .cloned()
        .unwrap_or_default();

    let mut hdrs = HashMap::new();
    hdrs.insert("Cookie".to_string(), cookie_val);
    hdrs.insert("X-Music-API".to_string(), "v1".to_string());

    let mut out = Vec::new();
    for it in list {
        let guid = it.get("guid").and_then(|v| v.as_str()).unwrap_or("").to_string();
        let title = it.get("title").and_then(|v| v.as_str()).unwrap_or("").to_string();
        if guid.is_empty() || title.is_empty() {
            continue;
        }
        let artist = it
            .get("artists")
            .and_then(|v| v.as_array())
            .map(|a| {
                a.iter()
                    .filter_map(|x| x.get("name").and_then(|n| n.as_str()))
                    .collect::<Vec<_>>()
                    .join(" / ")
            })
            .filter(|s| !s.is_empty())
            .or_else(|| it.get("artist").and_then(|v| v.as_str()).map(|s| s.to_string()))
            .unwrap_or_else(|| "未知歌手".to_string());
        let album = it
            .get("albumTitle")
            .or_else(|| it.get("album"))
            .and_then(|v| v.as_str())
            .unwrap_or("")
            .to_string();
        let dur_ms = it.get("duration").and_then(|v| v.as_i64()).unwrap_or(0) * 1000;
        let cover_id = it.get("coverId").and_then(|v| v.as_str()).unwrap_or("");
        let cover = if cover_id.is_empty() {
            String::new()
        } else {
            format!(
                "{}/music/api/v1/static/cover?coverId={}&size=500",
                base,
                nas_url_encode(cover_id)
            )
        };
        let stream_url = format!(
            "{}/music/api/v1/track/stream?guid={}",
            base,
            nas_url_encode(&guid)
        );
        out.push(MusicTrack {
            id: guid,
            plugin_id: plugin_id.to_string(),
            platform: "飞牛音乐".to_string(),
            title,
            artist,
            album,
            cover,
            duration_ms: dur_ms,
            quality_label: "飞牛无损".to_string(),
            entitlement: "full".to_string(),
            stream_url: Some(stream_url),
            stream_headers: hdrs.clone(),
            raw: Some(it),
            ..Default::default()
        });
    }
    Ok(out)
}

async fn fnos_resolve_stream(cfg: &NasMusicConfig, track_id: &str) -> Result<MusicResolveResult, String> {
    let base = cfg.server_url.trim().trim_end_matches('/');
    let client = nas_http_client()?;
    let token = fnos_login(&client, base, cfg).await?;
    let url = format!(
        "{}/music/api/v1/track/stream?guid={}",
        base,
        nas_url_encode(track_id)
    );
    let mut headers = HashMap::new();
    headers.insert("Cookie".to_string(), format!("music-token={}", token));
    headers.insert("X-Music-API".to_string(), "v1".to_string());
    Ok(MusicResolveResult {
        url,
        proxied_url: None,
        headers,
        quality: "飞牛无损".to_string(),
        entitlement: "full".to_string(),
        actual_source: "飞牛音乐 fnOS".to_string(),
        cover: None,
        album: None,
    })
}

/// 桌面端 LX Music（`globalThis.lx`）自定义音源沙箱。
/// 与 Android `MusicLXSource.kt` 的宿主能力对齐：b64 / crypto(md5, randomBytes, aes, rsa) / zlib / http，
/// 并在 JS 侧补齐 Buffer、URL、document、localStorage、fetch、lx.utils 等常用 polyfill。
fn lx_host_call(
    name: &str,
    args_json: &str,
    client: &reqwest::Client,
    rt: &tokio::runtime::Handle,
) -> String {
    use rand::RngCore;
    let a: Value = serde_json::from_str(args_json).unwrap_or(json!({}));
    let s = |k: &str, d: &str| -> String {
        match a.get(k) {
            Some(Value::String(v)) => v.clone(),
            Some(Value::Null) | None => d.to_string(),
            Some(v) => v.to_string(),
        }
    };
    let quote = |v: String| serde_json::to_string(&v).unwrap_or_else(|_| "\"\"".to_string());
    let err = |m: String| format!("__ERR__{}", m);
    match name {
        "b64.enc" => {
            let enc = s("enc", "utf8");
            match decode_bytes(&s("text", ""), Some(&enc)).and_then(|b| encode_bytes(&b, Some("base64"))) {
                Ok(v) => quote(v),
                Err(e) => err(e),
            }
        }
        "b64.dec" => {
            let enc = s("enc", "utf8");
            match decode_bytes(&s("b64", ""), Some("base64")).and_then(|b| encode_bytes(&b, Some(&enc))) {
                Ok(v) => quote(v),
                Err(e) => err(e),
            }
        }
        "crypto.md5" => match hash_bytes("md5", s("text", "").as_bytes()) {
            Ok(b) => quote(hex::encode(b)),
            Err(e) => err(e),
        },
        "crypto.randomBytes" => {
            let n = a.get("size").and_then(|v| v.as_u64()).unwrap_or(16).clamp(1, 4096) as usize;
            let mut buf = vec![0u8; n];
            rand::thread_rng().fill_bytes(&mut buf);
            quote(encode_bytes(&buf, Some("base64")).unwrap_or_default())
        }
        "crypto.aes" => {
            let enc = s("op", "encrypt") != "decrypt";
            let raw_mode = s("mode", "aes-128-ecb").to_ascii_lowercase();
            let mode = if raw_mode.contains("ecb") {
                "ecb"
            } else if raw_mode.contains("ctr") {
                "ctr"
            } else if raw_mode.contains("gcm") {
                "gcm"
            } else {
                "cbc"
            };
            let data = decode_bytes(&s("data", ""), Some("base64")).unwrap_or_default();
            let key = decode_bytes(&s("key", ""), Some("base64")).unwrap_or_default();
            let ivs = s("iv", "");
            let iv = if ivs.is_empty() {
                None
            } else {
                decode_bytes(&ivs, Some("base64")).ok()
            };
            let pad = mode != "ctr" && mode != "gcm";
            match aes_crypt(enc, mode, &key, iv.as_deref(), &data, pad)
                .and_then(|b| encode_bytes(&b, Some("base64")))
            {
                Ok(v) => quote(v),
                Err(e) => err(e),
            }
        }
        "crypto.rsa" => {
            let data = decode_bytes(&s("data", ""), Some("base64")).unwrap_or_default();
            match crate::crypto_host::rsa_encrypt(&s("key", ""), &data, false)
                .and_then(|b| encode_bytes(&b, Some("base64")))
            {
                Ok(v) => quote(v),
                Err(e) => err(e),
            }
        }
        "zlib.inflate" => {
            use std::io::Read;
            let data = decode_bytes(&s("data", ""), Some("base64")).unwrap_or_default();
            let mut out = Vec::new();
            match flate2::read::ZlibDecoder::new(&data[..]).read_to_end(&mut out) {
                Ok(_) => quote(encode_bytes(&out, Some("base64")).unwrap_or_default()),
                Err(e) => err(format!("zlib inflate 失败：{}", e)),
            }
        }
        "zlib.deflate" => {
            use std::io::Write;
            let data = decode_bytes(&s("data", ""), Some("base64")).unwrap_or_default();
            let mut enc = flate2::write::ZlibEncoder::new(Vec::new(), flate2::Compression::default());
            match enc.write_all(&data).and_then(|_| enc.finish()) {
                Ok(out) => quote(encode_bytes(&out, Some("base64")).unwrap_or_default()),
                Err(e) => err(format!("zlib deflate 失败：{}", e)),
            }
        }
        "http" => {
            let url = s("url", "");
            if std::env::var("LX_DEBUG").is_ok() {
                eprintln!("[lx http] {} {} keys={:?}", s("method", "GET"), url, a.as_object().map(|o| o.keys().cloned().collect::<Vec<_>>()).unwrap_or_default());
            }
            let Ok(parsed) = Url::parse(&url) else {
                return json!({ "error": "invalid url" }).to_string();
            };
            if is_blocked_private_host(parsed.host_str().unwrap_or("")) {
                return json!({ "error": "blocked private host" }).to_string();
            }
            let method = s("method", "GET").to_ascii_uppercase();
            let m = reqwest::Method::from_bytes(method.as_bytes()).unwrap_or(reqwest::Method::GET);
            let mut b = client.request(m, parsed);
            if let Some(hdrs) = a.get("headers").and_then(|v| v.as_object()) {
                for (k, v) in hdrs {
                    let val = v
                        .as_str()
                        .map(|x| x.to_string())
                        .unwrap_or_else(|| v.to_string());
                    b = b.header(k.as_str(), val);
                }
            }
            let form_pairs = |obj: &serde_json::Map<String, Value>| -> Vec<(String, String)> {
                obj.iter()
                    .map(|(k, v)| {
                        (
                            k.clone(),
                            v.as_str()
                                .map(|x| x.to_string())
                                .unwrap_or_else(|| v.to_string()),
                        )
                    })
                    .collect()
            };
            if let Some(body) = a.get("body") {
                if let Some(bs) = body.as_str() {
                    b = b.body(bs.to_string());
                } else if !body.is_null() {
                    b = b.body(body.to_string());
                }
            } else if let Some(form) = a.get("form").and_then(|v| v.as_object()) {
                b = b.form(&form_pairs(form));
            } else if let Some(fd) = a.get("formData").and_then(|v| v.as_object()) {
                b = b.form(&form_pairs(fd));
            }
            let timeout_ms = a
                .get("timeout")
                .and_then(|v| v.as_u64())
                .unwrap_or(15000)
                .clamp(1000, 30000);
            let sent = rt.block_on(async move {
                tokio::time::timeout(std::time::Duration::from_millis(timeout_ms), b.send()).await
            });
            match sent {
                Ok(Ok(resp)) => {
                    let status = resp.status();
                    let code = status.as_u16();
                    let reason = status.canonical_reason().unwrap_or("").to_string();
                    let mut headers = serde_json::Map::new();
                    for (k, v) in resp.headers() {
                        if let Ok(s) = v.to_str() {
                            headers.insert(k.as_str().to_ascii_lowercase(), json!(s));
                        }
                    }
                    let text = rt.block_on(async { resp.text().await.unwrap_or_default() });
                    if std::env::var("LX_DEBUG").is_ok() {
                        eprintln!("[lx http resp] {} {} -> {}", code, url, text.chars().take(160).collect::<String>());
                    }
                    json!({
                        "statusCode": code,
                        "statusMessage": reason,
                        "headers": headers,
                        "body": text
                    })
                    .to_string()
                }
                Ok(Err(e)) => {
                    if std::env::var("LX_DEBUG").is_ok() { eprintln!("[lx http err] {}", e); }
                    json!({ "error": e.to_string() }).to_string()
                }
                Err(_) => json!({ "error": "timeout" }).to_string(),
            }
        }
        other => err(format!("Unsupported LX host capability: {}", other)),
    }
}

const LX_PRELUDE: &str = r##"
(function(g) {
  const EVENT_NAMES = { request: 'request', inited: 'inited', updateAlert: 'updateAlert' };
  let _requestHandler = null;
  let _initedData = null;
  let _updateAlert = null;
  let _dispatching = false;
  function lxCall(name, args) {
    const raw = g.__lxHost(name, JSON.stringify(args || {}));
    if (typeof raw === 'string' && raw.startsWith('__ERR__')) throw new Error(raw.slice(7));
    return raw ? JSON.parse(raw) : null;
  }
  function bytesFromAny(obj) {
    if (obj instanceof Uint8Array) return obj;
    if (ArrayBuffer.isView(obj)) return new Uint8Array(obj.buffer, obj.byteOffset, obj.byteLength);
    if (obj instanceof ArrayBuffer) return new Uint8Array(obj);
    if (Array.isArray(obj)) return new Uint8Array(obj);
    return new Uint8Array(0);
  }
  function toBase64(data) {
    if (typeof data === 'string') return lxCall('b64.enc', { text: data, enc: 'utf8' });
    const u8 = bytesFromAny(data);
    let bin = '';
    for (let i = 0; i < u8.length; i++) bin += String.fromCharCode(u8[i]);
    return lxCall('b64.enc', { text: bin, enc: 'latin1' });
  }
  function fromBase64(b64) {
    const bin = lxCall('b64.dec', { b64: String(b64 || ''), enc: 'latin1' });
    const out = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i) & 0xff;
    out.toString = (fmt) => lxBufToString(out, fmt);
    return out;
  }
  function lxBufFrom(data, encoding) {
    if (data instanceof Uint8Array || Array.isArray(data)) {
      const c = new Uint8Array(data);
      c.toString = (fmt) => lxBufToString(c, fmt);
      return c;
    }
    const enc = String(encoding || 'utf8').toLowerCase();
    const b64 = lxCall('b64.enc', { text: String(data || ''), enc: enc === 'utf-8' ? 'utf8' : enc });
    return fromBase64(b64);
  }
  function lxBufToString(buf, format) {
    const enc = String(format || 'utf8').toLowerCase();
    const b64 = toBase64(buf);
    if (enc === 'base64') return b64;
    return lxCall('b64.dec', { b64: b64, enc: enc === 'utf-8' ? 'utf8' : enc });
  }
  if (typeof g.Buffer === 'undefined') {
    g.Buffer = {
      from: (d, e) => lxBufFrom(d, e),
      alloc: (size, fill) => {
        const out = new Uint8Array(Number(size) || 0);
        if (fill !== undefined) out.fill(typeof fill === 'number' ? fill : 0);
        out.toString = (fmt) => lxBufToString(out, fmt);
        return out;
      },
      byteLength: (d, e) => lxBufFrom(d, e).length,
      isBuffer: (x) => x instanceof Uint8Array,
      concat: (list) => {
        const total = list.reduce((a, b) => a + b.length, 0);
        const out = new Uint8Array(total);
        let off = 0;
        for (const b of list) { out.set(b, off); off += b.length; }
        out.toString = (fmt) => lxBufToString(out, fmt);
        return out;
      },
    };
  }
  if (typeof g.window === 'undefined') g.window = g;
  if (typeof g.self === 'undefined') g.self = g;
  if (typeof g.global === 'undefined') g.global = g;
  if (typeof g.navigator === 'undefined') g.navigator = { userAgent: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36', language: 'zh-CN', languages: ['zh-CN', 'zh'], platform: 'Win32', vendor: 'Google Inc.' };
  if (typeof g.location === 'undefined') g.location = { href: 'https://localhost/', origin: 'https://localhost', protocol: 'https:', host: 'localhost', hostname: 'localhost', port: '', pathname: '/', search: '', hash: '' };
  if (typeof g.screen === 'undefined') g.screen = { width: 1920, height: 1080, availWidth: 1920, availHeight: 1080, colorDepth: 24, pixelDepth: 24 };
  if (typeof g.performance === 'undefined') g.performance = { now: () => Date.now(), timing: { navigationStart: Date.now() } };
  if (typeof g.addEventListener === 'undefined') { g.addEventListener = () => {}; g.removeEventListener = () => {}; g.dispatchEvent = () => true; }
  if (typeof g.localStorage === 'undefined') {
    const _ls = Object.create(null);
    g.localStorage = { getItem: (k) => (k in _ls ? _ls[k] : null), setItem: (k, v) => { _ls[String(k)] = String(v); }, removeItem: (k) => { delete _ls[String(k)]; }, clear: () => { for (const k in _ls) delete _ls[k]; }, key: (i) => Object.keys(_ls)[i] || null, get length() { return Object.keys(_ls).length; } };
  }
  if (typeof g.sessionStorage === 'undefined') g.sessionStorage = g.localStorage;
  const _scriptInfo = JSON.parse(__LX_INFO_JSON__);
  const _rawScript = _scriptInfo.rawScript || '';
  if (typeof g.document === 'undefined') {
    const _mkEl = (tag) => {
      const el = {
        tagName: String(tag || 'DIV').toUpperCase(), nodeName: String(tag || 'DIV').toUpperCase(), nodeType: 1,
        style: {}, children: [], childNodes: [], attributes: Object.create(null), innerHTML: '', innerText: '', textContent: '', text: '', value: '', href: '', src: '',
        setAttribute(k, v) { this.attributes[k] = String(v); this[k] = String(v); },
        getAttribute(k) { return k in this.attributes ? this.attributes[k] : null; },
        removeAttribute(k) { delete this.attributes[k]; },
        appendChild(c) { this.children.push(c); this.childNodes.push(c); return c; },
        removeChild(c) { return c; },
        insertBefore(c) { this.children.push(c); return c; },
        addEventListener() {}, removeEventListener() {},
        querySelector() { return null; }, querySelectorAll() { return []; },
        getElementsByTagName() { return []; }, getElementsByClassName() { return []; },
        getContext() { return { fillText(){}, measureText(){ return { width: 0 }; }, fillRect(){}, getImageData(){ return { data: new Uint8ClampedArray(16) }; } }; },
        toDataURL() { return 'data:image/png;base64,'; },
      };
      return el;
    };
    const _head = _mkEl('head'), _body = _mkEl('body'), _html = _mkEl('html');
    const _scriptEl = _mkEl('script');
    _scriptEl.innerText = _rawScript;
    _scriptEl.textContent = _rawScript;
    _scriptEl.innerHTML = _rawScript;
    _scriptEl.text = _rawScript;
    g.document = {
      nodeType: 9, readyState: 'complete', cookie: '', title: '', referrer: '', domain: 'localhost',
      location: g.location, defaultView: g, head: _head, body: _body, documentElement: _html,
      currentScript: _scriptEl, scripts: [_scriptEl],
      createElement: _mkEl, createElementNS: (_, t) => _mkEl(t),
      createTextNode: (t) => ({ nodeType: 3, nodeValue: String(t || '') }),
      createDocumentFragment: () => _mkEl('fragment'),
      getElementById: () => null,
      getElementsByTagName: (t) => String(t || '').toLowerCase() === 'script' ? [_scriptEl] : [],
      getElementsByClassName: () => [],
      querySelector: (s) => String(s || '').toLowerCase() === 'script' ? _scriptEl : null,
      querySelectorAll: (s) => String(s || '').toLowerCase() === 'script' ? [_scriptEl] : [],
      addEventListener: () => {}, removeEventListener: () => {},
    };
  }
  if (typeof g.URLSearchParams === 'undefined') {
    g.URLSearchParams = function URLSearchParams(init) {
      this._p = [];
      if (typeof init === 'string') {
        const s = init.startsWith('?') ? init.slice(1) : init;
        if (s) for (const part of s.split('&')) {
          const idx = part.indexOf('=');
          const k = decodeURIComponent((idx >= 0 ? part.slice(0, idx) : part).replace(/\+/g, ' '));
          const v = decodeURIComponent((idx >= 0 ? part.slice(idx + 1) : '').replace(/\+/g, ' '));
          this._p.push([k, v]);
        }
      } else if (init && typeof init === 'object') {
        for (const k of Object.keys(init)) this._p.push([k, String(init[k])]);
      }
    };
    g.URLSearchParams.prototype.append = function(k, v) { this._p.push([String(k), String(v)]); };
    g.URLSearchParams.prototype.set = function(k, v) { this.delete(k); this._p.push([String(k), String(v)]); };
    g.URLSearchParams.prototype.get = function(k) { const f = this._p.find((x) => x[0] === String(k)); return f ? f[1] : null; };
    g.URLSearchParams.prototype.has = function(k) { return this._p.some((x) => x[0] === String(k)); };
    g.URLSearchParams.prototype.delete = function(k) { this._p = this._p.filter((x) => x[0] !== String(k)); };
    g.URLSearchParams.prototype.forEach = function(cb) { this._p.forEach(([k, v]) => cb(v, k, this)); };
    g.URLSearchParams.prototype.toString = function() { return this._p.map(([k, v]) => encodeURIComponent(k) + '=' + encodeURIComponent(v)).join('&'); };
  }
  if (typeof g.URL === 'undefined') {
    g.URL = function URL(input) {
      const str = String(input || '');
      const m = /^([a-zA-Z][a-zA-Z0-9+.-]*:)\/\/([^\/?#]*)([^?#]*)(\?[^#]*)?(#.*)?$/.exec(str);
      this.href = str;
      this.protocol = m ? m[1] : 'https:';
      this.host = m ? m[2] : '';
      const hp = this.host.split(':');
      this.hostname = hp[0] || '';
      this.port = hp[1] || '';
      this.origin = this.protocol + '//' + this.host;
      this.pathname = m && m[3] ? m[3] : '/';
      this.search = m && m[4] ? m[4] : '';
      this.hash = m && m[5] ? m[5] : '';
      this.searchParams = new g.URLSearchParams(this.search);
    };
    g.URL.prototype.toString = function() {
      const q = this.searchParams.toString();
      return this.origin + this.pathname + (q ? '?' + q : '') + this.hash;
    };
  }
  if (typeof g.process === 'undefined') g.process = { env: {}, versions: {}, platform: 'win32', nextTick: (fn) => Promise.resolve().then(fn) };
  if (typeof g.TextEncoder === 'undefined') {
    g.TextEncoder = function TextEncoder() {};
    g.TextEncoder.prototype.encode = (s) => lxBufFrom(String(s || ''), 'utf8');
  }
  if (typeof g.TextDecoder === 'undefined') {
    g.TextDecoder = function TextDecoder(enc) { this.encoding = enc || 'utf-8'; };
    g.TextDecoder.prototype.decode = function(b) { return lxBufToString(b, this.encoding); };
  }
  if (typeof g.crypto === 'undefined') {
    g.crypto = {
      getRandomValues: (arr) => {
        const rnd = fromBase64(lxCall('crypto.randomBytes', { size: arr.byteLength || arr.length || 16 }));
        const u8 = new Uint8Array(arr.buffer, arr.byteOffset, arr.byteLength);
        u8.set(rnd.subarray(0, u8.length));
        return arr;
      },
    };
  }
  if (typeof g.atob === 'undefined') g.atob = (s) => lxCall('b64.dec', { b64: String(s || ''), enc: 'latin1' });
  if (typeof g.btoa === 'undefined') g.btoa = (s) => lxCall('b64.enc', { text: String(s || ''), enc: 'latin1' });
  if (typeof g.setTimeout === 'undefined') {
    let tid = 1, ran = 0; const live = new Set();
    g.setTimeout = (fn, ms) => {
      const id = tid++;
      const delay = Number(ms) || 0;
      if (delay >= 1000 || ran >= 64) return id;
      live.add(id);
      Promise.resolve().then(() => {
        if (live.delete(id) && typeof fn === 'function') { ran++; fn(); }
      });
      return id;
    };
    g.clearTimeout = (id) => { live.delete(id); };
  }
  if (typeof g.setInterval === 'undefined') {
    let iid = 10000;
    g.setInterval = () => iid++;
    g.clearInterval = () => {};
  }
  if (typeof g.console === 'undefined') {
    const _noop = () => {};
    g.console = { log: _noop, warn: _noop, error: _noop, info: _noop, debug: _noop, table: _noop, trace: _noop, group: _noop, groupEnd: _noop, groupCollapsed: _noop, time: _noop, timeEnd: _noop, count: _noop, dir: _noop, assert: _noop, clear: _noop };
  }
  if (typeof g.fetch === 'undefined') {
    g.fetch = (url, init) => {
      init = init || {};
      const resp = lxCall('http', {
        url: String(url || ''),
        method: String(init.method || 'GET').toUpperCase(),
        headers: init.headers || {},
        body: init.body !== undefined ? init.body : null,
        timeout: 15000,
      });
      if (resp && resp.error) return Promise.reject(new Error(resp.error));
      const raw = resp ? (resp.body || '') : '';
      return Promise.resolve({
        ok: resp.statusCode >= 200 && resp.statusCode < 300,
        status: resp.statusCode || 0,
        headers: resp.headers || {},
        text: () => Promise.resolve(raw),
        json: () => Promise.resolve(JSON.parse(raw)),
      });
    };
  }
  const lx = {
    EVENT_NAMES,
    version: '2.0.0',
    env: 'desktop',
    currentScriptInfo: _scriptInfo,
    on(eventName, handler) {
      if (eventName === EVENT_NAMES.request && typeof handler === 'function') _requestHandler = handler;
    },
    send(eventName, data) {
      if (eventName === EVENT_NAMES.inited) _initedData = data || {};
      else if (eventName === EVENT_NAMES.updateAlert) _updateAlert = data || null;
      return Promise.resolve();
    },
    request(url, options, callback) {
      if (typeof options === 'function') { callback = options; options = {}; }
      options = options || {};
      if (_initedData && !_dispatching) {
        if (typeof callback === 'function') callback(new Error('init background probe skipped'), null, null);
        return () => {};
      }
      try {
        const resp = lxCall('http', {
          url: String(url || ''),
          method: String(options.method || 'GET').toUpperCase(),
          headers: options.headers || {},
          body: options.body !== undefined ? options.body : null,
          form: options.form !== undefined ? options.form : null,
          formData: options.formData !== undefined ? options.formData : null,
          timeout: typeof options.timeout === 'number' ? options.timeout : 15000,
        });
        if (resp && resp.error) {
          if (typeof callback === 'function') callback(new Error(resp.error), null, null);
        } else {
          let body = resp ? resp.body : '';
          const t = typeof body === 'string' ? body.trim() : '';
          if (t && (t[0] === '{' || t[0] === '[')) { try { body = JSON.parse(t); } catch (_) {} }
          const respObj = {
            statusCode: resp ? resp.statusCode : 0,
            statusMessage: resp ? (resp.statusMessage || '') : '',
            headers: resp ? (resp.headers || {}) : {},
            body: body,
            raw: resp ? (resp.body || '') : '',
          };
          if (typeof callback === 'function') callback(null, respObj, body);
        }
      } catch (e) {
        if (typeof callback === 'function') callback(e, null, null);
      }
      return () => {};
    },
    utils: {
      buffer: {
        from: (d, e) => lxBufFrom(d, e),
        bufToString: (b, f) => lxBufToString(b, f),
      },
      crypto: {
        md5: (s) => lxCall('crypto.md5', { text: String(s || '') }),
        randomBytes: (n) => fromBase64(lxCall('crypto.randomBytes', { size: Number(n) || 16 })),
        aesEncrypt: (buf, mode, key, iv) => fromBase64(lxCall('crypto.aes', {
          op: 'encrypt', mode: String(mode || 'aes-128-ecb'), data: toBase64(buf),
          key: toBase64(typeof key === 'string' ? lxBufFrom(key, 'utf8') : key),
          iv: iv ? toBase64(typeof iv === 'string' ? lxBufFrom(iv, 'utf8') : iv) : '',
        })),
        aesDecrypt: (buf, mode, key, iv) => fromBase64(lxCall('crypto.aes', {
          op: 'decrypt', mode: String(mode || 'aes-128-ecb'), data: toBase64(buf),
          key: toBase64(typeof key === 'string' ? lxBufFrom(key, 'utf8') : key),
          iv: iv ? toBase64(typeof iv === 'string' ? lxBufFrom(iv, 'utf8') : iv) : '',
        })),
        rsaEncrypt: (buf, key) => fromBase64(lxCall('crypto.rsa', { data: toBase64(buf), key: String(key || '') })),
      },
      zlib: {
        inflate: (buf) => Promise.resolve(fromBase64(lxCall('zlib.inflate', { data: toBase64(buf) }))),
        deflate: (buf) => Promise.resolve(fromBase64(lxCall('zlib.deflate', { data: toBase64(buf) }))),
        inflateSync: (buf) => fromBase64(lxCall('zlib.inflate', { data: toBase64(buf) })),
        deflateSync: (buf) => fromBase64(lxCall('zlib.deflate', { data: toBase64(buf) })),
      },
    },
  };
  g.lx = lx;
  g.globalThis = g;
  g.__lxGetInited = () => ({ inited: _initedData, hasHandler: typeof _requestHandler === 'function', updateAlert: _updateAlert });
  g.__lxDispatch = async (payload) => {
    if (typeof _requestHandler !== 'function') throw new Error('LX 脚本未注册 request 处理器');
    _dispatching = true;
    try { return await _requestHandler(payload); } finally { _dispatching = false; }
  };
})(globalThis);
"##;

/// 执行 LX Music（`globalThis.lx`）自定义 JS 音频源，返回 (播放地址, 附加请求头)。
/// 宿主能力（b64 / crypto / zlib / http）与 Android 版一致，脚本里的 lx.utils.* / Buffer / fetch 可直接使用。
pub async fn invoke_lx_source(
    script: String,
    source: String,
    song_info: Value,
    quality: String,
) -> Result<(String, HashMap<String, String>), String> {
    let rt_handle = tokio::runtime::Handle::current();
    tokio::task::spawn_blocking(move || {
        let client = crate::net_proxy::apply_proxy_policy(
            reqwest::Client::builder().timeout(std::time::Duration::from_secs(15)),
        )
        .build()
        .map_err(|e| e.to_string())?;
        let runtime = Runtime::new().map_err(|e| e.to_string())?;
        runtime.set_memory_limit(64 * 1024 * 1024);
        let ctx = Context::full(&runtime).map_err(|e| e.to_string())?;

        ctx.with(|ctx| -> Result<(), String> {
            let client_c = client.clone();
            let rt_c = rt_handle.clone();
            let host_fn = Function::new(ctx.clone(), move |name: String, args_json: String| -> String {
                lx_host_call(&name, &args_json, &client_c, &rt_c)
            })
            .map_err(|e| e.to_string())?;
            ctx.globals()
                .set("__lxHost", host_fn)
                .map_err(|e| e.to_string())?;

            let info = json!({
                "name": "LX",
                "description": "",
                "version": "1.0.0",
                "author": "",
                "homepage": "",
                "rawScript": script
            })
            .to_string();
            let info_lit = serde_json::to_string(&info).map_err(|e| e.to_string())?;
            let prelude = LX_PRELUDE.replace("__LX_INFO_JSON__", &info_lit);
            let full = format!("{}\n{}", prelude, script);
            let _: rquickjs::Value = ctx
                .eval(full.as_str())
                .map_err(|e| format!("LX 脚本加载失败：{}", e))?;

            // 读取脚本声明的音源/音质，挑一个实际支持的平台与音质
            let inited_raw: String = ctx
                .eval("JSON.stringify(globalThis.__lxGetInited ? globalThis.__lxGetInited() : null)")
                .unwrap_or_else(|_| "null".to_string());
            let inited_v: Value = serde_json::from_str(&inited_raw).unwrap_or(Value::Null);
            let sources_obj = inited_v
                .get("inited")
                .and_then(|v| v.get("sources"))
                .and_then(|v| v.as_object())
                .cloned()
                .unwrap_or_default();
            let chosen_src = if sources_obj.is_empty() || sources_obj.contains_key(&source) {
                source.clone()
            } else {
                sources_obj
                    .keys()
                    .next()
                    .cloned()
                    .unwrap_or_else(|| source.clone())
            };
            let declared_q: Vec<String> = sources_obj
                .get(&chosen_src)
                .and_then(|v| v.get("qualitys"))
                .and_then(|v| v.as_array())
                .map(|arr| {
                    arr.iter()
                        .filter_map(|x| x.as_str().map(|s| s.to_string()))
                        .collect()
                })
                .unwrap_or_default();
            // 档位排序要「实用优先」：很多洛雪脚本（如宇宙音源）对 hires/flac24bit/master 只会
            // 逐个超时（上游 404 / 返回低码率被 validate 拒），把 flac/320k/128k 排前面才能在
            // 预算内拿到可播链接。同一 JS 上下文里按顺序试，脚本自己的 URL 缓存/cooldown 也能复用。
            let prefer: Vec<&str> = match quality.as_str() {
                "hires" | "flac24bit" | "master" | "atmos" | "atmos_plus" => {
                    vec!["flac", "320k", "128k", "hires", "flac24bit", "master", "atmos", "192k"]
                }
                "lossless" | "flac" => vec!["flac", "320k", "128k", "hires", "flac24bit"],
                "high" | "exhigh" | "320k" => vec!["320k", "128k", "flac"],
                _ => vec!["128k", "320k", "flac"],
            };
            let mut q_candidates: Vec<String> = if declared_q.is_empty() {
                prefer.iter().map(|s| s.to_string()).collect()
            } else {
                prefer
                    .iter()
                    .filter(|q| declared_q.iter().any(|d| d == *q))
                    .map(|s| s.to_string())
                    .collect()
            };
            if q_candidates.is_empty() {
                let mut d = declared_q.clone();
                d.sort_by_key(|q| prefer.iter().position(|p| p == q).unwrap_or(99));
                q_candidates = d;
            }
            if q_candidates.is_empty() {
                q_candidates.push(quality.clone());
            }
            let q_json = serde_json::to_string(&q_candidates).unwrap();

            let driver = format!(
                r#"
                globalThis.__lxState = 'pending';
                globalThis.__lxOut = '';
                globalThis.__lxErr = '';
                globalThis.__lxQuality = '';
                (function() {{
                  const qs = {qs};
                  const deadline = Date.now() + 22000;
                  let lastErr = '';
                  (async function() {{
                    for (let i = 0; i < qs.length; i++) {{
                      if (i > 0 && Date.now() > deadline) {{ lastErr = lastErr || '所有音质档位超时'; break; }}
                      try {{
                        const v = await globalThis.__lxDispatch({{
                          source: {src},
                          action: 'musicUrl',
                          info: {{ type: qs[i], musicInfo: {info} }}
                        }});
                        const u = typeof v === 'string' ? v
                          : (v && typeof v === 'object' ? String(v.url || v.musicUrl || v.data || '') : '');
                        if (/^https?:\/\//i.test(u.trim())) {{
                          globalThis.__lxOut = JSON.stringify(v === undefined ? null : v);
                          globalThis.__lxQuality = qs[i];
                          globalThis.__lxState = 'ok';
                          return;
                        }}
                        lastErr = '音质 ' + qs[i] + ' 未返回可用地址';
                      }} catch (e) {{
                        lastErr = String(e && e.message ? e.message : (e && e.stack ? e.stack : e));
                      }}
                    }}
                    globalThis.__lxState = 'err';
                    globalThis.__lxErr = lastErr || '所有音质档位均失败';
                  }})();
                }})();
                "#,
                qs = q_json,
                src = serde_json::to_string(&chosen_src).unwrap(),
                info = serde_json::to_string(&song_info).unwrap()
            );
            let _: rquickjs::Value = ctx.eval(driver.as_str()).map_err(|e| e.to_string())?;
            Ok(())
        })?;

        let mut guard = 0usize;
        while runtime.is_job_pending() && guard < 5000 {
            let _ = runtime.execute_pending_job();
            guard += 1;
        }

        ctx.with(|ctx| -> Result<(String, HashMap<String, String>), String> {
            let get_str = |name: &str| -> String {
                let v: rquickjs::Value = ctx
                    .globals()
                    .get(name)
                    .unwrap_or(rquickjs::Value::new_null(ctx.clone()));
                v.as_string().and_then(|s| s.to_string().ok()).unwrap_or_default()
            };
            let err_s = get_str("__lxErr");
            if !err_s.is_empty() {
                return Err(err_s);
            }
            let out_s = get_str("__lxOut");
            let out_v: Value = serde_json::from_str(&out_s).unwrap_or(Value::Null);
            let (url, headers) = match &out_v {
                Value::String(s) => (s.trim().to_string(), HashMap::new()),
                Value::Object(o) => {
                    let u = o
                        .get("url")
                        .or_else(|| o.get("musicUrl"))
                        .or_else(|| o.get("data"))
                        .and_then(|v| v.as_str())
                        .unwrap_or("")
                        .trim()
                        .to_string();
                    let mut h: HashMap<String, String> = HashMap::new();
                    if let Some(hv) = o.get("headers").and_then(|v| v.as_object()) {
                        for (k, v) in hv {
                            h.insert(
                                k.clone(),
                                v.as_str()
                                    .map(|s| s.to_string())
                                    .unwrap_or_else(|| v.to_string()),
                            );
                        }
                    }
                    (u, h)
                }
                _ => (String::new(), HashMap::new()),
            };
            if url.starts_with("http://") || url.starts_with("https://") {
                Ok((url, headers))
            } else {
                Err("LX 未返回有效链接".to_string())
            }
        })
    })
    .await
    .map_err(|e| e.to_string())?
}
