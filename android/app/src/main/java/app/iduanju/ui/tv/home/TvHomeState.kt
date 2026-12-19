package app.iduanju.ui.tv.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.iduanju.core.cms.CMSSite
import app.iduanju.plugin.PluginStore
import app.iduanju.ui.home.BoardSpec
import app.iduanju.ui.home.HomeFeedState
import app.iduanju.ui.home.HomePageRef
import app.iduanju.ui.home.HomeSource
import app.iduanju.ui.home.HomeTopEntry
import app.iduanju.ui.tv.source.TvSource
import app.iduanju.ui.tv.source.TvSourceRepo

/** 电视首页的一个榜单货架：手机端 BoardSpec（走 BoardCache）或夹具片源的榜单。 */
internal data class TvHomeBoard(val id: String, val title: String, val spec: BoardSpec? = null, val fixtureId: String? = null)

/** 电视首页的一个子榜 Tab。 */
internal data class TvHomeTab(val id: String, val label: String, val boards: List<TvHomeBoard>, val isActorRank: Boolean = false, val actorPluginId: String? = null)

/** 电视首页的一个片源页：内置源、视频插件或夹具片源；采集站 / 黄果暂只在找剧与搜索中提供。 */
internal data class TvHomePage(
    val key: String,
    val label: String,
    val tabs: List<TvHomeTab>,
    val ref: HomePageRef? = null,
    val fixture: TvSource? = null,
    val isUnsupported: Boolean = false,
    val standaloneBoards: List<TvHomeBoard> = emptyList(),
)

/** 顶栏条目：片源或 TG 文件夹（文件夹只读展示，不提供编辑）。 */
internal data class TvHomeEntry(val token: String, val label: String, val pages: List<TvHomePage>, val isFolder: Boolean)

/** 解析后的首页上下文（原型 resolveContext 的结果）。 */
internal data class TvHomeContext(val entries: List<TvHomeEntry>, val page: TvHomePage?, val tabs: List<TvHomeTab>, val tab: TvHomeTab?) {
    val boards get() = tab?.boards ?: page?.standaloneBoards.orEmpty()
    val selectedSourceKey get() = entries.firstOrNull { entry -> entry.pages.any { it.key == page?.key } }?.pages?.first()?.key
}

/** 页内状态：当前片源、子榜与 Hero 序号；Tab 切换与返回时保留。 */
class TvHomeState : ViewModel() {
    var pageKey by mutableStateOf<String?>(null)
    var tabId by mutableStateOf<String?>(null)
    var heroIndex by mutableIntStateOf(0)
        private set
    internal var heroMotion by mutableStateOf(HeroMotion.Auto)
        private set

    internal fun moveHero(count: Int, motion: HeroMotion) {
        heroMotion = motion
        val offset = if (motion == HeroMotion.Previous) -1 else 1
        heroIndex = (heroIndex.coerceIn(0, count - 1) + offset + count) % count
    }

    /** 当前片源与子榜；片源被停用或子榜不存在时回落到第一个。 */
    internal fun resolve(feed: HomeFeedState, entries: List<TvHomeEntry>): TvHomeContext {
        val pages = entries.flatMap { it.pages }
        val page = pages.firstOrNull { it.key == pageKey } ?: pages.firstOrNull() ?: return TvHomeContext(entries, null, emptyList(), null)
        if (page.key != pageKey) { pageKey = page.key; tabId = null; heroIndex = 0 }
        val tab = page.tabs.firstOrNull { it.id == tabId } ?: page.tabs.firstOrNull()
        tabId = tab?.id
        syncSelection(feed, page, tab)
        return TvHomeContext(entries, page, page.tabs, tab)
    }

    /** 子榜选择同步到手机端共用的状态（HomeSubSel / PluginEditorialCache）。 */
    private fun syncSelection(feed: HomeFeedState, page: TvHomePage, tab: TvHomeTab?) {
        val ref = page.ref ?: return
        val index = page.tabs.indexOfFirst { it.id == tab?.id }
        if (index >= 0) feed.selectTab(ref, feed.tabs(ref), index)
    }

