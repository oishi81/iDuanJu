package app.iduanju.ui.home

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.iduanju.ui.components.*

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FilterAltOff
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.zIndex
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.runtime.*
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.iduanju.IdjApp
import app.iduanju.core.cms.CMSSite
import app.iduanju.core.hongguo.HGRankGenre
import app.iduanju.core.hongguo.HGRankSub
import app.iduanju.core.hongguo.HGSeries
import app.iduanju.data.WatchProgress
import app.iduanju.plugin.PluginStore
import app.iduanju.ui.Routes
import app.iduanju.ui.theme.IdjThemeColors
import coil.compose.AsyncImage
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Mirrors iOS HomeSource / HomeTab (HomeView.swift). */
enum class HomeSource(val label: String) { hongguo("红果"), huangguo("黄果"), ai("AI剧"), channels("频道"), manga("漫画"), novel("小说") }

sealed class HomeTab(val subLabel: String) {
    data class Hongguo(val g: HGRankGenre) : HomeTab(
        when (g) { HGRankGenre.all -> "全部榜单"; HGRankGenre.ai -> "红果 AI剧"; else -> g.label }
    )
    data object ActorRank : HomeTab("剧星榜")
}

fun HomeSource.subs(): List<HomeTab> = when (this) {
    HomeSource.hongguo -> listOf(HomeTab.Hongguo(HGRankGenre.all), HomeTab.Hongguo(HGRankGenre.human), HomeTab.Hongguo(HGRankGenre.comic), HomeTab.ActorRank)
    HomeSource.ai -> listOf(HomeTab.Hongguo(HGRankGenre.ai))
    else -> emptyList()
}

sealed interface BoardSpec {
    val id: String
    val title: String
    val isRank: Boolean
    val route: String
    fun fetch(page: Int = 1, offset: Int = 0, sessionId: String? = null, seenIds: List<String> = emptyList()): app.iduanju.core.hongguo.HGPage

    data class Hongguo(val genre: HGRankGenre, val sub: HGRankSub) : BoardSpec {
        override val id get() = "hg-${genre.name}-${sub.name}"
        override val title get() = (if (genre == HGRankGenre.all) "" else genre.label) + sub.label + "榜"
        override val isRank get() = true
        override val route get() = "board/${genre.name}/${sub.name}"
        override fun fetch(page: Int, offset: Int, sessionId: String?, seenIds: List<String>) =
            IdjApp.instance.hongguo.rank(sub, genre, offset, seenIds)
    }

    data class Plugin(val pluginId: String, val catId: String, override val title: String, override val isRank: Boolean = false) : BoardSpec {
        override val id get() = "pl-$pluginId-$catId"
        override val route get() = "plugin-board/${android.net.Uri.encode(pluginId)}/${android.net.Uri.encode(catId)}/${android.net.Uri.encode(title)}/$isRank"
        override fun fetch(page: Int, offset: Int, sessionId: String?, seenIds: List<String>) =
            IdjApp.instance.plugins.video(pluginId).listBoard(catId, page = page, offset = if (seenIds.isEmpty()) null else offset, sessionId = sessionId, seenIds = seenIds)
    }
}

