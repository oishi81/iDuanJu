package app.iduanju.ui.detail

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import app.iduanju.ui.player.PlayerHttp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.IdjApp
import app.iduanju.core.hongguo.HGDetailBlock
import app.iduanju.core.hongguo.HGEpisode
import app.iduanju.core.hongguo.HGSeries
import app.iduanju.core.hongguo.HGSeriesDetail
import app.iduanju.core.hongguo.HGStream
import app.iduanju.core.hongguo.HGStreamKind
import app.iduanju.data.WatchProgress
import app.iduanju.ui.components.*
import app.iduanju.ui.theme.IdjThemeColors
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.size.Dimension
import coil.size.Scale
import coil.size.Size
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Same as iOS/spec: groups of 30 (≤300), 50 (≤600), 60; tablet portrait uses 50 per tab so 10-col grids fill naturally. */
object EpisodeGroups {
    fun size(total: Int, groupLimit: Int = 30) = when {
        total <= groupLimit -> maxOf(total, 1)
        total <= 300 -> groupLimit
        total <= 600 -> maxOf(groupLimit, 50)
        else -> 60
    }
    fun ranges(total: Int, groupLimit: Int = 30): List<IntRange> {
        if (total <= 0) return emptyList()
        val g = size(total, groupLimit)
        if (total <= g) return listOf(0 until total)
        return (0 until total step g).map { it..minOf(it + g - 1, total - 1) }
    }
    fun label(r: IntRange, eps: List<HGEpisode>): String {
        val a = eps.getOrNull(r.first)?.ep ?: (r.first + 1); val b = eps.getOrNull(r.last)?.ep ?: (r.last + 1)
        return if (a == b) "$a" else "$a-$b"
    }
}

