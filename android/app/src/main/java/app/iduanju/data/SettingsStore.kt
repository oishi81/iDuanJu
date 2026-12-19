package app.iduanju.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

data class HomeFolder(
    val id: String,
    val name: String,
    val icon: String = "folder",
    val sourceKeys: List<String> = emptyList(),
    val lastActiveKey: String? = null,
    val locked: Boolean = false,
)

/**
 * Pure canonical bottom-tab ordering & custom-label rules shared by phone dock, tablet rail, TV rail, and Sync v2
 * (`portable.homePrefs.bottomTabOrder` / `portable.homePrefs.bottomTabLabels`).
 * Preserves foreign platform keys (e.g. desktop `"comic"`, `"telegram"`) during local edits and sync roundtrips.
 */
object BottomTabPrefs {
    const val KEY_HOME = "home"
    const val KEY_DISCOVER = "discover"
    const val KEY_MUSIC = "music"
    const val KEY_NOVEL = "novel"
    const val KEY_PROFILE = "profile"
    const val KEY_TVBOX = "tvbox"
    const val MAX_LABEL_LENGTH = 12

    val DEFAULT_ORDER: List<String> = listOf(KEY_HOME, KEY_DISCOVER, KEY_TVBOX, KEY_MUSIC, KEY_NOVEL, KEY_PROFILE)
    val DEFAULT_LABELS: Map<String, String> = mapOf(
        KEY_HOME to "首页",
        KEY_DISCOVER to "找剧",
        KEY_TVBOX to "TVBox",
        KEY_MUSIC to "音乐",
        KEY_NOVEL to "小说",
        KEY_PROFILE to "我的",
    )
    private val TV_CANONICAL_KEYS: List<String> = listOf(KEY_HOME, KEY_DISCOVER, KEY_PROFILE)

    fun routeForKey(key: String): String? = when (key) {
        KEY_HOME -> "home"
        KEY_DISCOVER -> "category"
        KEY_TVBOX -> "tvbox"
        KEY_MUSIC -> "music"
        KEY_NOVEL -> "novel"
        KEY_PROFILE -> "profile"
        else -> null
    }

    fun keyForRoute(route: String): String? = when (route) {
        "home" -> KEY_HOME
        "category" -> KEY_DISCOVER
        "tvbox" -> KEY_TVBOX
        "music" -> KEY_MUSIC
        "novel" -> KEY_NOVEL
        "profile" -> KEY_PROFILE
        else -> null
    }

    fun orderedKeys(savedOrder: List<String>, showMusic: Boolean, showNovel: Boolean, showTVBox: Boolean = false): List<String> {
        val visible = buildList {
            add(KEY_HOME)
            add(KEY_DISCOVER)
            if (showTVBox) add(KEY_TVBOX)
            if (showMusic) add(KEY_MUSIC)
            if (showNovel) add(KEY_NOVEL)
            add(KEY_PROFILE)
        }
        if (savedOrder.isEmpty()) return visible
        val visibleSet = visible.toHashSet()
        val out = ArrayList<String>(visible.size)
        for (raw in savedOrder) {
            val k = raw.trim()
            if (k in visibleSet && k !in out) out.add(k)
        }
        for (k in visible) {
            if (k !in out) out.add(k)
        }
        return out
    }

    /** Projects shared order onto Android TV's `{home, discover, profile}` rail tabs (keeping TV `search` separate). */
    fun orderedTvTabKeys(savedOrder: List<String>): List<String> {
        if (savedOrder.isEmpty()) return TV_CANONICAL_KEYS
        val allowed = TV_CANONICAL_KEYS.toHashSet()
        val out = ArrayList<String>(TV_CANONICAL_KEYS.size)
        for (raw in savedOrder) {
            val k = raw.trim()
            if (k in allowed && k !in out) out.add(k)
        }
        for (k in TV_CANONICAL_KEYS) {
            if (k !in out) out.add(k)
        }
        return out
    }

