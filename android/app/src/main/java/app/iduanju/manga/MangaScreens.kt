package app.iduanju.manga

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBackIos
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.IdjApp
import app.iduanju.core.manga.*
import app.iduanju.ui.components.*
import app.iduanju.ui.home.BackToTopDisc
import app.iduanju.ui.home.rootBottomInset
import app.iduanju.ui.theme.IdjDarkColors
import app.iduanju.ui.theme.IdjThemeColors
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** [size] = the fixed layout size of small thumbnails: they decode at exactly that size. */
@Composable
private fun Cover(url: String, headers: Map<String, String>, mod: Modifier, corner: Int = 10, size: DpSize? = null) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val req = remember(url, size, density) {
        ImageRequest.Builder(ctx).data(url).apply {
            headers.forEach { (k, v) -> addHeader(k, v) }
            if (size != null) with(density) { size(size.width.roundToPx(), size.height.roundToPx()) }
        }.crossfade(true).build()
    }
    AsyncImage(req, null, mod.clip(RoundedCornerShape(corner.dp)).background(IdjThemeColors.glass), contentScale = ContentScale.Crop)
}

/** Screen-local source strip: labels never consume the next source's width or grow into the catalog.
 * Keep GlassChip elsewhere unchanged. Full labels remain available to accessibility despite ellipsis. */
