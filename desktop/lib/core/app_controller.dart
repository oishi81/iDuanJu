import 'dart:async';
import 'dart:io';
import 'dart:math' as math;

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:media_kit/media_kit.dart';
import 'package:media_kit_video/media_kit_video.dart';
import 'package:path_provider/path_provider.dart';
import 'package:tray_manager/tray_manager.dart';
import 'package:window_manager/window_manager.dart';

import 'ffi_bridge.dart';
import 'http_proxy_override.dart';
import 'models.dart';
import 'novel_models.dart';
import 'search_grouper.dart';
import 'season_parser.dart';
import 'tg_models.dart';

part 'controller/app_controller_sources.dart';
part 'controller/app_controller_novel.dart';
part 'controller/app_controller_discover.dart';
part 'controller/app_controller_playback.dart';
part 'controller/app_controller_comic_music.dart';
part 'controller/app_controller_plugins.dart';
part 'controller/app_controller_telegram.dart';

enum NavTab { home, discover, player, tvbox, comic, novel, music, telegram, plugins }

class NextDramaRecommendation {
  final MediaItem item;
  final int tier; // 1: 下一季, 2: 同类/详情推荐, 3: 热播推荐

  const NextDramaRecommendation({required this.item, required this.tier});

  String get headline => switch (tier) {
    1 => '即将连播下一季',
    2 => '即将连播推荐剧集',
    _ => '即将连播热播剧集',
  };

  String get badge => switch (tier) {
    1 => '下一季',
    2 => '推荐剧集',
    _ => '热播推荐',
  };
}

class PendingDomainAuthRequest {
  final String pluginId;
  final String pluginName;
  final String host;
  final String? wildcard;
  final void Function(String? chosenRule) finish;

  const PendingDomainAuthRequest({
    required this.pluginId,
    required this.pluginName,
    required this.host,
    required this.wildcard,
    required this.finish,
  });
}

/// Central application controller bridging Flutter UI, `media_kit` (`libmpv`), `window_manager`, and Rust `idj_core`.
class AppController extends ChangeNotifier {
  IdjCoreBridge? core;
  bool initialized = false;
  String? bootError;

  // Navigation & shell state
  NavTab activeTab = NavTab.home;
  NavTab _returnTab = NavTab.home;
  bool railExpanded = false;
  bool commandPaletteOpen = false;
  bool miniDramaWindowMode = false;
  bool floatingVideoActive = false;
  bool musicNowPlayingOpen = false;
  int musicSubTab = 0; // 0: 发现, 1: 排行, 2: 典藏, 3: 正在播放, 4: 音源
  Rect? _savedWindowBounds;
  bool? _verticalModeBeforeMini;
  bool _quitting = false;
  String? toastMessage;
  Timer? _toastTimer;
  String? _activeStreamUrl;
  Map<String, String> _activeStreamHeaders = const {};
  static const MethodChannel _floatingChannel = MethodChannel('app.iduanju/floating_player');

  // Overlay Detail & Actor Profile pages (preserves underlying tab scroll position)
  MediaDetail? inspectingDetail;
  bool loadingDetail = false;
  String? detailError;
  bool loadingDetailMore = false;
  String? detailMoreError;
  ActorProfileResult? inspectingActor;
  bool loadingActor = false;
  String? actorError;

  // Snapshot data from Rust `idj_core` (zero built-in plugins on clean start)
  List<InstalledPlugin> plugins = [];
  List<PluginSubscription> subscriptions = [];
  List<MusicPluginConfig> musicPlugins = [];
  List<MacCmsSite> maccmsSites = [];
  List<LivePlaylistSource> liveSources = [];
  List<WatchProgress> history = [];
  List<FavoriteMedia> favorites = [];
  List<MusicTrack> musicFavorites = [];
  Map<String, PluginAccountProfile> accountProfiles = {};
  AppSettings settings = const AppSettings();
  List<CoreLogEntry> logs = [];

  // Narrow ValueNotifiers so theme/media ticks NEVER force root MaterialApp or full-shell rebuilds
  late final ValueNotifier<({ThemeMode mode, String fontPreset})> themeNotifier = ValueNotifier(
    (mode: settings.resolvedThemeMode, fontPreset: settings.fontPreset),
  );
  final ValueNotifier<Duration> musicPositionNotifier = ValueNotifier<Duration>(Duration.zero);
  final ValueNotifier<Duration> musicDurationNotifier = ValueNotifier<Duration>(Duration.zero);
  final ValueNotifier<double> novelAudioPositionNotifier = ValueNotifier<double>(0.0);
  final ValueNotifier<double> novelAudioDurationNotifier = ValueNotifier<double>(0.0);
  final ValueNotifier<Duration> videoPositionNotifier = ValueNotifier<Duration>(Duration.zero);
  final ValueNotifier<Duration> videoBufferedNotifier = ValueNotifier<Duration>(Duration.zero);
  final ValueNotifier<String?> sleepTimerLabelNotifier = ValueNotifier<String?>(null);

  void _syncThemeNotifier() {
    if (_disposed) return;
    final next = (mode: settings.resolvedThemeMode, fontPreset: settings.fontPreset);
    if (themeNotifier.value != next) {
      themeNotifier.value = next;
    }
  }

  // 小说（idj1 `type: "novel"`）：PC 只保留书架行 + 按需拉取正文，缓存与云端同步交给插件/手机端。
  String? novelPluginId;
  List<CategoryDef> novelCategories = [];
  String? novelCategoryId;
  String? novelGroup;
  List<NovelItem> novelItems = [];
  int novelPage = 1;
  bool novelHasMore = false;
  bool loadingNovel = false;
  String? novelError;
  NovelItem? novelDetail;
  NovelDetail? novelDetailInfo;
  bool loadingNovelDetail = false;
  String? novelDetailError;
  List<NovelChapterItem> novelChapters = [];
  List<NovelShelfEntry> novelShelf = [];
  NovelContent? novelChapter;
  int novelChapterIndex = 0;
  bool loadingNovelChapter = false;
  String? novelChapterError;
  // 只读书评 / 段评（详情页右栏与阅读器段落共用）
  List<NovelReview> novelReviews = [];
  bool novelReviewsOpen = false;
  bool loadingNovelReviews = false;
  String? novelReviewsError;
  String? _novelReviewsCursor;
  bool novelReviewsHasMore = false;
  int? novelParaIndex;
  dynamic _novelNextOffset;
  String? _novelSessionId;
  String? _novelSearchQuery;
  int _novelGen = 0;
  int _novelDetailGen = 0;
  int _novelChapterGen = 0;
  int _novelAudioGen = 0;
  // 听书（插件 `audioPlay` → media_kit）：一次只播当前章节。
  bool novelAudioOpen = false;
  bool novelAudioLoading = false;
  bool novelAudioPlaying = false;
  String? novelAudioError;
  double novelAudioPosition = 0;
  double novelAudioDuration = 0;
  String? novelAudioToneId;
  List<NovelAudioTone> novelAudioTones = [];
  String? novelAudioUrl;

  // Home feed state (supports grouped categories like `全部·热播` / `真人剧·热播` + pagination)
  String? activeSourceId;
  List<CategoryDef> homeCategories = [];
  String? activeHomeGroup;
  String? activeCategoryId;
  List<MediaItem> homeItems = [];
  int homePage = 1;
  int homeOffset = 0;
  String? homeSessionId;
  bool homeHasMore = false;
  bool loadingHome = false;
  bool loadingMoreHome = false;
  String? homeError;

  // Discover (`找剧`: 榜单 / 筛选找片 / 剧星榜)
  int discoverMode = 0; // 0: 榜单, 1: 筛选找片, 2: 剧星榜
  String? discoverPluginId;
  List<CategoryDef> discoverCategories = [];
  String? discoverRankGroup;
  String? discoverRankCatId;
  List<MediaItem> discoverRankItems = [];
  int discoverRankPage = 1;
  int discoverRankOffset = 0;
  String? discoverRankSessionId;
  bool discoverRankHasMore = false;
  bool loadingDiscoverRank = false;

  // Multi-row filter panel (`filterPanel`)
  String? filterPluginId;
  List<FilterRow> filterRows = [];
  Map<String, String> selectedFilters = {}; // row.type -> option.id
  List<MediaItem> filterItems = [];
  int filterOffset = 0;
  String? filterSessionId;
  bool filterHasMore = false;
  bool loadingFilter = false;

