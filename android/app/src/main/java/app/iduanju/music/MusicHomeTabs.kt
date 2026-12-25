package app.iduanju.music

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.IdjApp
import app.iduanju.ui.LocalNavigate
import app.iduanju.ui.components.GlassToast
import app.iduanju.ui.components.GlassPullToRefresh
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private fun cleanChartCaption(raw: String): String {
    val parts = raw.split("·").map { it.trim() }.filter { it.isNotEmpty() }
    if (parts.size == 2 && parts[0].contains("更新") && parts[1].contains("更新") && parts[0].none { it.isDigit() }) {
        return parts[1]
    }
    return raw
}

// ==================== 1. 推荐 (DiscoverTab: Coda Featured + 3-Row Track Matrix + Mood Scenes + Shelves) ====================

private fun LazyListScope.codaSearchResultsSection(
    keyPrefix: String,
    pad: Dp,
    isWideLayout: Boolean,
    searching: Boolean,
    searchActiveQuery: String,
    hasCompletedSearch: Boolean,
    searchQueriedSources: Int,
    searchSourceFilter: String?,
    onSelectSearchSourceFilter: (String?) -> Unit,
    searchPage: Int,
    searchHasMore: Boolean,
    loadingMoreSearch: Boolean,
    onLoadMoreSearch: () -> Unit,
    searchResults: List<MusicTrack>,
    searchPlaylists: List<MusicPlaylist>,
    onClearSearch: () -> Unit,
    onOpenPlugins: () -> Unit,
    onOpenPlaylist: (MusicPlaylist) -> Unit,
    onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
) {
    if (searching && searchResults.isEmpty() && searchPlaylists.isEmpty()) {
        item("${keyPrefix}_searching") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = pad, vertical = 48.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(Modifier.size(26.dp), color = CodaTheme.accent, strokeWidth = 2.5.dp)
                Text(
                    text = if (searchActiveQuery.isNotBlank()) "正在聚合搜索「$searchActiveQuery」…" else "正在聚合搜索…",
                    fontSize = 14.sp,
                    color = CodaTheme.secondary,
                )
                Text(
                    text = "取消",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = CodaTheme.accent,
                    modifier = Modifier.clickable(onClick = onClearSearch),
                )
            }
        }
        return
    }

    if (hasCompletedSearch && !searching && searchResults.isEmpty() && searchPlaylists.isEmpty()) {
        item("${keyPrefix}_empty") {
            Box(Modifier.padding(horizontal = pad)) {
                if (searchQueriedSources == 0) {
                    CodaLibraryEmptyCard(
                        icon = Icons.Rounded.Extension,
                        tint = CodaTheme.accent,
                        title = "暂无可搜索的音乐源",
                        subtitle = "请先安装或启用支持搜索的音乐插件 / MusicFree 音源，或添加个人 NAS 曲库后再试",
                        primaryLabel = "管理音乐插件",
                        onPrimary = onOpenPlugins,
                        secondaryLabel = "清空搜索",
                        onSecondary = onClearSearch,
                    )
                } else {
                    CodaLibraryEmptyCard(
                        icon = Icons.Rounded.Search,
                        tint = CodaTheme.secondary,
                        title = if (searchActiveQuery.isNotBlank()) "未找到「$searchActiveQuery」相关结果" else "未找到相关结果",
                        subtitle = "已查询 $searchQueriedSources 个音源，换个关键词、歌手名或精简字词试试",
                        primaryLabel = "清空搜索",
                        onPrimary = onClearSearch,
                        secondaryLabel = null,
                        onSecondary = null,
                    )
                }
            }
        }
        return
    }

    if (searchPlaylists.isNotEmpty()) {
        item("${keyPrefix}_playlists") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CodaSectionHeader(
                    title = "相关歌单",
                    subtitle = "在线找到 ${searchPlaylists.size} 个歌单",
                    modifier = Modifier.padding(horizontal = pad),
                    trailing = if (searchResults.isEmpty()) {
                        {
                            Text(
                                "清空",
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = CodaTheme.accent,
                                modifier = Modifier.clickable(onClick = onClearSearch),
                            )
                        }
                    } else null,
                )
                val cardSide = if (isWideLayout) 154.dp else 136.dp
                LazyRow(
                    contentPadding = PaddingValues(horizontal = pad),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(searchPlaylists, key = { "${keyPrefix}_pl_${it.id}" }) { pl ->
                        CodaPlaylistCoverCard(pl = pl, side = cardSide, onClick = { onOpenPlaylist(pl) })
                    }
                }
            }
        }
    }

    if (searchResults.isNotEmpty()) {
        val sourceCounts = LinkedHashMap<String, Int>()
        searchResults.forEach { t ->
            val label = t.sourceDisplayLabel
            sourceCounts[label] = (sourceCounts[label] ?: 0) + 1
        }
        val activeFilter = searchSourceFilter?.takeIf { sourceCounts.containsKey(it) }
        val filteredResults = if (activeFilter == null) {
            searchResults
        } else {
            searchResults.filter { it.sourceDisplayLabel == activeFilter }
        }

        item("${keyPrefix}_tracks_hdr") {
            CodaSectionHeader(
                title = "聚合搜索结果",
                subtitle = if (activeFilter != null) {
                    "已筛选 ${filteredResults.size} / ${searchResults.size} 首 · $activeFilter"
                } else {
                    "已加载 ${searchResults.size} 首" + if (searchHasMore) " · 可继续加载" else ""
                },
                modifier = Modifier.padding(horizontal = pad),
                trailing = {
                    Text(
                        "清空",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = CodaTheme.accent,
                        modifier = Modifier.clickable(onClick = onClearSearch),
                    )
                },
            )
        }

        if (sourceCounts.size > 1) {
            item("${keyPrefix}_source_filter") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = pad),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val allOn = activeFilter == null
                    Box(
                        modifier = Modifier
                            .height(30.dp)
                            .clip(CircleShape)
                            .background(if (allOn) CodaTheme.accent.copy(alpha = 0.14f) else CodaTheme.fill)
                            .clickable { onSelectSearchSourceFilter(null) }
                            .padding(horizontal = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "全部 (${searchResults.size})",
                            fontSize = 12.5.sp,
                            fontWeight = if (allOn) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (allOn) CodaTheme.accent else CodaTheme.fg,
                        )
                    }
                    sourceCounts.forEach { (label, cnt) ->
                        val on = activeFilter == label
                        Box(
                            modifier = Modifier
                                .height(30.dp)
                                .clip(CircleShape)
                                .background(if (on) CodaTheme.accent.copy(alpha = 0.14f) else CodaTheme.fill)
                                .clickable { onSelectSearchSourceFilter(if (on) null else label) }
                                .padding(horizontal = 12.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "$label ($cnt)",
                                fontSize = 12.5.sp,
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (on) CodaTheme.accent else CodaTheme.fg,
                            )
                        }
                    }
                }
            }
        }

        items(filteredResults, key = { "${keyPrefix}_sr_${it.id}" }) { t ->
            CodaTrackRow(
                track = t,
                onClick = { onPlayTrack(t, filteredResults) },
                modifier = Modifier.padding(horizontal = pad),
            )
        }

        item("${keyPrefix}_load_more") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = pad, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (loadingMoreSearch) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(16.dp), color = CodaTheme.accent, strokeWidth = 2.dp)
                        Text("正在加载第 ${searchPage + 1} 页…", fontSize = 13.sp, color = CodaTheme.secondary)
                    }
                } else if (searchHasMore) {
                    LaunchedEffect(searchActiveQuery, searchPage) {
                        onLoadMoreSearch()
                    }
                    Row(
                        modifier = Modifier
                            .height(38.dp)
                            .clip(CircleShape)
                            .background(CodaTheme.fill)
                            .border(0.6.dp, CodaTheme.divider, CircleShape)
                            .clickable(onClick = onLoadMoreSearch)
                            .padding(horizontal = 18.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.ExpandMore, null, tint = CodaTheme.accent, modifier = Modifier.size(18.dp))
                        Text("加载更多", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = CodaTheme.fg)
                    }
                } else {
                    Text(
                        "已显示全部 ${filteredResults.size} 首搜索结果",
                        fontSize = 12.sp,
                        color = CodaTheme.tertiary,
                    )
                }
            }
        }
    }
}

