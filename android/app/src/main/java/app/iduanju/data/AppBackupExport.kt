package app.iduanju.data

import android.content.Context
import android.util.Base64
import app.iduanju.IdjApp
import app.iduanju.core.cms.CMSCategory
import app.iduanju.core.cms.CMSSite
import app.iduanju.core.hls.HLSAdFilter
import app.iduanju.core.manga.MangaItem
import app.iduanju.core.novel.LegadoCookies
import app.iduanju.core.novel.LegadoLogin
import app.iduanju.core.novel.LegadoReplaceStore
import app.iduanju.core.novel.NovelCache
import app.iduanju.core.novel.NovelChapter
import app.iduanju.core.novel.NovelHit
import app.iduanju.core.plugin.DomainRule
import app.iduanju.core.plugin.PluginBundle
import app.iduanju.core.plugin.PluginSubscription
import app.iduanju.core.sync.SyncV2Archive
import app.iduanju.core.tg.TGChannel
import app.iduanju.core.tvbox.LenientJson
import app.iduanju.core.tvbox.TVBoxState
import app.iduanju.manga.MangaStore
import app.iduanju.music.LXDeclaredPlatform
import app.iduanju.music.LXMusicSourceConfig
import app.iduanju.music.MusicEntitlement
import app.iduanju.music.MusicFreePluginConfig
import app.iduanju.music.MusicFreeSubscription
import app.iduanju.music.MusicNASConfig
import app.iduanju.music.MusicPlaylist
import app.iduanju.music.MusicSourceKind
import app.iduanju.music.MusicSourcePref
import app.iduanju.music.MusicStore
import app.iduanju.music.MusicSyncMeta
import app.iduanju.music.MusicTrack
import app.iduanju.novel.NovelProgressStore
import app.iduanju.novel.NovelSyncBus
import app.iduanju.plugin.PluginStore
import app.iduanju.ui.home.BoardCache
import app.iduanju.ui.home.HomeCacheRevision
import app.iduanju.ui.home.HomeFingerprint
import app.iduanju.ui.home.HomeStateSnapshot
import app.iduanju.ui.home.PluginEditorialCache
import app.iduanju.ui.home.applyRestore
import app.iduanju.ui.home.homeRefreshGate
import app.iduanju.ui.home.toFingerprint
import app.iduanju.ui.profile.invalidateActorRanking
import app.iduanju.ui.search.clearSearchHotCache
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater
import java.util.zip.Inflater
import app.iduanju.data.AppBackup.BackupException
import app.iduanju.data.AppBackup.RemoteCarryover
import app.iduanju.data.AppBackup.RestoreSummary