  // People Rank (`剧星榜`)
  String? actorRankPluginId;
  List<RankedActorItem> rankedActors = [];
  String actorRankDate = '';
  String actorGenderFilter = 'all'; // all | female | male
  int actorRankOffset = 0;
  String actorRankSessionId = '';
  bool actorRankHasMore = true;
  bool loadingActorRank = false;
  int _actorRankGen = 0;

  // Video Player (`media_kit` / `libmpv`) state
  late final Player videoPlayer;
  late final VideoController videoController;
  MediaDetail? activeDetail;
  int activeLineIndex = 0;
  int activeEpisodeIndex = 0;
  PlayResult? activePlayResult;
  int activeStreamIndex = 0;
  bool verticalDramaMode = false;
  bool playerDrawerOpen = true;
  double playbackSpeed = 1.0;
  double videoVolume = 1.0;
  bool videoMuted = false;
  bool loadingPlayer = false;
  bool playerBuffering = false;
  bool videoFirstFrameReady = false;
  bool usingSoftwareFallback = false;
  String? playerError;
  /// 用户手动关掉「播放失败」浮层后置位：本次播放的后续 mpv 报错/黑屏 watchdog 不再重复弹窗。
  bool videoErrorDismissed = false;
  String? activeLiveChannelTitle;
  int _playGen = 0;
  bool _openingVideo = false;
  bool _awaitingOpenResult = false;
  String? _pendingOpenError;
  bool _retriedFreshPlay = false;
  /// 断流/切清晰度恢复时的续播锚点：同一轮恢复里保持不变（stop() 会把 position 归零，
  /// 提前 EOF 也会把位置挪到片尾，必须在失败当下先取出来）。
  Duration? _recoveryAnchor;
  /// 本次播放内的自动恢复次数，对齐安卓 PlayerSession.MAX_AUTO_SWITCHES = 3。
  int _recoveryAttempts = 0;
  static const int _kMaxRecoveryAttempts = 3;
  Timer? _blackScreenWatchdog;
  final Map<String, _CachedEpisodePlay> _episodePlayCache = {};
  final Set<String> prebufferedEpisodeKeys = {};
  int _prebufferScheduledGen = -1;
  bool _advancingFromCompletion = false;
  double _lastKnownVideoDurationSec = 0.0;
  /// 播放中收到的 mpv 流/网络类报错时间：提前 EOF 时用来确认这是「中断」而不是「播完」。
  DateTime? _lastMidPlaybackErrorAt;
  String? _lastMidPlaybackError;
  int danmakuTransitionSeq = 0;
  bool danmakuLastTransitionSeamless = false;
  double danmakuPreviousEpisodeDurationSec = 0.0;

  // Player P0 Controls: Sleep Timer, Aspect Fill, Tech HUD, Subtitles & Finale Auto-Continue
  int sleepTimerMode = 0; // 0: off, -1: 本集播完, >0: timed minutes
  DateTime? sleepTimerEndsAt;
  Timer? _sleepTimerTick;
  bool videoFillMode = false; // false: BoxFit.contain (适应), true: BoxFit.cover (铺满)
  bool showTechHud = false;
  String? selectedExternalSubtitleUrl;
  bool subtitlesDisabled = false;
  NextDramaRecommendation? pendingNextDrama;
  final Set<String> _skippedNextDramaSids = {};
  bool _resolvingNextDrama = false;

  // Subscriptions Auto-Refresh, Plugin Updates & WebDAV Sync state
  bool _autoRefreshingSubs = false;
  Timer? _subAutoRefreshTimer;
  bool checkingPluginUpdates = false;
  bool updatingAllPlugins = false;
  Map<String, PluginUpdateItem> pluginUpdates = {};
  bool webdavSyncing = false;
  bool? webdavStatusOk;
  String? webdavStatusMessage;

  // Interactive import / subscription loading state (prevents silent UI freeze on slow networks)
  bool importingSource = false;
  String importingStatusText = '';
  int importingElapsedSec = 0;
  Timer? _importTimer;

  // First-launch onboarding guide & update check state
  bool showOnboarding = false;
  bool sourceManageOpen = false;
  PendingDomainAuthRequest? pendingDomainAuth;
  AppReleaseInfo? availableUpdate;
  bool checkingUpdate = false;
  bool showReleaseListModal = false;
  bool loadingReleaseList = false;
  String? releaseListError;
  List<AppReleaseInfo> releaseList = const [];
  bool isInstalledWindows = false;
  String? installingReleaseTag;
  String get appVersion => (core?.appVersion.isNotEmpty ?? false) ? core!.appVersion : '1.0.50';
  final Map<String, Future<bool>> _inflightDomainAuth = {};
  final Map<String, DateTime> _deniedDomainAuthUntil = {};
  Future<void> _domainDialogSerial = Future.value();
  // Window & tray state
  bool windowMaximized = false;
  bool windowFullScreen = false;

  // Comic Reader state
  MediaDetail? activeComic;
  int activeComicChapterIndex = 0;
  List<ComicImageItem> comicImages = [];
  String? comicError;
  bool comicDualPage = true;
  bool comicRtl = true;
  bool comicImmersive = false;
  bool loadingComic = false;
  int _homeGen = 0;
  int _comicGen = 0;
  final Map<String, List<ComicImageItem>> _comicChapterCache = {};
  final Set<String> _prefetchingComicChapters = {};
  final Set<String> _prefetchedComicImageUrls = {};

  // TVBox Immersive Theater state
  bool tvImmersive = false;

  // Yimeng Music (`media_kit` audio engine + Unified 5-source Music Hub)
  late final Player musicPlayer;
  late final Player novelAudioPlayer;
  bool musicHubLoaded = false;
  bool loadingMusicHub = false;
  List<MusicChart> musicCharts = [];
  List<MusicPlaylist> musicPlaylists = [];
  List<MusicPlaylist> musicCloudPlaylists = [];
  List<MusicPlaylist> musicLocalPlaylists = const [];
  List<MusicTrack> musicDailyTracks = [];
  List<MusicTrack> musicFmTracks = [];
  String musicFmLabel = '私人 FM';
  List<MusicTrack> musicResults = [];
  List<MusicTrack> musicQueue = [];
  int musicQueueIndex = -1;
  MusicTrack? currentTrack;
  String currentAudioQuality = '';
  String currentAudioSource = '';
  bool musicPlaying = false;
  Duration musicPosition = Duration.zero;
  Duration musicDuration = Duration.zero;
  String currentLyricsLrc = '';
  String currentLyricsTrans = '';
  String currentLyricsSource = '';
  bool searchingMusic = false;
  String musicSearchQuery = '';
  String musicSearchPluginId = '';
  int musicSearchPage = 1;
  bool musicSearchHasMore = false;
  bool loadingMoreMusicSearch = false;
  bool hasCompletedMusicSearch = false;
  int musicSearchQueriedSources = 0;
  int _musicSearchGen = 0;
  List<MusicPlaylist> musicSearchPlaylists = [];
  String musicPlaylistSearchQuery = '';
  bool searchingMusicPlaylists = false;
  int musicPlaylistSearchOnlineSources = 0;
  int _musicPlaylistSearchGen = 0;
  int musicSearchTrigger = 0;
  MusicTrack? pendingAlbumTrack;
  int musicAlbumTrigger = 0;
  double musicVolume = 1.0;
  bool musicMuted = false;
  DateTime? _musicInterruptedAt;
  bool _musicWasPlayingBeforeVideo = false;
  /// 音乐播放自愈：本次尝试已失败的直链（避免反复撞同一条死链）
  final Set<String> _musicFailedUrls = {};
  String _musicActiveUrl = '';
  int _musicPlayGen = 0;
  int _musicAutoSkipStreak = 0;
  /// 音乐播放会话（跨端续播）：恢复出来的会话还没解析音源 / 待续播位置 / 落盘去抖。
  bool musicSessionNeedsLoad = false;
  Duration musicPendingResume = Duration.zero;
  String _musicSessionKey = '';
  Duration _musicSessionPos = const Duration(seconds: -100);
  int _musicSessionTs = 0;
  bool _musicHealing = false;
  Timer? _musicPlayWatchdog;
  // 下一首预解析（剩余 60 秒）：桌面端解析要过插件 / 洛雪沙箱，动辄 10~35 秒，提前解析好切歌才不空等
  int _musicPrefetchGen = 0;
  String _musicPrefetchUid = '';
  String _musicPrefetchingUid = '';
  String _musicPrefetchFailedUid = '';
  Map<String, dynamic>? _musicPrefetchRes;
  String _musicShuffleNextUid = '';
  int _musicPrefetchCheckMs = 0;
  final Map<String, DateTime> _lastCloudReportByKey = {};
  String _lastForcedReportSig = '';
  DateTime? _lastForcedReportAt;
  DateTime? _lastProgressSaveAt;
  DateTime? _episodeWatchTickAt;
  int _episodeWatchedMs = 0;
  bool _wasVideoPlaying = false;

