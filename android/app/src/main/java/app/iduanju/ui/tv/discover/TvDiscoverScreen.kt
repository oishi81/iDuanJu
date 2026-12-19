package app.iduanju.ui.tv.discover

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import app.iduanju.ui.tv.source.TvBoard
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import app.iduanju.IdjApp
import app.iduanju.ui.Routes
import app.iduanju.ui.theme.IdjThemeColors
import app.iduanju.ui.tv.focus.LocalTvNavigate
import app.iduanju.ui.tv.TvRoutes
import app.iduanju.ui.tv.components.rememberTvResultReveal
import app.iduanju.ui.tv.components.TvEmptyState
import app.iduanju.ui.tv.components.TvButton
import app.iduanju.ui.tv.components.TvTopTab
import app.iduanju.ui.tv.focus.TvPage
import app.iduanju.ui.tv.focus.TvPageShell
import app.iduanju.ui.tv.source.TvSource
import app.iduanju.ui.tv.source.TvSourceRepo
import app.iduanju.ui.tv.theme.TvDimens

private const val HEADER_MARGIN_DP = 14

/**
 * 找剧 Tab（原型 discover.js）：顶部「榜单 / 筛选找片」文字 Tab，两种模式共用一个页面；
 * 返回时保留模式、片源、子榜、筛选条件与焦点。
 */
@Composable
fun TvDiscoverScreen(vm: TvDiscoverState = viewModel()) {
    val navigate = LocalTvNavigate.current
    val app = IdjApp.instance
    val sources = remember(app.plugins.plugins.toList(), app.settings.adultUnlocked) { TvSourceRepo.enabled() }
    val sources = remember(app.plugins.plugins.toList(), app.cms.adultUnlocked) { TvSourceRepo.enabled() }
    val open: (String) -> Unit = { navigate(Routes.detail(it)) }
    TvPage(routeKey = TvRoutes.DISCOVER, initialFocus = { discoverTabKey(vm.mode) }) {
        DiscoverLoaders(vm, sources)
        TvPageShell {
            ModeTabs(vm)
            when (vm.mode) {
                TvDiscoverMode.Rank -> RankPanel(vm, sources, open)
                TvDiscoverMode.Filter -> FilterPanel(vm, sources, open)
            }
        }
    }
}

@Composable
private fun DiscoverLoaders(vm: TvDiscoverState, sources: List<TvSource>) {
    val source = vm.resolve(sources)
    LaunchedEffect(source, vm.mode, vm.filters["genre"]) {
        if (vm.mode == TvDiscoverMode.Filter && source != null) vm.loadPanel(source)
    }
    LaunchedEffect(source, vm.mode, vm.filterRevision) {
        if (vm.mode == TvDiscoverMode.Filter && source != null) vm.loadFiltered(source)
    }
}

@Composable
private fun ModeTabs(vm: TvDiscoverState) {
    Row(Modifier.fillMaxWidth().padding(bottom = HEADER_MARGIN_DP.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(TvDimens.spaceMd)) {
        TvDiscoverMode.entries.forEach { mode ->
            TvTopTab(key = discoverTabKey(mode), label = mode.label, isSelected = mode == vm.mode, onClick = { vm.mode = mode }, zone = "discover:tabs")
        }
    }
}

@Composable
private fun RankPanel(vm: TvDiscoverState, sources: List<TvSource>, open: (String) -> Unit) {
    val source = vm.resolve(sources)
    if (source == null) {
        TvEmptyState(title = "暂无已启用的片源", message = "到「我的 → 片源管理」启用片源后再来看榜单")
        return
    }
    var boardsRetry by remember(source) { mutableIntStateOf(0) }
    val boardResult by key(source, boardsRetry) {
        produceState<Result<List<TvBoard>>?>(null, source) {
            value = try { Result.success(source.loadBoards()) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { Result.failure(e) }
        }
    }
    val actorBoard = TvBoard("__tv_peopleRank", "剧星榜")
    val boards = boardResult?.getOrNull().orEmpty() + listOf(actorBoard)
    val board = vm.selectedBoard(boards).takeUnless { it == actorBoard && vm.boardId != actorBoard.id && (boardResult?.isSuccess != true || !source.supportsActorRank) }
    val isActor = board == actorBoard
    var retry by remember(source, board?.id) { mutableIntStateOf(0) }
    LaunchedEffect(source, board?.id, retry, boardResult) {
        if (!isActor && board != null) vm.loadRank(source, board.id)
    }
    val scope = rememberCoroutineScope()
    val current = board != null && !isActor && vm.rankIsCurrent(source, board.id)
    val ready = current && vm.rankItems.isNotEmpty()
    val reveal = rememberTvResultReveal(source to board?.id, ready)
    Column(verticalArrangement = Arrangement.spacedBy(TvDimens.spaceSm)) {
        DiscoverChipLine("片源", "discover:sources", discoverSourceKey(source.id),
            sources.map { s -> Triple(discoverSourceKey(s.id), s.name) { vm.selectSource(s) } })
        DiscoverChipLine("子榜", "discover:boards", board?.let { discoverBoardKey(it.id) },
            boards.map { b -> Triple(discoverBoardKey(b.id), b.name) { vm.sourceId = source.id; vm.boardId = b.id } })
        when {
            boardResult == null && vm.boardId != actorBoard.id -> DiscoverPodiumSkeleton()
            isActor ->
                TvActorRankPanel(source.takeIf { it.supportsActorRank }, "discover:actors")
            boardResult?.isFailure == true -> TvEmptyState(title = "无法加载子榜", message = "检查网络或更换片源后再试",
                action = Triple("重试", "discover:boards:retry", { boardsRetry++ }))
            board == null -> TvEmptyState(title = "这个片源没有剧集榜单", message = "请选择其他片源")
            !current || vm.rankLoading && vm.rankItems.isEmpty() -> DiscoverPodiumSkeleton()
            vm.rankError != null && vm.rankItems.isEmpty() -> TvEmptyState(title = "无法加载榜单", message = vm.rankError, action = Triple("重试", "discover:rank:retry", { retry++ }))
            else -> Column(reveal.fillMaxWidth()) {
                DiscoverRankList(vm.rankItems, open)
                if (vm.rankHasMore) {
                    vm.rankError?.let { Text(it, color = IdjThemeColors.secondary) }
                    TvButton("discover:rank:more", if (vm.rankLoading) "加载中…" else if (vm.rankError != null) "重试" else "加载更多剧集",
                        onClick = { scope.launch { vm.loadRank(source, board.id, more = true) } })
                }
            }
        }
    }
}

@Composable
private fun FilterPanel(vm: TvDiscoverState, sources: List<TvSource>, open: (String) -> Unit) {
    val source = vm.resolve(sources)
    if (source == null) {
        TvEmptyState(title = "暂无已启用的片源", message = "到「我的 → 片源管理」启用片源后再来筛选")
        return
    }
    val scope = rememberCoroutineScope()
    DiscoverFilterPanel(vm, source, onReset = vm::resetFilters, onOpen = open,
        onMore = { scope.launch { vm.loadFiltered(source, more = true) } })
}
