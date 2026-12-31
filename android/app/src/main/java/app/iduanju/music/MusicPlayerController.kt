package app.iduanju.music

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import app.iduanju.MainActivity
import app.iduanju.ui.player.DecoderCaps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

enum class MusicPlayMode(val label: String) {
    LOOP_ALL("列表循环"),
    LOOP_ONE("单曲循环"),
    SHUFFLE("随机播放");

    val next: MusicPlayMode
        get() = when (this) {
            LOOP_ALL -> LOOP_ONE
            LOOP_ONE -> SHUFFLE
            SHUFFLE -> LOOP_ALL
        }
}

/**
 * Real background-capable Android music engine powered by Media3 ExoPlayer + MediaSessionService.
 * - Direct CDN / NAS / LRU offline cache playback (zero relay server).
 * - Remaining-60s next-track pre-resolve for gapless screen-off transitions (cancelled on any track change).
 * - Smooth 180ms fade-out pause & 500ms fade-in smart resume coordinated by [AppAudioArbiter].
 * - `ACTION_AUDIO_BECOMING_NOISY` listener enforces anti-speaker-blast guard on headphone unplug.
 * - Sleep timer with 30s smooth fade-out.
 */
private const val MUSIC_PRE_RESOLVE_WINDOW_SEC = 60.0
/**
 * 单次音源解析总预算：到点按「解析失败」处理（自动换源/跳下一首），`isLoading` 不允许无限转圈。
 * 必须 > LX 单轮预算 35s（`MusicLXSource.resolveAudio totalBudgetMs`）+ 主插件 20s，否则会误判「无可用源」。
 */
private const val RESOLVE_TOTAL_TIMEOUT_MS = 60_000L
/** 回到前台时还在转圈超过这个时长（> 解析总预算），才认为是真的卡住并按当前进度重试同一首。 */
private const val FOREGROUND_STUCK_RESOLVE_MS = 70_000L
/** 解析期间 Partial WakeLock 的安全上限（防止异常路径泄漏）；正常路径在解析结束时立刻释放。 */
private const val RESOLVE_WAKE_LOCK_TIMEOUT_MS = 120_000L

