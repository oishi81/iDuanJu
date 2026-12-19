package app.iduanju.manga

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import app.iduanju.core.manga.*
import org.json.JSONArray
import org.json.JSONObject

/** iOS MangaStore: favourites, 继续阅读 (recent) and per-title progress. Offline chapters are not ported. */
class MangaStore(ctx: Context) {
    data class Progress(val item: MangaItem, val chapterId: String, val chapterTitle: String, val page: Int, val pages: Int, val at: Long)
    data class ProgressMeta(
        val deleted: Map<String, Long> = emptyMap(),
    ) {
        fun toJSON(): JSONObject = JSONObject().apply {
            put("deleted", JSONObject().apply { deleted.forEach { (k, v) -> put(k, v) } })
        }
        companion object {
            fun fromJSON(raw: String?): ProgressMeta = if (raw.isNullOrBlank()) ProgressMeta() else runCatching { fromJSON(JSONObject(raw)) }.getOrDefault(ProgressMeta())
            fun fromJSON(o: JSONObject?): ProgressMeta {
                if (o == null) return ProgressMeta()
                val d = LinkedHashMap<String, Long>()
                o.optJSONObject("deleted")?.let { j -> j.keys().forEach { k -> d[k] = j.optLong(k, 0L) } }
                return ProgressMeta(d)
            }
        }
    }
    data class FavMeta(
        val added: Map<String, Long> = emptyMap(),
        val deleted: Map<String, Long> = emptyMap(),
    ) {
        fun toJSON(): JSONObject = JSONObject().apply {
            put("added", JSONObject().apply { added.forEach { (k, v) -> put(k, v) } })
            put("deleted", JSONObject().apply { deleted.forEach { (k, v) -> put(k, v) } })
        }
        companion object {
            fun fromJSON(raw: String?): FavMeta = if (raw.isNullOrBlank()) FavMeta() else runCatching { fromJSON(JSONObject(raw)) }.getOrDefault(FavMeta())
            fun fromJSON(o: JSONObject?): FavMeta {
                if (o == null) return FavMeta()
                val a = LinkedHashMap<String, Long>(); o.optJSONObject("added")?.let { j -> j.keys().forEach { k -> a[k] = j.optLong(k, 0L) } }
                val d = LinkedHashMap<String, Long>(); o.optJSONObject("deleted")?.let { j -> j.keys().forEach { k -> d[k] = j.optLong(k, 0L) } }
                return FavMeta(a, d)
            }
        }
    }

