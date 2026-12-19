package app.iduanju.data

import app.iduanju.IdjApp
import app.iduanju.core.cms.MacCMS
import app.iduanju.core.hongguo.HGEpisode
import app.iduanju.core.hongguo.HGResolvedVideo
import app.iduanju.core.hongguo.HGSeriesDetail
import app.iduanju.core.hongguo.HGStream
import app.iduanju.core.hongguo.LiveChannelKey
import app.iduanju.core.plugin.PluginException
import app.iduanju.core.plugin.PluginVideo
import app.iduanju.core.util.ProviderException
import app.iduanju.core.tg.TGPost
import app.iduanju.core.tg.TGVideo
import app.iduanju.core.tvbox.LiveKey
import app.iduanju.core.tvbox.TVBoxId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/**
 * Routes a namespaced series id to its provider (红果 by default, "plugin:<id>:…" → idj1 plugin,
 * "tg:…" → Telegram channel, "direct:…" → inline video block).
 * Routes a namespaced series id to its provider (红果 by default, "cms:<key>:<id>" → MacCMS, "plugin:<id>:…" → idj1 plugin,
 * "tvb:<uid>:<vod_id>" → TVBox site, "tvl:<uid>" → TVBox live list).
 */
object Catalog {
    private const val DETAIL_TTL_MS = 5 * 60_000L
    private val coverAlternatives = android.util.LruCache<String, List<String>>(512)
    private val previewHints = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()
    private val channelHints = java.util.concurrent.ConcurrentHashMap<String, LiveChannelKey>()
    private val channelHints = java.util.concurrent.ConcurrentHashMap<String, LiveKey>()
    private val detailCache = java.util.concurrent.ConcurrentHashMap<String, Pair<HGSeriesDetail, Long>>()
    private val detailLocks = java.util.concurrent.ConcurrentHashMap<String, Any>()

    fun rememberPreview(sid: String, title: String, cover: String) {
        if (sid.isNotEmpty() && (title.isNotEmpty() || cover.isNotEmpty())) {
            synchronized(previewHints) {
                if (cover.isNotBlank()) coverAlternatives.put(sid, (listOf(cover) + coverAlternatives.get(sid).orEmpty()).distinct().take(3))
                val old = previewHints[sid]
                previewHints[sid] = title.ifBlank { old?.first.orEmpty() } to cover.ifBlank { old?.second.orEmpty() }
            }
        }
    }

    /** The live channel a tap means; the route only carries its number. */
    fun rememberChannel(sid: String, key: LiveChannelKey) { channelHints[sid] = key }
    fun rememberChannel(sid: String, key: LiveKey) { channelHints[sid] = key }

    /** [number]'s channel: the one just tapped, else the one last watched under that number. */
    fun channel(sid: String, number: Int): LiveChannelKey = channelHints.remove(sid)?.takeIf { it.number == number }
        ?: IdjApp.instance.library.progress(sid)?.takeIf { it.episodeNumber == number }?.let { LiveChannelKey(number, it.episodeGroup, it.episodeTitle) } ?: LiveChannelKey(number, "", "")
    fun channel(sid: String, number: Int): LiveKey = channelHints.remove(sid)?.takeIf { it.number == number }
        ?: IdjApp.instance.library.progress(sid)?.takeIf { it.episodeNumber == number }?.let { LiveKey(number, it.episodeGroup, it.episodeTitle) } ?: LiveKey(number, "", "")

    fun knownCovers(sid: String): List<String> = coverAlternatives.get(sid).orEmpty()

    fun peekCover(sid: String): String {
        previewHints[sid]?.second?.takeIf { it.isNotEmpty() }?.let { return it }
        detailCache[sid]?.first?.cover?.takeIf { it.isNotEmpty() }?.let { return it }
        IdjApp.instance.library.peekCoverSafe(sid).takeIf { it.isNotEmpty() }?.let { return it }
        return ""
    }

    fun peekTitle(sid: String): String {
        previewHints[sid]?.first?.takeIf { it.isNotEmpty() }?.let { return it }
        detailCache[sid]?.first?.title?.takeIf { it.isNotEmpty() }?.let { return it }
        IdjApp.instance.library.peekTitleSafe(sid).takeIf { it.isNotEmpty() }?.let { return it }
        return ""
    }