    fun displayLabel(labels: Map<String, String>, key: String, defaultLabel: String = DEFAULT_LABELS[key] ?: key): String =
        labels[key]?.trim()?.take(MAX_LABEL_LENGTH)?.takeIf { it.isNotEmpty() } ?: defaultLabel

    fun sanitizeOrder(raw: List<String>): List<String> =
        raw.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /** Merges a reordered visible subset while preserving hidden tabs and foreign desktop keys (`comic`, `telegram`). */
    fun mergeOrderPreservingForeign(existingOrder: List<String>, newVisibleOrder: List<String>): List<String> {
        val cleanNew = sanitizeOrder(newVisibleOrder)
        val newSet = cleanNew.toHashSet()
        val extras = existingOrder.map { it.trim() }.filter { it.isNotEmpty() && it !in newSet }.distinct()
        return cleanNew + extras
    }

    fun updateLabel(existingLabels: Map<String, String>, key: String, label: String?): Map<String, String> {
        val k = key.trim()
        if (k.isEmpty()) return existingLabels
        val clean = label?.trim().orEmpty().take(MAX_LABEL_LENGTH)
        val next = LinkedHashMap(existingLabels)
        if (clean.isEmpty() || clean == DEFAULT_LABELS[k]) next.remove(k) else next[k] = clean
        return next
    }

    fun sanitizeLabels(raw: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        raw.forEach { (k, v) ->
            val ck = k.trim()
            val cv = v.trim().take(MAX_LABEL_LENGTH)
            if (ck.isNotEmpty() && cv.isNotEmpty()) out[ck] = cv
        }
        return out
    }
}

/** Public hygiene: optional player device override "did,iid" — never hard-coded. */
class SettingsStore(ctx: Context) {
    private val sp = ctx.getSharedPreferences("idj", Context.MODE_PRIVATE)

    var showChannelsTab by mutableStateOf(sp.getBoolean("stv.home.showChannels", true))
        private set
    var showMangaTab by mutableStateOf(sp.getBoolean("stv.home.showManga", true))
        private set
    var showNovelTab by mutableStateOf(sp.getBoolean("stv.home.showNovel", true))
        private set
    var showMusicTab by mutableStateOf(sp.getBoolean("stv.home.showMusic", true))
        private set
    var autoRefreshSubscriptions by mutableStateOf(sp.getBoolean(KEY_AUTO_REFRESH_SUBS, true))
        private set
    var lastAutoRefreshSubsAt: Long
        get() = sp.getLong(KEY_LAST_AUTO_REFRESH_SUBS_AT, 0L)
        set(v) { sp.edit().putLong(KEY_LAST_AUTO_REFRESH_SUBS_AT, v.coerceAtLeast(0L)).apply() }
    private val bottomTabOrderState = mutableStateOf<List<String>>(readStringList(KEY_BOTTOM_TAB_ORDER))
    val bottomTabOrder: List<String> get() = bottomTabOrderState.value
    private val bottomTabLabelsState = mutableStateOf<Map<String, String>>(readRawStringMap(KEY_BOTTOM_TAB_LABELS))
    val bottomTabLabels: Map<String, String> get() = bottomTabLabelsState.value
    private val adultState = mutableStateOf(sp.getBoolean("gate.adult", false))
    /** Compose state so home / search / 频道 / 漫画 re-filter as soon as the gate changes in 我的. */
    var adultUnlocked: Boolean
        get() = adultState.value
        set(v) { adultState.value = v; sp.edit().putBoolean("gate.adult", v).apply() }
    var liveFavoriteChannels by mutableStateOf<Set<String>>(readStringList(KEY_LIVE_FAVORITES).toSet())
    var showTVBoxTab by mutableStateOf(sp.getBoolean("stv.home.showTVBox", false))
        private set
    var enableCMS by mutableStateOf(sp.getBoolean("stv.sources.enableCMS", false))
        private set
    /** Default OFF: prevents untrusted TVBox spider JARs from executing native code or writing .so files unless opted in. */
    var allowTVBoxJar by mutableStateOf(sp.getBoolean("stv.tvbox.allowJar", false))
        private set
    /** Default ON: blocks TVBox JAR archives that bundle native .so / ELF binaries. */
    var blockTVBoxJarSo by mutableStateOf(sp.getBoolean("stv.tvbox.blockJarSo", true))
        private set
    var homeOrder by mutableStateOf<List<String>>(readStringList(KEY_HOME_ORDER))
        private set
    var homeHidden by mutableStateOf<Set<String>>(readStringList(KEY_HOME_HIDDEN).toSet() - "hongguo")
        private set
    var homeFolders by mutableStateOf<List<HomeFolder>>(readFolders())
        private set
    var homeAliases by mutableStateOf<Map<String, String>>(readStringMap(KEY_HOME_ALIASES))
        private set
    var pinnedSearchSources by mutableStateOf<List<String>>(readStringList(KEY_PINNED_SEARCH))
        private set
    var unlockedFolderIds by mutableStateOf<Set<String>>(emptySet())
        private set

