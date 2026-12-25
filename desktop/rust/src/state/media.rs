use super::helpers::{
    infer_actor_gender, opt_str_field, parse_danmaku_value, parse_danmaku_xml, str_field, str_vec,
};
use super::CoreEngine;
use crate::crypto_host::decode_bytes;
use crate::maccms_tvbox::{maccms_category, maccms_detail, maccms_home, maccms_search};
use crate::models::{
    ActorProfileResult, ActorRankPage, CategoryDef, CelebrityItem, ComicChapter, ComicImageItem,
    ComicPagesResult, DetailBlock, EpisodeItem, FilterOption, FilterPanelResult, FilterRow, HomeResult,
    InstalledPlugin, MacCmsSite, MediaDetail, PageResult, PlayLine, PlayResult, PluginType,
    RankedActorItem, StreamItem, SubtitleItem,
};
use crate::plugin_runtime::{cookie_header_for_url, invoke_idj1, load_plugin_cookies};
use crate::proxy::ProxyTicket;
use crate::security::{is_safe_playback_url, DomainPolicy};
use serde_json::{json, Value};
use std::collections::{HashMap, HashSet};
use std::path::PathBuf;
use url::Url;

impl CoreEngine {
    // ==================== Video / ShortDrama / Actor / Filter ====================

    pub(super) async fn run_plugin_home(&self, pid: &str) -> Result<Value, (String, String)> {
        if let Some(site) = self
            .store
            .read()
            .state
            .maccms_sites
            .iter()
            .find(|s| s.key == pid)
            .cloned()
        {
            return maccms_home(&site)
                .await
                .map(|mut r| {
                    for it in &mut r.items {
                        it.cover = self.proxy_plain_external_image_if_needed(&it.cover);
                    }
                    json!(r)
                })
                .map_err(|e| ("E_NETWORK".into(), e));
        }
        let (plugin, script, dir) = self.load_plugin_bundle(pid)?;
        let raw = invoke_idj1(
            plugin.clone(),
            script,
            dir,
            "home".into(),
            json!({}),
            self.log_sink(),
        )
        .await?;
        let categories: Vec<CategoryDef> = raw
            .get("categories")
            .and_then(|v| v.as_array())
            .map(|a| {
                a.iter()
                    .filter_map(|c| {
                        let id = str_field(c.get("id"));
                        let name = str_field(c.get("name"));
                        if id.is_empty() || name.is_empty() {
                            return None;
                        }
                        Some(CategoryDef {
                            id,
                            name,
                            is_rank: c.get("isRank").and_then(|v| v.as_bool()).unwrap_or(false),
                            group: opt_str_field(c.get("group")).map(|g| g.chars().take(30).collect()),
                            is_home: c.get("isHome").and_then(|v| v.as_bool()).unwrap_or(false),
                        })
                    })
                    .collect()
            })
            .unwrap_or_default();

        if !categories.is_empty() {
            let mut s = self.store.write();
            if let Some(pl) = s.state.plugins.iter_mut().find(|x| x.id == pid) {
                pl.cached_categories = categories.clone();
                let _ = s.save();
            }
        }
        let items = self.normalize_media_items(raw.get("items"), &plugin);
        Ok(json!(HomeResult { categories, items }))
    }

    pub(super) async fn run_plugin_category(
        &self,
        pid: &str,
        cat_id: &str,
        page: i32,
        filters: Option<Value>,
        offset: Option<i32>,
        session_id: Option<String>,
        seen_ids: Vec<String>,
    ) -> Result<Value, (String, String)> {
        if let Some(site) = self
            .store
            .read()
            .state
            .maccms_sites
            .iter()
            .find(|s| s.key == pid)
            .cloned()
        {
            return maccms_category(&site, cat_id, page)
                .await
                .map(|mut r| {
                    for it in &mut r.items {
                        it.cover = self.proxy_plain_external_image_if_needed(&it.cover);
                    }
                    json!(r)
                })
                .map_err(|e| ("E_NETWORK".into(), e));
        }
        let (plugin, script, dir) = self.load_plugin_bundle(pid)?;
        let mut arg = json!({
            "id": cat_id,
            "page": page,
            "filters": filters.unwrap_or_else(|| json!({})),
        });
        if let Some(obj) = arg.as_object_mut() {
            if let Some(off) = offset {
                obj.insert("offset".into(), json!(off));
            }
            if let Some(ref sid) = session_id {
                if !sid.is_empty() {
                    obj.insert("sessionId".into(), json!(sid));
                }
            }
            if !seen_ids.is_empty() {
                obj.insert(
                    "seenIds".into(),
                    json!(seen_ids.into_iter().take(200).collect::<Vec<_>>()),
                );
            }
        }
        let raw = invoke_idj1(
            plugin.clone(),
            script,
            dir,
            "category".into(),
            arg,
            self.log_sink(),
        )
        .await?;
        let items = self.normalize_media_items(raw.get("items"), &plugin);
        let has_more = raw.get("hasMore").and_then(|v| v.as_bool()).unwrap_or(false);
        let next_offset = raw
            .get("nextOffset")
            .and_then(|v| v.as_i64())
            .map(|n| n as i32)
            .or_else(|| offset.map(|o| o + items.len() as i32));
        let next_sess = opt_str_field(raw.get("sessionId")).or(session_id);
        let next_cursor = opt_str_field(raw.get("nextCursor"));
        Ok(json!(PageResult {
            items,
            page,
            has_more,
            next_offset,
            session_id: next_sess,
            next_cursor,
        }))
    }

