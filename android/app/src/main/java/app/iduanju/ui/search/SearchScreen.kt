package app.iduanju.ui.search

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NorthWest
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.iduanju.IdjApp
import app.iduanju.core.hongguo.HGRankGenre
import app.iduanju.core.hongguo.HGRankSub
import app.iduanju.core.hongguo.HGSeries
import app.iduanju.core.util.SearchResultGrouper
import app.iduanju.ui.components.*
import app.iduanju.ui.home.HomeFmt
import app.iduanju.ui.home.HomePosterCard
import app.iduanju.ui.theme.IdjThemeColors
import coil.compose.AsyncImage
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInHorizontally
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private object AndroidPinyinMatcher {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<String, String>>()
    private val transliterator by lazy {
        // ICU Transliterator 需要 API 29；低版本返回 null，由 tokens() 回落到原文字符串匹配
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return@lazy null
        runCatching { android.icu.text.Transliterator.getInstance("Han-Latin; Latin-ASCII") }.getOrNull()
    }

    /** ICU Transliterator 需要 API 29；低版本直接返回 null，由 tokens() 回落到原文字符串匹配。 */
    private fun transliterateLatin(text: String): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return runCatching { transliterator?.transliterate(text) }.getOrNull()
    }

    private fun tokens(text: String): Pair<String, String> {
        cache[text]?.let { return it }
        val latin = transliterateLatin(text)?.lowercase() ?: text.lowercase()
        val parts = latin.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        val res = parts.joinToString("") to parts.mapNotNull { it.firstOrNull() }.joinToString("")
        if (cache.size > 512) cache.clear()
        cache[text] = res
        return res
    }

    fun matches(name: String, rawId: String, query: String): Boolean {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return true
        if (name.lowercase().contains(q) || rawId.lowercase().contains(q)) return true
        val (full, initials) = tokens(name)
        return initials.contains(q) || full.contains(q)
    }
}

private object HotCache { var hot: List<HGSeries> = emptyList() }
internal fun clearSearchHotCache() { HotCache.hot = emptyList() }

/** 全站并发里单个源的时间预算：超时就放弃该源（以前每个插件默认 30s 超时，一个卡住整页都在等）。 */
private const val SOURCE_SEARCH_BUDGET_MS = 8_000L

/** Kept with the page: opening a drama and coming back shows the same query, source, results and scroll position. */
class SearchState : ViewModel() {
    val query = mutableStateOf("")
    val submitted = mutableStateOf("")
    val source = mutableStateOf("")
    val items = mutableStateListOf<HGSeries>()
    val itemSources = mutableStateMapOf<String, String>()
    val groupSameTitle = mutableStateOf(true)
    val cursor = mutableStateOf<String?>(null)
    val hasMore = mutableStateOf(false)
    val loading = mutableStateOf(false)
    val err = mutableStateOf<String?>(null)
    val verify = mutableStateOf<app.iduanju.core.util.VerificationRequiredException?>(null)
    val gen = mutableIntStateOf(0)
    val pageNo = mutableIntStateOf(1)
    /** 被相关性过滤隐藏掉的条数（全站并发里源返回的无关结果）。 */
    val hiddenCount = mutableStateOf(0)
    /** 全站并发流式进度：已返回源数 / 总源数。 */
    val progressDone = mutableStateOf(0)
    val progressTotal = mutableStateOf(0)
    val grid = LazyGridState()
    var started = false
}

/**
 * Unified standalone Search screen:
 * - Single top Liquid Glass search bar (`[←] [🔍 input ⊗] [搜索]`) — no duplicate bottom dock search bar.
 * - Multi-source selector strip (`红果` · `黄果` [18+] · `采集站` · `插件`) always visible under the bar when multiple
 *   sources are enabled, dynamically updating on 18+ / plugin / CMS changes.
 * - Clean 3-state body: Landing (历史搜索, 搜索发现, 搜索实时排行 as on iOS), Live Suggestions, Results.
 */