    fun updateShowChannelsTab(on: Boolean) { showChannelsTab = on; sp.edit().putBoolean("stv.home.showChannels", on).apply() }
    fun updateShowMangaTab(on: Boolean) { showMangaTab = on; sp.edit().putBoolean("stv.home.showManga", on).apply() }
    fun updateShowNovelTab(on: Boolean) { showNovelTab = on; sp.edit().putBoolean("stv.home.showNovel", on).apply() }
    fun updateShowMusicTab(on: Boolean) { showMusicTab = on; sp.edit().putBoolean("stv.home.showMusic", on).apply() }
    fun updateAutoRefreshSubscriptions(on: Boolean) {
        autoRefreshSubscriptions = on
        sp.edit().putBoolean(KEY_AUTO_REFRESH_SUBS, on).apply()
    }

    fun orderedBottomTabKeys(
        showMusic: Boolean = showMusicTab,
        showNovel: Boolean = showNovelTab,
        showTVBox: Boolean = showTVBoxTab,
    ): List<String> = BottomTabPrefs.orderedKeys(bottomTabOrder, showMusic, showNovel, showTVBox)

    fun bottomTabDisplayLabel(key: String, defaultLabel: String = BottomTabPrefs.DEFAULT_LABELS[key] ?: key): String =
        BottomTabPrefs.displayLabel(bottomTabLabels, key, defaultLabel)

    fun setBottomTabOrder(order: List<String>) {
        val merged = BottomTabPrefs.mergeOrderPreservingForeign(bottomTabOrderState.value, order)
        if (merged == bottomTabOrderState.value) return
        bottomTabOrderState.value = merged
        writeStringList(KEY_BOTTOM_TAB_ORDER, merged)
    }

    fun replaceBottomTabOrderFromSync(order: List<String>) {
        val clean = BottomTabPrefs.sanitizeOrder(order)
        bottomTabOrderState.value = clean
        writeStringList(KEY_BOTTOM_TAB_ORDER, clean)
    }

    fun setBottomTabLabel(key: String, label: String?) {
        val next = BottomTabPrefs.updateLabel(bottomTabLabelsState.value, key, label)
        if (next == bottomTabLabelsState.value) return
        bottomTabLabelsState.value = next
        writeStringMap(KEY_BOTTOM_TAB_LABELS, next)
    }

    fun replaceBottomTabLabelsFromSync(labels: Map<String, String>) {
        val clean = BottomTabPrefs.sanitizeLabels(labels)
        bottomTabLabelsState.value = clean
        writeStringMap(KEY_BOTTOM_TAB_LABELS, clean)
    }