    pub(super) async fn run_filter_panel(&self, pid: &str, genre: &str) -> Result<Value, (String, String)> {
        let (plugin, script, dir) = self.load_plugin_bundle(pid)?;
        let raw = invoke_idj1(
            plugin,
            script,
            dir,
            "filterPanel".into(),
            json!({ "genre": genre }),
            self.log_sink(),
        )
        .await?;
        let mut rows = Vec::new();
        if let Some(arr) = raw.get("rows").and_then(|v| v.as_array()) {
            for r in arr.iter().take(20) {
                let kind = str_field(r.get("type"));
                let name = str_field(r.get("name"));
                let items: Vec<FilterOption> = r
                    .get("items")
                    .and_then(|v| v.as_array())
                    .map(|list| {
                        list.iter()
                            .take(100)
                            .filter_map(|it| {
                                let id = str_field(it.get("id"));
                                let label = str_field(it.get("name"));
                                if id.is_empty() || label.is_empty() {
                                    None
                                } else {
                                    Some(FilterOption { id, name: label })
                                }
                            })
                            .collect()
                    })
                    .unwrap_or_default();
                if kind.is_empty() || items.is_empty() {
                    continue;
                }
                let select_type = match r.get("selectType") {
                    Some(Value::Number(n)) => n.as_i64().map(|x| x as i32),
                    Some(Value::String(s)) if s == "single" => Some(2),
                    Some(Value::String(s)) if s == "multi" => Some(1),
                    _ => None,
                };
                rows.push(FilterRow {
                    kind: kind.clone(),
                    name: if name.is_empty() { kind } else { name },
                    select_type,
                    items,
                });
            }
        }
        Ok(json!(FilterPanelResult { rows }))
    }

    pub(super) async fn run_suggestions(
        &self,
        pid: &str,
        keyword: &str,
        limit: usize,
    ) -> Result<Value, (String, String)> {
        if keyword.is_empty() {
            return Ok(json!({ "items": [] }));
        }
        let target_pid = if !pid.is_empty() {
            pid.to_string()
        } else {
            let s = self.store.read();
            s.state
                .plugins
                .iter()
                .find(|p| {
                    p.enabled
                        && (!p.manifest.adult || s.state.settings.show_adult)
                        && p.manifest.capabilities.iter().any(|c| c == "suggestions")
                })
                .map(|p| p.id.clone())
                .unwrap_or_default()
        };
        if target_pid.is_empty() {
            return Ok(json!({ "items": [] }));
        }
        let (plugin, script, dir) = self.load_plugin_bundle(&target_pid)?;
        let raw = invoke_idj1(
            plugin.clone(),
            script,
            dir,
            "suggestions".into(),
            json!({ "keyword": keyword, "limit": limit }),
            self.log_sink(),
        )
        .await?;
        let arr_val = raw.get("items").or(Some(&raw));
        let mut items = self.normalize_media_items(arr_val, &plugin);
        items.truncate(limit);
        Ok(json!({ "items": items }))
    }

    pub(super) async fn run_people_rank(
        &self,
        pid: &str,
        offset: i32,
        session_id: &str,
        limit: i32,
        start_rank: i32,
    ) -> Result<Value, (String, String)> {
        let (plugin, script, dir) = self.load_plugin_bundle(pid)?;
        let raw = invoke_idj1(
            plugin.clone(),
            script,
            dir,
            "peopleRank".into(),
            json!({
                "offset": offset,
                "sessionId": session_id,
                "limit": limit,
                "startRank": start_rank
            }),
            self.log_sink(),
        )
        .await?;

        let mut actors = Vec::new();
        if let Some(arr) = raw.get("items").and_then(|v| v.as_array()) {
            for (idx, a) in arr.iter().take(100).enumerate() {
                let id = str_field(a.get("id"));
                let name = str_field(a.get("name"));
                if id.is_empty() || name.is_empty() {
                    continue;
                }
                let raw_av = str_field(a.get("avatar"));
                let avatar = self.proxy_image_if_needed(&plugin, &raw_av, a.get("avatarHeaders"), None);
                let rank = a
                    .get("rank")
                    .and_then(|v| v.as_i64())
                    .map(|n| n as i32)
                    .unwrap_or(start_rank + idx as i32 + 1);
                let score = str_field(a.get("score").or_else(|| a.get("heat")));
                let intro = str_field(a.get("intro"));
                let sub_titles = str_vec(a.get("subTitles"));
                let change = a.get("change").and_then(|v| v.as_i64()).unwrap_or(3) as i32;
                let change_num = a.get("changeNum").and_then(|v| v.as_i64()).unwrap_or(0) as i32;
                let g_raw = str_field(a.get("gender")).to_ascii_lowercase();
                let gender = if g_raw == "male" || g_raw == "female" {
                    g_raw
                } else {
                    infer_actor_gender(&intro)
                };
                actors.push(RankedActorItem {
                    rank,
                    id,
                    name,
                    avatar,
                    score,
                    intro,
                    sub_titles,
                    change,
                    change_num,
                    gender,
                    plugin_id: plugin.id.clone(),
                });
            }
        }
        let next_offset = raw
            .get("nextOffset")
            .and_then(|v| v.as_i64())
            .map(|n| n as i32)
            .unwrap_or(offset + actors.len() as i32);
        let sess = str_field(raw.get("sessionId"));
        let has_more = raw.get("hasMore").and_then(|v| v.as_bool()).unwrap_or(false) && !actors.is_empty();
        Ok(json!(ActorRankPage {
            actors,
            rank_date: str_field(raw.get("rankDate")),
            has_more,
            next_offset,
            session_id: if sess.is_empty() {
                session_id.to_string()
            } else {
                sess
            },
        }))
    }

    pub(super) async fn run_person(&self, pid: &str, id: &str) -> Result<Value, (String, String)> {
        let (plugin, script, dir) = self.load_plugin_bundle(pid)?;
        let raw = invoke_idj1(
            plugin.clone(),
            script,
            dir,
            "person".into(),
            json!({ "id": id }),
            self.log_sink(),
        )
        .await?;
        let p = raw.get("person").unwrap_or(&raw);
        let pid_str = str_field(p.get("id"));
        let actor = CelebrityItem {
            id: if pid_str.is_empty() {
                id.to_string()
            } else {
                pid_str
            },
            name: str_field(p.get("name")),
            avatar: self.proxy_image_if_needed(
                &plugin,
                &str_field(p.get("avatar")),
                p.get("avatarHeaders"),
                None,
            ),
            role: str_field(p.get("role")),
            intro: str_field(p.get("intro")),
            plugin_id: plugin.id.clone(),
        };
        let mut related = Vec::new();
        if let Some(arr) = raw.get("related").and_then(|v| v.as_array()) {
            for r in arr.iter().take(40) {
                let rid = str_field(r.get("id"));
                let rname = str_field(r.get("name"));
                if rid.is_empty() || rname.is_empty() {
                    continue;
                }
                related.push(CelebrityItem {
                    id: rid,
                    name: rname,
                    avatar: self.proxy_image_if_needed(&plugin, &str_field(r.get("avatar")), None, None),
                    role: str_field(r.get("role")),
                    intro: str_field(r.get("intro")),
                    plugin_id: plugin.id.clone(),
                });
            }
        }
        let works = self.normalize_media_items(raw.get("works"), &plugin);
        let total = raw
            .get("total")
            .and_then(|v| v.as_u64())
            .map(|n| n as usize)
            .unwrap_or(works.len())
            .max(works.len());
        Ok(json!(ActorProfileResult {
            actor,
            related,
            works,
            total
        }))
    }

