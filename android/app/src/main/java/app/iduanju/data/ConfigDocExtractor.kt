package app.iduanju.data

import app.iduanju.core.sync.CanonicalJson
import app.iduanju.core.sync.SyncDocument
import app.iduanju.core.sync.SyncDocumentJson
import app.iduanju.core.sync.SyncGroup
import app.iduanju.core.sync.SyncItem
import app.iduanju.core.util.Base64Codec
import app.iduanju.tg.TGStore
import org.json.JSONArray
import org.json.JSONObject

/** 参与三方合并的集合：跨端统一的集合名、条目 id 字段（按顺序取第一个非空的）、不参与比较的字段。 */
internal data class CollectionSpec(
    val name: String,
    val idKeys: List<String>,
    val excludedFields: Set<String> = emptySet(),
    /** 条目 id 统一转小写（TG 频道的 id 在两端都是小写用户名）。 */
    val lowercaseId: Boolean = false,
) {
    fun idOf(item: JSONObject): String {
        val id = idKeys.firstNotNullOfOrNull { key -> item.optString(key).trim().takeIf { it.isNotEmpty() && it != "null" } }.orEmpty()
        return if (lowercaseId) id.lowercase() else id
    }
}

/** 归档字段名与 Android 侧的分组、集合命名（跨端集合名见 shared/sync/README.md）。 */
internal object ConfigSyncNames {
    const val PORTABLE = "portable"
    const val TOMBSTONES = "configTombstones"
    const val NATIVE_PREFS = "androidPrefsBase64"
    const val TVBOX_FILES = "tvboxFiles"
    const val TVBOX_STATE = "tvbox_store_v2.json"
    const val LEGADO = "legadoSourcesBase64"
    const val PLUGIN_FILES = "pluginFiles"
    const val HOME_PREFS = "homePrefs"
    const val HOME_FOLDERS = "homeFolders"
    const val MUSIC = "music"
    const val PREFER_LX_SOURCE = "preferLXSource"
    const val PORTABLE_PREFER_LX = "music.preferLXSource"
    const val GROUP_PORTABLE = "portable"
    const val GROUP_TVBOX = "tvbox"
    const val TVBOX_REPOS_FIELD = "repos"
    const val TVBOX_DEPOTS_FIELD = "depots"
    private const val NATIVE_GROUP_PREFIX = "android:"
    val PORTABLE_SCALARS = listOf("adStripEnabled", "adultUnlocked")
    val TVBOX_SCALARS = listOf("active", "allowLan", "doh")

    val CMS_SITES = CollectionSpec("cmsSites", listOf("key"))
    val SUBSCRIPTIONS = CollectionSpec("pluginSubscriptions", listOf("url"))
    /** cookies 不参与比较，恢复时沿用原有的 cookie 合并。 */
    val PLUGIN_BUNDLES = CollectionSpec("pluginBundles", listOf("id"), setOf("cookies"))
    val TG_CHANNELS = CollectionSpec("tgChannels", listOf("username", "id"), lowercaseId = true)
    val HOME_FOLDER_ITEMS = CollectionSpec("homeFolders", listOf("id"))
    val TVBOX_REPOS = CollectionSpec("tvboxRepos", listOf("id"))
    val TVBOX_DEPOTS = CollectionSpec("tvboxDepots", listOf("id"))
    val LEGADO_SOURCES = CollectionSpec("legadoSources", listOf("bookSourceUrl", "sourceUrl"))
    /** 只在 Android 出现的 TG 屏蔽规则，存在原生设置 idj/stv.tg.rules。 */
    val TG_RULES = CollectionSpec("android:${SyncPrefKeys.PREFS_IDJ}/${TGStore.RULES}", listOf("id"))

    /** portable 段里直接是数组的集合：归档字段名 → 规格。 */
    val PORTABLE_ARRAYS = linkedMapOf(
        "cmsSites" to CMS_SITES,
        "pluginSubscriptions" to SUBSCRIPTIONS,
        "pluginBundles" to PLUGIN_BUNDLES,
        "tgChannels" to TG_CHANNELS,
    )