    fun resetBottomTabs() {
        bottomTabOrderState.value = emptyList()
        bottomTabLabelsState.value = emptyMap()
        writeStringList(KEY_BOTTOM_TAB_ORDER, emptyList())
        writeStringMap(KEY_BOTTOM_TAB_LABELS, emptyMap())
    }
    fun isLiveFavorite(name: String): Boolean = name.isNotEmpty() && name in liveFavoriteChannels
    fun toggleLiveFavorite(name: String) {
        if (name.isEmpty()) return
        val next = if (name in liveFavoriteChannels) liveFavoriteChannels - name else liveFavoriteChannels + name
        liveFavoriteChannels = next
        writeStringList(KEY_LIVE_FAVORITES, next.sorted())
    }
    fun updateShowTVBoxTab(on: Boolean) { showTVBoxTab = on; sp.edit().putBoolean("stv.home.showTVBox", on).apply() }
    fun updateEnableCMS(on: Boolean) { enableCMS = on; sp.edit().putBoolean("stv.sources.enableCMS", on).apply() }
    fun updateAllowTVBoxJar(on: Boolean) { allowTVBoxJar = on; sp.edit().putBoolean("stv.tvbox.allowJar", on).apply() }
    fun updateBlockTVBoxJarSo(on: Boolean) { blockTVBoxJarSo = on; sp.edit().putBoolean("stv.tvbox.blockJarSo", on).apply() }

    fun isHiddenOnHome(key: String): Boolean = key != "hongguo" && key in homeHidden

    fun setHomeHidden(key: String, hidden: Boolean) {
        if (key == "hongguo") return
        val next = if (hidden) homeHidden + key else homeHidden - key
        if (next == homeHidden) return
        homeHidden = next
        writeStringList(KEY_HOME_HIDDEN, next.sorted())
    }

    fun setHomeHiddenBatch(keys: Collection<String>, hidden: Boolean) {
        val valid = keys.filter { it != "hongguo" }
        if (valid.isEmpty()) return
        val next = if (hidden) homeHidden + valid else homeHidden - valid.toSet()
        if (next == homeHidden) return
        homeHidden = next
        writeStringList(KEY_HOME_HIDDEN, next.sorted())
    }

    fun clearHomeHidden() {
        if (homeHidden.isEmpty()) return
        homeHidden = emptySet()
        sp.edit().remove(KEY_HOME_HIDDEN).apply()
    }

    fun orderedKeys(activeKeys: List<String>): List<String> {
        val order = homeOrder
        if (order.isEmpty()) return activeKeys
        val rank = HashMap<String, Int>(order.size)
        order.forEachIndexed { idx, k -> rank.putIfAbsent(k, idx) }
        val known = activeKeys.filter { it in rank }.sortedBy { rank[it]!! }
        val fresh = activeKeys.filter { it !in rank }
        return known + fresh
    }

    fun updateHomeOrder(orderedVisibleKeys: List<String>) {
        val visibleSet = orderedVisibleKeys.toHashSet()
        val hiddenSaved = homeOrder.filter { it !in visibleSet }
        val merged = orderedVisibleKeys + hiddenSaved
        if (merged == homeOrder) return
        homeOrder = merged
        writeStringList(KEY_HOME_ORDER, merged)
    }

    fun resetHomeOrder() {
        if (homeOrder.isEmpty()) return
        homeOrder = emptyList()
        sp.edit().remove(KEY_HOME_ORDER).apply()
    }

    private fun readStringList(key: String): List<String> = runCatching {
        val arr = org.json.JSONArray(sp.getString(key, "[]") ?: "[]")
        buildList { for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(::add) }
    }.getOrDefault(emptyList())

    private fun writeStringList(key: String, values: List<String>) {
        sp.edit().putString(key, org.json.JSONArray(values).toString()).apply()
    }

