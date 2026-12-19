package app.iduanju.ui.home

import app.iduanju.IdjApp
import androidx.compose.runtime.mutableStateMapOf
import app.iduanju.core.hongguo.VideoCategory
import app.iduanju.core.cms.CMSCategory
import app.iduanju.data.HomeFolder
import app.iduanju.plugin.PluginStore

/** 首页数据模型（原 HomeScreen.kt 中的页面列表、顶栏条目与插件子榜），手机端与电视端共用。 */

internal enum class HomePageKind(val label: String) {
    BUILTIN("内置"), PLUGIN("插件"), FEATURE("功能");
    val isImported: Boolean get() = this == PLUGIN
    BUILTIN("内置"), CMS("采集站"), PLUGIN("插件"), FEATURE("功能");
    val isImported: Boolean get() = this == CMS || this == PLUGIN
}

/** One home page: a built-in source or a plugin. [key] is stable across label / order changes. */
/** One home page: a built-in source, a 采集站 or a plugin. [key] is stable across label / order changes. */
internal data class HomePageRef(
    val key: String,
    val rawLabel: String,
    val target: Any,
    val kind: HomePageKind,
) {
    val label: String get() = IdjApp.instance.settings.displayLabel(key, rawLabel)
    val canHideFromHome: Boolean get() = key != "empty-plugins"
}

internal sealed interface HomeTopEntry {
    val token: String
    data class Source(val page: HomePageRef) : HomeTopEntry {
        override val token: String get() = page.key
    }
    data class Folder(val folder: app.iduanju.data.HomeFolder, val members: List<HomePageRef>) : HomeTopEntry {
        override val token: String get() = "folder:" + folder.id
    }
}

internal fun homeTopBarEntries(allManageable: List<HomePageRef> = allManageableHomePages()): List<HomeTopEntry> {
    val settings = IdjApp.instance.settings
    val byKey = allManageable.associateBy { it.key }
    val claimed = HashSet<String>()
    val validFolders = LinkedHashMap<String, Pair<app.iduanju.data.HomeFolder, List<HomePageRef>>>()

    for (f in settings.homeFolders) {
        val members = f.sourceKeys.mapNotNull { k ->
            val p = byKey[k]
            if (p != null && claimed.add(k)) p else null
        }
        if (members.isNotEmpty()) {
            validFolders[f.id] = f to members
        }
    }

    val rawTokens = ArrayList<String>()
    val seen = HashSet<String>()
    for (f in settings.homeFolders) {
        if (f.id in validFolders) {
            val tok = "folder:${f.id}"
            if (seen.add(tok)) rawTokens += tok
        }
    }
    for (p in allManageable) {
        if (p.key !in claimed && !settings.isHiddenOnHome(p.key)) {
            if (seen.add(p.key)) rawTokens += p.key
        }
    }

    val ordered = settings.orderedKeys(rawTokens)
    val out = ArrayList<HomeTopEntry>(ordered.size)
    for (tok in ordered) {
        if (tok.startsWith("folder:")) {
            val fid = tok.removePrefix("folder:")
            validFolders[fid]?.let { (f, m) -> out += HomeTopEntry.Folder(f, m) }
        } else {
            byKey[tok]?.let { out += HomeTopEntry.Source(it) }
        }
    }
    if (out.isEmpty() && allManageable.isNotEmpty()) {
        out += HomeTopEntry.Source(allManageable.first())
    }
    return out
}

/** All enabled sources/features eligible for Home, including folded ones, in user's persisted custom order. */
internal fun allManageableHomePages(): List<HomePageRef> {
    val app = IdjApp.instance
    val adult = app.settings.adultUnlocked
    val adult = app.cms.adultUnlocked
    fun built(s: HomeSource, kind: HomePageKind = HomePageKind.FEATURE) = HomePageRef(s.name, s.label, s, kind)
    val dynamicSources = buildList {
        app.plugins.visible(adult).filter { PluginStore.isPlayableVideoType(it.type) }
            .forEach { add(HomePageRef("plugin:" + it.id, it.name, it, HomePageKind.PLUGIN)) }
        if (app.settings.enableCMS) {
            app.cms.visibleSites.filterNot { it.origin.equals("TVBox", ignoreCase = true) || it.origin.startsWith("TVBox") }
                .forEach { add(HomePageRef("cms:" + it.key, it.name, it, HomePageKind.CMS)) }
        }
    }
    val raw = buildList {
        if (dynamicSources.isEmpty()) add(HomePageRef("empty-plugins", "发现", "empty-plugins", HomePageKind.FEATURE))
        else addAll(dynamicSources)
        if (app.settings.showChannelsTab) add(built(HomeSource.channels, HomePageKind.FEATURE))
        if (app.settings.showMangaTab) add(built(HomeSource.manga, HomePageKind.FEATURE))
    }
    val byKey = raw.associateBy { it.key }
    return app.settings.orderedKeys(raw.map { it.key }).mapNotNull { byKey[it] }
}