    pub(super) async fn run_search(
        &self,
        keyword: &str,
        plugin_id: &str,
        page: i32,
        cursor: Option<&str>,
    ) -> Result<Value, (String, String)> {
        if keyword.is_empty() {
            return Ok(json!(PageResult {
                items: vec![],
                page,
                has_more: false,
                next_offset: None,
                session_id: None,
                next_cursor: None,
            }));
        }
        let targets: Vec<InstalledPlugin> = {
            let s = self.store.read();
            let allow_adult = s.state.settings.show_adult;
            let mut list: Vec<InstalledPlugin> = s
                .state
                .plugins
                .iter()
                .filter(|p| {
                    p.enabled
                        && p.manifest.kind != PluginType::Music
                        && (!p.manifest.adult || allow_adult)
                        && (plugin_id.is_empty() || p.id == plugin_id)
                        && p.manifest.capabilities.iter().any(|c| c == "search")
                })
                .cloned()
                .collect();
            list.sort_by_key(|p| p.manifest.adult);
            list
        };
        let mut all_items = Vec::new();
        let mut any_has_more = false;
        let mut next_cursor: Option<String> = None;
        // 每个源的搜索预算：以前是串行 for 循环 + 插件默认 30s 超时，N 个源就是 N 次等待之和；
        // 现在并发跑（总耗时 = 最慢的那个源），单个源超 8s 直接放弃。
        let per_source = std::time::Duration::from_secs(8);
        let plugin_futs = targets.into_iter().map(|pl| async move {
            let fut = async {
                let (_, script, dir) = self.load_plugin_bundle(&pl.id).ok()?;
                let mut arg = json!({ "keyword": keyword, "page": page });
                if let Some(cur) = cursor {
                    if !cur.is_empty() {
                        arg["cursor"] = json!(cur);
                    }
                }
                let raw = invoke_idj1(pl.clone(), script, dir, "search".into(), arg, self.log_sink())
                    .await
                    .ok()?;
                let parsed = self.normalize_media_items(raw.get("items"), &pl);
                let pl_more = raw.get("hasMore").and_then(|v| v.as_bool()).unwrap_or(false);
                let pl_cur = opt_str_field(raw.get("nextCursor"));
                Some((parsed, pl_more, pl_cur))
            };
            tokio::time::timeout(per_source, fut).await.ok().flatten()
        });
        for res in futures_util::future::join_all(plugin_futs).await {
            if let Some((parsed, pl_more, pl_cur)) = res {
                if pl_more || pl_cur.is_some() {
                    any_has_more = true;
                }
                if next_cursor.is_none() && (!plugin_id.is_empty() || pl_cur.is_some()) {
                    next_cursor = pl_cur;
                }
                all_items.extend(parsed);
            }
        }
        let cms_sites: Vec<MacCmsSite> = {
            let s = self.store.read();
            let allow_adult = s.state.settings.show_adult;
            if s.state.settings.enable_maccms || s.state.settings.enable_tvbox {
                s.state
                    .maccms_sites
                    .iter()
                    .filter(|c| {
                        c.enabled && (!c.adult || allow_adult) && (plugin_id.is_empty() || c.key == plugin_id)
                    })
                    .cloned()
                    .collect()
            } else {
                Vec::new()
            }
        };
        for r in futures_util::future::join_all(cms_sites.into_iter().map(|site| async move {
            tokio::time::timeout(per_source, maccms_search(&site, keyword, page))
                .await
                .ok()
                .and_then(|r| r.ok())
        }))
        .await
        {
            if let Some(mut r) = r {
                if r.has_more {
                    any_has_more = true;
                }
                for it in &mut r.items {
                    it.cover = self.proxy_plain_external_image_if_needed(&it.cover);
                }
                all_items.extend(r.items);
            }
        }
        Ok(json!(PageResult {
            items: all_items,
            page,
            has_more: any_has_more,
            next_offset: None,
            session_id: None,
            next_cursor,
        }))
    }

    fn synthesize_live_detail(
        &self,
        plugin: &InstalledPlugin,
        id: &str,
        fallback_title: Option<&str>,
        fallback_cover: Option<&str>,
    ) -> MediaDetail {
        let resolved_title = fallback_title
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(str::to_string)
            .unwrap_or_else(|| {
                if !id.trim().is_empty() {
                    id.trim().to_string()
                } else {
                    plugin.manifest.name.clone()
                }
            });
        let cover = fallback_cover
            .map(str::trim)
            .filter(|s| !s.is_empty())
            .map(|c| self.proxy_image_if_needed(plugin, c, None, None))
            .unwrap_or_default();
        MediaDetail {
            id: id.to_string(),
            plugin_id: plugin.id.clone(),
            title: resolved_title.clone(),
            cover,
            episode_label: "直播".to_string(),
            total_eps: 1,
            lines: vec![PlayLine {
                name: "直播频道".to_string(),
                episodes: vec![EpisodeItem {
                    id: id.to_string(),
                    name: resolved_title,
                    duration: 0,
                }],
            }],
            ..Default::default()
        }
    }