    fun reloadFromPrefs() {
        showChannelsTab = sp.getBoolean("stv.home.showChannels", true)
        showMangaTab = sp.getBoolean("stv.home.showManga", true)
        showNovelTab = sp.getBoolean("stv.home.showNovel", true)
        showMusicTab = sp.getBoolean("stv.home.showMusic", true)
        autoRefreshSubscriptions = sp.getBoolean(KEY_AUTO_REFRESH_SUBS, true)
        bottomTabOrderState.value = readStringList(KEY_BOTTOM_TAB_ORDER)
        bottomTabLabelsState.value = readRawStringMap(KEY_BOTTOM_TAB_LABELS)
        adultState.value = sp.getBoolean("gate.adult", false)
        liveFavoriteChannels = readStringList(KEY_LIVE_FAVORITES).toSet()
        showTVBoxTab = sp.getBoolean("stv.home.showTVBox", false)
        enableCMS = sp.getBoolean("stv.sources.enableCMS", false)
        allowTVBoxJar = sp.getBoolean("stv.tvbox.allowJar", false)
        blockTVBoxJarSo = sp.getBoolean("stv.tvbox.blockJarSo", true)
        homeOrder = readStringList(KEY_HOME_ORDER)
        homeHidden = readStringList(KEY_HOME_HIDDEN).toSet() - "hongguo"
        homeFolders = readFolders()
        homeAliases = readStringMap(KEY_HOME_ALIASES)
        pinnedSearchSources = readStringList(KEY_PINNED_SEARCH)
    }

    fun displayLabel(key: String, fallback: String): String =
        homeAliases[key]?.takeIf { it.isNotBlank() } ?: fallback

    fun setSourceAlias(key: String, alias: String?) {
        val clean = alias?.trim().orEmpty().take(24)
        val next = LinkedHashMap(homeAliases)
        if (clean.isEmpty()) next.remove(key) else next[key] = clean
        homeAliases = next
        writeStringMap(KEY_HOME_ALIASES, next)
    }

    fun setHomeAliasesBulk(incoming: Map<String, String>) {
        if (incoming.isEmpty()) return
        val next = LinkedHashMap(homeAliases)
        incoming.forEach { (k, v) ->
            val nk = normalizeHomeKey(k)
            val cv = v.trim().take(24)
            if (nk.isNotEmpty() && cv.isNotEmpty()) next[nk] = cv
        }
        homeAliases = next
        writeStringMap(KEY_HOME_ALIASES, next)
    }

    fun createFolder(name: String, icon: String = "folder", sourceKeys: List<String>, locked: Boolean = false, insertNearKey: String? = null): HomeFolder {
        val cleanName = name.trim().take(20).ifEmpty { "新建文件夹" }
        val normKeys = sourceKeys.map(::normalizeHomeKey).filter { it.isNotBlank() }.distinct()
        val fid = "f_" + java.util.UUID.randomUUID().toString().replace("-", "").take(8)
        val cleanedExisting = homeFolders.map { f ->
            f.copy(sourceKeys = f.sourceKeys.filterNot { it in normKeys })
        }.filter { it.sourceKeys.isNotEmpty() }
        val folder = HomeFolder(id = fid, name = cleanName, icon = icon, sourceKeys = normKeys, lastActiveKey = normKeys.firstOrNull(), locked = locked)
        val nextFolders = cleanedExisting + folder
        homeFolders = nextFolders
        if (locked) unlockedFolderIds = unlockedFolderIds - fid
        writeFolders(nextFolders)
        setHomeHiddenBatch(normKeys, false)

        val token = "folder:$fid"
        val curOrder = homeOrder.toMutableList()
        val idx = insertNearKey?.let { curOrder.indexOf(it) } ?: -1
        if (idx >= 0) curOrder.add(idx, token) else curOrder.add(0, token)
        homeOrder = curOrder
        writeStringList(KEY_HOME_ORDER, curOrder)
        return folder
    }