/**
 * Cinema Editorial Detail Screen (1:1 parity with redesigned iOS DramaDetailView):
 * - Adaptive 3:4 portrait hero vs 16:9 widescreen hero (proper statusBarsPadding, never flashes wrong source).
 * - Inline high-density stats row (no broken 1/3-width card; zero height when empty).
 * - High-contrast primary Play pill (with embedded resume progress bar) + coral-red circular Heart + Share button.
 * - Compact 2-row episode preview + full modal episode drawer Sheet (reveals 系列 & 演员 on first screen).
 * - Real Haze backdrop blur on pinned header.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(seriesId: String, onBack: () -> Unit, onPlay: (String, Int) -> Unit, onOpenSeries: (String) -> Unit = {}) {
    val c = IdjThemeColors
    val ia = IdjApp.instance
    val lib = ia.library
    var activeSid by remember(seriesId) { mutableStateOf(seriesId) }
    var d by remember(seriesId) { mutableStateOf<HGSeriesDetail?>(null) }
    var err by remember(seriesId) { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var switchSourceOpen by remember { mutableStateOf(false) }
    var nestedLoadingMore by remember(activeSid) { mutableStateOf(false) }
    var nestedLoadError by remember(activeSid) { mutableStateOf<String?>(null) }
    val detailScope = rememberCoroutineScope()

    fun loadMoreNested() {
        val current = d ?: return
        if (nestedLoadingMore || !current.nestedHasMore) return
        val targetSid = activeSid
        nestedLoadingMore = true
        nestedLoadError = null
        detailScope.launch {
            try {
                val updated = app.iduanju.data.Catalog.loadNestedNextPage(targetSid, current)
                if (activeSid == targetSid && d?.seriesId == current.seriesId) {
                    d = updated
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (activeSid == targetSid) {
                    nestedLoadError = e.message ?: "加载失败"
                }
            } finally {
                if (activeSid == targetSid) {
                    nestedLoadingMore = false
                }
            }
        }
    }

    val availableSwitchSources = remember(activeSid, ia.plugins.plugins.toList(), ia.settings.adultUnlocked) {
    val availableSwitchSources = remember(activeSid, ia.plugins.plugins.toList(), ia.cms.sites.toList(), ia.cms.adultUnlocked, ia.tvbox.activeRepo) {
        collectSwitchableSources(ia, activeSid)
    }
    val canSwitchSource = availableSwitchSources.isNotEmpty() && d?.isLive != true

    LaunchedEffect(activeSid, reload) {
        err = null
        try {
            if (app.iduanju.BuildConfig.DEBUG && activeSid in listOf("ui-color-bars", "ui-detail-sparse", "ui-detail-full")) {
                d = HGSeriesDetail(
                    seriesId = activeSid, title = "本地界面测试 · 非真实片源",
                    desc = "此页面使用明确标注的本地样例数据，用于检查详情页的排版、折叠、选集和滚动吸顶，不代表真实片源服务。".repeat(4),
                    author = "界面验证", totalEps = 48,
                    episodes = (1..48).map { HGEpisode(it, "fixture-$it", 60, "测试第 $it 集") },
                    tags = listOf("本地样例", "排版验证"), favoriteCount = 403000,
                    rating = if (activeSid == "ui-detail-sparse") 0.0 else 8.6,
                    ratingCount = if (activeSid == "ui-detail-sparse") "" else "1.2万",
                    hotText = if (activeSid == "ui-detail-sparse") "" else "512万",
                    source = "本地样例",
                    relatedSeries = (1..3).map { HGSeries(seriesId = if (it == 1) activeSid else "sample-$it", title = "本地系列样例 $it", episodeCount = 48) },
                    cast = (1..5).map { app.iduanju.core.hongguo.HGCelebrity(id = "sample-$it", name = "样例演员 $it", role = "饰 样例") },
                )
            } else {
                val base = app.iduanju.data.Catalog.load(activeSid)
                d = base
                if (app.iduanju.data.Catalog.isHongguo(activeSid) && base.cast.isEmpty() && base.tags.isEmpty()) {
                    val enriched = withContext(Dispatchers.IO) { app.iduanju.data.Catalog.enrich(activeSid, base) }
                    if (enriched != null && d?.seriesId == enriched.seriesId) d = enriched
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            err = e.message ?: "加载失败"
        }
    }
    val metrics = LocalLayoutMetrics.current
    val isExpanded = metrics.tier == SizeTier.Expanded
    val isTabletLandscape = isExpanded && metrics.isLandscape
    val isTabletPortrait = !metrics.isLandscape && metrics.tier != SizeTier.Compact
    val epGroupSize = if (isTabletPortrait) 50 else 30

    val resume = lib.progress(activeSid)
    var lineIndex by remember(activeSid) { mutableIntStateOf(0) }
    LaunchedEffect(d, activeSid) {
        d?.lines?.let { ls ->
            lineIndex = lib.preferredLine(activeSid)?.let { id -> ls.indexOfFirst { it.id == id && it.episodes.isNotEmpty() } }?.takeIf { it >= 0 } ?: 0
        }
    }
    val eps = remember(d, lineIndex) { d?.let { dd -> dd.lines.getOrNull(lineIndex)?.episodes?.takeIf { it.isNotEmpty() } ?: dd.episodes }.orEmpty() }
    val picker = remember(activeSid) { EpisodePickerState() }
    LaunchedEffect(eps, epGroupSize) {
        picker.group = EpisodeGroups.ranges(eps.size, epGroupSize).indexOfFirst { resume != null && resume.episodeIndex in it }.coerceAtLeast(0)
    }
    val selectLine: (Int) -> Unit = { i ->
        lineIndex = i
        d?.lines?.getOrNull(i)?.let { lib.setPreferredLine(activeSid, it.id) }
    }
    LaunchedEffect(eps, resume?.episodeNumber, activeSid) {
        if (eps.isEmpty() || !activeSid.all { it.isDigit() } || !IdjApp.instance.settings.prefetchEnabled) return@LaunchedEffect
        kotlinx.coroutines.delay(1_200)
        val ep = eps.firstOrNull { it.ep == resume?.episodeNumber } ?: eps.first()
        app.iduanju.ui.player.EpisodeCache.warm(ep, lib.preferredQuality(activeSid))
    }
    val scroll = rememberScrollState()
    LaunchedEffect(scroll.value, scroll.maxValue, d?.nestedHasMore, d?.nestedItems?.size, nestedLoadingMore, nestedLoadError) {
        val cur = d
        if (cur != null && cur.nestedHasMore && !nestedLoadingMore && nestedLoadError == null &&
            scroll.maxValue > 0 && scroll.value >= scroll.maxValue - 600
        ) {
            loadMoreNested()
        }
    }
    LaunchedEffect(d) {
        if (d != null && app.iduanju.BuildConfig.DEBUG && app.iduanju.ui.UiEvidence.scroll) {
            kotlinx.coroutines.delay(1200)
            scroll.scrollTo((scroll.maxValue * 0.75).toInt())
        }
    }
    val density = LocalDensity.current
    val reduceMotion = LocalReduceMotion.current
    val pinThresholdPx = with(density) { 210.dp.toPx() }.coerceAtLeast(1f)
    val collapseProgress by remember(pinThresholdPx) {
        derivedStateOf { (scroll.value / pinThresholdPx).coerceIn(0f, 1f) }
    }
    val pinned by remember(pinThresholdPx) { derivedStateOf { scroll.value > pinThresholdPx } }
    var episodeDrawerOpen by remember { mutableStateOf(false) }
    val predictiveBackProgress = remember { Animatable(0f) }
    PredictiveBackHandler(enabled = !episodeDrawerOpen && !switchSourceOpen) { progressFlow ->
        try {
            progressFlow.collect { event ->
                predictiveBackProgress.snapTo(event.progress.coerceIn(0f, 1f))
            }
            // Keep final gesture progress through pop exit so the card does not snap back before leaving.
            onBack()
        } catch (_: kotlinx.coroutines.CancellationException) {
            predictiveBackProgress.animateTo(0f, tween(Motion.SHORT, easing = Motion.ContinuityEase))
        }
    }
    var actionsBottom by remember { mutableFloatStateOf(Float.MAX_VALUE) }
    val actionsThresholdPx = with(density) { 96.dp.toPx() }
    val actionsOut by remember(actionsThresholdPx) { derivedStateOf { actionsBottom < actionsThresholdPx } }

    val live = d?.isLive == true
    val resumeEp = resume?.let { r -> eps.firstOrNull { it.ep == r.episodeNumber } ?: eps.getOrNull(r.episodeIndex) }
    val startEp = (if (live && resume != null) eps.getOrNull(app.iduanju.core.hongguo.LiveChannelKey(resume.episodeNumber, resume.episodeGroup, resume.episodeTitle).find(eps))?.ep else resumeEp?.ep ?: resume?.episodeNumber)
    val startEp = (if (live && resume != null) eps.getOrNull(app.iduanju.core.tvbox.LiveKey(resume.episodeNumber, resume.episodeGroup, resume.episodeTitle).find(eps))?.ep else resumeEp?.ep ?: resume?.episodeNumber)
        ?: eps.firstOrNull()?.ep ?: 1
    val play: (String, Int) -> Unit = { s, ep ->
        if (live) eps.firstOrNull { it.ep == ep }?.let { app.iduanju.data.Catalog.rememberChannel(s, app.iduanju.core.hongguo.LiveChannelKey(ep, it.page.orEmpty(), it.title)) }
        if (live) eps.firstOrNull { it.ep == ep }?.let { app.iduanju.data.Catalog.rememberChannel(s, app.iduanju.core.tvbox.LiveKey(ep, it.page.orEmpty(), it.title)) }
        onPlay(s, ep)
    }
    val playTitle = when {
        live -> "观看直播"
        resume == null -> "开始播放"
        eps.size <= 1 -> "继续播放 " + clockText(resume.seconds)
        else -> "继续第 ${resumeEp?.ep ?: resume.episodeNumber} 集"
    }
    val resumeFraction = if (resume != null && !live) resume.fraction else 0f

    val useTwoPane = isTabletLandscape && d != null
    val usePortraitEditorial = !useTwoPane && isTabletPortrait && d != null
    val isTabletLayout = useTwoPane || usePortraitEditorial
    val haze = remember { HazeState() }
    val detailBackdrop = rememberGlassBackdrop(c.bg)

    val backCorner = if (reduceMotion) 0.dp else (24.dp * predictiveBackProgress.value)
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                val backP = predictiveBackProgress.value
                if (!reduceMotion && backP > 0.001f) {
                    val s = 1f - 0.14f * backP
                    scaleX = s
                    scaleY = s
                    translationX = size.width * 0.06f * backP
                    shape = RoundedCornerShape(backCorner)
                    clip = true
                }
            }
            .background(c.bg),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(
            Modifier.fillMaxSize()
                .glassBackdropSource(detailBackdrop, c.bg)
                .then(if (app.iduanju.ui.components.GlassRenderSafety.canUseHazeBlur) Modifier.hazeSource(haze) else Modifier),
            contentAlignment = Alignment.TopCenter,
        ) {
            when {
                useTwoPane -> {
                    val dd = d!!
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        // Ambient Glass Stage: soft optical poster halo washing into the page ground.
                        Box(Modifier.fillMaxSize().clipToBounds()) {
                            BlurredCover(dd.cover, Modifier.fillMaxSize().scale(1.18f), alpha = if (c.dark) 0.28f else 0.12f)
                            Box(
                                Modifier.fillMaxSize().background(
                                    Brush.verticalGradient(
                                        0f to c.bg.copy(alpha = 0.28f),
                                        0.52f to c.bg.copy(alpha = 0.84f),
                                        1f to c.bg,
                                    ),
                                ),
                            )
                        }
                        Row(
                            Modifier
                                .widthIn(max = metrics.detailMaxWidth)
                                .fillMaxSize()
                                .statusBarsPadding()
                                .navigationBarsPadding()
                                .padding(top = 56.dp, start = metrics.pagePadding, end = metrics.pagePadding, bottom = 24.dp),
                            horizontalArrangement = Arrangement.spacedBy(32.dp),
                        ) {
                            Column(
                                Modifier
                                    .weight(0.38f)
                                    .widthIn(min = 320.dp, max = 420.dp)
                                    .fillMaxHeight()
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                val total = episodeCountText(dd)
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(3f / 4f)
                                        .heightIn(max = 430.dp)
                                        .continuitySharedElement("poster-$activeSid")
                                        .shadow(20.dp, RoundedCornerShape(20.dp), ambientColor = Color.Black.copy(0.45f), spotColor = Color.Black.copy(0.45f)),
                                ) {
                                    PosterArt(dd.cover, Modifier.fillMaxSize(), corner = 20.dp)
                                }
                                if (dd.source.isNotBlank()) {
                                    SourceBadgePill(dd.source, canSwitchSource) { switchSourceOpen = true }
                                }
                                Text(
                                    dd.title,
                                    color = c.text,
                                    fontSize = 26.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    lineHeight = 32.sp,
                                    modifier = Modifier.continuitySharedElement("title-$activeSid"),
                                )
                                val meta = listOfNotNull(
                                    if (dd.episodeLabel.isEmpty()) total.takeIf { it.isNotEmpty() } else DS.spaced(dd.episodeLabel),
                                    dd.author.ifEmpty { null },
                                ).joinToString(" · ")
                                if (meta.isNotEmpty()) Text(meta, color = c.secondary, fontSize = 13.5.sp)
                                InlineStatsRow(dd)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (dd.blocks.isEmpty() && dd.nestedItems.isEmpty()) {
                                        if (dd.isUpcoming) {
                                            PrimaryReserveButton(activeSid, dd, Modifier.weight(1f), height = 48.dp)
                                        } else {
                                            PrimaryPlayButton(playTitle, resumeFraction, eps.isNotEmpty(), Modifier.weight(1f), height = 48.dp) { play(activeSid, startEp) }
                                        }
                                    }
                                    Heart(activeSid, dd, 48.dp)
                                    if (canSwitchSource) SwitchSourceButton(48.dp) { switchSourceOpen = true }
                                    ShareButton(dd.title, 48.dp)
                                }
                            }
                            Column(
                                Modifier
                                    .weight(0.62f)
                                    .fillMaxHeight()
                                    .verticalScroll(scroll)
                                    .padding(bottom = 48.dp),
                            ) {
                                DetailBody(
                                    d = dd,
                                    sid = activeSid,
                                    resume = resume,
                                    eps = eps,
                                    lineIndex = lineIndex,
                                    onLine = selectLine,
                                    picker = picker,
                                    onPlay = play,
                                    onOpenSeries = onOpenSeries,
                                    onOpenAllEpisodes = { episodeDrawerOpen = true },
                                    playTitle = playTitle,
                                    resumeFraction = resumeFraction,
                                    startEp = startEp,
                                    canSwitchSource = canSwitchSource,
                                    onSwitchSource = { switchSourceOpen = true },
                                    nestedLoadingMore = nestedLoadingMore,
                                    nestedLoadError = nestedLoadError,
                                    onLoadMoreNested = { loadMoreNested() },
                                    showActions = false,
                                    onActions = { actionsBottom = it },
                                )
                            }
                        }
                    }
                }
                usePortraitEditorial -> {
                    val dd = d!!
                    Column(
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(scroll)
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .padding(top = 56.dp, bottom = 48.dp),
                    ) {
                        TabletPortraitHero(
                            d = dd,
                            sid = activeSid,
                            playTitle = playTitle,
                            resumeFraction = resumeFraction,
                            startEp = startEp,
                            canSwitchSource = canSwitchSource,
                            onSwitchSource = { switchSourceOpen = true },
                            onPlay = play,
                        )
                        if (dd.nestedItems.isNotEmpty()) {
                            RichNestedListSection(
                                items = dd.nestedItems,
                                total = dd.nestedTotal,
                                hasMore = dd.nestedHasMore,
                                loadingMore = nestedLoadingMore,
                                loadError = nestedLoadError,
                                onLoadMore = { loadMoreNested() },
                                horizontalPadding = 24.dp,
                                onOpenSeries = onOpenSeries,
                            )
                        } else if (dd.blocks.isNotEmpty()) {
                            RichDetailBlocksSection(
                                blocks = dd.blocks,
                                fallbackTitle = dd.title,
                                fallbackPoster = dd.cover,
                                sourceName = dd.source,
                                horizontalPadding = 24.dp,
                                onPlay = play,
                            )
                        } else {
                            if (dd.desc.isNotEmpty()) {
                                Intro(dd.desc, horizontalPadding = 24.dp, topPadding = 20.dp, collapsedLines = 4)
                            }
                            EpisodeSection(
                                d = dd,
                                sid = activeSid,
                                resume = resume,
                                eps = eps,
                                lineIndex = lineIndex,
                                onLine = selectLine,
                                picker = picker,
                                onPlay = play,
                                onOpenAllEpisodes = { episodeDrawerOpen = true },
                                inset = 24.dp,
                                epCols = 10,
                                groupSize = epGroupSize,
                            )
                        }
                        if (dd.relatedSeries.size > 1) {
                            RelatedShelf(dd.relatedSeries, dd.seriesId, onOpenSeries, inset = 24.dp, cardWidth = 128.dp)
                        }
                        if (dd.cast.isNotEmpty()) {
                            CastShelf(dd.cast, seriesId = activeSid, inset = 24.dp)
                        }
                    }
                }
                else -> {
                    Column(
                        Modifier
                            .then(if (metrics.detailMaxWidth != Dp.Unspecified) Modifier.widthIn(max = metrics.detailMaxWidth) else Modifier)
                            .fillMaxSize()
                            .verticalScroll(scroll)
                            .navigationBarsPadding()
                            .padding(bottom = 110.dp),
                    ) {
                        DetailHero(
                            d = d,
                            sid = activeSid,
                            coverHint = remember(activeSid) { app.iduanju.data.Catalog.peekCover(activeSid) },
                            titleHint = remember(activeSid) { app.iduanju.data.Catalog.peekTitle(activeSid) },
                            collapseProgress = if (reduceMotion) 0f else collapseProgress,
                            canSwitchSource = canSwitchSource,
                            onSwitchSource = { switchSourceOpen = true },
                        )
                        val dd = d
                        when {
                            dd != null -> DetailBody(
                                d = dd,
                                sid = activeSid,
                                resume = resume,
                                eps = eps,
                                lineIndex = lineIndex,
                                onLine = selectLine,
                                picker = picker,
                                onPlay = play,
                                onOpenSeries = onOpenSeries,
                                onOpenAllEpisodes = { episodeDrawerOpen = true },
                                playTitle = playTitle,
                                resumeFraction = resumeFraction,
                                startEp = startEp,
                                canSwitchSource = canSwitchSource,
                                onSwitchSource = { switchSourceOpen = true },
                                nestedLoadingMore = nestedLoadingMore,
                                nestedLoadError = nestedLoadError,
                                onLoadMoreNested = { loadMoreNested() },
                            ) { actionsBottom = it }
                            err != null -> ErrorState(err!!, Modifier.padding(top = 12.dp)) { reload++ }
                            else -> Column(Modifier.padding(horizontal = 20.dp).padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                SkeletonBlock(Modifier.fillMaxWidth().height(50.dp), 25.dp)
                                repeat(3) { i -> SkeletonBlock(Modifier.fillMaxWidth(if (i == 2) 0.6f else 1f).height(15.dp), 4.dp) }
                            }
                        }
                    }
                }
            }
        }

        // Pinned glass nav header with smooth scroll-driven title collapse (transform/alpha only, zero relayout)
        val topBarTitleAlpha = when {
            useTwoPane -> 1f
            reduceMotion -> if (pinned) 1f else 0f
            else -> ((collapseProgress - 0.48f) / 0.42f).coerceIn(0f, 1f)
        }
        Box(Modifier.fillMaxWidth().dsPinned(pinned || useTwoPane, haze)) {
            DSNavBar(
                d?.title ?: "",
                Modifier.statusBarsPadding().padding(bottom = 6.dp),
                titleAlpha = topBarTitleAlpha,
                leading = {
                    val onHero = !(pinned || isTabletLayout)
                    GlassIconButton(
                        Icons.AutoMirrored.Rounded.ArrowBackIos, "返回",
                        backdrop = null, size = 36.dp, iconSize = 18.dp,
                        dark = if (onHero) true else c.dark, fallbackAlpha = if (onHero) 0.34f else 0.72f,
                        onClick = onBack,
                    )
                },
            )
        }

        // Smooth floating bottom play bar once primary CTA scrolls out of view (phone only)
        AnimatedVisibility(
            !isTabletLayout && d?.blocks.isNullOrEmpty() && d?.nestedItems.isNullOrEmpty() && eps.isNotEmpty() && actionsOut,
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 6.dp),
            enter = Motion.riseEnter(reduceMotion),
            exit = Motion.riseExit(reduceMotion),
        ) {
            Row(
                Modifier.fillMaxWidth().ymDockSurface(RoundedCornerShape(32.dp), shadowElevation = 18.dp, backdrop = detailBackdrop).padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PrimaryPlayButton(playTitle, resumeFraction, true, Modifier.weight(1f), height = 46.dp) { play(activeSid, startEp) }
                d?.let { Heart(activeSid, it, 46.dp, floating = true) }
                if (canSwitchSource) SwitchSourceButton(46.dp, floating = true) { switchSourceOpen = true }
            }
        }
    }

    // Full episode drawer sheet (when >12 episodes)
    val dd = d
    if (episodeDrawerOpen && dd != null && eps.isNotEmpty()) {
        val drawerCols = when (metrics.tier) { SizeTier.Compact -> 5; SizeTier.Medium -> 8; SizeTier.Expanded -> 10 }
        val textual = remember(eps, activeSid) { !activeSid.all { it.isDigit() } && EpisodeNames.textual(eps) }
        val ranges = remember(eps.size, epGroupSize) { EpisodeGroups.ranges(eps.size, epGroupSize) }
        val g = picker.group.coerceIn(0, (ranges.size - 1).coerceAtLeast(0))
        val cells = remember(ranges, g, picker.reversed) { ranges.getOrNull(g)?.toList().orEmpty().let { if (picker.reversed) it.reversed() else it } }
        GlassBottomSheet(
            onDismissRequest = { episodeDrawerOpen = false },
            title = "全部选集（${eps.size}）",
            doneText = "完成",
            scroll = true,
        ) {
            Column(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (dd.lines.size > 1) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(dd.lines, key = { i, l -> "$i:${l.id}" }) { i, l ->
                            ToneChip(l.name.ifBlank { "线路 ${i + 1}" }, i == lineIndex, count = l.episodes.size, enabled = l.episodes.isNotEmpty()) { selectLine(i) }
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (ranges.size > 1) {
                        LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(ranges.size, key = { it }) { k ->
                                val i = if (picker.reversed) ranges.size - 1 - k else k
                                ToneChip(EpisodeGroups.label(ranges[i], eps), i == g, neutral = true, small = true) { picker.group = i }
                            }
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                    Spacer(Modifier.width(8.dp))
                    MoreLink(if (picker.reversed) "倒序" else "正序", Icons.Rounded.SwapVert) { picker.reversed = !picker.reversed }
                }
                EpisodeRows(
                    episodes = eps,
                    range = cells.filter { it in eps.indices },
                    columns = if (textual) textColumns(drawerCols) else drawerCols,
                    current = resume?.episodeIndex,
                    textual = textual,
                ) { idx ->
                    episodeDrawerOpen = false
                    play(activeSid, eps[idx].ep)
                }
            }
        }
    }

    if (switchSourceOpen) {
        val currentTitle = (d?.title?.takeIf { it.isNotBlank() } ?: app.iduanju.data.Catalog.peekTitle(activeSid)).trim()
        val currentEpCount = d?.let { maxOf(it.totalEps, it.episodes.size) } ?: 0
        SwitchSourceSheet(
            currentSid = activeSid,
            currentSourceName = d?.source.orEmpty(),
            currentTitle = currentTitle,
            currentEpCount = currentEpCount,
            sources = availableSwitchSources,
            onDismiss = { switchSourceOpen = false },
            onSelect = { cand ->
                val curProg = lib.progress(activeSid)
                if (curProg != null && lib.progress(cand.series.seriesId) == null) {
                    lib.record(
                        WatchProgress(
                            seriesId = cand.series.seriesId,
                            title = cand.series.title,
                            cover = cand.series.cover,
                            episodeIndex = (curProg.episodeNumber - 1).coerceAtLeast(0),
                            episodeNumber = curProg.episodeNumber.coerceAtLeast(1),
                            seconds = curProg.seconds,
                            duration = curProg.duration,
                            updatedAt = System.currentTimeMillis(),
                        ),
                    )
                }
                app.iduanju.data.Catalog.rememberPreview(cand.series.seriesId, cand.series.title, cand.series.cover)
                switchSourceOpen = false
                d = null
                err = null
                activeSid = cand.series.seriesId
            },
        )
    }
}

/** High-contrast primary CTA pill: crisp deep ink on light / luminous white on dark, with embedded resume progress line. */
@Composable
private fun PrimaryPlayButton(
    title: String,
    resumeFraction: Float,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    height: Dp = 50.dp,
    onClick: () -> Unit,
) {
    val c = IdjThemeColors
    val bg = if (c.dark) Color.White else Color(0xFF14171F)
    val fg = if (c.dark) Color(0xFF111317) else Color.White
    Box(
        modifier
            .height(height)
            .clip(CircleShape)
            .background(bg)
            .pressClick(0.97f, enabled = enabled, label = title, onClick = onClick),
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            Icon(Icons.Filled.PlayArrow, null, Modifier.size(20.dp), tint = fg)
            Text(title, color = fg, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (resumeFraction > 0.02f) {
            val barColor = c.accent
            Box(
                Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.5.dp).background(barColor.copy(alpha = 0.24f)),
            ) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(resumeFraction.coerceIn(0.06f, 1f)).background(barColor))
            }
        }
    }
}