/** 未压缩的归档 JSON；WebDAV 同步在上传前还要往里写删除记录（portable.configTombstones）。 */
internal suspend fun AppBackup.createBackupJsonImpl(
    ctx: Context,
    preserving: RemoteCarryover? = null,
    excludeSyncV2LargeFiles: Boolean = false,
    forDocOnly: Boolean = false,
): JSONObject {
    val app = IdjApp.instance
    withContext(Dispatchers.Main.immediate) { app.library.flush() }
    app.tvbox.flushForBackup()

    val portable = withContext(Dispatchers.Main.immediate) { buildPortable(ctx, app) }
    val ver = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "1.6"

    return withContext(Dispatchers.IO) {
        val root = JSONObject()
        root.put("magic", MAGIC_STRING)
        root.put("version", 1)
        // Swift JSONDecoder default Date decoding expects seconds since 2001-01-01 (Apple reference date).
        root.put("createdAt", System.currentTimeMillis() / 1000.0 - 978307200.0)
        root.put("appVersion", ver)
        root.put("portable", portable)
        preserving?.defaultsPlistBase64?.takeIf { it.isNotEmpty() }?.let { root.put("defaultsPlistBase64", it) }
        preserving?.pluginsIndexBase64?.takeIf { it.isNotEmpty() }?.let { root.put("pluginsIndexBase64", it) }

        // 1. Android SharedPreferences lossless snapshot (strictly excluding WebDAV & Hongguo web credentials).
        val prefsObj = exportAndroidPrefs(ctx)
        root.put("androidPrefsBase64", b64(prefsObj.toString().toByteArray(Charsets.UTF_8)))

        // 2. Installed plugin files (bundle.idjplugin, storage.json, plus peer unpacked files for cross-platform stability)
        val pluginFiles = JSONObject()
        if (!forDocOnly) {
            val pluginsRoot = File(ctx.filesDir, "plugins")
            pluginsRoot.listFiles()?.filter { it.isDirectory && isSafeSingleName(it.name) }?.sortedBy { it.name }?.forEach { dir ->
                val filesMap = JSONObject()
                preserving?.extraPluginFiles?.get(dir.name)?.entries?.sortedBy { it.key }?.forEach { (k, v) ->
                    if (isSafeSingleName(k) && k != "plugin.log") filesMap.put(k, v)
                }
                dir.listFiles()?.filter { it.isFile && it.name != "plugin.log" && isSafeSingleName(it.name) && it.length() <= (4 shl 20) }?.sortedBy { it.name }?.forEach { f ->
                    runCatching { filesMap.put(f.name, b64(f.readBytes())) }
                }
                if (filesMap.length() > 0) pluginFiles.put(dir.name, filesMap)
            }
        }
        root.put("pluginFiles", pluginFiles)

        // 3. Legacy tvboxFiles placeholder (kept empty for Sync v2 & cross-platform backup wire compatibility)
        root.put("tvboxFiles", JSONObject())
        // 3. TVBox configs & local attachments (exact same layout keys as iOS: tvbox_store_v2.json, repos/*, local/*)
        val tvboxFiles = JSONObject()
        var tvboxBytes = 0
        val stateFile = File(ctx.filesDir, "tvbox_store_v2.json")
        if (stateFile.isFile && stateFile.length() <= (4 shl 20)) {
            runCatching {
                val bytes = stateFile.readBytes()
                tvboxFiles.put("tvbox_store_v2.json", b64(bytes))
                tvboxBytes += bytes.size
            }
        }
        if (!forDocOnly) {
            val tvboxRoot = File(ctx.filesDir, "tvbox")
            for (sub in listOf("repos", "local")) {
                val subDir = File(tvboxRoot, sub)
                subDir.listFiles()?.filter { it.isFile && isSafeSingleName(it.name) }?.forEach { f ->
                    val rel = "$sub/${f.name}"
                    if (excludeSyncV2LargeFiles && SyncV2Archive.isExcludedTvboxPath(rel)) return@forEach
                    val sz = f.length().toInt()
                    if (sz <= (8 shl 20) && tvboxBytes + sz <= (24 shl 20)) {
                        runCatching {
                            val bytes = f.readBytes()
                            tvboxFiles.put(rel, b64(bytes))
                            tvboxBytes += bytes.size
                        }
                    }
                }
            }
        }
        root.put("tvboxFiles", tvboxFiles)

        // 4. Legado book sources (stored as JSON array in SharedPreferences "novel" -> "sources")
        val novelSp = ctx.getSharedPreferences("novel", Context.MODE_PRIVATE)
        val rawSources = novelSp.getString("sources", null)
        if (!rawSources.isNullOrBlank() && rawSources != "[]") {
            val bytes = rawSources.toByteArray(Charsets.UTF_8)
            if (bytes.size <= (32 shl 20)) {
                root.put("legadoSourcesBase64", b64(bytes))
            }
        }

        // 5. Local novel file + Android web novel shelf metadata (`novel-cache-v2/*/book.json`, skipping chapter bodies)
        val novelFiles = JSONObject()
        if (!forDocOnly) {
            var novelBytes = 0
            if (!excludeSyncV2LargeFiles) {
                val localTxt = File(ctx.filesDir, "novel-local.txt")
                if (localTxt.isFile && localTxt.length() <= (12 shl 20)) {
                    runCatching {
                        val bytes = localTxt.readBytes()
                        novelFiles.put("novel-local.txt", b64(bytes))
                        novelBytes += bytes.size
                    }
                }
            }
            val novelCache = NovelCache(File(ctx.filesDir, "novel-cache-v2"))
            for ((dirName, bookJsonFile) in novelCache.listBookJsonFiles()) {
                if (!isSafeSingleName(dirName)) continue
                val sz = bookJsonFile.length().toInt()
                if (sz <= (4 shl 20) && novelBytes + sz <= (24 shl 20)) {
                    runCatching {
                        val bytes = bookJsonFile.readBytes()
                        novelFiles.put("android-books/$dirName/book.json", b64(bytes))
                        novelBytes += bytes.size
                    }
                }
            }
            // Carry over iOS local novel files untouched when syncing cross-platform.
            preserving?.extraNovelFiles?.forEach { (rel, b64Data) ->
                if (!novelFiles.has(rel) && isSafeRelativePath(rel)) {
                    novelFiles.put(rel, b64Data)
                }
            }
        }
        root.put("novelFiles", novelFiles)

        root
    }
}