    fun updateFolder(updated: HomeFolder) {
        val normKeys = updated.sourceKeys.map(::normalizeHomeKey).filter { it.isNotBlank() }.distinct()
        if (normKeys.isEmpty()) {
            dissolveFolder(updated.id, foldMembers = false)
            return
        }
        val cleanName = updated.name.trim().take(20).ifEmpty { "文件夹" }
        val resolvedLast = updated.lastActiveKey?.let(::normalizeHomeKey)?.takeIf { it in normKeys } ?: normKeys.first()
        val next = homeFolders.mapNotNull { f ->
            if (f.id == updated.id) {
                updated.copy(name = cleanName, sourceKeys = normKeys, lastActiveKey = resolvedLast)
            } else {
                val rem = f.sourceKeys.filterNot { it in normKeys }
                if (rem.isEmpty()) null else f.copy(sourceKeys = rem, lastActiveKey = f.lastActiveKey?.takeIf { it in rem } ?: rem.first())
            }
        }
        homeFolders = next
        if (updated.locked) unlockedFolderIds = unlockedFolderIds - updated.id
        writeFolders(next)
        setHomeHiddenBatch(normKeys, false)
    }

    fun replaceFoldersFromSync(folders: List<HomeFolder>) {
        val normalized = folders.mapNotNull { f ->
            val keys = f.sourceKeys.map(::normalizeHomeKey).filter { it.isNotBlank() }.distinct()
            if (keys.isEmpty()) null else f.copy(
                name = f.name.trim().take(20).ifEmpty { "文件夹" },
                sourceKeys = keys,
                lastActiveKey = f.lastActiveKey?.let(::normalizeHomeKey)?.takeIf { it in keys } ?: keys.first(),
            )
        }
        // 空列表也照写：同步结果里没有文件夹即表示全部删除
        homeFolders = normalized
        writeFolders(normalized)
    }

    fun moveSourceToFolder(sourceKey: String, folderId: String) {
        val norm = normalizeHomeKey(sourceKey)
        if (homeFolders.none { it.id == folderId }) return
        val next = homeFolders.mapNotNull { f ->
            if (f.id == folderId) {
                val keys = (f.sourceKeys.filterNot { it == norm } + norm).distinct()
                f.copy(sourceKeys = keys, lastActiveKey = norm)
            } else {
                val rem = f.sourceKeys.filterNot { it == norm }
                if (rem.isEmpty()) null else f.copy(sourceKeys = rem, lastActiveKey = f.lastActiveKey?.takeIf { it in rem } ?: rem.first())
            }
        }
        homeFolders = next
        writeFolders(next)
        setHomeHidden(norm, false)
    }

    fun removeSourceFromFolder(sourceKey: String) {
        val norm = normalizeHomeKey(sourceKey)
        val next = homeFolders.mapNotNull { f ->
            if (norm !in f.sourceKeys) f
            else {
                val rem = f.sourceKeys.filterNot { it == norm }
                if (rem.isEmpty()) null else f.copy(sourceKeys = rem, lastActiveKey = f.lastActiveKey?.takeIf { it in rem } ?: rem.first())
            }
        }
        if (next != homeFolders) {
            val aliveTokens = next.map { "folder:${it.id}" }.toSet()
            homeFolders = next
            writeFolders(next)
            val cleanedOrder = homeOrder.filter { !it.startsWith("folder:") || it in aliveTokens }
            if (cleanedOrder != homeOrder) {
                homeOrder = cleanedOrder
                writeStringList(KEY_HOME_ORDER, cleanedOrder)
            }
        }
    }

    fun setFolderLastActive(folderId: String, sourceKey: String) {
        val norm = normalizeHomeKey(sourceKey)
        val next = homeFolders.map { f ->
            if (f.id == folderId && f.lastActiveKey != norm) f.copy(lastActiveKey = norm) else f
        }
        if (next != homeFolders) {
            homeFolders = next
            writeFolders(next)
        }
    }

