package app.iduanju.ui.tv.home

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import app.iduanju.IdjApp
import app.iduanju.ui.tv.discover.TvActorRankPanel
import app.iduanju.ui.tv.discover.DiscoverChipLine
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.viewmodel.compose.viewModel
import app.iduanju.core.hongguo.HGSeries
import app.iduanju.ui.Routes
import app.iduanju.ui.home.BoardCache
import app.iduanju.ui.home.HomeFeedState
import app.iduanju.ui.tv.TvRoutes
import app.iduanju.ui.tv.components.LocalTvOverlayHost
import app.iduanju.ui.tv.components.TvContinueCard
import app.iduanju.ui.tv.components.TvMenuOption
import app.iduanju.ui.tv.components.TvPosterCard
import app.iduanju.ui.tv.components.TvShelf
import app.iduanju.ui.tv.focus.LocalTvNavigate
import app.iduanju.ui.tv.focus.LocalTvPageMemory
import app.iduanju.ui.tv.focus.LocalTvRegistry
import app.iduanju.ui.tv.focus.TvMemory
import app.iduanju.ui.tv.focus.TvPage
import app.iduanju.ui.tv.focus.TvPageKeys
import app.iduanju.ui.tv.focus.TvPageShell
import app.iduanju.ui.tv.source.TvSourceRepo
import app.iduanju.ui.tv.theme.TvDimens

private const val CONTINUE_LIMIT = 10
private const val RANKED_COUNT = 3
private const val SHELF_CARD_LIMIT = 12
private const val SHELF_BOARD_LIMIT = 6

/**
 * 电视首页（原型 home.js）：片源 Tab、子榜 Chip、Hero 轮播、继续观看、榜单货架。
 * 页内状态（片源 / 子榜 / Hero 序号）由 [TvHomeState] 保留，返回时原样恢复。
 */
@Composable
fun TvHomeScreen(state: TvHomeState = viewModel(), feed: HomeFeedState = viewModel()) {
    val entries = rememberTvHomeEntries(feed)
    val context = state.resolve(feed, entries)
    val host = LocalTvOverlayHost.current
    val windowInfo = LocalWindowInfo.current
    val registry = LocalTvRegistry.current
    val isContentLoading = HomeBoardLoaders(feed, context)
    val picks = context.boards.firstOrNull()?.let { BoardCache.items[it.id]?.take(HERO_PICKS) }.orEmpty()
    val sourceKey = context.selectedSourceKey?.let(::homeTabKey)
    TvPage(routeKey = TvRoutes.HOME, initialFocus = {
        if (picks.isNotEmpty()) HERO_KEY_PLAY else sourceKey ?: "home:empty:install"
    }) {
        TvPageKeys { event -> !host.isShowing && handleHeroKey(event, state, registry, picks.size) }
        HeroAutoplay(state, registry, picks.size, isPaused = host.isShowing || !windowInfo.isWindowFocused, contentKey = context.page?.key to context.boards.firstOrNull()?.id)
        TvPageShell(fullBleedTop = true) { HomeBody(context, state, picks, isContentLoading) }
    }
}

/** 页面主体：全幅电影感 Hero 舞台（含顶部一体品牌与片源通栏）+ 子榜 + 继续观看 + 榜单货架。 */
@Composable
private fun HomeBody(context: TvHomeContext, state: TvHomeState, picks: List<HGSeries>, isContentLoading: Boolean) {
    val navigate = LocalTvNavigate.current
    val page = context.page ?: return Column(Modifier.fillMaxWidth().padding(start = 92.dp, end = 40.dp, top = 28.dp)) {
        HomeEmptyState(onInstall = { navigate(TvRoutes.SOURCES) })
    }
    val sourceKey = homeTabKey(context.selectedSourceKey ?: page.key)
    val host = LocalTvOverlayHost.current
    val registry = LocalTvRegistry.current
    val openChannels: () -> Unit = {
        val options = context.entries.flatMap { entry ->
            entry.pages.map { source ->
                TvMenuOption(source.key, source.label, detail = entry.label.takeIf { entry.isFolder }, isSelected = source.key == page.key) {
                    state.selectPage(source.key)
                    registry.requestFocus(homeTabKey(entry.pages.first().key))
                }
            }
        }
        host.menu(title = "频道", subtitle = "选择首页片源", options = options)
    }

    val tab = context.tab
    val boardTitle = context.boards.firstOrNull()?.title ?: "精选推荐"
    val showHeroStage = tab?.isActorRank != true && !page.isUnsupported
    if (showHeroStage && picks.isNotEmpty()) {
        TvHomeHeroStage(
            picks = picks,
            index = state.heroIndex,
            motion = state.heroMotion,
            contentKey = page.key to (context.boards.firstOrNull()?.id ?: "hero"),
            boardTitle = boardTitle,
            sourceLabel = page.label,
            navUpKey = sourceKey,
            topBar = { HomeTopBar(context, state, hasHero = true, onChannels = openChannels) },
            onOpen = { navigate(Routes.detail(it)) },
            onPlay = { sid, ep -> navigate(Routes.player(sid, ep)) },
        )
    } else {
        Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 40.dp, top = 16.dp)) {
            HomeTopBar(context, state, hasHero = false, onChannels = openChannels)
        }
        if (showHeroStage && isContentLoading) {
            HomeHeroSkeleton()
        }
    }

    Column(Modifier.fillMaxWidth().padding(start = 92.dp, end = 40.dp)) {
        if (page.isUnsupported) HomeUnsupportedPage(page.label)
        HomeBoardRow(context, state, sourceKey, hasHero = picks.isNotEmpty())
        if (tab?.isActorRank == true) {
            HomeActorRank(tab.actorPluginId)
            return
        }
        ContinueShelf(shelfScroll("continue"))
        BoardShelves(page, context.boards)
    }
}