    pub(super) async fn run_detail(
        &self,
        pid: &str,
        id: &str,
        page: i32,
        cursor: Option<&str>,
        fallback_title: Option<&str>,
        fallback_cover: Option<&str>,
    ) -> Result<Value, (String, String)> {
        if let Some(site) = self
            .store
            .read()
            .state
            .maccms_sites
            .iter()
            .find(|s| s.key == pid)
            .cloned()
        {
            return maccms_detail(&site, id)
                .await
                .map(|mut r| {
                    r.cover = self.proxy_plain_external_image_if_needed(&r.cover);
                    json!(r)
                })
                .map_err(|e| ("E_NETWORK".into(), e));
        }
        let (plugin, script, dir) = self.load_plugin_bundle(pid)?;
        let is_live = plugin.manifest.kind == PluginType::Live;
        let has_detail_cap = plugin.manifest.capabilities.iter().any(|c| c == "detail");
        if is_live && !has_detail_cap {
            return Ok(json!(self.synthesize_live_detail(
                &plugin,
                id,
                fallback_title,
                fallback_cover
            )));
        }
        let safe_page = page.max(1);
        let mut payload = json!({ "id": id, "page": safe_page });
        if let Some(c) = cursor.filter(|s| !s.is_empty()) {
            payload["cursor"] = json!(c);
        }
        let raw = match invoke_idj1(
            plugin.clone(),
            script,
            dir.clone(),
            "detail".into(),
            payload,
            self.log_sink(),
        )
        .await
        {
            Ok(v) => v,
            Err(_) if is_live => {
                return Ok(json!(self.synthesize_live_detail(
                    &plugin,
                    id,
                    fallback_title,
                    fallback_cover
                )));
            }
            Err(e) => return Err(e),
        };
        let mut lines: Vec<PlayLine> = raw
            .get("lines")
            .and_then(|v| v.as_array())
            .map(|arr| {
                arr.iter()
                    .enumerate()
                    .map(|(li, l)| PlayLine {
                        name: opt_str_field(l.get("name")).unwrap_or_else(|| format!("线路 {}", li + 1)),
                        episodes: l
                            .get("episodes")
                            .and_then(|v| v.as_array())
                            .map(|eps| {
                                eps.iter()
                                    .enumerate()
                                    .filter_map(|(i, e)| {
                                        let eid = str_field(e.get("id"));
                                        if eid.is_empty() {
                                            return None;
                                        }
                                        let ename = opt_str_field(e.get("name"))
                                            .unwrap_or_else(|| format!("第{}集", i + 1));
                                        let dur = e.get("duration").and_then(|v| v.as_i64()).unwrap_or(0);
                                        Some(EpisodeItem {
                                            id: eid,
                                            name: ename,
                                            duration: dur,
                                        })
                                    })
                                    .collect()
                            })
                            .unwrap_or_default(),
                    })
                    .filter(|l| !l.episodes.is_empty())
                    .collect()
            })
            .unwrap_or_default();
        let chapters: Vec<ComicChapter> = raw
            .get("chapters")
            .and_then(|v| v.as_array())
            .map(|arr| {
                arr.iter()
                    .filter_map(|c| {
                        let cid = str_field(c.get("id"));
                        let cname = str_field(c.get("name"));
                        if cid.is_empty() {
                            None
                        } else {
                            Some(ComicChapter { id: cid, name: cname })
                        }
                    })
                    .collect()
            })
            .unwrap_or_default();

        let cast: Vec<CelebrityItem> = raw
            .get("cast")
            .and_then(|v| v.as_array())
            .map(|arr| {
                arr.iter()
                    .take(40)
                    .filter_map(|c| {
                        let cname = str_field(c.get("name"));
                        if cname.is_empty() {
                            return None;
                        }
                        Some(CelebrityItem {
                            id: str_field(c.get("id")),
                            name: cname,
                            avatar: self.proxy_image_if_needed(
                                &plugin,
                                &str_field(c.get("avatar")),
                                c.get("avatarHeaders"),
                                None,
                            ),
                            role: str_field(c.get("role")),
                            intro: str_field(c.get("intro")),
                            plugin_id: plugin.id.clone(),
                        })
                    })
                    .collect()
            })
            .unwrap_or_default();
        let mut seasons = self.normalize_media_items(raw.get("seasons"), &plugin);
        crate::season_parser::sort_seasons(&mut seasons);
        let recommendations =
            self.normalize_media_items(raw.get("recommendations").or_else(|| raw.get("related")), &plugin);
        let first_line_len = lines.first().map(|l| l.episodes.len()).unwrap_or(0);
        let total_eps = raw
            .get("totalEps")
            .and_then(|v| v.as_u64())
            .map(|n| n as usize)
            .unwrap_or(first_line_len)
            .max(first_line_len);
        let episode_label = opt_str_field(raw.get("episodeLabel")).unwrap_or_else(|| {
            if total_eps > 1 {
                format!("共{}集", total_eps)
            } else if total_eps == 1 {
                "长视频".to_string()
            } else {
                String::new()
            }
        });
        let actors = if !cast.is_empty() {
            cast.iter().map(|c| c.name.clone()).collect()
        } else {
            str_vec(raw.get("actors"))
        };
        let cover = self.proxy_image_if_needed(
            &plugin,
            &str_field(raw.get("cover")),
            raw.get("coverHeaders"),
            raw.get("coverTransform"),
        );
        let (blocks, unauthorized_media_domains) = self.parse_detail_blocks(&plugin, &dir, raw.get("blocks"));
        let is_list_mode = str_field(raw.get("mode")).eq_ignore_ascii_case("list");
        let nested_items = if is_list_mode {
            let mut seen_nested = HashSet::new();
            self.normalize_media_items(raw.get("items"), &plugin)
                .into_iter()
                .filter(|x| seen_nested.insert(x.id.clone()))
                .take(2000)
                .collect()
        } else {
            Vec::new()
        };
        let nested_total = if is_list_mode {
            let raw_total = raw
                .get("total")
                .or_else(|| raw.get("totalCount"))
                .and_then(|v| {
                    v.as_u64()
                        .or_else(|| v.as_i64().filter(|&n| n >= 0).map(|n| n as u64))
                        .or_else(|| v.as_str().and_then(|s| s.trim().parse::<u64>().ok()))
                })
                .unwrap_or(0) as usize;
            raw_total.max(nested_items.len())
        } else {
            0
        };
        let nested_has_more = is_list_mode && raw.get("hasMore").and_then(|v| v.as_bool()).unwrap_or(false);
        let nested_next_page = if is_list_mode {
            raw.get("nextPage")
                .and_then(|v| v.as_i64())
                .map(|n| n as i32)
                .unwrap_or(safe_page + 1)
                .max(safe_page + 1)
        } else {
            safe_page + 1
        };
        let nested_next_cursor = if is_list_mode {
            opt_str_field(raw.get("nextCursor").or_else(|| raw.get("cursor")))
        } else {
            None
        };
        let cover = if cover.is_empty() && !nested_items.is_empty() {
            nested_items
                .iter()
                .find(|x| !x.cover.is_empty())
                .map(|x| x.cover.clone())
                .unwrap_or(cover)
        } else {
            cover
        };
        let episode_label = if opt_str_field(raw.get("episodeLabel")).is_none()
            && (!nested_items.is_empty() || nested_total > 0)
        {
            format!("共 {} 部作品", nested_total.max(nested_items.len()))
        } else {
            episode_label
        };

        let mut title = str_field(raw.get("title"));
        if title.is_empty() {
            if let Some(ft) = fallback_title.map(str::trim).filter(|s| !s.is_empty()) {
                title = ft.to_string();
            } else if is_live {
                title = if !id.trim().is_empty() {
                    id.trim().to_string()
                } else {
                    plugin.manifest.name.clone()
                };
            }
        }
        let cover = if cover.is_empty() {
            fallback_cover
                .map(str::trim)
                .filter(|s| !s.is_empty())
                .map(|c| self.proxy_image_if_needed(&plugin, c, None, None))
                .unwrap_or(cover)
        } else {
            cover
        };
        let mut total_eps = total_eps;
        let mut episode_label = episode_label;
        if is_live && lines.is_empty() && nested_items.is_empty() && blocks.is_empty() && chapters.is_empty()
        {
            let ep_name = if !title.is_empty() {
                title.clone()
            } else {
                id.to_string()
            };
            lines.push(PlayLine {
                name: "直播频道".to_string(),
                episodes: vec![EpisodeItem {
                    id: id.to_string(),
                    name: ep_name,
                    duration: 0,
                }],
            });
            total_eps = 1;
            if episode_label.is_empty() {
                episode_label = "直播".to_string();
            }
        }

        Ok(json!(MediaDetail {
            id: id.to_string(),
            plugin_id: plugin.id,
            title,
            cover,
            desc: str_field(raw.get("desc")),
            author: opt_str_field(raw.get("director").or_else(|| raw.get("author"))),
            rating: raw.get("rating").and_then(|v| v.as_f64()).unwrap_or(0.0),
            rating_count: str_field(raw.get("ratingCount")),
            hot_text: str_field(raw.get("hotText")),
            favorite_count: raw.get("favoriteCount").and_then(|v| v.as_i64()).unwrap_or(0),
            episode_label,
            release_time: raw.get("releaseTime").and_then(|v| v.as_i64()).unwrap_or(0),
            total_eps,
            tags: str_vec(raw.get("tags")),
            actors,
            cast,
            seasons,
            recommendations,
            lines,
            chapters,
            blocks,
            nested_items,
            nested_has_more,
            nested_total,
            nested_next_page,
            nested_next_cursor,
            unauthorized_media_domains,
        }))
    }