    fun dissolveFolder(folderId: String, foldMembers: Boolean = false) {
        val target = homeFolders.firstOrNull { it.id == folderId } ?: return
        val next = homeFolders.filterNot { it.id == folderId }
        homeFolders = next
        unlockedFolderIds = unlockedFolderIds - folderId
        writeFolders(next)
        val token = "folder:$folderId"
        val curOrder = homeOrder.toMutableList()
        val pos = curOrder.indexOf(token)
        if (pos >= 0) {
            curOrder.removeAt(pos)
            val toInsert = target.sourceKeys.filterNot { it in curOrder }
            curOrder.addAll(pos.coerceAtMost(curOrder.size), toInsert)
            homeOrder = curOrder
            writeStringList(KEY_HOME_ORDER, curOrder)
        }
        if (foldMembers) setHomeHiddenBatch(target.sourceKeys, true)
    }

    fun markFolderUnlocked(folderId: String, unlocked: Boolean = true) {
        unlockedFolderIds = if (unlocked) unlockedFolderIds + folderId else unlockedFolderIds - folderId
    }

    fun relockFolders() {
        if (unlockedFolderIds.isNotEmpty()) unlockedFolderIds = emptySet()
    }

    fun pinTopBarToken(token: String, visibleTokens: List<String>) {
        val next = listOf(token) + visibleTokens.filterNot { it == token }
        if (!token.startsWith("folder:")) setHomeHidden(token, false)
        updateHomeOrder(next)
    }

    fun isPinnedSearch(sourceKey: String): Boolean = sourceKey in pinnedSearchSources

    fun togglePinnedSearch(sourceKey: String) {
        val next = if (sourceKey in pinnedSearchSources) pinnedSearchSources - sourceKey else listOf(sourceKey) + pinnedSearchSources
        pinnedSearchSources = next
        writeStringList(KEY_PINNED_SEARCH, next)
    }

    fun setPinnedSearchSourcesBulk(list: List<String>) {
        pinnedSearchSources = list.distinct()
        writeStringList(KEY_PINNED_SEARCH, pinnedSearchSources)
    }