  // Global Search + Cursor Paging + Source Scope + Hot Search
  String searchQuery = '';
  String searchPluginId = '';
  int searchPage = 1;
  String? searchNextCursor;
  bool searchHasMore = false;
  bool loadingMoreSearch = false;
  List<MediaItem> searchResults = [];
  /// 被相关性过滤隐藏掉的条数（源返回的完全不相关结果）。
  int searchHiddenCount = 0;

  // Source Speed-Test & Folder Session state
  final Map<String, int> sourceLatencyMs = {}; // >0 = ok ms, -1 = failed/timeout
  bool testingSourceSpeed = false;
  String? editingHomeFolderId;
  bool openFolderEditorOnManage = false;
  List<MediaItem> searchSuggestions = [];
  List<MediaItem> hotSearchItems = [];
  bool searchingMedia = false;

  // Telegram Channels & pure-Rust MTProto state
  List<TgChannel> tgChannels = [];
  List<TgRule> tgRules = [];
  String tgFilterMode = 'fold';
  bool tgHeuristics = true;
  String tgBaseUrl = '';
  TdAuthStatus tgAuth = const TdAuthStatus();
  bool tgFeedLoaded = false;
  bool loadingTgFeed = false;
  bool loadingMoreTgFeed = false;
  String? tgFeedError;
  Map<String, String> tgChannelErrors = {};
  String? tgSelectedChannel;
  int? tgSelectedChatId;
  String tgSelectedChatTitle = '';
  List<TgPost> tgPosts = [];
  Map<String, int> _tgCursors = {};
  int? _tgSingleBefore;
  int tgBlockedCount = 0;
  String tgFeedSource = 'web';
  String tgSearchQuery = '';
  bool searchingTg = false;
  List<TdChat> tgChats = [];
  bool loadingTgChats = false;
  int _tgLoadGen = 0;
  final Set<String> resolvingTgPostKeys = {};
  final List<TgChannelPreviewSession> tgPreviewStack = [];
  ({String bot, String payload})? tgBotTarget;
  String? tgInviteTarget;
  ({List<String> urls, int initialIndex, String title})? tgImageViewerTarget;
  bool tgAuthModalOpen = false;
  bool tgManageModalOpen = false;
  TgPost? tgSuggestRulePost;

  static bool isDirectPluginId(String pluginId) => pluginId == 'local' || pluginId == 'telegram';

  // Network Proxy diagnostics state
  String? detectedSystemProxy;
  bool testingProxy = false;
  bool? lastProxyTestOk;
  String? lastProxyTestMessage;

  final List<StreamSubscription<dynamic>> _subs = [];
  bool _disposed = false;

  @override
  void notifyListeners() {
    if (!_disposed) {
      super.notifyListeners();
    }
  }