internal fun AppBackup.toPortableTrackJson(t: MusicTrack): JSONObject = JSONObject()
    .put("id", t.id)
    .put("source", t.source.id)
    .put("sourceTrackId", t.sourceTrackId)
    .put("title", t.title)
    .put("artist", t.artist)
    .put("album", t.album)
    .put("coverURL", t.coverURL)
    .put("durationSec", t.duration)
    .put("qualityLabel", t.qualityLabel)
    .put("entitlement", when (t.entitlement) {
        MusicEntitlement.PREVIEW -> "preview"
        else -> "full"
    })
    .apply {
        t.streamURL?.let { put("streamURL", it) }
        t.artistId?.let { put("artistId", it) }
        t.albumId?.let { put("albumId", it) }
        t.extraMeta?.get("pluginId")?.let { put("pluginId", it) }
        t.extraMeta?.get("extraHash")?.let { put("extraHash", it) }
    }

internal fun AppBackup.fromPortableTrackJson(o: JSONObject): MusicTrack {
    val ent = when (o.optString("entitlement").lowercase()) {
        "preview" -> MusicEntitlement.PREVIEW.name
        "full" -> MusicEntitlement.FULL.name
        else -> MusicEntitlement.UNKNOWN.name
    }
    val extra = LinkedHashMap<String, String>()
    o.optString("pluginId").takeIf { it.isNotBlank() && it != "null" }?.let { extra["pluginId"] = it }
    o.optString("extraHash").takeIf { it.isNotBlank() && it != "null" }?.let { extra["extraHash"] = it }
    return MusicTrack(
        id = o.optString("id"),
        title = o.optString("title"),
        artist = o.optString("artist"),
        album = o.optString("album"),
        coverURL = o.optString("coverURL"),
        duration = o.optDouble("durationSec", 0.0),
        sourceId = o.optString("source", MusicSourceKind.NETEASE.id).lowercase(),
        sourceTrackId = o.optString("sourceTrackId"),
        streamURL = o.optString("streamURL").takeIf { it.isNotBlank() && it != "null" },
        qualityLabel = o.optString("qualityLabel", "SQ").ifBlank { "SQ" },
        entitlementName = ent,
        extraMeta = extra.takeIf { it.isNotEmpty() },
        artistId = o.optString("artistId").takeIf { it.isNotBlank() && it != "null" },
        albumId = o.optString("albumId").takeIf { it.isNotBlank() && it != "null" },
    )
}