    fun isDirectVideo(sid: String) = sid.startsWith("direct:")
    fun isLegacyRemoved(sid: String) = sid.startsWith("cms:") || sid.startsWith("tvb:") || sid.startsWith("tvl:")
    fun isHongguo(sid: String) = !isDirectVideo(sid) && !isLegacyRemoved(sid) && !PluginVideo.isPlugin(sid) &&
    fun isCMS(sid: String) = sid.startsWith("cms:")
    fun isTVBox(sid: String) = TVBoxId.isVod(sid)
    /** A live channel list: no timeline, no progress, never cached. */
    fun isLive(sid: String) = TVBoxId.isLive(sid)
    fun isHongguo(sid: String) = !isDirectVideo(sid) && !TVBoxId.isTVBox(sid) && !isCMS(sid) && !PluginVideo.isPlugin(sid) &&
        !app.iduanju.core.huangguo.HuangguoClient.isHuangguo(sid) && !TGVideo.isTG(sid)

    /**
     * When the external Hongguo plugin (`com.iduanju.hongguo`) is installed and enabled, route legacy
     * bare-numeric Hongguo history/favorite SIDs through it so plugin updates immediately apply to existing
     * watch history records too.
     */
    private fun activeHongguoPlugin(): PluginVideo? {
        val store = IdjApp.instance.plugins
        val rec = store.plugins.firstOrNull { it.id == "com.iduanju.hongguo" && it.enabled } ?: return null
        return runCatching { store.video(rec.id) }.getOrNull()
    }

    /** Clears cached details for a plugin (and legacy Hongguo keys when the Hongguo plugin changes). */
    fun invalidatePlugin(pluginId: String) {
        val it = detailCache.entries.iterator()
        while (it.hasNext()) {
            val key = it.next().key
            if (PluginVideo.pluginId(key) == pluginId || (pluginId == "com.iduanju.hongguo" && isHongguo(key))) {
                it.remove()
            }
        }
    }

    fun invalidateAll() {
        detailCache.clear()
    }

    private val directVideos = java.util.concurrent.ConcurrentHashMap<String, Pair<HGSeriesDetail, HGStream>>()

    fun registerDirectVideo(title: String, cover: String, source: String, stream: HGStream): String {
        if (directVideos.size > 32) {
            directVideos.keys.take(16).forEach { directVideos.remove(it) }
        }
        val sid = "direct:" + java.util.UUID.randomUUID().toString()
        val detail = HGSeriesDetail(
            seriesId = sid,
            title = title,
            cover = cover,
            totalEps = 1,
            episodes = listOf(HGEpisode(1, sid, 0, title)),
            source = source,
        )
        directVideos[sid] = detail to stream
        rememberPreview(sid, title, cover)
        return sid
    }

    private fun cmsSite(sid: String) = MacCMS.parseSid(sid)?.first?.let { IdjApp.instance.cms.site(it) }
        ?: throw ProviderException.invalid("采集站已删除")

    private fun plugin(sid: String): PluginVideo = PluginVideo.pluginId(sid)?.let { IdjApp.instance.plugins.video(it) }
        ?: throw ProviderException.invalid("插件已删除")

    private inline fun <T> friendly(f: () -> T): T = try { f() } catch (e: PluginException) { throw ProviderException(e.friendly) }

    private fun cachedDetail(sid: String): HGSeriesDetail? {
        val hit = detailCache[sid] ?: return null
        if (System.currentTimeMillis() - hit.second < DETAIL_TTL_MS &&
            (hit.first.episodes.isNotEmpty() || hit.first.nestedItems.isNotEmpty() || hit.first.blocks.isNotEmpty())
        ) return hit.first
        if (System.currentTimeMillis() - hit.second < DETAIL_TTL_MS && hit.first.episodes.isNotEmpty()) return hit.first
        detailCache.remove(sid, hit)
        return null
    }