  AppController() {
    videoPlayer = Player(
      configuration: const PlayerConfiguration(title: 'iDuanJu Video', bufferSize: 64 * 1024 * 1024),
    );
    videoController = VideoController(
      videoPlayer,
      configuration: const VideoControllerConfiguration(enableHardwareAcceleration: true),
    );
    unawaited(_configureMpvProperties(useHardware: true));
    musicPlayer = Player(configuration: const PlayerConfiguration(title: 'iDuanJu Music'));
    unawaited(_configureAudioMpvProperties(musicPlayer));
    novelAudioPlayer = Player(configuration: const PlayerConfiguration(title: 'iDuanJu 听书'));
    unawaited(_configureAudioMpvProperties(novelAudioPlayer));
    _subs.add(
      novelAudioPlayer.stream.playing.listen((p) {
        if (_disposed) return;
        novelAudioPlaying = p;
        notifyListeners();
      }),
    );
    _subs.add(
      novelAudioPlayer.stream.position.listen((pos) {
        if (_disposed) return;
        final sec = pos.inMilliseconds / 1000.0;
        novelAudioPosition = sec;
        novelAudioPositionNotifier.value = sec;
      }),
    );
    _subs.add(
      novelAudioPlayer.stream.duration.listen((dur) {
        if (_disposed) return;
        if (dur.inMilliseconds > 0) {
          final sec = dur.inMilliseconds / 1000.0;
          novelAudioDuration = sec;
          novelAudioDurationNotifier.value = sec;
        }
      }),
    );
    _subs.add(
      novelAudioPlayer.stream.error.listen((e) {
        if (_disposed) return;
        novelAudioError = e;
        novelAudioLoading = false;
        notifyListeners();
      }),
    );

    _subs.add(
      musicPlayer.stream.playing.listen((p) {
        if (_disposed) return;
        musicPlaying = p;
        if (p) _musicAutoSkipStreak = 0;
        if (!p) unawaited(saveMusicPlaybackSession(force: true));
        notifyListeners();
      }),
    );
    _subs.add(
      musicPlayer.stream.position.listen((pos) {
        if (_disposed) return;
        musicPosition = pos;
        musicPositionNotifier.value = pos;
        _maybePrefetchNextMusic(pos);
        unawaited(saveMusicPlaybackSession());
      }),
    );
    _subs.add(
      musicPlayer.stream.duration.listen((dur) {
        if (_disposed) return;
        musicDuration = dur;
        musicDurationNotifier.value = dur;
      }),
    );
    _subs.add(
      musicPlayer.stream.completed.listen((done) {
        if (_disposed) return;
        if (done && musicQueue.isNotEmpty) {
          if (settings.musicPlayMode == 'single' && currentTrack != null) {
            musicPlayer.seek(Duration.zero);
            musicPlayer.play();
          } else {
            playNextMusic();
          }
        }
      }),
    );
    _subs.add(
      musicPlayer.stream.error.listen((err) {
        if (_disposed) return;
        final msg = err.trim();
        if (msg.isEmpty) return;
        unawaited(handleMusicPlaybackFailure('播放连接异常：$msg'));
      }),
    );
    _subs.add(
      videoPlayer.stream.playing.listen((playing) {
        if (_disposed) return;
        final wasPlaying = _wasVideoPlaying;
        _wasVideoPlaying = playing;
        if (playing) {
          _episodeWatchTickAt = DateTime.now();
          if (musicPlaying) {
            _interruptMusicForVideo();
          }
          _checkMarkFirstFrameReady();
        } else {
          if (_episodeWatchTickAt != null) {
            final delta = DateTime.now().difference(_episodeWatchTickAt!).inMilliseconds;
            if (delta > 0 && delta < 5000) {
              _episodeWatchedMs += delta;
            }
            _episodeWatchTickAt = null;
          }
          if (wasPlaying &&
              !_openingVideo &&
              !floatingVideoActive &&
              activeDetail != null &&
              !isDirectPluginId(activeDetail!.pluginId) &&
              !isPlayingLive) {
            unawaited(_saveCurrentProgress(videoPlayer.state.position, forceCloudReport: true));
          }
        }
        notifyListeners();
      }),
    );
    _subs.add(
      videoPlayer.stream.buffering.listen((buf) {
        if (_disposed) return;
        if (playerBuffering != buf) {
          playerBuffering = buf;
          notifyListeners();
        }
        if (!buf) {
          _checkMarkFirstFrameReady();
        }
      }),
    );
    _subs.add(
      videoPlayer.stream.width.listen((w) {
        if (_disposed) return;
        if (w != null && w > 0) {
          _checkMarkFirstFrameReady();
        }
      }),
    );
    _subs.add(
      videoPlayer.stream.videoParams.listen((vp) {
        if (_disposed) return;
        if ((vp.w ?? 0) > 0 && (vp.h ?? 0) > 0) {
          _checkMarkFirstFrameReady();
        }
      }),
    );
    _subs.add(
      videoPlayer.stream.error.listen((err) {
        if (_disposed || videoErrorDismissed) return;
        final trimmed = err.trim();
        if (trimmed.isEmpty) return;
        // Ignore benign decoder probe messages once video is actively playing past 1s.
        // 但要记住「流/网络类」报错：mpv 在分片拉取失败后会提前 EOF，
        // completed 回调靠这个时间戳判断这是中断而不是本集播完。
        if (videoFirstFrameReady && videoPlayer.state.position.inMilliseconds > 1000) {
          final lower = trimmed.toLowerCase();
          if (isStreamOpenOrNetworkError(trimmed) ||
              lower.contains('ffurl') ||
              lower.contains('averror') ||
              lower.contains('reset') ||
              lower.contains('broken')) {
            _lastMidPlaybackErrorAt = DateTime.now();
            _lastMidPlaybackError = trimmed;
          }
          return;
        }
        if (hasActiveVideo && !floatingVideoActive) {
          if (_openingVideo) {
            if (_awaitingOpenResult) {
              _pendingOpenError = trimmed;
            }
          } else {
            unawaited(_handlePlaybackFailure(trimmed, _playGen));
          }
        }
      }),
    );
    _subs.add(
      videoPlayer.stream.completed.listen((done) {
        if (_disposed) return;
        if (!done) {
          _advancingFromCompletion = false;
          return;
        }
        if (!_openingVideo && !_advancingFromCompletion && activeDetail != null && !isPlayingLive) {
          final dur = videoPlayer.state.duration;
          final statePos = videoPlayer.state.position;
          // mpv 的 `eof-reached` 对「出错中断」也会置真：卡在中间就 EOF 的话不是本集播完，
          // 而是流断了（对齐安卓 PlayerSession.brokeOff()）。这时要原地续播，不能跳下一集。
          final knownDurSec = _lastKnownVideoDurationSec > 0 ? _lastKnownVideoDurationSec : dur.inMilliseconds / 1000.0;
          if (AppController.isPrematureVideoCompletion(
            positionMs: statePos.inMilliseconds,
            durationMs: dur.inMilliseconds,
            knownDurationSec: knownDurSec,
            lastPlaybackErrorAtMs: _lastMidPlaybackErrorAt?.millisecondsSinceEpoch,
            nowMs: DateTime.now().millisecondsSinceEpoch,
          )) {
            final gen = _playGen;
            final brokenAt = statePos < Duration.zero ? Duration.zero : statePos;
            // 先把真实位置存下来（否则会按「整集」记成已看完），再走自动恢复：刷新线路 → 备用流 → 报错浮层。
            unawaited(() async {
              await _saveCurrentProgress(brokenAt, forceCloudReport: true);
              if (_disposed || gen != _playGen) return;
              showToast('播放中断，正在恢复…');
              await _handlePlaybackFailure(
                '播放中断（eof）：${_lastMidPlaybackError ?? 'stream ended early'}',
                gen,
                midStreamBreak: true,
              );
            }());
            return;
          }
          final pos = dur > Duration.zero ? dur : statePos;
          final stateDurSec = dur.inMilliseconds / 1000.0;
          final statePosSec = pos.inMilliseconds / 1000.0;
          final prevDurSec = _lastKnownVideoDurationSec > 0
              ? _lastKnownVideoDurationSec
              : (stateDurSec > 0 ? stateDurSec : statePosSec);
          _lastMidPlaybackErrorAt = null;
          _lastMidPlaybackError = null;
          unawaited(_saveCurrentProgress(pos, forceCloudReport: true));
          if (sleepTimerMode == -1) {
            unawaited(videoPlayer.pause().catchError((_) {}));
            setSleepTimer(0, silent: true);
            showToast('本集已播完，定时关闭已暂停播放');
            return;
          }
          final eps = activeDetail!.lines.elementAtOrNull(activeLineIndex)?.episodes ?? const [];
          final nextEpIdx = AppController.resolveCompletedAutoNextIndex(
            completed: done,
            openingVideo: _openingVideo,
            advancingFromCompletion: _advancingFromCompletion,
            isPlayingLive: isPlayingLive,
            autoNextEpisode: settings.autoNextEpisode,
            sleepTimerMode: sleepTimerMode,
            activeEpisodeIndex: activeEpisodeIndex,
            episodeCount: eps.length,
          );
          if (nextEpIdx != null) {
            _advancingFromCompletion = true;
            unawaited(
              playEpisode(
                activeLineIndex,
                nextEpIdx,
                seamlessAuto: true,
                previousEpisodeDurationSec: prevDurSec,
              ),
            );
          } else if (eps.isNotEmpty &&
              activeEpisodeIndex == eps.length - 1 &&
              settings.autoContinueNextDrama &&
              !floatingVideoActive) {
            _advancingFromCompletion = true;
            unawaited(_triggerFinaleAutoContinue(activeDetail!));
          }
        }
      }),
    );
    _subs.add(
      videoPlayer.stream.duration.listen((dur) {
        if (_disposed || _openingVideo) return;
        if (dur > Duration.zero) {
          _lastKnownVideoDurationSec = dur.inMilliseconds / 1000.0;
        }
      }),
    );
    _subs.add(
      videoPlayer.stream.buffer.listen((buf) {
        if (_disposed) return;
        videoBufferedNotifier.value = buf;
      }),
    );
    _subs.add(
      videoPlayer.stream.position.listen((pos) {
        if (_disposed) return;
        videoPositionNotifier.value = pos;
        if (!videoFirstFrameReady && pos.inMilliseconds >= 50) {
          _checkMarkFirstFrameReady();
        }
        if (activeDetail != null && !_openingVideo && !isPlayingLive) {
          final now = DateTime.now();
          if (videoPlayer.state.playing) {
            if (_episodeWatchTickAt != null) {
              final delta = now.difference(_episodeWatchTickAt!).inMilliseconds;
              if (delta > 0 && delta < 3000) {
                _episodeWatchedMs += delta;
              }
            }
            _episodeWatchTickAt = now;
          }
          if (pos.inMilliseconds > 0 &&
              (_lastProgressSaveAt == null || now.difference(_lastProgressSaveAt!).inSeconds >= 5)) {
            _lastProgressSaveAt = now;
            unawaited(_saveCurrentProgress(pos));
          }
        }
      }),
    );

    if (Platform.isMacOS) {
      _floatingChannel.setMethodCallHandler(_handleFloatingMethodCall);
    }
  }

  Future<void> _setMpvProp(NativePlayer platform, String key, String value) async {
    try {
      await platform.setProperty(key, value);
    } catch (_) {}
  }

  Future<void> _configureAudioMpvProperties(Player player) async {
    try {
      final platform = player.platform;
      if (platform is NativePlayer) {
        await _setMpvProp(platform, 'network-timeout', '30');
        await _setMpvProp(
          platform,
          'stream-lavf-o',
          'reconnect=1,reconnect_streamed=1,reconnect_on_network_error=1,reconnect_delay_max=3',
        );
      }
    } catch (_) {}
  }

  Future<void> _configureMpvProperties({required bool useHardware}) async {
    try {
      final platform = videoPlayer.platform;
      if (platform is NativePlayer) {
        // `auto-copy` keeps GPU hardware decode active while safely copying decoded frames
        // to Flutter's ANGLE/OpenGL surface — eliminating intermittent D3D11/VideoToolbox black screens.
        await _setMpvProp(platform, 'hwdec', useHardware ? 'auto-copy' : 'no');
        // Keep A/V locked over multi-hour playback / HLS discontinuities / speed changes.
        await _setMpvProp(platform, 'video-sync', 'audio');
        await _setMpvProp(platform, 'framedrop', 'vo');
        await _setMpvProp(platform, 'autosync', '30');
        await _setMpvProp(platform, 'audio-pitch-correction', 'yes');
        await _setMpvProp(platform, 'hr-seek', 'yes');
        await _setMpvProp(platform, 'audio-stream-silence', 'yes');
        // media_kit emits `stream.completed` strictly from mpv's `eof-reached` property, which requires keep-open=yes.
        await _setMpvProp(platform, 'keep-open', 'yes');
        await _setMpvProp(platform, 'cache', 'yes');
        await _setMpvProp(platform, 'demuxer-max-bytes', '67108864');
        await _setMpvProp(platform, 'demuxer-max-back-bytes', '33554432');
        await _setMpvProp(platform, 'demuxer-readahead-secs', '30');
        await _setMpvProp(platform, 'network-timeout', '30');
        const lavfReconnect = 'reconnect=1,reconnect_streamed=1,reconnect_on_network_error=1,reconnect_delay_max=3';
        await _setMpvProp(platform, 'demuxer-lavf-o', lavfReconnect);
        await _setMpvProp(platform, 'stream-lavf-o', lavfReconnect);
      }
    } catch (_) {}
  }

