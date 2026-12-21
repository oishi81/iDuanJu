package app.iduanju.music

import android.app.Activity
import android.os.Build
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Photo
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.core.view.WindowCompat
import app.iduanju.IdjApp
import app.iduanju.ui.LocalNavigate
import app.iduanju.ui.components.LocalAnimatedVisibilityScope
import app.iduanju.ui.components.LocalLayoutMetrics
import app.iduanju.ui.components.LocalReduceMotion
import app.iduanju.ui.components.Motion
import app.iduanju.ui.components.continuitySharedBounds
import app.iduanju.ui.components.continuitySharedElement
import app.iduanju.ui.components.ymDockSurface
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

// ==================== Coda Floating Liquid Glass Mini Player Bar (Phone 56dp Capsule / Tablet 62dp Docked Bar) ====================

@Composable
fun MusicMiniPlayerBar(modifier: Modifier = Modifier) {
    val player = IdjApp.instance.musicPlayer
    val store = IdjApp.instance.musicStore
    val metrics = LocalLayoutMetrics.current
    val track = player.currentTrack ?: return
    if (player.miniBarDismissed) return

    if (metrics.useRail) {
        TabletDockedMiniBar(track = track, player = player, store = store, modifier = modifier)
    } else {
        PhoneFloatingCapsuleMiniBar(track = track, player = player, modifier = modifier)
    }
}