@Composable
private fun HomeActorRank(pluginId: String?) {
    val app = IdjApp.instance
    val sources = remember(app.plugins.plugins.toList(), app.settings.adultUnlocked) {
    val sources = remember(app.plugins.plugins.toList(), app.cms.adultUnlocked) {
        TvSourceRepo.actorSources()
    }
    var selected by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val source = if (pluginId != null) sources.firstOrNull { it.id == pluginId }
        else sources.firstOrNull { it.id == selected } ?: sources.firstOrNull()
    if (pluginId == null && sources.size > 1) {
        DiscoverChipLine("片源", "home:actors:sources", source?.id?.let { "home:actors:source:$it" },
            sources.map { item -> Triple("home:actors:source:${item.id}", item.name) { selected = item.id } })
    }
    TvActorRankPanel(source, "home:actors")
}

/** 货架横向滚动状态按页面记忆，返回首页时保持位置。 */
@Composable
private fun shelfScroll(id: String): ScrollState = TvMemory.stateOf(LocalTvPageMemory.current, "shelf-scroll:$id") { ScrollState(0) }

/** 继续观看：只保留属于已启用片源的记录；没有记录时不显示。 */
@Composable
private fun ContinueShelf(scroll: ScrollState) {
    val library = app.iduanju.IdjApp.instance.library
    val navigate = LocalTvNavigate.current
    val records = library.continueWatching.filter { TvSourceRepo.isShowVisible(it.seriesId) }.take(CONTINUE_LIMIT)
    if (records.isEmpty()) return
    HomeShelfTitle("继续观看")
    TvShelf("继续观看", scroll, Modifier.padding(top = TvDimens.spaceSm),
        action = Triple("全部", "home:continue:all", { navigate(TvRoutes.HISTORY) }),
        actionHeight = TvDimens.wideCardWidth * 9f / 16f) {
        records.forEach { p -> TvContinueCard(p, key = "home:continue:${p.seriesId}", onClick = { navigate(Routes.resume(p)) }) }
    }
}

/** 榜单货架：首榜前三名（Hero 之后的名次）带排名徽标，「全部」进入通用网格页；限制每行卡片数防止非懒加载货架触发图片解码风暴与 ANR。 */
@Composable
private fun BoardShelves(page: TvHomePage, boards: List<TvHomeBoard>) {
    val navigate = LocalTvNavigate.current
    boards.take(SHELF_BOARD_LIMIT).forEachIndexed { index, board ->
        val items = BoardCache.items[board.id] ?: return@forEachIndexed
        val ranked = index == 0
        val heroOffset = if (ranked && items.size > HERO_PICKS) HERO_PICKS else 0
        val cards = items.drop(heroOffset).take(SHELF_CARD_LIMIT)
        if (cards.isEmpty()) return@forEachIndexed
        HomeShelfTitle(board.title)
        TvShelf(board.title, shelfScroll("${page.key}:${board.id}"), Modifier.padding(top = TvDimens.spaceSm),
            action = Triple("全部", "home:shelf:${board.id}:all", {
                items.forEach { app.iduanju.data.Catalog.rememberPreview(it.seriesId, it.title, it.cover) }
                navigate(TvRoutes.collection("${page.label} · ${board.title}", items.map { it.seriesId }))
            })) {
            cards.forEachIndexed { i, s ->
                val rank = if (ranked && i < RANKED_COUNT) heroOffset + i + 1 else 0
                TvPosterCard(s, key = "home:shelf:${board.id}:${s.seriesId}", onClick = { navigate(Routes.detail(s.seriesId)) }, rank = rank)
            }
        }
    }
}