@Composable
internal fun MangaSourceStrip(
    sources: List<Pair<String, String>>,
    selected: String,
    onSelected: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = IdjThemeColors
    Row(
        modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup().testTag("manga.source.strip"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        sources.forEach { (id, label) ->
            val active = id == selected
            val src = remember(id) { MutableInteractionSource() }
            Box(
                Modifier.pressScale(src).widthIn(min = 48.dp, max = 240.dp).heightIn(min = 48.dp)
                    .glassPill(CircleShape, selected = active)
                    .selectable(active, src, null, role = Role.Tab, onClick = { onSelected(id) })
                    .testTag("manga.source." + id)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (active) c.accent else c.secondary, fontSize = 14.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** 「漫画」 home page (iOS MangaHomeView, embedded): plugin comic sources only, search, categories, 继续阅读, 3-column grid. */
@Composable
fun MangaHomePage(onOpen: (String) -> Unit) {
    val c = IdjThemeColors
    val store = IdjApp.instance.manga
    val go = app.iduanju.ui.LocalNavigate.current
    val adult = IdjApp.instance.settings.adultUnlocked
    val adult = IdjApp.instance.cms.adultUnlocked
    val pluginSig = IdjApp.instance.plugins.plugins.joinToString(",") { "${it.id}:${it.enabled}:${it.type}" }
    val providers = remember(pluginSig, adult) { store.providers }
    val adultSourceIds = remember(pluginSig) {
        IdjApp.instance.plugins.plugins.filter { it.adult }.mapTo(HashSet()) { "p." + it.id }
    }
    val recentAll by remember(adult, adultSourceIds) {
        derivedStateOf { store.recent.filter { adult || it.item.source !in adultSourceIds } }
    }
    val recent by remember(adult, adultSourceIds) { derivedStateOf { recentAll.take(10) } }

    if (providers.isEmpty()) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 120.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (recent.isNotEmpty()) {
                item("recent") {
                    MangaContinueSection(recent = recent, totalCount = recentAll.size, allIds = recentAll.map { it.item.id }, store = store, onOpen = onOpen)
                }
            }
            item("empty") {
                Column(
                    Modifier.fillMaxWidth().padding(top = 48.dp, start = 12.dp, end = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    EmptyState(
                        "暂未安装漫画插件",
                        note = "App 保持纯净，不内置第三方漫画源。请前往「我的 → 插件」导入外部漫画插件（.idjplugin）或添加订阅。",
                        icon = Icons.Filled.MenuBook,
                    )
                    GlassButton("前往插件管理") { go("plugins") }
                }
            }
        }
        return
    }

    val vm: MangaHomeState = androidx.lifecycle.viewmodel.compose.viewModel()
    val source = vm.source.value.takeIf { id -> providers.any { it.source == id } } ?: providers[0].source
    LaunchedEffect(source) { vm.selectSource(source) }
    val p = store.providerOrNull(source) ?: providers[0]
    // Only reuse a selected category for its own provider, including during source fallback.
    var cat by vm.category
    val activeCat = cat.takeIf { vm.source.value == source } ?: p.categories.firstOrNull() ?: MangaCategory("home", "首页")
    var query by vm.query
    var searching by vm.searching
    val feed = vm.feed(source, activeCat, searching)
    val items = feed.items
    var hasMore by feed.hasMore
    val loading by feed.loading
    var error by feed.error
    fun more() = vm.loadMore(feed, p, activeCat, searching)
    // Returning from detail must not fetch page N+1 simply because this composition was recreated.
    LaunchedEffect(feed) { if (feed.page.intValue == 0) more() }
    val grid = feed.grid
    val nearEnd by remember(grid) {
        derivedStateOf {
            val layout = grid.layoutInfo
            val lastVisible = layout.visibleItemsInfo.lastOrNull()?.index
            lastVisible != null && layout.totalItemsCount > 0 && lastVisible >= layout.totalItemsCount - 6
        }
    }
    LaunchedEffect(feed, nearEnd, items.size) { if (nearEnd && items.isNotEmpty()) more() }
    val scope = rememberCoroutineScope()
    val cols = LocalLayoutMetrics.current.posterCols
    val showBackToTop by remember(grid, cols) {
        derivedStateOf {
            grid.firstVisibleItemIndex >= cols * 2 || (grid.firstVisibleItemIndex > 0 && grid.firstVisibleItemScrollOffset > 280)
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(GridCells.Fixed(cols), state = grid, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 120.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item(key = "header", span = { GridItemSpan(maxLineSpan) }, contentType = "header") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 6.dp)) {
                MangaSourceStrip(providers.map { it.source to it.label }, source, vm::selectSource)
                GlassTextField(query, { query = it }, placeholder = "搜索${p.label}", icon = Icons.Rounded.Search, capsule = true, minHeight = 44.dp,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { searching = query.trim().ifEmpty { null } }),
                    trailing = if (searching == null) null else ({ MiniButton("取消") { query = ""; searching = null } }))
                if (searching == null) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(p.categories, contentType = { "category" }) { k -> OptionChip(k.title, k.id == activeCat.id, minHeight = 36.dp) { cat = k } }
                }
                if (recent.isNotEmpty() && searching == null) {
                    MangaContinueSection(recent = recent, totalCount = recentAll.size, allIds = recentAll.map { it.item.id }, store = store, onOpen = onOpen)
                }
            }
        }
        if (items.isEmpty() && error == null && hasMore) items(cols * 3, key = { "skeleton$it" }, contentType = { "skeleton" }) { PosterSkeleton() }
        items(items, key = { it.id }, contentType = { "cell" }) { m ->
            Column(Modifier.testTag("manga.cell." + m.id).pressClick(0.97f) { onOpen(store.put(m)) }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Cover(m.cover, p.imageHeaders, Modifier.fillMaxWidth().aspectRatio(3f / 4))
                Text(m.title, color = c.text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(remember(m) { m.tags.take(2).joinToString(" · ").ifEmpty { m.author } }, color = c.secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        item(key = "footer", span = { GridItemSpan(maxLineSpan) }, contentType = "footer") {
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                val failure = error
                when {
                    failure != null && items.isEmpty() -> ErrorState(failure) { error = null; hasMore = true; scope.launch { more() } }
                    failure != null -> Text(failure, color = c.accentWarm, fontSize = 12.sp)
                    loading && items.isNotEmpty() -> GlassSpinner(size = 22.dp, color = c.secondary, stroke = 2.dp)
                }
                Text("来源：${p.note}", color = c.secondary, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        }
        }
        AnimatedVisibility(
            visible = showBackToTop,
            enter = fadeIn() + scaleIn(initialScale = 0.85f),
            exit = fadeOut() + scaleOut(targetScale = 0.85f),
            modifier = Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = rootBottomInset() + 12.dp),
        ) {
            BackToTopDisc(Modifier.testTag("manga.backToTop")) {
                scope.launch { grid.animateScrollToItem(0) }
            }
        }
    }
}

private val RecentSize = DpSize(84.dp, 112.dp)

@Composable
private fun MangaContinueSection(
    recent: List<MangaStore.Progress>,
    totalCount: Int,
    allIds: List<String>,
    store: MangaStore,
    onOpen: (String) -> Unit,
) {
    val c = IdjThemeColors
    var managing by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    var menuId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(recent.isEmpty()) {
        if (recent.isEmpty()) managing = false
    }

    if (confirmClear) GlassConfirm(
        onDismissRequest = { confirmClear = false },
        title = "清空漫画观看历史？",
        message = "只删除本机的漫画阅读记录，收藏不受影响。",
        confirmText = "清空 $totalCount 条记录",
        destructive = true,
        onConfirm = {
            store.clearProgress(allIds)
            managing = false
            confirmClear = false
            GlassToast.show("已清空漫画观看历史")
        },
    )

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("继续阅读", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            if (managing) {
                GlassTextButton("清空", color = c.danger) { confirmClear = true }
            }
            GlassTextButton(if (managing) "完成" else "管理", color = if (managing) c.accent else c.secondary) {
                managing = !managing
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(recent, key = { it.item.id }, contentType = { "recent" }) { r ->
                val headers = remember(r.item.source) { store.provider(r.item.source).imageHeaders }
                Box(Modifier.width(84.dp)) {
                    Column(
                        Modifier.fillMaxWidth().pressLongClick(
                            scale = 0.97f,
                            label = r.item.title,
                            longLabel = "漫画观看历史操作",
                            onLongClick = { if (!managing) menuId = r.item.id },
                            onClick = { onOpen(store.put(r.item)) },
                        ),
                    ) {
                        Box(Modifier.size(84.dp, 112.dp)) {
                            Cover(r.item.cover, headers, Modifier.fillMaxSize(), 8, RecentSize)
                            if (managing) {
                                Box(
                                    Modifier.align(Alignment.TopEnd).padding(4.dp).size(22.dp)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(0.68f))
                                        .pressClick(0.90f, label = "删除 ${r.item.title} 观看历史") {
                                            store.removeProgress(r.item.id)
                                            GlassToast.show("已删除观看历史")
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.Close, null, tint = Color.White, modifier = Modifier.size(13.dp))
                                }
                            }
                        }
                        Text(r.item.title, color = c.text, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
                        Text(r.chapterTitle, color = c.secondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    GlassMenu(menuId == r.item.id, { menuId = null }) {
                        GlassMenuItem("删除观看历史", icon = Icons.Outlined.Delete, destructive = true) {
                            menuId = null
                            store.removeProgress(r.item.id)
                            GlassToast.show("已删除观看历史")
                        }
                    }
                }
            }
        }
    }
}

/** iOS MangaDetailView: cover + meta, 收藏 / 开始阅读 (续读), desc, chapter list with 正序/倒序. */
@Composable
fun MangaDetailScreen(id: String, onBack: () -> Unit, onRead: (String, Int, Int) -> Unit) {
    val c = IdjThemeColors
    val store = IdjApp.instance.manga
    val item = store.cache[id] ?: store.progress[id]?.item ?: store.favorites.firstOrNull { it.id == id } ?: run { onBack(); return }
    val p = remember(item.source) { store.provider(item.source) }
    var detail by remember { mutableStateOf<MangaDetail?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var asc by remember { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(id, attempt) { runCatching { withContext(Dispatchers.IO) { p.detail(item) } }.onSuccess { detail = it; store.cache[id] = it.item; MangaReaderState.detail = it }.onFailure { error = it.message } }
    val shown = detail?.item ?: item
    val prog = store.progress[id]
    val list = rememberLazyListState()
    val pinAt = with(LocalDensity.current) { 60.dp.toPx() }
    val pinned by remember(pinAt) { derivedStateOf { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > pinAt } }
    val chapters = remember(detail, asc) { detail?.chapters.orEmpty().let { if (asc) it else it.reversed() } }
    val maxWidth = LocalLayoutMetrics.current.detailMaxWidth
    Box(Modifier.fillMaxSize().background(c.bg), contentAlignment = Alignment.TopCenter) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            CoverGlow(shown.cover, p.imageHeaders)
            LazyColumn(
                Modifier.then(if (maxWidth != Dp.Unspecified) Modifier.widthIn(max = maxWidth) else Modifier).fillMaxSize(),
                state = list,
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp,
                    top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 58.dp,
                    bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 40.dp,
                ),
            ) {
                item(key = "head", contentType = "head") {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Cover(shown.cover, p.imageHeaders, Modifier.size(110.dp, 147.dp), 12, DetailSize)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(shown.title, color = c.text, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
                            if (shown.author.isNotEmpty()) Text(shown.author, color = c.secondary, fontSize = 15.sp)
                            Text((listOf(detail?.status ?: "") + shown.tags).filter { it.isNotEmpty() }.take(5).joinToString(" · "), color = c.secondary, fontSize = 12.sp)
                            Text(p.label, color = c.accent, fontSize = 11.sp)
                        }
                    }
                }
                item(key = "actions", contentType = "actions") {
                    Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        val fav = store.isFavorite(shown)
                        detail?.takeIf { it.chapters.isNotEmpty() }?.let { d ->
                            val i = remember(d, prog?.chapterId) { prog?.let { pr -> d.chapters.indexOfFirst { it.chapterId == pr.chapterId } } ?: -1 }
                            GlassButton(if (i >= 0) "续读 " + prog!!.chapterTitle.take(8) else "开始阅读", Modifier.weight(1f), size = ButtonSize.Large, icon = Icons.Filled.PlayArrow) {
                                if (i >= 0) onRead(id, i, prog!!.page) else onRead(id, 0, 0)
                            }
                        }
                        GlassButton(if (fav) "已收藏" else "收藏", tone = ButtonTone.Tinted, size = ButtonSize.Large, icon = if (fav) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder) { store.toggleFavorite(shown) }
                    }
                }
                detail?.desc?.takeIf { it.isNotEmpty() }?.let { item(key = "desc") { Text(it, color = c.secondary, fontSize = 13.sp, lineHeight = 20.sp, maxLines = 6, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 16.dp)) } }
                error?.let { item(key = "error") { ErrorState(it, Modifier.padding(top = 8.dp)) { error = null; attempt++ } } }
                val d = detail
                if (d == null && error == null) items(6, key = { "skeleton$it" }, contentType = { "skeleton" }) { SkeletonBlock(Modifier.padding(top = if (it == 0) 24.dp else 14.dp).fillMaxWidth().height(20.dp), 6.dp) }
                if (d != null) {
                    item(key = "chapters", contentType = "chapters") {
                        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("章节（${d.chapters.size}）", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold); Spacer(Modifier.weight(1f))
                            GlassTextButton(if (asc) "正序" else "倒序") { asc = !asc }
                        }
                    }
                    items(chapters, key = { "${it.index}|${it.chapterId}" }, contentType = { "chapter" }) { ch ->
                        val reading = prog?.chapterId == ch.chapterId
                        Column {
                            Box(Modifier.fillMaxWidth().pressClick(0.985f) { onRead(id, ch.index, if (reading) prog!!.page else 0) }.heightIn(min = 48.dp).padding(vertical = 11.dp), contentAlignment = Alignment.CenterStart) {
                                Text(ch.title, color = if (reading) c.accent else c.text, fontSize = 15.sp, fontWeight = if (reading) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Hairline()
                        }
                    }
                }
            }
        }
        MangaNav(shown.title, pinned, onBack)
    }
}

private val DetailSize = DpSize(110.dp, 147.dp)

/** Own scope, so the title fade recomposes the bar only. */
@Composable
private fun MangaNav(title: String, pinned: Boolean, onBack: () -> Unit) {
    val alpha by animateFloatAsState(if (pinned) 1f else 0f, Motion.fade(), label = "mangaNav")
    Box(Modifier.fillMaxWidth().dsPinned(pinned)) {
        DSNavBar(title, Modifier.statusBarsPadding().padding(bottom = 6.dp), titleAlpha = alpha, leading = {
            GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBackIos, "返回", backdrop = null, size = 36.dp, iconSize = 18.dp, onClick = onBack)
        })
    }
}

/** One blurred, downsampled cover behind the detail header. */
@Composable
private fun CoverGlow(url: String, headers: Map<String, String>) {
    val c = IdjThemeColors
    if (url.isBlank()) { AmbientGlow(cool = true); return }
    val ctx = LocalContext.current
    val blur = android.os.Build.VERSION.SDK_INT >= 31
    val req = remember(url) {
        ImageRequest.Builder(ctx).data(url).apply { headers.forEach { (k, v) -> addHeader(k, v) } }
            .size(if (blur) 48 else 16, if (blur) 64 else 22).memoryCacheKey("manga-blur:$blur:$url").build()
    }
    Box(Modifier.fillMaxWidth().height(340.dp).clipToBounds()) {
        AsyncImage(req, null, Modifier.fillMaxSize().then(if (blur) Modifier.scale(1.25f).blur(12.dp) else Modifier), contentScale = ContentScale.Crop, alpha = 0.7f, filterQuality = FilterQuality.High)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to c.bg.copy(0.42f), 0.5f to c.bg.copy(0.70f), 1f to c.bg)))
    }
}