    private fun readFolders(): List<HomeFolder> = runCatching {
        val arr = org.json.JSONArray(sp.getString(KEY_HOME_FOLDERS, "[]") ?: "[]")
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                val name = o.optString("name").trim()
                if (id.isEmpty() || name.isEmpty()) continue
                val ks = o.optJSONArray("sourceKeys")?.let { ka ->
                    (0 until ka.length()).mapNotNull { ka.optString(it).takeIf(String::isNotBlank)?.let(::normalizeHomeKey) }.distinct()
                }.orEmpty()
                if (ks.isEmpty()) continue
                val last = o.optString("lastActiveKey").takeIf { it.isNotBlank() }?.let(::normalizeHomeKey)
                add(HomeFolder(id = id, name = name, icon = o.optString("icon", "folder").ifBlank { "folder" }, sourceKeys = ks, lastActiveKey = last ?: ks.first(), locked = o.optBoolean("locked", false)))
            }
        }
    }.getOrDefault(emptyList())

    private fun writeFolders(list: List<HomeFolder>) {
        val arr = org.json.JSONArray()
        for (f in list) {
            arr.put(org.json.JSONObject()
                .put("id", f.id)
                .put("name", f.name)
                .put("icon", f.icon)
                .put("sourceKeys", org.json.JSONArray(f.sourceKeys))
                .put("lastActiveKey", f.lastActiveKey ?: "")
                .put("locked", f.locked))
        }
        sp.edit().putString(KEY_HOME_FOLDERS, arr.toString()).apply()
    }

    private fun readRawStringMap(key: String): Map<String, String> = runCatching {
        val obj = org.json.JSONObject(sp.getString(key, "{}") ?: "{}")
        val out = LinkedHashMap<String, String>()
        val iter = obj.keys()
        while (iter.hasNext()) {
            val k = iter.next().trim()
            val v = obj.optString(k).trim()
            if (k.isNotBlank() && v.isNotBlank()) out[k] = v
        }
        out
    }.getOrDefault(emptyMap())

    private fun readStringMap(key: String): Map<String, String> = runCatching {
        val obj = org.json.JSONObject(sp.getString(key, "{}") ?: "{}")
        val out = LinkedHashMap<String, String>()
        val iter = obj.keys()
        while (iter.hasNext()) {
            val k = iter.next()
            val v = obj.optString(k).trim()
            if (k.isNotBlank() && v.isNotBlank()) out[normalizeHomeKey(k)] = v
        }
        out
    }.getOrDefault(emptyMap())

    private fun writeStringMap(key: String, map: Map<String, String>) {
        val obj = org.json.JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        sp.edit().putString(key, obj.toString()).apply()
    }

    companion object {
        private const val KEY_HOME_ORDER = "stv.home.sourceOrder"
        private const val KEY_HOME_HIDDEN = "stv.home.hiddenSources"
        private const val KEY_HOME_FOLDERS = "stv.home.folders"
        private const val KEY_HOME_ALIASES = "stv.home.sourceAliases"
        private const val KEY_PINNED_SEARCH = "stv.search.pinnedSources"
        private const val KEY_LIVE_FAVORITES = "stv.live.favChannels"
        const val KEY_BOTTOM_TAB_ORDER = "stv.home.bottomTabOrder"
        const val KEY_BOTTOM_TAB_LABELS = "stv.home.bottomTabLabels"
        const val KEY_AUTO_REFRESH_SUBS = "stv.plugins.autoRefreshSubs"
        const val KEY_LAST_AUTO_REFRESH_SUBS_AT = "stv.plugins.lastAutoRefreshSubsAt"

        fun normalizeHomeKey(raw: String): String {
            val t = raw.trim()
            if (t.startsWith("folder:")) return t
            if (t.startsWith("site:")) return t.removePrefix("site:")
            if (t.startsWith("builtin:")) return t.removePrefix("builtin:")
            if (t.startsWith("plugin:")) return t
            if (t.startsWith("plugin:") || t.startsWith("cms:")) return t
            if (t in setOf("hongguo", "channels", "manga", "novel", "music")) return t
            if (t.startsWith("cms_")) return "cms:$t"
            return "plugin:$t"
        }
    }

    fun playerDeviceOverride(): Pair<String, String>? {
        val s = sp.getString("hg.purePlayerDevice", null) ?: return null
        val p = s.split(",", limit = 2).map { it.trim() }
        return if (p.size == 2 && p[0].isNotEmpty() && p[1].isNotEmpty()) p[0] to p[1] else null
    }

    fun setPlayerDeviceOverride(did: String?, iid: String?) {
        if (did.isNullOrBlank() || iid.isNullOrBlank()) sp.edit().remove("hg.purePlayerDevice").apply()
        else sp.edit().putString("hg.purePlayerDevice", "$did,$iid").apply()
    }

    /** Developer option: let the player/media download follow the system proxy (default off = iOS parity). */
    var playerUsesSystemProxy: Boolean
        get() = sp.getBoolean("dev.playerSystemProxy", false)
        set(v) { sp.edit().putBoolean("dev.playerSystemProxy", v).apply(); app.iduanju.core.hongguo.HGNet.playerUsesSystemProxy = v }

    var adStripEnabled: Boolean
        get() = sp.getBoolean("stv.hls.adstrip", sp.getBoolean("adStrip", true))
        set(v) { sp.edit().putBoolean("stv.hls.adstrip", v).apply() }

    var prefetchEnabled: Boolean
        get() = sp.getBoolean("prefetchEnabled", true)
        set(v) { sp.edit().putBoolean("prefetchEnabled", v).apply() }

    var playbackCacheMB: Int
        get() = sp.getInt("playbackCacheMB", 600).coerceIn(100, 2000)
        set(v) { sp.edit().putInt("playbackCacheMB", v.coerceIn(100, 2000)).apply() }

    var danmakuArea: Float
        get() = sp.getFloat("danmakuArea", 1f / 3f)
        set(v) { sp.edit().putFloat("danmakuArea", v).apply() }
}