    fun detail(sid: String, web: Boolean = true): HGSeriesDetail {
        cachedDetail(sid)?.let { cached ->
            if (!web || !isHongguo(sid) || cached.cast.isNotEmpty() || cached.tags.isNotEmpty()) return cached
        }
        val lock = detailLocks.computeIfAbsent(sid) { Any() }
        return synchronized(lock) {
            cachedDetail(sid)?.let { cached ->
                if (!web || !isHongguo(sid) || cached.cast.isNotEmpty() || cached.tags.isNotEmpty()) return@synchronized cached
                val enriched = enrich(sid, cached) ?: cached
                return@synchronized enriched
            }
            val loaded = when {
                isDirectVideo(sid) -> directVideos[sid]?.first ?: throw ProviderException.invalid("视频块已过期，请返回重试")
                isLegacyRemoved(sid) -> throw ProviderException.invalid("已不再支持 TVBox / 苹果 CMS 片源")
                TVBoxId.isTVBox(sid) -> IdjApp.instance.tvbox.detail(sid).also { if (it.title.isEmpty()) it.title = peekTitle(sid); if (it.cover.isEmpty()) it.cover = peekCover(sid) }
                isCMS(sid) -> MacCMS.detail(cmsSite(sid), sid)
                PluginVideo.isPlugin(sid) -> friendly {
                    plugin(sid).detail(
                        seriesSid = sid,
                        fallbackTitle = peekTitle(sid),
                        fallbackCover = peekCover(sid),
                    )
                }
                app.iduanju.core.huangguo.HuangguoClient.isHuangguo(sid) -> IdjApp.instance.huangguo.detail(sid)
                TGVideo.isTG(sid) -> {
                    val app = IdjApp.instance
                    val cached = app.tdlib.cachedPost(sid) ?: app.tg.findPost(sid)
                    val ch = if (sid.startsWith("tg:")) app.tg.channel(sid.removePrefix("tg:").substringBefore(':')) else null
                    TGVideo.detail(app.tg.client, sid, ch, cached)
                }
                else -> {
                    val hgPlugin = activeHongguoPlugin()
                    if (hgPlugin != null) {
                        friendly { hgPlugin.detail(PluginVideo.sid("com.iduanju.hongguo", sid)) }
                    } else {
                        IdjApp.instance.hongguo.detail(sid, web)
                    }
                }
            }
            if ((loaded.episodes.isNotEmpty() || loaded.nestedItems.isNotEmpty() || loaded.blocks.isNotEmpty()) && !loaded.isLive) {
                detailCache[sid] = loaded to System.currentTimeMillis()
            }
            if (loaded.episodes.isNotEmpty() && !isLive(sid)) detailCache[sid] = loaded to System.currentTimeMillis()
            rememberPreview(sid, loaded.title, loaded.cover)
            loaded
        }
    }

    /** Loads the next page of `detail({ mode: "list" })`, deduplicating and updating the detail cache. */
    suspend fun loadNestedNextPage(sid: String, current: HGSeriesDetail): HGSeriesDetail {
        if (!PluginVideo.isPlugin(sid)) return current.copy(nestedHasMore = false)
        val nextPage = maxOf(2, current.nestedNextPage)
        val incoming = withContext(Dispatchers.IO) {
            friendly { plugin(sid).detail(sid, page = nextPage, cursor = current.nestedNextCursor) }
        }
        val seen = HashSet<String>(current.nestedItems.size + incoming.nestedItems.size)
        val mergedItems = ArrayList<app.iduanju.core.hongguo.HGSeries>(current.nestedItems.size + incoming.nestedItems.size)
        for (item in current.nestedItems) {
            if (seen.add(item.seriesId)) mergedItems += item
        }
        var added = 0
        for (item in incoming.nestedItems) {
            if (seen.add(item.seriesId)) {
                mergedItems += item
                added++
            }
        }
        val merged = current.copy(
            nestedItems = mergedItems,
            nestedTotal = maxOf(current.nestedTotal, incoming.nestedTotal, mergedItems.size),
            nestedHasMore = added > 0 && incoming.nestedHasMore,
            nestedNextPage = maxOf(nextPage + 1, incoming.nestedNextPage),
            nestedNextCursor = incoming.nestedNextCursor,
        )
        detailCache[sid] = merged to System.currentTimeMillis()
        return merged
    }

    /** [detail] off the main thread. */
    /**
     * [detail] off the main thread. A TVBox lookup ends together with its caller: the site may have only one thread, and what
     * the user opens next must not wait for what was left.
     */
    suspend fun load(sid: String): HGSeriesDetail {
        if (TGVideo.isTG(sid) && cachedDetail(sid) == null) {
            ensureTGPost(sid)
        }
        return withContext(Dispatchers.IO) { detail(sid, web = false) }
        return if (TVBoxId.isTVBox(sid)) runInterruptible(Dispatchers.IO) { detail(sid, web = false) } else withContext(Dispatchers.IO) { detail(sid, web = false) }
    }