/** First-page cache per board (iOS BoardCache). */
object BoardCache {
    val items = mutableStateMapOf<String, List<HGSeries>>()
    val failed = mutableStateMapOf<String, String>()
    private val loading = HashSet<String>()
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main.immediate)

    fun seed(boardId: String, list: List<HGSeries>) {
        if (list.isNotEmpty() && !items.containsKey(boardId)) {
            items[boardId] = list.distinctBy { it.seriesId }
            failed.remove(boardId)
        }
    }

    fun invalidate(pluginId: String) {
        val prefix = "pl-$pluginId-"
        items.keys.filter { it.startsWith(prefix) }.forEach { items.remove(it) }
        failed.keys.filter { it.startsWith(prefix) }.forEach { failed.remove(it) }
    }

    /** 清空缓存并把「加载中」标记一起复位；重建后由调用方推进 [HomeCacheRevision] 触发首页重载。 */
    fun clearAll() {
        synchronized(loading) { loading.clear() }
        items.clear()
        failed.clear()
    }

    /** The running request (null when there is nothing to load), for callers that show its progress. */
    fun load(b: BoardSpec, force: Boolean = false): kotlinx.coroutines.Job? {
        synchronized(loading) { if (b.id in loading || (!force && items.containsKey(b.id))) return null; loading.add(b.id) }
        // Repository lifetime, not the current composition: even an early navigation away keeps the result.
        return scope.launch {
            try {
                android.util.Log.i("IDJ", "board fetch ${b.id}")
                val r = withContext(Dispatchers.IO) { b.fetch(page = 1).items }
                items[b.id] = r.distinctBy { it.seriesId }; failed.remove(b.id)
            } catch (e: kotlinx.coroutines.CancellationException) { throw e
            } catch (e: Exception) { failed[b.id] = e.message ?: "加载失败"; android.util.Log.w("IDJ", "board ${b.id} failed: $e") }
            finally { synchronized(loading) { loading.remove(b.id) } }
        }
    }
}

object HomeFmt {
    fun count(n: Long): String = when {
        n >= 100_000_000 -> String.format("%.1f亿", n / 100_000_000.0)
        n >= 10_000 -> String.format("%.1f万", n / 10_000.0)
        else -> n.toString()
    }
    fun metaLine(s: HGSeries): String = when {
        s.episodeCount > 0 && s.playCount > 0 -> "${s.episodeCount}集 · ${count(s.playCount)}热度"
        s.episodeCount > 0 -> "${s.episodeCount}集"
        s.playCount > 0 -> count(s.playCount) + "热度"
        else -> s.subtitle ?: ""
    }
    fun meta(s: HGSeries): String {
        val genres = s.tags.take(2).joinToString(" · ")
        val parts = listOfNotNull(genres.ifEmpty { null }, if (s.episodeCount > 0) "${s.episodeCount}集" else null)
        return if (parts.isEmpty()) metaLine(s) else parts.joinToString(" · ")
    }
    /** Only 「更新至N集 / 全N集」. */
    fun progress(s: HGSeries): String? {
        s.subtitle?.let { if (it.contains("更新至") || it.startsWith("全")) return it }
        return if (s.episodeCount > 0) "全${s.episodeCount}集" else null
    }
}

fun formatCount(n: Long) = HomeFmt.count(n)

/** Cross-screen handoff when user picks "仅搜此文件夹" from a Home folder long-press menu. */
object SearchFolderJump {
    var folderId: String? = null
}

internal fun folderIconVector(icon: String, locked: Boolean): ImageVector = when {
    locked -> Icons.Outlined.Lock
    icon == "bolt" -> Icons.Outlined.Bolt
    icon == "film" -> Icons.Outlined.Movie
    icon == "server" -> Icons.Outlined.Dns
    else -> Icons.Outlined.Folder
}

/** A feed tells the home header whether it is scrolled; the header then pins (iOS `onScrolled`). */
internal val LocalFeedScrolled = staticCompositionLocalOf<(Boolean) -> Unit> { {} }

@Composable
internal fun ReportScrolled(scrolled: () -> Boolean) {
    val report = LocalFeedScrolled.current
    val latest by rememberUpdatedState(scrolled)
    LaunchedEffect(report) { snapshotFlow { latest() }.collect { report(it) } }
}

@Composable
internal fun ReportScrolled(list: LazyListState) = ReportScrolled { list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 12 }

/** Space the floating tab bar (beside the tablet rail: only the system bar) covers at the bottom of a root page. */
@Composable
internal fun rootBottomInset(): Dp =
    WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + if (LocalLayoutMetrics.current.useRail) 8.dp else 72.dp

