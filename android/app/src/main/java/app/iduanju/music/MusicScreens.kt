package app.iduanju.music

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.iduanju.IdjApp
import app.iduanju.ui.LocalNavigate
import app.iduanju.ui.components.GlassRenderSafety
import app.iduanju.ui.components.LocalLayoutMetrics
import app.iduanju.ui.components.glassBackdropSource
import app.iduanju.ui.components.rememberGlassBackdrop
import app.iduanju.ui.components.ymControlSurface
import app.iduanju.ui.components.ymDockSurface
import app.iduanju.ui.home.rootBottomInset
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale

internal data class MusicCatalogSource(val id: String, val name: String, val version: String)

/** 内置直连榜单/歌单的平台（与 `MusicProviderHub.fetchCharts` 里的 `builtin:<tag>` 对应）。 */
private val BUILTIN_MUSIC_SOURCES = listOf(
    Triple("builtin:kugou", "酷狗音乐", "kugou"),
    Triple("builtin:netease", "网易云音乐", "netease"),
    Triple("builtin:qq", "QQ 音乐", "qq"),
)

/**
 * 只为「已装插件里没有任何一个属于该平台」的内置源建目录项 —— 避免和用户的 QQ音乐 / 网易云插件
 * 出现两个同名筛选胶囊；已被插件覆盖的平台，内置榜单会归到那个插件的名下（见 fetchCharts）。
 */
internal fun builtinCatalogSources(installed: List<MusicCatalogSource>): List<MusicCatalogSource> =
    BUILTIN_MUSIC_SOURCES.filter { (_, _, tag) ->
        installed.none { MusicProviderHub.musicPlatformTagOf(it.name) == tag }
    }.map { MusicCatalogSource(it.first, it.second, "builtin") }

internal enum class MusicSubTab(val label: String, val icon: ImageVector) {
    DISCOVER("推荐", Icons.Rounded.Home),
    CHARTS("探索", Icons.Rounded.Explore),
    ARCHIVE("典藏", Icons.Rounded.Layers),
    LIBRARY("音乐库", Icons.Rounded.LibraryMusic),
}

/**
 * Coda × iDuanJu fused Music root tab (`推荐 · 探索 · 典藏 · 音乐库`), featuring:
 * - Wide tablet single sleek unified top bar (eliminating double sidebars next to NavigationRail)
 * - Compact phone & foldable floating Liquid Glass header + full-bleed scroll underneath
 * - 100% direct no-proxy upstream connections, untouched playback/plugin architecture.
 */
