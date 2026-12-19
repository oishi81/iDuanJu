package app.iduanju.data

import app.iduanju.core.sync.CanonicalJson
import app.iduanju.core.sync.SyncDocument
import app.iduanju.core.sync.SyncDocumentJson
import app.iduanju.core.sync.SyncItem
import app.iduanju.plugin.PluginStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * 把合并结果 M 写回云端归档 R，得到交给 AppBackup.restore 的 R'（规格「同步流程」）。
 * 同一份配置只留一个权威来源：portable 段与集合承载的键从原生段删去；与 pluginBundles 同 id 的
 * pluginFiles 目录、原生插件索引条目也删去。直接修改传入的 [remoteRoot]。
 */
internal object ConfigDocWriter {
    private const val COOKIES_FIELD = "cookies"
    private const val PLUGIN_ID_FIELD = "id"

    fun apply(remoteRoot: JSONObject, merged: SyncDocument) {
        val portable = portableOf(remoteRoot)
        val bundledPluginIds = bundledPluginIds(portable, merged)
        writePortableArrays(portable, merged)
        writeHomePrefs(portable, merged)
        val portableValues = merged.groups[ConfigSyncNames.GROUP_PORTABLE]?.values.orEmpty()
        writeScalars(portable, portableValues, ConfigSyncNames.PORTABLE_SCALARS)
        writeMusicScalars(portable, portableValues)
        writeNative(remoteRoot, merged, bundledPluginIds)
        writeTvbox(remoteRoot, merged)
        writeLegado(remoteRoot, merged)
        remoteRoot.optJSONObject(ConfigSyncNames.PLUGIN_FILES)?.let { files -> bundledPluginIds.forEach { files.remove(it) } }
        putTombstones(remoteRoot, merged.tombstones)
    }

    fun putTombstones(root: JSONObject, tombstones: Map<String, Map<String, Long>>) {
        portableOf(root).put(ConfigSyncNames.TOMBSTONES, SyncDocumentJson.tombstonesToJson(tombstones))
    }

    /** 条目按合并结果的顺序（本机在前）还原成 JSON 数组。 */
    fun toArray(items: Map<String, SyncItem>?, decorate: (String, JSONObject) -> Unit = { _, _ -> }): JSONArray {
        val out = JSONArray()
        items?.forEach { (id, fields) ->
            val obj = JSONObject()
            fields.forEach { (field, value) -> CanonicalJson.putInto(obj, field, value) }
            decorate(id, obj)
            out.put(obj)
        }
        return out
    }

    private fun portableOf(root: JSONObject): JSONObject =
        root.optJSONObject(ConfigSyncNames.PORTABLE) ?: JSONObject().also { root.put(ConfigSyncNames.PORTABLE, it) }

    /** 云端原有、合并后保留和已删除的便携插件 id：这些插件只认 portable.pluginBundles。 */
    private fun bundledPluginIds(portable: JSONObject, merged: SyncDocument): Set<String> {
        val spec = ConfigSyncNames.PLUGIN_BUNDLES
        val remoteIds = portable.optJSONArray("pluginBundles")?.let { ConfigDocExtractor.itemsOf(it, spec).keys }.orEmpty()
        return remoteIds + merged.collections[spec.name]?.keys.orEmpty() + merged.tombstones[spec.name]?.keys.orEmpty()
    }

    private fun writePortableArrays(portable: JSONObject, merged: SyncDocument) {
        ConfigSyncNames.PORTABLE_ARRAYS.forEach { (field, spec) ->
            val cookies = if (spec == ConfigSyncNames.PLUGIN_BUNDLES) cookiesById(portable.optJSONArray(field)) else emptyMap()
            portable.put(field, toArray(merged.collections[spec.name]) { id, obj -> cookies[id]?.let { obj.put(COOKIES_FIELD, it) } })
        }
    }

    private fun cookiesById(bundles: JSONArray?): Map<String, JSONArray> {
        val out = HashMap<String, JSONArray>()
        for (index in 0 until (bundles?.length() ?: 0)) {
            val bundle = bundles?.optJSONObject(index) ?: continue
            bundle.optJSONArray(COOKIES_FIELD)?.let { out[ConfigSyncNames.PLUGIN_BUNDLES.idOf(bundle)] = it }
        }
        return out
    }

    private fun writeHomePrefs(portable: JSONObject, merged: SyncDocument) {
        val home = portable.optJSONObject(ConfigSyncNames.HOME_PREFS) ?: JSONObject().also { portable.put(ConfigSyncNames.HOME_PREFS, it) }
        val values = merged.groups[ConfigSyncNames.HOME_PREFS]?.values.orEmpty()
        val stale = home.keys().asSequence().filter { it != ConfigSyncNames.HOME_FOLDERS && it !in values }.toList()
        stale.forEach { home.remove(it) }
        values.forEach { (key, value) -> CanonicalJson.putInto(home, key, value) }
        home.put(ConfigSyncNames.HOME_FOLDERS, toArray(merged.collections[ConfigSyncNames.HOME_FOLDER_ITEMS.name]))
    }