@Composable
private fun PhoneFloatingCapsuleMiniBar(
    track: MusicTrack,
    player: MusicPlayerController,
    modifier: Modifier = Modifier,
) {
    val reduceMotion = LocalReduceMotion.current
    var dragX by remember { mutableFloatStateOf(0f) }
    var dragY by remember { mutableFloatStateOf(0f) }

    // Exact geometric concentricity inside 56dp Capsule (R=28):
    // 40dp circular cover (R=20) + 8dp leading/top/bottom inset == 28dp capsule arc.
    Row(
        modifier = modifier
            .continuitySharedBounds("music-container-${track.id}")
            .graphicsLayer { translationX = if (reduceMotion) 0f else dragX }
            .height(56.dp)
            .ymDockSurface(CircleShape, shadowElevation = 14.dp)
            .background(if (CodaTheme.dark) Color(0xBA101016) else Color(0xCCFFFFFF), CircleShape)
            .pointerInput(track.id) {
                detectDragGestures(
                    onDragEnd = {
                        when {
                            dragX < -150f -> player.dismissMiniBar()
                            dragY < -56f -> player.showFullPlayer = true
                        }
                        dragX = 0f
                        dragY = 0f
                    },
                    onDragCancel = {
                        dragX = 0f
                        dragY = 0f
                    },
                ) { _, dragAmount ->
                    if (abs(dragAmount.x) >= abs(dragAmount.y)) {
                        dragX = (dragX + dragAmount.x).coerceAtMost(0f)
                    } else {
                        dragY = (dragY + dragAmount.y).coerceAtMost(0f)
                    }
                }
            }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clickable { player.showFullPlayer = true },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            YMCoverImage(
                url = track.coverURL,
                isCircle = true,
                modifier = Modifier
                    .continuitySharedElement("music-cover-${track.id}")
                    .size(40.dp)
                    .shadow(4.dp, CircleShape)
                    .border(
                        width = 0.6.dp,
                        color = Color.White.copy(alpha = if (CodaTheme.dark) 0.22f else 0.48f),
                        shape = CircleShape,
                    ),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = track.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CodaTheme.fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.continuitySharedElement("music-title-${track.id}"),
                )
                Text(
                    text = track.artist,
                    fontSize = 11.5.sp,
                    color = CodaTheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            IconButton(onClick = { player.previousTrack() }, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.SkipPrevious, "上一首", tint = CodaTheme.fg.copy(alpha = 0.78f), modifier = Modifier.size(20.dp))
            }
            if (player.isLoading) {
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = CodaTheme.accent, strokeWidth = 2.dp)
                }
            } else {
                IconButton(
                    onClick = { player.togglePlayPause() },
                    modifier = Modifier
                        .size(36.dp)
                        .continuitySharedElement("music-play-${track.id}"),
                ) {
                    Icon(
                        imageVector = if (player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = "播放/暂停",
                        tint = CodaTheme.fg,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            IconButton(onClick = { player.nextTrack() }, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.SkipNext, "下一首", tint = CodaTheme.fg.copy(alpha = 0.78f), modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun TabletDockedMiniBar(
    track: MusicTrack,
    player: MusicPlayerController,
    store: MusicStore,
    modifier: Modifier = Modifier,
) {
    // Exact concentricity: 62dp bar (R=22) -> 10dp inset -> 42dp cover (R=12)
    val barInset = 10.dp
    val coverRadius = CodaConcentric.inner(CodaTheme.Radius.iPadBar, barInset) // 12dp
    val barShape = RoundedCornerShape(CodaTheme.Radius.iPadBar)
    val fav = store.isFavorite(track)

    Row(
        modifier = modifier
            .continuitySharedBounds("music-container-${track.id}")
            .height(62.dp)
            .codaGlassSurface(barShape, shadowElevation = 14.dp)
            .padding(start = barInset, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 196.dp)
                .clickable { player.showFullPlayer = true },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            YMCoverImage(
                url = track.coverURL,
                corner = coverRadius,
                modifier = Modifier
                    .continuitySharedElement("music-cover-${track.id}")
                    .size(42.dp)
                    .shadow(5.dp, RoundedCornerShape(coverRadius)),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = track.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CodaTheme.fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.continuitySharedElement("music-title-${track.id}"),
                )
                Text(
                    text = track.artist,
                    fontSize = 12.sp,
                    color = CodaTheme.secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Inline seekable thin progress rail (isolated clock recomposition scope)
        MiniBarProgressRail(player = player, modifier = Modifier.weight(1f))

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            IconButton(onClick = { store.toggleFavorite(track) }, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "红心",
                    tint = if (fav) CodaTheme.heart else CodaTheme.secondary,
                    modifier = Modifier.size(19.dp),
                )
            }
            IconButton(onClick = { player.previousTrack() }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.SkipPrevious, "上一首", tint = CodaTheme.fg, modifier = Modifier.size(22.dp))
            }
            if (player.isLoading) {
                Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = CodaTheme.accent, strokeWidth = 2.dp)
                }
            } else {
                IconButton(
                    onClick = { player.togglePlayPause() },
                    modifier = Modifier
                        .size(36.dp)
                        .continuitySharedElement("music-play-${track.id}"),
                ) {
                    Icon(
                        imageVector = if (player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = "播放/暂停",
                        tint = CodaTheme.fg,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }
            IconButton(onClick = { player.nextTrack() }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.SkipNext, "下一首", tint = CodaTheme.fg, modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = { player.showFullPlayer = true }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.FormatQuote, "全屏歌词", tint = CodaTheme.secondary, modifier = Modifier.size(19.dp))
            }
        }
    }
}

@Composable
private fun MiniBarProgressRail(
    player: MusicPlayerController,
    modifier: Modifier = Modifier,
) {
    val dur = player.duration.coerceAtLeast(1.0)
    val cur = player.currentTime.coerceIn(0.0, dur)
    val frac = (cur / dur).toFloat().coerceIn(0f, 1f)
    var widthPx by remember { mutableIntStateOf(1) }

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(14.dp)
                .onSizeChanged { if (it.width > 0) widthPx = it.width }
                .pointerInput(dur) {
                    detectTapGestures { offset ->
                        val ratio = (offset.x / widthPx.toFloat()).coerceIn(0f, 1f)
                        player.seekTo(ratio.toDouble() * dur)
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(CodaTheme.fg.copy(alpha = 0.14f)),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(frac)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(CodaTheme.accent),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(fmtSec(cur), fontSize = 10.sp, color = CodaTheme.tertiary)
            Text("-${fmtSec((dur - cur).coerceAtLeast(0.0))}", fontSize = 10.sp, color = CodaTheme.tertiary)
        }
    }
}

// ==================== Ultra-Slim 44dp Reader Menu Music Bar ====================

@Composable
fun ReaderMusicMiniBar(modifier: Modifier = Modifier) {
    val player = IdjApp.instance.musicPlayer
    val track = player.currentTrack ?: return
    if (player.miniBarDismissed) return

    Row(
        modifier = modifier
            .height(44.dp)
            .clip(CircleShape)
            .background(Color(0xE0101016))
            .border(0.75.dp, Color.White.copy(alpha = 0.16f), CircleShape)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.weight(1f).clickable { player.showFullPlayer = true },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            YMCoverImage(track.coverURL, Modifier.size(30.dp), corner = 6.dp)
            Column(Modifier.weight(1f)) {
                Text(track.title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, fontSize = 10.5.sp, color = Color.White.copy(alpha = 0.68f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        IconButton(onClick = { player.togglePlayPause() }, modifier = Modifier.size(30.dp)) {
            Icon(
                imageVector = if (player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = "播放/暂停",
                tint = CodaTheme.accent,
                modifier = Modifier.size(20.dp),
            )
        }
        IconButton(onClick = { player.nextTrack() }, modifier = Modifier.size(28.dp)) {
            Icon(Icons.Rounded.SkipNext, "下一首", tint = Color.White.copy(alpha = 0.86f), modifier = Modifier.size(19.dp))
        }
    }
}

// ==================== Full-Screen Coda Fluid Now Playing Overlay ====================

private enum class NowPlayingPortraitPanel { ARTWORK, LYRICS, QUEUE }
private enum class NowPlayingRightPanel { LYRICS, QUEUE, TOOLS }

private fun routeIcon(kind: String): ImageVector = when (kind) {
    "bluetooth" -> Icons.Rounded.BluetoothAudio
    "usb" -> Icons.Rounded.Usb
    "wired" -> Icons.Rounded.Headphones
    else -> Icons.Rounded.Speaker
}

@Composable
fun MusicNowPlayingOverlay(
    onDismissDragProgress: (Float) -> Unit = {},
) {
    val player = IdjApp.instance.musicPlayer
    val store = IdjApp.instance.musicStore
    val track = player.currentTrack
    val metrics = LocalLayoutMetrics.current
    val reduceMotion = LocalReduceMotion.current
    val density = LocalDensity.current
    val go = LocalNavigate.current
    val scope = rememberCoroutineScope()

    var portraitPanel by remember { mutableStateOf(NowPlayingPortraitPanel.ARTWORK) }
    var rightPanel by remember { mutableStateOf(NowPlayingRightPanel.LYRICS) }
    var showLandscapeControls by remember { mutableStateOf(false) }
    var showTrans by remember { mutableStateOf(true) }
    var showRoma by remember { mutableStateOf(false) }
    var showSignal by remember { mutableStateOf(false) }
    var showEffects by remember { mutableStateOf(false) }
    var showAlts by remember { mutableStateOf(false) }
    var showQueueDialog by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var alts by remember { mutableStateOf<List<MusicAlternative>>(emptyList()) }
    var loadingAlts by remember { mutableStateOf(false) }

    val dragOffsetY = remember { Animatable(0f) }
    val predictiveBackProgress = remember { Animatable(0f) }
    val dismissThresholdPx = with(density) { 280.dp.toPx() }.coerceAtLeast(1f)

    val visible = player.showFullPlayer && track != null
    val visibleState = remember { MutableTransitionState(false) }
    visibleState.targetState = visible

    // Keep status & navigation bar icons crisp white over the dark full-screen music canvas
    val ctx = LocalContext.current
    DisposableEffect(visible, ctx) {
        val window = (ctx as? Activity)?.window
        val ctrl = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        val prevLightStatus = ctrl?.isAppearanceLightStatusBars
        val prevLightNav = ctrl?.isAppearanceLightNavigationBars
        val prevContrast = if (Build.VERSION.SDK_INT >= 29) window?.isNavigationBarContrastEnforced else null
        if (visible && window != null && ctrl != null) {
            ctrl.isAppearanceLightStatusBars = false
            ctrl.isAppearanceLightNavigationBars = false
            if (Build.VERSION.SDK_INT >= 29) {
                window.isNavigationBarContrastEnforced = false
            }
        }
        onDispose {
            if (visible && window != null && ctrl != null) {
                if (prevLightStatus != null) ctrl.isAppearanceLightStatusBars = prevLightStatus
                if (prevLightNav != null) ctrl.isAppearanceLightNavigationBars = prevLightNav
                if (Build.VERSION.SDK_INT >= 29 && prevContrast != null) {
                    window.isNavigationBarContrastEnforced = prevContrast
                }
            }
        }
    }

    val currentCombinedProgress by remember {
        derivedStateOf {
            maxOf((dragOffsetY.value / dismissThresholdPx).coerceIn(0f, 1f), predictiveBackProgress.value)
        }
    }
    LaunchedEffect(currentCombinedProgress) {
        onDismissDragProgress(currentCombinedProgress)
    }
    LaunchedEffect(visibleState.currentState, visibleState.targetState) {
        if (!visibleState.currentState && !visibleState.targetState) {
            dragOffsetY.snapTo(0f)
            predictiveBackProgress.snapTo(0f)
            onDismissDragProgress(0f)
        }
    }

    PredictiveBackHandler(enabled = visible) { progressFlow ->
        try {
            progressFlow.collect { event ->
                predictiveBackProgress.snapTo(event.progress.coerceIn(0f, 1f))
            }
            player.showFullPlayer = false
        } catch (_: kotlinx.coroutines.CancellationException) {
            predictiveBackProgress.animateTo(0f, spring(dampingRatio = 0.82f, stiffness = 420f))
        }
    }

    fun loadAlternatives(t: MusicTrack) {
        scope.launch {
            loadingAlts = true
            alts = MusicProviderHub.findAlternatives(t, store.nasTracks, store.cookieMap())
            loadingAlts = false
        }
    }

    fun openArtist(t: MusicTrack) {
        player.showFullPlayer = false
        go(MusicRoutes.artist(t.primaryArtistName, t.artistId, t.source.id, t.coverURL))
    }

    fun openAlbum(t: MusicTrack) {
        if (t.album.isBlank() && t.albumId.isNullOrBlank()) return
        player.showFullPlayer = false
        go(MusicRoutes.album(t.album.ifBlank { t.title }, t.albumId, t.primaryArtistName, t.artistId, t.source.id, t.coverURL))
    }

    AnimatedVisibility(
        visibleState = visibleState,
        modifier = Modifier.fillMaxSize().zIndex(50f),
        enter = fadeIn(tween(if (reduceMotion) Motion.REDUCED_FADE else Motion.SHORT, easing = Motion.ContinuityEase)),
        exit = Motion.outgoingFade(Motion.EXPAND_FULL, reduceMotion),
    ) {
        if (track == null) return@AnimatedVisibility
        val isSplitPad = (metrics.widthDp >= 760 && metrics.widthDp >= metrics.heightDp) ||
            (metrics.isTablet && metrics.widthDp >= 720)
        val isPhoneLandscape = !isSplitPad && metrics.widthDp >= 540 && metrics.widthDp > metrics.heightDp
        val allowSwipeDismiss = !isSplitPad && !isPhoneLandscape && portraitPanel == NowPlayingPortraitPanel.ARTWORK
        val fav = store.isFavorite(track)
        val dragProgress = currentCombinedProgress
        val cornerDp = if (reduceMotion || dragProgress <= 0.001f) 0.dp else (18.dp + 22.dp * dragProgress)

        CompositionLocalProvider(LocalAnimatedVisibilityScope provides this) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        if (!reduceMotion) {
                            val s = 1f - 0.16f * dragProgress
                            scaleX = s
                            scaleY = s
                            translationY = dragOffsetY.value + (predictiveBackProgress.value * dismissThresholdPx * 0.28f)
                            shape = RoundedCornerShape(cornerDp)
                            clip = cornerDp > 0.dp
                        }
                    }
                    .continuitySharedBounds("music-container-${track.id}")
                    .background(Color(0xFF0A0A0E))
                    .pointerInput(track.id, reduceMotion, allowSwipeDismiss) {
                        if (!allowSwipeDismiss) return@pointerInput
                        val velocityTracker = VelocityTracker()
                        detectVerticalDragGestures(
                            onDragStart = { velocityTracker.resetTracking() },
                            onVerticalDrag = { change, dragAmount ->
                                val next = (dragOffsetY.value + dragAmount).coerceAtLeast(0f)
                                if (next > 0f || dragOffsetY.value > 0f) {
                                    change.consume()
                                    velocityTracker.addPosition(change.uptimeMillis, change.position)
                                    scope.launch { dragOffsetY.snapTo(next) }
                                }
                            },
                            onDragEnd = {
                                val velocityY = velocityTracker.calculateVelocity().y
                                val shouldDismiss = dragOffsetY.value > dismissThresholdPx * 0.40f || velocityY > 920f
                                if (shouldDismiss) {
                                    player.showFullPlayer = false
                                } else {
                                    scope.launch {
                                        dragOffsetY.animateTo(
                                            targetValue = 0f,
                                            animationSpec = spring(dampingRatio = 0.82f, stiffness = 420f),
                                            initialVelocity = velocityY,
                                        )
                                    }
                                }
                            },
                            onDragCancel = {
                                scope.launch { dragOffsetY.animateTo(0f, spring(dampingRatio = 0.82f, stiffness = 420f)) }
                            },
                        )
                    },
            ) {
                CodaFluidNowPlayingBackdrop(
                    coverURL = track.coverURL,
                    seed = track.codaSeed,
                    dimForLyrics = (!isSplitPad && portraitPanel != NowPlayingPortraitPanel.ARTWORK) || isPhoneLandscape,
                )

                val stageModifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()

                when {
                    isSplitPad -> {
                        // 1. Tablet / Wide Split Stage (Left Control Column + Right In-Place Lyrics/Queue/Tools)
                        val halfW = (maxWidth - 44.dp) * 0.5f
                        val inset = (maxWidth * 0.045f).coerceIn(24.dp, 56.dp)
                        val coverSide = minOf(halfW - inset * 2, maxHeight - 340.dp, 380.dp).coerceAtLeast(200.dp)
                        val coverScale by animateFloatAsState(
                            targetValue = if (player.isPlaying) 1f else 0.94f,
                            animationSpec = spring(dampingRatio = 0.70f, stiffness = 260f),
                            label = "padCoverScale",
                        )

                        Column(stageModifier, horizontalAlignment = Alignment.CenterHorizontally) {
                            CodaGrabberHandle(onClick = { player.showFullPlayer = false })
                            Row(Modifier.weight(1f).fillMaxWidth()) {
                                // Left Column
                                Column(
                                    modifier = Modifier.width(halfW).fillMaxHeight(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Spacer(Modifier.height(4.dp))
                                    Column(Modifier.width(coverSide), horizontalAlignment = Alignment.CenterHorizontally) {
                                        val artRadius = (coverSide * 18f / 340f).coerceIn(12.dp, 20.dp)
                                        YMCoverImage(
                                            url = track.coverURL,
                                            corner = artRadius,
                                            modifier = Modifier
                                                .size(coverSide)
                                                .graphicsLayer {
                                                    scaleX = if (reduceMotion) 1f else coverScale
                                                    scaleY = if (reduceMotion) 1f else coverScale
                                                }
                                                .shadow(24.dp, RoundedCornerShape(artRadius))
                                                .continuitySharedElement("music-cover-${track.id}")
                                                .clickable { openAlbum(track) },
                                        )
                                        Spacer(Modifier.height(22.dp))
                                        CodaTrackInfoRow(
                                            track = track,
                                            fav = fav,
                                            titleSp = 20,
                                            artistSp = 15,
                                            onToggleFav = { store.toggleFavorite(track) },
                                            onOpenArtist = { openArtist(track) },
                                            onOpenAlbum = { openAlbum(track) },
                                            onOpenSignal = { showSignal = true },
                                            onOpenAlts = { showAlts = true; loadAlternatives(track) },
                                            onOpenEffects = { showEffects = true },
                                            onOpenSleep = { showSleep = true },
                                            sleepRemainingSec = player.sleepRemainingSec,
                                        )
                                        Spacer(Modifier.height(14.dp))
                                        CodaScrubberWithQuality(track = track, player = player, onOpenSignal = { showSignal = true })
                                        Spacer(Modifier.height(16.dp))
                                        CodaTransportRow(track = track, player = player, playIconDp = 38.dp, skipIconDp = 28.dp)
                                    }

                                    // Bottom Utility Footer: Output Device (left) + 3 In-Place Panel Toggles (right)
                                    Row(
                                        modifier = Modifier.width(coverSide).height(44.dp).padding(bottom = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        val route = player.audioRoute.info
                                        Row(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .clickable { showSignal = true }
                                                .padding(vertical = 6.dp, horizontal = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                                        ) {
                                            Icon(routeIcon(route.deviceKind), null, tint = Color.White.copy(alpha = 0.84f), modifier = Modifier.size(17.dp))
                                            Text(route.deviceName, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.84f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Spacer(Modifier.weight(1f))
                                        CodaPanelToggle(Icons.Rounded.Tune, active = rightPanel == NowPlayingRightPanel.TOOLS) {
                                            rightPanel = NowPlayingRightPanel.TOOLS
                                            if (alts.isEmpty()) loadAlternatives(track)
                                        }
                                        Spacer(Modifier.width(4.dp))
                                        CodaPanelToggle(Icons.AutoMirrored.Rounded.FormatListBulleted, active = rightPanel == NowPlayingRightPanel.QUEUE) {
                                            rightPanel = NowPlayingRightPanel.QUEUE
                                        }
                                        Spacer(Modifier.width(4.dp))
                                        CodaPanelToggle(Icons.Rounded.FormatQuote, active = rightPanel == NowPlayingRightPanel.LYRICS) {
                                            rightPanel = NowPlayingRightPanel.LYRICS
                                        }
                                    }
                                }

                                // Right Column: Seamless In-Place Panel
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .padding(end = inset, bottom = 14.dp),
                                ) {
                                    when (rightPanel) {
                                        NowPlayingRightPanel.LYRICS -> CodaLyricsStage(
                                            trackId = track.id,
                                            trackTitle = track.title,
                                            trackArtist = track.artist,
                                            lyrics = player.lyrics,
                                            activeIndex = player.activeLyricIndex,
                                            isVisible = true,
                                            isLargeSplit = true,
                                            showTrans = showTrans,
                                            showRoma = showRoma,
                                            onToggleTrans = { showTrans = !showTrans },
                                            onToggleRoma = { showRoma = !showRoma },
                                            onCloseToCover = null,
                                            onSeek = { player.seekTo(it) },
                                        )
                                        NowPlayingRightPanel.QUEUE -> CodaInlineQueuePanel(player = player)
                                        NowPlayingRightPanel.TOOLS -> CodaInlineToolsPanel(
                                            track = track,
                                            player = player,
                                            alts = alts,
                                            loadingAlts = loadingAlts,
                                            onProbe = { loadAlternatives(track) },
                                            onOpenSignal = { showSignal = true },
                                            onOpenEffects = { showEffects = true },
                                            onOpenSleep = { showSleep = true },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    isPhoneLandscape -> {
                        // 2. Phone Landscape Minimal Stage (Cover Left + Full-Height Lyrics Right)
                        val coverSide = minOf(maxHeight - 118.dp, maxWidth * 0.34f, 230.dp).coerceAtLeast(126.dp)
                        Column(stageModifier, horizontalAlignment = Alignment.CenterHorizontally) {
                            CodaGrabberHandle(onClick = { player.showFullPlayer = false })
                            Row(
                                modifier = Modifier.weight(1f).fillMaxWidth().padding(start = 24.dp, end = 20.dp, bottom = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(22.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier = Modifier.width(coverSide),
                                    verticalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    YMCoverImage(
                                        url = track.coverURL,
                                        corner = 16.dp,
                                        modifier = Modifier
                                            .size(coverSide)
                                            .shadow(18.dp, RoundedCornerShape(16.dp))
                                            .continuitySharedElement("music-cover-${track.id}")
                                            .clickable { showLandscapeControls = !showLandscapeControls },
                                    )
                                    CodaTrackInfoRow(
                                        track = track,
                                        fav = fav,
                                        titleSp = 16,
                                        artistSp = 13,
                                        onToggleFav = { store.toggleFavorite(track) },
                                        onOpenArtist = { openArtist(track) },
                                        onOpenAlbum = { openAlbum(track) },
                                        onOpenSignal = { showSignal = true },
                                        onOpenAlts = { showAlts = true; loadAlternatives(track) },
                                        onOpenEffects = { showEffects = true },
                                        onOpenSleep = { showSleep = true },
                                        sleepRemainingSec = player.sleepRemainingSec,
                                    )
                                    if (showLandscapeControls) {
                                        CodaTransportRow(track = track, player = player, playIconDp = 28.dp, skipIconDp = 22.dp)
                                    }
                                }
                                Box(Modifier.weight(1f).fillMaxHeight()) {
                                    CodaLyricsStage(
                                        trackId = track.id,
                                        trackTitle = track.title,
                                        trackArtist = track.artist,
                                        lyrics = player.lyrics,
                                        activeIndex = player.activeLyricIndex,
                                        isVisible = true,
                                        isLargeSplit = true,
                                        showTrans = showTrans,
                                        showRoma = showRoma,
                                        onToggleTrans = { showTrans = !showTrans },
                                        onToggleRoma = { showRoma = !showRoma },
                                        onCloseToCover = null,
                                        onSeek = { player.seekTo(it) },
                                    )
                                }
                            }
                        }
                    }

                    else -> {
                        // 3. Phone & Foldable Portrait Stage (Morphing Artwork <-> Full-Height Lyrics / Queue)
                        val isShort = maxHeight < 660.dp
                        val hInset = if (maxWidth >= 560.dp) 32.dp else 24.dp
                        val contentW = minOf(maxWidth - hInset * 2, if (maxWidth >= 560.dp) 460.dp else 420.dp)
                        val coverSide = minOf(contentW, maxHeight - if (isShort) 356.dp else 415.dp)
                            .coerceAtLeast(if (isShort) 164.dp else 210.dp)
                        val coverRadius = if (isShort) 20.dp else 24.dp
                        val coverScale by animateFloatAsState(
                            targetValue = if (player.isPlaying) 1f else 0.87f,
                            animationSpec = spring(dampingRatio = 0.72f, stiffness = 260f),
                            label = "portraitCoverScale",
                        )

                        Column(stageModifier, horizontalAlignment = Alignment.CenterHorizontally) {
                            CodaGrabberHandle(onClick = { player.showFullPlayer = false })

                            // Compact 60x60 top track header when Lyrics or Queue is open
                            if (portraitPanel != NowPlayingPortraitPanel.ARTWORK) {
                                Row(
                                    modifier = Modifier
                                        .width(contentW)
                                        .padding(top = 2.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    YMCoverImage(
                                        url = track.coverURL,
                                        corner = 10.dp,
                                        modifier = Modifier
                                            .size(58.dp)
                                            .shadow(10.dp, RoundedCornerShape(10.dp))
                                            .continuitySharedElement("music-cover-${track.id}")
                                            .clickable { portraitPanel = NowPlayingPortraitPanel.ARTWORK },
                                    )
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(track.title, fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(track.artist, fontSize = 13.5.sp, color = Color.White.copy(alpha = 0.65f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    IconButton(onClick = { store.toggleFavorite(track) }, modifier = Modifier.size(36.dp)) {
                                        Icon(
                                            imageVector = if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                            contentDescription = "红心",
                                            tint = if (fav) CodaTheme.heart else Color.White.copy(alpha = 0.84f),
                                            modifier = Modifier.size(22.dp),
                                        )
                                    }
                                    CodaMoreMenuButton(
                                        track = track,
                                        sleepRemainingSec = player.sleepRemainingSec,
                                        onOpenSignal = { showSignal = true },
                                        onOpenAlts = { showAlts = true; loadAlternatives(track) },
                                        onOpenEffects = { showEffects = true },
                                        onOpenSleep = { showSleep = true },
                                        onOpenArtist = { openArtist(track) },
                                        onOpenAlbum = { openAlbum(track) },
                                    )
                                }
                            }

                            // Center Stage
                            Box(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                contentAlignment = Alignment.Center,
                            ) {
                                when (portraitPanel) {
                                    NowPlayingPortraitPanel.ARTWORK -> {
                                        val coverShape = RoundedCornerShape(coverRadius)
                                        Box(
                                            modifier = Modifier
                                                .size(coverSide)
                                                .graphicsLayer {
                                                    val s = if (reduceMotion) 1f else coverScale
                                                    scaleX = s
                                                    scaleY = s
                                                }
                                                .shadow(
                                                    elevation = if (player.isPlaying) 26.dp else 12.dp,
                                                    shape = coverShape,
                                                    ambientColor = Color.Black.copy(alpha = 0.50f),
                                                    spotColor = Color.Black.copy(alpha = 0.50f),
                                                )
                                                .clip(coverShape)
                                                .border(0.6.dp, Color.White.copy(alpha = 0.14f), coverShape)
                                                .continuitySharedElement("music-cover-${track.id}")
                                                .clickable { portraitPanel = NowPlayingPortraitPanel.LYRICS },
                                        ) {
                                            YMCoverImage(url = track.coverURL, modifier = Modifier.fillMaxSize(), corner = coverRadius)
                                        }
                                    }
                                    NowPlayingPortraitPanel.LYRICS -> {
                                        CodaLyricsStage(
                                            trackId = track.id,
                                            trackTitle = track.title,
                                            trackArtist = track.artist,
                                            lyrics = player.lyrics,
                                            activeIndex = player.activeLyricIndex,
                                            isVisible = true,
                                            isLargeSplit = false,
                                            showTrans = showTrans,
                                            showRoma = showRoma,
                                            onToggleTrans = { showTrans = !showTrans },
                                            onToggleRoma = { showRoma = !showRoma },
                                            onCloseToCover = { portraitPanel = NowPlayingPortraitPanel.ARTWORK },
                                            onSeek = { player.seekTo(it) },
                                        )
                                    }
                                    NowPlayingPortraitPanel.QUEUE -> {
                                        CodaInlineQueuePanel(
                                            player = player,
                                            modifier = Modifier.padding(horizontal = 10.dp),
                                        )
                                    }
                                }
                            }

                            // Bottom Control Cluster (1:1 Coda vertical rhythm)
                            Column(
                                modifier = Modifier.width(contentW).padding(bottom = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(if (isShort) 10.dp else 16.dp),
                            ) {
                                if (portraitPanel == NowPlayingPortraitPanel.ARTWORK) {
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        CodaTrackInfoRow(
                                            track = track,
                                            fav = fav,
                                            titleSp = 21,
                                            artistSp = 15,
                                            onToggleFav = { store.toggleFavorite(track) },
                                            onOpenArtist = { openArtist(track) },
                                            onOpenAlbum = { openAlbum(track) },
                                            onOpenSignal = { showSignal = true },
                                            onOpenAlts = { showAlts = true; loadAlternatives(track) },
                                            onOpenEffects = { showEffects = true },
                                            onOpenSleep = { showSleep = true },
                                            sleepRemainingSec = player.sleepRemainingSec,
                                        )
                                        player.statusMessage?.let { msg ->
                                            Text(msg, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.75f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }

                                // Scrubber + Centered Lossless Wave Quality Capsule
                                CodaScrubberWithQuality(track = track, player = player, onOpenSignal = { showSignal = true })

                                // Unboxed 5-Button Coda Transport Controls
                                CodaTransportRow(
                                    track = track,
                                    player = player,
                                    playIconDp = if (isShort) 36.dp else 42.dp,
                                    skipIconDp = if (isShort) 26.dp else 30.dp,
                                )

                                // System Media Volume Capsule Bar
                                CodaSystemVolumeBar()

                                // Fixed-44dp Bottom Utility Bar (Output Route / Lyrics / EQ / Switch Source / Queue)
                                val route = player.audioRoute.info
                                Row(
                                    modifier = Modifier.fillMaxWidth().height(44.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CodaPortraitUtilityBtn(
                                        icon = routeIcon(route.deviceKind),
                                        label = route.deviceName,
                                        active = route.isWiredOrDAC,
                                        onClick = { showSignal = true },
                                        modifier = Modifier.weight(1f),
                                    )
                                    CodaPortraitUtilityBtn(
                                        icon = Icons.Rounded.FormatQuote,
                                        label = "歌词",
                                        active = portraitPanel == NowPlayingPortraitPanel.LYRICS,
                                        onClick = {
                                            portraitPanel = if (portraitPanel == NowPlayingPortraitPanel.LYRICS) {
                                                NowPlayingPortraitPanel.ARTWORK
                                            } else NowPlayingPortraitPanel.LYRICS
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                    CodaPortraitUtilityBtn(
                                        icon = Icons.Rounded.Tune,
                                        label = "音效",
                                        active = player.fxStore.settings.on,
                                        onClick = { showEffects = true },
                                        modifier = Modifier.weight(1f),
                                    )
                                    CodaPortraitUtilityBtn(
                                        icon = Icons.Rounded.Radio,
                                        label = "换源",
                                        active = false,
                                        onClick = { showAlts = true; loadAlternatives(track) },
                                        modifier = Modifier.weight(1f),
                                    )
                                    CodaPortraitUtilityBtn(
                                        icon = Icons.AutoMirrored.Rounded.FormatListBulleted,
                                        label = "队列",
                                        active = portraitPanel == NowPlayingPortraitPanel.QUEUE,
                                        onClick = {
                                            portraitPanel = if (portraitPanel == NowPlayingPortraitPanel.QUEUE) {
                                                NowPlayingPortraitPanel.ARTWORK
                                            } else NowPlayingPortraitPanel.QUEUE
                                        },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // ==================== Polished Coda Dark Dialogs ====================

        if (showSignal) {
            player.audioRoute.refresh()
            player.refreshSignalPathOutput()
            val sp = player.signalPath
            val routeInfo = player.audioRoute.info
            val currentPref = store.settings.preferredQuality
            val tiers = MusicAudioQuality.supportedQualities(track.source)
            AlertDialog(
                onDismissRequest = { showSignal = false },
                containerColor = Color(0xFF141418),
                title = {
                    Column {
                        Text("音质切换与信号链路", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text("${track.source.fullName} · ${routeInfo.deviceName}", color = Color.White.copy(alpha = 0.62f), fontSize = 12.sp)
                    }
                },
                text = {
                    Column(
                        Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color.White.copy(alpha = 0.07f))
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(routeIcon(routeInfo.deviceKind), null, tint = if (routeInfo.isWiredOrDAC) YMColors.Lime else Color.White.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("当前输出设备：${routeInfo.deviceName}", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                Text(routeInfo.capabilityNote, fontSize = 11.5.sp, color = Color.White.copy(alpha = 0.65f), lineHeight = 16.sp)
                            }
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("${track.source.fullName} 可选音质档位", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.65f))
                            Text("实播：${player.activeQualityLabel.ifBlank { track.qualityLabel }}", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = YMColors.Lime)
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                            tiers.forEach { q ->
                                val selected = currentPref == q || tiers.size == 1 ||
                                    (q == MusicAudioQuality.LOSSLESS && currentPref == MusicAudioQuality.HIRES && MusicAudioQuality.HIRES !in tiers)
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(Color.White.copy(alpha = if (selected) 0.13f else 0.06f))
                                        .clickable {
                                            player.switchQuality(q)
                                            showSignal = false
                                        }
                                        .padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(q.platformLabel(track.source), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (selected) YMColors.Lime else Color.White)
                                            if (q == MusicAudioQuality.HIRES || q == MusicAudioQuality.LOSSLESS) {
                                                Text(
                                                    if (q == MusicAudioQuality.HIRES) "HR" else "SQ",
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.Black,
                                                    color = Color(0xFF0A0A0D),
                                                    modifier = Modifier.clip(CircleShape).background(YMColors.Lime).padding(horizontal = 5.dp, vertical = 1.dp),
                                                )
                                            }
                                            if (routeInfo.isBluetooth && (q == MusicAudioQuality.HIRES || q == MusicAudioQuality.LOSSLESS)) {
                                                Text(
                                                    "蓝牙重采样",
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = Color(0xFFFFB74D),
                                                    modifier = Modifier.clip(CircleShape).background(Color(0x28FFB74D)).padding(horizontal = 5.dp, vertical = 1.dp),
                                                )
                                            }
                                        }
                                        Text(q.platformDetail(track.source), fontSize = 11.5.sp, color = Color.White.copy(alpha = 0.62f))
                                    }
                                    if (selected) {
                                        Icon(Icons.Rounded.CheckCircle, null, tint = YMColors.Lime, modifier = Modifier.size(19.dp))
                                    }
                                }
                            }
                        }

                        Text("当前音频信号链路", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = 0.65f), modifier = Modifier.padding(top = 4.dp))
                        listOf(
                            Triple("01 音源解析", sp?.sourceStage ?: track.sourceDisplayLabel, true),
                            Triple("02 流媒体传输", sp?.streamStage ?: "客户端直连", sp?.isCached == true),
                            Triple("03 本机解码", sp?.decodeStage ?: player.activeQualityLabel.ifBlank { track.qualityLabel }, sp?.isLossless == true),
                            Triple("04 音效处理", sp?.processingStage ?: "无处理 · 原始直通", player.fxStore.settings.on),
                            Triple("05 声学输出", sp?.outputStage ?: routeInfo.formattedOutputStage, routeInfo.isWiredOrDAC),
                        ).forEachIndexed { idx, (label, detail, highlight) ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .then(if (idx == 3) Modifier.clickable { showSignal = false; showEffects = true } else Modifier)
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(if (highlight) YMColors.Lime else Color.White.copy(alpha = 0.35f)))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(label, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.60f))
                                    Text(detail, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = Color.White)
                                }
                            }
                        }
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showSignal = false; showEffects = true }) { Text("打开均衡器", color = Color.White) }
                },
                confirmButton = { TextButton(onClick = { showSignal = false }) { Text("关闭", color = YMColors.Lime, fontWeight = FontWeight.Bold) } },
            )
        }

        if (showEffects) {
            MusicEffectsDialog(
                fxStore = player.fxStore,
                routeInfo = player.audioRoute.info,
                onDismiss = { showEffects = false },
            )
        }

        if (showAlts) {
            val lxStore = IdjApp.instance.lxMusicStore
            val allLxSources = lxStore.sources
            AlertDialog(
                onDismissRequest = { showAlts = false },
                containerColor = Color(0xFF141418),
                title = { Text("音源优选与换源", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold) },
                text = {
                    Column(
                        Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val autoFb = store.settings.autoFallback
                            Box(
                                Modifier
                                    .height(30.dp)
                                    .clip(CircleShape)
                                    .background(if (autoFb) YMColors.Lime.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.08f))
                                    .clickable { store.updateSettings { it.copy(autoFallback = !it.autoFallback) } }
                                    .padding(horizontal = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(if (autoFb) "自动换源：开" else "自动换源：关", color = if (autoFb) YMColors.Lime else Color.White.copy(alpha = 0.68f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            if (allLxSources.isNotEmpty()) {
                                val prefLx = lxStore.preferLXSource
                                Box(
                                    Modifier
                                        .height(30.dp)
                                        .clip(CircleShape)
                                        .background(if (prefLx) YMColors.Lime.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.08f))
                                        .clickable { lxStore.setPrefer(!prefLx) }
                                        .padding(horizontal = 12.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(if (prefLx) "优先洛雪：开" else "优先洛雪：关", color = if (prefLx) YMColors.Lime else Color.White.copy(alpha = 0.68f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }

                        if (allLxSources.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("快捷切换洛雪音源", color = Color.White.copy(alpha = 0.60f), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val topEnabledId = allLxSources.firstOrNull { it.enabled }?.id
                                    allLxSources.forEach { cfg ->
                                        val isTop = cfg.id == topEnabledId
                                        Box(
                                            Modifier
                                                .height(32.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (isTop) YMColors.Lime.copy(alpha = 0.20f) else Color.White.copy(alpha = if (cfg.enabled) 0.10f else 0.04f))
                                                .clickable {
                                                    player.switchLxSourceAndResolve(cfg)
                                                    showAlts = false
                                                }
                                                .padding(horizontal = 12.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                if (isTop) "★ ${cfg.name}" else if (cfg.enabled) cfg.name else "${cfg.name}（停用）",
                                                color = if (isTop) YMColors.Lime else if (cfg.enabled) Color.White else Color.White.copy(alpha = 0.52f),
                                                fontSize = 12.sp,
                                                fontWeight = if (isTop) FontWeight.Bold else FontWeight.Medium,
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Text("本曲可用直连线路", color = Color.White.copy(alpha = 0.60f), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        if (loadingAlts) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator(Modifier.size(18.dp), color = YMColors.Lime, strokeWidth = 2.dp)
                                Text("正在并行检索全部已启用音源…", color = Color.White.copy(alpha = 0.72f), fontSize = 13.sp)
                            }
                        } else if (alts.isEmpty()) {
                            Text("未在其他已启用音源找到可播版本", color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp)
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                alts.forEach { alt ->
                                    Row(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(Color.White.copy(alpha = 0.07f))
                                            .clickable {
                                                player.switchToAlternative(alt)
                                                showAlts = false
                                            }
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text("${alt.displaySourceName} · ${alt.qualityLabel}", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                            Text("${alt.track.title} — ${alt.track.artist}", color = Color.White.copy(alpha = 0.60f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        val isFull = alt.entitlement == MusicEntitlement.FULL
                                        Text(
                                            if (isFull) "直连" else alt.entitlement.badge.ifBlank { "试听" },
                                            color = if (isFull) Color(0xFF0A0A0D) else Color.White,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(if (isFull) YMColors.Lime else Color.White.copy(alpha = 0.18f))
                                                .padding(horizontal = 10.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showAlts = false }) { Text("关闭", color = YMColors.Lime, fontWeight = FontWeight.Bold) } },
            )
        }

        if (showQueueDialog) {
            AlertDialog(
                onDismissRequest = { showQueueDialog = false },
                containerColor = Color(0xFF141418),
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("待播清单（${player.queue.size}）", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text("左滑歌曲可移出队列", color = Color.White.copy(alpha = 0.55f), fontSize = 11.5.sp)
                    }
                },
                text = {
                    LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(player.queue, key = { _, t -> t.id }) { idx, qTrack ->
                            val cur = idx == player.currentIndex
                            val dismissState = rememberSwipeToDismissBoxState(
                                confirmValueChange = { value ->
                                    if (value == SwipeToDismissBoxValue.EndToStart) {
                                        player.removeFromQueue(qTrack.id)
                                        if (player.queue.isEmpty()) showQueueDialog = false
                                        true
                                    } else false
                                },
                                positionalThreshold = { it * 0.35f },
                            )
                            SwipeToDismissBox(
                                state = dismissState,
                                modifier = Modifier.animateItem(),
                                enableDismissFromStartToEnd = false,
                                enableDismissFromEndToStart = true,
                                backgroundContent = {
                                    Box(
                                        Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(Color(0xFFD93B4A)).padding(horizontal = 14.dp),
                                        contentAlignment = Alignment.CenterEnd,
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Icon(Icons.Rounded.DeleteOutline, "移除", tint = Color.White, modifier = Modifier.size(16.dp))
                                            Text("移除", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                },
                            ) {
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (cur) Color.White.copy(alpha = 0.14f) else Color(0xFF1C1C22))
                                        .clickable { player.play(qTrack, player.queue); showQueueDialog = false }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    YMCoverImage(qTrack.coverURL, Modifier.size(40.dp), corner = 7.dp)
                                    Column(Modifier.weight(1f)) {
                                        Text(qTrack.title, color = if (cur) YMColors.Lime else Color.White, fontSize = 14.sp, fontWeight = if (cur) FontWeight.SemiBold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(qTrack.artist, color = Color.White.copy(alpha = 0.58f), fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (cur) CodaPlayingEqualizer(active = player.isPlaying, color = YMColors.Lime, height = 12.dp)
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showQueueDialog = false }) { Text("关闭", color = YMColors.Lime) } },
            )
        }

        if (showSleep) {
            AlertDialog(
                onDismissRequest = { showSleep = false },
                containerColor = Color(0xFF141418),
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("睡眠定时", color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text("到期前 30 秒平滑淡出，后台安全停止", color = Color.White.copy(alpha = 0.55f), fontSize = 11.5.sp)
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(null to "关闭定时", 15 to "15 分钟后停止", 30 to "30 分钟后停止", 45 to "45 分钟后停止", 60 to "60 分钟后停止").forEach { (mins, label) ->
                            val isActive = mins != null && player.sleepRemainingSec?.let { abs(it / 60 - mins) <= 1 } == true
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(Color.White.copy(alpha = if (isActive) 0.14f else 0.08f))
                                    .clickable {
                                        player.setSleepTimer(mins)
                                        showSleep = false
                                    }
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(label, color = Color.White, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                                if (isActive) Box(Modifier.size(8.dp).clip(CircleShape).background(YMColors.Lime))
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showSleep = false }) { Text("关闭", color = YMColors.Lime) } },
            )
        }
    }
}

// ==================== Shared Coda Now Playing Subcomponents ====================

@Composable
private fun CodaGrabberHandle(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(horizontal = 48.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .width(46.dp)
                .height(5.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.46f)),
        )
    }
}

@Composable
private fun CodaTrackInfoRow(
    track: MusicTrack,
    fav: Boolean,
    titleSp: Int,
    artistSp: Int,
    onToggleFav: () -> Unit,
    onOpenArtist: () -> Unit,
    onOpenAlbum: () -> Unit,
    onOpenSignal: () -> Unit,
    onOpenAlts: () -> Unit,
    onOpenEffects: () -> Unit,
    onOpenSleep: () -> Unit,
    sleepRemainingSec: Int?,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = track.title,
                fontSize = titleSp.sp,
                fontWeight = FontWeight.Bold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.continuitySharedElement("music-title-${track.id}"),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(
                    text = track.artist,
                    fontSize = artistSp.sp,
                    fontWeight = FontWeight.Medium,
                    color = Color.White.copy(alpha = 0.68f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clickable(onClick = onOpenArtist),
                )
                if (track.album.isNotBlank()) {
                    Text("·", color = Color.White.copy(alpha = 0.36f), fontSize = artistSp.sp)
                    Text(
                        text = track.album,
                        fontSize = (artistSp - 1).sp,
                        color = Color.White.copy(alpha = 0.54f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .clickable(onClick = onOpenAlbum),
                    )
                }
            }
        }
        IconButton(onClick = onToggleFav, modifier = Modifier.size(38.dp)) {
            Icon(
                imageVector = if (fav) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = "红心",
                tint = if (fav) CodaTheme.heart else Color.White.copy(alpha = 0.84f),
                modifier = Modifier.size(22.dp),
            )
        }
        CodaMoreMenuButton(
            track = track,
            sleepRemainingSec = sleepRemainingSec,
            onOpenSignal = onOpenSignal,
            onOpenAlts = onOpenAlts,
            onOpenEffects = onOpenEffects,
            onOpenSleep = onOpenSleep,
            onOpenArtist = onOpenArtist,
            onOpenAlbum = onOpenAlbum,
        )
    }
}

@Composable
private fun CodaMoreMenuButton(
    track: MusicTrack,
    sleepRemainingSec: Int?,
    onOpenSignal: () -> Unit,
    onOpenAlts: () -> Unit,
    onOpenEffects: () -> Unit,
    onOpenSleep: () -> Unit,
    onOpenArtist: () -> Unit,
    onOpenAlbum: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var showAddToPlaylist by remember { mutableStateOf(false) }
    Box {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.14f))
                .clickable { expanded = true },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.MoreHoriz, "更多", tint = Color.White.copy(alpha = 0.88f), modifier = Modifier.size(19.dp))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text("音质与信号链路") },
                leadingIcon = { Icon(Icons.Rounded.GraphicEq, null, Modifier.size(18.dp)) },
                onClick = { expanded = false; onOpenSignal() },
            )
            DropdownMenuItem(
                text = { Text("音源优选与换源") },
                leadingIcon = { Icon(Icons.Rounded.SwapHoriz, null, Modifier.size(18.dp)) },
                onClick = { expanded = false; onOpenAlts() },
            )
            DropdownMenuItem(
                text = { Text("均衡器与音效") },
                leadingIcon = { Icon(Icons.Rounded.Tune, null, Modifier.size(18.dp)) },
                onClick = { expanded = false; onOpenEffects() },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        if (sleepRemainingSec != null) "睡眠定时（余 ${maxOf(1, sleepRemainingSec / 60)} 分）" else "睡眠定时",
                    )
                },
                leadingIcon = { Icon(Icons.Rounded.Bedtime, null, Modifier.size(18.dp)) },
                onClick = { expanded = false; onOpenSleep() },
            )
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("查看歌手：${track.primaryArtistName}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { Icon(Icons.Rounded.Person, null, Modifier.size(18.dp)) },
                onClick = { expanded = false; onOpenArtist() },
            )
            if (track.album.isNotBlank()) {
                DropdownMenuItem(
                    text = { Text("查看专辑：${track.album}", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Icon(Icons.Rounded.Album, null, Modifier.size(18.dp)) },
                    onClick = { expanded = false; onOpenAlbum() },
                )
            }
            DropdownMenuItem(
                text = { Text("收藏到本机歌单") },
                leadingIcon = { Icon(Icons.Rounded.LibraryMusic, null, Modifier.size(18.dp)) },
                onClick = { expanded = false; showAddToPlaylist = true },
            )
        }
    }
    if (showAddToPlaylist) {
        CodaAddToPlaylistDialog(track = track, onDismiss = { showAddToPlaylist = false })
    }
}

@Composable
private fun CodaScrubberWithQuality(
    track: MusicTrack,
    player: MusicPlayerController,
    onOpenSignal: () -> Unit,
) {
    val qLabel = player.activeQualityLabel.ifBlank { track.qualityLabel }
    val isLossless = player.signalPath?.isLossless == true ||
        qLabel.contains("FLAC", ignoreCase = true) ||
        qLabel.contains("无损") ||
        qLabel.contains("Hi-Res", ignoreCase = true)

    Box(Modifier.fillMaxWidth()) {
        CodaNowPlayingScrubber(player = player)
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .offset(y = 2.dp)
                .clickable(onClick = onOpenSignal),
        ) {
            CodaQualityCapsule(label = qLabel, lossless = isLossless, onDark = true)
        }
    }
}

@Composable
private fun CodaNowPlayingScrubber(player: MusicPlayerController) {
    val dur = player.duration.coerceAtLeast(1.0)
    var dragging by remember { mutableStateOf(false) }
    var dragFrac by remember { mutableFloatStateOf(0f) }
    var widthPx by remember { mutableIntStateOf(1) }

    val shownFrac = if (dragging) dragFrac else (player.currentTime / dur).toFloat().coerceIn(0f, 1f)
    val shownSec = if (dragging) dragFrac.toDouble() * dur else player.currentTime.coerceIn(0.0, dur)
    val railH by animateFloatAsState(targetValue = if (dragging) 9f else 6f, animationSpec = tween(140), label = "scrubH")

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp)
                .onSizeChanged { if (it.width > 0) widthPx = it.width }
                .pointerInput(dur) {
                    detectTapGestures { offset ->
                        val ratio = (offset.x / widthPx.toFloat()).coerceIn(0f, 1f)
                        player.seekTo(ratio.toDouble() * dur)
                    }
                }
                .pointerInput(dur) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            dragging = true
                            dragFrac = (offset.x / widthPx.toFloat()).coerceIn(0f, 1f)
                        },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragFrac = (change.position.x / widthPx.toFloat()).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            player.seekTo(dragFrac.toDouble() * dur)
                            dragging = false
                        },
                        onDragCancel = { dragging = false },
                    )
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(railH.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.25f)),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(shownFrac)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(Color.White),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(fmtSec(shownSec), fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.56f))
            Text("-${fmtSec((dur - shownSec).coerceAtLeast(0.0))}", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = Color.White.copy(alpha = 0.56f))
        }
    }
}

@Composable
private fun CodaTransportRow(
    track: MusicTrack,
    player: MusicPlayerController,
    playIconDp: Dp,
    skipIconDp: Dp,
) {
    val rates = remember { listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f) }
    val modeHighlighted = player.playMode != MusicPlayMode.LOOP_ALL
    val rateHighlighted = abs(player.playbackRate - 1.0f) > 0.05f

    Row(
        modifier = Modifier.fillMaxWidth().height(56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Play Mode
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            val icon = when (player.playMode) {
                MusicPlayMode.LOOP_ALL -> Icons.Rounded.Repeat
                MusicPlayMode.LOOP_ONE -> Icons.Rounded.RepeatOne
                MusicPlayMode.SHUFFLE -> Icons.Rounded.Shuffle
            }
            Box(
                Modifier
                    .size(width = 38.dp, height = 32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (modeHighlighted) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable { player.playMode = player.playMode.next },
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, player.playMode.label, tint = Color.White.copy(alpha = if (modeHighlighted) 1f else 0.68f), modifier = Modifier.size(19.dp))
            }
        }

        // Previous
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            IconButton(onClick = { player.previousTrack() }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Rounded.SkipPrevious, "上一首", tint = Color.White, modifier = Modifier.size(skipIconDp))
            }
        }

        // Play / Pause (pure crisp Apple Music / Coda glyph)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .size(width = 60.dp, height = 56.dp)
                    .continuitySharedElement("music-play-${track.id}")
                    .clip(CircleShape)
                    .clickable { player.togglePlayPause() },
                contentAlignment = Alignment.Center,
            ) {
                if (player.isLoading) {
                    CircularProgressIndicator(Modifier.size(26.dp), color = Color.White, strokeWidth = 2.6.dp)
                } else {
                    Icon(
                        imageVector = if (player.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = "播放/暂停",
                        tint = Color.White,
                        modifier = Modifier.size(playIconDp),
                    )
                }
            }
        }

        // Next
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            IconButton(onClick = { player.nextTrack() }, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Rounded.SkipNext, "下一首", tint = Color.White, modifier = Modifier.size(skipIconDp))
            }
        }

        // Playback Rate
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            val rateLabel = if (player.playbackRate % 1f == 0f) "${player.playbackRate.toInt()}×" else "${player.playbackRate}×"
            Box(
                Modifier
                    .size(width = 40.dp, height = 32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (rateHighlighted) Color.White.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable {
                        val idx = rates.indexOfFirst { abs(it - player.playbackRate) < 0.05f }.takeIf { it >= 0 } ?: 1
                        player.updatePlaybackRate(rates[(idx + 1) % rates.size])
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(rateLabel, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = if (rateHighlighted) 1f else 0.68f))
            }
        }
    }
}

@Composable
private fun CodaPanelToggle(
    icon: ImageVector,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(width = 38.dp, height = 36.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) Color.White.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = Color.White.copy(alpha = if (active) 1f else 0.65f), modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun CodaPortraitUtilityBtn(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.height(44.dp), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(width = 42.dp, height = 36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (active) Color.White.copy(alpha = 0.18f) else Color.Transparent)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, label, tint = Color.White.copy(alpha = if (active) 1f else 0.70f), modifier = Modifier.size(20.dp))
        }
    }
}

// ==================== In-Place Queue & Tools Panels ====================

@Composable
private fun CodaInlineQueuePanel(
    player: MusicPlayerController,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("待播清单", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text("${player.queue.size} 首 · ${player.playMode.label}", fontSize = 13.sp, color = Color.White.copy(alpha = 0.56f))
        }

        if (player.queue.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("当前播放队列为空", fontSize = 15.sp, color = Color.White.copy(alpha = 0.55f))
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.04f to Color.Black,
                                0.92f to Color.Black,
                                1.0f to Color.Transparent,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    },
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(player.queue, key = { idx, t -> "iq-$idx-${t.id}" }) { _, t ->
                    val on = player.currentTrack?.id == t.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (on) Color.White.copy(alpha = 0.14f) else Color.Transparent)
                            .clickable { player.play(t, player.queue) }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        YMCoverImage(t.coverURL, Modifier.size(44.dp), corner = 7.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(t.title, fontSize = 14.5.sp, fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, color = if (on) Color.White else Color.White.copy(alpha = 0.88f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(t.artist, fontSize = 12.sp, color = Color.White.copy(alpha = 0.55f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (on) {
                            CodaPlayingEqualizer(active = player.isPlaying, color = Color.White, height = 13.dp)
                        }
                        IconButton(onClick = { player.removeFromQueue(t.id) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.Close, "移除", tint = Color.White.copy(alpha = 0.45f), modifier = Modifier.size(16.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CodaInlineToolsPanel(
    track: MusicTrack,
    player: MusicPlayerController,
    alts: List<MusicAlternative>,
    loadingAlts: Boolean,
    onProbe: () -> Unit,
    onOpenSignal: () -> Unit,
    onOpenEffects: () -> Unit,
    onOpenSleep: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("音源与音效", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = Color.White)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable(onClick = onOpenSignal),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.GraphicEq, null, tint = Color.White, modifier = Modifier.size(17.dp))
                Text("音质与链路", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
            }
            Row(
                Modifier
                    .weight(1f)
                    .height(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (player.fxStore.settings.on) YMColors.Lime.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.14f))
                    .clickable(onClick = onOpenEffects),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Tune, null, tint = Color.White, modifier = Modifier.size(17.dp))
                Text(
                    if (player.fxStore.settings.on) "均衡器 · ${player.fxStore.settings.preset}" else "均衡器",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                Modifier
                    .width(84.dp)
                    .height(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable(onClick = onOpenSleep),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Bedtime, null, tint = Color.White, modifier = Modifier.size(16.dp))
                Text(
                    player.sleepRemainingSec?.let { "${maxOf(1, it / 60)}分" } ?: "定时",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("可用音源线路", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.76f))
                Spacer(Modifier.weight(1f))
                Row(
                    Modifier.clickable(onClick = onProbe),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Rounded.Refresh, null, tint = Color.White.copy(alpha = 0.76f), modifier = Modifier.size(14.dp))
                    Text("重新探测", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.76f))
                }
            }
            when {
                loadingAlts -> Row(Modifier.padding(vertical = 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                    Text("正在探测各音源线路…", fontSize = 13.sp, color = Color.White.copy(alpha = 0.65f))
                }
                alts.isEmpty() -> Text("点右上角「重新探测」并行查找「${track.title}」其他可用音源", fontSize = 13.sp, color = Color.White.copy(alpha = 0.55f), modifier = Modifier.padding(vertical = 10.dp))
                else -> alts.forEach { alt ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.10f))
                            .clickable { player.switchToAlternative(alt) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("${alt.displaySourceName} · ${alt.qualityLabel}", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color.White)
                            Text("${alt.track.title} · ${alt.track.artist}", fontSize = 12.sp, color = Color.White.copy(alpha = 0.58f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        val isFull = alt.entitlement == MusicEntitlement.FULL
                        Text(
                            if (isFull) "直连" else "试听",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isFull) Color(0xFF0A0A0D) else Color.White,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(if (isFull) YMColors.Lime else Color.White.copy(alpha = 0.18f))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

// ==================== Coda / Apple Music Style Lyrics Stage ====================

@Composable
private fun CodaLyricsStage(
    trackId: String,
    trackTitle: String,
    trackArtist: String,
    lyrics: List<MusicLyricLine>,
    activeIndex: Int,
    isVisible: Boolean,
    isLargeSplit: Boolean,
    showTrans: Boolean,
    showRoma: Boolean,
    onToggleTrans: () -> Unit,
    onToggleRoma: () -> Unit,
    onCloseToCover: (() -> Unit)?,
    onSeek: (Double) -> Unit,
) {
    val listState = rememberLazyListState()
    var viewportHeightPx by remember { mutableIntStateOf(0) }
    var snapped by remember(trackId, lyrics.size) { mutableStateOf(false) }

    fun centerOffsetPx(): Int {
        val h = if (viewportHeightPx > 0) viewportHeightPx else listState.layoutInfo.viewportSize.height
        return -((h * 0.34f).toInt().coerceAtLeast(150))
    }

    LaunchedEffect(isVisible, trackId, lyrics.size, viewportHeightPx > 0) {
        if (isVisible && lyrics.isNotEmpty() && viewportHeightPx > 0) {
            val target = activeIndex.coerceIn(0, lyrics.lastIndex)
            runCatching { listState.scrollToItem(target, centerOffsetPx()) }
            snapped = true
        } else if (!isVisible) {
            snapped = false
        }
    }

    LaunchedEffect(activeIndex, isVisible) {
        if (isVisible && lyrics.isNotEmpty() && snapped && viewportHeightPx > 0) {
            val target = activeIndex.coerceIn(0, lyrics.lastIndex)
            runCatching { listState.animateScrollToItem(target, centerOffsetPx()) }
        }
    }

    val primarySp = if (isLargeSplit) 27 else 22
    val inactiveSp = if (isLargeSplit) 23 else 19
    val hPad = if (isLargeSplit) 16.dp else 24.dp

    Column(Modifier.fillMaxSize()) {
        if (lyrics.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clickable(enabled = onCloseToCover != null) { onCloseToCover?.invoke() },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("暂无同步歌词", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.70f))
                    Text("$trackTitle — $trackArtist", fontSize = 13.5.sp, color = Color.White.copy(alpha = 0.46f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .onSizeChanged { if (it.height > 0 && it.height != viewportHeightPx) viewportHeightPx = it.height }
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.10f to Color.Black,
                                0.86f to Color.Black,
                                1.0f to Color.Transparent,
                            ),
                            blendMode = BlendMode.DstIn,
                        )
                    },
                contentPadding = PaddingValues(horizontal = hPad, vertical = 130.dp),
                verticalArrangement = Arrangement.spacedBy(if (isLargeSplit) 24.dp else 20.dp),
            ) {
                itemsIndexed(lyrics, key = { _, l -> l.id }) { idx, line ->
                    val signedDist = idx - activeIndex
                    val absDist = abs(signedDist)
                    val isCurrent = absDist == 0
                    val alpha = when {
                        isCurrent -> 1.0f
                        signedDist < 0 -> 0.30f
                        else -> (0.58f - absDist * 0.055f).coerceAtLeast(0.28f)
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSeek(line.time) },
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        if (showRoma && !line.romaji.isNullOrBlank()) {
                            Text(
                                text = line.romaji,
                                fontSize = if (isLargeSplit) 14.sp else 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White.copy(alpha = if (isCurrent) 0.74f else alpha * 0.72f),
                            )
                        }
                        Text(
                            text = line.text,
                            fontSize = if (isCurrent) primarySp.sp else inactiveSp.sp,
                            fontWeight = FontWeight.Bold,
                            lineHeight = if (isCurrent) (primarySp + 9).sp else (inactiveSp + 8).sp,
                            color = Color.White.copy(alpha = alpha),
                        )
                        if (showTrans && !line.translation.isNullOrBlank()) {
                            Text(
                                text = line.translation,
                                fontSize = if (isLargeSplit) 16.5.sp else 14.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = Color.White.copy(alpha = if (isCurrent) 0.78f else alpha * 0.78f),
                            )
                        }
                    }
                }
            }
        }

        // Bottom subtle annotation bar (封面 + 音 + 译)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = hPad, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (onCloseToCover != null) {
                Row(
                    modifier = Modifier
                        .height(28.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable(onClick = onCloseToCover)
                        .padding(horizontal = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Rounded.Photo, null, tint = Color.White.copy(alpha = 0.78f), modifier = Modifier.size(13.dp))
                    Text("封面", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Color.White.copy(alpha = 0.78f))
                }
            }
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .size(width = 32.dp, height = 28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = if (showRoma) 0.22f else 0.08f))
                    .clickable(onClick = onToggleRoma),
                contentAlignment = Alignment.Center,
            ) {
                Text("音", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = if (showRoma) 1f else 0.62f))
            }
            Box(
                modifier = Modifier
                    .size(width = 32.dp, height = 28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = if (showTrans) 0.22f else 0.08f))
                    .clickable(onClick = onToggleTrans),
                contentAlignment = Alignment.Center,
            ) {
                Text("译", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White.copy(alpha = if (showTrans) 1f else 0.62f))
            }
        }
    }
}

private fun fmtSec(sec: Double): String {
    val s = sec.toInt().coerceAtLeast(0)
    return String.format(Locale.US, "%d:%02d", s / 60, s % 60)
}