  static bool isStreamOpenOrNetworkError(String err) {
    final lower = err.toLowerCase();
    return lower.contains('failed to open') ||
        lower.contains('http') ||
        lower.contains('connection') ||
        lower.contains('timeout') ||
        lower.contains('timed out') ||
        lower.contains('end of file') ||
        lower.contains('eof');
  }

  static bool isEpisodeCacheEntryValid(PlayResult result, DateTime fetchedAt, DateTime now) {
    if (result.streams.isEmpty) return false;
    if (now.difference(fetchedAt).inMinutes >= 8) return false;
    if (result.isExpiredAt(now)) return false;
    return true;
  }

  static String formatPlaybackFailureMessage(String rawErr, {String? proxyReason}) {
    final trimmed = rawErr.trim();
    final lower = trimmed.toLowerCase();
    // mpv / libavformat 的底层报错（如 `tcp:ffurl_read returned 0x…`、`Failed to open https://…`）太生涩，补一句人话提示
    final hint = (lower.contains('ffurl_read') || lower.contains('ffurl_open') || lower.contains('averror'))
        ? '播放连接被服务器断开，链接可能已失效'
        : lower.startsWith('failed to open')
            ? '无法打开该集播放地址，链接可能已失效或被站点限制'
            : '';
    final reason = proxyReason?.trim();
    if (reason != null && reason.isNotEmpty) {
      return '播放失败：$reason（$trimmed）';
    }
    return hint.isEmpty ? '播放失败：$trimmed' : '播放失败：$hint\n$trimmed';
  }

  void _flushPendingOpenError(int gen) {
    final err = _pendingOpenError;
    _pendingOpenError = null;
    _awaitingOpenResult = false;
    if (err != null && err.isNotEmpty && !_disposed && gen == _playGen && !floatingVideoActive) {
      unawaited(_handlePlaybackFailure(err, gen));
    }
  }

  Future<String?> _queryProxyLastError(String? url) async {
    if (core == null || url == null || url.isEmpty) return null;
    final isLocalProxy = url.startsWith('http://127.0.0.1:') || url.startsWith('http://localhost:');
    if (!isLocalProxy) return null;
    try {
      final res = await core!.invoke('proxy.last_error', {'url': url});
      if (res is Map) {
        final msg = res['error']?.toString().trim();
        if (msg != null && msg.isNotEmpty) return msg;
      }
    } catch (_) {}
    return null;
  }

  static bool shouldMarkFirstFrameReady({
    required int width,
    required int height,
    required Duration position,
    required bool buffering,
  }) {
    if (buffering) return false;
    // Wait until initial buffering finishes and playback actually advances instead of lifting
    // the loading curtain merely because playlist metadata / duration arrived.
    if (width > 0 && height > 0) {
      return position.inMilliseconds >= 50;
    }
    return position.inMilliseconds >= 300;
  }

  void _checkMarkFirstFrameReady() {
    if (_disposed || _openingVideo || videoFirstFrameReady || loadingPlayer || !hasActiveVideo) {
      return;
    }
    final w = videoPlayer.state.width ?? videoPlayer.state.videoParams.w ?? 0;
    final h = videoPlayer.state.height ?? videoPlayer.state.videoParams.h ?? 0;
    final pos = videoPlayer.state.position;
    final buffering = videoPlayer.state.buffering;
    if (shouldMarkFirstFrameReady(width: w, height: h, position: pos, buffering: buffering)) {
      videoFirstFrameReady = true;
      playerBuffering = buffering;
      // 首帧出来 = 本轮播放已恢复稳定：清掉恢复锚点与重试计数（对齐安卓 refill）。
      _recoveryAnchor = null;
      _recoveryAttempts = 0;
      _blackScreenWatchdog?.cancel();
      notifyListeners();
      _schedulePrebufferNextEpisodes(_playGen);
    }
  }

  void _armBlackScreenWatchdog(int gen, {int stage = 0}) {
    _blackScreenWatchdog?.cancel();
    final wait = stage == 0 ? const Duration(milliseconds: 6500) : const Duration(milliseconds: 11500);
    _blackScreenWatchdog = Timer(wait, () {
      if (_disposed || gen != _playGen || videoFirstFrameReady || loadingPlayer || floatingVideoActive) {
        return;
      }
      if (!hasActiveVideo || _activeStreamUrl == null || _activeStreamUrl!.isEmpty) {
        return;
      }
      final w = videoPlayer.state.width ?? videoPlayer.state.videoParams.w ?? 0;
      final h = videoPlayer.state.height ?? videoPlayer.state.videoParams.h ?? 0;
      final pos = videoPlayer.state.position;
      // Only trigger quick GPU black-screen fallback when playback is already advancing without video dimensions.
      if (!usingSoftwareFallback && pos > Duration.zero && (w == 0 || h == 0)) {
        unawaited(_fallbackToSoftwareDecode(gen));
        return;
      }
      // Slow overseas / long-video CDNs may still be buffering segment 0 at 6.5s: allow up to 18s total.
      if (stage == 0 && (videoPlayer.state.buffering || pos == Duration.zero)) {
        _armBlackScreenWatchdog(gen, stage: 1);
        return;
      }
      if (!usingSoftwareFallback) {
        unawaited(_fallbackToSoftwareDecode(gen));
      } else {
        final streams = activePlayResult?.streams ?? const [];
        if (activeStreamIndex + 1 < streams.length) {
          showToast('当前线路加载超时，已自动切换备用线路');
          unawaited(selectStream(activeStreamIndex + 1));
        } else {
          playerBuffering = false;
          playerError = '视频加载超时或出现黑屏，请点击重试或切换清晰度/线路';
          notifyListeners();
        }
      }
    });
  }

  /// Avoid forwarding plugin upstream `httpHeaders` (especially `Host`) to our own 127.0.0.1 loopback proxy,
  /// since Rust `ProxyServer` already injects all upstream headers & cookies cleanly.
  Media _buildVideoMedia(String url, Map<String, String> headers) {
    final isLocalProxy = url.startsWith('http://127.0.0.1:') || url.startsWith('http://localhost:');
    if (isLocalProxy || headers.isEmpty) {
      return Media(url);
    }
    return Media(url, httpHeaders: headers);
  }

  Future<void> _applyMusicEqPreset(String preset) async {
    try {
      final platform = musicPlayer.platform;
      if (platform is NativePlayer) {
        final filter = switch (preset) {
          'bass' => 'lavfi=[equalizer=f=60:width_type=o:w=1.5:g=6,equalizer=f=150:width_type=o:w=1.5:g=4]',
          'pop' => 'lavfi=[equalizer=f=120:width_type=o:w=1.5:g=2,equalizer=f=1000:width_type=o:w=1.5:g=3,equalizer=f=4000:width_type=o:w=1.5:g=3]',
          'rock' => 'lavfi=[equalizer=f=80:width_type=o:w=1.5:g=5,equalizer=f=2500:width_type=o:w=1.5:g=4,equalizer=f=8000:width_type=o:w=1.5:g=4]',
          'jazz' => 'lavfi=[equalizer=f=100:width_type=o:w=1.5:g=3,equalizer=f=600:width_type=o:w=1.5:g=2,equalizer=f=5000:width_type=o:w=1.5:g=-2]',
          'surround' => 'lavfi=[extrastereo=m=1.65]',
          'vocal' => 'lavfi=[equalizer=f=300:width_type=o:w=1.5:g=-2,equalizer=f=1800:width_type=o:w=1.5:g=4,equalizer=f=3500:width_type=o:w=1.5:g=3]',
          _ => '',
        };
        await platform.setProperty('af', filter);
      }
    } catch (_) {}
  }