    fun selectPage(key: String) { if (key != pageKey) { pageKey = key; tabId = null; heroIndex = 0 } }

    fun selectTab(id: String) { if (id != tabId) { tabId = id; heroIndex = 0 } }
}

/** 顶栏条目随插件、站点与设置变化而刷新。 */
@Composable
internal fun rememberTvHomeEntries(feed: HomeFeedState): List<TvHomeEntry> {
    val entries by androidx.compose.runtime.remember(feed) { derivedStateOf { buildTvHomeEntries(feed) } }
    return entries
}

/** 从手机端首页页面列表构建电视端顶栏条目：文件夹保留为只读 Tab，片源页带子榜。 */
internal fun buildTvHomeEntries(feed: HomeFeedState): List<TvHomeEntry> {
    val all = feed.pages()
    val out = ArrayList<TvHomeEntry>()
    feed.topEntries().forEach { entry ->
        when (entry) {
            is HomeTopEntry.Folder -> entry.members.mapNotNull { pageOf(it, feed) }.takeIf { it.isNotEmpty() }?.let { out += TvHomeEntry(entry.token, entry.folder.name, it, isFolder = true) }
            is HomeTopEntry.Source -> pageOf(entry.page, feed)?.let { out += TvHomeEntry(entry.token, entry.page.label, listOf(it), isFolder = false) }
        }
    }
    if (out.isEmpty() && all.isNotEmpty()) pageOf(all.first(), feed)?.let { out += TvHomeEntry(it.key, it.label, listOf(it), isFolder = false) }
    return out.ifEmpty { fixtureEntries() }
}

/** 电视端首页不承载的页面：空插件占位、频道工作台、漫画、小说。 */
private val SKIPPED_SOURCES = setOf("empty-plugins", HomeSource.channels.name, HomeSource.manga.name, HomeSource.novel.name)

private fun pageOf(ref: HomePageRef, feed: HomeFeedState): TvHomePage? {
    if (ref.key in SKIPPED_SOURCES) return null
    val target = ref.target
    return when (target) {
        is CMSSite -> TvHomePage(ref.key, ref.label, emptyList(), ref = ref, isUnsupported = true)
        is PluginStore.Installed -> {
            val tabs = tabsOf(ref, feed)
            val categories = app.iduanju.ui.home.PluginEditorialCache.categories[target.id]
            val standalone = if (tabs.isNotEmpty() || categories == null) emptyList() else {
                val specs = categories.map { BoardSpec.Plugin(target.id, it.id, it.name, it.isRank) }
                    .ifEmpty { listOf(BoardSpec.Plugin(target.id, "", "推荐")) }
                specs.map { TvHomeBoard(it.id, it.title, it) }
            }
            TvHomePage(ref.key, ref.label, tabs, ref = ref, standaloneBoards = standalone)
        }
        is HomeSource -> TvHomePage(ref.key, ref.label, tabsOf(ref, feed), ref = ref)
        else -> null
    }
}

private fun tabsOf(ref: HomePageRef, feed: HomeFeedState): List<TvHomeTab> =
    feed.tabs(ref).map { t -> TvHomeTab(t.id, t.label, t.boards.map { b -> TvHomeBoard(b.id, b.title, b) }, t.isActorRank, t.pluginId) }

/** 没有任何内容片源时（debug 夹具）：每个夹具片源一页，子榜即它的榜单。 */
private fun fixtureEntries(): List<TvHomeEntry> = TvSourceRepo.enabled().map { source ->
    val tab = TvHomeTab("${source.id}:boards", "榜单", source.boards.map { TvHomeBoard("fixture:${source.id}:${it.id}", it.name, fixtureId = it.id) })
    TvHomeEntry(source.id, source.name, listOf(TvHomePage(source.id, source.name, listOf(tab), fixture = source)), isFolder = false)
}