@Composable
internal fun DiscoverTab(
    pad: Dp,
    topPad: Dp,
    bottomPad: Dp,
    isWideLayout: Boolean,
    isMediumOrWide: Boolean,
    isShortViewport: Boolean,
    mainContentWidthDp: Int,
    searchText: String,
    onSearchTextChange: (String) -> Unit,
    onSearchSubmit: () -> Unit,
    onClearSearch: () -> Unit,
    searching: Boolean,
    searchActiveQuery: String,
    hasCompletedSearch: Boolean,
    searchQueriedSources: Int,
    searchSourceFilter: String?,
    onSelectSearchSourceFilter: (String?) -> Unit,
    searchPage: Int,
    searchHasMore: Boolean,
    loadingMoreSearch: Boolean,
    onLoadMoreSearch: () -> Unit,
    searchResults: List<MusicTrack>,
    searchPlaylists: List<MusicPlaylist>,
    searchPlaceholder: String,
    heroTracks: List<MusicTrack>,
    charts: List<MusicChart>,
    dailyTracks: List<MusicTrack>,
    dailyIsPersonalized: Boolean,
    recommendedPlaylists: List<MusicPlaylist>,
    recPlaylistsPersonalized: Boolean,
    fmTracks: List<MusicTrack>,
    fmIsPersonalized: Boolean,
    loadingCharts: Boolean,
    activeMoodId: String?,
    onTriggerMood: (CodaMoodTileSpec) -> Unit,
    onOpenChart: (MusicChart) -> Unit,
    onOpenPlaylist: (MusicPlaylist) -> Unit,
    onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
    onOpenDaily: () -> Unit,
    onOpenExplore: () -> Unit,
    onOpenLibrarySegment: (Int) -> Unit,
    hasPlugins: Boolean,
    hasNas: Boolean,
    activeLxNames: List<String>,
    favorites: List<MusicTrack>,
    nasTracks: List<MusicTrack>,
    recents: List<MusicTrack>,
    onOpenPlugins: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenImportMF: () -> Unit,
    onOpenAddNAS: () -> Unit,
    onPlayFM: () -> Unit,
    onRefresh: () -> Unit,
) {
    val player = IdjApp.instance.musicPlayer
    val sectionSpace = if (isShortViewport) 18.dp else 26.dp
    val recentPool = remember(recents) {
        val withCover = recents.filter { it.coverURL.isNotBlank() }
        val withoutCover = recents.filter { it.coverURL.isBlank() }
        (withCover + withoutCover).take(12)
    }

    GlassPullToRefresh(
        isRefreshing = loadingCharts && (charts.isNotEmpty() || dailyTracks.isNotEmpty()),
        onRefresh = onRefresh,
        topInset = topPad,
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = topPad + 4.dp, bottom = bottomPad),
            verticalArrangement = Arrangement.spacedBy(sectionSpace),
        ) {
            if (!isWideLayout && (hasPlugins || hasNas)) {
                item("search_bar") {
                    CodaSearchField(
                        value = searchText,
                        onValueChange = onSearchTextChange,
                        onSubmit = onSearchSubmit,
                        onClear = onClearSearch,
                        placeholder = searchPlaceholder,
                        searching = searching,
                        compact = false,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = pad),
                    )
                }
            }

            val showSearchSection = searching || hasCompletedSearch || searchResults.isNotEmpty() || searchPlaylists.isNotEmpty()
            if (showSearchSection) {
                codaSearchResultsSection(
                    keyPrefix = "disc",
                    pad = pad,
                    isWideLayout = isWideLayout,
                    searching = searching,
                    searchActiveQuery = searchActiveQuery,
                    hasCompletedSearch = hasCompletedSearch,
                    searchQueriedSources = searchQueriedSources,
                    searchSourceFilter = searchSourceFilter,
                    onSelectSearchSourceFilter = onSelectSearchSourceFilter,
                    searchPage = searchPage,
                    searchHasMore = searchHasMore,
                    loadingMoreSearch = loadingMoreSearch,
                    onLoadMoreSearch = onLoadMoreSearch,
                    searchResults = searchResults,
                    searchPlaylists = searchPlaylists,
                    onClearSearch = onClearSearch,
                    onOpenPlugins = onOpenPlugins,
                    onOpenPlaylist = onOpenPlaylist,
                    onPlayTrack = onPlayTrack,
                )
            } else if (!hasPlugins) {
                item("empty_sources") {
                    CodaEmptySourcesView(
                        isWideLayout = isWideLayout,
                        activeLxNames = activeLxNames,
                        nasTracks = nasTracks,
                        onOpenPlugins = onOpenPlugins,
                        onOpenSettings = onOpenSettings,
                        onOpenImportMF = onOpenImportMF,
                        onOpenAddNAS = onOpenAddNAS,
                        onOpenNasTab = { onOpenLibrarySegment(2) },
                        onPlayTrack = onPlayTrack,
                        modifier = Modifier.padding(horizontal = pad),
                    )
                }
            } else {
                // 1) 专属精选推荐 — Coda Tall Flowing Gradient & Cover-Melt Featured Cards
                item("featured_cards") {
                    val cardW = if (isWideLayout) 232.dp else if (isShortViewport) 184.dp else 206.dp
                    val cardH = if (isWideLayout) 308.dp else if (isShortViewport) 216.dp else 276.dp
                    val dailyCover = dailyTracks.firstOrNull()?.coverURL?.ifBlank { null }
                        ?: heroTracks.firstOrNull()?.coverURL.orEmpty()
                    val dailyDesc = dailyTracks.take(3).joinToString("、") { it.title }
                    val favDesc = if (favorites.isEmpty()) {
                        "红心收藏后开启你的专属循环"
                    } else {
                        "已收藏 ${favorites.size} 首 · ${favorites.take(2).joinToString("、") { it.title }}"
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        CodaSectionHeader("专属精选推荐", modifier = Modifier.padding(horizontal = pad))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = pad),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            item("feat_daily") {
                                CodaFeaturedCard(
                                    badgeText = if (dailyIsPersonalized) "私人日推" else "每日推荐",
                                    badgeIcon = Icons.Rounded.CalendarToday,
                                    headline = "每日推荐",
                                    caption = if (dailyIsPersonalized) "根据你的口味每天更新" else "今日多源精选混排",
                                    detail = dailyDesc.ifBlank { "30 首为你挑选的今日曲目" },
                                    style = if (dailyCover.isBlank()) {
                                        CodaFeaturedStyle.Mix(CodaTheme.limeMixPalette, variant = 0)
                                    } else {
                                        CodaFeaturedStyle.Cover(dailyCover, CodaTheme.limeMixPalette)
                                    },
                                    width = cardW,
                                    height = cardH,
                                    onTap = onOpenDaily,
                                    onPlay = { dailyTracks.firstOrNull()?.let { onPlayTrack(it, dailyTracks) } ?: onOpenDaily() },
                                )
                            }

                            item("feat_fm") {
                                CodaFeaturedCard(
                                    badgeText = if (fmIsPersonalized) "私人漫游" else "电台漫游",
                                    badgeIcon = Icons.Rounded.Radio,
                                    headline = "私人漫游",
                                    caption = "随心探索 · 无缝切歌",
                                    detail = fmTracks.firstOrNull()?.let { "${it.title} · ${it.primaryArtistName}" }
                                        ?: "直连多源探索你的专属电台",
                                    style = CodaFeaturedStyle.Mix(CodaTheme.oceanMixPalette, variant = 1),
                                    width = cardW,
                                    height = cardH,
                                    onTap = onPlayFM,
                                    onPlay = onPlayFM,
                                )
                            }

                            item("feat_heart") {
                                CodaFeaturedCard(
                                    badgeText = "音乐库",
                                    badgeIcon = Icons.Rounded.Favorite,
                                    headline = "心动模式",
                                    caption = "只听喜欢的",
                                    detail = favDesc,
                                    style = CodaFeaturedStyle.Mix(CodaTheme.heartMixPalette, variant = 2),
                                    width = cardW,
                                    height = cardH,
                                    onTap = {
                                        if (favorites.isNotEmpty()) {
                                            onPlayTrack(favorites.first(), favorites)
                                        } else {
                                            onOpenLibrarySegment(0)
                                        }
                                    },
                                    onPlay = {
                                        when {
                                            favorites.isNotEmpty() -> {
                                                val shuf = favorites.shuffled()
                                                onPlayTrack(shuf.first(), shuf)
                                            }
                                            dailyTracks.isNotEmpty() -> onPlayTrack(dailyTracks.first(), dailyTracks)
                                            charts.firstOrNull()?.tracks?.isNotEmpty() == true -> {
                                                val list = charts.first().tracks
                                                onPlayTrack(list.first(), list)
                                            }
                                            else -> onOpenLibrarySegment(0)
                                        }
                                    },
                                )
                            }

                            if (charts.isEmpty() && loadingCharts) {
                                items(2, key = { "feat-load-$it" }) {
                                    Box(
                                        Modifier
                                            .size(cardW, cardH)
                                            .clip(RoundedCornerShape(CodaTheme.Radius.featured))
                                            .background(CodaTheme.subtleFill)
                                            .border(0.6.dp, CodaTheme.divider, RoundedCornerShape(CodaTheme.Radius.featured)),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        CircularProgressIndicator(Modifier.size(22.dp), color = CodaTheme.accent, strokeWidth = 2.dp)
                                    }
                                }
                            } else {
                                itemsIndexed(charts.take(3), key = { _, c -> "feat-chart-${c.id}" }) { idx, chart ->
                                    val palette = CodaTheme.paletteForName(chart.displaySourceLabel)
                                    val topNames = chart.tracks.take(3).joinToString("、") { it.title }
                                    val firstCover = chart.coverURLs.firstOrNull().orEmpty()
                                    CodaFeaturedCard(
                                        badgeText = chart.displaySourceLabel,
                                        badgeIcon = Icons.AutoMirrored.Rounded.TrendingUp,
                                        headline = chart.name,
                                        caption = cleanChartCaption(chart.updatedLabel),
                                        detail = topNames.ifBlank { "实时热门趋势榜单" },
                                        style = if (firstCover.isNotBlank() && idx % 2 == 1) {
                                            CodaFeaturedStyle.Cover(firstCover, palette)
                                        } else {
                                            CodaFeaturedStyle.Mix(palette, variant = idx + 3)
                                        },
                                        width = cardW,
                                        height = cardH,
                                        onTap = { onOpenChart(chart) },
                                        onPlay = chart.tracks.firstOrNull()?.let { first ->
                                            { onPlayTrack(first, chart.tracks) }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                // 2) 为你精选歌曲 — Coda 3-Row Horizontal Track Matrix
                val recSongs = if (dailyTracks.isNotEmpty()) dailyTracks else charts.flatMap { it.tracks }.distinctBy { it.id }
                if (recSongs.isNotEmpty()) {
                    item("rec_matrix") {
                        val padInt = pad.value.toInt()
                        val avail = (mainContentWidthDp - padInt * 2).coerceAtLeast(280)
                        val colSpacingDp = if (isWideLayout) pad + 8.dp else 18.dp
                        val colWidthDp: Dp = when {
                            isWideLayout -> {
                                val targetCols = if (avail >= 860) 3 else 2
                                floor((avail - colSpacingDp.value * (targetCols - 1)) / targetCols).dp
                            }
                            isMediumOrWide -> floor((avail - colSpacingDp.value) / 2f).dp
                            else -> (avail - 58).coerceIn(256, 306).dp
                        }
                        val columns = remember(recSongs) { recSongs.take(15).chunked(3) }

                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            CodaSectionHeader(
                                title = if (dailyIsPersonalized) "根据你喜爱的歌曲推荐" else "为你精选歌曲",
                                showChevron = true,
                                onTapTitle = onOpenDaily,
                                modifier = Modifier.padding(horizontal = pad),
                            )
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = pad),
                                horizontalArrangement = Arrangement.spacedBy(colSpacingDp),
                            ) {
                                itemsIndexed(columns, key = { idx, _ -> "rec-col-$idx" }) { _, group ->
                                    Column(Modifier.width(colWidthDp)) {
                                        group.forEach { track ->
                                            CodaTrackRow(
                                                track = track,
                                                dense = true,
                                                showDivider = false,
                                                onClick = { onPlayTrack(track, recSongs) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 3) 听歌模式 — Coda Concentric 28dp Blurred Panel + 14 Square Mood Tiles
                item("listening_modes") {
                    val moods = CodaMoodTileSpec.curated
                    val moodInset = 12.dp
                    val moodOuterRadius = CodaConcentric.outer(CodaTheme.Radius.tile, moodInset) // 28dp
                    val moodShape = RoundedCornerShape(moodOuterRadius)
                    val moodBgCover = player.currentTrack?.coverURL?.takeIf { it.isNotBlank() }
                        ?: heroTracks.firstOrNull()?.coverURL.orEmpty()

                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CodaSectionHeader(
                            title = "听歌模式",
                            subtitle = "按当下氛围一键开启场景电台",
                            modifier = Modifier.padding(horizontal = pad),
                        )

                        Box(
                            modifier = Modifier
                                .padding(horizontal = pad)
                                .fillMaxWidth()
                                .shadow(
                                    elevation = if (CodaTheme.dark) 10.dp else 4.dp,
                                    shape = moodShape,
                                    ambientColor = Color.Black.copy(alpha = if (CodaTheme.dark) 0.28f else 0.06f),
                                    spotColor = Color.Black.copy(alpha = if (CodaTheme.dark) 0.28f else 0.06f),
                                )
                                .clip(moodShape)
                                .background(if (CodaTheme.dark) Color(0xFF1C1E26) else CodaTheme.surface)
                                .border(0.7.dp, CodaTheme.divider, moodShape),
                        ) {
                            if (moodBgCover.isNotBlank()) {
                                CodaBlurredCover(
                                    url = moodBgCover,
                                    alpha = if (CodaTheme.dark) 0.42f else 0.08f,
                                    blurRadius = 6,
                                    modifier = Modifier.matchParentSize(),
                                )
                            }
                            if (CodaTheme.dark) {
                                Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.30f)))
                            }

                            if (isWideLayout) {
                                // Responsive 7×2 grid fills 100% of wide tablet panel
                                Column(
                                    modifier = Modifier.fillMaxWidth().padding(moodInset),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    moods.chunked(7).forEach { row ->
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            row.forEach { mood ->
                                                CodaListeningModeCard(
                                                    spec = mood,
                                                    side = 104.dp,
                                                    flexibleWidth = true,
                                                    isCurrent = activeMoodId == mood.id,
                                                    isPlaying = player.isPlaying,
                                                    onTap = { onTriggerMood(mood) },
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                // 2-row horizontal scroll sized cleanly for 3.45 (phone) / 5.45 (unfolded) peek columns
                                val cardW = (mainContentWidthDp - pad.value * 2).coerceAtLeast(300f)
                                val visibleCols = if (isMediumOrWide) 5.45f else 3.45f
                                val tileSide = floor((cardW - moodInset.value - (ceil(visibleCols) - 1f) * 10f) / visibleCols)
                                    .coerceIn(86f, 104f).dp
                                val pairs = remember(moods) { moods.chunked(2) }
                                LazyRow(
                                    contentPadding = PaddingValues(moodInset),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    itemsIndexed(pairs, key = { idx, _ -> "mood-col-$idx" }) { _, col ->
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            col.forEach { mood ->
                                                CodaListeningModeCard(
                                                    spec = mood,
                                                    side = tileSide,
                                                    isCurrent = activeMoodId == mood.id,
                                                    isPlaying = player.isPlaying,
                                                    onTap = { onTriggerMood(mood) },
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 4) 推荐歌单 — Coda 18dp Rounded Cover Shelf
                if (recommendedPlaylists.isNotEmpty()) {
                    item("rec_playlists") {
                        val cardSide = if (isWideLayout) 166.dp else 148.dp
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            CodaSectionHeader(
                                title = if (recPlaylistsPersonalized) "个性推荐歌单" else "精选歌单",
                                showChevron = true,
                                onTapTitle = onOpenExplore,
                                modifier = Modifier.padding(horizontal = pad),
                                trailing = {
                                    Row(
                                        modifier = Modifier.clickable(onClick = onRefresh).padding(vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(Icons.Rounded.Refresh, null, tint = CodaTheme.secondary, modifier = Modifier.size(15.dp))
                                        Text("换一批", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = CodaTheme.secondary)
                                    }
                                },
                            )
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = pad),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                items(recommendedPlaylists, key = { it.id }) { pl ->
                                    CodaPlaylistCoverCard(pl = pl, side = cardSide, onClick = { onOpenPlaylist(pl) })
                                }
                            }
                        }
                    }
                }

                // 5) 排行榜速览
                if (charts.isNotEmpty()) {
                    item("charts_preview") {
                        val cols = when {
                            mainContentWidthDp >= 1120 -> 3
                            isMediumOrWide -> 2
                            else -> 1
                        }
                        val previewCharts = charts.take(if (isMediumOrWide) 6 else 2)
                        Column(
                            modifier = Modifier.padding(horizontal = pad),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            CodaSectionHeader("排行榜", showChevron = true, onTapTitle = onOpenExplore)
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                previewCharts.chunked(cols).forEach { row ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        row.forEach { chart ->
                                            CodaChartCard(
                                                chart = chart,
                                                onOpen = { onOpenChart(chart) },
                                                onPlayFirst = chart.tracks.firstOrNull()?.let { first ->
                                                    { onPlayTrack(first, chart.tracks) }
                                                },
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                        }
                    }
                }

                // 6) 最近播放
                if (recentPool.isNotEmpty()) {
                    item("recent_shelf") {
                        val cardSide = if (isWideLayout) 148.dp else 130.dp
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            CodaSectionHeader(
                                title = "最近播放",
                                showChevron = true,
                                onTapTitle = { onOpenLibrarySegment(3) },
                                modifier = Modifier.padding(horizontal = pad),
                            )
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = pad),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                items(recentPool, key = { "rec-shelf-${it.id}" }) { t ->
                                    val isCur = player.currentTrack?.id == t.id
                                    Column(
                                        modifier = Modifier
                                            .width(cardSide)
                                            .clickable { onPlayTrack(t, recentPool) },
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Box(
                                            Modifier
                                                .size(cardSide)
                                                .clip(RoundedCornerShape(CodaTheme.Radius.shelfCover))
                                                .border(0.5.dp, CodaTheme.divider, RoundedCornerShape(CodaTheme.Radius.shelfCover)),
                                        ) {
                                            YMCoverImage(t.coverURL, Modifier.fillMaxSize(), corner = CodaTheme.Radius.shelfCover)
                                        }
                                        Text(
                                            text = t.title,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isCur) CodaTheme.accent else CodaTheme.fg,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = t.artist,
                                            fontSize = 12.sp,
                                            color = CodaTheme.secondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ==================== 2. 探索 (ChartsTab: Search + Platform Filter + Charts Square Strip + Playlist Grid) ====================

@Composable
internal fun ChartsTab(
    pad: Dp,
    topPad: Dp,
    bottomPad: Dp,
    isWideLayout: Boolean,
    isMediumOrWide: Boolean,
    mainContentWidthDp: Int,
    searchText: String,
    onSearchTextChange: (String) -> Unit,
    onSearchSubmit: () -> Unit,
    onClearSearch: () -> Unit,
    searching: Boolean,
    searchActiveQuery: String,
    hasCompletedSearch: Boolean,
    searchQueriedSources: Int,
    searchSourceFilter: String?,
    onSelectSearchSourceFilter: (String?) -> Unit,
    searchPage: Int,
    searchHasMore: Boolean,
    loadingMoreSearch: Boolean,
    onLoadMoreSearch: () -> Unit,
    searchResults: List<MusicTrack>,
    searchPlaylists: List<MusicPlaylist>,
    searchPlaceholder: String,
    enabledPlugins: List<Pair<String, String>>,
    activeLxNames: List<String>,
    selectedPluginId: String?,
    onSelectPluginId: (String?) -> Unit,
    charts: List<MusicChart>,
    recommendedPlaylists: List<MusicPlaylist>,
    loading: Boolean,
    onRefresh: () -> Unit,
    onOpenChart: (MusicChart) -> Unit,
    onOpenPlaylist: (MusicPlaylist) -> Unit,
    onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
    onOpenPlugins: () -> Unit,
) {
    val shownCharts = remember(charts, selectedPluginId) {
        val filtered = charts.filter { selectedPluginId == null || it.pluginId == selectedPluginId }
        if (selectedPluginId != null) filtered else {
            // 「全部」视图里按「榜单名 + 榜首单曲」去重，避免插件与内置直连同名榜单并排出现（与桌面端一致）
            val seen = HashSet<String>()
            filtered.filter { c ->
                seen.add("${c.name}::${c.tracks.firstOrNull()?.title.orEmpty()}")
            }
        }
    }
    val shownPlaylists = remember(recommendedPlaylists, selectedPluginId) {
        recommendedPlaylists.filter { selectedPluginId == null || it.pluginId == selectedPluginId }
    }
    val platforms = remember(enabledPlugins) {
        buildList<Pair<String?, String>> {
            add(null to "全部")
            enabledPlugins.forEach { add(it.first to it.second) }
        }
    }

    GlassPullToRefresh(
        isRefreshing = loading && (shownCharts.isNotEmpty() || shownPlaylists.isNotEmpty()),
        onRefresh = onRefresh,
        topInset = topPad,
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = topPad + 4.dp, bottom = bottomPad),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            if (!isWideLayout) {
                item("explore_search") {
                    CodaSearchField(
                        value = searchText,
                        onValueChange = onSearchTextChange,
                        onSubmit = onSearchSubmit,
                        onClear = onClearSearch,
                        placeholder = searchPlaceholder,
                        searching = searching,
                        compact = false,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = pad),
                    )
                }
            }

            val showSearchSection = searching || hasCompletedSearch || searchResults.isNotEmpty() || searchPlaylists.isNotEmpty()
            if (showSearchSection) {
                codaSearchResultsSection(
                    keyPrefix = "ex",
                    pad = pad,
                    isWideLayout = isWideLayout,
                    searching = searching,
                    searchActiveQuery = searchActiveQuery,
                    hasCompletedSearch = hasCompletedSearch,
                    searchQueriedSources = searchQueriedSources,
                    searchSourceFilter = searchSourceFilter,
                    onSelectSearchSourceFilter = onSelectSearchSourceFilter,
                    searchPage = searchPage,
                    searchHasMore = searchHasMore,
                    loadingMoreSearch = loadingMoreSearch,
                    onLoadMoreSearch = onLoadMoreSearch,
                    searchResults = searchResults,
                    searchPlaylists = searchPlaylists,
                    onClearSearch = onClearSearch,
                    onOpenPlugins = onOpenPlugins,
                    onOpenPlaylist = onOpenPlaylist,
                    onPlayTrack = onPlayTrack,
                )
            } else {
                if (platforms.size > 2) {
                    item("platform_filter") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = pad),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            platforms.forEach { (pid, label) ->
                                val on = selectedPluginId == pid
                                Box(
                                    modifier = Modifier
                                        .height(32.dp)
                                        .clip(CircleShape)
                                        .background(if (on) CodaTheme.accent.copy(alpha = 0.14f) else CodaTheme.fill)
                                        .clickable { onSelectPluginId(pid) }
                                        .padding(horizontal = 14.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 13.sp,
                                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (on) CodaTheme.accent else CodaTheme.fg,
                                    )
                                }
                            }
                        }
                    }
                }

                if (enabledPlugins.isEmpty()) {
                    item("no_plugins") {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = pad, vertical = 56.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                if (activeLxNames.isEmpty()) "暂未安装音乐插件" else "洛雪音源不含榜单，请搭配音乐插件",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = CodaTheme.fg,
                            )
                            Text(
                                if (activeLxNames.isEmpty()) {
                                    "App 不内置第三方音乐榜单，请在「插件管理」导入外部音乐插件后查看"
                                } else {
                                    "已启用「${activeLxNames.joinToString("、")}」，但它仅负责音频直链解析。导入任意音乐目录插件即可查看排行榜并联动播放。"
                                },
                                fontSize = 13.sp,
                                color = CodaTheme.secondary,
                                textAlign = TextAlign.Center,
                                lineHeight = 19.sp,
                            )
                            Box(
                                Modifier
                                    .padding(top = 4.dp)
                                    .height(40.dp)
                                    .clip(CircleShape)
                                    .background(CodaTheme.primaryCTA)
                                    .clickable(onClick = onOpenPlugins)
                                    .padding(horizontal = 22.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("前往安装插件", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = CodaTheme.onPrimaryCTA)
                            }
                        }
                    }
                } else if (loading && shownCharts.isEmpty()) {
                    item("loading_explore") {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 60.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(Modifier.size(24.dp), color = CodaTheme.accent, strokeWidth = 2.2.dp)
                            Text("正在直连拉取实时榜单与推荐歌单…", fontSize = 13.sp, color = CodaTheme.secondary)
                        }
                    }
                } else {
                    if (shownCharts.isNotEmpty()) {
                        item("hot_charts_strip") {
                            val chartSide = if (isWideLayout) 168.dp else 138.dp
                            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                CodaSectionHeader(
                                    title = "热门榜单",
                                    subtitle = "横向滑览各平台趋势榜",
                                    modifier = Modifier.padding(horizontal = pad),
                                )
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = pad),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    items(shownCharts, key = { "sq-${it.id}" }) { chart ->
                                        CodaExploreChartSquareCard(
                                            chart = chart,
                                            side = chartSide,
                                            onOpen = { onOpenChart(chart) },
                                            onPlayFirst = chart.tracks.firstOrNull()?.let { first ->
                                                { onPlayTrack(first, chart.tracks) }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (shownPlaylists.isNotEmpty()) {
                        item("explore_playlists_hdr") {
                            CodaSectionHeader(
                                title = "精选歌单",
                                subtitle = "发现高赞主题歌单",
                                modifier = Modifier.padding(horizontal = pad),
                            )
                        }
                        val gridCols = when {
                            mainContentWidthDp >= 1080 -> 5
                            isWideLayout -> 4
                            isMediumOrWide -> 3
                            else -> 2
                        }
                        itemsIndexed(shownPlaylists.chunked(gridCols), key = { idx, _ -> "pl-grid-$idx" }) { _, row ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = pad),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                row.forEach { pl ->
                                    CodaExplorePlaylistGridCard(
                                        pl = pl,
                                        onClick = { onOpenPlaylist(pl) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                repeat(gridCols - row.size) { Spacer(Modifier.weight(1f)) }
                            }
                        }
                    } else if (shownCharts.isNotEmpty()) {
                        item("explore_charts_fallback") {
                            val cols = when {
                                mainContentWidthDp >= 1120 -> 3
                                isMediumOrWide -> 2
                                else -> 1
                            }
                            Column(
                                modifier = Modifier.padding(horizontal = pad),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                CodaSectionHeader("全部榜单速览")
                                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                    shownCharts.chunked(cols).forEach { row ->
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                            row.forEach { chart ->
                                                CodaChartCard(
                                                    chart = chart,
                                                    onOpen = { onOpenChart(chart) },
                                                    onPlayFirst = chart.tracks.firstOrNull()?.let { first ->
                                                        { onPlayTrack(first, chart.tracks) }
                                                    },
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                            repeat(cols - row.size) { Spacer(Modifier.weight(1f)) }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        item("explore_empty_retry") {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 60.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text("暂时未能拉取榜单", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = CodaTheme.fg)
                                Box(
                                    Modifier
                                        .height(38.dp)
                                        .clip(CircleShape)
                                        .background(CodaTheme.primaryCTA)
                                        .clickable(onClick = onRefresh)
                                        .padding(horizontal = 18.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text("重新加载", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = CodaTheme.onPrimaryCTA)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

// ==================== 3. 典藏 (ArchiveTab: Coda Horizontal 3D Cover Flow + Synced Thumbnail Strip) ====================

@Composable
internal fun ArchiveTab(
    pad: Dp,
    topPad: Dp,
    bottomPad: Dp,
    isWideLayout: Boolean,
    isShortViewport: Boolean,
    tracks: List<MusicTrack>,
    focusIndex: Float,
    onFocusChange: (Float) -> Unit,
    onPlay: (MusicTrack, List<MusicTrack>) -> Unit,
    onOpenDiscover: () -> Unit,
) {
    val store = IdjApp.instance.musicStore
    val go = LocalNavigate.current
    val haptic = LocalHapticFeedback.current
    val n = tracks.size

    // Center initial Cover Flow so left & right angled sleeves symmetrically frame the hero card
    LaunchedEffect(n) {
        if (focusIndex == 0f && n >= 3) {
            onFocusChange(minOf(2, n / 2).toFloat())
        } else if (n > 0 && focusIndex >= n) {
            onFocusChange((n - 1).toFloat())
        }
    }

    if (n == 0) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = topPad, bottom = bottomPad, start = pad + 8.dp, end = pad + 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(
                Modifier
                    .size(72.dp)
                    .clip(CircleShape)
                    .background(CodaTheme.fill),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Layers, null, tint = CodaTheme.accent, modifier = Modifier.size(32.dp))
            }
            Spacer(Modifier.height(14.dp))
            Text("典藏唱片架空空如也", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = CodaTheme.fg)
            Spacer(Modifier.height(6.dp))
            Text(
                "收藏歌曲或加载音乐插件榜单后，即可左右滑览 3D Cover Flow 唱片架",
                fontSize = 13.5.sp,
                color = CodaTheme.secondary,
                textAlign = TextAlign.Center,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(16.dp))
            Box(
                Modifier
                    .height(42.dp)
                    .clip(CircleShape)
                    .background(CodaTheme.primaryCTA)
                    .clickable(onClick = onOpenDiscover)
                    .padding(horizontal = 22.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("前往推荐发现音乐", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = CodaTheme.onPrimaryCTA)
            }
        }
        return
    }

    val ci = focusIndex.roundToInt().coerceIn(0, n - 1)
    val current = tracks[ci]
    val fav = store.isFavorite(current)
    val stripState = rememberLazyListState()

    LaunchedEffect(ci) {
        runCatching { stripState.animateScrollToItem((ci - 2).coerceAtLeast(0)) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = topPad, bottom = bottomPad),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Header: Cover Flow + Counter + Next Button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = pad)
                .padding(top = if (isWideLayout) 8.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "Cover Flow",
                    fontSize = if (isWideLayout) 24.sp else 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = CodaTheme.fg,
                )
                Text(
                    "左右滑动翻阅 · ${ci + 1} / $n",
                    fontSize = 12.5.sp,
                    color = CodaTheme.secondary,
                )
            }
            Spacer(Modifier.weight(1f))
            Row(
                modifier = Modifier
                    .height(32.dp)
                    .clip(CircleShape)
                    .background(CodaTheme.fill)
                    .clickable {
                        val next = if (ci + 1 < n) ci + 1 else 0
                        onFocusChange(next.toFloat())
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    .padding(horizontal = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(Icons.Rounded.SwapHoriz, null, tint = CodaTheme.fg, modifier = Modifier.size(15.dp))
                Text("下一张", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = CodaTheme.fg)
            }
        }

        // 3D Cover Flow Stage
        CodaCoverFlowStage(
            tracks = tracks,
            focusIndex = focusIndex,
            onFocusChange = onFocusChange,
            onPlay = { onPlay(it, tracks) },
            onOpenDetail = { track ->
                if (track.album.isNotBlank()) {
                    go(MusicRoutes.album(track.album, track.albumId, track.primaryArtistName, track.artistId, track.source.id, track.coverURL))
                } else {
                    onPlay(track, tracks)
                }
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        )

        // Active Track Title & Artist / Album Links
        Column(
            modifier = Modifier.padding(horizontal = pad),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = current.title,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = CodaTheme.fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = current.primaryArtistName,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CodaTheme.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clickable {
                        go(MusicRoutes.artist(current.primaryArtistName, current.artistId, current.source.id, current.coverURL))
                    },
                )
                if (current.album.isNotBlank()) {
                    Text("·", color = CodaTheme.tertiary, fontSize = 14.sp)
                    Text(
                        text = current.album,
                        fontSize = 14.sp,
                        color = CodaTheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .widthIn(max = 180.dp)
                            .clickable {
                                go(MusicRoutes.album(current.album, current.albumId, current.primaryArtistName, current.artistId, current.source.id, current.coverURL))
                            },
                    )
                }
            }
        }

        Spacer(Modifier.height(if (isShortViewport) 10.dp else 14.dp))

        // Action Bar: Circular Favorite + Primary Play Capsule + Circular Album/Artist
        Row(
            modifier = Modifier
                .widthIn(max = if (isWideLayout) 360.dp else 400.dp)
                .fillMaxWidth()
                .padding(horizontal = pad + 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                Modifier
                    .size(50.dp)
                    .clip(CircleShape)
                    .background(CodaTheme.fill)
                    .clickable { store.toggleFavorite(current) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "红心",
                    tint = if (fav) CodaTheme.heart else CodaTheme.fg,
                    modifier = Modifier.size(22.dp),
                )
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .clip(CircleShape)
                    .background(CodaTheme.primaryCTA)
                    .clickable { onPlay(current, tracks) },
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.PlayArrow, null, tint = CodaTheme.onPrimaryCTA, modifier = Modifier.size(22.dp))
                Text("播放", fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, color = CodaTheme.onPrimaryCTA)
            }

            Box(
                Modifier
                    .size(50.dp)
                    .clip(CircleShape)
                    .background(CodaTheme.fill)
                    .clickable {
                        if (current.album.isNotBlank()) {
                            go(MusicRoutes.album(current.album, current.albumId, current.primaryArtistName, current.artistId, current.source.id, current.coverURL))
                        } else {
                            go(MusicRoutes.artist(current.primaryArtistName, current.artistId, current.source.id, current.coverURL))
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (current.album.isBlank()) Icons.Rounded.Person else Icons.Rounded.Album,
                    contentDescription = "详情",
                    tint = CodaTheme.fg,
                    modifier = Modifier.size(21.dp),
                )
            }
        }

        Spacer(Modifier.height(if (isShortViewport) 8.dp else 14.dp))

        // Synced Bottom Cover Thumbnail Strip
        val activeThumb = if (isShortViewport) 46.dp else 56.dp
        val restThumb = if (isShortViewport) 38.dp else 46.dp
        val thumbCorner = if (isShortViewport) 8.dp else 10.dp

        LazyRow(
            state = stripState,
            contentPadding = PaddingValues(horizontal = pad, vertical = if (isShortViewport) 2.dp else 6.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().height(activeThumb + 12.dp),
        ) {
            itemsIndexed(tracks, key = { idx, t -> "thumb-$idx-${t.id}" }) { idx, item ->
                val selected = idx == ci
                val side by animateDpAsState(if (selected) activeThumb else restThumb, tween(180), label = "thumbSide")
                Box(
                    modifier = Modifier
                        .size(side)
                        .alpha(if (selected) 1f else 0.62f)
                        .clip(RoundedCornerShape(thumbCorner))
                        .border(
                            width = if (selected) 2.dp else 0.6.dp,
                            color = if (selected) CodaTheme.accent else CodaTheme.divider,
                            shape = RoundedCornerShape(thumbCorner),
                        )
                        .clickable {
                            onFocusChange(idx.toFloat())
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        },
                ) {
                    YMCoverImage(item.coverURL, Modifier.fillMaxSize(), corner = thumbCorner)
                }
            }
        }
    }
}

// ==================== 4. 音乐库 (LibraryTab: 2x2 Category Hub + Cloud/Local Playlists + NAS + Recents) ====================

@Composable
internal fun LibraryTab(
    pad: Dp,
    topPad: Dp,
    bottomPad: Dp,
    isMediumOrWide: Boolean,
    mainContentWidthDp: Int,
    segment: Int,
    onSegment: (Int) -> Unit,
    playlistQuery: String,
    onPlaylistQueryChange: (String) -> Unit,
    store: MusicStore,
    fallbackTracks: List<MusicTrack>,
    onSyncCloud: () -> Unit,
    onNewPlaylist: () -> Unit,
    onOpenAddNAS: () -> Unit,
    onOpenDiscover: () -> Unit,
    onOpenExplore: () -> Unit,
    onOpenPlaylist: (MusicPlaylist) -> Unit,
    onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val totalPlaylists = store.cloudPlaylists.size + store.playlists.size
    var pendingDeletePlaylist by remember { mutableStateOf<MusicPlaylist?>(null) }
    val cloudLiked = store.cloudPlaylists.firstOrNull { it.playCountText == "红心" || it.name.contains("我喜欢") }

    GlassPullToRefresh(
        isRefreshing = store.syncingCloudPlaylists,
        onRefresh = { if (store.hasAnyLoggedInSource) onSyncCloud() },
        topInset = topPad,
        modifier = Modifier.fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = pad, end = pad, top = topPad + 6.dp, bottom = bottomPad),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // 1) Coda 2×2 Visual Category Hub
            item("cat_hub") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CodaLibraryCategoryTile(
                            title = "我喜欢",
                            subtitle = when {
                                store.favorites.isNotEmpty() -> "${store.favorites.size} 首歌曲"
                                cloudLiked != null -> "云端已同步"
                                else -> "轻点红心收藏"
                            },
                            icon = Icons.Rounded.Favorite,
                            tint = CodaTheme.heart,
                            selected = segment == 0,
                            onClick = { onSegment(0) },
                            modifier = Modifier.weight(1f),
                        )
                        CodaLibraryCategoryTile(
                            title = "我的歌单",
                            subtitle = if (totalPlaylists > 0) "$totalPlaylists 个歌单" else "云端与本机歌单",
                            icon = Icons.Rounded.LibraryMusic,
                            tint = CodaTheme.accent,
                            selected = segment == 1,
                            onClick = { onSegment(1) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CodaLibraryCategoryTile(
                            title = "个人 NAS",
                            subtitle = if (store.nasTracks.isEmpty()) "Navidrome · Emby" else "${store.nasTracks.size} 首直连",
                            icon = Icons.Rounded.Storage,
                            tint = CodaTheme.rgb(0x6D6EFF),
                            selected = segment == 2,
                            onClick = { onSegment(2) },
                            modifier = Modifier.weight(1f),
                        )
                        CodaLibraryCategoryTile(
                            title = "最近播放",
                            subtitle = if (store.recents.isEmpty()) "听歌足迹" else "${store.recents.size} 首记录",
                            icon = Icons.Rounded.History,
                            tint = CodaTheme.rgb(0x00A8E8),
                            selected = segment == 3,
                            onClick = { onSegment(3) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            when (segment) {
                0 -> {
                    // Segment 0: 我喜欢
                    if (cloudLiked != null) {
                        item("cloud_liked_hero") {
                            val inset = 10.dp
                            val coverRadius = 14.dp
                            val outerRadius = CodaConcentric.outer(coverRadius, inset) // 24dp
                            val shape = RoundedCornerShape(outerRadius)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(shape)
                                    .background(CodaTheme.subtleFill)
                                    .border(0.6.dp, CodaTheme.divider, shape)
                                    .clickable { onOpenPlaylist(cloudLiked) }
                                    .padding(inset),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Box(
                                    Modifier
                                        .size(60.dp)
                                        .clip(RoundedCornerShape(coverRadius)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (cloudLiked.displayCoverURL.isNotBlank()) {
                                        YMCoverImage(cloudLiked.displayCoverURL, Modifier.fillMaxSize(), corner = coverRadius)
                                        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f)))
                                    } else {
                                        Box(Modifier.fillMaxSize().background(CodaTheme.heartGradient))
                                    }
                                    Icon(Icons.Rounded.Favorite, null, tint = Color.White, modifier = Modifier.size(24.dp))
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(cloudLiked.name, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = CodaTheme.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            "云端红心",
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White,
                                            modifier = Modifier.clip(CircleShape).background(CodaTheme.heart).padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                    Text(cloudLiked.subtitle, fontSize = 12.5.sp, color = CodaTheme.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Icon(Icons.Rounded.ChevronRight, null, tint = CodaTheme.tertiary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }

                    if (store.favorites.isEmpty()) {
                        item("fav_empty") {
                            CodaLibraryEmptyCard(
                                icon = Icons.Rounded.Favorite,
                                tint = CodaTheme.heart,
                                title = if (cloudLiked == null) "还没有收藏的歌曲" else "本机收藏为空",
                                subtitle = if (cloudLiked == null) {
                                    "在播放页点小红心收藏喜欢的单曲，或登录音乐账号同步你的云端红心歌单"
                                } else {
                                    "已关联云端红心歌单，在播放页点红心可离线保存到本机收藏"
                                },
                                primaryLabel = "前往推荐发现好歌",
                                onPrimary = onOpenDiscover,
                                secondaryLabel = if (store.hasAnyLoggedInSource) "同步云端歌单" else "账号与音源设置",
                                onSecondary = {
                                    if (store.hasAnyLoggedInSource) onSyncCloud() else onOpenSettings()
                                },
                            )
                        }
                        if (fallbackTracks.isNotEmpty()) {
                            item("fav_fallback_hdr") {
                                CodaSectionHeader(
                                    title = if (store.recents.isEmpty()) "热门推荐 · 轻点开听" else "最近听过",
                                    showChevron = true,
                                    onTapTitle = onOpenDiscover,
                                )
                            }
                            item("fav_fallback_list") {
                                CodaResponsiveTrackList(
                                    tracks = fallbackTracks.take(8),
                                    twoCol = mainContentWidthDp >= 640,
                                    onPlay = { t -> onPlayTrack(t, fallbackTracks) },
                                )
                            }
                        }
                    } else {
                        item("fav_list") {
                            CodaResponsiveTrackList(
                                tracks = store.favorites,
                                twoCol = mainContentWidthDp >= 640,
                                onPlay = { t -> onPlayTrack(t, store.favorites) },
                            )
                        }
                    }
                }

                1 -> {
                    // Segment 1: 我的歌单
                    item("pl_actions") {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (store.hasAnyLoggedInSource) {
                                Row(
                                    modifier = Modifier
                                        .height(36.dp)
                                        .clip(CircleShape)
                                        .background(CodaTheme.accent.copy(alpha = 0.13f))
                                        .clickable(enabled = !store.syncingCloudPlaylists, onClick = onSyncCloud)
                                        .padding(horizontal = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (store.syncingCloudPlaylists) {
                                        CircularProgressIndicator(Modifier.size(14.dp), color = CodaTheme.accent, strokeWidth = 1.8.dp)
                                    } else {
                                        Icon(Icons.Rounded.Sync, null, tint = CodaTheme.accent, modifier = Modifier.size(15.dp))
                                    }
                                    Text(
                                        if (store.syncingCloudPlaylists) "同步中…" else "同步云端歌单",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = CodaTheme.accent,
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier
                                    .height(36.dp)
                                    .clip(CircleShape)
                                    .background(CodaTheme.fill)
                                    .clickable(onClick = onNewPlaylist)
                                    .padding(horizontal = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(Icons.Rounded.Add, null, tint = CodaTheme.fg, modifier = Modifier.size(16.dp))
                                Text("新建歌单", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = CodaTheme.fg)
                            }
                        }
                    }

                    item("pl_search") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(40.dp)
                                .clip(CircleShape)
                                .background(CodaTheme.fill)
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(Icons.Rounded.Search, null, tint = CodaTheme.secondary, modifier = Modifier.size(16.dp))
                            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if (playlistQuery.isEmpty()) {
                                    Text("搜索歌单名称或包含歌曲…", fontSize = 14.sp, color = CodaTheme.tertiary, maxLines = 1)
                                }
                                BasicTextField(
                                    value = playlistQuery,
                                    onValueChange = onPlaylistQueryChange,
                                    singleLine = true,
                                    textStyle = TextStyle(color = CodaTheme.fg, fontSize = 14.sp),
                                    cursorBrush = SolidColor(CodaTheme.accent),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            if (playlistQuery.isNotEmpty()) {
                                Icon(
                                    Icons.Rounded.Cancel,
                                    "清空",
                                    tint = CodaTheme.tertiary,
                                    modifier = Modifier.size(16.dp).clickable { onPlaylistQueryChange("") },
                                )
                            }
                        }
                    }

                    val q = playlistQuery.trim()
                    val filteredCloud = if (q.isEmpty()) {
                        store.cloudPlaylists
                    } else {
                        store.cloudPlaylists.filter {
                            it.name.contains(q, ignoreCase = true) || it.subtitle.contains(q, ignoreCase = true)
                        }
                    }
                    val filteredLocal = if (q.isEmpty()) {
                        store.playlists
                    } else {
                        store.playlists.filter { pl ->
                            pl.name.contains(q, ignoreCase = true) ||
                                pl.tracks.any { it.title.contains(q, ignoreCase = true) || it.artist.contains(q, ignoreCase = true) }
                        }
                    }

                    item("cloud_pl_section") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text("账号云端歌单（${filteredCloud.size}）", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = CodaTheme.fg)
                                Spacer(Modifier.weight(1f))
                                if (!store.hasAnyLoggedInSource) {
                                    Text("登录同步 ›", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = CodaTheme.accent, modifier = Modifier.clickable(onClick = onOpenSettings))
                                }
                            }
                            if (filteredCloud.isEmpty()) {
                                Text(
                                    text = when {
                                        q.isNotEmpty() -> "未找到匹配「$q」的云端歌单"
                                        store.hasAnyLoggedInSource -> if (store.syncingCloudPlaylists) "正在直连同步你的云端歌单…" else "点上方「同步云端歌单」拉取已登录账号歌单"
                                        else -> "在音乐插件中登录账号后可自动同步云端歌单"
                                    },
                                    fontSize = 13.sp,
                                    color = CodaTheme.secondary,
                                    modifier = Modifier.padding(vertical = 6.dp),
                                )
                            } else {
                                val cols = if (isMediumOrWide) 2 else 1
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    filteredCloud.chunked(cols).forEach { row ->
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            row.forEach { pl ->
                                                CodaLibraryPlaylistRow(
                                                    pl = pl,
                                                    isLocal = false,
                                                    onClick = { onOpenPlaylist(pl) },
                                                    onDelete = null,
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                            if (row.size < cols) Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }

                    item("local_pl_section") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("本机歌单（${filteredLocal.size}）", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = CodaTheme.fg)
                            if (filteredLocal.isEmpty()) {
                                if (q.isEmpty() && filteredCloud.isEmpty()) {
                                    CodaLibraryEmptyCard(
                                        icon = Icons.Rounded.LibraryMusic,
                                        tint = CodaTheme.accent,
                                        title = "暂无本机歌单",
                                        subtitle = "可以新建专属本机歌单，或在「探索」中点开任意精选歌单/榜单并一键克隆",
                                        primaryLabel = "新建本地歌单",
                                        onPrimary = onNewPlaylist,
                                        secondaryLabel = "去探索找歌单",
                                        onSecondary = onOpenExplore,
                                    )
                                } else {
                                    Text(
                                        if (q.isNotEmpty()) "未找到匹配「$q」的本机歌单" else "点上方「新建歌单」，或在榜单/歌单页一键克隆",
                                        fontSize = 13.sp,
                                        color = CodaTheme.secondary,
                                        modifier = Modifier.padding(vertical = 6.dp),
                                    )
                                }
                            } else {
                                val cols = if (isMediumOrWide) 2 else 1
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    filteredLocal.chunked(cols).forEach { row ->
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            row.forEach { pl ->
                                                CodaLibraryPlaylistRow(
                                                    pl = pl,
                                                    isLocal = true,
                                                    onClick = { onOpenPlaylist(pl) },
                                                    onDelete = { pendingDeletePlaylist = pl },
                                                    modifier = Modifier.weight(1f),
                                                )
                                            }
                                            if (row.size < cols) Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                2 -> {
                    // Segment 2: 个人 NAS
                    if (store.nasTracks.isEmpty()) {
                        item("nas_empty") {
                            CodaLibraryEmptyCard(
                                icon = Icons.Rounded.Storage,
                                tint = CodaTheme.rgb(0x6D6EFF),
                                title = "尚未直连个人 NAS 曲库",
                                subtitle = "纯客户端直连 Navidrome / Emby / 飞牛音乐，无损曲库随身畅听，密码仅保存在本机",
                                primaryLabel = "添加个人 NAS 直连",
                                onPrimary = onOpenAddNAS,
                                secondaryLabel = "管理音乐设置",
                                onSecondary = onOpenSettings,
                            )
                        }
                    } else {
                        item("nas_list") {
                            CodaResponsiveTrackList(
                                tracks = store.nasTracks,
                                twoCol = mainContentWidthDp >= 640,
                                onPlay = { t -> onPlayTrack(t, store.nasTracks) },
                            )
                        }
                    }
                }

                else -> {
                    // Segment 3: 最近播放
                    if (store.recents.isEmpty()) {
                        item("recents_empty") {
                            CodaLibraryEmptyCard(
                                icon = Icons.Rounded.History,
                                tint = CodaTheme.rgb(0x00A8E8),
                                title = "还没有听歌记录",
                                subtitle = "播放任意歌曲后，这里会自动记录你的听歌历史，方便随时回听",
                                primaryLabel = "去推荐听一首",
                                onPrimary = onOpenDiscover,
                                secondaryLabel = null,
                                onSecondary = null,
                            )
                        }
                    } else {
                        item("recents_list") {
                            CodaResponsiveTrackList(
                                tracks = store.recents,
                                twoCol = mainContentWidthDp >= 640,
                                onPlay = { t -> onPlayTrack(t, store.recents) },
                            )
                        }
                    }
                }
            }
        }
    }

    pendingDeletePlaylist?.let { targetPl ->
        AlertDialog(
            onDismissRequest = { pendingDeletePlaylist = null },
            containerColor = CodaTheme.surface,
            title = { Text("删除本机歌单", color = CodaTheme.fg, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "确定要删除「${targetPl.name}」（共 ${targetPl.tracks.size} 首歌曲）吗？删除后无法恢复。",
                    color = CodaTheme.secondary,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    store.deletePlaylist(targetPl.id)
                    pendingDeletePlaylist = null
                }) {
                    Text("删除", color = CodaTheme.heart, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeletePlaylist = null }) {
                    Text("取消", color = CodaTheme.secondary)
                }
            },
        )
    }
}

// ==================== Shared Coda Cards & Components ====================

@Composable
internal fun CodaPlaylistCoverCard(
    pl: MusicPlaylist,
    side: Dp,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(CodaTheme.Radius.shelfCover)
    Column(
        modifier = Modifier
            .width(side)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            Modifier
                .size(side)
                .shadow(
                    elevation = if (CodaTheme.dark) 8.dp else 4.dp,
                    shape = shape,
                    ambientColor = Color.Black.copy(alpha = if (CodaTheme.dark) 0.30f else 0.10f),
                    spotColor = Color.Black.copy(alpha = if (CodaTheme.dark) 0.30f else 0.10f),
                )
                .clip(shape)
                .border(0.5.dp, CodaTheme.divider, shape),
        ) {
            YMCoverImage(pl.displayCoverURL, Modifier.fillMaxSize(), corner = CodaTheme.Radius.shelfCover)
            pl.source?.let { src ->
                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.36f))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(CodaTheme.sourceIcon(src), null, tint = Color.White, modifier = Modifier.size(10.dp))
                    Text(src.label, fontSize = 9.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
                }
            }
            pl.playCountText?.takeIf { it.isNotBlank() }?.let { badge ->
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.45f))
                        .padding(horizontal = 7.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(10.dp))
                    Text(badge, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
                }
            }
        }
        Text(
            text = pl.name,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            color = CodaTheme.fg,
            maxLines = 2,
            lineHeight = 18.sp,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CodaExploreChartSquareCard(
    chart: MusicChart,
    side: Dp,
    onOpen: () -> Unit,
    onPlayFirst: (() -> Unit)?,
) {
    val cover = chart.coverURLs.firstOrNull().orEmpty()
    val palette = CodaTheme.paletteForName(chart.displaySourceLabel)
    // Exact concentricity: 28dp play circle (R=14) + 8dp inset == 22dp cover corner radius
    val cardRadius = CodaConcentric.outerForCircle(28.dp, 8.dp) // 22dp
    val shape = RoundedCornerShape(cardRadius)

    Column(
        modifier = Modifier
            .width(side)
            .clickable(onClick = onOpen),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            Modifier
                .size(side)
                .clip(shape)
                .border(0.5.dp, CodaTheme.divider, shape),
        ) {
            if (cover.isNotBlank()) {
                YMCoverImage(cover, Modifier.fillMaxSize(), corner = cardRadius)
            } else {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.linearGradient(listOf(palette[0], palette[2]))),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(chart.name.take(4), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White, modifier = Modifier.padding(10.dp))
                }
            }

            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
                    .height(22.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.44f))
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(chart.displaySourceLabel, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
            }

            if (onPlayFirst != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .size(28.dp)
                        .shadow(5.dp, CircleShape)
                        .clip(CircleShape)
                        .background(CodaTheme.accent)
                        .clickable(onClick = onPlayFirst),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.PlayArrow, "播放", tint = CodaTheme.onAccent, modifier = Modifier.size(16.dp).offset(x = 1.dp))
                }
            }
        }
        Text(chart.name, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = CodaTheme.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            chart.tracks.firstOrNull()?.let { "${it.title} · ${it.primaryArtistName}" } ?: chart.updatedLabel,
            fontSize = 11.5.sp,
            color = CodaTheme.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CodaExplorePlaylistGridCard(
    pl: MusicPlaylist,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = modifier.clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(shape)
                .border(0.5.dp, CodaTheme.divider, shape),
        ) {
            YMCoverImage(pl.displayCoverURL, Modifier.fillMaxSize(), corner = 18.dp)
            pl.playCountText?.takeIf { it.isNotBlank() }?.let { badge ->
                // 20dp capsule (R=10) + 8dp inset == 18dp outer radius
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .height(20.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.46f))
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, tint = Color.White, modifier = Modifier.size(10.dp))
                    Text(badge, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1)
                }
            }
        }
        Text(
            text = pl.name,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            color = CodaTheme.fg,
            maxLines = 2,
            lineHeight = 18.sp,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun CodaChartCard(
    chart: MusicChart,
    onOpen: () -> Unit,
    onPlayFirst: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val cover = chart.coverURLs.firstOrNull().orEmpty()
    // Double concentricity: outer 26dp -> inset 10dp -> cover 16dp -> inset 4dp -> 24dp play circle (R=12)
    val cardInset = 10.dp
    val playInset = 4.dp
    val coverRadius = CodaConcentric.outerForCircle(24.dp, playInset) // 16dp
    val outerRadius = CodaConcentric.outer(coverRadius, cardInset) // 26dp
    val outerShape = RoundedCornerShape(outerRadius)
    val coverShape = RoundedCornerShape(coverRadius)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(outerShape)
            .background(CodaTheme.subtleFill)
            .border(0.6.dp, CodaTheme.divider, outerShape)
            .clickable(onClick = onOpen)
            .padding(cardInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(96.dp)
                .clip(coverShape)
                .border(0.5.dp, CodaTheme.divider, coverShape),
        ) {
            if (cover.isNotBlank()) {
                YMCoverImage(cover, Modifier.fillMaxSize(), corner = coverRadius)
            } else {
                val p = CodaTheme.paletteForName(chart.displaySourceLabel)
                Box(
                    Modifier.fillMaxSize().background(Brush.linearGradient(listOf(p[0], p[2]))),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(chart.name.take(2), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }
            }
            if (onPlayFirst != null) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(playInset)
                        .size(24.dp)
                        .shadow(4.dp, CircleShape)
                        .clip(CircleShape)
                        .background(CodaTheme.accent)
                        .clickable(onClick = onPlayFirst),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.PlayArrow, "播放", tint = CodaTheme.onAccent, modifier = Modifier.size(15.dp).offset(x = 0.5.dp))
                }
            }
        }

        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    chart.name,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = CodaTheme.fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    chart.displaySourceLabel,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CodaTheme.accent,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(CodaTheme.accent.copy(alpha = 0.11f))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            chart.tracks.take(3).forEachIndexed { idx, t ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${idx + 1}",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (idx == 0) CodaTheme.accent else CodaTheme.tertiary,
                        modifier = Modifier.width(14.dp),
                    )
                    Text(
                        "${t.title} - ${t.artist}",
                        fontSize = 12.5.sp,
                        color = CodaTheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun CodaEmptySourcesView(
    isWideLayout: Boolean,
    activeLxNames: List<String>,
    nasTracks: List<MusicTrack>,
    onOpenPlugins: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenImportMF: () -> Unit,
    onOpenAddNAS: () -> Unit,
    onOpenNasTab: () -> Unit,
    onPlayTrack: (MusicTrack, List<MusicTrack>) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Exact bottom concentricity: 40dp capsule CTA (R=20) + 12dp inset == 32dp outer radius
    val outerRadius = CodaConcentric.outerForCircle(40.dp, 12.dp) // 32dp
    val heroShape = RoundedCornerShape(outerRadius)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(heroShape)
                .background(CodaTheme.subtleFill)
                .border(0.6.dp, CodaTheme.divider, heroShape)
                .padding(start = 14.dp, end = 14.dp, top = 26.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(CodaTheme.accentGradient()),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (activeLxNames.isEmpty()) Icons.Rounded.LibraryMusic else Icons.Rounded.GraphicEq,
                    contentDescription = null,
                    tint = CodaTheme.onAccent,
                    modifier = Modifier.size(30.dp),
                )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    if (activeLxNames.isEmpty()) "暂未安装音乐插件" else "已导入洛雪音源，还需曲库插件",
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    color = CodaTheme.fg,
                    textAlign = TextAlign.Center,
                )
                Text(
                    if (activeLxNames.isEmpty()) {
                        "App 保持纯净，不内置第三方在线音乐平台。可导入外部音乐插件（.idjplugin）、MusicFree 插件，或连接个人 NAS 与洛雪音源。"
                    } else {
                        "已启用「${activeLxNames.joinToString("、")}」。洛雪 .js 仅负责音频直链解析，导入任意曲库插件即可搜歌看榜并自动联动。"
                    },
                    fontSize = 13.5.sp,
                    color = CodaTheme.secondary,
                    textAlign = TextAlign.Center,
                    lineHeight = 20.sp,
                )
            }

            Column(
                modifier = Modifier.widthIn(max = if (isWideLayout) 320.dp else 460.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(CircleShape)
                        .background(CodaTheme.primaryCTA)
                        .clickable(onClick = onOpenPlugins),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("前往插件管理安装音乐插件", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = CodaTheme.onPrimaryCTA)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(CircleShape)
                            .background(CodaTheme.fill)
                            .clickable(onClick = onOpenImportMF),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("导入 MusicFree", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = CodaTheme.fg)
                    }
                    Box(
                        Modifier
                            .weight(1f)
                            .height(40.dp)
                            .clip(CircleShape)
                            .background(CodaTheme.fill)
                            .clickable(onClick = onOpenAddNAS),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("连接个人 NAS", fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = CodaTheme.fg)
                    }
                }
            }
        }

        // 2×2 Supported Music Ecosystem Guide
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CodaSectionHeader("支持的音乐生态", subtitle = "自由组合曲库与无损音源")
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CodaGuideTile(
                        icon = Icons.Rounded.Extension,
                        tint = CodaTheme.accent,
                        title = "音乐目录插件",
                        detail = "支持榜单、日推、歌单与账号同步",
                        onClick = onOpenPlugins,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    CodaGuideTile(
                        icon = Icons.Rounded.GraphicEq,
                        tint = CodaTheme.rgb(0x00A8E8),
                        title = "洛雪无损音源",
                        detail = "导入 .js 脚本解锁 FLAC / Hi-Res",
                        onClick = onOpenSettings,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    CodaGuideTile(
                        icon = Icons.Rounded.LibraryMusic,
                        tint = CodaTheme.heart,
                        title = "MusicFree 插件",
                        detail = "兼容主流社区单文件插件链接",
                        onClick = onOpenImportMF,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                    CodaGuideTile(
                        icon = Icons.Rounded.Storage,
                        tint = CodaTheme.rgb(0x6D6EFF),
                        title = "个人 NAS 曲库",
                        detail = "直连 Navidrome / Emby / 飞牛音乐",
                        onClick = onOpenAddNAS,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                    )
                }
            }
        }

        if (nasTracks.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CodaSectionHeader("个人 NAS 曲库（${nasTracks.size}）", showChevron = true, onTapTitle = onOpenNasTab)
                nasTracks.take(6).forEachIndexed { idx, t ->
                    CodaTrackRow(rank = idx + 1, track = t, onClick = { onPlayTrack(t, nasTracks) })
                }
            }
        }
    }
}

@Composable
private fun CodaGuideTile(
    icon: ImageVector,
    tint: Color,
    title: String,
    detail: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val inset = 12.dp
    val iconRadius = 12.dp
    val outerRadius = CodaConcentric.outer(iconRadius, inset) // 24dp
    val shape = RoundedCornerShape(outerRadius)

    Column(
        modifier = modifier
            .clip(shape)
            .background(CodaTheme.subtleFill)
            .border(0.6.dp, CodaTheme.divider, shape)
            .clickable(onClick = onClick)
            .padding(inset),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(iconRadius))
                .background(tint.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(19.dp))
        }
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = CodaTheme.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(detail, fontSize = 11.5.sp, color = CodaTheme.secondary, maxLines = 2, lineHeight = 16.sp, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CodaLibraryCategoryTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tileInset = 10.dp
    val iconRadius = 12.dp
    val outerRadius = CodaConcentric.outer(iconRadius, tileInset) // 22dp
    val shape = RoundedCornerShape(outerRadius)

    Row(
        modifier = modifier
            .then(
                if (selected) {
                    Modifier.shadow(6.dp, shape, ambientColor = Color.Black.copy(alpha = if (CodaTheme.dark) 0.24f else 0.08f))
                } else Modifier,
            )
            .clip(shape)
            .background(if (selected) CodaTheme.surface else CodaTheme.subtleFill)
            .border(if (selected) 1.2.dp else 0.6.dp, if (selected) tint.copy(alpha = 0.58f) else CodaTheme.divider, shape)
            .clickable(onClick = onClick)
            .padding(tileInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(11.dp),
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(iconRadius))
                .background(tint.copy(alpha = if (selected) 0.22f else 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = CodaTheme.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, fontSize = 11.5.sp, color = CodaTheme.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun CodaLibraryEmptyCard(
    icon: ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String?,
    onSecondary: (() -> Unit)?,
) {
    // Exact bottom concentricity: 40dp capsule CTA (R=20) + 12dp inset == 32dp outer radius
    val outerRadius = CodaConcentric.outerForCircle(40.dp, 12.dp) // 32dp
    val shape = RoundedCornerShape(outerRadius)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CodaTheme.subtleFill)
            .border(0.6.dp, CodaTheme.divider, shape)
            .padding(start = 14.dp, end = 14.dp, top = 24.dp, bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(58.dp)
                .clip(CircleShape)
                .background(tint.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = tint, modifier = Modifier.size(26.dp))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, fontSize = 16.5.sp, fontWeight = FontWeight.Bold, color = CodaTheme.fg)
            Text(subtitle, fontSize = 13.sp, color = CodaTheme.secondary, textAlign = TextAlign.Center, lineHeight = 19.sp)
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(CircleShape)
                    .background(CodaTheme.primaryCTA)
                    .clickable(onClick = onPrimary),
                contentAlignment = Alignment.Center,
            ) {
                Text(primaryLabel, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = CodaTheme.onPrimaryCTA)
            }
            if (secondaryLabel != null && onSecondary != null) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(CircleShape)
                        .background(CodaTheme.fill)
                        .clickable(onClick = onSecondary),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(secondaryLabel, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = CodaTheme.fg)
                }
            }
        }
    }
}

@Composable
private fun CodaLibraryPlaylistRow(
    pl: MusicPlaylist,
    isLocal: Boolean,
    onClick: () -> Unit,
    onDelete: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val rowInset = 10.dp
    val coverRadius = 12.dp
    val outerRadius = CodaConcentric.outer(coverRadius, rowInset) // 22dp
    val shape = RoundedCornerShape(outerRadius)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CodaTheme.subtleFill)
            .border(0.6.dp, CodaTheme.divider, shape)
            .clickable(onClick = onClick)
            .padding(rowInset),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(coverRadius)),
            contentAlignment = Alignment.Center,
        ) {
            YMCoverImage(pl.displayCoverURL, Modifier.fillMaxSize(), corner = coverRadius)
            if (pl.playCountText == "红心") {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.28f)))
                Icon(Icons.Rounded.Favorite, null, tint = Color.White, modifier = Modifier.size(20.dp))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(pl.name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = CodaTheme.fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (isLocal) "${pl.tracks.size} 首 · 本机存储" else pl.subtitle,
                fontSize = 12.5.sp,
                color = CodaTheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!isLocal) {
            pl.source?.let { src ->
                Text(
                    src.label,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CodaTheme.accent,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(CodaTheme.accent.copy(alpha = 0.11f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = CodaTheme.tertiary, modifier = Modifier.size(18.dp))
        } else if (onDelete != null) {
            IconButton(onClick = onDelete, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.DeleteOutline, "删除歌单", tint = CodaTheme.tertiary, modifier = Modifier.size(19.dp))
            }
        }
    }
}

@Composable
internal fun CodaResponsiveTrackList(
    tracks: List<MusicTrack>,
    twoCol: Boolean,
    showRank: Boolean = false,
    dense: Boolean = false,
    onPlay: (MusicTrack) -> Unit,
    onRemoveTrack: ((MusicTrack) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (twoCol) {
        Column(modifier = modifier.fillMaxWidth()) {
            tracks.chunked(2).forEachIndexed { rowIdx, pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                    pair.forEachIndexed { colIdx, t ->
                        val rank = if (showRank) rowIdx * 2 + colIdx + 1 else null
                        CodaTrackRow(
                            track = t,
                            rank = rank,
                            dense = dense || true,
                            onClick = { onPlay(t) },
                            onRemoveFromPlaylist = onRemoveTrack?.let { fn -> { fn(t) } },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    } else {
        Column(modifier = modifier.fillMaxWidth()) {
            tracks.forEachIndexed { idx, t ->
                CodaTrackRow(
                    track = t,
                    rank = if (showRank) idx + 1 else null,
                    dense = dense,
                    onClick = { onPlay(t) },
                    onRemoveFromPlaylist = onRemoveTrack?.let { fn -> { fn(t) } },
                )
            }
        }
    }
}

// ==================== Coda Track Row (with Backwards-Compatible TrackRowItem Alias) ====================

@Composable
internal fun TrackRowItem(rank: Int, track: MusicTrack, onClick: () -> Unit) {
    CodaTrackRow(track = track, rank = rank, onClick = onClick)
}

@Composable
internal fun CodaTrackRow(
    track: MusicTrack,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    rank: Int? = null,
    dense: Boolean = false,
    showDivider: Boolean = true,
    onRemoveFromPlaylist: (() -> Unit)? = null,
) {
    val player = IdjApp.instance.musicPlayer
    val store = IdjApp.instance.musicStore
    val go = LocalNavigate.current
    val isCurrent = player.currentTrack?.id == track.id
    val fav = store.isFavorite(track)
    var menuOpen by remember { mutableStateOf(false) }
    var showAddToPlaylist by remember { mutableStateOf(false) }

    val artSide = if (dense) 44.dp else 48.dp
    val artRadius = if (dense) 7.dp else 9.dp
    val showPreview = (track.source == MusicSourceKind.ITUNES) ||
        (track.entitlement == MusicEntitlement.PREVIEW && !store.isTrackLoggedIn(track)) ||
        (isCurrent && player.activeEntitlement == MusicEntitlement.PREVIEW)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(vertical = if (dense) 5.dp else 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (rank != null) {
                Text(
                    text = "$rank",
                    fontSize = 13.5.sp,
                    fontWeight = if (rank <= 3) FontWeight.Bold else FontWeight.Medium,
                    color = if (rank <= 3) CodaTheme.accent else CodaTheme.tertiary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(24.dp),
                )
            }

            Box(
                Modifier
                    .size(artSide)
                    .clip(RoundedCornerShape(artRadius))
                    .border(0.5.dp, CodaTheme.divider, RoundedCornerShape(artRadius)),
            ) {
                YMCoverImage(track.coverURL, Modifier.fillMaxSize(), corner = artRadius)
            }

            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = track.title,
                        fontSize = if (dense) 14.5.sp else 15.5.sp,
                        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (isCurrent) CodaTheme.accent else CodaTheme.fg,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (showPreview) {
                        Text(
                            "试听",
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = CodaTheme.secondary,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(CodaTheme.fill)
                                .padding(horizontal = 5.dp, vertical = 1.5.dp),
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(
                        imageVector = CodaTheme.sourceIcon(track.source),
                        contentDescription = null,
                        tint = CodaTheme.tertiary,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = if (track.album.isBlank()) track.artist else "${track.artist} - ${track.album}",
                        fontSize = 12.5.sp,
                        color = CodaTheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (isCurrent) {
                CodaPlayingEqualizer(active = player.isPlaying, color = CodaTheme.accent, height = 13.dp)
            } else {
                Text(
                    text = track.formattedDuration,
                    fontSize = 12.sp,
                    color = CodaTheme.tertiary,
                )
            }

            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(28.dp)) {
                    Icon(Icons.Rounded.MoreHoriz, "更多操作", tint = CodaTheme.tertiary, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("查看歌手：${track.primaryArtistName}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { Icon(Icons.Rounded.Person, null, Modifier.size(18.dp)) },
                        onClick = {
                            menuOpen = false
                            go(MusicRoutes.artist(track.primaryArtistName, track.artistId, track.source.id, track.coverURL))
                        },
                    )
                    if (track.album.isNotBlank()) {
                        DropdownMenuItem(
                            text = { Text("查看专辑：${track.album}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(Icons.Rounded.Album, null, Modifier.size(18.dp)) },
                            onClick = {
                                menuOpen = false
                                go(MusicRoutes.album(track.album, track.albumId, track.primaryArtistName, track.artistId, track.source.id, track.coverURL))
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(if (fav) "取消喜欢" else "喜欢这首歌") },
                        leadingIcon = { Icon(if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder, null, Modifier.size(18.dp)) },
                        onClick = {
                            menuOpen = false
                            store.toggleFavorite(track)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("收藏到本机歌单") },
                        leadingIcon = { Icon(Icons.Rounded.LibraryMusic, null, Modifier.size(18.dp)) },
                        onClick = {
                            menuOpen = false
                            showAddToPlaylist = true
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("打开全屏播放") },
                        leadingIcon = { Icon(Icons.Rounded.PlayCircleOutline, null, Modifier.size(18.dp)) },
                        onClick = {
                            menuOpen = false
                            onClick()
                            player.showFullPlayer = true
                        },
                    )
                    if (onRemoveFromPlaylist != null) {
                        DropdownMenuItem(
                            text = { Text("从歌单中移除", color = CodaTheme.heart) },
                            leadingIcon = { Icon(Icons.Rounded.DeleteOutline, null, tint = CodaTheme.heart, modifier = Modifier.size(18.dp)) },
                            onClick = {
                                menuOpen = false
                                onRemoveFromPlaylist()
                            },
                        )
                    }
                }
            }
        }

        if (showAddToPlaylist) {
            CodaAddToPlaylistDialog(track = track, onDismiss = { showAddToPlaylist = false })
        }

        if (showDivider) {
            val startIndent = artSide + 12.dp + if (rank != null) 36.dp else 0.dp
            HorizontalDivider(
                modifier = Modifier.padding(start = startIndent),
                thickness = 0.5.dp,
                color = CodaTheme.divider,
            )
        }
    }
}

// ==================== Coda Add-To-Local-Playlist Dialog ====================

@Composable
internal fun CodaAddToPlaylistDialog(
    track: MusicTrack,
    onDismiss: () -> Unit,
) {
    val store = IdjApp.instance.musicStore
    val playlists = store.playlists
    var draftName by remember { mutableStateOf("") }

    fun addToPlaylist(pl: MusicPlaylist) {
        val alreadyIn = pl.tracks.any { it.id == track.id }
        if (!alreadyIn) store.addTrack(track, pl.id)
        GlassToast.show(if (alreadyIn) "歌曲已在「${pl.name}」中" else "已收藏到本机歌单「${pl.name}」")
        onDismiss()
    }

    fun createAndAdd() {
        val clean = draftName.trim()
        if (clean.isEmpty()) {
            GlassToast.show("请输入新歌单名称")
            return
        }
        val existing = store.playlists.firstOrNull { it.name == clean }
        if (existing != null) {
            addToPlaylist(existing)
            return
        }
        val created = store.createPlaylist(clean, listOf(track))
        GlassToast.show("已创建「${created.name}」并加入歌曲")
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CodaTheme.surface,
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text("收藏到本机歌单", color = CodaTheme.fg, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Text(
                    text = track.title + if (track.artist.isNotBlank()) " · ${track.artist}" else "",
                    color = CodaTheme.secondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = draftName,
                        onValueChange = { draftName = it },
                        placeholder = { Text("新建歌单名称并直接加入…", fontSize = 13.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { createAndAdd() }) {
                        Text("新建并加入", color = CodaTheme.accent, fontWeight = FontWeight.Bold)
                    }
                }
                HorizontalDivider(thickness = 0.6.dp, color = CodaTheme.divider)
                if (playlists.isEmpty()) {
                    Text(
                        text = "暂无本机歌单，在上方输入名称即可新建并加入",
                        fontSize = 12.5.sp,
                        color = CodaTheme.secondary,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 280.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(playlists, key = { it.id }) { pl ->
                            val alreadyIn = pl.tracks.any { it.id == track.id }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { addToPlaylist(pl) }
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(CodaTheme.fill),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.LibraryMusic, null, tint = CodaTheme.accent, modifier = Modifier.size(18.dp))
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = pl.name,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = CodaTheme.fg,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text("${pl.tracks.size} 首歌曲", fontSize = 11.5.sp, color = CodaTheme.secondary)
                                }
                                Icon(
                                    imageVector = if (alreadyIn) Icons.Rounded.CheckCircle else Icons.Rounded.Add,
                                    contentDescription = null,
                                    tint = if (alreadyIn) CodaTheme.accent else CodaTheme.tertiary,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("关闭", color = CodaTheme.secondary) }
        },
    )
}