private fun AppBackup.buildPortable(ctx: Context, app: IdjApp): JSONObject {
    val out = JSONObject()

    // Progress + LWW deletion tombstones
    val progArr = JSONArray()
    app.library.history.forEach { p ->
        progArr.put(JSONObject()
            .put("sid", LibraryStore.normalizePortableSid(p.seriesId))
            .put("title", p.title)
            .put("cover", p.cover)
            .put("epIndex", p.episodeIndex)
            .put("ep", p.episodeNumber)
            .put("sec", p.seconds)
            .put("dur", p.duration)
            .put("updatedAtMs", p.updatedAt)
            .put("epTitle", p.episodeTitle)
            .put("epGroup", p.episodeGroup))
    }
    out.put("progress", progArr)
    out.put("progressMeta", app.library.watchHistoryMeta().toJSON())

    // Favorites + LWW deletion tombstones
    val favArr = JSONArray()
    app.library.favorites.forEach { (sid, v) ->
        favArr.put(JSONObject()
            .put("sid", LibraryStore.normalizePortableSid(sid))
            .put("title", v.first)
            .put("cover", v.second)
            .put("updatedAtMs", v.third))
    }
    out.put("favorites", favArr)
    out.put("favoritesMeta", app.library.favoritesMeta().toJSON())

    // Search history + LWW deletion tombstones
    out.put("searchHistory", JSONArray(app.library.searchHistory.toList()))
    out.put("searchHistoryMeta", app.library.searchHistoryMeta().toJSON())

    // MacCMS sites
    out.put("cmsSites", JSONArray(app.cms.sites.map { it.toJSON() }))

    // Plugin subscriptions
    out.put("pluginSubscriptions", JSONArray(app.plugins.subscriptions.map { it.toJSON() }))

    // Portable plugin bundles (so iOS & Android can both install plugins seamlessly!)
    val pluginsRoot = File(ctx.filesDir, "plugins")
    val bundles = JSONArray()
    app.plugins.plugins.forEach { p ->
        val bundleFile = File(pluginsRoot, "${p.id}/bundle.idjplugin")
        val text = bundleFile.takeIf { it.isFile && it.length() <= (2 shl 20) }?.let { runCatching { it.readText() }.getOrNull() }
        if (!text.isNullOrBlank()) {
            val storageFile = File(pluginsRoot, "${p.id}/storage.json")
            val storage = storageFile.takeIf { it.isFile && it.length() <= (512 shl 10) }?.let { runCatching { it.readText() }.getOrNull() }
            val cookiesFile = File(pluginsRoot, "${p.id}/cookies.json")
            val cookiesArr = cookiesFile.takeIf { it.isFile && it.length() <= (512 shl 10) }?.let { f ->
                runCatching { JSONArray(f.readText()) }.getOrNull()
            }
            bundles.put(JSONObject()
                .put("id", p.id)
                .put("enabled", p.enabled)
                .put("origin", p.origin)
                .put("bundleText", text)
                .put("extraDomains", JSONArray(p.extraDomains))
                .apply {
                    if (storage != null) put("storageJson", storage)
                    if (cookiesArr != null && cookiesArr.length() > 0) put("cookies", cookiesArr)
                })
        }
    }
    out.put("pluginBundles", bundles)

    // Telegram channels
    out.put("tgChannels", JSONArray(app.tg.channels.map { it.toJSON() }))

    // Manga favorites (with tombstones) & progress (with tombstones)
    out.put("mangaFavorites", JSONArray(app.manga.favorites.map { it.json() }))
    out.put("mangaFavMeta", app.manga.favMeta().toJSON())
    out.put("mangaProgress", JSONArray(app.manga.recent.take(100).map { p ->
        JSONObject()
            .put("item", p.item.json())
            .put("chapterId", p.chapterId)
            .put("chapterTitle", p.chapterTitle)
            .put("page", p.page)
            .put("pages", p.pages)
            .put("updatedAtMs", p.at)
    }))
    out.put("mangaProgressMeta", app.manga.progressMeta().toJSON())

    // Novels: shelf books + per-book reading progress + readTime + deletion tombstones
    val novelSp = ctx.getSharedPreferences("novel", Context.MODE_PRIVATE)
    val novelCache = NovelCache(File(ctx.filesDir, "novel-cache-v2"))
    val savedBooks = runCatching { novelCache.books() }.getOrDefault(emptyList())
    val progMap = NovelProgressStore.readAll(novelSp)
    val lastObj = runCatching { JSONObject(novelSp.getString("last", "{}") ?: "{}") }.getOrDefault(JSONObject())
    val lastSrc = lastObj.optString("source")
    val lastUrl = lastObj.optString("url")
    val lastCh = lastObj.optInt("chapter", -1)

    val novelBooksArr = JSONArray()
    val novelProgArr = JSONArray()
    var chapterBudget = 24000
    for (saved in savedBooks) {
        val cKey = "web|${saved.source}|${saved.book.url}"
        val pKey = "${saved.source}|${saved.book.url}"
        val cover = saved.details?.cover?.takeIf { it.isNotBlank() } ?: saved.book.cover
        val author = saved.details?.author?.takeIf { it.isNotBlank() } ?: saved.book.author
        val bJson = JSONObject()
            .put("key", cKey)
            .put("title", saved.book.name)
            .put("format", "web")
            .put("sourceURL", saved.source)
            .put("bookURL", saved.book.url)
            .put("tocURL", saved.book.url)
            .put("addedAtMs", saved.addedAt)
        if (author.isNotBlank()) bJson.put("author", author)
        if (cover.isNotBlank()) bJson.put("coverURL", cover)
        if (saved.chapters.isNotEmpty() && chapterBudget > 0) {
            val count = minOf(saved.chapters.size, chapterBudget)
            chapterBudget -= count
            val chArr = JSONArray()
            for (i in 0 until count) {
                val ch = saved.chapters[i]
                chArr.put(JSONObject().put("title", ch.title).put("url", ch.url))
            }
            bJson.put("chapters", chArr)
        }
        novelBooksArr.put(bJson)

        val rec = progMap[pKey]
        val readTimeMs = novelSp.getLong("reader.time.$pKey", 0L)
        if (rec != null || (saved.source == lastSrc && saved.book.url == lastUrl && lastCh >= 0) || readTimeMs > 0L) {
            val ch = rec?.chapter ?: if (saved.source == lastSrc && saved.book.url == lastUrl && lastCh >= 0) lastCh else 0
            val off = rec?.offset ?: novelSp.getInt("reader.offset.$pKey.$ch", 0)
            val ts = rec?.updatedAt?.takeIf { it > 0L } ?: saved.addedAt.takeIf { it > 0L } ?: System.currentTimeMillis()
            val chTitle = rec?.chapterTitle?.takeIf { it.isNotBlank() } ?: saved.chapters.getOrNull(ch)?.title.orEmpty()
            val pJson = JSONObject()
                .put("key", cKey)
                .put("chapter", ch)
                .put("offset", off)
                .put("updatedAtMs", ts)
            if (chTitle.isNotBlank()) pJson.put("chapterTitle", chTitle)
            if (readTimeMs > 0L) pJson.put("readTimeSec", readTimeMs / 1000.0)
            novelProgArr.put(pJson)
        }
    }
    out.put("novelBooks", novelBooksArr)
    out.put("novelProgress", novelProgArr)
    val delBooks = NovelProgressStore.readDeletedBooks(novelSp)
    out.put("novelMeta", JSONObject().put("deletedBooks", JSONObject().apply { delBooks.forEach { (k, v) -> put(k, v) } }))

    // Legado replace rules
    val replaceRules = LegadoReplaceStore.all()
    if (replaceRules.isNotEmpty()) {
        out.put("legadoReplaceRulesJson", LegadoReplaceStore.exportJson())
    }

    // Legado source login state + cookies
    val legadoStates = LegadoLogin.exportAuthStatesForSync()
    val legadoCookies = LegadoCookies.snapshotAll()
    if (legadoStates.isNotEmpty() || legadoCookies.isNotEmpty()) {
        val authObj = JSONObject()
        if (legadoStates.isNotEmpty()) {
            val stObj = JSONObject()
            for ((src, m) in legadoStates) {
                val sItem = JSONObject()
                m["loginInfo"]?.takeIf { it.isNotBlank() }?.let { sItem.put("loginInfo", it) }
                m["loginHeader"]?.takeIf { it.isNotBlank() }?.let { sItem.put("loginHeader", it) }
                m["webLogin"]?.takeIf { it.isNotBlank() }?.let { sItem.put("webLogin", it) }
                m["_updatedAtMs"]?.toLongOrNull()?.takeIf { it > 0L }?.let { sItem.put("updatedAtMs", it) }
                m["_loggedOutAtMs"]?.toLongOrNull()?.takeIf { it > 0L }?.let { sItem.put("loggedOutAtMs", it) }
                if (sItem.length() > 0) stObj.put(src, sItem)
            }
            if (stObj.length() > 0) authObj.put("states", stObj)
        }
        if (legadoCookies.isNotEmpty()) {
            val cArr = JSONArray()
            for (c in legadoCookies) {
                val co = JSONObject()
                    .put("name", c.name)
                    .put("value", c.value)
                    .put("domain", c.domain)
                    .put("path", c.path)
                    .put("secure", c.secure)
                c.expiresMs?.let { co.put("expiresMs", it) }
                cArr.put(co)
            }
            authObj.put("cookies", cArr)
        }
        out.put("legadoAuth", authObj)
    }

    // Music (favorites, recents, playlists, NAS, account logins/cookies, LX custom sources)
    val ms = app.musicStore
    val lx = app.lxMusicStore
    val musicObj = JSONObject()
    musicObj.put("favorites", JSONArray(ms.favorites.map(this::toPortableTrackJson)))
    musicObj.put("recents", JSONArray(ms.recents.map(this::toPortableTrackJson)))
    musicObj.put("playlists", JSONArray(ms.playlists.map { pl ->
        JSONObject()
            .put("id", pl.id)
            .put("name", pl.name)
            .put("subtitle", pl.subtitle)
            .put("createdAtMs", pl.createdAtMs)
            .put("coverURL", pl.coverURL)
            .put("tracks", JSONArray(pl.tracks.map(this::toPortableTrackJson)))
    }))
    musicObj.put("nasConfigs", JSONArray(ms.nasConfigs.map { n ->
        JSONObject()
            .put("id", n.id)
            .put("kind", n.kind.id)
            .put("name", n.name)
            .put("serverURL", n.serverURL)
            .put("username", n.username)
            .put("password", n.passwordOrToken)
            .put("enabled", n.enabled)
    }))
    musicObj.put("sources", JSONArray(ms.sourcePrefs.map { s ->
        JSONObject()
            .put("id", s.id)
            .put("kind", s.kind.id)
            .put("enabled", s.enabled)
            .apply {
                s.customCookie?.takeIf { it.isNotBlank() }?.let { put("customCookie", it) }
                s.accountNickname?.takeIf { it.isNotBlank() }?.let { put("accountNickname", it) }
                s.accountAvatarURL?.takeIf { it.isNotBlank() }?.let { put("accountAvatarURL", it) }
                ms.syncMeta.sourceUpdatedAt[s.kind.id]?.takeIf { it > 0L }?.let { put("updatedAtMs", it) }
                ms.syncMeta.sourceLoggedOutAt[s.kind.id]?.takeIf { it > 0L }?.let { put("loggedOutAtMs", it) }
            }
    }))
    musicObj.put("syncMeta", runCatching { JSONObject(gson.toJson(ms.syncMeta)) }.getOrDefault(JSONObject()))
    // 播放会话（当前曲目/队列/进度/播放模式）：跨端续播，按 updatedAtMs 取胜（见 MusicPlaybackSessionStore.merge）；
    // 归档里队列只带当前曲目附近最多 60 首（encodeForSync），本机 prefs 才存全量
    ms.playbackSession?.let { musicObj.put("playback", MusicPlaybackSessionStore.encodeForSync(it)) }
    musicObj.put("lxSources", JSONArray(lx.sources.map { item ->
        JSONObject()
            .put("id", item.id)
            .put("name", item.name)
            .put("description", item.description)
            .put("version", item.version)
            .put("author", item.author)
            .put("homepage", item.homepage)
            .apply { item.sourceURL?.let { put("sourceURL", it) } }
            .put("script", item.script)
            .put("enabled", item.enabled)
            .put("sources", JSONObject().apply {
                item.sources.forEach { (pk, pl) ->
                    put(pk, JSONObject().put("name", pl.name).put("type", pl.type).put("actions", JSONArray(pl.actions)).put("qualitys", JSONArray(pl.qualitys)))
                }
            })
            .put("addedAtMs", item.addedAt)
    }))
    musicObj.put("preferLXSource", lx.preferLXSource)
    val mf = app.musicFreeStore
    if (mf.plugins.isNotEmpty()) {
        musicObj.put("musicFreePlugins", JSONArray(mf.plugins.map { item ->
            JSONObject()
                .put("id", item.id)
                .put("name", item.name)
                .put("version", item.version)
                .put("author", item.author)
                .apply {
                    item.srcUrl?.let { put("srcUrl", it) }
                    item.sourceURL?.let { put("sourceURL", it) }
                }
                .put("script", item.script)
                .put("enabled", item.enabled)
                .put("capabilities", JSONArray(item.capabilities))
                .put("supportedSearchType", JSONArray(item.supportedSearchType))
                .put("addedAtMs", item.addedAt)
        }))
    }
    if (mf.subscriptions.isNotEmpty()) {
        musicObj.put("musicFreeSubscriptions", JSONArray(mf.subscriptions.map { sub ->
            JSONObject()
                .put("id", sub.id)
                .put("url", sub.url)
                .put("name", sub.name)
                .put("updatedAtMs", sub.updatedAt)
                .put("pluginCount", sub.pluginCount)
        }))
    }
    out.put("music", musicObj)

    // Hongguo Web Account login state + cookies
    app.hgWebAccount.exportPortableAuthJson()?.let { out.put("hongguoAccount", it) }

    // Content filter word lists
    if (app.contentFilter.updatedAtMs > 0L) {
        out.put(
            "contentFilter",
            JSONObject()
                .put("cjk", JSONArray(app.contentFilter.cjk))
                .put("latin", JSONArray(app.contentFilter.latin))
                .put("nonConsent", JSONArray(app.contentFilter.nonConsent))
                .put("updatedAtMs", app.contentFilter.updatedAtMs),
        )
    }

    // Generic plugin login account profiles
    if (app.pluginAccounts.profiles.isNotEmpty()) {
        val accts = JSONObject()
        app.pluginAccounts.profiles.forEach { (pid, prof) ->
            accts.put(pid, JSONObject()
                .put("id", prof.id)
                .put("nickname", prof.nickname)
                .put("avatarURL", prof.avatarUrl)
                .put("subtitle", prof.subtitle))
        }
        out.put("pluginAccounts", accts)
    }

    // Home ordering, folded sources & feature tab switches
    val st = app.settings
    // 排序、隐藏、别名、置顶为空时也导出空值：三方合并要靠它区分「全部取消」和「对端没导出」
    out.put("homePrefs", JSONObject().apply {
        put("homeOrder", JSONArray(st.homeOrder))
        put("homeHidden", JSONArray(st.homeHidden.sorted()))
        if (st.homeFolders.isNotEmpty()) {
            val fArr = JSONArray()
            for (f in st.homeFolders) {
                fArr.put(JSONObject()
                    .put("id", f.id)
                    .put("name", f.name)
                    .put("icon", f.icon)
                    .put("sourceKeys", JSONArray(f.sourceKeys))
                    .put("lastActiveKey", f.lastActiveKey ?: "")
                    .put("locked", f.locked))
            }
            put("homeFolders", fArr)
        }
        val aObj = JSONObject()
        st.homeAliases.forEach { (k, v) -> aObj.put(k, v) }
        put("homeAliases", aObj)
        put("pinnedSearchSources", JSONArray(st.pinnedSearchSources))
        put("bottomTabOrder", JSONArray(st.bottomTabOrder))
        val btlObj = JSONObject()
        st.bottomTabLabels.forEach { (k, v) -> btlObj.put(k, v) }
        put("bottomTabLabels", btlObj)
        put("showChannelsTab", st.showChannelsTab)
        put("showMangaTab", st.showMangaTab)
        put("showNovelTab", st.showNovelTab)
        put("showMusicTab", st.showMusicTab)
        put("showTVBoxTab", st.showTVBoxTab)
        put("enableCMS", st.enableCMS)
    })

    out.put("adultUnlocked", app.settings.adultUnlocked)
    out.put("adultUnlocked", app.cms.adultUnlocked)
    out.put("adStripEnabled", app.settings.adStripEnabled)
    return out
}