  /// 失败/恢复当下取一次续播锚点（必须在 stop() 之前调用：stop 会把 position 清零）。
  Duration _capturePlaybackAnchor() {
    final pos = videoPlayer.state.position;
    if (pos <= Duration.zero) return Duration.zero;
    final dur = videoPlayer.state.duration;
    // 已经到片尾的不留锚点（正常播完），否则会立刻再次 EOF。
    if (dur > Duration.zero && dur - pos < const Duration(seconds: 3)) return Duration.zero;
    return pos;
  }

  /// 重新 open 之后把播放点 seek 回锚点（与 playEpisode 的续播写法一致，留 220ms 给 duration 就绪）。
  Future<void> _seekToRecoveryAnchor(int gen, Duration anchor) async {
    if (anchor.inMilliseconds <= 1000) return;
    await Future<void>.delayed(const Duration(milliseconds: 220));
    if (_disposed || gen != _playGen) return;
    final dur = videoPlayer.state.duration;
    if (dur > Duration.zero && anchor >= dur - const Duration(seconds: 2)) return;
    try {
      await videoPlayer.seek(anchor);
    } catch (_) {}
  }

  Future<void> _fallbackToSoftwareDecode(int gen) async {
    if (_disposed || gen != _playGen || _activeStreamUrl == null || _activeStreamUrl!.isEmpty) {
      return;
    }
    _recoveryAnchor ??= _capturePlaybackAnchor();
    final anchor = _recoveryAnchor ?? Duration.zero;
    usingSoftwareFallback = true;
    playerBuffering = true;
    notifyListeners();
    await _configureMpvProperties(useHardware: false);
    if (_disposed || gen != _playGen) return;
    _openingVideo = true;
    _awaitingOpenResult = false;
    _pendingOpenError = null;
    try {
      await videoPlayer.stop();
      _awaitingOpenResult = true;
      await videoPlayer.open(_buildVideoMedia(_activeStreamUrl!, _activeStreamHeaders));
      await videoPlayer.setRate(effectiveVideoRate);
      await _seekToRecoveryAnchor(gen, anchor);
    } catch (_) {}
    _openingVideo = false;
    if (_disposed || gen != _playGen) return;
    _flushPendingOpenError(gen);
    showToast('检测到画面异常，已自动切换软解重试');
    _armBlackScreenWatchdog(gen);
  }

  Future<void> _handlePlaybackFailure(String err, int gen, {bool midStreamBreak = false}) async {
    if (_disposed || gen != _playGen) return;

    final isOpenErr = isStreamOpenOrNetworkError(err);
    final proxyReason = await _queryProxyLastError(_activeStreamUrl);
    if (_disposed || gen != _playGen) return;

    _recoveryAnchor ??= _capturePlaybackAnchor();
    // 0) 对齐安卓 MAX_AUTO_SWITCHES：一轮播放里最多自动恢复 3 次，用尽就报错浮层，避免无限换流。
    if (++_recoveryAttempts > _kMaxRecoveryAttempts) {
      _blackScreenWatchdog?.cancel();
      playerBuffering = false;
      playerError = formatPlaybackFailureMessage(err, proxyReason: proxyReason);
      notifyListeners();
      return;
    }

    // 1) Pure hardware-decoder errors keep current quality and switch to software decode first.
    //    断流（midStreamBreak）不是解码问题，换软解没用，跳过直接去刷新线路/换流。
    if (!midStreamBreak && !isOpenErr && !usingSoftwareFallback && _activeStreamUrl != null && _activeStreamUrl!.isNotEmpty) {
      await _fallbackToSoftwareDecode(gen);
      return;
    }

    // 2) For Failed-to-open / HTTP / proxy failures on online episodes, evict stale play cache
    //    and automatically re-resolve fresh URLs via plugin.play once before surfacing an error.
    if ((isOpenErr || midStreamBreak) &&
        activeDetail != null &&
        !isDirectPluginId(activeDetail!.pluginId) &&
        activeLiveChannelTitle == null) {
      final cacheKey = '${activeDetail!.sid}:$activeLineIndex:$activeEpisodeIndex';
      _episodePlayCache.remove(cacheKey);
      prebufferedEpisodeKeys.remove(cacheKey);
      if (!_retriedFreshPlay) {
        _retriedFreshPlay = true;
        showToast('播放地址异常，正在自动刷新线路…');
        await playEpisode(
          activeLineIndex,
          activeEpisodeIndex,
          bypassCache: true,
          forceSoftware: usingSoftwareFallback,
          isAutoRefresh: true,
        );
        return;
      }
    }

    // 3) If multiple streams exist, auto-try next fallback stream.
    final streams = activePlayResult?.streams ?? const [];
    if (activeStreamIndex + 1 < streams.length) {
      showToast('当前清晰度不可用，已自动切换备用流');
      await selectStream(activeStreamIndex + 1);
      return;
    }

    // 4) Last-resort software decode fallback only when failure wasn't a confirmed proxy HTTP error.
    if (!usingSoftwareFallback && proxyReason == null && _activeStreamUrl != null && _activeStreamUrl!.isNotEmpty) {
      await _fallbackToSoftwareDecode(gen);
      return;
    }

    _blackScreenWatchdog?.cancel();
    playerBuffering = false;
    playerError = formatPlaybackFailureMessage(err, proxyReason: proxyReason);
    notifyListeners();
  }

  Future<void> _resetVideoStageForNewPlayback({bool clearPlayCache = false}) async {
    if (!_openingVideo &&
        activeDetail != null &&
        !isDirectPluginId(activeDetail!.pluginId) &&
        !isPlayingLive) {
      await _saveCurrentProgress(videoPlayer.state.position, forceCloudReport: true);
    }
    _playGen++;
    _blackScreenWatchdog?.cancel();
    _openingVideo = true;
    _awaitingOpenResult = false;
    _pendingOpenError = null;
    _retriedFreshPlay = false;
    _recoveryAnchor = null;
    _recoveryAttempts = 0;
    _episodeWatchedMs = 0;
    _episodeWatchTickAt = null;
    _lastProgressSaveAt = null;
    _wasVideoPlaying = false;
    videoFirstFrameReady = false;
    playerBuffering = true;
    usingSoftwareFallback = false;
    activePlayResult = null;
    playerError = null;
    videoErrorDismissed = false;
    _prebufferScheduledGen = -1;
    _advancingFromCompletion = false;
    _lastKnownVideoDurationSec = 0.0;
    selectedExternalSubtitleUrl = null;
    subtitlesDisabled = false;
    pendingNextDrama = null;
    danmakuTransitionSeq++;
    danmakuLastTransitionSeamless = false;
    danmakuPreviousEpisodeDurationSec = 0.0;
    videoPositionNotifier.value = Duration.zero;
    videoBufferedNotifier.value = Duration.zero;
    if (clearPlayCache) {
      _episodePlayCache.clear();
      prebufferedEpisodeKeys.clear();
    }
    notifyListeners();
    try {
      await videoPlayer.stop();
    } catch (_) {}
    // Restore preferred hardware decode for the fresh stream
    await _configureMpvProperties(useHardware: settings.hardwareDecode);
  }