    pub(super) fn parse_detail_blocks(
        &self,
        plugin: &InstalledPlugin,
        dir: &PathBuf,
        raw: Option<&Value>,
    ) -> (Vec<DetailBlock>, Vec<String>) {
        const ALLOWED_HEADERS: &[&str] = &["referer", "user-agent", "origin", "accept", "accept-language"];
        let Some(arr) = raw.and_then(|v| v.as_array()) else {
            return (Vec::new(), Vec::new());
        };
        let mut domains = plugin.manifest.permissions.http.clone();
        if let Some(m) = &plugin.manifest.permissions.media {
            domains.extend(m.iter().cloned());
        }
        domains.extend(plugin.extra_domains.iter().cloned());
        let policy = DomainPolicy::new(&domains);

        let clean_headers = |val: Option<&Value>| -> HashMap<String, String> {
            let mut out = HashMap::new();
            if let Some(obj) = val.and_then(|v| v.as_object()) {
                for (k, v) in obj {
                    let lk = k.to_ascii_lowercase();
                    if !ALLOWED_HEADERS.contains(&lk.as_str()) {
                        continue;
                    }
                    if let Some(vs) = v.as_str() {
                        let trimmed: String = vs.trim().chars().take(500).collect();
                        if !trimmed.is_empty()
                            && !trimmed.chars().any(|ch| (ch as u32) < 32 || (ch as u32) == 127)
                        {
                            out.insert(k.clone(), trimmed);
                        }
                    }
                }
            }
            out
        };

        let mut blocks = Vec::new();
        let mut unauth_domains = Vec::new();
        for item in arr.iter().take(80) {
            let kind = str_field(item.get("type")).to_ascii_lowercase();
            match kind.as_str() {
                "text" => {
                    let text: String = item
                        .get("text")
                        .and_then(|v| v.as_str())
                        .unwrap_or("")
                        .trim()
                        .chars()
                        .take(12_000)
                        .collect();
                    if text.is_empty() {
                        continue;
                    }
                    let style = opt_str_field(item.get("style"))
                        .map(|s| s.to_ascii_lowercase())
                        .filter(|s| s == "heading");
                    blocks.push(DetailBlock {
                        kind: "text".into(),
                        text: Some(text),
                        style,
                        ..Default::default()
                    });
                }
                "image" => {
                    let raw_u = str_field(item.get("url"));
                    let Ok(parsed) = Url::parse(&raw_u) else {
                        continue;
                    };
                    if parsed.scheme() != "https" && parsed.scheme() != "http" {
                        continue;
                    }
                    let Some(host) = parsed.host_str() else {
                        continue;
                    };
                    if !policy.allows_host(host) || !is_safe_playback_url(&raw_u, true) {
                        if let Some(uh) = crate::security::unauthorized_public_host(&policy, &raw_u) {
                            if is_safe_playback_url(&raw_u, true) && !unauth_domains.contains(&uh) {
                                unauth_domains.push(uh);
                            }
                        }
                        continue;
                    }
                    let hdrs = clean_headers(item.get("headers"));
                    let hdr_val = if hdrs.is_empty() { None } else { Some(json!(hdrs)) };
                    let img_url =
                        self.proxy_image_if_needed(plugin, &raw_u, hdr_val.as_ref(), item.get("transform"));
                    let caption = opt_str_field(item.get("caption")).map(|s| s.chars().take(300).collect());
                    blocks.push(DetailBlock {
                        kind: "image".into(),
                        url: Some(img_url),
                        caption,
                        ..Default::default()
                    });
                }
                "video" | "audio" => {
                    let is_audio = kind == "audio";
                    let raw_u = str_field(item.get("url"));
                    let Ok(parsed) = Url::parse(&raw_u) else {
                        continue;
                    };
                    if parsed.scheme() != "https"
                        || !parsed.username().is_empty()
                        || parsed.password().is_some()
                        || !matches!(parsed.port(), None | Some(443))
                    {
                        continue;
                    }
                    let Some(host) = parsed.host_str() else {
                        continue;
                    };
                    if !policy.allows_host(host) || !is_safe_playback_url(&raw_u, true) {
                        if let Some(uh) = crate::security::unauthorized_public_host(&policy, &raw_u) {
                            if is_safe_playback_url(&raw_u, true) && !unauth_domains.contains(&uh) {
                                unauth_domains.push(uh);
                            }
                        }
                        continue;
                    }
                    let lower_u = raw_u.to_ascii_lowercase();
                    let fmt = opt_str_field(item.get("format"))
                        .map(|s| s.to_ascii_lowercase())
                        .unwrap_or_else(|| {
                            if lower_u.contains(".m3u8") {
                                "hls".into()
                            } else if is_audio {
                                "mp3".into()
                            } else {
                                "mp4".into()
                            }
                        });
                    let mut headers = clean_headers(item.get("headers"));
                    let cookies = load_plugin_cookies(dir);
                    if !cookies.is_empty() {
                        let share = plugin.manifest.permissions.cookie_share.as_deref().unwrap_or(&[]);
                        if let Some(ck) = cookie_header_for_url(&cookies, &parsed, share) {
                            headers.entry("Cookie".into()).or_insert(ck);
                        }
                    }
                    let is_hls = fmt == "hls" || lower_u.contains(".m3u8");
                    let proxied_url = Some(self.proxy.register_stream(ProxyTicket {
                        url: raw_u.clone(),
                        headers: headers.clone(),
                        format: if is_hls { "hls".into() } else { fmt.clone() },
                        cenc_key: None,
                        strip_fake_header: false,
                        hls_key_override: None,
                        hls_key_bytes: None,
                        inline_manifest: None,
                        image_transform: None,
                        direct: plugin.manifest.permissions.prefers_direct(),
                    }));
                    let poster = {
                        let p_raw = str_field(item.get("poster"));
                        if let Ok(pu) = Url::parse(&p_raw) {
                            if (pu.scheme() == "https" || pu.scheme() == "http")
                                && pu.host_str().map(|h| policy.allows_host(h)).unwrap_or(false)
                                && is_safe_playback_url(&p_raw, true)
                            {
                                let ph =
                                    clean_headers(item.get("posterHeaders").or_else(|| item.get("headers")));
                                let ph_val = if ph.is_empty() { None } else { Some(json!(ph)) };
                                Some(self.proxy_image_if_needed(
                                    plugin,
                                    &p_raw,
                                    ph_val.as_ref(),
                                    item.get("posterTransform").or_else(|| item.get("transform")),
                                ))
                            } else {
                                None
                            }
                        } else {
                            None
                        }
                    };
                    let caption = opt_str_field(item.get("caption")).map(|s| s.chars().take(300).collect());
                    blocks.push(DetailBlock {
                        kind: if is_audio { "audio".into() } else { "video".into() },
                        url: Some(raw_u),
                        proxied_url,
                        format: Some(if is_hls { "hls".into() } else { fmt }),
                        poster,
                        headers,
                        caption,
                        ..Default::default()
                    });
                }
                _ => {}
            }
        }
        (blocks, unauth_domains)
    }