/** Cinema Editorial Hero: adapts between 3:4 portrait short dramas and 16:9 widescreen single-episode videos. */
@Composable
private fun DetailHero(
    d: HGSeriesDetail?,
    sid: String,
    coverHint: String = "",
    titleHint: String = "",
    collapseProgress: Float = 0f,
    canSwitchSource: Boolean = false,
    onSwitchSource: () -> Unit = {},
) {
    val c = IdjThemeColors
    val coverUrl = d?.cover?.takeIf { it.isNotEmpty() } ?: coverHint
    val displayTitle = d?.title?.takeIf { it.isNotEmpty() } ?: titleHint
    val isWidescreen = d != null && !d.isLive && d.episodes.size <= 1 && !app.iduanju.data.Catalog.isHongguo(sid) && d.episodeLabel == "长视频"

    if (isWidescreen && coverUrl.isNotEmpty()) {
        // Apple TV+ style 16:9 widescreen hero (never crops horizontal long-video stills into a 3:4 box)
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f)) {
                AsyncImage(coverUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(0.42f),
                            0.38f to Color.Transparent,
                            0.80f to c.bg.copy(0.76f),
                            1f to c.bg,
                        ),
                    ),
                )
            }
            Column(Modifier.padding(horizontal = 20.dp).offset(y = (-14).dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (d?.source?.isNotBlank() == true) {
                    SourceBadgePill(d.source, canSwitchSource, onSwitchSource)
                }
                Text(
                    displayTitle, color = c.text, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 28.sp,
                    modifier = Modifier.copyOnLongPress(displayTitle),
                )
                val meta = listOfNotNull(d?.author?.ifEmpty { null }).joinToString(" · ")
                if (meta.isNotEmpty()) Text(meta, color = c.secondary, fontSize = 13.sp, maxLines = 1)
                if (d != null) InlineStatsRow(d)
            }
        }
        return
    }

    Box(Modifier.fillMaxWidth()) {
        if (coverUrl.isNotEmpty()) {
            Box(Modifier.matchParentSize().clipToBounds()) { BlurredCover(coverUrl, Modifier.fillMaxSize().scale(1.14f)) }
            Box(
                Modifier.matchParentSize().background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(0.32f),
                        0.32f to Color.Black.copy(0.10f),
                        0.74f to c.bg.copy(0.80f),
                        1f to c.bg,
                    ),
                ),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = 56.dp, start = 20.dp, end = 20.dp, bottom = 6.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                Modifier
                    .size(114.dp, 152.dp)
                    .continuitySharedElement("poster-$sid")
                    .shadow(16.dp, RoundedCornerShape(14.dp), ambientColor = Color.Black.copy(0.42f), spotColor = Color.Black.copy(0.42f))
                    .border(0.7.dp, Color.White.copy(if (c.dark) 0.16f else 0.45f), RoundedCornerShape(14.dp)),
            ) {
                PosterArt(coverUrl, Modifier.fillMaxSize(), corner = 14.dp)
            }
            Column(Modifier.weight(1f).padding(bottom = 2.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val srcLabel = d?.source?.takeIf { it.isNotBlank() }
                if (srcLabel != null) SourceBadgePill(srcLabel, canSwitchSource, onSwitchSource)
                Text(
                    displayTitle,
                    color = c.text,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 28.sp,
                    modifier = Modifier
                        .continuitySharedElement("title-$sid")
                        .graphicsLayer {
                            val t = collapseProgress.coerceIn(0f, 1f)
                            val s = 1f - 0.14f * t
                            transformOrigin = TransformOrigin(0f, 0.5f)
                            scaleX = s
                            scaleY = s
                            translationY = -14f * t
                            alpha = (1f - (t / 0.65f)).coerceIn(0f, 1f)
                        }
                        .copyOnLongPress(displayTitle),
                )
                val epsText = d?.let(::episodeCountText)?.takeIf { it.isNotEmpty() }
                val meta = listOfNotNull(
                    d?.let { if (it.episodeLabel.isEmpty()) epsText else DS.spaced(it.episodeLabel) },
                    d?.author?.ifEmpty { null },
                ).joinToString(" · ")
                if (meta.isNotEmpty()) Text(meta, color = c.secondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (d != null) InlineStatsRow(d)
            }
        }
    }
}

/** Frameless high-density inline metrics row (replaces orphan 1/3-width Stats card; occupies 0 dp when empty). */
@Composable
private fun InlineStatsRow(d: HGSeriesDetail, modifier: Modifier = Modifier) {
    val c = IdjThemeColors
    val hasAny = d.rating > 0 || d.hotText.isNotEmpty() || d.favoriteCount > 0
    if (!hasAny) return
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (d.rating > 0) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Icon(Icons.Filled.Star, null, Modifier.size(13.dp), tint = c.accentWarm)
                Text(String.format("%.1f", d.rating), color = c.accentWarm, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
        }
        if (d.hotText.isNotEmpty()) {
            if (d.rating > 0) Text("·", color = c.tertiary, fontSize = 12.sp)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Icon(Icons.Filled.LocalFireDepartment, null, Modifier.size(13.dp), tint = c.accentWarm)
                Text(DS.spaced(d.hotText), color = c.secondary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
            }
        }
        if (d.favoriteCount > 0) {
            if (d.rating > 0 || d.hotText.isNotEmpty()) Text("·", color = c.tertiary, fontSize = 12.sp)
            Text("${DS.count(d.favoriteCount)} 收藏", color = c.secondary, fontSize = 12.5.sp)
        }
    }
}