@Composable
fun MusicHomePage(
    isRootTab: Boolean = true,
    onBack: () -> Unit = {},
) {
    val store = IdjApp.instance.musicStore
    val player = IdjApp.instance.musicPlayer
    val lxStore = IdjApp.instance.lxMusicStore
    val go = LocalNavigate.current
    val metrics = LocalLayoutMetrics.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val bottomInset = if (isRootTab) rootBottomInset() else 24.dp

    val isWideLayout = metrics.useRail && metrics.widthDp >= 760
    val mainContentWidthDp = (metrics.widthDp - if (metrics.useRail) metrics.railWidth.value.toInt() else 0).coerceAtLeast(320)
    val isMediumOrWide = mainContentWidthDp >= 580
    val isShortViewport = !isWideLayout && metrics.heightDp < 740
    val pad: Dp = if (metrics.useRail) 24.dp else 18.dp

    var subTab by remember { mutableStateOf(MusicSubTab.DISCOVER) }
    var chartPluginId by remember { mutableStateOf<String?>(null) }
    var charts by remember { mutableStateOf<List<MusicChart>>(emptyList()) }
    var dailyTracks by remember { mutableStateOf<List<MusicTrack>>(emptyList()) }
    var dailyIsPersonalized by remember { mutableStateOf(false) }
    var recommendedPlaylists by remember { mutableStateOf<List<MusicPlaylist>>(emptyList()) }
    var recPlaylistsPersonalized by remember { mutableStateOf(false) }
    var fmTracks by remember { mutableStateOf<List<MusicTrack>>(emptyList()) }
    var fmIsPersonalized by remember { mutableStateOf(false) }
    var fmSourceLabel by remember { mutableStateOf("私人漫游") }
    var loadingFM by remember { mutableStateOf(false) }
    var activeMoodId by remember { mutableStateOf<String?>(null) }
    var loadingCharts by remember { mutableStateOf(false) }
    var searchText by remember { mutableStateOf("") }
    var searchActiveQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<MusicTrack>>(emptyList()) }
    var searchPlaylists by remember { mutableStateOf<List<MusicPlaylist>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchPage by remember { mutableIntStateOf(1) }
    var searchHasMore by remember { mutableStateOf(false) }
    var loadingMoreSearch by remember { mutableStateOf(false) }
    var hasCompletedSearch by remember { mutableStateOf(false) }
    var searchQueriedSources by remember { mutableIntStateOf(0) }
    var searchSourceFilter by remember { mutableStateOf<String?>(null) }
    var searchGen by remember { mutableIntStateOf(0) }
    var showYueqian by remember { mutableStateOf(false) }
    var yueqianHook by remember { mutableStateOf("谁都只得那双手 靠拥抱亦难任你拥有") }
    var archiveFocus by remember { mutableFloatStateOf(0f) }
    var librarySegment by remember { mutableIntStateOf(0) }
    var playlistQuery by remember { mutableStateOf("") }
    var showNewPlaylist by remember { mutableStateOf(false) }
    var newPlaylistName by remember { mutableStateOf("") }
    var showAddNAS by remember { mutableStateOf(false) }
    var showImportMF by remember { mutableStateOf(false) }
    var toast by remember { mutableStateOf<String?>(null) }
    var compactHeaderHeightPx by remember { mutableIntStateOf(0) }

    fun showToast(msg: String) {
        toast = msg
        scope.launch {
            delay(2200)
            if (toast == msg) toast = null
        }
    }

    val installedMusicPlugins = IdjApp.instance.plugins.plugins
        .filter { it.enabled && it.type == "music" }
        .map { MusicCatalogSource(it.id, it.name, it.version) } +
        IdjApp.instance.musicFreeStore.enabledPlugins()
            .map { MusicCatalogSource(it.pluginID, it.name, it.version) }
    // 内置直连榜单（酷狗 / 网易云 / QQ）补在已装插件后面：插件没打开的频道仍是「暂未安装音乐插件」。
    val catalogSources = if (installedMusicPlugins.isEmpty()) emptyList() else installedMusicPlugins + builtinCatalogSources(installedMusicPlugins)
    val enabledSourcesKey = catalogSources.joinToString(",") { "${it.id}:${it.version}" }

    suspend fun reloadCharts(force: Boolean) {
        if (catalogSources.isEmpty()) {
            charts = emptyList()
            dailyTracks = emptyList()
            dailyIsPersonalized = false
            recommendedPlaylists = emptyList()
            recPlaylistsPersonalized = false
            fmTracks = emptyList()
            fmIsPersonalized = false
            return
        }
        loadingCharts = true
        val allowSet = catalogSources.mapTo(HashSet()) { it.id }
        val res = MusicProviderHub.fetchCharts(listOf(MusicSourceKind.PLUGIN), emptyMap(), force)
        charts = res.filter { it.pluginId in allowSet }
        val dailyRes = MusicProviderHub.fetchDailyRecommendations(listOf(MusicSourceKind.PLUGIN), emptyMap(), force)
        dailyTracks = dailyRes.tracks.filter { it.pluginId in allowSet }
        dailyIsPersonalized = dailyRes.isPersonalized && dailyTracks.isNotEmpty()
        val recRes = MusicProviderHub.fetchRecommendedPlaylists(listOf(MusicSourceKind.PLUGIN), emptyMap(), force)
        recommendedPlaylists = recRes.playlists.filter { it.pluginId in allowSet }
        recPlaylistsPersonalized = recRes.isPersonalized && recommendedPlaylists.isNotEmpty()
        val fmRes = MusicProviderHub.fetchPersonalFM(listOf(MusicSourceKind.PLUGIN), emptyMap())
        fmTracks = fmRes.tracks.filter { it.pluginId in allowSet }
        fmIsPersonalized = fmRes.isPersonalized && fmTracks.isNotEmpty()
        fmSourceLabel = fmRes.sourceLabel
        loadingCharts = false
        if (store.hasAnyLoggedInSource && (force || store.cloudPlaylists.isEmpty())) {
            scope.launch { store.syncCloudPlaylists() }
        }
        val firstTrack = dailyTracks.firstOrNull() ?: charts.firstOrNull()?.tracks?.firstOrNull()
        if (firstTrack != null) {
            val lrc = MusicProviderHub.fetchLyrics(firstTrack, store.settings.lrclibEnabled, emptyMap())
            MusicLyricsParser.pickYueqianHook(lrc)?.let { yueqianHook = it }
        }
    }

    fun clearSearch(clearInput: Boolean = true) {
        searchGen++
        if (clearInput) searchText = ""
        searchActiveQuery = ""
        searchResults = emptyList()
        searchPlaylists = emptyList()
        searching = false
        searchPage = 1
        searchHasMore = false
        loadingMoreSearch = false
        hasCompletedSearch = false
        searchQueriedSources = 0
        searchSourceFilter = null
    }

    fun runSearch() {
        val q = searchText.trim()
        if (q.isEmpty()) {
            clearSearch(clearInput = false)
            return
        }
        if (subTab == MusicSubTab.ARCHIVE || subTab == MusicSubTab.LIBRARY) {
            subTab = MusicSubTab.DISCOVER
        }
        val gen = ++searchGen
        searchActiveQuery = q
        searchPage = 1
        searchHasMore = false
        loadingMoreSearch = false
        hasCompletedSearch = false
        searchQueriedSources = 0
        searchSourceFilter = null
        searchResults = emptyList()
        searchPlaylists = emptyList()
        scope.launch {
            searching = true
            val tracksTask = async {
                MusicProviderHub.searchPage(
                    query = q,
                    page = 1,
                    limitPerSource = 50,
                    enabledSources = store.enabledOnlineSources,
                    nasTracks = store.nasTracks,
                    cookies = store.cookieMap(),
                )
            }
            val playlistsTask = async {
                MusicProviderHub.searchPlaylists(q, 24)
            }
            val pageRes = tracksTask.await()
            val plRes = playlistsTask.await()
            if (gen != searchGen) return@launch
            searchResults = pageRes.tracks
            searchHasMore = pageRes.hasMore
            searchQueriedSources = pageRes.queriedSources
            searchPlaylists = plRes
            hasCompletedSearch = true
            searching = false
        }
    }

    fun loadMoreSearch() {
        val q = searchActiveQuery.trim()
        if (q.isEmpty() || searching || loadingMoreSearch || !searchHasMore) return
        val gen = searchGen
        val nextPage = searchPage + 1
        loadingMoreSearch = true
        scope.launch {
            val pageRes = MusicProviderHub.searchPage(
                query = q,
                page = nextPage,
                limitPerSource = 50,
                enabledSources = store.enabledOnlineSources,
                nasTracks = store.nasTracks,
                cookies = store.cookieMap(),
            )
            if (gen != searchGen) return@launch
            val existingIds = searchResults.mapTo(HashSet()) { it.id }
            val added = pageRes.tracks.filter { existingIds.add(it.id) }
            if (added.isNotEmpty()) {
                searchResults = searchResults + added
                searchPage = nextPage
                searchHasMore = pageRes.hasMore
            } else {
                searchHasMore = false
            }
            loadingMoreSearch = false
        }
    }

    LaunchedEffect(Unit) {
        val ids = catalogSources.map { it.id }
        if (chartPluginId != null && chartPluginId !in ids) {
            chartPluginId = ids.singleOrNull()
        } else if (chartPluginId == null && ids.size == 1) {
            chartPluginId = ids.first()
        }
        if (charts.isEmpty() || recommendedPlaylists.isEmpty()) reloadCharts(false)
        if (store.hasAnyLoggedInSource && store.cloudPlaylists.isEmpty()) {
            store.syncCloudPlaylists()
        }
    }

    LaunchedEffect(enabledSourcesKey) {
        val ids = catalogSources.map { it.id }
        if (chartPluginId != null && chartPluginId !in ids) {
            chartPluginId = ids.singleOrNull()
        } else if (chartPluginId == null && ids.size == 1) {
            chartPluginId = ids.first()
        }
        val allowSet = ids.toSet()
        charts = charts.filter { it.pluginId in allowSet }
        recommendedPlaylists = recommendedPlaylists.filter { it.pluginId in allowSet }
        dailyTracks = dailyTracks.filter { it.pluginId in allowSet }
        fmTracks = fmTracks.filter { it.pluginId in allowSet }
        reloadCharts(true)
    }

    LaunchedEffect(store.loginFingerprint) {
        if (installedMusicPlugins.isNotEmpty()) {
            reloadCharts(true)
        }
    }

    val visibleCharts = remember(charts, enabledSourcesKey) {
        val allow = catalogSources.mapTo(HashSet()) { it.id }
        charts.filter { it.pluginId in allow }
    }
    val visibleRecPlaylists = remember(recommendedPlaylists, enabledSourcesKey) {
        val allow = catalogSources.mapTo(HashSet()) { it.id }
        recommendedPlaylists.filter { it.pluginId in allow }
    }
    val allChartTracks = remember(visibleCharts) { visibleCharts.flatMap { it.tracks }.distinctBy { it.id } }
    val heroTracks = remember(dailyTracks, allChartTracks, store.recents, enabledSourcesKey) {
        (dailyTracks + allChartTracks + store.recents)
            .distinctBy { it.id }
            .filter { it.coverURL.isNotBlank() }
            .take(5)
    }
    val archiveTracks = remember(store.favorites, dailyTracks, allChartTracks, store.recents, store.nasTracks) {
        val combined = (store.favorites + dailyTracks + allChartTracks + store.recents + store.nasTracks)
            .distinctBy { if (it.album.isNotBlank()) it.album else it.id }
        val withCovers = combined.filter { it.coverURL.isNotBlank() }
        val withoutCovers = combined.filter { it.coverURL.isBlank() }
        (withCovers + withoutCovers).take(20)
    }
    val searchPlaceholder = remember(enabledSourcesKey, store.nasConfigs.size) {
        val names = installedMusicPlugins.map { it.name }.toMutableList()
        if (store.nasConfigs.isNotEmpty()) names += "个人 NAS"
        when {
            names.isEmpty() -> "搜索歌曲、歌手或专辑"
            names.size == 1 -> "搜索 ${names[0]} 歌曲、歌手、专辑"
            else -> "聚合搜索（${names.take(3).joinToString(" / ")}）"
        }
    }
    val yueqianTrack = store.favorites.firstOrNull { it.coverURL.isNotBlank() }
        ?: store.recents.firstOrNull { it.coverURL.isNotBlank() }
        ?: dailyTracks.firstOrNull { it.coverURL.isNotBlank() }
        ?: allChartTracks.firstOrNull { it.coverURL.isNotBlank() }
        ?: player.currentTrack
        ?: store.favorites.firstOrNull()
        ?: store.recents.firstOrNull()
    val ambientCover = player.currentTrack?.coverURL?.takeIf { it.isNotBlank() }
        ?: visibleCharts.firstOrNull()?.coverURLs?.firstOrNull().orEmpty()

    fun triggerPersonalFM() {
        scope.launch {
            if (fmTracks.isNotEmpty()) {
                val list = fmTracks
                player.playMode = MusicPlayMode.LOOP_ALL
                player.play(list.first(), list, openFull = false)
                showToast("$fmSourceLabel 已开启（共 ${list.size} 首）")
                val fresh = MusicProviderHub.fetchPersonalFM(listOf(MusicSourceKind.PLUGIN), emptyMap())
                if (fresh.tracks.isNotEmpty()) {
                    fmTracks = fresh.tracks
                    fmIsPersonalized = fresh.isPersonalized
                    fmSourceLabel = fresh.sourceLabel
                }
            } else {
                loadingFM = true
                val res = MusicProviderHub.fetchPersonalFM(listOf(MusicSourceKind.PLUGIN), emptyMap())
                loadingFM = false
                val pool = res.tracks.ifEmpty { allChartTracks.shuffled() }
                if (pool.isNotEmpty()) {
                    fmTracks = pool
                    fmIsPersonalized = res.isPersonalized
                    fmSourceLabel = res.sourceLabel
                    player.play(pool.first(), pool, openFull = false)
                    showToast("${res.sourceLabel} 已开启（共 ${pool.size} 首）")
                }
            }
        }
    }

    fun triggerMoodScene(mood: CodaMoodTileSpec) {
        activeMoodId = mood.id
        if (mood.keyword.isBlank()) {
            triggerPersonalFM()
            return
        }
        scope.launch {
            showToast("正在调频「${mood.title}」场景电台…")
            val hits = MusicProviderHub.searchAll(
                mood.keyword,
                store.enabledOnlineSources,
                store.nasTracks,
                store.cookieMap(),
            )
            val pool = hits.ifEmpty { (dailyTracks + allChartTracks).shuffled() }
            if (pool.isNotEmpty()) {
                player.play(pool.first(), pool, openFull = false)
                showToast("已切换到「${mood.title}」模式（${pool.size} 首）")
            }
        }
    }

    val scrollBottomClearance = if (isWideLayout) {
        if (player.shouldShowGlobalMiniBar) 104.dp else 32.dp
    } else {
        bottomInset + if (player.hasActiveSession) 74.dp else 16.dp
    }
    val compactTopPad = if (compactHeaderHeightPx > 0) with(density) { compactHeaderHeightPx.toDp() } else 112.dp

    @Composable
    fun ActiveTabContent(topContentPad: Dp) {
        when (subTab) {
            MusicSubTab.DISCOVER -> DiscoverTab(
                pad = pad,
                topPad = topContentPad,
                bottomPad = scrollBottomClearance,
                isWideLayout = isWideLayout,
                isMediumOrWide = isMediumOrWide,
                isShortViewport = isShortViewport,
                mainContentWidthDp = mainContentWidthDp,
                searchText = searchText,
                onSearchTextChange = {
                    searchText = it
                    if (it.isBlank()) {
                        clearSearch(clearInput = false)
                    }
                },
                onSearchSubmit = { runSearch() },
                onClearSearch = { clearSearch(clearInput = true) },
                searching = searching,
                searchActiveQuery = searchActiveQuery,
                hasCompletedSearch = hasCompletedSearch,
                searchQueriedSources = searchQueriedSources,
                searchSourceFilter = searchSourceFilter,
                onSelectSearchSourceFilter = { searchSourceFilter = it },
                searchPage = searchPage,
                searchHasMore = searchHasMore,
                loadingMoreSearch = loadingMoreSearch,
                onLoadMoreSearch = { loadMoreSearch() },
                searchResults = searchResults,
                searchPlaylists = searchPlaylists,
                searchPlaceholder = searchPlaceholder,
                heroTracks = heroTracks,
                charts = visibleCharts,
                dailyTracks = dailyTracks,
                dailyIsPersonalized = dailyIsPersonalized,
                recommendedPlaylists = visibleRecPlaylists,
                recPlaylistsPersonalized = recPlaylistsPersonalized,
                fmTracks = fmTracks,
                fmIsPersonalized = fmIsPersonalized,
                loadingCharts = loadingCharts,
                activeMoodId = activeMoodId,
                onTriggerMood = ::triggerMoodScene,
                onOpenChart = { go(MusicRoutes.chart(it.id)) },
                onOpenPlaylist = { go(MusicRoutes.playlist(it.id)) },
                onPlayTrack = { t, list -> player.play(t, list, openFull = false) },
                onOpenDaily = { go("music/daily") },
                onOpenExplore = { subTab = MusicSubTab.CHARTS },
                onOpenLibrarySegment = { seg ->
                    subTab = MusicSubTab.LIBRARY
                    librarySegment = seg
                },
                hasPlugins = installedMusicPlugins.isNotEmpty(),
                hasNas = store.nasConfigs.isNotEmpty(),
                activeLxNames = lxStore.sources.filter { it.enabled }.map { it.name },
                favorites = store.favorites,
                nasTracks = store.nasTracks,
                recents = store.recents,
                onOpenPlugins = { go("plugins") },
                onOpenSettings = { go("music/settings") },
                onOpenImportMF = { showImportMF = true },
                onOpenAddNAS = { showAddNAS = true },
                onPlayFM = { triggerPersonalFM() },
                onRefresh = { scope.launch { reloadCharts(true) } },
            )

            MusicSubTab.CHARTS -> ChartsTab(
                pad = pad,
                topPad = topContentPad,
                bottomPad = scrollBottomClearance,
                isWideLayout = isWideLayout,
                isMediumOrWide = isMediumOrWide,
                mainContentWidthDp = mainContentWidthDp,
                searchText = searchText,
                onSearchTextChange = {
                    searchText = it
                    if (it.isBlank()) {
                        clearSearch(clearInput = false)
                    }
                },
                onSearchSubmit = { runSearch() },
                onClearSearch = { clearSearch(clearInput = true) },
                searching = searching,
                searchActiveQuery = searchActiveQuery,
                hasCompletedSearch = hasCompletedSearch,
                searchQueriedSources = searchQueriedSources,
                searchSourceFilter = searchSourceFilter,
                onSelectSearchSourceFilter = { searchSourceFilter = it },
                searchPage = searchPage,
                searchHasMore = searchHasMore,
                loadingMoreSearch = loadingMoreSearch,
                onLoadMoreSearch = { loadMoreSearch() },
                searchResults = searchResults,
                searchPlaylists = searchPlaylists,
                searchPlaceholder = searchPlaceholder,
                enabledPlugins = catalogSources.map { it.id to it.name },
                activeLxNames = lxStore.sources.filter { it.enabled }.map { it.name },
                selectedPluginId = chartPluginId,
                onSelectPluginId = { chartPluginId = it },
                charts = visibleCharts,
                recommendedPlaylists = visibleRecPlaylists,
                loading = loadingCharts,
                onRefresh = { scope.launch { reloadCharts(true) } },
                onOpenChart = { go(MusicRoutes.chart(it.id)) },
                onOpenPlaylist = { go(MusicRoutes.playlist(it.id)) },
                onPlayTrack = { t, list -> player.play(t, list, openFull = false) },
                onOpenPlugins = { go("plugins") },
            )

            MusicSubTab.ARCHIVE -> ArchiveTab(
                pad = pad,
                topPad = topContentPad,
                bottomPad = scrollBottomClearance,
                isWideLayout = isWideLayout,
                isShortViewport = isShortViewport,
                tracks = archiveTracks,
                focusIndex = archiveFocus,
                onFocusChange = { archiveFocus = it },
                onPlay = { t, list -> player.play(t, list, openFull = true) },
                onOpenDiscover = { subTab = MusicSubTab.DISCOVER },
            )

            MusicSubTab.LIBRARY -> LibraryTab(
                pad = pad,
                topPad = topContentPad,
                bottomPad = scrollBottomClearance,
                isMediumOrWide = isMediumOrWide,
                mainContentWidthDp = mainContentWidthDp,
                segment = librarySegment,
                onSegment = { librarySegment = it },
                playlistQuery = playlistQuery,
                onPlaylistQueryChange = { playlistQuery = it },
                store = store,
                fallbackTracks = store.recents.ifEmpty { dailyTracks.ifEmpty { allChartTracks } },
                onSyncCloud = {
                    scope.launch {
                        val cnt = store.syncCloudPlaylists()
                        showToast(if (cnt > 0) "已同步 $cnt 个云端歌单" else "未拉取到云端歌单，请检查账号登录状态")
                    }
                },
                onNewPlaylist = { newPlaylistName = ""; showNewPlaylist = true },
                onOpenAddNAS = { showAddNAS = true },
                onOpenDiscover = { subTab = MusicSubTab.DISCOVER },
                onOpenExplore = { subTab = MusicSubTab.CHARTS },
                onOpenPlaylist = { go(MusicRoutes.playlist(it.id)) },
                onPlayTrack = { t, list -> player.play(t, list, openFull = false) },
                onOpenSettings = { go("music/settings") },
            )
        }
    }

    Box(Modifier.fillMaxSize().background(CodaTheme.canvas)) {
        if (ambientCover.isNotBlank()) {
            CodaHomeAmbientBackdrop(
                coverURL = ambientCover,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        }

        if (isWideLayout) {
            // Single sleek Coda × iDuanJu top bar — eliminates double sidebar next to NavigationRail
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = pad, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (!isRootTab) {
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(CodaTheme.fill)
                                .clickable(onClick = onBack),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.ChevronLeft, "返回", tint = CodaTheme.accent, modifier = Modifier.size(22.dp))
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = subTab.label,
                            fontSize = if (mainContentWidthDp >= 960) 28.sp else 24.sp,
                            fontWeight = FontWeight.Bold,
                            color = CodaTheme.fg,
                            maxLines = 1,
                        )
                        if (installedMusicPlugins.isNotEmpty() && mainContentWidthDp >= 980) {
                            Row(
                                modifier = Modifier
                                    .height(22.dp)
                                    .clip(CircleShape)
                                    .background(CodaTheme.fill)
                                    .padding(horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Box(Modifier.size(6.dp).clip(CircleShape).background(CodaTheme.accent))
                                Text(
                                    "${installedMusicPlugins.size} 源",
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CodaTheme.secondary,
                                )
                            }
                        }
                    }

                    // Centered Coda segmented capsule
                    Row(
                        modifier = Modifier
                            .padding(start = 4.dp)
                            .clip(CircleShape)
                            .background(CodaTheme.fill)
                            .border(0.5.dp, CodaTheme.divider, CircleShape)
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MusicSubTab.entries.forEach { tab ->
                            val selected = subTab == tab
                            val pillShadow = if (selected) {
                                Modifier.shadow(4.dp, CircleShape, ambientColor = Color.Black.copy(alpha = if (CodaTheme.dark) 0.34f else 0.08f))
                            } else Modifier
                            Row(
                                modifier = Modifier
                                    .height(32.dp)
                                    .then(pillShadow)
                                    .clip(CircleShape)
                                    .background(if (selected) CodaTheme.surface else Color.Transparent)
                                    .clickable { subTab = tab }
                                    .padding(horizontal = if (mainContentWidthDp >= 960) 13.dp else 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = null,
                                    tint = if (selected) CodaTheme.accent else CodaTheme.secondary,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = tab.label,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) CodaTheme.fg else CodaTheme.secondary,
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.weight(1f))

                    // Compact inline search field
                    CodaSearchField(
                        value = searchText,
                        onValueChange = {
                            searchText = it
                            if (it.isBlank()) {
                                clearSearch(clearInput = false)
                            }
                        },
                        onSubmit = { runSearch() },
                        onClear = { clearSearch(clearInput = true) },
                        placeholder = "搜歌曲、歌手、专辑",
                        searching = searching,
                        compact = true,
                        modifier = Modifier.widthIn(min = 160.dp, max = if (mainContentWidthDp >= 1060) 300.dp else 224.dp),
                    )

                    // Quick Favorites shortcut
                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(CodaTheme.fill)
                            .clickable {
                                subTab = MusicSubTab.LIBRARY
                                librarySegment = 0
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Favorite, "我喜欢的音乐", tint = CodaTheme.heart, modifier = Modifier.size(17.dp))
                    }

                    if (yueqianTrack != null) {
                        Box(
                            Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(CodaTheme.fill)
                                .clickable { showYueqian = true },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, "今日乐签", tint = CodaTheme.accent, modifier = Modifier.size(17.dp))
                        }
                    }

                    Box(
                        Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(CodaTheme.fill)
                            .clickable { go("music/settings") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Settings, "音乐与音源设置", tint = CodaTheme.accent, modifier = Modifier.size(18.dp))
                    }
                }

                Box(Modifier.weight(1f).fillMaxWidth()) {
                    ActiveTabContent(topContentPad = 4.dp)
                }
            }
        } else {
            // Compact phone / foldable layout: full-bleed scroll underneath floating Liquid Glass top header.
            // Use a dedicated local GlassBackdropState on the scroll sibling only (never RootScreen's LocalGlassBackdrop)
            // so HWUI never forms a cyclic RenderNode graph.
            val musicBackdrop = rememberGlassBackdrop(CodaTheme.canvas)
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .then(
                            if (GlassRenderSafety.canUseBackdropBlur) {
                                Modifier.glassBackdropSource(musicBackdrop, CodaTheme.canvas)
                            } else Modifier,
                        ),
                ) {
                    ActiveTabContent(topContentPad = compactTopPad)
                }

                // Floating Coda header (solid-to-fade backdrop keeps status bar & title crisp over scrolled content)
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .onSizeChanged { if (it.height > 0) compactHeaderHeightPx = it.height }
                        .background(
                            Brush.verticalGradient(
                                0.0f to CodaTheme.canvas,
                                0.58f to CodaTheme.canvas.copy(alpha = 0.96f),
                                0.84f to CodaTheme.canvas.copy(alpha = 0.78f),
                                1.0f to Color.Transparent,
                            ),
                        )
                        .statusBarsPadding()
                        .padding(horizontal = pad)
                        .padding(top = if (isShortViewport) 4.dp else 8.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(if (isShortViewport) 6.dp else 10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (!isRootTab) {
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .ymControlSurface(CircleShape, floating = true)
                                    .clickable(onClick = onBack),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.ChevronLeft, "返回", tint = CodaTheme.accent, modifier = Modifier.size(22.dp))
                            }
                        }

                        Text(
                            text = subTab.label,
                            fontSize = if (isShortViewport) 24.sp else 28.sp,
                            fontWeight = FontWeight.Bold,
                            color = CodaTheme.fg,
                            maxLines = 1,
                        )

                        Spacer(Modifier.weight(1f))

                        if (yueqianTrack != null && subTab == MusicSubTab.DISCOVER) {
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .ymControlSurface(CircleShape, floating = true)
                                    .clickable { showYueqian = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Rounded.AutoAwesome, "今日乐签", tint = CodaTheme.accent, modifier = Modifier.size(18.dp))
                            }
                        }

                        Box(
                            Modifier
                                .size(36.dp)
                                .ymControlSurface(CircleShape, floating = true)
                                .clickable { go("music/settings") },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.Settings, "音乐与音源设置", tint = CodaTheme.accent, modifier = Modifier.size(19.dp))
                        }
                    }

                    // Floating Liquid Glass 4-Tab Segmented Capsule
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .ymDockSurface(CircleShape, shadowElevation = 10.dp, backdrop = musicBackdrop)
                            .background(if (CodaTheme.dark) Color(0x8C121218) else Color(0xA6FFFFFF), CircleShape)
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MusicSubTab.entries.forEach { tab ->
                            val selected = subTab == tab
                            val pillShadow = if (selected) {
                                Modifier.shadow(4.dp, CircleShape, ambientColor = Color.Black.copy(alpha = if (CodaTheme.dark) 0.30f else 0.10f))
                            } else Modifier
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(34.dp)
                                    .then(pillShadow)
                                    .clip(CircleShape)
                                    .background(if (selected) CodaTheme.surface else Color.Transparent)
                                    .clickable { subTab = tab },
                                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = null,
                                    tint = if (selected) CodaTheme.accent else CodaTheme.fg.copy(alpha = 0.72f),
                                    modifier = Modifier.size(14.dp),
                                )
                                Text(
                                    text = tab.label,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (selected) CodaTheme.fg else CodaTheme.fg.copy(alpha = 0.76f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = toast != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 56.dp),
        ) {
            Text(
                text = toast.orEmpty(),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = CodaTheme.onPrimaryCTA,
                modifier = Modifier
                    .shadow(10.dp, CircleShape)
                    .clip(CircleShape)
                    .background(CodaTheme.primaryCTA)
                    .padding(horizontal = 16.dp, vertical = 9.dp),
            )
        }
    }

    // Coda Full-Bleed Glass Yueqian Postcard Modal (1:1 with iOS YueqianSheetView)
    if (showYueqian && yueqianTrack != null) {
        CodaYueqianDialog(
            track = yueqianTrack,
            lyricHook = yueqianHook,
            onPlay = {
                player.play(yueqianTrack, allChartTracks.ifEmpty { listOf(yueqianTrack) }, openFull = true)
                showYueqian = false
            },
            onDismiss = { showYueqian = false },
        )
    }

    // Create local playlist dialog
    if (showNewPlaylist) {
        AlertDialog(
            onDismissRequest = { showNewPlaylist = false },
            containerColor = CodaTheme.surface,
            title = { Text("新建本地歌单", color = CodaTheme.fg, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = newPlaylistName,
                    onValueChange = { newPlaylistName = it },
                    placeholder = { Text("例如：深夜通勤 / 粤语精选") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    store.createPlaylist(newPlaylistName)
                    showNewPlaylist = false
                    showToast("已创建本地歌单")
                }) { Text("创建", color = CodaTheme.accent, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showNewPlaylist = false }) { Text("取消", color = CodaTheme.secondary) }
            },
        )
    }

    // Direct Add NAS Dialog (available directly from Empty State & Library NAS tab)
    if (showAddNAS) {
        MusicAddNASDialog(
            onDismiss = { showAddNAS = false },
            onSave = { cfg ->
                store.saveNAS(cfg)
                showAddNAS = false
                showToast("已保存 ${cfg.kind.label} 直连配置")
                scope.launch {
                    val tracks = MusicProviderHub.fetchNASTracks(cfg)
                    store.updateNASTracks(tracks, cfg.id)
                    if (tracks.isNotEmpty()) showToast("已直连 ${cfg.name}：加载 ${tracks.size} 首曲目")
                }
            },
        )
    }

    // Direct Import MusicFree Dialog (available directly from Empty State)
    if (showImportMF) {
        MusicImportMFDialog(
            onDismiss = { showImportMF = false },
            onImported = { msg ->
                showImportMF = false
                showToast(msg)
                scope.launch { reloadCharts(true) }
            },
        )
    }
}