    pub(super) async fn run_play(
        &self,
        pid: &str,
        id: &str,
        ep_id: &str,
        line: &str,
        skip_danmaku: bool,
    ) -> Result<Value, (String, String)> {
        let is_live_plugin = {
            let s = self.store.read();
            s.state
                .plugins
                .iter()
                .any(|p| p.id == pid && p.manifest.kind == PluginType::Live)
        };
        if !is_live_plugin && (ep_id.starts_with("http://") || ep_id.starts_with("https://")) {
            // MacCMS share/play pages (e.g. 非凡 feifan, 极速 jsyun) are HTML pages that embed the
            // real `.m3u8`; resolve them once before handing the URL to the player.
            let is_cms_site = {
                let s = self.store.read();
                s.state.maccms_sites.iter().any(|site| site.key == pid)
            };
            let stream_url = if is_cms_site && !crate::maccms_tvbox::is_direct_media_url(ep_id) {
                crate::maccms_tvbox::resolve_maccms_episode_url(ep_id).await
            } else {
                ep_id.to_string()
            };
            let fmt = if stream_url.to_ascii_lowercase().contains(".m3u8") {
                "hls"
            } else {
                "mp4"
            };
            return Ok(json!(PlayResult {
                streams: vec![StreamItem {
                    name: "默认画质".into(),
                    url: stream_url.clone(),
                    proxied_url: Some(stream_url),
                    format: fmt.into(),
                    headers: HashMap::new(),
                    key: None,
                    proxy: None,
                }],
                subtitles: vec![],
                danmaku: vec![],
                expires_at: None,
                skip_intro_end: None,
            }));
        }

        let (plugin, script, dir) = self.load_plugin_bundle(pid)?;
        let wants_danmaku = !skip_danmaku && plugin.manifest.capabilities.iter().any(|c| c == "danmaku");
        let play_fut = invoke_idj1(
            plugin.clone(),
            script,
            dir.clone(),
            "play".into(),
            json!({ "id": id, "episodeId": ep_id, "line": line }),
            self.log_sink(),
        );
        let (raw_res, dm_res) = if wants_danmaku {
            let dm_arg = json!({
                "id": id,
                "seriesId": id,
                "episodeId": ep_id,
                "episodeKey": ep_id,
                "line": line
            });
            tokio::join!(play_fut, self.run_danmaku(pid, dm_arg))
        } else {
            (play_fut.await, Err(("SKIPPED".to_string(), String::new())))
        };
        let raw = match raw_res {
            Ok(v) => v,
            Err(e) => {
                if is_live_plugin
                    && (ep_id.starts_with("http://") || ep_id.starts_with("https://"))
                    && is_safe_playback_url(ep_id, false)
                {
                    let is_hls = ep_id.to_ascii_lowercase().contains(".m3u8");
                    let fmt = if is_hls { "hls" } else { "mp4" };
                    let proxied_url = Some(self.proxy.register_stream(ProxyTicket {
                        url: ep_id.to_string(),
                        headers: HashMap::new(),
                        format: fmt.into(),
                        cenc_key: None,
                        strip_fake_header: false,
                        hls_key_override: None,
                        hls_key_bytes: None,
                        inline_manifest: None,
                        image_transform: None,
                        direct: plugin.manifest.permissions.prefers_direct(),
                    }));
                    return Ok(json!(PlayResult {
                        streams: vec![StreamItem {
                            name: "直播源".into(),
                            url: ep_id.to_string(),
                            proxied_url,
                            format: fmt.into(),
                            headers: HashMap::new(),
                            key: None,
                            proxy: None,
                        }],
                        subtitles: vec![],
                        danmaku: vec![],
                        expires_at: None,
                        skip_intro_end: None,
                    }));
                }
                return Err(e);
            }
        };

        let mut streams = Vec::new();
        let single_fallback: Vec<Value>;
        let raw_streams: &[Value] = if let Some(arr) = raw.get("streams").and_then(|v| v.as_array()) {
            arr.as_slice()
        } else if !str_field(raw.get("url")).is_empty() {
            single_fallback = vec![raw.clone()];
            single_fallback.as_slice()
        } else {
            &[]
        };
        if !raw_streams.is_empty() {
            for s in raw_streams.iter().take(12) {
                let url = str_field(s.get("url"));
                if url.is_empty() {
                    continue;
                }
                if !is_safe_playback_url(&url, false) {
                    self.push_log(pid, "WARN", &format!("丢弃非公网/受限播放流地址：{}", url));
                    continue;
                }
                let lower_u = url.to_ascii_lowercase();
                let format = opt_str_field(s.get("format")).unwrap_or_else(|| {
                    if lower_u.contains(".m3u8") {
                        "hls".into()
                    } else {
                        "mp4".into()
                    }
                });
                let mut headers = HashMap::new();
                if let Some(hobj) = s.get("headers").and_then(|v| v.as_object()) {
                    for (k, v) in hobj {
                        if let Some(vs) = v.as_str() {
                            headers.insert(k.clone(), vs.to_string());
                        }
                    }
                }
                // Forward matching plugin cookie jar cookies onto playback stream if plugin didn't pass Cookie explicitly
                let has_cookie_hdr = headers.keys().any(|k| k.eq_ignore_ascii_case("cookie"));
                if !has_cookie_hdr {
                    let cookies = load_plugin_cookies(&dir);
                    if !cookies.is_empty() {
                        if let Ok(parsed_u) = Url::parse(&url) {
                            let share = plugin.manifest.permissions.cookie_share.as_deref().unwrap_or(&[]);
                            if let Some(ck) = cookie_header_for_url(&cookies, &parsed_u, share) {
                                headers.insert("Cookie".to_string(), ck);
                            }
                        }
                    }
                }
                let proxy_cfg = s.get("proxy").cloned();
                let raw_key = opt_str_field(s.get("key")).or_else(|| {
                    proxy_cfg
                        .as_ref()
                        .and_then(|p| p.pointer("/drm/key"))
                        .and_then(|v| v.as_str())
                        .filter(|k| !k.is_empty())
                        .map(|k| k.to_string())
                });
                let mut inline_manifest: Option<String> = None;
                let mut hls_key_bytes: Option<Vec<u8>> = None;
                if let Some(m) = s.get("hlsManifest").and_then(|v| v.as_str()) {
                    if m.contains("#EXTM3U") && m.len() <= (2 << 20) {
                        inline_manifest = Some(m.to_string());
                    }
                } else if let Some(hls_obj) = s.get("hls").and_then(|v| v.as_object()) {
                    if let Some(m) = hls_obj.get("manifest").and_then(|v| v.as_str()) {
                        if m.contains("#EXTM3U") && m.len() <= (2 << 20) {
                            inline_manifest = Some(m.to_string());
                        }
                    }
                    if let Some(keys_map) = hls_obj.get("keys").and_then(|v| v.as_object()) {
                        for val in keys_map.values() {
                            if let Some(b64) = val.as_str() {
                                if let Ok(kd) = decode_bytes(b64, Some("base64")) {
                                    if kd.len() == 16 {
                                        hls_key_bytes = Some(kd);
                                        break;
                                    }
                                }
                            }
                        }
                    }
                }

                let is_cenc = format.eq_ignore_ascii_case("cenc");
                let is_hls = !is_cenc
                    && (format.eq_ignore_ascii_case("hls")
                        || inline_manifest.is_some()
                        || hls_key_bytes.is_some()
                        || lower_u.contains(".m3u8"));
                let cenc_key = if is_hls {
                    if hls_key_bytes.is_none() {
                        if let Some(ref rk) = raw_key {
                            if let Ok(kd) =
                                decode_bytes(rk, Some("hex")).or_else(|_| decode_bytes(rk, Some("base64")))
                            {
                                if kd.len() == 16 {
                                    hls_key_bytes = Some(kd);
                                }
                            }
                        }
                    }
                    None
                } else {
                    raw_key.clone()
                };

                let strip_fake = proxy_cfg
                    .as_ref()
                    .and_then(|p| p.get("stripFakeHeader"))
                    .map(|v| !v.is_null() && v != &json!(false))
                    .unwrap_or(false);
                let hls_key_override = proxy_cfg
                    .as_ref()
                    .and_then(|p| p.get("hlsKey"))
                    .and_then(|v| v.as_str())
                    .map(|k| k.to_string());

                let is_remote_http = lower_u.starts_with("http://") || lower_u.starts_with("https://");
                let already_local =
                    lower_u.starts_with("http://127.0.0.1:") || lower_u.starts_with("http://localhost:");
                let proxied_url = if is_remote_http && !already_local {
                    Some(self.proxy.register_stream(ProxyTicket {
                        url: url.clone(),
                        headers: headers.clone(),
                        format: if is_hls { "hls".into() } else { format.clone() },
                        cenc_key: cenc_key.clone(),
                        strip_fake_header: strip_fake,
                        hls_key_override,
                        hls_key_bytes,
                        inline_manifest,
                        image_transform: None,
                        direct: plugin.manifest.permissions.prefers_direct(),
                    }))
                } else {
                    Some(url.clone())
                };
                streams.push(StreamItem {
                    name: opt_str_field(s.get("name")).unwrap_or_else(|| "默认".to_string()),
                    url,
                    proxied_url,
                    format: if is_hls { "hls".into() } else { format },
                    headers,
                    key: raw_key,
                    proxy: proxy_cfg,
                });
            }
        }

        let subtitles: Vec<SubtitleItem> = raw
            .get("subtitles")
            .and_then(|v| v.as_array())
            .map(|a| {
                a.iter()
                    .filter_map(|x| {
                        Some(SubtitleItem {
                            url: x.get("url")?.as_str()?.to_string(),
                            lang: opt_str_field(x.get("lang")).unwrap_or_else(|| "zh".to_string()),
                            format: opt_str_field(x.get("format")).unwrap_or_else(|| "vtt".to_string()),
                        })
                    })
                    .collect()
            })
            .unwrap_or_default();

        let mut danmaku = parse_danmaku_value(raw.get("danmaku"));
        // If play() didn't inline danmaku items and we fetched danmaku concurrently, use it transparently!
        if danmaku.is_empty() {
            if let Ok(dm_val) = dm_res {
                danmaku = parse_danmaku_value(Some(&dm_val));
            }
        }

        Ok(json!(PlayResult {
            streams,
            subtitles,
            danmaku,
            expires_at: raw.get("expiresAt").and_then(|v| v.as_i64()),
            skip_intro_end: raw.pointer("/skip/introEnd").and_then(|v| v.as_f64()),
        }))
    }