    private fun writeScalars(target: JSONObject, values: Map<String, String>, keys: List<String>) {
        keys.forEach { key -> values[key]?.let { CanonicalJson.putInto(target, key, it) } ?: target.remove(key) }
    }

    private fun writeMusicScalars(portable: JSONObject, values: Map<String, String>) {
        val preferLx = values[ConfigSyncNames.PORTABLE_PREFER_LX]
        if (preferLx != null) {
            val music = portable.optJSONObject(ConfigSyncNames.MUSIC) ?: JSONObject().also { portable.put(ConfigSyncNames.MUSIC, it) }
            CanonicalJson.putInto(music, ConfigSyncNames.PREFER_LX_SOURCE, preferLx)
        } else {
            portable.optJSONObject(ConfigSyncNames.MUSIC)?.remove(ConfigSyncNames.PREFER_LX_SOURCE)
        }
    }

    /** 原生段：时间戳键原样保留，三方合并的键取 M，其余（portable 承载、设备本地）删去。 */
    private fun writeNative(root: JSONObject, merged: SyncDocument, bundledPluginIds: Set<String>) {
        val remoteNative = ArchiveCodec.decodeNative(root)
        val out = JSONObject()
        for (prefName in AppBackup.BACKUP_PREFS) {
            val entries = JSONObject()
            remoteNative?.optJSONObject(prefName)?.let { copyPassThrough(prefName, it, entries, bundledPluginIds) }
            merged.groups[ConfigSyncNames.nativeGroup(prefName)]?.values?.forEach { (key, value) -> CanonicalJson.putInto(entries, key, value) }
            if (entries.length() > 0) out.put(prefName, entries)
        }
        root.put(ConfigSyncNames.NATIVE_PREFS, ArchiveCodec.encodeText(out.toString()))
    }

    private fun copyPassThrough(prefName: String, source: JSONObject, target: JSONObject, bundledPluginIds: Set<String>) {
        source.keys().forEach { key ->
            when {
                SyncPrefKeys.isTimestampMerged(prefName, key) -> target.put(key, source.opt(key))
                prefName == SyncPrefKeys.PREFS_IDJ && key == PluginStore.KEY ->
                    unbundledPluginIndex(source.optJSONObject(key), bundledPluginIds)?.let { target.put(key, it) }
            }
        }
    }

    /** 超过便携大小上限的插件不在 pluginBundles 里，只能靠原生索引同步，这部分保留。 */
    private fun unbundledPluginIndex(entry: JSONObject?, bundledPluginIds: Set<String>): JSONObject? {
        val index = ArchiveCodec.entryArray(entry) ?: return null
        val kept = JSONArray()
        for (position in 0 until index.length()) {
            val entry = index.optJSONObject(position) ?: continue
            if (entry.optString(PLUGIN_ID_FIELD) !in bundledPluginIds) kept.put(entry)
        }
        return if (kept.length() > 0) ArchiveCodec.stringEntry(kept.toString()) else null
    }

    /** TVBox：只有云端带了状态文件才会在恢复时合并，这时把配置、仓库和当前配置写回。 */
    private fun writeTvbox(root: JSONObject, merged: SyncDocument) {
        val state = ArchiveCodec.decodeTvboxState(root) ?: return
        state.put(ConfigSyncNames.TVBOX_REPOS_FIELD, toArray(merged.collections[ConfigSyncNames.TVBOX_REPOS.name]))
        state.put(ConfigSyncNames.TVBOX_DEPOTS_FIELD, toArray(merged.collections[ConfigSyncNames.TVBOX_DEPOTS.name]))
        writeScalars(state, merged.groups[ConfigSyncNames.GROUP_TVBOX]?.values.orEmpty(), ConfigSyncNames.TVBOX_SCALARS)
        root.optJSONObject(ConfigSyncNames.TVBOX_FILES)?.put(ConfigSyncNames.TVBOX_STATE, ArchiveCodec.encodeText(state.toString()))
    }

    private fun writeLegado(root: JSONObject, merged: SyncDocument) {
        val sources = merged.collections[ConfigSyncNames.LEGADO_SOURCES.name]
        if (sources.isNullOrEmpty()) root.remove(ConfigSyncNames.LEGADO) else root.put(ConfigSyncNames.LEGADO, ArchiveCodec.encodeText(toArray(sources).toString()))
    }
}