internal fun AppBackup.shouldBackupPrefKey(prefName: String, key: String): Boolean {
    // WebDAV credentials never leave device; Hongguo auth syncs cleanly via `portable.hongguoAccount`.
    if (key.startsWith("stv.hg.web.") || key.startsWith("hg.web.") || key.startsWith("stv.webdav.") || key.startsWith("webdav.")) return false
    // 设备 ID、引导页、更新检查、缓存等只属于本机，不导出也不导入
    if (SyncPrefKeys.isDeviceLocal(prefName, key)) return false
    // Legado sources are exported separately in `legadoSourcesBase64` to avoid duplicating multi-MB blobs.
    if (prefName == "novel" && key == "sources") return false
    return true
}

internal fun AppBackup.exportAndroidPrefs(ctx: Context): JSONObject {
    val out = JSONObject()
    for (name in BACKUP_PREFS) {
        val sp = ctx.getSharedPreferences(name, Context.MODE_PRIVATE)
        val entries = JSONObject()
        val all = sp.all
        for (k in all.keys.sorted()) {
            val v = all[k]
            if (!shouldBackupPrefKey(name, k) || v == null) continue
            val entry = JSONObject()
            when (v) {
                is Boolean -> entry.put("t", "b").put("v", v)
                is Int -> entry.put("t", "i").put("v", v)
                is Long -> entry.put("t", "l").put("v", v)
                is Float -> entry.put("t", "f").put("v", v.toDouble())
                is String -> entry.put("t", "s").put("v", v)
                is Set<*> -> entry.put("t", "ss").put("v", JSONArray(v.filterIsInstance<String>().sorted()))
                else -> continue
            }
            entries.put(k, entry)
        }
        if (entries.length() > 0) out.put(name, entries)
    }
    return out
}