    fun nativeGroup(prefName: String): String = NATIVE_GROUP_PREFIX + prefName
}

/** 归档 JSON → 三方合并文档。只读，不修改传入的归档。 */
internal object ConfigDocExtractor {

    fun extract(root: JSONObject): SyncDocument {
        val groups = LinkedHashMap<String, SyncGroup>()
        val collections = LinkedHashMap<String, Map<String, SyncItem>>()
        val portable = root.optJSONObject(ConfigSyncNames.PORTABLE) ?: JSONObject()
        ArchiveCodec.decodeNative(root)?.let { native -> addNative(native, groups, collections) }
        addPortable(portable, groups, collections)
        ArchiveCodec.decodeTvboxState(root)?.let { state -> addTvbox(state, groups, collections) }
        ArchiveCodec.decodeLegado(root)?.let { collections[ConfigSyncNames.LEGADO_SOURCES.name] = itemsOf(it, ConfigSyncNames.LEGADO_SOURCES) }
        val tombstones = SyncDocumentJson.parseTombstones(portable.optJSONObject(ConfigSyncNames.TOMBSTONES))
        return SyncDocument(groups, collections.filterValues { it.isNotEmpty() }, tombstones)
    }

    fun itemsOf(array: JSONArray, spec: CollectionSpec): Map<String, SyncItem> {
        val out = LinkedHashMap<String, SyncItem>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            val id = spec.idOf(item)
            if (id.isEmpty() || id in out) continue
            out[id] = valuesOf(item, spec.excludedFields)
        }
        return out
    }

    /** 原生设置导出的是全部键，每个 prefs 文件都算完整快照（即使导出时为空）。 */
    private fun addNative(native: JSONObject, groups: MutableMap<String, SyncGroup>, collections: MutableMap<String, Map<String, SyncItem>>) {
        for (prefName in AppBackup.BACKUP_PREFS) {
            val entries = native.optJSONObject(prefName)
            val values = LinkedHashMap<String, String>()
            entries?.keys()?.forEach { key ->
                if (SyncPrefKeys.isThreeWayScalar(prefName, key)) CanonicalJson.field(entries, key)?.let { values[key] = it }
            }
            groups[ConfigSyncNames.nativeGroup(prefName)] = SyncGroup(isComplete = true, values = values)
        }
        ArchiveCodec.nativeArray(native, SyncPrefKeys.PREFS_IDJ, TGStore.RULES)?.let {
            collections[ConfigSyncNames.TG_RULES.name] = itemsOf(it, ConfigSyncNames.TG_RULES)
        }
    }

    private fun addPortable(portable: JSONObject, groups: MutableMap<String, SyncGroup>, collections: MutableMap<String, Map<String, SyncItem>>) {
        ConfigSyncNames.PORTABLE_ARRAYS.forEach { (field, spec) ->
            portable.optJSONArray(field)?.let { collections[spec.name] = itemsOf(it, spec) }
        }
        portable.optJSONObject(ConfigSyncNames.HOME_PREFS)?.let { home ->
            groups[ConfigSyncNames.HOME_PREFS] = SyncGroup(isComplete = false, values = valuesOf(home, setOf(ConfigSyncNames.HOME_FOLDERS)))
            home.optJSONArray(ConfigSyncNames.HOME_FOLDERS)?.let {
                collections[ConfigSyncNames.HOME_FOLDER_ITEMS.name] = itemsOf(it, ConfigSyncNames.HOME_FOLDER_ITEMS)
            }
        }
        val scalars = LinkedHashMap(selectedValues(portable, ConfigSyncNames.PORTABLE_SCALARS))
        portable.optJSONObject(ConfigSyncNames.MUSIC)?.let { music ->
            CanonicalJson.field(music, ConfigSyncNames.PREFER_LX_SOURCE)?.let { scalars[ConfigSyncNames.PORTABLE_PREFER_LX] = it }
        }
        groups[ConfigSyncNames.GROUP_PORTABLE] = SyncGroup(isComplete = false, values = scalars)
    }

    private fun addTvbox(state: JSONObject, groups: MutableMap<String, SyncGroup>, collections: MutableMap<String, Map<String, SyncItem>>) {
        groups[ConfigSyncNames.GROUP_TVBOX] = SyncGroup(isComplete = false, values = selectedValues(state, ConfigSyncNames.TVBOX_SCALARS))
        state.optJSONArray(ConfigSyncNames.TVBOX_REPOS_FIELD)?.let { collections[ConfigSyncNames.TVBOX_REPOS.name] = itemsOf(it, ConfigSyncNames.TVBOX_REPOS) }
        state.optJSONArray(ConfigSyncNames.TVBOX_DEPOTS_FIELD)?.let { collections[ConfigSyncNames.TVBOX_DEPOTS.name] = itemsOf(it, ConfigSyncNames.TVBOX_DEPOTS) }
    }

    private fun valuesOf(obj: JSONObject, excluded: Set<String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        obj.keys().forEach { key -> if (key !in excluded) CanonicalJson.field(obj, key)?.let { out[key] = it } }
        return out
    }

    private fun selectedValues(obj: JSONObject, keys: List<String>): Map<String, String> =
        keys.mapNotNull { key -> CanonicalJson.field(obj, key)?.let { key to it } }.toMap()
}