  Future<dynamic> _handleFloatingMethodCall(MethodCall call) async {
    if (_disposed) return null;
    final args = (call.arguments is Map) ? Map<String, dynamic>.from(call.arguments as Map) : const <String, dynamic>{};
    switch (call.method) {
      case 'onSelectEpisode':
        final idx = (args['index'] as num?)?.toInt();
        if (idx != null) {
          await playEpisode(activeLineIndex, idx);
        }
        return true;
      case 'onToggleFavorite':
        if (activeDetail != null) {
          await toggleFavorite(activeDetail!);
        }
        return true;
      case 'onProgress':
        final posMs = (args['positionMs'] as num?)?.toInt() ?? 0;
        final durMs = (args['durationMs'] as num?)?.toInt() ?? 0;
        if (posMs > 0 && !isPlayingLive) {
          await _saveCurrentProgress(Duration(milliseconds: posMs), overrideDurationMs: durMs);
        }
        return true;
      case 'onRestoreToMain':
        final posMs = (args['positionMs'] as num?)?.toInt() ?? 0;
        final playing = (args['playing'] as bool?) ?? true;
        final rate = (args['rate'] as num?)?.toDouble() ?? playbackSpeed;
        final gen = ++_playGen;
        _blackScreenWatchdog?.cancel();
        _openingVideo = true;
        videoFirstFrameReady = false;
        playerBuffering = true;
        floatingVideoActive = false;
        if (!isPlayingLive) {
          playbackSpeed = rate;
        }
        musicNowPlayingOpen = false;
        inspectingDetail = null;
        inspectingActor = null;
        activeTab = NavTab.player;
        notifyListeners();
        if (_activeStreamUrl != null && _activeStreamUrl!.isNotEmpty) {
          _interruptMusicForVideo();
          _awaitingOpenResult = false;
          _pendingOpenError = null;
          await videoPlayer.stop();
          _awaitingOpenResult = true;
          await videoPlayer.open(_buildVideoMedia(_activeStreamUrl!, _activeStreamHeaders), play: playing);
          await videoPlayer.setRate(effectiveVideoRate);
          if (!isPlayingLive && posMs > 800) {
            await Future<void>.delayed(const Duration(milliseconds: 220));
            await videoPlayer.seek(Duration(milliseconds: posMs));
          }
          _openingVideo = false;
          _flushPendingOpenError(gen);
          _checkMarkFirstFrameReady();
          _armBlackScreenWatchdog(gen);
        } else {
          _openingVideo = false;
          playerBuffering = false;
          notifyListeners();
        }
        return true;
      case 'onClosed':
        final posMs = (args['positionMs'] as num?)?.toInt() ?? 0;
        floatingVideoActive = false;
        if (posMs > 0) {
          await _saveCurrentProgress(Duration(milliseconds: posMs), forceCloudReport: true);
        }
        _maybeResumeMusicAfterVideo();
        notifyListeners();
        return true;
      case 'onPlaybackError':
        final err = args['error']?.toString() ?? '未知错误';
        final gen = ++_playGen;
        _openingVideo = true;
        videoFirstFrameReady = false;
        playerBuffering = true;
        floatingVideoActive = false;
        notifyListeners();
        showToast('独立悬浮窗暂不支持该流格式（$err），已切换为小窗模式');
        activeTab = NavTab.player;
        notifyListeners();
        if (_activeStreamUrl != null && _activeStreamUrl!.isNotEmpty) {
          _awaitingOpenResult = false;
          _pendingOpenError = null;
          await videoPlayer.stop();
          _awaitingOpenResult = true;
          await videoPlayer.open(_buildVideoMedia(_activeStreamUrl!, _activeStreamHeaders));
          await videoPlayer.setRate(effectiveVideoRate);
          _openingVideo = false;
          _flushPendingOpenError(gen);
          _checkMarkFirstFrameReady();
          _armBlackScreenWatchdog(gen);
        } else {
          _openingVideo = false;
          playerBuffering = false;
        }
        await toggleMiniDramaWindow();
        return true;
    }
    return null;
  }

  Future<void> bootstrap() async {
    try {
      final supportDir = await getApplicationSupportDirectory();
      final dataDir = '${supportDir.path}${Platform.pathSeparator}iduanju_core';
      core = await IdjCoreBridge.initialize(dataDir);
      core!.onUnauthorizedDomain = requestPluginDomainAuth;
      await refreshSnapshot();
      await refreshLogs();
      playbackSpeed = settings.defaultPlaybackSpeed.clamp(0.5, 3.0);
      videoVolume = settings.videoVolume.clamp(0.0, 1.0).toDouble();
      videoMuted = videoVolume <= 0.001;
      unawaited(videoPlayer.setVolume(effectiveVideoVolume * 100.0).catchError((_) {}));
      musicVolume = settings.musicVolume.clamp(0.0, 1.0).toDouble();
      musicMuted = musicVolume <= 0.001;
      unawaited(musicPlayer.setVolume(effectiveMusicVolume * 100.0).catchError((_) {}));
      await _configureMpvProperties(useHardware: settings.hardwareDecode);
      await _applyMusicEqPreset(settings.musicEqPreset);
      if (!settings.onboardingCompleted) {
        if (plugins.isNotEmpty || maccmsSites.isNotEmpty || musicPlugins.isNotEmpty) {
          // Existing users who already configured sources skip first-launch guide silently
          unawaited(updateSettings(settings.copyWith(onboardingCompleted: true)));
        } else {
          showOnboarding = true;
        }
      }
      initialized = true;
      notifyListeners();
      if (settings.autoCheckUpdate) {
        if (Platform.isWindows) {
          unawaited(
            Future<void>.delayed(const Duration(seconds: 2), () {
              if (!_disposed && settings.autoCheckUpdate) {
                unawaited(checkForUpdate(manual: false));
              }
            }),
          );
        }
      }
      final first = videoSources.firstOrNull;
      if (first != null) {
        await selectHomeSource(first.$1);
      }
      // Background WebDAV auto-sync & 6-hour subscription refresh (silent, non-blocking)
      unawaited(autoSyncWebDavOnLaunchIfNeeded());
      unawaited(autoRefreshSubscriptionsIfNeeded());
      _subAutoRefreshTimer?.cancel();
      _subAutoRefreshTimer = Timer.periodic(const Duration(minutes: 30), (_) {
        if (!_disposed) {
          unawaited(autoRefreshSubscriptionsIfNeeded());
        }
      });
    } catch (e) {
      bootError = e.toString();
      initialized = true;
      notifyListeners();
    }
  }

  static const List<NavTab> defaultRailTabOrder = [
    NavTab.home,
    NavTab.discover,
    NavTab.comic,
    NavTab.novel,
    NavTab.music,
    NavTab.telegram,
    NavTab.plugins,
  ];

  static String navTabCanonicalKey(NavTab tab) => switch (tab) {
    NavTab.home => 'home',
    NavTab.discover => 'discover',
    NavTab.tvbox => 'tvbox',
    NavTab.comic => 'comic',
    NavTab.novel => 'novel',
    NavTab.music => 'music',
    NavTab.telegram => 'telegram',
    NavTab.plugins => 'profile',
    NavTab.player => 'player',
  };

  static NavTab? navTabFromCanonicalKey(String key) => switch (key.trim()) {
    'home' => NavTab.home,
    'discover' => NavTab.discover,
    'tvbox' => NavTab.tvbox,
    'comic' => NavTab.comic,
    'novel' => NavTab.novel,
    'music' => NavTab.music,
    'telegram' => NavTab.telegram,
    'profile' => NavTab.plugins,
    _ => null,
  };

  static String defaultNavTabLabel(NavTab tab) => switch (tab) {
    NavTab.home => '首页',
    NavTab.discover => '找剧',
    NavTab.tvbox => 'TVBox',
    NavTab.comic => '漫画',
    NavTab.novel => '小说',
    NavTab.music => '音乐',
    NavTab.telegram => '频道',
    NavTab.plugins => '我的',
    NavTab.player => '播放',
  };

  static List<NavTab> resolveOrderedNavTabs({
    required List<String> savedOrder,
    required List<NavTab> visibleTabs,
  }) {
    final visibleSet = visibleTabs.toSet();
    final ordered = <NavTab>[];
    final seen = <NavTab>{};
    for (final key in savedOrder) {
      final tab = navTabFromCanonicalKey(key);
      if (tab != null && visibleSet.contains(tab) && seen.add(tab)) {
        ordered.add(tab);
      }
    }
    for (final tab in visibleTabs) {
      if (seen.add(tab)) {
        ordered.add(tab);
      }
    }
    return ordered;
  }

  static String resolveNavTabLabel(NavTab tab, Map<String, String> customLabels) {
    final raw = customLabels[navTabCanonicalKey(tab)]?.trim() ?? '';
    return raw.isNotEmpty ? raw : defaultNavTabLabel(tab);
  }

  static String clampNavTabLabel(String raw, {int maxChars = 12}) {
    final trimmed = raw.trim();
    if (trimmed.isEmpty) return '';
    final runes = trimmed.runes;
    if (runes.length <= maxChars) return trimmed;
    return String.fromCharCodes(runes.take(maxChars));
  }

  /// Preserves foreign/unknown tab keys (e.g. mobile-only keys) while applying desktop order.
  static List<String> mergeBottomTabOrderForSave({
    required List<String> desktopOrder,
    required List<String> existingOrder,
  }) {
    final out = <String>[];
    final seen = <String>{};
    for (final raw in desktopOrder) {
      final k = raw.trim();
      if (k.isNotEmpty && seen.add(k)) {
        out.add(k);
      }
    }
    for (final raw in existingOrder) {
      final k = raw.trim();
      if (k.isNotEmpty && navTabFromCanonicalKey(k) == null && seen.add(k)) {
        out.add(k);
      }
    }
    return out;
  }