/** Coral-red Heart button (`c.favorite` #FF5FA8 when active, matching iOS STVTheme.favorite). */
@Composable
private fun PrimaryReserveButton(
    sid: String,
    d: HGSeriesDetail,
    modifier: Modifier = Modifier,
    height: Dp = 48.dp,
) {
    val c = IdjThemeColors
    val lib = IdjApp.instance.library
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val reserved = lib.isFavorite(sid)
    val label = if (reserved) {
        d.releaseDateLabel?.let { "已预约 · $it" } ?: "已预约（已同步书架）"
    } else {
        d.releaseDateLabel?.let { "预约 · $it" } ?: "预约上线"
    }
    Row(
        modifier
            .height(height)
            .clip(CircleShape)
            .background(if (reserved) c.accentSoft else c.accent)
            .then(if (reserved) Modifier.border(1.dp, c.accent.copy(alpha = 0.42f), CircleShape) else Modifier)
            .pressClick(label = label) {
                haptics.tick()
                lib.toggleFavorite(sid, d.title, d.cover)
                val msg = if (reserved) "已取消预约" else "已预约并同步至云端书架"
                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
            }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        Icon(
            if (reserved) Icons.Filled.NotificationsActive else Icons.Filled.Notifications,
            null,
            tint = if (reserved) c.accent else c.onAccent,
            modifier = Modifier.size(18.dp),
        )
        Text(
            label,
            color = if (reserved) c.accent else c.onAccent,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Heart(sid: String, d: HGSeriesDetail, size: Dp, floating: Boolean = false) {
    val c = IdjThemeColors
    val lib = IdjApp.instance.library
    val haptics = rememberHaptics()
    val fav = lib.isFavorite(sid)
    val s by animateFloatAsState(if (fav) 1f else 0.9f, DS.press(), label = "heart")
    Box(
        Modifier.size(size)
            .then(
                if (fav) {
                    Modifier
                        .clip(CircleShape)
                        .background(c.favorite.copy(alpha = if (c.dark) 0.18f else 0.12f))
                        .ymDashedRim(CircleShape, c.favorite.copy(alpha = 0.42f), strokeWidth = 1.1.dp, dashOn = 5.5.dp, dashOff = 3.8.dp)
                } else {
                    Modifier.ymControlSurface(CircleShape, floating = floating)
                },
            )
            .pressClick(label = if (fav) "取消收藏" else "收藏") {
                haptics.tick()
                lib.toggleFavorite(sid, d.title, d.cover)
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (fav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
            null,
            Modifier.size(22.dp).scale(s / 0.95f),
            tint = if (fav) c.favorite else c.text,
        )
    }
}

@Composable
private fun SourceBadgePill(source: String, switchable: Boolean, onSwitch: () -> Unit) {
    if (!switchable) {
        DSStatus(source, StatusTone.Accent)
        return
    }
    val c = IdjThemeColors
    Row(
        Modifier
            .height(22.dp)
            .clip(CircleShape)
            .background(c.accentSoft)
            .border(0.6.dp, c.accent.copy(alpha = 0.35f), CircleShape)
            .pressClick(label = "$source，点击换源", onClick = onSwitch)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(c.accent))
        Text(source, color = c.accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Icon(Icons.Rounded.SwapHoriz, null, Modifier.size(12.dp), tint = c.accent)
    }
}

@Composable
private fun SwitchSourceButton(size: Dp, floating: Boolean = false, onClick: () -> Unit) {
    val c = IdjThemeColors
    val haptics = rememberHaptics()
    Box(
        Modifier.size(size)
            .ymControlSurface(CircleShape, floating = floating)
            .pressClick(label = "换源") {
                haptics.tick()
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.SwapHoriz, null, Modifier.size(21.dp), tint = c.text)
    }
}

@Composable
private fun ShareButton(title: String, size: Dp) {
    val c = IdjThemeColors
    val ctx = LocalContext.current
    Box(
        Modifier.size(size)
            .ymControlSurface(CircleShape, floating = false)
            .pressClick(label = "分享") {
                if (title.isNotBlank()) {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, title)
                    }
                    runCatching { ctx.startActivity(Intent.createChooser(intent, "分享剧名")) }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Filled.Share, null, Modifier.size(19.dp), tint = c.text)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TabletPortraitHero(
    d: HGSeriesDetail,
    sid: String,
    playTitle: String,
    resumeFraction: Float,
    startEp: Int,
    canSwitchSource: Boolean = false,
    onSwitchSource: () -> Unit = {},
    onPlay: (String, Int) -> Unit,
) {
    val c = IdjThemeColors
    val go = app.iduanju.ui.LocalNavigate.current
    val epsLabel = episodeCountText(d)

    Box(
        Modifier
            .fillMaxWidth(),
    ) {
        Box(Modifier.matchParentSize().clipToBounds()) {
            BlurredCover(d.cover, Modifier.fillMaxSize().scale(1.12f), alpha = if (c.dark) 0.28f else 0.14f)
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to c.bg.copy(alpha = 0.16f),
                            0.55f to c.bg.copy(alpha = 0.78f),
                            1f to c.bg,
                        ),
                    ),
            )
        }

        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 22.dp),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .width(176.dp)
                    .aspectRatio(3f / 4f)
                    .shadow(16.dp, RoundedCornerShape(16.dp), ambientColor = Color.Black.copy(0.42f), spotColor = Color.Black.copy(0.42f)),
            ) {
                PosterArt(d.cover, Modifier.fillMaxSize(), corner = 16.dp)
            }

            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    if (d.source.isNotBlank()) SourceBadgePill(d.source, canSwitchSource, onSwitchSource)
                    val epBadge = if (d.episodeLabel.isEmpty()) epsLabel else DS.spaced(d.episodeLabel)
                    if (epBadge.isNotEmpty()) HeroStatChip(epBadge)
                    if (d.author.isNotEmpty()) HeroStatChip(d.author)
                }

                Text(
                    d.title,
                    color = c.text,
                    fontSize = 26.sp,
                    fontWeight = FontWeight.ExtraBold,
                    lineHeight = 32.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                InlineStatsRow(d)

                if (d.tags.isNotEmpty()) {
                    Text(d.tags.distinct().take(6).joinToString(" · "), color = c.secondary, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                if (d.cast.isEmpty() && d.actors.isNotEmpty()) {
                    val actors = d.actors.filter { it.isNotBlank() }
                    if (actors.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("主演", color = c.secondary, fontSize = 12.sp)
                            actors.take(6).forEach { actorName ->
                                Box(
                                    Modifier.height(26.dp).clip(CircleShape).background(c.glass).border(0.6.dp, c.hairline, CircleShape)
                                        .clickable { go(actorSearchRoute(actorName, sid)) }.padding(horizontal = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) { Text(actorName, color = c.text, fontSize = 12.sp, maxLines = 1) }
                            }
                        }
                    }
                }

                Row(
                    Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (d.blocks.isEmpty() && d.nestedItems.isEmpty()) {
                        if (d.isUpcoming) {
                            PrimaryReserveButton(sid, d, Modifier.weight(1f), height = 50.dp)
                        } else {
                            PrimaryPlayButton(playTitle, resumeFraction, d.episodes.isNotEmpty(), Modifier.weight(1f), height = 50.dp) { onPlay(sid, startEp) }
                        }
                    }
                    Heart(sid, d, 50.dp)
                    if (canSwitchSource) SwitchSourceButton(50.dp, onClick = onSwitchSource)
                    ShareButton(d.title, 50.dp)
                }
            }
        }
    }
}