    private val sp = ctx.getSharedPreferences("idj", Context.MODE_PRIVATE)
    val favorites = mutableStateListOf<MangaItem>()
    private val favAdded = LinkedHashMap<String, Long>()
    private val favDeleted = LinkedHashMap<String, Long>()
    val progress = mutableStateMapOf<String, Progress>()
    private val progressDeleted = LinkedHashMap<String, Long>()
    /** Items handed between screens by id (nav routes carry only the id). */
    val cache = HashMap<String, MangaItem>()
    private val builtins: List<MangaProvider> = emptyList()
    private val pluginProviders = HashMap<String, MangaProvider>()
    /** Enabled comic plugins only (zero built-in third-party manga sources; adult ones behind adult gate). */
    val providers: List<MangaProvider> get() {
        val app = app.iduanju.IdjApp.instance
        return app.plugins.visible(app.settings.adultUnlocked).filter { it.type == "comic" }.mapNotNull { p ->
        return app.plugins.visible(app.cms.adultUnlocked).filter { it.type == "comic" }.mapNotNull { p ->
            pluginProviders["p." + p.id] ?: runCatching { app.plugins.comic(p.id) }.getOrNull()?.also { pluginProviders["p." + p.id] = it }
        }
    }
    fun providerOrNull(source: String): MangaProvider? = providers.firstOrNull { it.source == source }
    fun provider(source: String): MangaProvider = providerOrNull(source) ?: MissingMangaProvider(source)

    private class MissingMangaProvider(override val source: String) : MangaProvider {
        override val label: String = "未安装插件"
        override val note: String = "请先在「插件管理」安装或启用对应漫画插件"
        override val categories: List<MangaCategory> = emptyList()
        override val imageHeaders: Map<String, String> = emptyMap()
        override fun list(c: MangaCategory, page: Int) = throw IllegalStateException("对应漫画插件未安装或已禁用")
        override fun search(q: String, page: Int) = throw IllegalStateException("对应漫画插件未安装或已禁用")
        override fun detail(m: MangaItem) = throw IllegalStateException("对应漫画插件未安装或已禁用")
        override fun pages(m: MangaItem, c: MangaChapter) = throw IllegalStateException("对应漫画插件未安装或已禁用")
    }

    init { reloadFromPrefs() }

    fun favMeta(): FavMeta = FavMeta(favAdded.toMap(), favDeleted.toMap())
    fun progressMeta(): ProgressMeta = ProgressMeta(progressDeleted.toMap())

    fun reloadFromPrefs() {
        favorites.clear()
        favAdded.clear()
        favDeleted.clear()
        progress.clear()
        progressDeleted.clear()
        pluginProviders.clear()
        runCatching { val a = JSONArray(sp.getString("stv.manga.favorites", "[]")); for (i in 0 until a.length()) favorites.add(MangaItem.from(a.getJSONObject(i))) }
        val meta = FavMeta.fromJSON(sp.getString("stv.manga.favMeta", null))
        favAdded.putAll(meta.added)
        favDeleted.putAll(meta.deleted)
        runCatching { val a = JSONArray(sp.getString("stv.manga.progress", "[]")); for (i in 0 until a.length()) a.getJSONObject(i).let { o ->
            val it = MangaItem.from(o.getJSONObject("item")); progress[it.id] = Progress(it, o.optString("chapterId"), o.optString("chapterTitle"), o.optInt("page"), o.optInt("pages"), o.optLong("at")) } }
        val pMeta = ProgressMeta.fromJSON(sp.getString("stv.manga.progressMeta", null))
        progressDeleted.putAll(pMeta.deleted)
    }
    val recent get() = progress.values.sortedByDescending { it.at }
    fun isFavorite(m: MangaItem) = favorites.any { it.id == m.id }
    fun toggleFavorite(m: MangaItem) {
        val now = System.currentTimeMillis()
        if (isFavorite(m)) {
            val prevAdd = favAdded[m.id] ?: 0L
            favorites.removeAll { it.id == m.id }
            favAdded.remove(m.id)
            favDeleted[m.id] = maxOf(now, prevAdd + 1L, (favDeleted[m.id] ?: 0L) + 1L)
        } else {
            val prevDel = favDeleted[m.id] ?: 0L
            favorites.add(0, m)
            favAdded[m.id] = maxOf(now, prevDel + 1L)
            favDeleted.remove(m.id)
        }
        sp.edit()
            .putString("stv.manga.favorites", JSONArray(favorites.map { it.json() }).toString())
            .putString("stv.manga.favMeta", favMeta().toJSON().toString())
            .apply()
    }

    fun mergePortableFavorites(incomingItems: List<MangaItem>, incomingMeta: FavMeta) {
        val (merged, mergedMeta) = mergeFavoritesState(favorites.toList(), favMeta(), incomingItems, incomingMeta)
        favorites.clear(); favorites.addAll(merged)
        favAdded.clear(); favAdded.putAll(mergedMeta.added)
        favDeleted.clear(); favDeleted.putAll(mergedMeta.deleted)
        sp.edit()
            .putString("stv.manga.favorites", JSONArray(favorites.map { it.json() }).toString())
            .putString("stv.manga.favMeta", mergedMeta.toJSON().toString())
            .apply()
    }

    fun mergePortableProgress(incomingItems: List<Progress>, incomingMeta: ProgressMeta) {
        val (merged, mergedMeta) = mergeProgressState(progress.values.toList(), progressMeta(), incomingItems, incomingMeta)
        progress.clear()
        for (p in merged) progress[p.item.id] = p
        progressDeleted.clear()
        progressDeleted.putAll(mergedMeta.deleted)
        persistProgress()
    }

    private fun trimProgressDeleted() {
        if (progressDeleted.size > 400) {
            val keep = progressDeleted.entries.sortedByDescending { it.value }.take(400)
            progressDeleted.clear()
            for ((k, v) in keep) progressDeleted[k] = v
        }
    }

    private fun persistProgress() {
        sp.edit()
            .putString("stv.manga.progress", JSONArray(recent.take(100).map { p ->
                JSONObject().put("item", p.item.json()).put("chapterId", p.chapterId).put("chapterTitle", p.chapterTitle)
                    .put("page", p.page).put("pages", p.pages).put("at", p.at)
            }).toString())
            .putString("stv.manga.progressMeta", progressMeta().toJSON().toString())
            .apply()
    }

    companion object {
        fun mergeProgressState(
            localItems: List<Progress>,
            localMeta: ProgressMeta,
            incomingItems: List<Progress>,
            incomingMeta: ProgressMeta,
        ): Pair<List<Progress>, ProgressMeta> {
            val deleted = LinkedHashMap(localMeta.deleted)
            for ((k, v) in incomingMeta.deleted) if (v > (deleted[k] ?: 0L)) deleted[k] = v
            val byId = LinkedHashMap<String, Progress>()
            for (p in localItems + incomingItems) {
                val cur = byId[p.item.id]
                if (cur == null || p.at >= cur.at) byId[p.item.id] = p
            }
            val alive = ArrayList<Progress>()
            for ((id, p) in byId) {
                val d = deleted[id] ?: 0L
                if (d > 0L && p.at <= d) continue
                if (d > 0L && p.at > d) deleted.remove(id)
                alive += p
            }
            alive.sortByDescending { it.at }
            val trimmedDeleted = if (deleted.size > 400) deleted.entries.sortedByDescending { it.value }.take(400).associate { it.key to it.value } else deleted
            return alive.take(100) to ProgressMeta(trimmedDeleted)
        }

        fun mergeFavoritesState(
            localItems: List<MangaItem>,
            localMeta: FavMeta,
            incomingItems: List<MangaItem>,
            incomingMeta: FavMeta,
        ): Pair<List<MangaItem>, FavMeta> {
            val added = LinkedHashMap(localMeta.added)
            for ((k, v) in incomingMeta.added) if (v > (added[k] ?: 0L)) added[k] = v
            val deleted = LinkedHashMap(localMeta.deleted)
            for ((k, v) in incomingMeta.deleted) if (v > (deleted[k] ?: 0L)) deleted[k] = v
            val byId = LinkedHashMap<String, MangaItem>()
            for (m in incomingItems + localItems) if (!byId.containsKey(m.id)) byId[m.id] = m
            val aliveIds = ArrayList<String>()
            for (id in byId.keys) {
                val a = added[id] ?: 0L
                val d = deleted[id] ?: 0L
                if (d > 0L && a <= d) continue
                if (d > 0L && a > d) deleted.remove(id)
                aliveIds += id
            }
            aliveIds.sortByDescending { added[it] ?: 0L }
            val aliveSet = aliveIds.toHashSet()
            val trimmedAdded = added.filterKeys { it in aliveSet }
            val trimmedDeleted = if (deleted.size > 400) deleted.entries.sortedByDescending { it.value }.take(400).associate { it.key to it.value } else deleted
            return aliveIds.mapNotNull { byId[it] } to FavMeta(trimmedAdded, trimmedDeleted)
        }
    }
    fun record(m: MangaItem, c: MangaChapter, page: Int, of: Int) {
        val now = System.currentTimeMillis()
        val prevDel = progressDeleted[m.id] ?: 0L
        val ts = maxOf(now, prevDel + 1L)
        progress[m.id] = Progress(m, c.chapterId, c.title, page, of, ts)
        if (prevDel > 0L) progressDeleted.remove(m.id)
        persistProgress()
    }

    fun removeProgress(id: String) {
        val now = System.currentTimeMillis()
        val prevAt = progress[id]?.at ?: 0L
        progress.remove(id)
        progressDeleted[id] = maxOf(now, prevAt + 1L, (progressDeleted[id] ?: 0L) + 1L)
        trimProgressDeleted()
        persistProgress()
    }

    fun clearProgress(ids: Collection<String>? = null) {
        val now = System.currentTimeMillis()
        val targets = ids?.toList() ?: progress.keys.toList()
        if (targets.isEmpty()) return
        for (id in targets) {
            val prevAt = progress[id]?.at ?: 0L
            progress.remove(id)
            progressDeleted[id] = maxOf(now, prevAt + 1L, (progressDeleted[id] ?: 0L) + 1L)
        }
        trimProgressDeleted()
        persistProgress()
    }

    fun put(m: MangaItem): String { cache[m.id] = m; return m.id }
}