  /// Preserves foreign/unknown tab label overrides while cleaning/clamping desktop labels.
  static Map<String, String> mergeBottomTabLabelsForSave({
    required Map<String, String> desktopLabels,
    required Map<String, String> existingLabels,
  }) {
    final out = <String, String>{};
    for (final entry in existingLabels.entries) {
      final k = entry.key.trim();
      final v = entry.value.trim();
      if (k.isNotEmpty && v.isNotEmpty && navTabFromCanonicalKey(k) == null) {
        out[k] = v;
      }
    }
    for (final entry in desktopLabels.entries) {
      final k = entry.key.trim();
      final tab = navTabFromCanonicalKey(k);
      if (k.isEmpty) continue;
      final clamped = clampNavTabLabel(entry.value);
      if (clamped.isEmpty) continue;
      if (tab != null && clamped == defaultNavTabLabel(tab)) continue;
      out[k] = clamped;
    }
    return out;
  }

  static double effectiveRateFor(double speed, {required bool isLive}) =>
      isLive ? 1.0 : speed.clamp(0.5, 3.0).toDouble();

  /// 提前 EOF 判定：mpv 的 `eof-reached` 也会在「分片拉取失败 → 流中断」时置真，media_kit 的
  /// `stream.completed` 因此对中断也照发。对齐安卓 `PlayerSession.brokeOff()`：只有真的播到结尾才算播完。
  /// - 播放器报的总时长（或已记下的时长）还剩 > max(15s, 5%) 就结束 → 中断；
  /// - 或结束前 15 秒内刚收到过流/网络类报错 → 中断。
  static bool isPrematureVideoCompletion({
    required int positionMs,
    required int durationMs,
    required double knownDurationSec,
    int? lastPlaybackErrorAtMs,
    int? nowMs,
  }) {
    final durMs = durationMs > 0 ? durationMs : (knownDurationSec * 1000).round();
    final posMs = positionMs < 0 ? 0 : positionMs;
    if (durMs > 0) {
      final remaining = durMs - posMs;
      final threshold = math.max(15000, (durMs / 20).round());
      if (remaining > threshold) return true;
    }
    if (lastPlaybackErrorAtMs != null) {
      final now = nowMs ?? DateTime.now().millisecondsSinceEpoch;
      final delta = now - lastPlaybackErrorAtMs;
      if (delta >= 0 && delta <= 15000) return true;
    }
    return false;
  }

  /// Pure auto-advance resolver used on `videoPlayer.stream.completed` so desktop playback
  /// deterministically steps to the next episode without playlist-index drift or double-advancing.
  static int? resolveCompletedAutoNextIndex({
    required bool completed,
    required bool openingVideo,
    required bool advancingFromCompletion,
    required bool isPlayingLive,
    required bool autoNextEpisode,
    required int sleepTimerMode,
    required int activeEpisodeIndex,
    required int episodeCount,
  }) {
    if (!completed || openingVideo || advancingFromCompletion || isPlayingLive) return null;
    if (sleepTimerMode == -1 || !autoNextEpisode) return null;
    final next = activeEpisodeIndex + 1;
    return (next >= 0 && next < episodeCount) ? next : null;
  }

  static List<(String, String, String)> filterVideoSourceEntries(
    List<InstalledPlugin> visiblePlugins, {
    List<String> homeSourceOrder = const [],
    List<MacCmsSite> maccmsSites = const [],
    bool includeMacCms = false,
    bool showAdult = false,
  }) {
    final out = <(String, String, String)>[];
    for (final p in visiblePlugins) {
      if (!p.enabled) continue;
      if (p.type == 'video' || p.type == 'shortdrama' || p.type == 'comic' || p.type == 'live') {
        out.add((p.id, p.name, p.type));
      }
    }
    if (includeMacCms) {
      for (final s in maccmsSites) {
        if (s.enabled && (!s.adult || showAdult)) {
          out.add((s.key, s.name, 'video'));
        }
      }
    }
    if (homeSourceOrder.isNotEmpty) {
      final rank = <String, int>{};
      for (int i = 0; i < homeSourceOrder.length; i++) {
        rank[homeSourceOrder[i]] = i;
      }
      out.sort((a, b) {
        final ra = rank[a.$1] ?? 100000;
        final rb = rank[b.$1] ?? 100000;
        return ra.compareTo(rb);
      });
    }
    return out;
  }

  static List<InstalledPlugin> filterVideoOnlyPlugins(List<InstalledPlugin> visiblePlugins) =>
      visiblePlugins
          .where((p) => p.enabled && (p.type == 'video' || p.type == 'shortdrama' || p.type == 'live'))
          .toList();

  static List<(String, String, String)> filterSwitchableSources(
    List<(String, String, String)> allSources,
    String currentPluginId,
  ) =>
      allSources.where((s) => s.$3 != 'comic' && s.$3 != 'live' && s.$1 != currentPluginId).take(12).toList();

  static bool resolveIsPlayingLive({
    required String? activeLiveChannelTitle,
    required MediaDetail? activeDetail,
    required List<InstalledPlugin> plugins,
  }) =>
      activeLiveChannelTitle != null ||
      (activeDetail != null && plugins.any((p) => p.id == activeDetail.pluginId && p.type == 'live'));

  static String? suggestedWildcardDomain(String rawHost) {
    const multiTenant = {
      'github.io',
      'githubusercontent.com',
      'pages.dev',
      'workers.dev',
      'vercel.app',
      'netlify.app',
      'fly.dev',
      'onrender.com',
      'web.app',
      'firebaseapp.com',
      'jsdelivr.net',
      'cloudfront.net',
      'azurewebsites.net',
      'herokuapp.com',
    };
    const twoPartTlds = {
      'com.cn',
      'net.cn',
      'org.cn',
      'gov.cn',
      'edu.cn',
      'co.jp',
      'ne.jp',
      'or.jp',
      'co.kr',
      'or.kr',
      'co.uk',
      'org.uk',
      'com.hk',
      'com.tw',
      'org.tw',
      'idv.tw',
      'com.au',
      'net.au',
      'com.sg',
      'com.my',
    };
    final host = rawHost.trim().toLowerCase();
    if (host.isEmpty || host.startsWith('*.') || !host.contains('.')) {
      return null;
    }
    final parts = host.split('.');
    if (parts.length < 2) return null;
    final last2 = '${parts[parts.length - 2]}.${parts[parts.length - 1]}';
    String root;
    if (multiTenant.contains(last2)) {
      if (parts.length < 4) return null;
      root = '${parts[parts.length - 3]}.$last2';
    } else if (twoPartTlds.contains(last2)) {
      if (parts.length < 3) return null;
      root = '${parts[parts.length - 3]}.$last2';
    } else {
      root = last2;
    }
    return '*.$root';
  }

  @override
  void dispose() {
    if (!_openingVideo &&
        activeDetail != null &&
        !isDirectPluginId(activeDetail!.pluginId) &&
        !isPlayingLive) {
      unawaited(_saveCurrentProgress(videoPlayer.state.position, forceCloudReport: true));
    }
    _disposed = true;
    _toastTimer?.cancel();
    _blackScreenWatchdog?.cancel();
    _importTimer?.cancel();
    _sleepTimerTick?.cancel();
    _subAutoRefreshTimer?.cancel();
    if (floatingVideoActive && Platform.isMacOS) {
      unawaited(_floatingChannel.invokeMethod('close').catchError((_) {}));
    }
    for (final s in _subs) {
      s.cancel();
    }
    _subs.clear();
    themeNotifier.dispose();
    musicPositionNotifier.dispose();
    musicDurationNotifier.dispose();
    novelAudioPositionNotifier.dispose();
    novelAudioDurationNotifier.dispose();
    videoPositionNotifier.dispose();
    videoBufferedNotifier.dispose();
    sleepTimerLabelNotifier.dispose();
    videoPlayer.dispose();
    musicPlayer.dispose();
    novelAudioPlayer.dispose();
    super.dispose();
  }
}

class _CachedEpisodePlay {
  final PlayResult result;
  final DateTime fetchedAt;
  const _CachedEpisodePlay(this.result, this.fetchedAt);
}