// ==================== Shared Coda Capsule Search Field ====================

@Composable
internal fun CodaSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onClear: () -> Unit,
    placeholder: String,
    searching: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val focus = LocalFocusManager.current
    Row(
        modifier = modifier
            .height(if (compact) 36.dp else 42.dp)
            .clip(CircleShape)
            .background(CodaTheme.fill)
            .border(0.5.dp, CodaTheme.divider, CircleShape)
            .padding(horizontal = if (compact) 12.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            tint = CodaTheme.secondary,
            modifier = Modifier.size(if (compact) 16.dp else 18.dp),
        )
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    fontSize = if (compact) 13.sp else 14.sp,
                    color = CodaTheme.tertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(
                    color = CodaTheme.fg,
                    fontSize = if (compact) 13.5.sp else 14.5.sp,
                ),
                cursorBrush = SolidColor(CodaTheme.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        focus.clearFocus()
                        onSubmit()
                    },
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (searching) {
            CircularProgressIndicator(Modifier.size(16.dp), color = CodaTheme.accent, strokeWidth = 2.dp)
        } else if (value.isNotEmpty()) {
            Icon(
                imageVector = Icons.Rounded.Cancel,
                contentDescription = "清除",
                tint = CodaTheme.tertiary,
                modifier = Modifier
                    .size(18.dp)
                    .clickable(onClick = onClear),
            )
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(CodaTheme.accent)
                    .clickable {
                        focus.clearFocus()
                        onSubmit()
                    }
                    .padding(horizontal = if (compact) 9.dp else 12.dp, vertical = if (compact) 4.dp else 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "搜索",
                    fontSize = if (compact) 11.5.sp else 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                )
            }
        }
    }
}