/** The chapter list travels from detail to reader in memory. */
object MangaReaderState { var detail: MangaDetail? = null }

/** iOS MangaReaderView: vertical webtoon scroll (default) or horizontal paging; chrome toggles on tap; progress recorded. */
@Composable
fun MangaReaderScreen(id: String, startIndex: Int, startPage: Int, onBack: () -> Unit) {
    val store = IdjApp.instance.manga
    DisposableEffect(Unit) {
        IdjApp.instance.musicPlayer.enterImmersive("mangaReader")
        onDispose { IdjApp.instance.musicPlayer.leaveImmersive("mangaReader") }
    }
    val d = MangaReaderState.detail?.takeIf { it.item.id == id } ?: run { onBack(); return }
    val p = remember(d.item.source) { store.provider(d.item.source) }
    val ctx = LocalContext.current
    val sp = remember { ctx.getSharedPreferences("idj", android.content.Context.MODE_PRIVATE) }
    var vertical by remember { mutableStateOf(sp.getBoolean("stv.manga.vertical", true)) }
    var index by remember { mutableIntStateOf(startIndex) }
    var pages by remember(index) { mutableStateOf<List<String>>(emptyList()) }
    var error by remember(index) { mutableStateOf<String?>(null) }
    var attempt by remember(index) { mutableIntStateOf(0) }
    var chrome by remember { mutableStateOf(true) }
    var current by remember(index) { mutableIntStateOf(0) }
    val ratios = remember(index) { HashMap<String, Float>() }
    val chapterPagesCache = remember(id) { HashMap<String, List<String>>() }
    val prefetchingChapters = remember(id) { HashSet<String>() }
    val chapter = d.chapters[index]
    LaunchedEffect(index, attempt) {
        val cached = chapterPagesCache[chapter.chapterId]
        if (!cached.isNullOrEmpty() && attempt == 0) {
            pages = cached
        } else {
            runCatching { withContext(Dispatchers.IO) { p.pages(d.item, chapter) } }
                .onSuccess {
                    chapterPagesCache[chapter.chapterId] = it
                    pages = it
                }
                .onFailure { error = it.message }
        }
    }
    LaunchedEffect(current, pages.size, index) {
        if (pages.isEmpty()) return@LaunchedEffect
        store.record(d.item, chapter, current, pages.size)
        // Warm Coil memory/disk cache for next 6 pages (width-bounded to display width to avoid 4K bitmap bloat)
        val pageSize = mangaPageTargetSize(ctx)
        val end = minOf(pages.size, current + 7)
        for (i in (current + 1) until end) {
            ctx.imageLoader.enqueue(
                ImageRequest.Builder(ctx).data(pages[i]).size(pageSize).apply {
                    p.imageHeaders.forEach { (k, v) -> addHeader(k, v) }
                }.build()
            )
        }
        // Silently preload next chapter when nearing the end of current chapter
        if (index + 1 < d.chapters.size && (pages.size - (current + 1) <= 5 || pages.size <= 6)) {
            val nextChapter = d.chapters[index + 1]
            val cachedNext = chapterPagesCache[nextChapter.chapterId]
            if (!cachedNext.isNullOrEmpty()) {
                cachedNext.take(4).forEach { u ->
                    ctx.imageLoader.enqueue(
                        ImageRequest.Builder(ctx).data(u).size(pageSize).apply {
                            p.imageHeaders.forEach { (k, v) -> addHeader(k, v) }
                        }.build()
                    )
                }
            } else if (prefetchingChapters.add(nextChapter.chapterId)) {
                launch {
                    try {
                        val nextPages = runCatching { withContext(Dispatchers.IO) { p.pages(d.item, nextChapter) } }.getOrNull()
                        if (!nextPages.isNullOrEmpty()) {
                            chapterPagesCache[nextChapter.chapterId] = nextPages
                            nextPages.take(4).forEach { u ->
                                ctx.imageLoader.enqueue(
                                    ImageRequest.Builder(ctx).data(u).size(pageSize).apply {
                                        p.imageHeaders.forEach { (k, v) -> addHeader(k, v) }
                                    }.build()
                                )
                            }
                        }
                    } finally {
                        prefetchingChapters.remove(nextChapter.chapterId)
                    }
                }
            }
        }
    }
    val backdrop = rememberGlassBackdrop(Color.Black)
    val canGlass = android.os.Build.VERSION.SDK_INT >= 33
    val chromeState = remember { MutableTransitionState(true) }
    chromeState.targetState = chrome
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        // Recorded for the glass bars only while they are on screen, so plain reading never pays for it.
        Box(Modifier.fillMaxSize().then(if (canGlass && (chrome || chromeState.currentState)) Modifier.glassBackdropSource(backdrop) else Modifier)) {
            if (pages.isEmpty()) {
                Column(Modifier.align(Alignment.Center).padding(horizontal = 32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    val failure = error
                    if (failure != null) {
                        Text(failure, color = Color.White, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
                        GlassButton("重试", tone = ButtonTone.Tinted, colors = IdjDarkColors) { error = null; attempt++ }
                    } else GlassSpinner(color = Color.White)
                }
            } else if (vertical) {
                val mangaMax = LocalLayoutMetrics.current.mangaMaxWidth
                val list = rememberLazyListState(initialFirstVisibleItemIndex = if (index == startIndex) startPage.coerceIn(0, pages.size - 1) else 0)
                LaunchedEffect(list) { snapshotFlow { list.firstVisibleItemIndex }.collect { current = it.coerceAtMost(pages.size - 1) } }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    LazyColumn(
                        Modifier.widthIn(max = mangaMax).fillMaxSize().clickable(interactionSource = null, indication = null) { chrome = !chrome },
                        state = list,
                    ) {
                        itemsIndexed(pages, key = { i, u -> "$i$u" }, contentType = { _, _ -> "page" }) { _, u -> PageImage(u, p.imageHeaders, ratios) }
                        item(key = "end", contentType = "end") { ChapterEnd(d, index) { index = it } }
                    }
                }
            } else {
                val pager = rememberPagerState(if (index == startIndex) startPage.coerceIn(0, pages.size - 1) else 0) { pages.size + 1 }
                LaunchedEffect(pager) { snapshotFlow { pager.currentPage }.collect { current = it.coerceAtMost(pages.size - 1) } }
                HorizontalPager(pager, Modifier.fillMaxSize().clickable(interactionSource = null, indication = null) { chrome = !chrome }) { i ->
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { if (i < pages.size) PageImage(pages[i], p.imageHeaders, ratios) else ChapterEnd(d, index) { index = it } }
                }
            }
        }
        AnimatedVisibility(chromeState, Modifier.fillMaxSize(), enter = fadeIn(Motion.fade()), exit = fadeOut(Motion.fade())) {
            Box(Modifier.fillMaxSize()) {
                val glass = if (canGlass) backdrop else null
                Row(Modifier.statusBarsPadding().padding(horizontal = 14.dp, vertical = 6.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    GlassIconButton(Icons.Filled.KeyboardArrowDown, "关闭", backdrop = glass, size = 44.dp, iconSize = 24.dp, dark = true, onClick = onBack)
                    Column(Modifier.weight(1f).glassSurface(RoundedCornerShape(22.dp), backdrop = glass, dark = true, shadowRadius = 8.dp).heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 4.dp), verticalArrangement = Arrangement.Center) {
                        Text(d.item.title, color = Color.White, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(chapter.title, color = Color.White.copy(0.7f), fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    GlassIconButton(
                        if (vertical) Icons.Filled.ViewDay else Icons.Filled.ViewCarousel, if (vertical) "切换为左右翻页" else "切换为上下滚动",
                        backdrop = glass, size = 44.dp, iconSize = 22.dp, dark = true,
                    ) { vertical = !vertical; sp.edit().putBoolean("stv.manga.vertical", vertical).apply() }
                }
                Column(
                    Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(horizontal = 24.dp, vertical = 10.dp).widthIn(max = 480.dp).fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    app.iduanju.music.ReaderMusicMiniBar(Modifier.fillMaxWidth())
                    Row(
                        Modifier.fillMaxWidth()
                            .glassSurface(RoundedCornerShape(50), backdrop = glass, dark = true, shadowRadius = 12.dp).padding(horizontal = 12.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PlainIconButton(Icons.Filled.SkipPrevious, "上一章", tint = Color.White, iconSize = 26.dp, enabled = index > 0) { index-- }
                        Text(if (pages.isEmpty()) "" else "${current + 1} / ${pages.size}", color = Color.White, fontSize = 13.sp, textAlign = TextAlign.Center, style = Tabular, modifier = Modifier.weight(1f))
                        PlainIconButton(Icons.Filled.SkipNext, "下一章", tint = Color.White, iconSize = 26.dp, enabled = index + 1 < d.chapters.size) { index++ }
                    }
                }
            }
        }
    }
}

private val Tabular = TextStyle(fontFeatureSettings = "tnum")

private fun mangaPageTargetSize(ctx: android.content.Context): coil.size.Size {
    val w = ctx.resources.displayMetrics.widthPixels.coerceIn(720, 1800)
    return coil.size.Size(coil.size.Dimension.Pixels(w), coil.size.Dimension.Undefined)
}

/** Full-width page. [ratios] keeps the aspect of pages already seen, so scrolling back never changes their height. */
@Composable
private fun PageImage(url: String, headers: Map<String, String>, ratios: MutableMap<String, Float>) {
    val ctx = LocalContext.current
    var retry by remember { mutableIntStateOf(0) }
    var phase by remember(url, retry) { mutableStateOf(PagePhase.Loading) }
    var ratio by remember(url) { mutableStateOf(ratios[url]) }
    val req = remember(url, retry) {
        ImageRequest.Builder(ctx).data(url).size(mangaPageTargetSize(ctx)).apply { headers.forEach { (k, v) -> addHeader(k, v) } }.build()
    }
    val known = ratio
    Box(Modifier.fillMaxWidth().then(if (known != null) Modifier.aspectRatio(known) else Modifier.heightIn(min = 420.dp)), contentAlignment = Alignment.Center) {
        AsyncImage(
            req, null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth,
            onSuccess = { s ->
                val size = s.painter.intrinsicSize
                if (size.width > 0f && size.height > 0f) { val r = size.width / size.height; ratios[url] = r; ratio = r }
                phase = PagePhase.Shown
            },
            onError = { phase = PagePhase.Failed },
        )
        when (phase) {
            PagePhase.Loading -> GlassSpinner(color = Color.White)
            PagePhase.Failed -> Box(Modifier.matchParentSize().clickable(remember { MutableInteractionSource() }, null, role = Role.Button) { retry++ }, contentAlignment = Alignment.Center) { Text("加载失败，点我重试", color = Color.White.copy(0.6f), fontSize = 14.sp) }
            PagePhase.Shown -> {}
        }
    }
}

private enum class PagePhase { Loading, Shown, Failed }

@Composable
private fun ChapterEnd(d: MangaDetail, index: Int, go: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(min = 240.dp).padding(horizontal = 32.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically)) {
        Text("本章完", color = Color.White.copy(0.7f), fontSize = 15.sp)
        if (index + 1 < d.chapters.size) GlassButton("下一章：" + d.chapters[index + 1].title, colors = IdjDarkColors) { go(index + 1) }
        else Text("已是最新一章", color = Color.White.copy(0.5f), fontSize = 12.sp)
    }
}