    pub(super) async fn run_danmaku(&self, pid: &str, arg: Value) -> Result<Value, (String, String)> {
        let (plugin, script, dir) = self.load_plugin_bundle(pid)?;
        let raw = invoke_idj1(plugin, script, dir, "danmaku".into(), arg, self.log_sink()).await?;
        let mut items = parse_danmaku_value(Some(&raw));
        // Support `{ xml: "<i ...><d p=\"...\">text</d></i>" }` or direct XML string
        if items.is_empty() {
            let xml_str = raw
                .as_str()
                .or_else(|| raw.get("xml").and_then(|v| v.as_str()))
                .unwrap_or("");
            if !xml_str.is_empty() {
                items = parse_danmaku_xml(xml_str);
            }
        }
        Ok(json!({ "items": items }))
    }

    pub(super) async fn run_comic_pages(
        &self,
        pid: &str,
        manga_id: &str,
        chapter_id: &str,
    ) -> Result<Value, (String, String)> {
        let (plugin, script, dir) = self.load_plugin_bundle(pid)?;
        let raw = invoke_idj1(
            plugin.clone(),
            script,
            dir.clone(),
            "pages".into(),
            json!({
                "id": manga_id,
                "mangaId": manga_id,
                "chapterId": chapter_id,
            }),
            self.log_sink(),
        )
        .await?;
        let mut base_headers = HashMap::new();
        if let Some(hobj) = raw.get("headers").and_then(|v| v.as_object()) {
            for (k, v) in hobj {
                if let Some(vs) = v.as_str() {
                    base_headers.insert(k.clone(), vs.to_string());
                }
            }
        }
        let cookies = load_plugin_cookies(&dir);
        let share_rules = plugin.manifest.permissions.cookie_share.as_deref().unwrap_or(&[]);
        let mut images = Vec::new();
        if let Some(arr) = raw.get("images").and_then(|v| v.as_array()) {
            for item in arr {
                let (url, tf, item_hdrs) = if let Some(u) = item.as_str() {
                    (u.trim().to_string(), None, None)
                } else {
                    (
                        str_field(item.get("url")),
                        item.get("transform").filter(|v| v.is_object()).cloned(),
                        item.get("headers").and_then(|v| v.as_object()),
                    )
                };
                if url.is_empty() || (!url.starts_with("http://") && !url.starts_with("https://")) {
                    continue;
                }
                let mut merged_hdrs = base_headers.clone();
                if let Some(ih) = item_hdrs {
                    for (k, v) in ih {
                        if let Some(vs) = v.as_str() {
                            merged_hdrs.insert(k.clone(), vs.to_string());
                        }
                    }
                }
                if !merged_hdrs.keys().any(|k| k.eq_ignore_ascii_case("user-agent")) {
                    merged_hdrs.insert(
                        "User-Agent".to_string(),
                        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.5 Safari/605.1.15".to_string(),
                    );
                }
                if !cookies.is_empty() && !merged_hdrs.keys().any(|k| k.eq_ignore_ascii_case("cookie")) {
                    if let Ok(parsed) = Url::parse(&url) {
                        if let Some(ck) = cookie_header_for_url(&cookies, &parsed, share_rules) {
                            merged_hdrs.insert("Cookie".to_string(), ck);
                        }
                    }
                }
                let proxied = Some(self.proxy.register_image(ProxyTicket {
                    url: url.clone(),
                    headers: merged_hdrs.clone(),
                    format: "image".into(),
                    image_transform: tf.clone(),
                    ..Default::default()
                }));
                images.push(ComicImageItem {
                    url,
                    proxied_url: proxied,
                    headers: merged_hdrs,
                    transform: tf,
                });
            }
        }
        Ok(json!(ComicPagesResult { images }))
    }
}