// ==================== Coda Full-Bleed Yueqian Postcard Modal ====================

@Composable
private fun CodaYueqianDialog(
    track: MusicTrack,
    lyricHook: String,
    onPlay: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cal = remember { Calendar.getInstance() }
    val month = cal.get(Calendar.MONTH) + 1
    val day = String.format(Locale.US, "%02d", cal.get(Calendar.DAY_OF_MONTH))
    val palette = remember(track.source) { CodaTheme.palette(track.source) }
    val cardRadius = CodaConcentric.outer(inner = 16.dp, inset = 18.dp) // 34dp
    val cardShape = RoundedCornerShape(cardRadius)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0A0A0E))
                .clickable(onClick = onDismiss),
        ) {
            CodaFluidNowPlayingBackdrop(
                coverURL = track.coverURL,
                seed = track.codaSeed,
                modifier = Modifier.fillMaxSize(),
            )
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .widthIn(max = 420.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 26.dp)
                    .clickable(enabled = false) {},
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(cardShape)
                        .border(0.8.dp, Color.White.copy(alpha = 0.22f), cardShape),
                ) {
                    CodaFlowingGradient(
                        palette = palette,
                        variant = track.codaSeed % 4,
                        modifier = Modifier.matchParentSize(),
                    )
                    Box(
                        Modifier
                            .matchParentSize()
                            .background(Color(0x99101016)),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                "${month}月${day}日 · 今日乐签",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White.copy(alpha = 0.84f),
                            )
                            Text(
                                track.sourceDisplayLabel,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White.copy(alpha = 0.86f),
                            )
                        }

                        YMCoverImage(
                            url = track.coverURL,
                            corner = 16.dp,
                            modifier = Modifier
                                .size(210.dp)
                                .shadow(18.dp, RoundedCornerShape(16.dp)),
                        )

                        Text(
                            text = "「$lyricHook」",
                            fontSize = 19.sp,
                            lineHeight = 27.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                        )

                        Text(
                            text = "${track.title} — ${track.artist}",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White.copy(alpha = 0.76f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .clip(CircleShape)
                            .background(Color.White)
                            .clickable(onClick = onPlay),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.PlayArrow, null, tint = Color.Black, modifier = Modifier.size(20.dp))
                        Text("立即播放", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Color.Black)
                    }
                    Box(
                        modifier = Modifier
                            .width(88.dp)
                            .height(50.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.16f))
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("关闭", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                    }
                }
            }
        }
    }
}