@Composable
fun SearchScreen(
    onOpenDetail: (String) -> Unit,
    initialQuery: String = "",
    initialSource: String = "",
    onBack: (() -> Unit)? = null,
) {
    val c = IdjThemeColors
    val metrics = LocalLayoutMetrics.current
    val ia = IdjApp.instance
    val lib = ia.library
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }

    val vm: SearchState = viewModel()
    val scope = vm.viewModelScope
    var query by vm.query
    var submitted by vm.submitted
    var hot by remember { mutableStateOf(HotCache.hot) }
    var hotErr by remember { mutableStateOf<String?>(null) }
    var seed by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }

    val items = vm.items
    var cursor by vm.cursor
    var hasMore by vm.hasMore
    var loading by vm.loading
    var err by vm.err
    var verify by vm.verify
    var searchGen by vm.gen
    var hiddenCount by vm.hiddenCount
    var progressDone by vm.progressDone
    var progressTotal by vm.progressTotal

    // Reactive multi-source list: enabled video/shortdrama/searchable-live plugins (zero built-in third-party sources)
    val sources by remember { derivedStateOf {
        val adult = ia.settings.adultUnlocked
        val st = ia.settings
        ia.plugins.visible(adult).filter {
            app.iduanju.plugin.PluginStore.isVodType(it.type) ||
                (it.type == "live" && ia.plugins.hasCapability(it.id, "search"))
        }
            .map { "plugin:" + it.id to st.displayLabel("plugin:" + it.id, it.name) } +
            if (st.enableCMS) ia.cms.visibleSites.map { "cms:" + it.key to st.displayLabel("cms:" + it.key, it.name) } else emptyList()
    } }

    var source by vm.source // "__all__" | "folder:<id>" | "plugin:<id>" | "cms:<key>"
    var groupSameTitle by vm.groupSameTitle
    var showSourcePicker by remember { mutableStateOf(false) }
    var pickedGroup by remember { mutableStateOf<SearchResultGrouper.Group?>(null) }
    val sourceLabelById = remember(sources) { sources.toMap() }
    LaunchedEffect(Unit) {
        val jumpFid = app.iduanju.ui.home.SearchFolderJump.folderId
        if (jumpFid != null) {
            app.iduanju.ui.home.SearchFolderJump.folderId = null
            source = "folder:$jumpFid"
        } else if (source.isEmpty() && initialSource.isEmpty() && sources.size > 1) {
            source = "__all__"
        }
    }
    var pageNo by vm.pageNo
    val currentSourceLabel = when {
        source == "__all__" -> "全站并发"
        source.startsWith("folder:") -> {
            val fid = source.removePrefix("folder:")
            ia.settings.homeFolders.firstOrNull { it.id == fid }?.let { "「${it.name}」组内" } ?: "分组片源"
        }
        else -> sources.firstOrNull { it.first == source }?.second ?: sources.firstOrNull()?.second ?: "片源"
    }
    val atMentionCandidates = remember(query, sources) {
        val trimmed = query.trimStart()
        if (trimmed.startsWith("@") && !trimmed.contains(" ")) {
            val kw = trimmed.drop(1)
            sources.filter { (id, name) -> AndroidPinyinMatcher.matches(name, id, kw) }.take(6)
        } else emptyList()
    }
    var liveSuggestions by remember { mutableStateOf<List<HGSeries>>(emptyList()) }

    LaunchedEffect(query, source, submitted) {
        val q = query.trim()
        if (q.isEmpty() || submitted.isNotEmpty() || !source.startsWith("plugin:")) {
            liveSuggestions = emptyList()
            return@LaunchedEffect
        }
        val pid = source.removePrefix("plugin:")
        if (!ia.plugins.hasCapability(pid, "suggestions")) {
            liveSuggestions = emptyList()
            return@LaunchedEffect
        }
        delay(220)
        liveSuggestions = withContext(Dispatchers.IO) {
            runCatching { ia.plugins.video(pid).suggestions(q, 10) }.getOrDefault(emptyList())
        }
    }

    suspend fun loadHot() {
        hotErr = null
        val candidates = ia.plugins.videoPlugins(ia.settings.adultUnlocked)
        val firstPlugin = candidates.firstOrNull { !it.adult && ia.plugins.hasCapability(it.id, "peopleRank") }
            ?: candidates.firstOrNull { !it.adult && app.iduanju.plugin.PluginStore.isVodType(it.type) }
            ?: candidates.firstOrNull { !it.adult }
            ?: candidates.firstOrNull()
        if (firstPlugin == null) {
            hot = emptyList()
            HotCache.hot = emptyList()
            return
        }
        try {
            hot = withContext(Dispatchers.IO) {
                val prov = ia.plugins.video(firstPlugin.id)
                val first = if (prov.categories.isEmpty()) prov.list("", 1) else null
                val hotCat = prov.categories.firstOrNull { it.id.contains("hot_search") }
                    ?: prov.categories.firstOrNull { it.isRank }
                if (hotCat != null) {
                    val p1 = prov.listBoard(hotCat.id, page = 1)
                    val out = p1.items.toMutableList()
                    if (out.size < 23 && p1.hasMore) {
                        runCatching {
                            prov.listBoard(hotCat.id, page = 2, offset = p1.nextOffset, sessionId = p1.sessionId, seenIds = out.map { it.seriesId })
                        }.getOrNull()?.let { p2 ->
                            val seen = out.mapTo(HashSet()) { it.seriesId }
                            out.addAll(p2.items.filter { seen.add(it.seriesId) })
                        }
                    }
                    out.take(23)
                } else {
                    (first ?: prov.list("", 1)).items.take(23)
                }
            }
            HotCache.hot = hot
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            hotErr = e.message ?: "加载失败"
        }
    }
    val uiScope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        if (initialQuery.isBlank() && !vm.started) {
            vm.started = true
            delay(80)
            runCatching { focusRequester.requestFocus(); keyboard?.show() }
        }
        if (hot.isEmpty()) loadHot()
    }

    fun loadMore(reset: Boolean) {
        if (loading && !reset) return
        val q = submitted
        if (q.isEmpty()) return
        val myGen = if (reset) ++searchGen else searchGen
        loading = true
        err = null
        verify = null
        if (reset) {
            hiddenCount = 0
            progressDone = 0
            progressTotal = 0
        }
        scope.launch {
            try {
                if (reset) pageNo = 1
                val reqPage = pageNo
                val resolvedSrc = when {
                    source == "__all__" || source.startsWith("folder:") -> source
                    sources.any { it.first == source } -> source
                    initialSource.isNotEmpty() && sources.any { it.first == initialSource } -> initialSource
                    sources.size > 1 -> "__all__"
                    else -> sources.firstOrNull()?.first.orEmpty()
                }
                if (resolvedSrc.isEmpty()) {
                    if (myGen == searchGen) { loading = false; hasMore = false }
                    return@launch
                }
                if (source != resolvedSrc) source = resolvedSrc
                val src = resolvedSrc
                suspend fun searchSingle(targetId: String): app.iduanju.core.hongguo.HGPage = when {
                    targetId == "hongguo" -> ia.hongguo.search(q, cursor = if (reset) null else cursor)
                    targetId == "huangguo" -> app.iduanju.core.hongguo.HGPage(ia.huangguo.search(q), false)
                    targetId.startsWith("cms:") -> ia.cms.site(targetId.removePrefix("cms:"))?.let {
                        app.iduanju.core.cms.MacCMS.search(it, q, reqPage)
                    } ?: app.iduanju.core.hongguo.HGPage(emptyList(), false)
                    else -> try {
                        ia.plugins.video(targetId.removePrefix("plugin:")).search(q, reqPage, if (reset && src != "__all__" && !src.startsWith("folder:")) null else cursor)
                    } catch (e: app.iduanju.core.plugin.PluginException) {
                        throw Exception(e.friendly)
                    }
                }

                if (src == "__all__" || src.startsWith("folder:")) {
                    val targets: List<String> = if (src.startsWith("folder:")) {
                        val fid = src.removePrefix("folder:")
                        val fKeys = ia.settings.homeFolders.firstOrNull { it.id == fid }?.sourceKeys?.toSet().orEmpty()
                        sources.map { it.first }.filter { it in fKeys }.ifEmpty { sources.take(6).map { it.first } }
                    } else {
                        val pinned = ia.settings.pinnedSearchSources.toSet()
                        sources.map { it.first }.sortedByDescending { it in pinned }.take(8)
                    }
                    if (reset) { items.clear(); vm.itemSources.clear() }
                    progressDone = 0
                    progressTotal = targets.size
                    // 逐源流式：谁先返回先追加（配合 SOURCE_SEARCH_BUDGET_MS 单源超时，不再等最慢的那个）
                    val ch = Channel<Pair<String, app.iduanju.core.hongguo.HGPage?>>(Channel.UNLIMITED)
                    val producer = launch(Dispatchers.IO) {
                        coroutineScope {
                            for (tid in targets) launch {
                                val pg = withTimeoutOrNull(SOURCE_SEARCH_BUDGET_MS) {
                                    try {
                                        searchSingle(tid)
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        null
                                    }
                                }
                                ch.trySend(tid to pg)
                            }
                        }
                        ch.close()
                    }
                    val acc = ArrayList<HGSeries>()
                    val seenIds = HashSet<String>()
                    while (true) {
                        val res = ch.receiveCatching()
                        val pair = res.getOrNull() ?: break
                        if (myGen != searchGen) { producer.cancel(); return@launch }
                        val tid = pair.first
                        val pg = pair.second
                        progressDone += 1
                        if (pg != null && pg.items.isNotEmpty()) {
                            for (s in pg.items) if (seenIds.add(s.seriesId)) {
                                vm.itemSources[s.seriesId] = tid
                                acc += s
                            }
                            val (kept, dropped) = SearchResultGrouper.partitionRelevant(acc, q)
                            hiddenCount = dropped
                            val ranked = SearchResultGrouper.rankByQuery(kept, q)
                            items.clear()
                            items.addAll(ranked)
                        }
                    }
                    // 全站并发没有统一游标：只展示各源第一页的合并结果，不再滚动自动重搜（那是「越滚越等」的来源）。
                    cursor = null
                    hasMore = false
                } else {
                    val single = withContext(Dispatchers.IO) { searchSingle(src) }
                    val pageItems = if (reset) {
                        val (kept, dropped) = SearchResultGrouper.partitionRelevant(single.items, q)
                        hiddenCount = dropped
                        SearchResultGrouper.rankByQuery(kept, q)
                    } else single.items
                    if (myGen != searchGen) return@launch
                    if (reset) { items.clear(); vm.itemSources.clear() }
                    for (s in pageItems) vm.itemSources[s.seriesId] = src
                    val seen = items.mapTo(HashSet()) { it.seriesId }
                    items.addAll(pageItems.filter { seen.add(it.seriesId) })
                    cursor = single.nextCursor
                    hasMore = single.hasMore && single.items.isNotEmpty()
                }
                pageNo = reqPage + 1
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: app.iduanju.core.util.VerificationRequiredException) {
                if (myGen == searchGen) { verify = e; err = "需要验证" }
            } catch (e: Exception) {
                if (myGen == searchGen) err = e.message ?: "搜索失败"
            } finally {
                if (myGen == searchGen) loading = false
            }
        }
    }

    LaunchedEffect(sources, initialSource) {
        val validSpecial = source == "__all__" || (source.startsWith("folder:") && ia.settings.homeFolders.any { "folder:${it.id}" == source })
        if (sources.isNotEmpty() && !validSpecial && sources.none { it.first == source }) {
            source = initialSource.takeIf { s -> s.isNotEmpty() && sources.any { it.first == s } }
                ?: if (sources.size > 1) "__all__" else sources.first().first
            cursor = null
            items.clear()
            if (submitted.isNotEmpty()) loadMore(true)
        }
        if (hot.isEmpty() && sources.isNotEmpty()) loadHot()
    }

    fun submit(q0: String = query) {
        var q = q0.trim()
        if (q.isEmpty()) return
        if (q.startsWith("@") && q.contains(" ")) {
            val sp = q.indexOf(' ')
            val tok = q.substring(1, sp).trim()
            val rest = q.substring(sp + 1).trim()
            if (tok.isNotEmpty() && rest.isNotEmpty()) {
                val matched = sources.firstOrNull { (id, name) -> AndroidPinyinMatcher.matches(name, id, tok) }
                if (matched != null) {
                    source = matched.first
                    q = rest
                }
            }
        }
        val validSpecial = source == "__all__" || source.startsWith("folder:")
        if (source.isEmpty() || (!validSpecial && sources.none { it.first == source })) {
            source = initialSource.takeIf { s -> s.isNotEmpty() && sources.any { it.first == s } }
                ?: if (sources.size > 1) "__all__" else sources.firstOrNull()?.first.orEmpty()
        }
        focusManager.clearFocus()
        keyboard?.hide()
        query = q
        lib.addSearch(q)
        submitted = q
        cursor = null
        items.clear()
        vm.grid.requestScrollToItem(0)
        loadMore(true)
    }

    fun clearQuery() {
        searchGen++
        loading = false
        query = ""
        submitted = ""
        cursor = null
        err = null
        verify = null
        items.clear()
    }

    LaunchedEffect(initialQuery, initialSource, sources) {
        val q = initialQuery.trim()
        if (q.isNotBlank() && !vm.started && sources.isNotEmpty()) {
            vm.started = true
            if (initialSource.isNotEmpty() && sources.any { it.first == initialSource }) {
                source = initialSource
            } else if (source.isEmpty() || sources.none { it.first == source }) {
                source = sources.first().first
            }
            submit(q)
        }
    }

    BackHandler(enabled = submitted.isNotEmpty()) {
        clearQuery()
    }

    val bgColor = c.bg
    val reduceMotion = LocalReduceMotion.current
    val searchBackdrop = rememberGlassBackdrop(bgColor)
    val cancelRevealed = remember { MutableTransitionState(false).apply { targetState = true } }
    LaunchedEffect(Unit) {
        if (initialQuery.isEmpty() && submitted.isEmpty()) {
            kotlinx.coroutines.delay(if (reduceMotion) 40L else 120L)
            runCatching {
                focusRequester.requestFocus()
                keyboard?.show()
            }
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            focusManager.clearFocus(force = true)
            keyboard?.hide()
        }
    }
    val density = LocalDensity.current
    var topBarH by remember { mutableStateOf(58.dp) }
    // The keyboard is handled by imePadding (layout phase); reading its inset here would recompose every frame.
    val bottomPad = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp
    val cols = metrics.posterCols
    val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }
    val openFromList: (String) -> Unit = { sid ->
        focusManager.clearFocus()
        keyboard?.hide()
        onOpenDetail(sid)
    }

    Box(Modifier.fillMaxSize().background(c.bg).statusBarsPadding()) {
        // Content layer recorded into backdrop for floating Liquid Glass header
        Box(Modifier.fillMaxSize().glassBackdropSource(searchBackdrop, bgColor).imePadding()) {
            when {
                sources.isEmpty() -> {
                    val go = app.iduanju.ui.LocalNavigate.current
                    Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            EmptyState("暂未安装片源插件", note = "请先前往「我的 → 插件」安装视频或短剧插件后再进行搜索。", icon = Icons.Filled.Search)
                            GlassButton("前往插件管理") { go("plugins") }
                        }
                    }
                }
                submitted.isNotEmpty() -> {
                    val grid = vm.grid
                    val isMultiSource = source == "__all__" || source.startsWith("folder:")
                    val pinnedSet = ia.settings.pinnedSearchSources.toSet()
                    val groups = remember(items.toList(), isMultiSource, groupSameTitle, pinnedSet) {
                        if (isMultiSource && groupSameTitle) {
                            SearchResultGrouper.group(
                                items = items.toList(),
                                sourceOf = { vm.itemSources[it.seriesId] ?: SearchResultGrouper.inferSourceId(it.seriesId) },
                                pinnedSourceIds = pinnedSet,
                                query = submitted,
                            )
                        } else emptyList()
                    }
                    val renderedCount = if (isMultiSource && groupSameTitle) groups.size else items.size
                    LaunchedEffect(grid, renderedCount) {
                        snapshotFlow { grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
                            if (hasMore && !loading && renderedCount > 0 && last >= renderedCount - 4) loadMore(false)
                        }
                    }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(cols),
                        modifier = Modifier.fillMaxSize(),
                        state = grid,
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = topBarH + 8.dp, bottom = bottomPad),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (isMultiSource && items.isNotEmpty()) {
                            item("group_header", full, "group_header") {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        buildString {
                                            append(if (groupSameTitle) "已聚合 ${groups.size} 部（共 ${items.size} 条）" else "平铺显示 · 共 ${items.size} 条")
                                            if (hiddenCount > 0) append(" · 已隐藏 $hiddenCount 条不相关")
                                            if (loading && progressTotal > 0 && progressDone < progressTotal) {
                                                append(" · 已返回 $progressDone/$progressTotal 源")
                                            }
                                        },
                                        color = c.secondary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    OptionChip(
                                        if (groupSameTitle) "同名聚合" else "平铺显示",
                                        selected = groupSameTitle,
                                        minHeight = 30.dp,
                                    ) { groupSameTitle = !groupSameTitle }
                                }
                            }
                        }
                        if (isMultiSource && groupSameTitle) {
                            items(groups, key = { "grp|" + it.key }, contentType = { "poster" }) { g ->
                                val primarySrcId = vm.itemSources[g.primary.seriesId] ?: SearchResultGrouper.inferSourceId(g.primary.seriesId)
                                val badgeLabel = if (g.sourceCount > 1) "${g.sourceCount} 源" else (sourceLabelById[primarySrcId] ?: "")
                                Box(Modifier.animateItem()) {
                                    GroupedSearchPosterCard(
                                        series = g.primary,
                                        badgeLabel = badgeLabel,
                                        isMulti = g.sourceCount > 1,
                                        onClick = {
                                            if (g.sourceCount > 1) {
                                                pickedGroup = g
                                            } else {
                                                app.iduanju.data.Catalog.rememberPreview(g.primary.seriesId, g.primary.title, g.primary.cover)
                                                openFromList(g.primary.seriesId)
                                            }
                                        },
                                    )
                                }
                            }
                        } else {
                            items(items, key = { it.seriesId + "|" + it.title }, contentType = { "poster" }) { s ->
                                Box(Modifier.animateItem()) { HomePosterCard(s, openFromList) }
                            }
                        }
                        val v = verify
                        if (items.isEmpty()) when {
                            loading -> items(cols * 3, key = { "skeleton$it" }, contentType = { "skeleton" }) { PosterSkeleton() }
                            v != null -> item("state", full, "state") { app.iduanju.huangguo.VerifyRequiredState(v) { loadMore(true) } }
                            err != null -> item("state", full, "state") { ErrorState("加载失败", note = err) { loadMore(true) } }
                            else -> item("state", full, "state") {
                                EmptyState("无搜索结果", icon = Icons.Filled.Search,
                                    note = if (hiddenCount > 0) {
                                        "没有找到与“$submitted”相关的内容，已隐藏 $hiddenCount 条不相关结果（可切换上方片源重试）"
                                    } else {
                                        "没有找到与“$submitted”相关的内容" + if (sources.size > 1) "，可点击上方片源标签切换其他站源检索" else ""
                                    })
                            }
                        } else item("footer", full, "footer") {
                            Box(Modifier.fillMaxWidth().padding(8.dp), contentAlignment = Alignment.Center) {
                                when {
                                    loading -> Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        GlassSpinner(size = 24.dp)
                                        if (progressTotal > 0 && progressDone < progressTotal) {
                                            Text("已返回 $progressDone/$progressTotal 源…", color = c.tertiary, fontSize = 12.sp)
                                        }
                                    }
                                    v != null -> app.iduanju.huangguo.VerifyRequiredState(v) { loadMore(false) }
                                    err != null -> GlassTextButton("$err · 点击重试", fontSize = 13.sp) { loadMore(false) }
                                    !hasMore -> Text("没有更多了", color = c.tertiary, fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }

                else -> {
                    val typing = query.isNotBlank()
                    val historySnapshot = lib.searchHistory.toList()
                    Crossfade(targetState = typing, animationSpec = Motion.fade(), label = "searchLandingOrSuggest") { isTyping ->
                        if (isTyping) {
                            SearchSuggestionsList(
                                query = query.trim(),
                                sourceLabel = currentSourceLabel,
                                history = historySnapshot,
                                liveSuggestions = liveSuggestions,
                                hot = hot,
                                topPadding = topBarH,
                                bottomPadding = bottomPad,
                                onSubmit = { submit(it) },
                                onFill = { query = it },
                                onOpenDetail = openFromList,
                            )
                        } else {
                            SearchLandingContent(
                                history = historySnapshot,
                                editing = editing,
                                onEditToggle = { editing = it },
                                onClearHistory = { lib.clearSearch(); editing = false },
                                onRemoveHistory = {
                                    lib.removeSearch(it)
                                    if (lib.searchHistory.isEmpty()) editing = false
                                },
                                hot = hot,
                                hotErr = hotErr,
                                seed = seed,
                                onRefreshSeed = { seed++ },
                                onRetryHot = { uiScope.launch { loadHot() } },
                                topPadding = topBarH,
                                bottomPadding = bottomPad,
                                onPick = { submit(it) },
                                onOpenDetail = openFromList,
                            )
                        }
                    }
                }
            }
        }

        // Subtle gradient scrim beneath floating header
        Box(
            Modifier
                .fillMaxWidth()
                .height(topBarH + 14.dp)
                .background(remember(c.bg) {
                    Brush.verticalGradient(
                        0f to c.bg.copy(alpha = 0.96f),
                        0.72f to c.bg.copy(alpha = 0.80f),
                        1f to c.bg.copy(alpha = 0f),
                    )
                }),
        )

        // Unified Top Header: Search Input Capsule + Multi-Source Selector Strip
        Column(
            Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {}
                .onSizeChanged { topBarH = with(density) { it.height.toDp() } },
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp)
                    .padding(top = 6.dp, bottom = if (sources.size > 1) 6.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (onBack != null) {
                    AnimatedVisibility(
                        visibleState = cancelRevealed,
                        enter = if (reduceMotion) fadeIn(tween(Motion.REDUCED_FADE))
                        else slideInHorizontally(tween(Motion.MENU_DRAWER, easing = Motion.ContinuityEase)) { -it / 2 } +
                            Motion.incomingFade(Motion.MENU_DRAWER),
                    ) {
                        GlassIconButton(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            "返回",
                            backdrop = searchBackdrop,
                            size = 44.dp,
                            iconSize = 20.dp,
                            onClick = {
                                focusManager.clearFocus()
                                keyboard?.hide()
                                onBack()
                            },
                        )
                    }
                }

                Row(
                    Modifier
                        .weight(1f)
                        .continuitySharedBounds(
                            key = "search-bar-capsule",
                            durationMs = Motion.MENU_DRAWER,
                        )
                        .glassSurface(RoundedCornerShape(50), backdrop = searchBackdrop, shadowRadius = 8.dp)
                        .heightIn(min = 44.dp)
                        .padding(start = 14.dp, end = if (query.isEmpty()) 14.dp else 0.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Search, null, tint = c.secondary, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text(
                                if (sources.size > 1) "搜索 $currentSourceLabel（共 ${sources.size} 个片源）" else "搜索短剧 / 演员",
                                color = c.secondary,
                                fontSize = 15.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = {
                                query = it
                                if (it.isEmpty() && submitted.isNotEmpty()) clearQuery()
                            },
                            singleLine = true,
                            textStyle = TextStyle(color = c.text, fontSize = 15.sp),
                            cursorBrush = SolidColor(c.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { submit() }),
                            modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).semantics { contentDescription = "搜索" },
                        )
                    }
                    if (query.isNotEmpty()) PlainIconButton(Icons.Filled.Cancel, "清除", tint = c.secondary, iconSize = 18.dp) { clearQuery() }
                }

                val hasDraftChange = query.trim().isNotEmpty() && query.trim() != submitted
                AnimatedVisibility(
                    visibleState = cancelRevealed,
                    enter = if (reduceMotion) fadeIn(tween(Motion.REDUCED_FADE))
                    else slideInHorizontally(tween(Motion.MENU_DRAWER, easing = Motion.ContinuityEase)) { it / 2 } +
                        Motion.incomingFade(Motion.MENU_DRAWER),
                ) {
                    if (submitted.isNotEmpty() && !hasDraftChange) GlassButton("重置", Modifier.heightIn(min = 40.dp), ButtonTone.Glass, ButtonSize.Small) { clearQuery() }
                    else if (query.trim().isEmpty() && onBack != null) GlassButton("取消", Modifier.heightIn(min = 40.dp), ButtonTone.Glass, ButtonSize.Small) {
                        focusManager.clearFocus()
                        keyboard?.hide()
                        onBack()
                    }
                    else GlassButton("搜索", Modifier.heightIn(min = 40.dp), size = ButtonSize.Small, enabled = query.trim().isNotEmpty()) { submit() }
                }
            }

            if (atMentionCandidates.isNotEmpty()) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    item(key = "at_hint") {
                        Text("@锁定片源:", color = c.secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                    }
                    items(atMentionCandidates, key = { it.first }) { (id, name) ->
                        OptionChip(name, false, minHeight = 30.dp) {
                            source = id
                            query = ""
                        }
                    }
                }
            }

            if (sources.size > 1) {
                val st = ia.settings
                val pinnedIds = st.pinnedSearchSources
                val quickSources = remember(sources, pinnedIds, source) {
                    val out = ArrayList<Pair<String, String>>()
                    pinnedIds.forEach { pid -> sources.firstOrNull { it.first == pid }?.let(out::add) }
                    sources.firstOrNull { it.first == source }?.let { cur -> if (out.none { it.first == cur.first }) out.add(0, cur) }
                    for (s in sources) {
                        if (out.size >= 4) break
                        if (out.none { it.first == s.first }) out.add(s)
                    }
                    out
                }
                val validFolders = remember(st.homeFolders, sources, st.unlockedFolderIds) {
                    val srcKeys = sources.map { it.first }.toSet()
                    st.homeFolders.filter { (!it.locked || it.id in st.unlockedFolderIds) && it.sourceKeys.any { k -> k in srcKeys } }
                }

                Row(
                    Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        item(key = "__all__") {
                            OptionChip("全站并发", source == "__all__", minHeight = 33.dp) {
                                if (source != "__all__") {
                                    source = "__all__"; cursor = null; items.clear()
                                    if (submitted.isNotEmpty()) loadMore(true) else if (query.isNotBlank()) submit(query)
                                }
                            }
                        }
                        items(validFolders, key = { "folder:${it.id}" }) { f ->
                            val tok = "folder:${f.id}"
                            val cnt = sources.count { it.first in f.sourceKeys }
                            OptionChip("${f.name} $cnt", source == tok, minHeight = 33.dp) {
                                if (source != tok) {
                                    source = tok; cursor = null; items.clear()
                                    if (submitted.isNotEmpty()) loadMore(true) else if (query.isNotBlank()) submit(query)
                                }
                            }
                        }
                        items(quickSources, key = { it.first }) { (id, name) ->
                            val prefix = if (st.isPinnedSearch(id)) "★ " else ""
                            OptionChip(prefix + name, id == source, minHeight = 33.dp) {
                                if (id != source) {
                                    source = id; cursor = null; items.clear()
                                    if (submitted.isNotEmpty()) loadMore(true) else if (query.isNotBlank()) submit(query)
                                }
                            }
                        }
                    }

                    OptionChip("指定(${sources.size}) ▾", false, minHeight = 33.dp) {
                        showSourcePicker = true
                    }
                }
            }
            if (showSourcePicker) {
                var pickerFilter by remember { mutableStateOf("") }
                val filteredPicker = remember(sources, pickerFilter) {
                    sources.filter { (id, name) -> AndroidPinyinMatcher.matches(name, id, pickerFilter) }
                }
                GlassDialog({ showSourcePicker = false }, title = "指定片源搜索") {
                    Text("指定片源搜索", color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text("支持中文或拼音首字母秒筛（如 dd / lz）· 点 ★ 钉在搜索栏前排", color = c.secondary, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    GlassTextField(pickerFilter, { pickerFilter = it }, placeholder = "输入片源名或拼音首字母…")
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(Modifier.heightIn(max = 280.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (pickerFilter.isBlank()) {
                            item(key = "pick_all") {
                                SelectRow("全站智能并发搜（前 8 源）", selected = source == "__all__") {
                                    source = "__all__"; showSourcePicker = false; cursor = null; items.clear()
                                    if (submitted.isNotEmpty()) loadMore(true) else if (query.isNotBlank()) submit(query)
                                }
                            }
                        }
                        items(filteredPicker, key = { it.first }) { (id, name) ->
                            val starred = ia.settings.isPinnedSearch(id)
                            val sel = source == id
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(if (sel) c.accentSoft else c.card)
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Box(Modifier.weight(1f).pressClick(label = name) {
                                    source = id; showSourcePicker = false; cursor = null; items.clear()
                                    if (submitted.isNotEmpty()) loadMore(true) else if (query.isNotBlank()) submit(query)
                                }) {
                                    Text(name, color = if (sel) c.accent else c.text, fontSize = 14.5.sp, fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium)
                                }
                                Box(Modifier.pressClick(label = "置顶常用") { ia.settings.togglePinnedSearch(id) }.padding(horizontal = 6.dp)) {
                                    Text("★", color = if (starred) c.accent else c.tertiary, fontSize = 16.sp)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    GlassButton("关闭", Modifier.fillMaxWidth(), ButtonTone.Glass) { showSourcePicker = false }
                }
            }
            val activeGroup = pickedGroup
            if (activeGroup != null) {
                GlassDialog({ pickedGroup = null }, title = "${activeGroup.primary.title}（${activeGroup.sourceCount} 源）") {
                    Text(activeGroup.primary.title, color = c.text, fontSize = 18.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Text("已聚合 ${activeGroup.sourceCount} 个片源，点击任意来源直达详情页", color = c.secondary, fontSize = 12.sp)
                    Spacer(Modifier.height(10.dp))
                    LazyColumn(Modifier.heightIn(max = 320.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(activeGroup.items, key = { it.seriesId }) { item ->
                            val sid = vm.itemSources[item.seriesId] ?: SearchResultGrouper.inferSourceId(item.seriesId)
                            val srcName = sourceLabelById[sid] ?: sid.substringAfter(':').ifEmpty { "片源" }
                            val meta = listOfNotNull(
                                item.subtitle?.takeIf { it.isNotBlank() },
                                if (item.episodeCount > 0) "全 ${item.episodeCount} 集" else null,
                                HomeFmt.meta(item).takeIf { it.isNotBlank() },
                            ).distinct().joinToString(" · ")
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(c.card)
                                    .pressClick(0.98f, label = srcName) {
                                        pickedGroup = null
                                        app.iduanju.data.Catalog.rememberPreview(item.seriesId, item.title, item.cover)
                                        openFromList(item.seriesId)
                                    }
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(Modifier.size(44.dp, 60.dp).clip(RoundedCornerShape(8.dp)).background(c.glass)) {
                                    AsyncImage(item.cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            srcName,
                                            color = c.accent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            modifier = Modifier.clip(CircleShape).background(c.accentSoft).padding(horizontal = 7.dp, vertical = 2.dp),
                                        )
                                        if (meta.isNotEmpty()) {
                                            Text(meta, color = c.secondary, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                    Text(item.title, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    GlassButton("关闭", Modifier.fillMaxWidth(), ButtonTone.Glass) { pickedGroup = null }
                }
            }
        }
    }
}

@Composable
private fun GroupedSearchPosterCard(
    series: HGSeries,
    badgeLabel: String,
    isMulti: Boolean,
    onClick: () -> Unit,
) {
    val c = IdjThemeColors
    Column(Modifier.pressClick(0.97f, onClick = onClick)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(3f / 4f)
                .clip(RoundedCornerShape(10.dp))
                .background(c.glass)
                .border(0.6.dp, c.text.copy(0.12f), RoundedCornerShape(10.dp)),
        ) {
            AsyncImage(series.cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (badgeLabel.isNotEmpty()) {
                Row(
                    Modifier.align(Alignment.TopStart).padding(6.dp)
                        .clip(CircleShape)
                        .background(if (isMulti) c.accent else Color.Black.copy(0.60f))
                        .padding(horizontal = 6.dp, vertical = 2.5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    if (isMulti) {
                        Icon(Icons.Rounded.Layers, null, tint = c.onAccent, modifier = Modifier.size(10.dp))
                    }
                    Text(
                        badgeLabel,
                        color = if (isMulti) c.onAccent else Color.White,
                        fontSize = 10.sp,
                        fontWeight = if (isMulti) FontWeight.Bold else FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            HomeFmt.progress(series)?.let {
                Text(
                    it,
                    color = Color.White,
                    fontSize = 10.sp,
                    maxLines = 1,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(Color.Black.copy(0.58f))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
        }
        Text(
            series.title,
            color = c.text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        val meta = HomeFmt.meta(series)
        if (meta.isNotEmpty()) {
            Text(meta, color = c.secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun SectionTitle(title: String, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = IdjThemeColors.text, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).semantics { heading() })
        trailing()
    }
}

@Composable
private fun SearchLandingContent(
    history: List<String>,
    editing: Boolean,
    onEditToggle: (Boolean) -> Unit,
    onClearHistory: () -> Unit,
    onRemoveHistory: (String) -> Unit,
    hot: List<HGSeries>,
    hotErr: String?,
    seed: Int,
    onRefreshSeed: () -> Unit,
    onRetryHot: () -> Unit,
    topPadding: Dp,
    bottomPadding: Dp,
    onPick: (String) -> Unit,
    onOpenDetail: (String) -> Unit,
) {
    val c = IdjThemeColors
    val metrics = LocalLayoutMetrics.current
    val grid = rememberLazyGridState()
    val discover = remember(hot, seed) {
        if (hot.size > 3) hot.drop(3).map { it.title }.shuffled(java.util.Random(seed + 1L)).take(8) else emptyList()
    }
    val topCount = when (metrics.tier) {
        SizeTier.Compact -> 3
        SizeTier.Medium -> 4
        SizeTier.Expanded -> 5
    }
    val gap = if (metrics.tier == SizeTier.Compact) 8.dp else 12.dp
    val rest = remember(hot, topCount) { hot.drop(topCount) }
    val full: LazyGridItemSpanScope.() -> GridItemSpan = { GridItemSpan(maxLineSpan) }

    LazyVerticalGrid(
        columns = GridCells.Fixed(if (metrics.tier == SizeTier.Compact) 1 else metrics.wideCardCols),
        modifier = Modifier.fillMaxSize(),
        state = grid,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = topPadding, bottom = bottomPadding),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (history.isNotEmpty()) {
            item("history", full, "chips") {
                Column {
                    SectionTitle("历史搜索") {
                        if (editing) {
                            GlassTextButton("全部删除", onClick = onClearHistory)
                            GlassTextButton("完成", color = c.text) { onEditToggle(false) }
                        } else PlainIconButton(Icons.Outlined.Delete, "编辑历史", tint = c.secondary, iconSize = 20.dp) { onEditToggle(true) }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(history, key = { it }, contentType = { "chip" }) { term ->
                            SearchChip(term, badge = null, removable = editing, Modifier.animateItem()) {
                                if (editing) onRemoveHistory(term) else onPick(term)
                            }
                        }
                    }
                }
            }
        }

        if (discover.isNotEmpty()) {
            item("discover", full, "chips") {
                Column {
                    SectionTitle("搜索发现") { PlainIconButton(Icons.Rounded.Sync, "换一批", tint = c.secondary, iconSize = 20.dp, onClick = onRefreshSeed) }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(discover, contentType = { _, _ -> "chip" }) { i, title ->
                            SearchChip(title, badge = when (i) { 0 -> "热"; 1 -> "荐"; else -> null }, removable = false) { onPick(title) }
                        }
                    }
                }
            }
        }

        if (hot.isNotEmpty() || hotErr != null) {
            item("hotHeader", full, "hot") {
                Column {
                    SectionTitle("搜索实时排行")
                    when {
                        hot.isEmpty() && hotErr != null -> ErrorState("加载失败", note = hotErr, onRetry = onRetryHot)
                        else -> Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            hot.take(topCount).forEachIndexed { i, s ->
                                Box(Modifier.weight(1f)) {
                                    TopRankCard(s, i + 1, onOpenDetail)
                                }
                            }
                        }
                    }
                }
            }
        }
        items(rest.size, key = { i -> "rank_${rest[i].seriesId}_$i" }, contentType = { "rank" }) { i ->
            CompactRankRow(rest[i], i + topCount + 1, onOpenDetail)
        }
    }
}

@Composable
private fun SearchSuggestionsList(
    query: String,
    sourceLabel: String,
    history: List<String>,
    liveSuggestions: List<HGSeries>,
    hot: List<HGSeries>,
    topPadding: Dp,
    bottomPadding: Dp,
    onSubmit: (String) -> Unit,
    onFill: (String) -> Unit,
    onOpenDetail: (String) -> Unit,
) {
    val c = IdjThemeColors
    val histHits = remember(query, history) {
        history.filter { it.contains(query, ignoreCase = true) && !it.equals(query, ignoreCase = true) }.take(5)
    }
    val liveIds = remember(liveSuggestions) { liveSuggestions.mapTo(HashSet()) { it.seriesId } }
    val hotHits = remember(query, hot, liveIds) {
        hot.filter {
            it.seriesId !in liveIds && (
                it.title.contains(query, ignoreCase = true) ||
                    it.tags.any { t -> t.contains(query, ignoreCase = true) }
                )
        }.take(10)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = topPadding + 6.dp, bottom = bottomPadding),
    ) {
        item(key = "directSearch") {
            Row(
                Modifier
                    .fillMaxWidth()
                    .pressClick(0.98f) { onSubmit(query) }
                    .padding(horizontal = 16.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IconWell(Icons.Filled.Search, 36.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        "搜索「$query」",
                        color = c.accent,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text("当前片源：$sourceLabel", color = c.secondary, fontSize = 12.sp)
                }
            }
            Hairline(Modifier.padding(horizontal = 16.dp))
        }

        items(histHits, key = { "h_$it" }, contentType = { "history" }) { h ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .pressClick(0.98f) { onSubmit(h) }
                    .heightIn(min = 48.dp)
                    .padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Filled.History, null, tint = c.secondary, modifier = Modifier.size(18.dp))
                Text(h, color = c.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                PlainIconButton(Icons.Filled.NorthWest, "填入搜索词", tint = c.secondary, iconSize = 16.dp) { onFill(h) }
            }
        }

        if (liveSuggestions.isNotEmpty()) {
            item(key = "liveSuggestTitle") {
                Text(
                    "联想推荐",
                    color = c.secondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                )
            }
            items(liveSuggestions, key = { "ls_${it.seriesId}" }, contentType = { "live" }) { s ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .pressClick(0.98f) {
                            if (s.seriesId.isNotEmpty() && !s.seriesId.endsWith(":")) {
                                app.iduanju.data.Catalog.rememberPreview(s.seriesId, s.title, s.cover)
                                onOpenDetail(s.seriesId)
                            } else {
                                onSubmit(s.title)
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (s.cover.isNotEmpty()) {
                        Box(Modifier.size(42.dp, 56.dp).clip(RoundedCornerShape(6.dp)).background(c.glass)) {
                            AsyncImage(s.cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        }
                    } else {
                        Icon(Icons.Filled.Search, null, tint = c.secondary, modifier = Modifier.size(18.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(s.title, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val meta = HomeFmt.meta(s)
                        if (meta.isNotEmpty()) Text(meta, color = c.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    PlainIconButton(Icons.Filled.NorthWest, "填入搜索词", tint = c.secondary, iconSize = 16.dp) { onFill(s.title) }
                }
            }
        }

        if (hotHits.isNotEmpty()) {
            item(key = "hotSuggestTitle") {
                Text(
                    "热榜匹配",
                    color = c.secondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
                )
            }
            items(hotHits, key = { "s_${it.seriesId}" }, contentType = { "hot" }) { s ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .pressClick(0.98f) {
                            app.iduanju.data.Catalog.rememberPreview(s.seriesId, s.title, s.cover)
                            onOpenDetail(s.seriesId)
                        }
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(Modifier.size(42.dp, 56.dp).clip(RoundedCornerShape(6.dp)).background(c.glass)) {
                        AsyncImage(s.cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(s.title, color = c.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(HomeFmt.meta(s), color = c.secondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** iOS ChipFlow cell: quiet capsule, optional ·热 / ·荐 accent, ✕ while editing. */
@Composable
private fun SearchChip(text: String, badge: String?, removable: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = IdjThemeColors
    Row(
        modifier
            .pressClick(0.97f, label = if (removable) "删除 $text" else null, onClick = onClick)
            .clip(CircleShape)
            .background(c.glass)
            .heightIn(min = 36.dp)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = c.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
        if (badge != null) Text("·$badge", color = c.accentWarm, fontSize = 15.sp, modifier = Modifier.padding(start = 2.dp))
        if (removable) {
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Filled.Cancel, null, tint = c.secondary, modifier = Modifier.size(14.dp))
        }
    }
}

private fun rankGradient(r: Int): List<Color> = when (r) {
    1 -> listOf(Color(0.95f, 0.25f, 0.3f), Color(0.75f, 0.1f, 0.2f))
    2 -> listOf(Color(0.25f, 0.35f, 0.95f), Color(0.15f, 0.2f, 0.7f))
    else -> listOf(Color(0.98f, 0.45f, 0.25f), Color(0.85f, 0.25f, 0.15f))
}

private fun rankColor(r: Int): Color = when (r) {
    1 -> Color(1f, 0.27f, 0.2f)
    2 -> Color(1f, 0.55f, 0.15f)
    3 -> Color(1f, 0.78f, 0.2f)
    else -> Color(0.8f, 0.15f, 0.25f)
}

@Composable
private fun TopRankCard(s: HGSeries, rank: Int, onOpen: (String) -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(0.6f)
            .pressClick(0.97f) {
                app.iduanju.data.Catalog.rememberPreview(s.seriesId, s.title, s.cover)
                onOpen(s.seriesId)
            }
            .clip(RoundedCornerShape(12.dp))
            .background(IdjThemeColors.glass),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AsyncImage(s.cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        val scrim = remember(rank) { rankGradient(rank).let { g -> Brush.verticalGradient(0.35f to Color.Transparent, 0.62f to g[0], 1f to g[1]) } }
        Box(Modifier.fillMaxSize().background(scrim))
        Column(
            Modifier.padding(horizontal = 6.dp).padding(bottom = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text("TOP$rank", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
            Text(s.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(HomeFmt.metaLine(s), color = Color.White.copy(alpha = 0.82f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun CompactRankRow(s: HGSeries, rank: Int, onOpen: (String) -> Unit) {
    val c = IdjThemeColors
    Row(
        Modifier
            .fillMaxWidth()
            .pressClick(0.98f) {
                app.iduanju.data.Catalog.rememberPreview(s.seriesId, s.title, s.cover)
                onOpen(s.seriesId)
            }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(46.dp, 62.dp).clip(RoundedCornerShape(6.dp)).background(c.glass)) {
            AsyncImage(s.cover, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Text(
                "$rank",
                color = Color.White,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .clip(RoundedCornerShape(3.dp))
                    .background(rankColor(rank))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(s.title, color = c.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (s.playCount > 0) Text(HomeFmt.count(s.playCount), color = Color(0.95f, 0.3f, 0.3f), fontSize = 12.sp, maxLines = 1)
                Text(if (s.episodeCount > 0) "${s.episodeCount}集" else "短剧", color = c.secondary, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}