/** 归档里几段 Base64 内容的编解码（纯 JVM，不依赖 android.util.Base64，便于单测）。 */
internal object ArchiveCodec {
    private const val BYTE_ORDER_MARK = "﻿"
    private const val STRING_TYPE = "s"

    fun decodeNative(root: JSONObject): JSONObject? = decodeObject(root.optString(ConfigSyncNames.NATIVE_PREFS))

    fun decodeTvboxState(root: JSONObject): JSONObject? =
        root.optJSONObject(ConfigSyncNames.TVBOX_FILES)?.let { decodeObject(it.optString(ConfigSyncNames.TVBOX_STATE)) }

    /** 书源可能是数组，也可能是单个对象（与 AppBackup.mergeLegadoSources 一致）。 */
    fun decodeLegado(root: JSONObject): JSONArray? {
        val text = decodeText(root.optString(ConfigSyncNames.LEGADO))?.trim()?.removePrefix(BYTE_ORDER_MARK) ?: return null
        return runCatching { if (text.startsWith("[")) JSONArray(text) else JSONArray().put(JSONObject(text)) }.getOrNull()
    }

    /** 原生设置里以 JSON 文本存放的数组（如 idj/stv.tg.rules）。 */
    fun nativeArray(native: JSONObject, prefName: String, key: String): JSONArray? =
        entryArray(native.optJSONObject(prefName)?.optJSONObject(key))

    /** 原生设置的一项 `{"t":"s","v":"[...]"}` 里的数组。 */
    fun entryArray(entry: JSONObject?): JSONArray? {
        if (entry == null || entry.optString("t") != STRING_TYPE) return null
        return runCatching { JSONArray(entry.optString("v")) }.getOrNull()
    }

    fun stringEntry(text: String): JSONObject = JSONObject().put("t", STRING_TYPE).put("v", text)

    fun encodeText(text: String): String = Base64Codec.encode(text.toByteArray(Charsets.UTF_8))

    private fun decodeObject(encoded: String): JSONObject? =
        decodeText(encoded)?.let { text -> runCatching { JSONObject(text) }.getOrNull() }

    private fun decodeText(encoded: String): String? {
        if (encoded.isEmpty()) return null
        return runCatching { String(Base64Codec.decodeMime(encoded), Charsets.UTF_8) }.getOrNull()
    }
}
