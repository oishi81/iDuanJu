import 'dart:async';
import 'dart:io';
import 'dart:ui';

import 'package:flutter/gestures.dart';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:media_kit/media_kit.dart';
import 'package:media_kit_video/media_kit_video.dart';

import '../core/app_controller.dart';
import '../core/models.dart';
import '../core/season_parser.dart';
import '../theme/doodle_kit.dart';
import '../theme/idj_theme.dart';
import '../theme/skeleton_kit.dart';
import '../widgets/danmaku_overlay.dart';
import '../widgets/desktop_chrome.dart';

part 'player/player_screen_mini_window.dart';
part 'player/player_screen_drawer.dart';

const List<double> _speeds = [0.75, 1.0, 1.25, 1.5, 2.0, 3.0];
const int _epGroupSize = 30;

enum _MiniSheet { none, episodes, rates }

/// Desktop Cinema & 9:16 Short-Drama Player — 1:1 mobile interaction parity
/// ported from `STV/Views/VerticalPlayerView.swift` & `STV/Views/PlayerV3.swift`.
class PlayerScreen extends StatefulWidget {
  final AppController ctrl;
  const PlayerScreen({super.key, required this.ctrl});

  @override
  State<PlayerScreen> createState() => _PlayerScreenState();
}

class _PlayerScreenState extends State<PlayerScreen> {
  final _focusNode = FocusNode();
  int _drawerTab = 0; // 0: 选集, 1: 画质/线路, 2: 弹幕
  int _epGroupIndex = 0;
  bool _showSpeedPopover = false;
  bool _chromeVisible = true;
  bool _scrubbing = false;
  double _scrubFraction = 0.0;
  Duration? _seekHoldTarget;
  DateTime _seekHoldSoftUntil = DateTime.fromMillisecondsSinceEpoch(0);
  DateTime _seekHoldHardUntil = DateTime.fromMillisecondsSinceEpoch(0);
  Duration _lastPositiveDuration = Duration.zero;
  String _timelineMediaKey = '';
  bool _longPressSpeedActive = false;
  double _savedRateBeforeHold = 1.0;
  String? _osdText;
  Timer? _hideChromeTimer;
  Timer? _osdTimer;
  DateTime _lastWheelSwitch = DateTime.fromMillisecondsSinceEpoch(0);
  _MiniSheet _miniSheet = _MiniSheet.none;
  int _miniEpGroup = 0;
  bool _wasMiniMode = false;
  String? _dismissedIntroSkipKey;

  void _rebuild(VoidCallback fn) => setState(fn);