@Composable
private fun HeroStatChip(text: String) {
    val c = IdjThemeColors
    Box(
        Modifier
            .height(24.dp)
            .clip(CircleShape)
            .background(c.glass)
            .border(0.6.dp, c.hairline, CircleShape)
            .padding(horizontal = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = c.secondary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun DetailBody(
    d: HGSeriesDetail,
    sid: String,
    resume: WatchProgress?,
    eps: List<HGEpisode>,
    lineIndex: Int,
    onLine: (Int) -> Unit,
    picker: EpisodePickerState,
    onPlay: (String, Int) -> Unit,
    onOpenSeries: (String) -> Unit,
    onOpenAllEpisodes: () -> Unit,
    playTitle: String,
    resumeFraction: Float,
    startEp: Int,
    canSwitchSource: Boolean = false,
    onSwitchSource: () -> Unit = {},
    nestedLoadingMore: Boolean = false,
    nestedLoadError: String? = null,
    onLoadMoreNested: () -> Unit = {},
    showActions: Boolean = true,
    onActions: (Float) -> Unit,
) {
    val c = IdjThemeColors
    val go = app.iduanju.ui.LocalNavigate.current

    if (showActions) {
        Row(
            Modifier.padding(horizontal = 20.dp).padding(top = 14.dp).onGloballyPositioned { onActions(it.boundsInRoot().bottom) },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (d.blocks.isEmpty() && d.nestedItems.isEmpty()) {
                if (d.isUpcoming) {
                    PrimaryReserveButton(sid, d, Modifier.weight(1f), height = 48.dp)
                } else {
                    PrimaryPlayButton(playTitle, resumeFraction, eps.isNotEmpty(), Modifier.weight(1f), height = 48.dp) { onPlay(sid, startEp) }
                }
            }
            Heart(sid, d, 48.dp)
            if (canSwitchSource) SwitchSourceButton(48.dp, onClick = onSwitchSource)
            ShareButton(d.title, 48.dp)
        }
    }

    // Unified info block: restrained tag line + actor chips + cleanly folding synopsis (no Pill Soup!)
    val uniqueTags = remember(d.tags) { d.tags.distinct().filter { it.isNotBlank() } }
    if (uniqueTags.isNotEmpty()) {
        LazyRow(Modifier.padding(top = 14.dp), contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(uniqueTags, key = { it }) { t ->
                Box(
                    Modifier.height(24.dp).clip(RoundedCornerShape(7.dp)).background(c.glass)
                        .border(0.6.dp, c.hairline, RoundedCornerShape(7.dp))
                        .clickable { go(actorSearchRoute(t, sid)) }
                        .padding(horizontal = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("#$t", color = c.secondary, fontSize = 11.5.sp, maxLines = 1)
                }
            }
        }
    }
    if (d.cast.isEmpty() && d.actors.isNotEmpty()) {
        val actors = d.actors.filter { it.isNotBlank() }.distinct()
        if (actors.isNotEmpty()) {
            LazyRow(
                Modifier.padding(top = 10.dp),
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item { Text("主演", color = c.secondary, fontSize = 12.sp) }
                items(actors, key = { it }) { actorName ->
                    Box(
                        Modifier.height(26.dp).clip(CircleShape).background(c.glass).border(0.6.dp, c.hairline, CircleShape)
                            .clickable { go(actorSearchRoute(actorName, sid)) }.padding(horizontal = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(actorName, color = c.text, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }
        }
    }
    if (d.nestedItems.isNotEmpty()) {
        RichNestedListSection(
            items = d.nestedItems,
            total = d.nestedTotal,
            hasMore = d.nestedHasMore,
            loadingMore = nestedLoadingMore,
            loadError = nestedLoadError,
            onLoadMore = onLoadMoreNested,
            horizontalPadding = 20.dp,
            onOpenSeries = onOpenSeries,
        )
    } else if (d.blocks.isNotEmpty()) {
        RichDetailBlocksSection(
            blocks = d.blocks,
            fallbackTitle = d.title,
            fallbackPoster = d.cover,
            sourceName = d.source,
            horizontalPadding = 20.dp,
            onPlay = onPlay,
        )
    } else {
        if (d.desc.isNotEmpty()) Intro(d.desc)

        val epCols = when (LocalLayoutMetrics.current.tier) { SizeTier.Compact -> 6; SizeTier.Medium -> 8; SizeTier.Expanded -> 10 }
        EpisodeSection(d, sid, resume, eps, lineIndex, onLine, picker, onPlay, onOpenAllEpisodes, inset = 20.dp, epCols = epCols, groupSize = 30)
    }
    if (d.relatedSeries.size > 1) RelatedShelf(d.relatedSeries, d.seriesId, onOpenSeries)
    if (d.cast.isNotEmpty()) CastShelf(d.cast, seriesId = sid, inset = 20.dp)
}

@Composable
private fun RichNestedListSection(
    items: List<HGSeries>,
    total: Int = 0,
    hasMore: Boolean = false,
    loadingMore: Boolean = false,
    loadError: String? = null,
    onLoadMore: () -> Unit = {},
    horizontalPadding: Dp,
    onOpenSeries: (String) -> Unit,
) {
    val c = IdjThemeColors
    var gridMode by remember { mutableStateOf(true) }
    val displayTotal = maxOf(total, items.size)
    val badgeLabel = if (hasMore && displayTotal > items.size) "已加载 ${items.size} / 共 $displayTotal 部" else "共 $displayTotal 部"
    val prefersLandscape = remember(items) {
        val sample = items.take(8)
        val wide = sample.count { it.orientation.equals("landscape", ignoreCase = true) || it.duration > 0 }
        wide >= ((sample.size + 1) / 2).coerceAtLeast(1)
    }

    Column(
        Modifier.fillMaxWidth().padding(horizontal = horizontalPadding).padding(top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("作品列表", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Text(
                badgeLabel,
                "共 ${items.size} 部",
                color = c.secondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(CircleShape).background(c.glass).padding(horizontal = 9.dp, vertical = 3.dp),
            )
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(c.glass)
                    .pressClick(label = if (gridMode) "切换为列表视图" else "切换为网格视图") { gridMode = !gridMode },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (gridMode) Icons.AutoMirrored.Rounded.ViewList else Icons.Filled.GridView,
                    null,
                    tint = c.secondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        if (gridMode) {
            val cols = if (prefersLandscape) 2 else 3
            val aspect = if (prefersLandscape) 16f / 9f else 3f / 4f
            items.chunked(cols).forEach { rowItems ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    rowItems.forEach { item ->
                        val meta = item.subtitle?.takeIf { it.isNotBlank() } ?: item.tags.take(2).joinToString(" · ")
                        val badge = meta.substringBefore("·").trim().takeIf { it.isNotEmpty() && it.length <= 12 }
                        Column(
                            Modifier.weight(1f)
                                .pressClick(0.98f, label = item.title) {
                                    app.iduanju.data.Catalog.rememberPreview(item.seriesId, item.title, item.cover)
                                    onOpenSeries(item.seriesId)
                                },
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                Modifier.fillMaxWidth().aspectRatio(aspect)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(c.glass)
                                    .border(0.6.dp, c.hairline, RoundedCornerShape(12.dp)),
                            ) {
                                if (item.cover.isNotEmpty()) {
                                    AsyncImage(item.cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                }
                                if (badge != null) {
                                    Text(
                                        badge,
                                        color = Color.White,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color.Black.copy(0.68f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            Text(
                                item.title,
                                color = c.text,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                lineHeight = 18.sp,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (meta.isNotEmpty()) {
                                Text(meta, color = c.secondary, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    repeat(cols - rowItems.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        } else {
            items.forEach { item ->
                Row(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.card)
                        .border(0.7.dp, c.hairline, RoundedCornerShape(14.dp))
                        .pressClick(0.985f, label = item.title) {
                            app.iduanju.data.Catalog.rememberPreview(item.seriesId, item.title, item.cover)
                            onOpenSeries(item.seriesId)
                        }
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (item.cover.isNotEmpty()) {
                        Box(Modifier.size(136.dp, 80.dp).clip(RoundedCornerShape(10.dp)).background(c.glass)) {
                            AsyncImage(item.cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(item.title, color = c.text, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val meta = item.subtitle?.takeIf { it.isNotBlank() } ?: item.tags.take(2).joinToString(" · ")
                        if (meta.isNotEmpty()) {
                            Text(meta, color = c.secondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        when {
            loadingMore -> Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassSpinner(size = 16.dp, stroke = 2.dp)
                Text("正在加载更多…", color = c.secondary, fontSize = 12.5.sp)
            }
            loadError != null && hasMore -> Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                Text(
                    "$loadError · 点击重试",
                    color = c.secondary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(CircleShape).background(c.glass)
                        .pressClick(label = "重试加载更多") { onLoadMore() }
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
            hasMore -> Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                Text(
                    "加载更多",
                    color = c.accent,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(CircleShape).background(c.accentSoft)
                        .pressClick(label = "加载更多") { onLoadMore() }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            items.size > 24 -> Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                Text("已加载全部 ${items.size} 部", color = c.tertiary, fontSize = 12.sp)
            }
        }
    }
}

private sealed interface RichBlockRenderItem {
    val key: String
    data class Single(val block: HGDetailBlock) : RichBlockRenderItem { override val key: String get() = block.id }
    data class VideoGroup(override val key: String, val variants: List<HGDetailBlock.Video>) : RichBlockRenderItem
}

private fun groupRichBlocks(blocks: List<HGDetailBlock>): List<RichBlockRenderItem> {
    val out = ArrayList<RichBlockRenderItem>()
    var i = 0
    while (i < blocks.size) {
        val blk = blocks[i]
        if (blk is HGDetailBlock.Video) {
            val group = mutableListOf(blk)
            var j = i + 1
            while (j < blocks.size) {
                val next = blocks[j]
                if (next is HGDetailBlock.Video && next.poster == blk.poster) {
                    group += next
                    j++
                } else break
            }
            out += RichBlockRenderItem.VideoGroup("vg-${blk.id}", group)
            i = j
        } else {
            out += RichBlockRenderItem.Single(blk)
            i++
        }
    }
    return out
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun RichDetailBlocksSection(
    blocks: List<HGDetailBlock>,
    fallbackTitle: String,
    fallbackPoster: String,
    sourceName: String,
    horizontalPadding: Dp,
    onPlay: (String, Int) -> Unit,
) {
    val c = IdjThemeColors
    var lightboxUrl by remember { mutableStateOf<String?>(null) }
    var activePlayerId by remember { mutableStateOf<String?>(null) }
    val renderItems = remember(blocks) { groupRichBlocks(blocks) }
    val galleryImages = remember(blocks) { blocks.filterIsInstance<HGDetailBlock.Image>().map { it.url } }

    DisposableEffect(Unit) {
        onDispose { activePlayerId = null }
    }

    Column(
        Modifier.fillMaxWidth().padding(horizontal = horizontalPadding).padding(top = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        renderItems.forEach { item ->
            when (item) {
                is RichBlockRenderItem.VideoGroup -> {
                    InlineBlockVideoPlayer(
                        groupId = item.key,
                        variants = item.variants,
                        fallbackTitle = fallbackTitle,
                        fallbackPoster = fallbackPoster,
                        sourceName = sourceName,
                        activePlayerId = activePlayerId,
                        onActivate = { activePlayerId = it },
                        onFullscreen = { v ->
                            activePlayerId = null
                            val poster = v.poster ?: fallbackPoster
                            val clipTitle = v.caption?.takeIf { it.isNotBlank() } ?: fallbackTitle
                            val kind = if (v.format.equals("hls", ignoreCase = true) || v.url.contains(".m3u8", ignoreCase = true)) {
                                HGStreamKind.hls
                            } else {
                                HGStreamKind.mp4Clear
                            }
                            val st = HGStream(
                                streamId = v.id,
                                quality = v.format.uppercase(),
                                url = v.url,
                                kind = kind,
                                headers = v.headers,
                                format = v.format,
                                lan = false,
                            )
                            val directSid = app.iduanju.data.Catalog.registerDirectVideo(
                                title = clipTitle,
                                cover = poster,
                                source = sourceName,
                                stream = st,
                            )
                            onPlay(directSid, 1)
                        },
                    )
                }
                is RichBlockRenderItem.Single -> when (val block = item.block) {
                    is HGDetailBlock.Text -> {
                        Text(
                            text = block.text,
                            color = if (block.heading) c.text else c.secondary,
                            fontSize = if (block.heading) 18.sp else 15.sp,
                            fontWeight = if (block.heading) FontWeight.Bold else FontWeight.Normal,
                            lineHeight = if (block.heading) 24.sp else 23.sp,
                            modifier = Modifier.fillMaxWidth().padding(top = if (block.heading) 6.dp else 0.dp),
                        )
                    }
                    is HGDetailBlock.Image -> {
                        val context = LocalContext.current
                        var imageAspectRatio by remember(block.url) { mutableFloatStateOf(1f) }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            BoxWithConstraints(
                                Modifier.fillMaxWidth().aspectRatio(imageAspectRatio)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(c.glass)
                                    .border(0.6.dp, c.hairline, RoundedCornerShape(12.dp))
                                    .pressClick(0.99f, label = block.caption ?: "查看大图") { lightboxUrl = block.url },
                            ) {
                                val widthPx = with(LocalDensity.current) { maxWidth.roundToPx() }.coerceAtLeast(1)
                                val request = remember(context, block.url, widthPx) {
                                    ImageRequest.Builder(context).data(block.url)
                                        .size(Size(Dimension.Pixels(widthPx), Dimension.Undefined))
                                        .scale(Scale.FIT)
                                        .build()
                                }
                                AsyncImage(
                                    request, block.caption, Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                                    onSuccess = { state ->
                                        val size = state.painter.intrinsicSize
                                        if (size.width > 0f && size.height > 0f) {
                                            val ratio = size.width / size.height
                                            if (ratio.isFinite() && ratio > 0f) imageAspectRatio = ratio
                                        }
                                    },
                                )
                            }
                            if (!block.caption.isNullOrBlank()) {
                                Text(block.caption!!, color = c.tertiary, fontSize = 12.sp)
                            }
                        }
                    }
                    is HGDetailBlock.Audio -> {
                        InlineBlockAudioPlayer(
                            block = block,
                            activePlayerId = activePlayerId,
                            onActivate = { activePlayerId = it },
                        )
                    }
                    is HGDetailBlock.Video -> Unit
                }
            }
        }
    }

    val previewUrl = lightboxUrl
    if (previewUrl != null) {
        val pages = if (galleryImages.isNotEmpty()) galleryImages else listOf(previewUrl)
        val initialPage = pages.indexOf(previewUrl).coerceAtLeast(0)
        val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { pages.size })
        Dialog(
            onDismissRequest = { lightboxUrl = null },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(Modifier.fillMaxSize().background(Color.Black)) {
                HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { idx ->
                    Box(Modifier.fillMaxSize().clickable { lightboxUrl = null }) {
                        AsyncImage(pages[idx], null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(16.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (pages.size > 1) {
                        Text(
                            "${pagerState.currentPage + 1} / ${pages.size}",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clip(CircleShape).background(Color.Black.copy(0.60f)).padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    } else {
                        Spacer(Modifier.width(1.dp))
                    }
                    Box(
                        Modifier.size(40.dp)
                            .clip(CircleShape).background(Color.Black.copy(0.62f))
                            .pressClick(0.92f, label = "关闭预览") { lightboxUrl = null },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Close, null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

private fun formatInlineClock(sec: Long): String {
    val s = sec.coerceAtLeast(0L)
    val h = s / 3600
    val m = (s % 3600) / 60
    val r = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, r) else "%02d:%02d".format(m, r)
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun InlineBlockVideoPlayer(
    groupId: String,
    variants: List<HGDetailBlock.Video>,
    fallbackTitle: String,
    fallbackPoster: String,
    sourceName: String,
    activePlayerId: String?,
    onActivate: (String?) -> Unit,
    onFullscreen: (HGDetailBlock.Video) -> Unit,
) {
    val c = IdjThemeColors
    val context = LocalContext.current
    var selectedIdx by remember(groupId) { mutableIntStateOf(0) }
    val current = variants[selectedIdx.coerceIn(0, (variants.size - 1).coerceAtLeast(0))]
    val isActive = activePlayerId == groupId
    var isPlaying by remember(groupId) { mutableStateOf(false) }
    var isMuted by remember(groupId) { mutableStateOf(false) }
    var isBuffering by remember(groupId) { mutableStateOf(false) }
    var posMs by remember(groupId) { mutableLongStateOf(0L) }
    var durMs by remember(groupId) { mutableLongStateOf(0L) }
    var showControls by remember(groupId) { mutableStateOf(true) }
    var errorMsg by remember(groupId) { mutableStateOf<String?>(null) }

    val exoPlayer = remember(isActive, current.url) {
        if (!isActive) null else {
            val httpFactory = OkHttpDataSource.Factory(PlayerHttp.client(lan = false, targetUrl = current.url))
                .setDefaultRequestProperties(PlayerHttp.safe(current.headers))
            ExoPlayer.Builder(context)
                .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
                .build().apply {
                    val isHls = current.format.equals("hls", ignoreCase = true) || current.url.contains(".m3u8", ignoreCase = true)
                    val mb = MediaItem.Builder().setUri(current.url)
                    if (isHls) mb.setMimeType(MimeTypes.APPLICATION_M3U8)
                    setMediaItem(mb.build())
                    volume = if (isMuted) 0f else 1f
                    playWhenReady = true
                    prepare()
                }
        }
    }

    DisposableEffect(exoPlayer) {
        if (exoPlayer == null) {
            isPlaying = false; isBuffering = false; posMs = 0L; durMs = 0L; errorMsg = null
            onDispose {}
        } else {
            val listener = object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
                override fun onPlaybackStateChanged(state: Int) {
                    isBuffering = state == Player.STATE_BUFFERING
                    if (state == Player.STATE_READY && exoPlayer.duration > 0) durMs = exoPlayer.duration
                }
                override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                    errorMsg = error.localizedMessage ?: "无法播放，可尝试切换线路或全屏播放"
                    isBuffering = false
                }
            }
            exoPlayer.addListener(listener)
            onDispose {
                exoPlayer.removeListener(listener)
                exoPlayer.release()
            }
        }
    }

    LaunchedEffect(exoPlayer, isActive) {
        while (exoPlayer != null && isActive) {
            posMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            if (exoPlayer.duration > 0) durMs = exoPlayer.duration
            kotlinx.coroutines.delay(400)
        }
    }

    val poster = current.poster ?: fallbackPoster
    val clipTitle = current.caption?.takeIf { it.isNotBlank() } ?: fallbackTitle

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.Black)
                .border(0.8.dp, c.hairline, RoundedCornerShape(14.dp)),
        ) {
            if (isActive && exoPlayer != null) {
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            useController = false
                            player = exoPlayer
                        }
                    },
                    update = { it.player = exoPlayer },
                    modifier = Modifier.fillMaxSize().clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { showControls = !showControls },
                )
                if (isBuffering) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.5.dp, modifier = Modifier.align(Alignment.Center).size(32.dp))
                }
                if (errorMsg != null) {
                    Column(
                        Modifier.align(Alignment.Center).padding(14.dp)
                            .clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(0.72f)).padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(errorMsg!!, color = Color.White, fontSize = 12.sp)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "重试", color = Color.Black, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clip(CircleShape).background(Color.White).clickable {
                                    errorMsg = null; exoPlayer.prepare(); exoPlayer.play()
                                }.padding(horizontal = 12.dp, vertical = 5.dp),
                            )
                            Text(
                                "全屏播放", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clip(CircleShape).background(Color.White.copy(0.22f)).clickable {
                                    onFullscreen(current)
                                }.padding(horizontal = 12.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
                if (showControls && errorMsg == null) {
                    Row(
                        Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            current.format.uppercase(), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(CircleShape).background(Color.Black.copy(0.56f)).padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(
                                Modifier.size(32.dp).clip(CircleShape).background(Color.Black.copy(0.52f)).clickable {
                                    isMuted = !isMuted
                                    exoPlayer.volume = if (isMuted) 0f else 1f
                                },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp, null, tint = Color.White, modifier = Modifier.size(16.dp))
                            }
                            Box(
                                Modifier.size(32.dp).clip(CircleShape).background(Color.Black.copy(0.52f)).clickable {
                                    onFullscreen(current)
                                },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(Icons.Filled.Fullscreen, null, tint = Color.White, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().align(Alignment.BottomCenter)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(0.75f))))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            Modifier.size(32.dp).clickable {
                                if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                        Text(formatInlineClock(posMs / 1000L), color = Color.White.copy(0.9f), fontSize = 11.sp)
                        Slider(
                            value = if (durMs > 0) (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f) else 0f,
                            onValueChange = { f ->
                                if (durMs > 0) {
                                    val target = (f * durMs).toLong()
                                    posMs = target
                                    exoPlayer.seekTo(target)
                                }
                            },
                            modifier = Modifier.weight(1f).height(24.dp),
                            colors = SliderDefaults.colors(thumbColor = c.accent, activeTrackColor = c.accent),
                        )
                        Text(formatInlineClock(durMs / 1000L), color = Color.White.copy(0.75f), fontSize = 11.sp)
                    }
                }
            } else {
                Box(
                    Modifier.fillMaxSize().pressClick(0.985f, label = clipTitle) { onActivate(groupId) },
                ) {
                    if (poster.isNotEmpty()) {
                        AsyncImage(poster, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(0.30f)))
                    Box(
                        Modifier.align(Alignment.Center).size(56.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(0.56f))
                            .border(1.dp, Color.White.copy(0.36f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(30.dp))
                    }
                    val badge = if (variants.size > 1) "${current.format.uppercase()} · ${variants.size} 线路" else current.format.uppercase()
                    Text(
                        badge,
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.align(Alignment.TopEnd).padding(10.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(0.62f))
                            .padding(horizontal = 8.dp, vertical = 3.5.dp),
                    )
                }
            }
        }
        if (variants.size > 1) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(variants) { idx, v ->
                    val on = idx == selectedIdx
                    val label = v.caption?.substringBefore("/")?.trim()?.takeIf { it.isNotEmpty() && it.length <= 14 }
                        ?: "${v.format.uppercase()} ${idx + 1}"
                    Text(
                        label,
                        color = if (on) c.onAccent else c.secondary,
                        fontSize = 12.sp,
                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                        modifier = Modifier.clip(CircleShape)
                            .background(if (on) c.accent else c.glass)
                            .clickable { selectedIdx = idx }
                            .padding(horizontal = 11.dp, vertical = 5.dp),
                    )
                }
            }
        } else if (!current.caption.isNullOrBlank()) {
            Text(current.caption!!, color = c.secondary, fontSize = 12.5.sp)
        }
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
private fun InlineBlockAudioPlayer(
    block: HGDetailBlock.Audio,
    activePlayerId: String?,
    onActivate: (String?) -> Unit,
) {
    val c = IdjThemeColors
    val context = LocalContext.current
    val isActive = activePlayerId == block.id
    var isPlaying by remember(block.id) { mutableStateOf(false) }
    var posMs by remember(block.id) { mutableLongStateOf(0L) }
    var durMs by remember(block.id) { mutableLongStateOf(0L) }

    val exoPlayer = remember(isActive, block.url) {
        if (!isActive) null else {
            val httpFactory = OkHttpDataSource.Factory(PlayerHttp.client(lan = false, targetUrl = block.url))
                .setDefaultRequestProperties(PlayerHttp.safe(block.headers))
            ExoPlayer.Builder(context)
                .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
                .build().apply {
                    setMediaItem(MediaItem.fromUri(block.url))
                    playWhenReady = true
                    prepare()
                }
        }
    }
    DisposableEffect(exoPlayer) {
        if (exoPlayer == null) {
            isPlaying = false; posMs = 0L; durMs = 0L
            onDispose {}
        } else {
            val l = object : Player.Listener {
                override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            }
            exoPlayer.addListener(l)
            onDispose { exoPlayer.removeListener(l); exoPlayer.release() }
        }
    }
    LaunchedEffect(exoPlayer, isActive) {
        while (exoPlayer != null && isActive) {
            posMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            if (exoPlayer.duration > 0) durMs = exoPlayer.duration
            kotlinx.coroutines.delay(400)
        }
    }

    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.card)
            .border(0.8.dp, c.hairline, RoundedCornerShape(16.dp)).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(c.accent).clickable {
                if (isActive && exoPlayer != null) {
                    if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                } else {
                    onActivate(block.id)
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (isActive && isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, tint = c.onAccent, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(block.caption?.takeIf { it.isNotBlank() } ?: "音频 · ${block.format.uppercase()}", color = c.text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(formatInlineClock(posMs / 1000L), color = c.tertiary, fontSize = 11.sp)
                Slider(
                    value = if (durMs > 0) (posMs.toFloat() / durMs.toFloat()).coerceIn(0f, 1f) else 0f,
                    onValueChange = { f ->
                        if (durMs > 0 && exoPlayer != null) {
                            val target = (f * durMs).toLong()
                            posMs = target
                            exoPlayer.seekTo(target)
                        }
                    },
                    modifier = Modifier.weight(1f).height(24.dp),
                    colors = SliderDefaults.colors(thumbColor = c.accent, activeTrackColor = c.accent),
                )
                Text(formatInlineClock(durMs / 1000L), color = c.tertiary, fontSize = 11.sp)
            }
        }
    }
}

@Stable
private class EpisodePickerState {
    var group by mutableIntStateOf(0)
    var reversed by mutableStateOf(false)
    var channelGroup by mutableStateOf<String?>(null)
}

/**
 * Two-stage Episode Section (matches redesigned iOS DramaDetailView):
 * - Single-episode long video with 1 line hides the redundant `[ 1 ]` grid.
 * - Multi-episode titles (>12 eps) display a crisp 2-row preview anchored near current resume episode + `全部 N 集 · 选集 ›`
 *   to open the full modal drawer, keeping 系列 & 演员 visible on the first screen.
 */
@Composable
private fun EpisodeSection(
    d: HGSeriesDetail,
    sid: String,
    resume: WatchProgress?,
    eps: List<HGEpisode>,
    lineIndex: Int,
    onLine: (Int) -> Unit,
    picker: EpisodePickerState,
    onPlay: (String, Int) -> Unit,
    onOpenAllEpisodes: () -> Unit,
    inset: Dp = 20.dp,
    epCols: Int = 6,
    groupSize: Int = 30,
) {
    if (d.isLive) { ChannelSection(eps, sid, resume, picker, onPlay, inset, epCols); return }
    if (d.lines.size > 1) {
        SectionHeader2("线路", "共 ${d.lines.size} 条", inset = inset, modifier = Modifier.padding(top = 20.dp))
        LazyRow(Modifier.padding(top = 10.dp), contentPadding = PaddingValues(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(d.lines, key = { i, l -> "$i:${l.id}" }) { i, l ->
                ToneChip(l.name.ifBlank { "线路 ${i + 1}" }, i == lineIndex, count = l.episodes.size, enabled = l.episodes.isNotEmpty()) { onLine(i) }
            }
        }
    }
    if (eps.isEmpty()) { EmptyState("暂无剧集", note = if (d.lines.size > 1) "可以换一条线路试试" else null); return }
    // Single-episode long video with a single line needs no `[ 1 ]` episode grid.
    if (eps.size <= 1 && d.lines.size <= 1) return

    val textual = remember(eps) { !sid.all { it.isDigit() } && EpisodeNames.textual(eps) }
    val displayCols = if (textual) textColumns(epCols) else epCols
    val previewCap = displayCols * 2
    val usePreviewDrawer = eps.size > previewCap
    val totalCount = if (textual) eps.size else maxOf(if (d.lines.size > 1) 0 else d.totalEps, eps.size)

    SectionHeader2(
        title = "选集",
        note = "共 $totalCount 集",
        inset = inset,
        modifier = Modifier.padding(top = 20.dp),
    ) {
        if (usePreviewDrawer) {
            MoreLink("全部选集", onClick = onOpenAllEpisodes)
        } else if (eps.size > 1) {
            MoreLink(if (picker.reversed) "倒序" else "正序", Icons.Rounded.SwapVert) { picker.reversed = !picker.reversed }
        }
    }

    val shownIndices = remember(eps.size, resume?.episodeIndex, previewCap, usePreviewDrawer, picker.reversed) {
        if (usePreviewDrawer) {
            val cur = (resume?.episodeIndex ?: 0).coerceIn(0, eps.lastIndex)
            val start = (cur / previewCap) * previewCap
            val end = minOf(start + previewCap, eps.size)
            (start until end).toList()
        } else {
            val all = eps.indices.toList()
            if (picker.reversed) all.reversed() else all
        }
    }

    androidx.compose.animation.AnimatedContent(shownIndices, label = "eps", transitionSpec = { fadeIn(DS.select()) togetherWith fadeOut(DS.select()) }) { list ->
        EpisodeRows(
            episodes = eps,
            range = list.filter { it in eps.indices },
            columns = displayCols,
            current = resume?.episodeIndex,
            textual = textual,
            modifier = Modifier.padding(horizontal = inset).padding(top = 10.dp),
        ) { i -> onPlay(sid, eps[i].ep) }
    }
}

/** Live lists opened from 收藏 / 历史: groups and channels, straight into the player. */
@Composable
private fun ChannelSection(channels: List<HGEpisode>, sid: String, resume: WatchProgress?, picker: EpisodePickerState, onPlay: (String, Int) -> Unit, inset: Dp, epCols: Int) {
    val groups = remember(channels) { channels.mapNotNull { it.page?.takeIf { p -> p.isNotBlank() } }.distinct() }
    val group = picker.channelGroup?.takeIf { it in groups } ?: resume?.let { channels.getOrNull(it.episodeIndex)?.page } ?: groups.firstOrNull()
    SectionHeader2("频道", "共 ${channels.size} 个", inset = inset, modifier = Modifier.padding(top = 20.dp))
    if (groups.size > 1) LazyRow(Modifier.padding(top = 10.dp), contentPadding = PaddingValues(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(groups, key = { it }) { name -> ToneChip(name, name == group, neutral = true, small = true) { picker.channelGroup = name } }
    }
    val shown = remember(channels, group) { channels.indices.filter { group == null || channels[it].page == group }.take(90) }
    EpisodeRows(channels, shown, textColumns(epCols), resume?.episodeIndex, textual = true, modifier = Modifier.padding(horizontal = inset).padding(top = 10.dp)) { i -> onPlay(sid, channels[i].ep) }
}

private fun episodeCountText(d: HGSeriesDetail): String = when {
    d.isLive -> "${d.episodes.size} 个频道"
    d.lines.size > 1 && d.episodes.size <= 1 -> "${d.lines.size} 条线路"
    d.episodes.size <= 1 && d.totalEps <= 1 -> ""
    else -> "全 ${maxOf(if (d.lines.size > 1) 0 else d.totalEps, d.episodes.size)} 集"
}

private fun clockText(seconds: Double): String {
    val s = seconds.toInt()
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.copyOnLongPress(text: String): Modifier {
    if (text.isEmpty()) return this
    val ctx = LocalContext.current
    val haptics = rememberHaptics()
    return combinedClickable(remember { MutableInteractionSource() }, null, onLongClickLabel = "复制剧名", onLongClick = {
        // 泛型 getSystemService(Class) 是 API 23 才有的，Android 5 上要用字符串版本
        (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager)?.setPrimaryClip(android.content.ClipData.newPlainText("title", text))
        haptics.longPress()
        GlassToast.show("已复制剧名")
    }, onClick = {})
}

private fun dramaSourceKey(seriesId: String): String = when {
    app.iduanju.core.plugin.PluginVideo.isPlugin(seriesId) -> "plugin:" + app.iduanju.core.plugin.PluginVideo.pluginId(seriesId).orEmpty()
    seriesId.startsWith("cms:") -> "cms:" + seriesId.removePrefix("cms:").substringBefore(":")
    else -> ""
}

private fun actorSearchRoute(name: String, seriesId: String): String {
    val src = dramaSourceKey(seriesId)
    return if (src.isNotEmpty()) "actorSearch/${android.net.Uri.encode(name)}?source=${android.net.Uri.encode(src)}"
    else "actorSearch/${android.net.Uri.encode(name)}"
}

@Composable
private fun CastShelf(cast: List<app.iduanju.core.hongguo.HGCelebrity>, seriesId: String = "", inset: Dp = 20.dp) {
    val c = IdjThemeColors
    val go = app.iduanju.ui.LocalNavigate.current
    val ia = IdjApp.instance
    val fallbackPid = remember(seriesId) { app.iduanju.core.plugin.PluginVideo.pluginId(seriesId) }
    SectionHeader2("演员", inset = inset, modifier = Modifier.padding(top = 24.dp))
    LazyRow(Modifier.padding(top = 12.dp), contentPadding = PaddingValues(horizontal = inset), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        itemsIndexed(cast, key = { i, p -> "$i:${p.id}" }) { _, p ->
            Column(
                Modifier
                    .width(64.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = p.id.isNotBlank() || p.name.isNotBlank()) {
                        val pid = p.pluginId?.takeIf { it.isNotBlank() } ?: fallbackPid
                        val canOpenPerson = p.id.isNotBlank() && !pid.isNullOrBlank() && ia.plugins.hasCapability(pid, "person")
                        if (canOpenPerson) {
                            go(
                                "actor/${android.net.Uri.encode(p.id)}" +
                                    "?name=${android.net.Uri.encode(p.name)}" +
                                    "&avatar=${android.net.Uri.encode(p.avatar)}" +
                                    "&role=${android.net.Uri.encode(p.role)}" +
                                    "&intro=${android.net.Uri.encode(p.intro)}" +
                                    "&pluginId=${android.net.Uri.encode(pid)}",
                            )
                        } else if (p.name.isNotBlank()) {
                            go(actorSearchRoute(p.name, seriesId))
                        }
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.size(56.dp).clip(CircleShape).background(Brush.linearGradient(listOf(c.accent.copy(0.5f), c.accentWarm.copy(0.5f)))), contentAlignment = Alignment.Center) {
                    Text(p.name.take(1), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    if (p.avatar.isNotEmpty()) AsyncImage(p.avatar, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
                Text(p.name, color = c.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
                if (p.role.isNotEmpty()) Text(p.role, color = c.secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Clean natural-ellipsis synopsis with explicit 展开 ▾ / 收起 ▴ toggle (no half-clipped CJK overlap). */
@Composable
private fun Intro(
    text: String,
    horizontalPadding: Dp = 20.dp,
    topPadding: Dp = 12.dp,
    collapsedLines: Int = 3,
) {
    val c = IdjThemeColors
    var open by remember { mutableStateOf(false) }
    var clamped by remember { mutableStateOf(false) }
    Column(
        Modifier.padding(horizontal = horizontalPadding).padding(top = topPadding).fillMaxWidth().animateContentSize(DS.panel())
            .clickable(remember { MutableInteractionSource() }, null, enabled = clamped || open) { open = !open },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text,
            color = c.secondary,
            fontSize = 14.sp,
            lineHeight = 22.sp,
            maxLines = if (open) Int.MAX_VALUE else collapsedLines,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!open) clamped = it.hasVisualOverflow },
        )
        if (clamped || open) {
            Row(Modifier.align(Alignment.End), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(if (open) "收起" else "展开", color = c.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Icon(
                    if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                    null,
                    Modifier.size(16.dp),
                    tint = c.accent,
                )
            }
        }
    }
}

@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    val c = IdjThemeColors
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = c.text, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.weight(1f))
        trailing?.invoke()
    }
}

@Composable
private fun RelatedShelf(
    items: List<HGSeries>,
    currentId: String,
    onOpen: (String) -> Unit,
    inset: Dp = 20.dp,
    cardWidth: Dp = 104.dp,
) {
    val c = IdjThemeColors
    val go = app.iduanju.ui.LocalNavigate.current
    val cardHeight = cardWidth * (4f / 3f)
    SectionHeader2("系列", "共 ${items.size} 季", inset = inset, modifier = Modifier.padding(top = 24.dp)) {
        MoreLink("搜全系列", Icons.Filled.Search) {
            val base = app.iduanju.core.hongguo.SeasonParser.parse(items.firstOrNull { it.seriesId == currentId }?.title ?: "").base
            if (base.isNotBlank()) go(actorSearchRoute(base, currentId))
        }
    }
    LazyRow(Modifier.padding(top = 12.dp), contentPadding = PaddingValues(start = inset, end = inset, top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(items.distinctBy { it.seriesId }, key = { it.seriesId }) { s ->
            val on = s.seriesId == currentId
            Column(Modifier.width(cardWidth).pressClick(0.97f, enabled = !on, label = s.title) { onOpen(s.seriesId) }) {
                Box(Modifier.size(cardWidth, cardHeight).then(if (on) Modifier.border(2.dp, c.accent, RoundedCornerShape(16.dp)).padding(4.dp) else Modifier)) {
                    PosterArt(s.cover, Modifier.fillMaxSize(), corner = 12.dp)
                    if (on) Box(Modifier.padding(6.dp).height(18.dp).clip(RoundedCornerShape(5.dp)).background(c.accent).padding(horizontal = 6.dp), contentAlignment = Alignment.Center) {
                        Text("当前", color = c.onAccent, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Text(s.title, color = c.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 8.dp))
                val seasonLabel = app.iduanju.core.hongguo.SeasonParser.label(s, items)
                val sub = listOfNotNull(seasonLabel, if (s.episodeCount > 0) "${s.episodeCount} 集" else null).joinToString(" · ")
                if (sub.isNotEmpty()) Text(sub, color = c.secondary, fontSize = 11.sp, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}

private data class SwitchSourceCandidate(
    val sourceKey: String,
    val sourceLabel: String,
    val series: HGSeries,
    val tier: Int,
)

internal fun sourceKeyOfSid(sid: String): String = when {
    sid.startsWith("plugin:") -> {
        val pid = app.iduanju.core.plugin.PluginVideo.pluginId(sid)
        if (pid != null) "plugin:$pid" else sid
    }
    sid.startsWith("cms:") -> "cms:" + sid.removePrefix("cms:").substringBefore(':')
    sid.startsWith("tvb:") -> "tvb:" + sid.removePrefix("tvb:").substringBefore(':')
    sid.startsWith("hg:") -> "huangguo"
    sid.all { it.isDigit() } && sid.isNotEmpty() -> "hongguo"
    else -> sid
}

internal fun mergeSwitchableSources(
    currentSid: String,
    pluginSources: List<Pair<String, String>>,
    cmsSources: List<Pair<String, String>>,
    tvboxSources: List<Pair<String, String>>,
): List<Pair<String, String>> {
    val curKey = sourceKeyOfSid(currentSid)
    val seen = HashSet<String>()
    val out = ArrayList<Pair<String, String>>(pluginSources.size)
    for (entry in pluginSources) {
        if (entry.first != curKey && seen.add(entry.first)) {
            out += entry
    val out = ArrayList<Pair<String, String>>(pluginSources.size + cmsSources.size + tvboxSources.size)
    for (group in listOf(pluginSources, cmsSources, tvboxSources)) {
        for (entry in group) {
            if (entry.first != curKey && seen.add(entry.first)) {
                out += entry
            }
        }
    }
    return out
}

private fun collectSwitchableSources(ia: IdjApp, currentSid: String): List<Pair<String, String>> {
    val adult = ia.settings.adultUnlocked
    val adult = ia.cms.adultUnlocked
    val st = ia.settings
    val pluginSources = ia.plugins.visible(adult)
        .filter { app.iduanju.plugin.PluginStore.isVodType(it.type) }
        .map { p ->
            val k = "plugin:${p.id}"
            k to st.displayLabel(k, p.name)
        }
    return mergeSwitchableSources(currentSid, pluginSources)
    val cmsSources = if (st.enableCMS) {
        ia.cms.visibleSites.map { s ->
            val k = "cms:${s.key}"
            k to st.displayLabel(k, s.name)
        }
    } else {
        emptyList()
    }
    val tvboxSources = ia.tvbox.activeRepo?.let { repo ->
        ia.tvbox.visibleSites(repo, adult)
            .filter {
                it.site.searchable &&
                    it.site.kind != app.iduanju.core.tvbox.SiteKind.Unsupported &&
                    (!it.site.kind.isCode || repo.trusted)
            }
            .map { ref -> "tvb:${ref.uid}" to ref.site.name }
    }.orEmpty()
    return mergeSwitchableSources(currentSid, pluginSources, cmsSources, tvboxSources)
}

@Composable
private fun SwitchSourceSheet(
    currentSid: String,
    currentSourceName: String,
    currentTitle: String,
    currentEpCount: Int,
    sources: List<Pair<String, String>>,
    onDismiss: () -> Unit,
    onSelect: (SwitchSourceCandidate) -> Unit,
) {
    val c = IdjThemeColors
    val ia = IdjApp.instance
    var loading by remember(currentSid, currentTitle) { mutableStateOf(true) }
    var searchedCount by remember(currentSid, currentTitle) { mutableIntStateOf(0) }
    var candidates by remember(currentSid, currentTitle) { mutableStateOf<List<SwitchSourceCandidate>>(emptyList()) }

    LaunchedEffect(currentSid, currentTitle, sources) {
        val q = currentTitle.trim()
        if (q.isEmpty() || sources.isEmpty()) {
            loading = false
            candidates = emptyList()
            return@LaunchedEffect
        }
        loading = true
        searchedCount = 0
        val collected = java.util.Collections.synchronizedList(ArrayList<SwitchSourceCandidate>())
        val seen = java.util.Collections.synchronizedSet(HashSet<String>())

        withContext(Dispatchers.IO) {
            val searchLimit = Semaphore(8)
            coroutineScope {
                sources.forEach { (srcKey, srcLabel) ->
                    launch {
                        val items: List<HGSeries> = searchLimit.withPermit {
                            try {
                                withTimeoutOrNull(12_000L) {
                                    when {
                                        srcKey.startsWith("plugin:") -> ia.plugins.video(srcKey.removePrefix("plugin:")).search(q, 1, null).items
                                        srcKey.startsWith("cms:") -> ia.cms.site(srcKey.removePrefix("cms:"))?.let {
                                            app.iduanju.core.cms.MacCMS.search(it, q, 1).items
                                        }.orEmpty()
                                        srcKey.startsWith("tvb:") -> {
                                            val uid = srcKey.removePrefix("tvb:")
                                            ia.tvbox.engine.search(uid, q, 1).items
                                                .filter { !it.folder && it.action.isEmpty() }
                                                .map { v ->
                                                    HGSeries(
                                                        seriesId = v.sid,
                                                        title = v.title,
                                                        cover = v.cover,
                                                        subtitle = v.remark.ifEmpty { null },
                                                    )
                                                }
                                        }
                                        else -> emptyList()
                                    }
                                }.orEmpty()
                            } catch (e: CancellationException) {
                                currentCoroutineContext().ensureActive()
                                emptyList()
                            } catch (_: Throwable) {
                                emptyList()
                            }
                        }

                        for (it in items) {
                            if (it.seriesId != currentSid && seen.add(it.seriesId)) {
                                val tier = app.iduanju.core.util.SearchResultGrouper.switchSourceMatchTier(it.title, q)
                                if (tier <= 2) {
                                    collected += SwitchSourceCandidate(
                                        sourceKey = srcKey,
                                        sourceLabel = srcLabel,
                                        series = it,
                                        tier = tier,
                                    )
                                }
                            }
                        }
                        val snap = synchronized(collected) { collected.toList() }
                            .sortedWith(compareBy<SwitchSourceCandidate> { it.tier }.thenByDescending { it.series.episodeCount })
                        withContext(Dispatchers.Main) {
                            searchedCount += 1
                            candidates = snap
                        }
                    }
                }
            }
        }
        loading = false
    }

    val subText = if (loading) {
        "正在搜索其他片源（$searchedCount/${maxOf(sources.size, 1)}）…"
    } else {
        buildString {
            if (currentSourceName.isNotBlank()) append("当前：$currentSourceName · ")
            append("找到 ${candidates.size} 个候选片源")
        }
    }

    GlassBottomSheet(
        onDismissRequest = onDismiss,
        title = "换源",
        doneText = "关闭",
        scroll = true,
    ) {
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(subText, color = c.secondary, fontSize = 12.5.sp)

            if (loading && candidates.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = 36.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        GlassSpinner(size = 24.dp, stroke = 2.4.dp)
                        Text("正在并发搜索「$currentTitle」…", color = c.secondary, fontSize = 13.sp)
                    }
                }
            } else if (candidates.isEmpty()) {
                Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                    Text("已搜索 ${sources.size} 个已启用片源，未找到「$currentTitle」的相关片源", color = c.secondary, fontSize = 13.sp)
                }
            } else {
                candidates.forEach { cand ->
                    val item = cand.series
                    val extraEps = if (currentEpCount > 0 && item.episodeCount > currentEpCount) item.episodeCount - currentEpCount else 0
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(c.card)
                            .border(0.7.dp, c.cardBorder, RoundedCornerShape(14.dp))
                            .pressClick(0.98f, label = "${cand.sourceLabel} ${item.title}") { onSelect(cand) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        PosterArt(item.cover, Modifier.size(54.dp, 72.dp), corner = 10.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Box(
                                    Modifier.height(20.dp).clip(CircleShape).background(c.accentSoft).padding(horizontal = 7.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(cand.sourceLabel, color = c.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                                }
                                if (extraEps > 0) {
                                    Box(
                                        Modifier.height(20.dp).clip(CircleShape).background(c.accent).padding(horizontal = 7.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text("多 $extraEps 集", color = c.onAccent, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
                                    }
                                } else if (cand.tier == 0) {
                                    Box(
                                        Modifier.height(20.dp).clip(CircleShape).background(c.glass).padding(horizontal = 6.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text("同名", color = c.secondary, fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                            Text(item.title, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val meta = listOfNotNull(
                                if (item.episodeCount > 0) "共 ${item.episodeCount} 集" else null,
                                item.subtitle?.takeIf { it.isNotBlank() },
                                item.author?.takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                            if (meta.isNotEmpty()) {
                                Text(meta, color = c.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(18.dp), tint = c.tertiary)
                    }
                }
            }
        }
    }
}