@Composable
fun HomeScreen(onOpenDetail: (String) -> Unit, onSearch: () -> Unit = {}, onPlay: (String) -> Unit = {}, onOpenManga: (String) -> Unit = {}, onImmersiveChanged: (Boolean) -> Unit = {}) {
    val c = IdjThemeColors
    val settings = IdjApp.instance.settings
    val allManageable by remember { derivedStateOf { allManageableHomePages() } }
    val topEntries by remember { derivedStateOf { homeTopBarEntries(allManageable) } }
    val pages by remember { derivedStateOf { homePages() } }
    val pager = rememberPagerState { pages.size }
    var editingFolder by remember { mutableStateOf<app.iduanju.data.HomeFolder?>(null) }
    var showCreateFolder by remember { mutableStateOf(false) }
    var createFolderSeedKey by remember { mutableStateOf<String?>(null) }
    var renamingPage by remember { mutableStateOf<HomePageRef?>(null) }
    var homeToast by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(homeToast) {
        if (homeToast != null) { delay(2200); homeToast = null }
    }
    LaunchedEffect(pages.size) {
        if (pages.isNotEmpty() && pager.currentPage >= pages.size) {
            pager.scrollToPage(pages.lastIndex)
        }
    }
    LaunchedEffect(HomeJump.label, pages.size) {
        val label = HomeJump.label ?: return@LaunchedEffect
        val i = pages.indexOfFirst { it.label == label }
        if (i >= 0) { pager.scrollToPage(i); HomeJump.label = null }
    }
    val scope = rememberCoroutineScope()
    var tabScrollJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val jumpToPage: (Int) -> Unit = { target ->
        val clamped = target.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
        tabScrollJob?.cancel()
        tabScrollJob = scope.launch {
            // Direct jump across >1 tab prevents sweeping intermediate plugin tabs and cancelled-animation snap-backs.
            if (kotlin.math.abs(clamped - pager.currentPage) <= 1) {
                pager.animateScrollToPage(clamped)
            } else {
                pager.scrollToPage(clamped)
            }
        }
    }
    val scrolled = remember { mutableStateMapOf<String, Boolean>() }
    val current by remember { derivedStateOf { pages[pager.currentPage.coerceIn(0, pages.size - 1)] } }
    LaunchedEffect(current.key) {
        val f = settings.homeFolders.firstOrNull { current.key in it.sourceKeys }
        if (f != null) settings.setFolderLastActive(f.id, current.key)
    }
    val activeFolderEntry by remember {
        derivedStateOf {
            topEntries.filterIsInstance<HomeTopEntry.Folder>().firstOrNull { e ->
                (!e.folder.locked || e.folder.id in settings.unlockedFolderIds) && e.members.any { it.key == current.key }
            }
        }
    }
    val density = LocalDensity.current
    // 漫画 / 小说 own their lists, so their scroll is followed from outside; the other feeds report it (ReportScrolled).
    val feedScrollConnection = remember(density) {
        val offsets = HashMap<String, Float>()
        val threshold = with(density) { 8.dp.toPx() }
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            override fun onPostScroll(consumed: Offset, available: Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): Offset {
                val page = current
                if (page.target != HomeSource.manga && page.target != HomeSource.novel) return Offset.Zero
                val v = ((offsets[page.key] ?: 0f) - consumed.y).coerceAtLeast(0f)
                offsets[page.key] = v
                if ((scrolled[page.key] == true) != (v > threshold)) scrolled[page.key] = v > threshold
                return Offset.Zero
            }
        }
    }
    var novelFullScreen by remember { mutableStateOf(false) }
    val immersive by remember { derivedStateOf { current.target == HomeSource.novel && novelFullScreen } }
    LaunchedEffect(immersive) { onImmersiveChanged(immersive) }
    DisposableEffect(Unit) { onDispose { onImmersiveChanged(false) } }
    val pinned by remember { derivedStateOf { scrolled[current.key] == true } }
    val ctx = LocalContext.current
    val navGo = app.iduanju.ui.LocalNavigate.current
    var showOnboarding by remember {
        val sp = ctx.getSharedPreferences("idj", android.content.Context.MODE_PRIVATE)
        val done = sp.getBoolean("stv.onboarding.done", false)
        val empty = IdjApp.instance.plugins.plugins.isEmpty()
        val empty = IdjApp.instance.plugins.plugins.isEmpty() && IdjApp.instance.cms.sites.isEmpty()
        if (!done && !empty) sp.edit().putBoolean("stv.onboarding.done", true).apply()
        mutableStateOf(!done && empty)
    }
    fun dismissOnboarding() {
        ctx.getSharedPreferences("idj", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("stv.onboarding.done", true).apply()
        showOnboarding = false
    }

    Box(Modifier.fillMaxSize().background(c.bg)) {
        Box(Modifier.fillMaxSize()) { AmbientGlow(visible = !pinned) }
        val metrics = LocalLayoutMetrics.current
        Column(Modifier.fillMaxSize().then(if (immersive) Modifier else Modifier.statusBarsPadding())) {
            // header: compact single-row bar on Expanded tablets (72dp rail has top search), 2-row bar on compact/medium.
            if (!immersive) Column(Modifier.dsPinned(pinned).padding(top = 6.dp)) {
                val selectedPage = pager.currentPage.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
                val hasCustomChannels = allManageable.size > 7 || allManageable.size > pages.size || settings.homeFolders.isNotEmpty()
                val channelBtnLabel = if (hasCustomChannels) "频道 · ${allManageable.size}" else "频道"
                var pendingAuthAction by remember { mutableStateOf<(() -> Unit)?>(null) }
                val credentialLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult(),
                ) { result ->
                    val action = pendingAuthAction
                    pendingAuthAction = null
                    if (result.resultCode == Activity.RESULT_OK) {
                        action?.invoke()
                    } else {
                        homeToast = "身份验证未通过，文件夹保持锁定"
                    }
                }
                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner) {
                    val obs = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_STOP) {
                            settings.relockFolders()
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(obs)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
                }
                fun requireDeviceAuth(title: String, desc: String, onVerified: () -> Unit) {
                    val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                    @Suppress("DEPRECATION")
                    val intent = if (km?.isDeviceSecure == true) {
                        km.createConfirmDeviceCredentialIntent(title, desc)
                    } else {
                        null
                    }
                    if (intent != null) {
                        pendingAuthAction = onVerified
                        credentialLauncher.launch(intent)
                    } else {
                        homeToast = "设备未设置锁屏密码，已直接通过验证"
                        onVerified()
                    }
                }
                fun enterFolder(f: app.iduanju.data.HomeFolder, members: List<HomePageRef>) {
                    if (members.any { it.key == current.key }) {
                        editingFolder = f
                    } else {
                        val targetKey = f.lastActiveKey
                        val targetPage = members.firstOrNull { it.key == targetKey } ?: members.firstOrNull()
                        if (targetPage != null) {
                            settings.setFolderLastActive(f.id, targetPage.key)
                            val updated = homePages()
                            val idx = updated.indexOfFirst { it.key == targetPage.key }
                            if (idx >= 0) jumpToPage(idx)
                        }
                    }
                }
                val selectFolderAction: (app.iduanju.data.HomeFolder, List<HomePageRef>) -> Unit = { f, members ->
                    if (f.locked && f.id !in settings.unlockedFolderIds) {
                        requireDeviceAuth(
                            title = "解锁私密文件夹",
                            desc = "请验证指纹、面容或锁屏密码以打开「${f.name}」",
                        ) {
                            settings.markFolderUnlocked(f.id, true)
                            homeToast = "已解锁「${f.name}」文件夹"
                            enterFolder(f, members)
                        }
                    } else {
                        enterFolder(f, members)
                    }
                }
                val toggleFolderLockAction: (app.iduanju.data.HomeFolder) -> Unit = { f ->
                    if (f.locked && f.id !in settings.unlockedFolderIds) {
                        requireDeviceAuth(
                            title = "关闭隐私锁",
                            desc = "请验证身份以关闭「${f.name}」的隐私锁",
                        ) {
                            settings.updateFolder(f.copy(locked = false))
                            homeToast = "已关闭「${f.name}」隐私锁"
                        }
                    } else {
                        val nextLocked = !f.locked
                        settings.updateFolder(f.copy(locked = nextLocked))
                        homeToast = if (nextLocked) "已为「${f.name}」开启隐私锁" else "已关闭「${f.name}」隐私锁"
                    }
                }
                if (metrics.useRail) {
                    Row(
                        Modifier.fillMaxWidth().padding(end = metrics.pagePadding),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f)) {
                            ChannelBar(
                                entries = topEntries,
                                activeKey = current.key,
                                onSelectSource = { p ->
                                    val idx = pages.indexOfFirst { it.key == p.key }
                                    if (idx >= 0) jumpToPage(idx)
                                },
                                onSelectFolder = selectFolderAction,
                                onEditFolder = { editingFolder = it },
                                onNewFolderWithSource = { seedKey -> createFolderSeedKey = seedKey; showCreateFolder = true },
                                onRenameSource = { renamingPage = it },
                                onSearchFolder = { fid -> SearchFolderJump.folderId = fid; onSearch() },
                                onToggleFolderLock = toggleFolderLockAction,
                                onToast = { homeToast = it },
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Row(
                            Modifier.height(38.dp)
                                .ymControlSurface(CircleShape, floating = true)
                                .testTag("home.filter").pressClick(label = "筛选与全部频道") { HomeChannelSheetOpen.value = true }
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.FilterList, null, tint = if (hasCustomChannels) c.accent else c.secondary, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(channelBtnLabel, color = c.text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                    activeFolderEntry?.let { fe ->
                        FolderMemberStrip(
                            folder = fe.folder,
                            members = fe.members,
                            activeKey = current.key,
                            horizontalPadding = metrics.pagePadding,
                            onSelectMember = { m ->
                                settings.setFolderLastActive(fe.folder.id, m.key)
                                val idx = pages.indexOfFirst { it.key == m.key }
                                if (idx >= 0) jumpToPage(idx)
                            },
                            onManageFolder = { editingFolder = fe.folder },
                            onRenameSource = { renamingPage = it },
                            onToast = { homeToast = it },
                        )
                    }
                } else {
                    Row(
                        Modifier.padding(horizontal = metrics.pagePadding).fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            Modifier
                                .weight(1f)
                                .height(42.dp)
                                .continuitySharedBounds(
                                    key = "search-bar-capsule",
                                    durationMs = Motion.MENU_DRAWER,
                                )
                                .ymControlSurface(CircleShape, floating = true)
                                .testTag("home.search")
                                .pressClick(0.98f, label = "搜索") {
                                    activeFolderEntry?.let { SearchFolderJump.folderId = it.folder.id }
                                    onSearch()
                                }
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.Search, null, tint = c.secondary, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(
                                activeFolderEntry?.let { "在「${it.folder.name}」${it.members.size} 个片源中搜索" } ?: "搜索你想看的作品",
                                color = c.secondary,
                                fontSize = 14.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(
                            Modifier
                                .height(42.dp)
                                .ymControlSurface(CircleShape, floating = true)
                                .testTag("home.filter")
                                .pressClick(label = "筛选与全部频道") { HomeChannelSheetOpen.value = true }
                                .padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.FilterList, null, tint = if (hasCustomChannels) c.accent else c.secondary, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(channelBtnLabel, color = c.text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    ChannelBar(
                        entries = topEntries,
                        activeKey = current.key,
                        onSelectSource = { p ->
                            val idx = pages.indexOfFirst { it.key == p.key }
                            if (idx >= 0) jumpToPage(idx)
                        },
                        onSelectFolder = selectFolderAction,
                        onEditFolder = { editingFolder = it },
                        onNewFolderWithSource = { seedKey -> createFolderSeedKey = seedKey; showCreateFolder = true },
                        onRenameSource = { renamingPage = it },
                        onSearchFolder = { fid -> SearchFolderJump.folderId = fid; onSearch() },
                        onToggleFolderLock = toggleFolderLockAction,
                        onToast = { homeToast = it },
                    )
                    activeFolderEntry?.let { fe ->
                        FolderMemberStrip(
                            folder = fe.folder,
                            members = fe.members,
                            activeKey = current.key,
                            horizontalPadding = metrics.pagePadding,
                            onSelectMember = { m ->
                                settings.setFolderLastActive(fe.folder.id, m.key)
                                val idx = pages.indexOfFirst { it.key == m.key }
                                if (idx >= 0) jumpToPage(idx)
                            },
                            onManageFolder = { editingFolder = fe.folder },
                            onRenameSource = { renamingPage = it },
                            onToast = { homeToast = it },
                        )
                    }
                }
                editingFolder?.let { f ->
                    HomeFolderEditorDialog(
                        initialFolder = f,
                        allSources = allManageable,
                        onDismiss = { editingFolder = null },
                        onSave = { updated ->
                            settings.updateFolder(updated)
                            editingFolder = null
                            homeToast = "已保存「${updated.name}」文件夹"
                        },
                        onDissolve = {
                            settings.dissolveFolder(f.id)
                            editingFolder = null
                            homeToast = "已解散「${f.name}」文件夹"
                        },
                    )
                }
                if (showCreateFolder) {
                    HomeFolderEditorDialog(
                        initialFolder = null,
                        seedSourceKey = createFolderSeedKey,
                        allSources = allManageable,
                        onDismiss = { showCreateFolder = false; createFolderSeedKey = null },
                        onSave = { created ->
                            val nf = settings.createFolder(
                                name = created.name,
                                icon = created.icon,
                                sourceKeys = created.sourceKeys,
                                locked = created.locked,
                                insertNearKey = createFolderSeedKey,
                            )
                            showCreateFolder = false
                            createFolderSeedKey = null
                            homeToast = "已新建「${nf.name}」文件夹"
                        },
                    )
                }
                renamingPage?.let { rp ->
                    var draft by remember(rp.key) { mutableStateOf(settings.homeAliases[rp.key] ?: rp.rawLabel) }
                    GlassDialog({ renamingPage = null }, title = "修改顶栏短别名") {
                        Text("修改顶栏短别名", color = c.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text("原名：${rp.rawLabel}（留空可恢复原名）", color = c.secondary, fontSize = 12.5.sp)
                        Spacer(Modifier.height(10.dp))
                        GlassTextField(draft, { draft = it }, placeholder = "输入顶栏短别名…")
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            GlassButton("恢复原名", Modifier.weight(1f), ButtonTone.Glass) {
                                settings.setSourceAlias(rp.key, null)
                                renamingPage = null
                            }
                            GlassButton("保存", Modifier.weight(1f), ButtonTone.Tinted) {
                                settings.setSourceAlias(rp.key, draft)
                                renamingPage = null
                            }
                        }
                    }
                }
                if (homeToast != null) {
                    Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
                        Text(
                            homeToast!!,
                            color = c.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.clip(CircleShape).background(c.accentSoft).padding(horizontal = 14.dp, vertical = 5.dp),
                        )
                    }
                }
                if (HomeChannelSheetOpen.value) ChannelSheet(
                    allItems = allManageable,
                    visibleItems = pages,
                    currentKey = pages.getOrNull(selectedPage)?.key.orEmpty(),
                    onDismiss = { HomeChannelSheetOpen.value = false },
                    onPickKey = { key, sub ->
                        val settings = IdjApp.instance.settings
                        if (settings.isHiddenOnHome(key)) settings.setHomeHidden(key, false)
                        HomeChannelSheetOpen.value = false
                        val updated = homePages()
                        val idx = updated.indexOfFirst { it.key == key }
                        if (idx >= 0) {
                            if (sub != null) HomeSubSel.map[updated[idx].label] = sub
                            jumpToPage(idx)
                        }
                    },
                )
                if (showOnboarding) MobileOnboardingSheet(
                    onDismiss = { dismissOnboarding() },
                    onGoPlugins = { dismissOnboarding(); navGo("plugins") },
                    onGoBackup = { dismissOnboarding(); navGo("webdav") },
                )
            }
            HorizontalPager(
                pager,
                Modifier.fillMaxSize()
                    .nestedScroll(feedScrollConnection),
                userScrollEnabled = !immersive,
                beyondViewportPageCount = 0,
                key = { pages.getOrNull(it)?.key ?: it },
            ) { index ->
                val page = pages.getOrElse(index) { pages.first() }
                val primaryKey = pages.firstOrNull { it.kind != HomePageKind.FEATURE }?.key
                val isPrimary = page.key == primaryKey
                val report = remember(page.key) { { on: Boolean -> if ((scrolled[page.key] == true) != on) scrolled[page.key] = on } }
                CompositionLocalProvider(LocalFeedScrolled provides report) {
                    when (val target = page.target) {
                        "empty-plugins" -> HomePluginsEmptyPage()
                        is CMSSite -> SiteFeedPage(target, onOpenDetail, isPrimary = isPrimary)
                        is PluginStore.Installed -> PluginEditorialPage(target, isPrimary = isPrimary, onOpen = onOpenDetail)
                        HomeSource.huangguo -> app.iduanju.huangguo.HuangguoFeedPage(onOpenDetail)
                        HomeSource.manga -> app.iduanju.manga.MangaHomePage(onOpenManga)
                        HomeSource.novel -> app.iduanju.novel.NovelScreen(onBack = {}, embedded = true, onFullScreenChange = { novelFullScreen = it })
                        HomeSource.channels -> app.iduanju.tg.ChannelFeedPage(onPlay)
                        HomeSource.ai -> AiPage(onOpenDetail)
                        else -> FeedPage(target as HomeSource, onOpenDetail)
                    }
                }
            }
        }
    }
}

/** Empty onboarding page shown on 发现 when no video/shortdrama plugins are installed yet. */
/** Empty onboarding page shown on 发现 when no video/shortdrama plugins or CMS sites are installed yet. */
@Composable
private fun HomePluginsEmptyPage() {
    val c = IdjThemeColors
    val go = app.iduanju.ui.LocalNavigate.current
    Box(Modifier.fillMaxSize().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
            EmptyState(
                "暂未安装片源插件",
                note = "App 保持纯净，不内置第三方片源与插件。请前往「我的 → 插件」导入 .idjplugin 插件包或添加订阅，也可向右滑动使用频道、漫画与小说。",
                icon = Icons.Filled.FilterList,
            )
            GlassButton("前往安装插件") { go("plugins") }
            Row(
                Modifier
                    .clip(CircleShape)
                    .background(c.accentSoft)
                    .pressClick(label = "从备份还原") { go("webdav") }
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Rounded.Download, null, tint = c.accent, modifier = Modifier.size(16.dp))
                Text("从 PC / 手机备份还原 (.idjbackup)", color = c.accent, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** First-launch welcome sheet shown once on a fresh install with no plugins/sites yet. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun MobileOnboardingSheet(
    onDismiss: () -> Unit,
    onGoPlugins: () -> Unit,
    onGoBackup: () -> Unit,
) {
    val c = IdjThemeColors
    val items = remember {
        listOf(
            Triple(Icons.Rounded.Add, "零内置纯净空壳", "不内置任何第三方源，支持导入 .idjplugin 沙箱插件与订阅链接。"),
            Triple(Icons.Rounded.Add, "零内置纯净空壳", "不内置任何第三方源，支持导入 .idjplugin 沙箱插件、订阅链接与苹果 CMS 采集站。"),
            Triple(Icons.Rounded.Refresh, "与 PC / iOS 100% 备份互通", "支持导出或导入 .idjbackup 备份与 WebDAV 双向同步，一键复刻片源、进度与音乐库。"),
            Triple(Icons.Rounded.DragHandle, "频道拖动排序与收起", "点击首页右上角「频道」，长按行或直接按住右侧 ≡ 拖动排序、收起不常用频道。"),
            Triple(Icons.Rounded.Tune, "全局播放偏好与影音体验", "可在设置中固定默认倍速与弹幕外观，同时畅享漫画、小说与译梦聚合音乐。"),
        )
    }
    GlassBottomSheet(onDismiss, title = "欢迎使用 i短剧", doneText = "跳过", scroll = true) {
        Column(
            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                "几步接入你的插件订阅，或直接导入 PC / 手机端备份文件即可开始追剧听歌。",
                color = c.secondary,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
            )
            items.forEach { (icon, title, detail) ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.surface)
                        .border(0.75.dp, c.hairline, RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(c.accentSoft),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(icon, null, tint = c.accent, modifier = Modifier.size(18.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(title, color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(detail, color = c.secondary, fontSize = 12.5.sp, lineHeight = 18.sp)
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            GlassButton("去导入插件 / 订阅", Modifier.fillMaxWidth()) { onGoPlugins() }
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(c.surface)
                    .border(0.75.dp, c.hairline, CircleShape)
                    .pressClick(label = "从备份还原") { onGoBackup() },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Download, null, tint = c.text, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("从 PC / 手机备份还原 (.idjbackup)", color = c.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .pressClick(label = "先自己逛逛") { onDismiss() }
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                Text("先自己逛逛", color = c.secondary, fontSize = 13.5.sp)
            }
        }
    }
}

/** iOS AI剧: 红果 AI剧 | 黄果 AI 站 (the latter only behind the adult gate). */
@Composable
private fun AiPage(onOpen: (String) -> Unit) {
    if (!IdjApp.instance.settings.adultUnlocked) { FeedPage(HomeSource.ai, onOpen); return }
    if (!IdjApp.instance.cms.adultUnlocked) { FeedPage(HomeSource.ai, onOpen); return }
    val aiTabs = remember { listOf("红果 AI剧", "黄果 AI 站") }
    val sel = (HomeSubSel.map[HomeSource.ai.label] ?: 0).coerceIn(0, 1)
    val metrics = LocalLayoutMetrics.current
    val reduceMotion = LocalReduceMotion.current
    Column(Modifier.fillMaxSize()) {
        ContinuityCapsuleTabs(
            items = aiTabs,
            selected = aiTabs[sel],
            label = { it },
            onSelect = { HomeSubSel.map[HomeSource.ai.label] = aiTabs.indexOf(it) },
            modifier = Modifier.padding(horizontal = metrics.pagePadding).padding(bottom = 12.dp),
        )
        AnimatedContent(
            targetState = sel,
            modifier = Modifier.weight(1f),
            transitionSpec = {
                val dir = (targetState - initialState).coerceIn(-1, 1)
                Motion.tabEnter(dir, reduceMotion) togetherWith Motion.tabExit(dir, reduceMotion)
            },
            label = "aiSubTab",
        ) { activeIdx ->
            if (activeIdx == 1) app.iduanju.huangguo.HuangguoFeedPage(onOpen, aiOnly = true)
            else FeedPage(HomeSource.ai, onOpen)
        }
    }
}

