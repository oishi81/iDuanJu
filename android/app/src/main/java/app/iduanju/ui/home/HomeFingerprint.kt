package app.iduanju.ui.home

import app.iduanju.IdjApp
import app.iduanju.core.cms.CMSSite
import app.iduanju.data.SettingsStore
import app.iduanju.plugin.PluginStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** 摘要取前 8 字节（16 位十六进制）：够区分内容，又不把大内容塞进指纹。 */
private const val DIGEST_BYTES = 8

/** 参与首页榜单元数据的插件文件：脚本 / 清单 / 插件存储；cookie 只影响能否登录，不改榜单结构。 */
private val PLUGIN_FEED_FILES = listOf("bundle.idjplugin", "storage.json")

/** 文件缺失时的占位：缺失与空文件必须区分开。 */
private const val ABSENT = "absent"

/** 稳定短摘要：同一份内容永远得到同一串，指纹里只存摘要不存原文。 */
internal fun stableDigest(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).take(DIGEST_BYTES).joinToString("") { "%02x".format(it) }

/**
 * 首页结构指纹：只装「决定首页有哪些页、哪些榜、拉什么数据」的东西。
 * 两份指纹相等即说明同步没有改变首页结构，这时清缓存只会把已经拉好的榜单白白扔掉。
 * 插件脚本内容都参与：同版本脚本被替换后，首页也必须重建。
 * 插件脚本内容与采集站完整配置都参与：同版本脚本被替换、站点换了接口地址，首页也必须重建。
 */
internal data class HomeFingerprint(
    val plugins: List<String>,
    val cmsSites: List<String>,
    val homePrefs: List<String>,
)

/**
 * 首页结构的状态快照：只读 store 里的内存状态，不碰文件内容，可以在主线程安全取。
 * 插件脚本摘要由此在 IO 线程补算（见 [toFingerprint]），避免同步收尾时在主线程读插件文件。
 */
internal data class HomeStateSnapshot(
    val plugins: List<PluginStore.Installed>,
    val cmsSites: List<CMSSite>,
    val homePrefs: List<String>,
) {
    companion object {
        fun of(app: IdjApp): HomeStateSnapshot = HomeStateSnapshot(
            plugins = app.plugins.plugins.toList(),
            cmsSites = app.cms.sites.toList(),
            homePrefs = homePrefsFingerprint(app.settings),
        )
    }
}

/** 补齐插件脚本摘要，得到可比较的首页指纹；文件读取全部在 IO 线程完成。 */
internal suspend fun HomeStateSnapshot.toFingerprint(filesDir: File): HomeFingerprint = withContext(Dispatchers.IO) {
    HomeFingerprint(
        plugins = plugins.map { pluginEntry(it, File(filesDir, "plugins/${it.id}")) },
        cmsSites = cmsSites.map(::cmsSiteEntry),
        homePrefs = homePrefs,
    )
}

/** 一个插件在首页里的身份：id、版本、启用状态、动态授权域名与脚本文件内容摘要。 */
internal fun pluginEntry(plugin: PluginStore.Installed, dir: File): String =
    "${plugin.id}@${plugin.version}#${plugin.enabled}#${plugin.extraDomains.sorted().joinToString(",")}#${pluginFilesDigest(dir)}"

/** 插件脚本文件的联合摘要：任一文件内容变了摘要就变，同 id 同版本也逃不掉。 */
internal fun pluginFilesDigest(dir: File): String = stableDigest(
    PLUGIN_FEED_FILES.joinToString("\u0000") { name ->
        val file = File(dir, name)
        "$name=" + if (file.isFile) stableDigest(file.readBytes()) else ABSENT
    }.toByteArray(Charsets.UTF_8),
)

/** 一个采集站在首页里的身份：地址、分类、成人、启用与来源合成的完整同步配置摘要。 */
internal fun cmsSiteEntry(site: CMSSite): String {
    val config = listOf(
        site.name, site.api, site.adult.toString(), site.enabled.toString(), site.origin,
        site.categories.joinToString(",") { "${it.id}:${it.name}" },
    ).joinToString("|")
    return "${site.key}@${stableDigest(config.toByteArray(Charsets.UTF_8))}"
}

/** 首页设置：排序、隐藏、文件夹、别名、置顶搜索源与功能 Tab 开关。 */
internal fun homePrefsFingerprint(st: SettingsStore): List<String> = listOf(
    "order=" + st.homeOrder.joinToString(","),
    "hidden=" + st.homeHidden.sorted().joinToString(","),
    "folders=" + st.homeFolders.joinToString(";") {
        "${it.id}:${it.name}:${it.icon}:${it.sourceKeys.joinToString(",")}:${it.lastActiveKey}:${it.locked}"
    },
    "aliases=" + st.homeAliases.toSortedMap().entries.joinToString(",") { "${it.key}=${it.value}" },
    "pinned=" + st.pinnedSearchSources.joinToString(","),
    "tabs=" + listOf(
        st.showChannelsTab, st.showMangaTab, st.showNovelTab, st.showMusicTab,
        st.showChannelsTab, st.showMangaTab, st.showNovelTab, st.showMusicTab, st.showTVBoxTab, st.enableCMS,
    ).joinToString(","),
)