@OptIn(UnstableApi::class)
class MusicPlayerController(
    private val ctx: Context,
    private val store: MusicStore,
) {
    private val appCtx = ctx.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val okHttp = OkHttpClient.Builder()
        .proxy(java.net.Proxy.NO_PROXY)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    /**
     * 解析音源期间持 Partial WakeLock。切歌空窗里 ExoPlayer 已经暂停（它自带的唤醒锁随播放状态释放），
     * 灭屏后 CPU 会立刻休眠 → 解析线程 / 网络请求被冻结、协程超时定时器也不走，
     * 表现就是「后台卡几分钟不播，切回前台才弹无可用源并跳过」。
     */
    private val resolveWakeLock: PowerManager.WakeLock =
        (appCtx.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "idj:music-resolve")
            .apply { setReferenceCounted(false) }
    private var resolveWakeLocks = 0

    private fun acquireResolveWakeLock() {
        resolveWakeLocks++
        runCatching { if (!resolveWakeLock.isHeld) resolveWakeLock.acquire(RESOLVE_WAKE_LOCK_TIMEOUT_MS) }
    }

    private fun releaseResolveWakeLock() {
        resolveWakeLocks = (resolveWakeLocks - 1).coerceAtLeast(0)
        if (resolveWakeLocks == 0) runCatching { if (resolveWakeLock.isHeld) resolveWakeLock.release() }
    }

    var currentTrack by mutableStateOf<MusicTrack?>(null)
        private set
    var queue by mutableStateOf<List<MusicTrack>>(emptyList())
        private set
    var currentIndex by mutableIntStateOf(0)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var isLoading by mutableStateOf(false)
        private set
    var activeQualityLabel by mutableStateOf("")
        private set
    var activeEntitlement by mutableStateOf(MusicEntitlement.FULL)
        private set
    var currentTime by mutableDoubleStateOf(0.0)
        private set
    var duration by mutableDoubleStateOf(0.0)
        private set
    var lyrics by mutableStateOf<List<MusicLyricLine>>(emptyList())
        private set
    var activeLyricIndex by mutableIntStateOf(0)
        private set
    var signalPath by mutableStateOf<MusicSignalPath?>(null)
        private set
    var statusMessage by mutableStateOf<String?>(null)
        private set
    private var playModeState by mutableStateOf(MusicPlayMode.LOOP_ALL)
    /** 播放模式：改动同时落盘/进同步会话（跨端一致）。 */
    var playMode: MusicPlayMode
        get() = playModeState
        set(value) {
            if (playModeState == value) return
            playModeState = value
            persistSession()
        }
    var playbackRate by mutableFloatStateOf(1.0f)
        private set
    var showFullPlayer by mutableStateOf(false)
    var miniBarDismissed by mutableStateOf(false)
    var sleepRemainingSec by mutableStateOf<Int?>(null)
        private set
    var immersiveHolders by mutableStateOf<Set<String>>(emptySet())
        private set

    val fxStore: MusicFXStore = MusicFXStore(appCtx) { refreshSignalPathOutput() }
    val audioRoute: MusicAudioRouteMonitor = MusicAudioRouteMonitor(appCtx) { refreshSignalPathOutput() }

    val hasActiveSession: Boolean get() = currentTrack != null && !miniBarDismissed
    val shouldShowGlobalMiniBar: Boolean get() = hasActiveSession && !showFullPlayer && immersiveHolders.isEmpty()
    val changing: Boolean get() = isLoading || activeLoadJob?.isActive == true

    fun enterImmersive(holderId: String) { immersiveHolders = immersiveHolders + holderId }
    fun leaveImmersive(holderId: String) { immersiveHolders = immersiveHolders - holderId }

    private var currentStreamUrl: String = ""
    private var failureRetryCount = 0
    private var autoSkipStreak = 0
    private var previewUpgradedTrackId: String? = null
    /** 从会话恢复、尚未解析音源时的续播位置（秒）；真正的播放从 [startTrack] 的 resumeSec 消费它。 */
    private var pendingResumeSec: Double = 0.0
    /** 恢复态：队列/曲目来自会话，exo 还没建立（点播放先解析音源并按 [pendingResumeSec] 续播）。 */
    private var sessionNeedsLoad: Boolean = false
    /** 会话落盘去抖：会话键（曲目/队列长度/索引/模式）相同且进度差 < [SESSION_SAVE_INTERVAL_SEC] 秒就不重复写。 */
    private var lastSavedSessionKey: String = ""
    private var lastSavedSessionSec: Double = -100.0

    private var exo: ExoPlayer? = null
    internal var mediaSession: MediaSession? = null
        private set

    private var activeLoadJob: Job? = null
    private var pollJob: Job? = null
    private var fadeJob: Job? = null
    private var sleepJob: Job? = null
    private var preResolvedNext: Pair<String, MusicProviderHub.ResolvedAudio>? = null
    private var preResolvingId: String? = null
    private var preResolveJob: Deferred<MusicProviderHub.ResolvedAudio?>? = null
    /** 递增代际：切歌/换源后旧任务返回的结果一律丢弃（协程取消拦不住阻塞在 IO 上的解析）。 */
    private var preResolveGen = 0
    /** 已预解析失败过的曲目：同一首在一次播放里只尝试一次，避免 60 秒窗口内反复打音源。 */
    private var preResolveFailedId: String? = null
    /** 随机播放时提前定死的下一首 id，让预解析目标与 nextTrack() 实际播放的一致。 */
    private var shuffleNextId: String? = null
    /** 本次加载（`isLoading = true`）开始的时刻（elapsedRealtime），用于回前台判断解析是否卡住。 */
    private var loadStartedAtMs: Long = 0L

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                AppAudioArbiter.handleHeadphoneUnplugged()
                pauseImmediate()
            }
        }
    }

    init {
        AppAudioArbiter.musicHooks = object : AppAudioArbiter.MusicHooks {
            override fun isPlaying(): Boolean = this@MusicPlayerController.isPlaying
            override fun fadeOutAndPause() = this@MusicPlayerController.fadeOutAndPause()
            override fun fadeInAndResume() = this@MusicPlayerController.fadeInAndResume()
        }
        runCatching {
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            if (Build.VERSION.SDK_INT >= 33) {
                appCtx.registerReceiver(noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                appCtx.registerReceiver(noisyReceiver, filter)
            }
        }
        // 上次播放会话（本机落盘或同步回来的）→ 音乐页直接有播放控制栏，点播放才解析音源并续播（不自动出声）。
        runCatching { restoreSession(store.playbackSession) }
    }

    private fun ensurePlayer(): ExoPlayer {
        exo?.let { return it }
        val attrs = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val eqProcessor = MusicFXAudioProcessor()
        val renderersFactory = object : androidx.media3.exoplayer.DefaultRenderersFactory(appCtx) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): androidx.media3.exoplayer.audio.AudioSink {
                return androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(eqProcessor))
                    .build()
            }
        }.setEnableDecoderFallback(true)
            .setExtensionRendererMode(androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)

        val p = ExoPlayer.Builder(appCtx, renderersFactory)
            .setAudioAttributes(attrs, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        p.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
                if (playing) {
                    autoSkipStreak = 0
                    runCatching { appCtx.startService(Intent(appCtx, MusicPlaybackService::class.java)) }
                    startPoller()
                } else {
                    stopPoller()
                    val posSec = (p.currentPosition.coerceAtLeast(0L)) / 1000.0
                    if (kotlin.math.abs(currentTime - posSec) >= 0.05) {
                        currentTime = posSec
                        if (showFullPlayer) updateActiveLyric(posSec)
                    }
                    persistSession(force = true)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_READY) {
                    isLoading = false
                    val durMs = p.duration
                    if (durMs > 1000L) {
                        val d = durMs / 1000.0
                        duration = d
                        val cur = currentTrack
                        if (cur != null && cur.duration > 75.0 && d in 10.0..65.0 && d < cur.duration * 0.55 && activeEntitlement != MusicEntitlement.PREVIEW) {
                            activeEntitlement = MusicEntitlement.PREVIEW
                            val secInt = kotlin.math.round(d).toInt()
                            if (!activeQualityLabel.contains("试听")) {
                                activeQualityLabel = "$activeQualityLabel · ${secInt}s试听"
                            }
                            currentTrack = cur.copy(qualityLabel = activeQualityLabel, entitlementName = MusicEntitlement.PREVIEW.name)
                            if (store.settings.autoFallback && previewUpgradedTrackId != cur.id && currentStreamUrl.isNotBlank()) {
                                previewUpgradedTrackId = cur.id
                                val failedUrl = currentStreamUrl
                                statusMessage = "检测到 ${secInt}s 试听片段，正在自动换源完整版…"
                                scope.launch {
                                    val fb = MusicProviderHub.resolveFallbackStream(cur, failedUrl, store.cookieMap(), requireFull = true)
                                    if (fb != null && currentTrack?.id == cur.id) {
                                        loadResolved(fb, cur, isRetry = true, seekSec = currentTime)
                                        statusMessage = "已自动换源完整版（${fb.qualityLabel}）"
                                    } else if (currentTrack?.id == cur.id) {
                                        statusMessage = "当前音频仅返回 ${secInt} 秒试听片段，可点「换源」或登录账号听完整版"
                                    }
                                }
                            } else {
                                statusMessage = "当前音频仅返回 ${secInt} 秒试听片段，可点「换源」或登录账号听完整版"
                            }
                        }
                    }
                } else if (playbackState == Player.STATE_ENDED) {
                    handleTrackEnded()
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val track = currentTrack ?: return
                if (failureRetryCount < 2 && currentStreamUrl.isNotBlank()) {
                    failureRetryCount++
                    statusMessage = "主源异常，正在自动换源…"
                    val failedUrl = currentStreamUrl
                    scope.launch {
                        val fb = MusicProviderHub.resolveFallbackStream(track, failedUrl, store.cookieMap())
                        if (fb != null && currentTrack?.id == track.id) {
                            loadResolved(fb, track, isRetry = true)
                        } else if (currentTrack?.id == track.id) {
                            autoAdvanceAfterFailure(track, "当前流播放异常")
                        }
                    }
                } else {
                    autoAdvanceAfterFailure(track, "当前流播放异常")
                }
            }
        })

        val openIntent = PendingIntent.getActivity(
            appCtx,
            1002,
            Intent(appCtx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val wrapped = object : ForwardingPlayer(p) {
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .add(Player.COMMAND_SEEK_TO_NEXT)
                    .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .build()

            override fun hasNextMediaItem(): Boolean = queue.size > 1
            override fun hasPreviousMediaItem(): Boolean = queue.isNotEmpty()
            override fun seekToNext() = nextTrack(userInitiated = true)
            override fun seekToNextMediaItem() = nextTrack(userInitiated = true)
            override fun seekToPrevious() = previousTrack()
            override fun seekToPreviousMediaItem() = previousTrack()
        }

        mediaSession = MediaSession.Builder(appCtx, wrapped)
            .setId("idj-music")
            .setSessionActivity(openIntent)
            .build()

        exo = p
        return p
    }

    private fun stopPoller() {
        pollJob?.cancel()
        pollJob = null
    }

    private fun startPoller() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive) {
                val p = exo
                if (p == null || currentTrack == null || !p.isPlaying) break
                val posSec = (p.currentPosition.coerceAtLeast(0L)) / 1000.0
                if (kotlin.math.abs(currentTime - posSec) >= 0.05) {
                    currentTime = posSec
                }
                val durMs = p.duration
                if (durMs > 1000L) {
                    val durSec = durMs / 1000.0
                    if (kotlin.math.abs(duration - durSec) >= 0.25) {
                        duration = durSec
                    }
                }
                if (showFullPlayer) updateActiveLyric(posSec)
                maybePreResolveNext(posSec)
                persistSession()
                delay(250)
            }
            pollJob = null
        }
    }

    fun play(track: MusicTrack, list: List<MusicTrack>? = null, openFull: Boolean = false) {
        if (!list.isNullOrEmpty()) {
            queue = list
            currentIndex = list.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        } else {
            val idx = queue.indexOfFirst { it.id == track.id }
            if (idx >= 0) {
                currentIndex = idx
            } else {
                queue = listOf(track) + queue
                currentIndex = 0
            }
        }
        // 换了歌单：随机模式预定的下一首不再有效
        shuffleNextId = null
        miniBarDismissed = false
        if (openFull) showFullPlayer = true
        startTrack(track)
    }

    /**
     * 恢复播放会话：只装队列/曲目/进度/播放模式，不解析音源、不自动播放。
     * 控制栏（[hasActiveSession]）随之出现，点播放由 [togglePlayPause] 按 [pendingResumeSec] 续播。
     */
    internal fun restoreSession(session: app.iduanju.data.MusicPlaybackSession?) {
        if (session == null || currentTrack != null) return
        val queueTracks = session.queue.toMutableList()
        val idxInQueue = queueTracks.indexOfFirst { it.id == session.track.id }
        if (idxInQueue >= 0) {
            // 会话里的曲目元数据最新（带音质/权益），覆盖队列里那份
            queueTracks[idxInQueue] = session.track
        } else {
            val insertAt = session.index.coerceIn(0, queueTracks.size)
            queueTracks.add(insertAt, session.track)
        }
        queue = queueTracks
        currentIndex = queueTracks.indexOfFirst { it.id == session.track.id }.coerceAtLeast(0)
        playModeState = session.playMode
        currentTrack = session.track
        currentTime = session.positionSec.coerceAtLeast(0.0)
        duration = session.track.duration.coerceAtLeast(1.0)
        miniBarDismissed = false
        sessionNeedsLoad = true
        pendingResumeSec = currentTime
        lastSavedSessionKey = ""
        lastSavedSessionSec = -100.0
    }

    /** 幂等兜底：播放器空空如也、但落盘/同步里存着播放会话时补装一次（只装会话，不解析音源、不出声）。 */
    internal fun ensureSessionRestored() {
        if (currentTrack == null) restoreSession(store.playbackSession)
    }

    /**
     * App 回到前台时调用。在后台解析音源时，系统会限流后台网络/冻结进程（前台服务被降级时尤其明显），
     * 表现为一直转圈、回到前台几秒后才恢复。这里兜底：还在转圈且已经卡了超过 [FOREGROUND_STUCK_RESOLVE_MS]，
     * 就按当前进度重试同一首（先重试、不直接跳走）。
     */
    fun onAppForeground() {
        if (!isLoading) return
        val track = currentTrack ?: return
        val startedAt = loadStartedAtMs
        if (startedAt <= 0L || SystemClock.elapsedRealtime() - startedAt < FOREGROUND_STUCK_RESOLVE_MS) return
        startTrack(track, resumeSec = currentTime)
        statusMessage = "已恢复解析「${track.title}」"
    }

    /** 同步合并后拿到更新的会话：本机还没真正播起来（空会话或仍是恢复态）才采用，播放中不打扰。 */
    internal fun adoptSyncedSession(session: app.iduanju.data.MusicPlaybackSession?) {
        if (session == null) return
        if (currentTrack != null && !sessionNeedsLoad) return
        if (sessionNeedsLoad && currentTrack?.id == session.track.id &&
            kotlin.math.abs(pendingResumeSec - session.positionSec) < 1.0 &&
            playMode == session.playMode
        ) return
        currentTrack = null
        sessionNeedsLoad = false
        pendingResumeSec = 0.0
        restoreSession(session)
    }

    /**
     * 把当前会话（曲目/队列 id/进度/播放模式）落盘并交给 `portable.music.playback`。
     * [force] = true 时忽略去抖（退出、暂停这类关键时机）。
     */
    internal fun persistSession(force: Boolean = false) {
        val track = currentTrack
        if (track == null) {
            if (store.playbackSession != null) store.savePlaybackSession(null)
            lastSavedSessionKey = ""
            lastSavedSessionSec = -100.0
            return
        }
        val posSec = if (sessionNeedsLoad) pendingResumeSec else currentTime.coerceAtLeast(0.0)
        // 本机持久化存整个队列（重启后随机/列表模式仍覆盖整张歌单）；同步归档的 60 首窗口由 encodeForSync 负责
        val key = "${track.id}|${queue.size}|$currentIndex|${playMode.name}"
        if (!force && key == lastSavedSessionKey && kotlin.math.abs(posSec - lastSavedSessionSec) < SESSION_SAVE_INTERVAL_SEC) return
        lastSavedSessionKey = key
        lastSavedSessionSec = posSec
        store.savePlaybackSession(
            app.iduanju.data.MusicPlaybackSession(
                track = track,
                queue = queue.toList(),
                index = currentIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0)),
                positionSec = posSec,
                playMode = playMode,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
    }

    private companion object {
        /** 会话进度落盘间隔（秒）：播放中每次 tick 都过一遍去抖，够用且不折腾闪存。 */
        const val SESSION_SAVE_INTERVAL_SEC = 15.0
    }

    fun togglePlayPause() {
        val track = currentTrack ?: return
        val p = exo
        if (p == null || sessionNeedsLoad) {
            // 恢复出来的会话还没解析音源：按保存的进度续播
            sessionNeedsLoad = false
            startTrack(track, resumeSec = pendingResumeSec)
            return
        }
        if (p.isPlaying) {
            pauseImmediate()
            AppAudioArbiter.clearPendingResume()
        } else {
            AppAudioArbiter.claim(AppAudioArbiter.Owner.MUSIC)
            fadeJob?.cancel()
            p.volume = 1f
            p.playbackParameters = PlaybackParameters(playbackRate)
            p.play()
            isPlaying = true
        }
    }

    fun updatePlaybackRate(rate: Float) {
        playbackRate = rate.coerceIn(0.5f, 2.0f)
        exo?.playbackParameters = PlaybackParameters(playbackRate)
    }

    fun nextTrack(userInitiated: Boolean = true) {
        if (queue.isEmpty()) return
        val nextIdx = pendingNextIndex(create = true).takeIf { it in queue.indices }
            ?: (currentIndex + 1) % queue.size
        // 随机模式下预定的下一首已被消费，下一次再重新随机
        if (playMode == MusicPlayMode.SHUFFLE) shuffleNextId = null
        currentIndex = nextIdx
        startTrack(queue[nextIdx])
    }

    /// 一首歌所有音源都不可用时自动跳下一首；整张歌单连续失败则停止，避免死循环。
    private fun autoAdvanceAfterFailure(track: MusicTrack, message: String) {
        isLoading = false
        isPlaying = false
        if (queue.size <= 1) {
            statusMessage = "$message（当前队列只有这一首，没有下一首可跳），请点「换源」或换个歌单播放"
            return
        }
        autoSkipStreak++
        if (autoSkipStreak >= queue.size) {
            autoSkipStreak = 0
            statusMessage = "歌单内连续 ${queue.size} 首都无法播放，已停止自动跳过"
            return
        }
        nextTrack(userInitiated = false)
        statusMessage = "「${track.title}」无可用音源，已自动跳过"
    }

    fun previousTrack() {
        if (queue.isEmpty()) return
        if (currentTime > 4.0) {
            seekTo(0.0)
            return
        }
        val prevIdx = (currentIndex - 1 + queue.size) % queue.size
        currentIndex = prevIdx
        startTrack(queue[prevIdx])
    }

    fun seekTo(seconds: Double) {
        val clamped = seconds.coerceIn(0.0, duration.coerceAtLeast(0.1))
        currentTime = clamped
        if (sessionNeedsLoad) pendingResumeSec = clamped
        exo?.seekTo((clamped * 1000.0).toLong())
        updateActiveLyric(clamped)
        persistSession()
    }

    fun switchToAlternative(alt: MusicAlternative) {
        val track = currentTrack ?: return
        val resumeSec = currentTime
        alt.lxSourceId?.let { lxId ->
            val lxStore = app.iduanju.IdjApp.instance.lxMusicStore
            lxStore.setEnabled(lxId, true)
            lxStore.promote(lxId)
            invalidatePreResolve()
        }
        val resolved = MusicProviderHub.ResolvedAudio(
            url = alt.streamURL,
            headers = alt.headers,
            actualSource = alt.source,
            qualityLabel = alt.qualityLabel,
            entitlement = alt.entitlement,
            isCached = false,
        )
        loadResolved(resolved, track, seekSec = resumeSec)
        statusMessage = "已切换至 ${alt.displaySourceName} · ${alt.qualityLabel}"
    }

    /** Quickly activates & promotes a chosen LX Music source and immediately re-resolves the active track. */
    fun switchLxSourceAndResolve(cfg: LXMusicSourceConfig) {
        val lxStore = app.iduanju.IdjApp.instance.lxMusicStore
        lxStore.setEnabled(cfg.id, true)
        lxStore.promote(cfg.id)
        lxStore.setPrefer(true)
        invalidatePreResolve()
        val track = currentTrack ?: return
        val resumeSec = currentTime
        val wasPlaying = isPlaying
        store.removeCachedFile(track)
        activeLoadJob?.cancel()
        isLoading = true
        loadStartedAtMs = SystemClock.elapsedRealtime()
        statusMessage = "正在通过「${cfg.name}」重新解析…"
        activeLoadJob = scope.launch {
            val resolved = resolveWithTimeout {
                LXMusicRuntime.resolveFromSource(
                    cfg = cfg,
                    track = track,
                    preferredQuality = store.settings.preferredQuality,
                    requireEnabled = false,
                ) ?: MusicProviderHub.resolveStream(
                    track = track,
                    cachedFilePath = null,
                    enabledSources = store.enabledOnlineSources,
                    nasTracks = store.nasTracks,
                    cookies = store.cookieMap(),
                    autoFallback = store.settings.autoFallback,
                    preferredQuality = store.settings.preferredQuality,
                )
            }
            if (currentTrack?.id != track.id) return@launch
            if (resolved != null) {
                loadResolved(resolved, track, seekSec = resumeSec, autoPlay = wasPlaying)
                statusMessage = "已切至优先音源「${cfg.name}」（${resolved.qualityLabel}）"
            } else {
                isLoading = false
                statusMessage = "「${cfg.name}」暂无法解析此曲，已置顶供后续优先使用"
            }
        }
    }

    fun switchQuality(quality: MusicAudioQuality) {
        store.updateSettings { it.copy(preferredQualityId = quality.id) }
        invalidatePreResolve()
        val track = currentTrack ?: return
        if (track.source.isNAS || track.source == MusicSourceKind.ITUNES) {
            statusMessage = "已将默认音质设为 ${quality.label}（当前音源为固定原流）"
            return
        }
        val resumeSec = currentTime
        val wasPlaying = isPlaying
        store.removeCachedFile(track)
        val enabled = store.enabledOnlineSources
        val nas = store.nasTracks
        val cookies = store.cookieMap()
        val autoFallback = store.settings.autoFallback
        activeLoadJob?.cancel()
        isLoading = true
        loadStartedAtMs = SystemClock.elapsedRealtime()
        statusMessage = "正在切换至 ${quality.label}…"
        activeLoadJob = scope.launch {
            val resolved = resolveWithTimeout {
                MusicProviderHub.resolveStream(
                    track = track,
                    cachedFilePath = null,
                    enabledSources = enabled,
                    nasTracks = nas,
                    cookies = cookies,
                    autoFallback = autoFallback,
                    preferredQuality = quality,
                )
            }
            if (currentTrack?.id != track.id) return@launch
            if (resolved != null) {
                loadResolved(resolved, track, seekSec = resumeSec, autoPlay = wasPlaying)
                statusMessage = "已切换音质：${resolved.qualityLabel}"
                if (!resolved.isCached && !resolved.url.startsWith("file://") && resolved.entitlement == MusicEntitlement.FULL) {
                    backgroundCacheIfEligible(resolved.url, resolved.headers, track)
                }
            } else {
                isLoading = false
                statusMessage = "切换 ${quality.label} 失败，保持原音质"
            }
        }
    }

    fun addToQueueNext(track: MusicTrack) {
        if (queue.isEmpty()) {
            play(track)
            return
        }
        val next = queue.toMutableList()
        val insertAt = (currentIndex + 1).coerceAtMost(next.size)
        next.add(insertAt, track)
        queue = next
        // 队列变了：随机模式预定的下一首作废（预解析会按新的下一首重来）
        shuffleNextId = null
        persistSession(force = true)
        statusMessage = "已加入下一首：${track.title}"
    }

    fun removeFromQueue(index: Int) {
        if (index !in queue.indices) return
        val removingCurrent = (index == currentIndex)
        val wasPlaying = isPlaying
        val next = queue.toMutableList()
        next.removeAt(index)
        queue = next
        shuffleNextId = null
        if (queue.isEmpty()) {
            pauseImmediate()
            currentTrack = null
            currentIndex = 0
            currentTime = 0.0
            duration = 0.0
            showFullPlayer = false
            miniBarDismissed = true
            AppAudioArbiter.clearPendingResume()
            persistSession(force = true)
            runCatching { appCtx.stopService(Intent(appCtx, MusicPlaybackService::class.java)) }
            return
        }
        if (index < currentIndex) {
            currentIndex = (currentIndex - 1).coerceAtLeast(0)
            return
        }
        if (removingCurrent) {
            currentIndex = index % queue.size
            val nextTrack = queue[currentIndex]
            if (wasPlaying) {
                startTrack(nextTrack)
            } else {
                pauseImmediate()
                currentTrack = nextTrack
                currentTime = 0.0
                duration = nextTrack.duration.coerceAtLeast(1.0)
            }
        }
    }

    fun removeFromQueue(trackId: String) {
        val idx = queue.indexOfFirst { it.id == trackId }
        if (idx >= 0) removeFromQueue(idx)
    }

    fun dismissMiniBar() {
        pauseImmediate()
        miniBarDismissed = true
        AppAudioArbiter.clearPendingResume()
        runCatching { appCtx.stopService(Intent(appCtx, MusicPlaybackService::class.java)) }
    }

    fun setSleepTimer(minutes: Int?) {
        sleepJob?.cancel()
        sleepJob = null
        if (minutes == null || minutes <= 0) {
            sleepRemainingSec = null
            return
        }
        sleepRemainingSec = minutes * 60
        sleepJob = scope.launch {
            while (isActive) {
                val rem = sleepRemainingSec ?: break
                if (rem <= 0) break
                delay(1000)
                val next = (sleepRemainingSec ?: 1) - 1
                sleepRemainingSec = next
                if (next in 1..30) {
                    exo?.volume = (next / 30f).coerceIn(0.05f, 1f)
                }
                if (next <= 0) {
                    pauseImmediate()
                    exo?.volume = 1f
                    sleepRemainingSec = null
                    statusMessage = "睡眠定时已结束"
                    break
                }
            }
        }
    }

    private fun startTrack(track: MusicTrack, resumeSec: Double = 0.0) {
        activeLoadJob?.cancel()
        fadeJob?.cancel()
        // 切歌：取走上一首预解析好的结果（命中就直接用）
        val cachedPre = preResolvedNext?.takeIf { it.first == track.id }?.second
        // 这一首的预解析还在途：接力 await 它的结果，别取消重来（后台最怕重新走一遍解析空窗）
        val inflightPre = preResolveJob?.takeIf { it.isActive && preResolvingId == track.id }
        if (inflightPre != null) preResolveJob = null
        invalidatePreResolve()
        // 先停掉上一首：新歌解析最长 35 秒，不能让旧音频继续响着（界面上已经是新歌了）
        exo?.pause()
        isPlaying = false
        previewUpgradedTrackId = null
        currentTrack = track
        sessionNeedsLoad = false
        pendingResumeSec = 0.0
        currentTime = resumeSec.coerceAtLeast(0.0)
        duration = track.duration.coerceAtLeast(1.0)
        lyrics = emptyList()
        activeLyricIndex = 0
        statusMessage = null
        isLoading = true
        loadStartedAtMs = SystemClock.elapsedRealtime()
        persistSession(force = true)

        AppAudioArbiter.claim(AppAudioArbiter.Owner.MUSIC)
        store.recordRecent(track)

        val cachedPath = store.cachedFile(track)?.absolutePath
        val enabled = store.enabledOnlineSources
        val nas = store.nasTracks
        val cookies = store.cookieMap()
        val autoFallback = store.settings.autoFallback
        val lrclibEnabled = store.settings.lrclibEnabled
        val preferredQuality = store.settings.preferredQuality

        activeLoadJob = scope.launch {
            val lrcJob = launch {
                val fetched = MusicProviderHub.fetchLyrics(track, lrclibEnabled, cookies)
                if (currentTrack?.id == track.id) {
                    lyrics = fetched
                    updateActiveLyric(currentTime)
                }
            }

            val resolved: MusicProviderHub.ResolvedAudio? = cachedPre ?: if (inflightPre != null) {
                // 接力在途的下一首预解析（它自己也有总预算，这里再兜一层超时）
                withTimeoutOrNull(RESOLVE_TOTAL_TIMEOUT_MS) {
                    runCatching { inflightPre.await() }.getOrNull()
                }
            } else {
                resolveWithTimeout {
                    MusicProviderHub.resolveStream(
                        track = track,
                        cachedFilePath = cachedPath,
                        enabledSources = enabled,
                        nasTracks = nas,
                        cookies = cookies,
                        autoFallback = autoFallback,
                        preferredQuality = preferredQuality,
                    )
                }
            }

            if (currentTrack?.id != track.id) {
                lrcJob.cancel()
                return@launch
            }

            if (resolved != null) {
                loadResolved(resolved, track, seekSec = resumeSec)
                if (!resolved.isCached && !resolved.url.startsWith("file://") && resolved.entitlement == MusicEntitlement.FULL) {
                    backgroundCacheIfEligible(resolved.url, resolved.headers, track)
                }
            } else {
                autoAdvanceAfterFailure(track, "当前源暂不可播")
            }
        }
    }

    private fun loadResolved(
        resolved: MusicProviderHub.ResolvedAudio,
        track: MusicTrack,
        isRetry: Boolean = false,
        seekSec: Double = 0.0,
        autoPlay: Boolean = true,
    ) {
        if (!isRetry) failureRetryCount = 0
        currentStreamUrl = resolved.url
        activeQualityLabel = resolved.qualityLabel
        activeEntitlement = resolved.entitlement
        if (currentTrack?.id == track.id) {
            val updated = track.copy(qualityLabel = resolved.qualityLabel, entitlementName = resolved.entitlement.name)
            currentTrack = updated
            if (currentIndex in queue.indices && queue[currentIndex].id == track.id) {
                val nextQ = queue.toMutableList()
                nextQ[currentIndex] = updated
                queue = nextQ
            }
        }
        val p = ensurePlayer()
        val meta = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
            .apply {
                if (track.coverURL.isNotBlank()) setArtworkUri(Uri.parse(track.coverURL))
            }
            .build()

        val mediaItem = MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(resolved.url)
            .setMediaMetadata(meta)
            .build()

        val httpFactory = OkHttpDataSource.Factory(okHttp).apply {
            if (resolved.headers.isNotEmpty()) setDefaultRequestProperties(resolved.headers)
        }
        val sourceFactory = DefaultMediaSourceFactory(DefaultDataSource.Factory(appCtx, httpFactory))
        p.setMediaSource(sourceFactory.createMediaSource(mediaItem))
        p.volume = 1f
        p.playbackParameters = PlaybackParameters(playbackRate)
        p.prepare()
        if (seekSec > 1.0) {
            p.seekTo((seekSec * 1000.0).toLong())
        }
        if (autoPlay) p.play() else p.pause()
        isLoading = false
        isPlaying = autoPlay

        audioRoute.refresh()
        val route = audioRoute.info
        val fx = fxStore.settings
        val rawLossless = resolved.qualityLabel.contains("FLAC", true) ||
            resolved.qualityLabel.contains("ALAC", true) ||
            resolved.qualityLabel.contains("Hi-Res", true) ||
            resolved.qualityLabel.contains("母带") ||
            resolved.qualityLabel.contains("无损") ||
            resolved.qualityLabel.contains("SQ", true)
        signalPath = MusicSignalPath(
            sourceStage = "${resolved.actualSource.fullName} · 客户端直解",
            streamStage = if (resolved.isCached) "本机 LRU 离线缓存" else "直连 CDN / NAS 原流（零中转）",
            decodeStage = "Media3 FFmpeg / 硬解 · ${resolved.qualityLabel}",
            processingStage = if (fx.on) "均衡器已开启（${fx.preset} · 12 段实时 DSP · 非直通）" else "无处理 · 原始直通",
            outputStage = route.formattedOutputStage,
            deviceCapabilityNote = route.capabilityNote,
            isLossless = rawLossless && !route.isBluetooth && !fx.on,
            isCached = resolved.isCached,
        )
        if (resolved.actualSource != track.source) {
            statusMessage = "已自动换源至 ${resolved.actualSource.label}（${resolved.qualityLabel}）"
        } else if (resolved.entitlement == MusicEntitlement.PREVIEW) {
            statusMessage = "当前歌曲仅返回试听片段，可点「换源」切其他平台或登录账号"
        }
        persistSession(force = true)
        runCatching { appCtx.startService(Intent(appCtx, MusicPlaybackService::class.java)) }
    }

    fun refreshSignalPathOutput() {
        val sp = signalPath ?: return
        val route = audioRoute.info
        val fx = fxStore.settings
        val rawLossless = activeQualityLabel.contains("FLAC", true) ||
            activeQualityLabel.contains("ALAC", true) ||
            activeQualityLabel.contains("Hi-Res", true) ||
            activeQualityLabel.contains("母带") ||
            activeQualityLabel.contains("无损") ||
            activeQualityLabel.contains("SQ", true)
        signalPath = sp.copy(
            processingStage = if (fx.on) "均衡器已开启（${fx.preset} · 12 段实时 DSP · 非直通）" else "无处理 · 原始直通",
            outputStage = route.formattedOutputStage,
            deviceCapabilityNote = route.capabilityNote,
            isLossless = rawLossless && !route.isBluetooth && !fx.on,
        )
    }

    private fun maybePreResolveNext(sec: Double) {
        val rem = duration - sec
        if (!isPlaying || isLoading || queue.size <= 1 || playMode == MusicPlayMode.LOOP_ONE) return
        if (rem <= 1.0 || rem > MUSIC_PRE_RESOLVE_WINDOW_SEC) return
        val nextIdx = if (playMode == MusicPlayMode.SHUFFLE) pendingNextIndex(create = true) else (currentIndex + 1) % queue.size
        val nextTrack = queue.getOrNull(nextIdx) ?: return
        if (preResolvedNext?.first == nextTrack.id || preResolvingId == nextTrack.id) return
        // 同一首预解析失败过一次就不再重试（否则 60 秒窗口里会反复打音源）
        if (preResolveFailedId == nextTrack.id) return
        preResolvingId = nextTrack.id
        val gen = ++preResolveGen
        val cachedPath = store.cachedFile(nextTrack)?.absolutePath
        val enabled = store.enabledOnlineSources
        val nas = store.nasTracks
        val cookies = store.cookieMap()
        val autoFb = store.settings.autoFallback
        val prefQ = store.settings.preferredQuality
        preResolveJob = scope.async {
            val res = resolveWithTimeout {
                MusicProviderHub.resolveStream(nextTrack, cachedPath, enabled, nas, cookies, autoFb, prefQ)
            }
            // 期间切歌 / 换源 / 换音质 → 代际已变，不再回写字段（结果仍能被接力方 await 拿走）
            if (gen == preResolveGen) {
                if (res != null) preResolvedNext = nextTrack.id to res else preResolveFailedId = nextTrack.id
                if (preResolvingId == nextTrack.id) preResolvingId = null
                preResolveJob = null
            }
            res
        }
    }

    /**
     * 给音源解析套总预算。阻塞在 OkHttp / QuickJS 里的解析取消不掉，所以放到独立子协程里 await
     * （await 本身可取消，[withTimeoutOrNull] 才能真正生效）；超时按「解析失败」返回 null，
     * 交给上层自动换源 / 跳下一首，`isLoading` 不允许无限转圈。
     */
    private suspend fun resolveWithTimeout(
        block: suspend () -> MusicProviderHub.ResolvedAudio?,
    ): MusicProviderHub.ResolvedAudio? {
        acquireResolveWakeLock()
        val job = scope.async(Dispatchers.IO) {
            try {
                block()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
        }
        return try {
            withTimeoutOrNull(RESOLVE_TOTAL_TIMEOUT_MS) { job.await() }
        } finally {
            job.cancel()
            releaseResolveWakeLock()
        }
    }

    /** 作废下一首预解析：取消在途任务、丢弃已到手的结果、清掉失败记忆（切歌 / 换源 / 换音质 / 改队列）。 */
    private fun invalidatePreResolve() {
        preResolveJob?.cancel()
        preResolveJob = null
        preResolveGen++
        preResolvingId = null
        preResolveFailedId = null
        preResolvedNext = null
    }

    /**
     * 下一首将要播放的索引。
     * 随机模式下 [create]=true 会当场随机选定并记住（id 记在 [shuffleNextId]），
     * 这样预解析的目标和随后 nextTrack() 真正播放的是同一首；[create]=false 只读已定好的。
     */
    private fun pendingNextIndex(create: Boolean): Int {
        if (queue.isEmpty()) return -1
        if (queue.size == 1) return 0
        if (playMode != MusicPlayMode.SHUFFLE) return (currentIndex + 1) % queue.size
        shuffleNextId?.let { id ->
            val idx = queue.indexOfFirst { it.id == id }
            if (idx >= 0 && idx != currentIndex) return idx
            shuffleNextId = null
        }
        if (!create) return -1
        val pick = queue.indices.filter { it != currentIndex }.random()
        shuffleNextId = queue[pick].id
        return pick
    }

    private fun handleTrackEnded() {
        if (playMode == MusicPlayMode.LOOP_ONE) {
            seekTo(0.0)
            exo?.play()
        } else {
            nextTrack(userInitiated = false)
        }
    }

    private fun updateActiveLyric(sec: Double) {
        if (lyrics.isEmpty()) return
        var idx = 0
        for (i in lyrics.indices) {
            if (lyrics[i].time <= sec + 0.15) idx = i else break
        }
        if (idx != activeLyricIndex) activeLyricIndex = idx
    }

    // ── Smooth Fade-out / Fade-in for AppAudioArbiter ───────────────────────────────────────────────

    fun fadeOutAndPause() {
        fadeJob?.cancel()
        val p = exo ?: return
        fadeJob = scope.launch {
            val steps = 6
            for (i in 1..steps) {
                p.volume = (1f - i / steps.toFloat()).coerceAtLeast(0f)
                delay(30)
            }
            p.pause()
            p.volume = 1f
            isPlaying = false
        }
    }

    fun fadeInAndResume() {
        val track = currentTrack ?: return
        val p = exo
        if (p == null || sessionNeedsLoad) {
            // 恢复态：直接按上次进度开始解析播放
            sessionNeedsLoad = false
            startTrack(track, resumeSec = pendingResumeSec)
            return
        }
        fadeJob?.cancel()
        fadeJob = scope.launch {
            p.volume = 0.05f
            p.playbackParameters = PlaybackParameters(playbackRate)
            p.play()
            isPlaying = true
            val steps = 10
            for (i in 1..steps) {
                p.volume = (i / steps.toFloat()).coerceIn(0f, 1f)
                delay(50)
            }
        }
    }

    private fun pauseImmediate() {
        fadeJob?.cancel()
        exo?.pause()
        isPlaying = false
        persistSession(force = true)
    }

    private fun backgroundCacheIfEligible(url: String, headers: Map<String, String>, track: MusicTrack) {
        scope.launch(Dispatchers.IO) {
            runCatching {
                val b = Request.Builder().url(url)
                headers.forEach { (k, v) -> b.header(k, v) }
                okHttp.newCall(b.build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@launch
                    val body = resp.body ?: return@launch
                    val len = body.contentLength()
                    if (len > 45L * 1024L * 1024L) return@launch
                    val bytes = body.bytes()
                    if (bytes.size <= 45 * 1024 * 1024) {
                        store.cacheAudioBytesOffMain(bytes, track, url)
                    }
                }
            }
        }
    }
}