  @override
  void initState() {
    super.initState();
    _wasMiniMode = widget.ctrl.miniDramaWindowMode;
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (mounted) {
        _focusNode.requestFocus();
        _syncEpisodeGroup();
        _rearmAutoHide();
      }
    });
  }

  @override
  void didUpdateWidget(covariant PlayerScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.ctrl.miniDramaWindowMode != _wasMiniMode) {
      _wasMiniMode = widget.ctrl.miniDramaWindowMode;
      _chromeVisible = true;
      _miniSheet = _MiniSheet.none;
      _showSpeedPopover = false;
      _rearmAutoHide();
    }
    _syncEpisodeGroup();
  }

  void _syncEpisodeGroup() {
    final g = widget.ctrl.activeEpisodeIndex ~/ _epGroupSize;
    if (g != _epGroupIndex && _miniSheet == _MiniSheet.none) {
      _epGroupIndex = g;
      _miniEpGroup = g;
    }
  }

  @override
  void dispose() {
    _hideChromeTimer?.cancel();
    _osdTimer?.cancel();
    _focusNode.dispose();
    super.dispose();
  }

  void _flashChrome() {
    if (!_chromeVisible) setState(() => _chromeVisible = true);
    _rearmAutoHide();
  }

  void _rearmAutoHide() {
    _hideChromeTimer?.cancel();
    _hideChromeTimer = Timer(const Duration(milliseconds: 3400), () {
      if (!mounted) return;
      final playing = widget.ctrl.videoPlayer.state.playing;
      if (playing && !_scrubbing && !_showSpeedPopover && _miniSheet == _MiniSheet.none) {
        setState(() => _chromeVisible = false);
      }
    });
  }

  void _showOsd(String text) {
    _osdTimer?.cancel();
    setState(() => _osdText = text);
    _osdTimer = Timer(const Duration(milliseconds: 1200), () {
      if (mounted) setState(() => _osdText = null);
    });
  }

  void _handleWheelEpisodeSwitch(PointerScrollEvent sig) {
    final now = DateTime.now();
    if (now.difference(_lastWheelSwitch).inMilliseconds < 650) return;
    if (sig.scrollDelta.dy > 42) {
      _lastWheelSwitch = now;
      _stepEpisode(1);
    } else if (sig.scrollDelta.dy < -42) {
      _lastWheelSwitch = now;
      _stepEpisode(-1);
    }
  }

  void _stepEpisode(int delta) {
    final ctrl = widget.ctrl;
    final eps = ctrl.activeDetail?.lines.elementAtOrNull(ctrl.activeLineIndex)?.episodes ?? const [];
    if (eps.isEmpty) return;
    final next = ctrl.activeEpisodeIndex + delta;
    if (next < 0) {
      _showOsd('已经是第 1 集');
      return;
    }
    if (next >= eps.length) {
      _showOsd('已经是最后一集');
      return;
    }
    _showOsd('切换至 ${eps[next].name}');
    ctrl.playEpisode(ctrl.activeLineIndex, next);
  }

  String _currentMediaKey(AppController ctrl) =>
      '${ctrl.activeDetail?.id ?? ''}:${ctrl.activeLineIndex}:${ctrl.activeEpisodeIndex}';

  void _syncTimelineMedia(AppController ctrl) {
    final key = _currentMediaKey(ctrl);
    if (key != _timelineMediaKey) {
      _timelineMediaKey = key;
      _seekHoldTarget = null;
      _lastPositiveDuration = Duration.zero;
    }
  }

  void _beginSeekHold(AppController ctrl, Duration target) {
    _syncTimelineMedia(ctrl);
    final now = DateTime.now();
    _seekHoldTarget = target;
    _seekHoldSoftUntil = now.add(const Duration(seconds: 3));
    _seekHoldHardUntil = now.add(const Duration(seconds: 10));
  }

  ({Duration pos, Duration dur}) _resolveTimeline(AppController ctrl, Duration rawPos) {
    _syncTimelineMedia(ctrl);
    final rawDur = ctrl.videoPlayer.state.duration;
    if (rawDur > Duration.zero) {
      _lastPositiveDuration = rawDur;
    }
    final dur = rawDur > Duration.zero ? rawDur : _lastPositiveDuration;
    final hold = _seekHoldTarget;
    if (hold != null) {
      final now = DateTime.now();
      final buffering = ctrl.videoPlayer.state.buffering;
      final nearTarget = (rawPos - hold).inMilliseconds.abs() <= 1500;
      final settled = !buffering && (nearTarget || now.isAfter(_seekHoldSoftUntil));
      if (settled || now.isAfter(_seekHoldHardUntil)) {
        _seekHoldTarget = null;
      } else {
        return (pos: hold, dur: dur);
      }
    }
    return (pos: rawPos, dur: dur);
  }

  void _seekRelative(int seconds) {
    if (widget.ctrl.isPlayingLive) return;
    final ctrl = widget.ctrl;
    final p = ctrl.videoPlayer;
    _syncTimelineMedia(ctrl);
    final cur = _seekHoldTarget ?? p.state.position;
    final rawDur = p.state.duration;
    final dur = rawDur > Duration.zero ? rawDur : _lastPositiveDuration;
    final target = cur + Duration(seconds: seconds);
    final clamped = target < Duration.zero ? Duration.zero : (dur > Duration.zero && target > dur ? dur : target);
    _beginSeekHold(ctrl, clamped);
    unawaited(ctrl.seekVideo(clamped));
    setState(() {});
    _showOsd(seconds > 0 ? '快进 ${seconds}s' : '快退 ${-seconds}s');
    _flashChrome();
  }

  void _startHold2x() {
    if (widget.ctrl.isPlayingLive) return;
    _savedRateBeforeHold = widget.ctrl.playbackSpeed;
    _longPressSpeedActive = true;
    widget.ctrl.videoPlayer.setRate(2.0);
    setState(() {});
  }

  void _endHold2x() {
    if (!_longPressSpeedActive) return;
    _longPressSpeedActive = false;
    widget.ctrl.videoPlayer.setRate(widget.ctrl.isPlayingLive ? 1.0 : _savedRateBeforeHold);
    setState(() {});
  }

  IconData _volumeIcon(double vol, bool muted) {
    if (muted || vol <= 0.001) return Icons.volume_off_rounded;
    if (vol < 0.5) return Icons.volume_down_rounded;
    return Icons.volume_up_rounded;
  }

  KeyEventResult _handleKey(FocusNode node, KeyEvent event) {
    if (event is! KeyDownEvent) return KeyEventResult.ignored;
    final ctrl = widget.ctrl;
    final key = event.logicalKey;
    if (key == LogicalKeyboardKey.space) {
      ctrl.videoPlayer.playOrPause();
      _showOsd(ctrl.videoPlayer.state.playing ? '已暂停' : '继续播放');
      _flashChrome();
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.arrowRight) {
      if (ctrl.isPlayingLive) return KeyEventResult.handled;
      _seekRelative(5);
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.arrowLeft) {
      if (ctrl.isPlayingLive) return KeyEventResult.handled;
      _seekRelative(-5);
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.arrowUp) {
      _stepEpisode(-1);
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.arrowDown) {
      _stepEpisode(1);
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.bracketRight) {
      if (ctrl.isPlayingLive) return KeyEventResult.handled;
      final idx = _speeds.indexWhere((s) => s > ctrl.playbackSpeed + 0.01);
      if (idx != -1) {
        ctrl.setPlaybackSpeed(_speeds[idx]);
        _showOsd('倍速 ${_fmtRate(_speeds[idx])}');
      }
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.bracketLeft) {
      if (ctrl.isPlayingLive) return KeyEventResult.handled;
      final idx = _speeds.lastIndexWhere((s) => s < ctrl.playbackSpeed - 0.01);
      if (idx != -1) {
        ctrl.setPlaybackSpeed(_speeds[idx]);
        _showOsd('倍速 ${_fmtRate(_speeds[idx])}');
      }
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.keyM) {
      ctrl.toggleVideoMute();
      _showOsd(ctrl.videoMuted ? '已静音' : '音量 ${(ctrl.effectiveVideoVolume * 100).round()}%');
      _flashChrome();
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.equal || key == LogicalKeyboardKey.numpadAdd) {
      ctrl.stepVideoVolume(0.05);
      _showOsd('音量 ${(ctrl.effectiveVideoVolume * 100).round()}%');
      _flashChrome();
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.minus || key == LogicalKeyboardKey.numpadSubtract) {
      ctrl.stepVideoVolume(-0.05);
      _showOsd(ctrl.videoMuted ? '已静音' : '音量 ${(ctrl.effectiveVideoVolume * 100).round()}%');
      _flashChrome();
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.keyD) {
      final next = !ctrl.settings.danmakuEnabled;
      ctrl.updateSettings(ctrl.settings.copyWith(danmakuEnabled: next));
      _showOsd(next ? '弹幕已开启' : '弹幕已关闭');
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.keyF || key == LogicalKeyboardKey.f11) {
      final entering = !ctrl.windowFullScreen;
      ctrl.togglePlayerFullScreen();
      _showOsd(entering ? '全屏播放' : '已退出全屏');
      _flashChrome();
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.keyP) {
      if (ctrl.miniDramaWindowMode) {
        ctrl.toggleMiniDramaWindow();
      } else {
        ctrl.popOutFloatingVideo();
      }
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.escape) {
      if (_miniSheet != _MiniSheet.none) {
        setState(() => _miniSheet = _MiniSheet.none);
        return KeyEventResult.handled;
      }
      if (ctrl.windowFullScreen) {
        ctrl.togglePlayerFullScreen(false);
        _showOsd('已退出全屏');
        _flashChrome();
        return KeyEventResult.handled;
      }
      if (ctrl.miniDramaWindowMode) {
        ctrl.toggleMiniDramaWindow();
        return KeyEventResult.handled;
      }
    }
    return KeyEventResult.ignored;
  }

  @override
  Widget build(BuildContext context) {
    final ctrl = widget.ctrl;
    return IdjThemeScope(
      colors: IdjColors.darkPalette,
      child: Builder(
        builder: (context) {
          final c = context.idj;
          if (ctrl.miniDramaWindowMode) {
            return Focus(
              focusNode: _focusNode,
              onKeyEvent: _handleKey,
              child: _buildMiniMobileStyleWindow(context, c, ctrl),
            );
          }
          if (ctrl.windowFullScreen) {
            return Focus(
              focusNode: _focusNode,
              onKeyEvent: _handleKey,
              child: ColoredBox(
                color: Colors.black,
                child: Stack(
                  fit: StackFit.expand,
                  children: [
                    _buildDesktopVideoStage(c, ctrl),
                    if (ctrl.playerDrawerOpen)
                      Positioned(top: 56, bottom: 78, right: 16, width: 316, child: _buildRightDrawer(c, ctrl)),
                  ],
                ),
              ),
            );
          }
          return Focus(
            focusNode: _focusNode,
            onKeyEvent: _handleKey,
            child: Container(
              color: c.bg,
              padding: EdgeInsets.fromLTRB(22, Platform.isMacOS ? 12 : 14, 22, 12),
              child: Column(
                children: [
                  _buildDesktopTopBar(c, ctrl),
                  const SizedBox(height: 10),
                  Expanded(
                    child: Row(
                      children: [
                        Expanded(child: _buildDesktopVideoStage(c, ctrl)),
                        if (ctrl.playerDrawerOpen) ...[
                          const SizedBox(width: 14),
                          SizedBox(width: 316, child: _buildRightDrawer(c, ctrl)),
                        ],
                      ],
                    ),
                  ),
                  const SizedBox(height: 8),
                  _buildShortcutFooter(c),
                ],
              ),
            ),
          );
        },
      ),
    );
  }

  // ==================== 1. Desktop Full Player Top Bar ====================

  Widget _buildDesktopTopBar(IdjColors c, AppController ctrl) {
    final detail = ctrl.activeDetail;
    final eps = detail?.lines.elementAtOrNull(ctrl.activeLineIndex)?.episodes ?? const [];
    final epName = eps.elementAtOrNull(ctrl.activeEpisodeIndex)?.name ?? '';
    final isFav = detail != null && ctrl.isFavorited(detail.sid);
    final sortedSeasons = detail != null && detail.seasons.length > 1
        ? SeasonParser.sorted(detail.seasons)
        : const <MediaItem>[];
    final currentSeasonItem = sortedSeasons.where((s) => s.id == detail?.id).firstOrNull;
    final seasonBadge = currentSeasonItem != null ? SeasonParser.badgeFor(currentSeasonItem, sortedSeasons) : null;

    return SizedBox(
      height: 40,
      child: Stack(
        fit: StackFit.expand,
        children: [
          WindowDragSurface(ctrl: ctrl),
          Padding(
            padding: EdgeInsets.only(left: Platform.isMacOS ? 62 : 0),
            child: Row(
              children: [
                YMControlSurface(
                  radius: 999,
                  height: 34,
                  padding: const EdgeInsets.symmetric(horizontal: 13),
                  onTap: ctrl.closePlayer,
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Icon(Icons.chevron_left_rounded, color: c.text, size: 18),
                      const SizedBox(width: 2),
                      Text(
                        '返回',
                        style: TextStyle(color: c.text, fontSize: 13, fontWeight: FontWeight.w600),
                      ),
                    ],
                  ),
                ),
                const SizedBox(width: 14),
                Expanded(
                  child: Row(
                    children: [
                      if (ctrl.isPlayingLive) ...[
                        Container(
                          padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                          decoration: BoxDecoration(
                            color: const Color(0xFFEF4444).withValues(alpha: 0.18),
                            borderRadius: BorderRadius.circular(999),
                            border: Border.all(color: const Color(0xFFEF4444).withValues(alpha: 0.55)),
                          ),
                          child: const Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Icon(Icons.circle, size: 7, color: Color(0xFFEF4444)),
                              SizedBox(width: 5),
                              Text(
                                '直播',
                                style: TextStyle(color: Color(0xFFF87171), fontSize: 11, fontWeight: FontWeight.w800),
                              ),
                            ],
                          ),
                        ),
                        const SizedBox(width: 8),
                      ],
                      Flexible(
                        child: Text(
                          detail != null
                              ? (epName.isNotEmpty && epName != detail.title ? '${detail.title}  $epName' : detail.title)
                              : (ctrl.activeLiveChannelTitle ?? '播放中'),
                          maxLines: 1,
                          overflow: TextOverflow.ellipsis,
                          style: TextStyle(color: c.text, fontSize: 15.5, fontWeight: FontWeight.w700),
                        ),
                      ),
                      if (seasonBadge != null) ...[
                        const SizedBox(width: 8),
                        MouseRegion(
                          cursor: SystemMouseCursors.click,
                          child: Tooltip(
                            message: '共 ${sortedSeasons.length} 季 · 点击在侧栏切换季',
                            child: GestureDetector(
                              onTap: () {
                                if (!ctrl.playerDrawerOpen) ctrl.togglePlayerDrawer();
                                setState(() => _drawerTab = 0);
                              },
                              child: Container(
                                padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                                decoration: BoxDecoration(
                                  color: c.accentSoft,
                                  borderRadius: BorderRadius.circular(999),
                                  border: Border.all(color: c.accentLine),
                                ),
                                child: Text(
                                  seasonBadge,
                                  style: TextStyle(color: c.accent, fontSize: 11, fontWeight: FontWeight.w800),
                                ),
                              ),
                            ),
                          ),
                        ),
                      ],
                      if (eps.length > 1) ...[
                        const SizedBox(width: 8),
                        Text(
                          '${ctrl.activeEpisodeIndex + 1}/${eps.length}',
                          style: TextStyle(
                            color: c.secondary,
                            fontSize: 12,
                            fontFamily: IdjFonts.mono,
                            fontFamilyFallback: IdjFonts.monoFallback,
                          ),
                        ),
                      ],
                      const SizedBox(width: 10),
                      Container(
                        padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                        decoration: BoxDecoration(
                          color: c.accentWarm.withValues(alpha: 0.14),
                          borderRadius: BorderRadius.circular(999),
                          border: Border.all(color: c.accentWarm.withValues(alpha: 0.35)),
                        ),
                        child: Text(
                          (ctrl.usingSoftwareFallback || !ctrl.settings.hardwareDecode) ? 'libmpv 软解' : 'libmpv 硬解',
                          style: TextStyle(color: c.accentWarm, fontSize: 11, fontWeight: FontWeight.w700),
                        ),
                      ),
                    ],
                  ),
                ),
                if (detail != null) ...[
                  YMControlSurface(
                    circle: true,
                    width: 34,
                    height: 34,
                    tooltip: '复制片名',
                    onTap: () {
                      Clipboard.setData(ClipboardData(text: detail.title));
                      _showOsd('已复制片名');
                      ctrl.showToast('已复制片名：${detail.title}');
                    },
                    child: Icon(Icons.copy_rounded, size: 15, color: c.text),
                  ),
                  const SizedBox(width: 6),
                  YMControlSurface(
                    circle: true,
                    width: 34,
                    height: 34,
                    tooltip: isFav ? '取消收藏' : '加入收藏',
                    onTap: () => ctrl.toggleFavorite(detail),
                    child: Icon(
                      isFav ? Icons.favorite_rounded : Icons.favorite_border_rounded,
                      size: 16,
                      color: isFav ? c.favorite : c.text,
                    ),
                  ),
                  const SizedBox(width: 6),
                ],
                YMControlSurface(
                  circle: true,
                  width: 34,
                  height: 34,
                  focused: ctrl.videoFillMode,
                  tooltip: ctrl.videoFillMode ? '画面比例：铺满（点击切适应）' : '画面比例：适应（点击切铺满）',
                  onTap: () {
                    ctrl.toggleVideoFillMode();
                    _showOsd(ctrl.videoFillMode ? '画面：铺满' : '画面：适应');
                  },
                  child: Icon(
                    ctrl.videoFillMode ? Icons.fit_screen_rounded : Icons.aspect_ratio_rounded,
                    size: 16,
                    color: ctrl.videoFillMode ? c.accent : c.text,
                  ),
                ),
                const SizedBox(width: 6),
                ValueListenableBuilder<String?>(
                  valueListenable: ctrl.sleepTimerLabelNotifier,
                  builder: (_, sleepLabel, _) {
                    final active = sleepLabel != null;
                    return PopupMenuButton<int>(
                      tooltip: active ? '定时关闭：$sleepLabel' : '定时关闭',
                      color: c.surface,
                      shape: RoundedRectangleBorder(
                        borderRadius: BorderRadius.circular(12),
                        side: BorderSide(color: c.hairline),
                      ),
                      onSelected: (minutes) => ctrl.setSleepTimer(minutes),
                      itemBuilder: (_) => [
                        for (final opt in [
                          (0, '关闭定时'),
                          if (!ctrl.isPlayingLive) (-1, '本集播完暂停'),
                          (15, '15 分钟后暂停'),
                          (30, '30 分钟后暂停'),
                          (60, '60 分钟后暂停'),
                        ])
                          PopupMenuItem<int>(
                            value: opt.$1,
                            child: Row(
                              children: [
                                Icon(
                                  ctrl.sleepTimerMode == opt.$1
                                      ? Icons.check_circle_rounded
                                      : Icons.schedule_rounded,
                                  size: 15,
                                  color: ctrl.sleepTimerMode == opt.$1 ? c.accent : c.secondary,
                                ),
                                const SizedBox(width: 8),
                                Text(
                                  opt.$2,
                                  style: TextStyle(
                                    color: ctrl.sleepTimerMode == opt.$1 ? c.accent : c.text,
                                    fontSize: 13,
                                    fontWeight: ctrl.sleepTimerMode == opt.$1 ? FontWeight.w700 : FontWeight.w500,
                                  ),
                                ),
                              ],
                            ),
                          ),
                      ],
                      child: Container(
                        height: 34,
                        padding: EdgeInsets.symmetric(horizontal: active ? 10 : 9),
                        decoration: BoxDecoration(
                          color: active ? c.accentSoft : c.controlBg,
                          borderRadius: BorderRadius.circular(999),
                          border: Border.all(color: active ? c.accentLine : c.hairline),
                        ),
                        child: Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Icon(Icons.bedtime_outlined, size: 15, color: active ? c.accent : c.text),
                            if (active) ...[
                              const SizedBox(width: 5),
                              Text(
                                sleepLabel,
                                style: IdjFonts.monoStyle(color: c.accent, fontSize: 11.5, fontWeight: FontWeight.w700),
                              ),
                            ],
                          ],
                        ),
                      ),
                    );
                  },
                ),
                const SizedBox(width: 6),
                YMControlSurface(
                  circle: true,
                  width: 34,
                  height: 34,
                  focused: ctrl.showTechHud,
                  tooltip: '技术信息 HUD（编码 / 帧率 / 硬解 / 码率）',
                  onTap: () => ctrl.toggleTechHud(),
                  child: Icon(
                    Icons.analytics_outlined,
                    size: 16,
                    color: ctrl.showTechHud ? c.accent : c.text,
                  ),
                ),
                const SizedBox(width: 8),
                YMSegmentedTabs(
                  labels: const ['16:9 影院', '9:16 竖屏'],
                  selectedIndex: ctrl.verticalDramaMode ? 1 : 0,
                  onChanged: (i) => ctrl.toggleVerticalDramaMode(i == 1),
                ),
                const SizedBox(width: 8),
                YMControlSurface(
                  radius: 999,
                  height: 34,
                  padding: const EdgeInsets.symmetric(horizontal: 12),
                  tooltip: '弹出独立悬浮窗：边看边找剧，支持全屏/游戏置顶 (P)',
                  onTap: ctrl.popOutFloatingVideo,
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Icon(Icons.picture_in_picture_alt_rounded, size: 15, color: c.accent),
                      const SizedBox(width: 5),
                      Text(
                        '独立悬浮窗',
                        style: TextStyle(color: c.text, fontSize: 12.5, fontWeight: FontWeight.w600),
                      ),
                    ],
                  ),
                ),
                const SizedBox(width: 8),
                YMControlSurface(
                  radius: 999,
                  height: 34,
                  padding: const EdgeInsets.symmetric(horizontal: 12),
                  onTap: ctrl.togglePlayerDrawer,
                  child: Center(
                    widthFactor: 1.0,
                    child: Text(
                      ctrl.playerDrawerOpen ? '收起侧栏' : (ctrl.isPlayingLive ? '频道' : '选集'),
                      style: TextStyle(color: c.text, fontSize: 12.5, fontWeight: FontWeight.w600),
                    ),
                  ),
                ),
                const SizedBox(width: 8),
                YMControlSurface(
                  circle: true,
                  width: 34,
                  height: 34,
                  tooltip: '全屏播放 (F / F11 / 双击画面)',
                  onTap: () {
                    ctrl.togglePlayerFullScreen(true);
                    _showOsd('全屏播放');
                    _flashChrome();
                  },
                  child: Icon(Icons.fullscreen_rounded, size: 18, color: c.text),
                ),
                if (!Platform.isMacOS) ...[const SizedBox(width: 10), WindowCaptionButtons(ctrl: ctrl, onMedia: true)],
              ],
            ),
          ),
        ],
      ),
    );
  }

  // ==================== 2. Desktop Video Stage (Mobile Center & Bottom Controls) ====================

  Widget _buildDesktopVideoStage(IdjColors c, AppController ctrl) {
    final eps = ctrl.activeDetail?.lines.elementAtOrNull(ctrl.activeLineIndex)?.episodes ?? const [];
    final hasPrev = ctrl.activeEpisodeIndex > 0;
    final hasNext = ctrl.activeEpisodeIndex + 1 < eps.length;

    return MouseRegion(
      onHover: (_) => _flashChrome(),
      onEnter: (_) => _flashChrome(),
      // Hide the pointer together with the auto-hidden controls so the stage is truly chrome-free.
      cursor: _chromeVisible ? SystemMouseCursors.basic : SystemMouseCursors.none,
      child: Listener(
        onPointerSignal: (sig) {
          if (ctrl.verticalDramaMode && sig is PointerScrollEvent) {
            _handleWheelEpisodeSwitch(sig);
          }
        },
        child: ClipRRect(
          borderRadius: ctrl.windowFullScreen ? BorderRadius.zero : BorderRadius.circular(18),
          child: Container(
            color: Colors.black,
            child: Stack(
              fit: StackFit.expand,
              children: [
                if (ctrl.verticalDramaMode && (ctrl.activeDetail?.cover.isNotEmpty ?? false))
                  RepaintBoundary(
                    child: Opacity(
                      opacity: 0.24,
                      child: ImageFiltered(
                        imageFilter: ImageFilter.blur(sigmaX: 16, sigmaY: 16),
                        child: Image.network(
                          ctrl.activeDetail!.cover,
                          cacheWidth: 160,
                          fit: BoxFit.cover,
                          filterQuality: FilterQuality.low,
                          gaplessPlayback: true,
                          errorBuilder: (_, _, _) => const SizedBox.shrink(),
                        ),
                      ),
                    ),
                  ),

                // Gesture layer over video: tap = toggle chrome, double-tap = play/pause, long-press = 2.0x!
                GestureDetector(
                  behavior: HitTestBehavior.opaque,
                  onTap: () {
                    if (_showSpeedPopover) {
                      setState(() => _showSpeedPopover = false);
                    } else {
                      setState(() => _chromeVisible = !_chromeVisible);
                      if (_chromeVisible) _rearmAutoHide();
                    }
                  },
                  onDoubleTap: () {
                    final entering = !ctrl.windowFullScreen;
                    ctrl.togglePlayerFullScreen();
                    _showOsd(entering ? '全屏播放' : '已退出全屏');
                    _flashChrome();
                  },
                  onLongPressStart: (_) => _startHold2x(),
                  onLongPressEnd: (_) => _endHold2x(),
                  child: Center(
                    child: ctrl.verticalDramaMode
                        ? AspectRatio(
                            aspectRatio: 9 / 16,
                            child: ClipRRect(
                              borderRadius: BorderRadius.circular(14),
                              child: Video(
                                key: const ValueKey('idj_video_surface'),
                                controller: ctrl.videoController,
                                controls: NoVideoControls,
                                fit: ctrl.videoBoxFit,
                              ),
                            ),
                          )
                        : Video(
                            key: const ValueKey('idj_video_surface'),
                            controller: ctrl.videoController,
                            controls: NoVideoControls,
                            fit: ctrl.videoBoxFit,
                          ),
                  ),
                ),

                // Opaque First-Frame Anti-Residue Curtain: completely masks any retained GPU frame
                // from the previous drama/episode until the new stream decodes its first real frame!
                Positioned.fill(
                  child: IgnorePointer(
                    ignoring: ctrl.videoFirstFrameReady && !ctrl.loadingPlayer,
                    child: AnimatedOpacity(
                      opacity: (!ctrl.videoFirstFrameReady || ctrl.loadingPlayer) && ctrl.playerError == null
                          ? 1.0
                          : 0.0,
                      duration: ctrl.videoFirstFrameReady ? const Duration(milliseconds: 220) : Duration.zero,
                      child: Container(
                        color: const Color(0xFF0A0A0C),
                        child: Stack(
                          fit: StackFit.expand,
                          children: [
                            if (ctrl.activeDetail?.cover.isNotEmpty ?? false)
                              RepaintBoundary(
                                child: Opacity(
                                  opacity: 0.30,
                                  child: ImageFiltered(
                                    imageFilter: ImageFilter.blur(sigmaX: 16, sigmaY: 16),
                                    child: Image.network(
                                      ctrl.activeDetail!.cover,
                                      cacheWidth: 160,
                                      fit: BoxFit.cover,
                                      filterQuality: FilterQuality.low,
                                      gaplessPlayback: true,
                                      errorBuilder: (_, _, _) => const SizedBox.shrink(),
                                    ),
                                  ),
                                ),
                              ),
                            const Center(child: YMVideoBufferingBadge()),
                          ],
                        ),
                      ),
                    ),
                  ),
                ),

                // Smooth 120fps Continuous Virtual Danmaku Layer (never unmounted on episode transition!)
                if (ctrl.settings.danmakuEnabled)
                  Positioned.fill(
                    child: LayoutBuilder(
                      builder: (_, stageBox) {
                        final areaH = DanmakuOverlay.computeStageAreaHeight(
                          stageBox.maxHeight,
                          topAreaRatio: ctrl.settings.danmakuTopRatio,
                          avoidSubtitles: ctrl.settings.danmakuAvoidSubtitles,
                        );
                        final areaW = ctrl.verticalDramaMode
                            ? (stageBox.maxHeight * 9 / 16).clamp(240.0, stageBox.maxWidth)
                            : stageBox.maxWidth;
                        return Align(
                          alignment: Alignment.topCenter,
                          child: Padding(
                            padding: const EdgeInsets.only(top: 12),
                            child: ClipRect(
                              child: SizedBox(
                                width: areaW,
                                height: areaH,
                                child: DanmakuOverlay(
                                  key: const ValueKey('danmaku_overlay'),
                                  items: ctrl.activePlayResult?.danmaku ?? const [],
                                  player: ctrl.videoPlayer,
                                  opacity: ctrl.settings.danmakuOpacity,
                                  fontSize: ctrl.settings.danmakuFontSize,
                                  topAreaRatio: ctrl.settings.danmakuTopRatio,
                                  speed: ctrl.settings.danmakuSpeed,
                                  avoidSubtitles: ctrl.settings.danmakuAvoidSubtitles,
                                  stageHeight: stageBox.maxHeight,
                                  fontPreset: ctrl.settings.fontPreset,
                                  transitionSeq: ctrl.danmakuTransitionSeq,
                                  isSeamlessAdvance: ctrl.danmakuLastTransitionSeamless,
                                  previousEpisodeDurationSec: ctrl.danmakuPreviousEpisodeDurationSec,
                                ),
                              ),
                            ),
                          ),
                        );
                      },
                    ),
                  ),

                // Long-press 2.0x indicator or transient OSD pill
                if (_longPressSpeedActive || _osdText != null)
                  Positioned(
                    top: 22,
                    left: 0,
                    right: 0,
                    child: Center(
                      child: IgnorePointer(
                        child: Container(
                          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 7),
                          decoration: BoxDecoration(
                            color: Colors.black.withValues(alpha: 0.72),
                            borderRadius: BorderRadius.circular(999),
                            border: Border.all(color: c.accent.withValues(alpha: 0.45)),
                          ),
                          child: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              if (_longPressSpeedActive) ...[
                                Icon(Icons.fast_forward_rounded, color: c.accent, size: 15),
                                const SizedBox(width: 6),
                              ],
                              Text(
                                _longPressSpeedActive ? '2.0× 倍速播放中' : _osdText!,
                                style: TextStyle(color: c.accent, fontSize: 12.5, fontWeight: FontWeight.w700),
                              ),
                            ],
                          ),
                        ),
                      ),
                    ),
                  ),

                // Mobile-style Center Controls (`⟲10 · ▶/⏸ · ⟳10`)
                if (ctrl.videoFirstFrameReady && !ctrl.loadingPlayer && ctrl.playerError == null)
                  Positioned.fill(
                    child: IgnorePointer(
                      ignoring: !_chromeVisible,
                      child: AnimatedOpacity(
                        opacity: _chromeVisible ? 1.0 : 0.0,
                        duration: const Duration(milliseconds: 180),
                        child: Center(child: _buildCenterControls(c, ctrl, compact: false)),
                      ),
                    ),
                  ),

                // Mid-playback network rebuffering pill (after first frame is already shown)
                if (ctrl.videoFirstFrameReady &&
                    ctrl.playerBuffering &&
                    !ctrl.loadingPlayer &&
                    ctrl.playerError == null)
                  const Center(child: YMVideoBufferingBadge(compact: true)),
                if (ctrl.playerError != null)
                  Center(
                    child: YMDockSurface(
                      radius: 18,
                      padding: const EdgeInsets.symmetric(horizontal: 24, vertical: 18),
                      child: Column(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Icon(Icons.error_outline_rounded, color: c.danger, size: 28),
                          const SizedBox(height: 8),
                          ConstrainedBox(
                            constraints: const BoxConstraints(maxWidth: 420),
                            child: Text(
                              ctrl.playerError!,
                              textAlign: TextAlign.center,
                              style: TextStyle(color: c.text, fontSize: 13.5),
                            ),
                          ),
                          const SizedBox(height: 14),
                          Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              YMControlSurface(
                                radius: 999,
                                focused: true,
                                padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 7),
                                onTap: () => ctrl.retryPlayback(),
                                child: Text(
                                  '重试播放',
                                  style: TextStyle(color: c.accent, fontSize: 12.5, fontWeight: FontWeight.w700),
                                ),
                              ),
                              const SizedBox(width: 8),
                              YMControlSurface(
                                radius: 999,
                                padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 7),
                                onTap: () => ctrl.retryPlayback(forceSoftware: true),
                                child: Text(
                                  '切软解重试',
                                  style: TextStyle(color: c.text, fontSize: 12.5, fontWeight: FontWeight.w600),
                                ),
                              ),
                              const SizedBox(width: 8),
                              YMControlSurface(
                                radius: 999,
                                padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 7),
                                onTap: ctrl.dismissPlayerError,
                                child: Text(
                                  '关闭',
                                  style: TextStyle(color: c.tertiary, fontSize: 12.5, fontWeight: FontWeight.w600),
                                ),
                              ),
                            ],
                          ),
                        ],
                      ),
                    ),
                  ),

                // Tech Info HUD overlay (top-left, polls mpv properties only while visible)
                if (ctrl.showTechHud)
                  Positioned(
                    top: ctrl.windowFullScreen ? 68 : 16,
                    left: 16,
                    child: _TechInfoHudOverlay(ctrl: ctrl),
                  ),

                // Floating `跳过片头` quick button
                if (!ctrl.isPlayingLive && ctrl.videoFirstFrameReady && !ctrl.loadingPlayer && ctrl.playerError == null)
                  Positioned(
                    right: 20,
                    bottom: 94,
                    child: _buildSkipIntroOverlay(c, ctrl, compact: false),
                  ),

                // 3-Tier Finale Auto-Continue Countdown Overlay (`播完连刷推荐`)
                if (ctrl.pendingNextDrama != null)
                  Positioned(
                    right: 22,
                    bottom: 96,
                    child: _NextDramaCountdownCard(
                      key: ValueKey('next_drama_${ctrl.pendingNextDrama!.item.sid}'),
                      recommendation: ctrl.pendingNextDrama!,
                      onPlayNow: ctrl.playPendingNextDrama,
                      onCancel: ctrl.dismissNextDramaOverlay,
                    ),
                  ),

                // Speed Popover anchored above bottom bar
                if (_showSpeedPopover && !ctrl.isPlayingLive)
                  Positioned(
                    right: 20,
                    bottom: 84,
                    child: YMDockSurface(
                      radius: 16,
                      padding: const EdgeInsets.all(8),
                      child: Row(
                        mainAxisSize: MainAxisSize.min,
                        children: _speeds.map((sp) {
                          final on = (ctrl.playbackSpeed - sp).abs() < 0.01;
                          return Padding(
                            padding: const EdgeInsets.symmetric(horizontal: 3),
                            child: YMControlSurface(
                              radius: 10,
                              focused: on,
                              padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                              onTap: () {
                                ctrl.setPlaybackSpeed(sp);
                                setState(() => _showSpeedPopover = false);
                                _showOsd('倍速 ${_fmtRate(sp)}');
                              },
                              child: Text(
                                _fmtRate(sp),
                                style: TextStyle(
                                  color: on ? c.accent : c.text,
                                  fontSize: 12.5,
                                  fontWeight: on ? FontWeight.w800 : FontWeight.w500,
                                  fontFamily: IdjFonts.mono,
                                  fontFamilyFallback: IdjFonts.monoFallback,
                                ),
                              ),
                            ),
                          );
                        }).toList(),
                      ),
                    ),
                  ),

                // Fullscreen Top Overlay Bar (auto-hides with _chromeVisible)
                if (ctrl.windowFullScreen)
                  Positioned(
                    top: 0,
                    left: 0,
                    right: 0,
                    child: IgnorePointer(
                      ignoring: !_chromeVisible,
                      child: AnimatedOpacity(
                        opacity: _chromeVisible ? 1.0 : 0.0,
                        duration: const Duration(milliseconds: 200),
                        child: Container(
                          padding: const EdgeInsets.fromLTRB(20, 14, 20, 22),
                          decoration: BoxDecoration(
                            gradient: LinearGradient(
                              begin: Alignment.topCenter,
                              end: Alignment.bottomCenter,
                              colors: [Colors.black.withValues(alpha: 0.82), Colors.transparent],
                            ),
                          ),
                          child: Row(
                            children: [
                              _DockPill(
                                icon: Icons.fullscreen_exit_rounded,
                                label: '退出全屏',
                                active: false,
                                onTap: () {
                                  ctrl.togglePlayerFullScreen(false);
                                  _flashChrome();
                                },
                              ),
                              const SizedBox(width: 14),
                              if (ctrl.isPlayingLive) ...[
                                Container(
                                  padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                                  decoration: BoxDecoration(
                                    color: const Color(0xFFEF4444).withValues(alpha: 0.22),
                                    borderRadius: BorderRadius.circular(999),
                                    border: Border.all(color: const Color(0xFFEF4444).withValues(alpha: 0.65)),
                                  ),
                                  child: const Row(
                                    mainAxisSize: MainAxisSize.min,
                                    children: [
                                      Icon(Icons.circle, size: 7, color: Color(0xFFEF4444)),
                                      SizedBox(width: 5),
                                      Text(
                                        '直播',
                                        style: TextStyle(color: Colors.white, fontSize: 11, fontWeight: FontWeight.w800),
                                      ),
                                    ],
                                  ),
                                ),
                                const SizedBox(width: 8),
                              ],
                              Expanded(
                                child: Text(
                                  ctrl.activeDetail != null
                                      ? (() {
                                          final name = eps.elementAtOrNull(ctrl.activeEpisodeIndex)?.name ?? '';
                                          return (name.isNotEmpty && name != ctrl.activeDetail!.title)
                                              ? '${ctrl.activeDetail!.title}  $name'
                                              : ctrl.activeDetail!.title;
                                        })()
                                      : (ctrl.activeLiveChannelTitle ?? '全屏播放'),
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: const TextStyle(
                                    color: Colors.white,
                                    fontSize: 15,
                                    fontWeight: FontWeight.w700,
                                  ),
                                ),
                              ),
                              YMSegmentedTabs(
                                labels: const ['16:9 影院', '9:16 竖屏'],
                                selectedIndex: ctrl.verticalDramaMode ? 1 : 0,
                                onChanged: (i) {
                                  ctrl.toggleVerticalDramaMode(i == 1);
                                  _flashChrome();
                                },
                              ),
                              const SizedBox(width: 10),
                              _DockPill(
                                icon: Icons.playlist_play_rounded,
                                label: ctrl.playerDrawerOpen
                                    ? (ctrl.isPlayingLive ? '收起频道' : '收起选集')
                                    : (ctrl.isPlayingLive ? '频道' : '选集'),
                                active: ctrl.playerDrawerOpen,
                                onTap: () {
                                  ctrl.togglePlayerDrawer();
                                  _flashChrome();
                                },
                              ),
                            ],
                          ),
                        ),
                      ),
                    ),
                  ),

                // Bottom Gradient + Mobile-Parity Timeline & Action Bar
                Positioned(
                  left: 0,
                  right: 0,
                  bottom: 0,
                  child: IgnorePointer(
                    ignoring: !_chromeVisible,
                    child: AnimatedOpacity(
                      opacity: _chromeVisible ? 1.0 : 0.0,
                      duration: const Duration(milliseconds: 200),
                      child: Container(
                        padding: const EdgeInsets.fromLTRB(18, 28, 18, 12),
                        decoration: BoxDecoration(
                          gradient: LinearGradient(
                            begin: Alignment.topCenter,
                            end: Alignment.bottomCenter,
                            colors: [Colors.transparent, Colors.black.withValues(alpha: 0.86)],
                          ),
                        ),
                        child: Column(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            _buildTimeline(c, ctrl),
                            const SizedBox(height: 6),
                            Row(
                              children: [
                                if (hasPrev)
                                  _CircleGlassIcon(
                                    icon: Icons.skip_previous_rounded,
                                    tooltip: '上一集',
                                    onTap: () => _stepEpisode(-1),
                                  ),
                                if (hasPrev) const SizedBox(width: 6),
                                StreamBuilder<bool>(
                                  stream: ctrl.videoPlayer.stream.playing,
                                  initialData: ctrl.videoPlayer.state.playing,
                                  builder: (_, snap) {
                                    final playing = snap.data == true;
                                    return _CircleGlassIcon(
                                      icon: playing ? Icons.pause_rounded : Icons.play_arrow_rounded,
                                      size: 38,
                                      iconSize: 20,
                                      onTap: () {
                                        ctrl.videoPlayer.playOrPause();
                                        _flashChrome();
                                      },
                                    );
                                  },
                                ),
                                if (hasNext) const SizedBox(width: 6),
                                if (hasNext)
                                  _CircleGlassIcon(
                                    icon: Icons.skip_next_rounded,
                                    tooltip: '下一集',
                                    onTap: () => _stepEpisode(1),
                                  ),
                                const SizedBox(width: 12),
                                _buildTimeText(ctrl),
                                const Spacer(),
                                Builder(
                                  builder: (_) {
                                    final vol = ctrl.effectiveVideoVolume;
                                    final muted = ctrl.videoMuted || vol <= 0.001;
                                    final pct = (vol * 100).round();
                                    return Row(
                                      mainAxisSize: MainAxisSize.min,
                                      children: [
                                        _CircleGlassIcon(
                                          icon: _volumeIcon(vol, muted),
                                          size: 34,
                                          iconSize: 16,
                                          accent: muted,
                                          tooltip: muted ? '取消静音 (M)' : '静音 (M)',
                                          onTap: () {
                                            ctrl.toggleVideoMute();
                                            _showOsd(
                                              ctrl.videoMuted
                                                  ? '已静音'
                                                  : '音量 ${(ctrl.effectiveVideoVolume * 100).round()}%',
                                            );
                                            _flashChrome();
                                          },
                                        ),
                                        const SizedBox(width: 4),
                                        SizedBox(
                                          width: 84,
                                          child: SliderTheme(
                                            data: SliderThemeData(
                                              trackHeight: 3,
                                              activeTrackColor: c.accent,
                                              inactiveTrackColor: Colors.white.withValues(alpha: 0.24),
                                              thumbColor: Colors.white,
                                              thumbShape: const RoundSliderThumbShape(enabledThumbRadius: 5.5),
                                              overlayShape: const RoundSliderOverlayShape(overlayRadius: 11),
                                            ),
                                            child: Slider(
                                              value: vol,
                                              onChanged: (v) {
                                                ctrl.setVideoVolume(v);
                                                _flashChrome();
                                              },
                                              onChangeEnd: (v) {
                                                ctrl.setVideoVolume(v, persist: true);
                                                _showOsd(
                                                  ctrl.videoMuted
                                                      ? '已静音'
                                                      : '音量 ${(ctrl.effectiveVideoVolume * 100).round()}%',
                                                );
                                              },
                                            ),
                                          ),
                                        ),
                                        SizedBox(
                                          width: 34,
                                          child: Text(
                                            '$pct%',
                                            textAlign: TextAlign.right,
                                            style: const TextStyle(
                                              color: Colors.white70,
                                              fontSize: 11,
                                              fontFamily: IdjFonts.mono,
                                              fontFamilyFallback: IdjFonts.monoFallback,
                                            ),
                                          ),
                                        ),
                                      ],
                                    );
                                  },
                                ),
                                if (!ctrl.isPlayingLive) ...[
                                  const SizedBox(width: 8),
                                  _DockPill(
                                    label: _fmtRate(ctrl.playbackSpeed),
                                    active: (ctrl.playbackSpeed - 1.0).abs() > 0.01 || _showSpeedPopover,
                                    onTap: () => setState(() => _showSpeedPopover = !_showSpeedPopover),
                                  ),
                                ],
                                const SizedBox(width: 8),
                                _DockPill(
                                  icon: Icons.subtitles_outlined,
                                  label: ctrl.settings.danmakuEnabled ? '弹幕 开' : '弹幕 关',
                                  active: ctrl.settings.danmakuEnabled,
                                  onTap: () {
                                    final next = !ctrl.settings.danmakuEnabled;
                                    ctrl.updateSettings(ctrl.settings.copyWith(danmakuEnabled: next));
                                    _flashChrome();
                                  },
                                ),
                                const SizedBox(width: 8),
                                _CircleGlassIcon(
                                  icon: ctrl.windowFullScreen
                                      ? Icons.fullscreen_exit_rounded
                                      : Icons.fullscreen_rounded,
                                  size: 34,
                                  iconSize: 18,
                                  accent: ctrl.windowFullScreen,
                                  tooltip: ctrl.windowFullScreen ? '退出全屏 (F / Esc)' : '全屏播放 (F / F11)',
                                  onTap: () {
                                    final entering = !ctrl.windowFullScreen;
                                    ctrl.togglePlayerFullScreen();
                                    _showOsd(entering ? '全屏播放' : '已退出全屏');
                                    _flashChrome();
                                  },
                                ),
                              ],
                            ),
                          ],
                        ),
                      ),
                    ),
                  ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