internal fun homePages(): List<HomePageRef> {
    val settings = IdjApp.instance.settings
    val all = allManageableHomePages()
    val entries = homeTopBarEntries(all)
    val flat = buildList {
        for (e in entries) {
            when (e) {
                is HomeTopEntry.Source -> add(e.page)
                is HomeTopEntry.Folder -> {
                    if (!e.folder.locked || e.folder.id in settings.unlockedFolderIds) {
                        addAll(e.members)
                    }
                }
            }
        }
    }
    return flat.ifEmpty { all.take(1) }
}

internal sealed interface PluginSubTab {
    val id: String
    val label: String
    data class Group(override val id: String, override val label: String, val boards: List<BoardSpec.Plugin>) : PluginSubTab
    data class ActorRank(val pluginId: String) : PluginSubTab {
        override val id get() = "actor:$pluginId"
        override val label get() = "剧星榜"
    }
}

internal object PluginEditorialCache {
    val categories = mutableStateMapOf<String, List<VideoCategory>>()
    val categories = mutableStateMapOf<String, List<app.iduanju.core.cms.CMSCategory>>()
    val selectedTab = mutableStateMapOf<String, Int>()
    fun invalidate(pluginId: String) {
        categories.remove(pluginId)
        selectedTab.remove(pluginId)
    }
}

internal fun buildPluginSubTabs(p: PluginStore.Installed, cats: List<VideoCategory>): List<PluginSubTab> {
internal fun buildPluginSubTabs(p: PluginStore.Installed, cats: List<app.iduanju.core.cms.CMSCategory>): List<PluginSubTab> {
    if (cats.isEmpty()) return emptyList()
    val groups = LinkedHashMap<String, Pair<String, MutableList<BoardSpec.Plugin>>>()
    fun addBoard(key: String, label: String, b: BoardSpec.Plugin) {
        groups.getOrPut(key) { label to mutableListOf() }.second.add(b)
    }

    val hasExplicitGroup = cats.any { !it.group.isNullOrBlank() }
    val dottedCount = cats.count { it.name.contains('·') }
    val rankCount = cats.count { it.isRank }

    when {
        hasExplicitGroup -> cats.forEach { c ->
            val g = c.group?.trim().orEmpty().ifEmpty { "推荐" }
            val tabLabel = if (g == "全部") "全部榜单" else g
            val raw = c.name.trim()
            val title = if (c.isRank && !raw.endsWith("榜")) "${raw}榜" else raw
            addBoard(g, tabLabel, BoardSpec.Plugin(p.id, c.id, title, c.isRank))
        }
        dottedCount >= 2 -> cats.forEach { c ->
            val parts = c.name.split('·', limit = 2).map { it.trim() }
            val g = if (parts.size == 2 && parts[0].isNotEmpty()) parts[0] else "全部"
            val suffix = if (parts.size == 2 && parts[1].isNotEmpty()) parts[1] else c.name.trim()
            val tabLabel = if (g == "全部") "全部榜单" else g
            val prefix = if (g == "全部") "" else g
            val rankSuffix = if (c.isRank && !suffix.endsWith("榜")) "${suffix}榜" else suffix
            addBoard(g, tabLabel, BoardSpec.Plugin(p.id, c.id, prefix + rankSuffix, c.isRank))
        }
        rankCount >= 2 -> cats.filter { it.isRank }.forEach { c ->
            val title = if (c.name.endsWith("榜")) c.name else "${c.name}榜"
            addBoard("榜单", "全部榜单", BoardSpec.Plugin(p.id, c.id, title, true))
        }
    }
    if (groups.isEmpty()) return emptyList()
    val out = mutableListOf<PluginSubTab>()
    groups.forEach { (k, pair) -> out += PluginSubTab.Group(k, pair.first, pair.second) }
    if (IdjApp.instance.plugins.hasCapability(p.id, "peopleRank")) {
        out += PluginSubTab.ActorRank(p.id)
    }
    return out
}