    private suspend fun ensureTGPost(sid: String) {
        val app = IdjApp.instance
        val cached = app.tdlib.cachedPost(sid) ?: app.tg.findPost(sid)
        val td = app.tdlib
        val canUseTdlib = td.engineAvailable && (td.authState.isReady || td.authState.isStarting || td.hasLocalSession)
        resolveTGPostIfNeeded(
            sid = sid,
            cached = cached,
            canUseTdlib = canUseTdlib,
            ensureStarted = {
                if (!td.authState.isReady && !td.authState.isStarting && td.hasLocalSession) {
                    runCatching { td.bootstrap() }
                }
            },
            resolveViaTdlib = { s -> runCatching { td.resolvePost(s) }.getOrNull() },
        )
    }

    /** Second-pass official web enrichment for Hongguo (cast / tags / rating), mirroring iOS Catalog.enriched. */
    fun enrich(sid: String, base: HGSeriesDetail): HGSeriesDetail? {
        if (!isHongguo(sid) || activeHongguoPlugin() != null || (base.cast.isNotEmpty() && base.tags.isNotEmpty())) return null
        val w = try { app.iduanju.core.hongguo.HGDetailExtras.webDetail(sid) } catch (_: Exception) { return null }
        val cur = cachedDetail(sid) ?: base
        val out = app.iduanju.core.hongguo.HGDetailExtras.enrich(cur, w)
        if (out.episodes.isNotEmpty()) detailCache[sid] = out to System.currentTimeMillis()
        rememberPreview(sid, out.title, out.cover)
        return out
    }

    fun resolve(ep: HGEpisode, force: Boolean = false): HGResolvedVideo = when {
        isDirectVideo(ep.vid) -> {
            val st = directVideos[ep.vid]?.second ?: throw ProviderException.invalid("视频块已过期，请返回重试")
            HGResolvedVideo(vid = ep.vid, url = st.url, streams = listOf(st))
        }
        isLegacyRemoved(ep.vid) -> throw ProviderException.invalid("已不再支持 TVBox / 苹果 CMS 片源")
        TVBoxId.isTVBox(ep.vid) -> IdjApp.instance.tvbox.resolve(ep)
        isCMS(ep.vid) -> MacCMS.resolve(cmsSite(ep.vid), ep)
        PluginVideo.isPlugin(ep.vid) -> friendly { plugin(ep.vid).resolve(ep) }
        app.iduanju.core.huangguo.HuangguoClient.isHuangguo(ep.vid) -> IdjApp.instance.huangguo.resolve(ep)
        TGVideo.isTG(ep.vid) -> {
            val app = IdjApp.instance
            var cached = app.tdlib.cachedPost(ep.vid) ?: app.tg.findPost(ep.vid)
            val idx = TGVideo.parseSid(ep.vid)?.mediaIndex ?: -1
            if (cached?.media?.getOrNull(idx)?.video == null &&
                app.tdlib.engineAvailable &&
                (app.tdlib.authState.isReady || app.tdlib.authState.isStarting || app.tdlib.hasLocalSession)
            ) {
                runCatching { runBlocking(Dispatchers.IO) { ensureTGPost(ep.vid) } }
                cached = app.tdlib.cachedPost(ep.vid) ?: app.tg.findPost(ep.vid)
            }
            TGVideo.resolve(app.tg.client, ep, cached)
        }
        else -> {
            val hgPlugin = activeHongguoPlugin()
            if (hgPlugin != null) {
                friendly { hgPlugin.resolve(ep.copy(vid = PluginVideo.epVid("com.iduanju.hongguo", "", ep.vid))) }
            } else {
                IdjApp.instance.hongguo.resolve(ep.vid, force)
            }
        }
    }
}

/** Resolves a TG/TD post via TDLib when the in-memory channel/TD cache has no playable video at [sid]'s media index. */
internal suspend fun resolveTGPostIfNeeded(
    sid: String,
    cached: TGPost?,
    canUseTdlib: Boolean,
    ensureStarted: suspend () -> Unit = {},
    resolveViaTdlib: suspend (String) -> TGPost?,
): TGPost? {
    val parsed = TGVideo.parseSid(sid) ?: return cached
    if (cached?.media?.getOrNull(parsed.mediaIndex)?.video != null) return cached
    if (!canUseTdlib) return cached
    ensureStarted()
    return resolveViaTdlib(sid) ?: cached
}
