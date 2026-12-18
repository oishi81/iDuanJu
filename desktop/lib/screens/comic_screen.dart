import 'dart:async';
import 'dart:io';
import 'package:flutter/gestures.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import '../core/app_controller.dart';
import '../core/models.dart';
import '../theme/doodle_kit.dart';
import '../theme/idj_theme.dart';
import '../theme/skeleton_kit.dart';
import '../widgets/desktop_chrome.dart';

// ==================== 2. Pro Desktop Comic Reader (Zero-Flash Lazy Loading, Auto-Play, Keyboard, Fullscreen) ====================

enum _ComicMode { single, dual, webtoon }

class ComicScreen extends StatefulWidget {
  final AppController ctrl;
  const ComicScreen({super.key, required this.ctrl});

  @override
  State<ComicScreen> createState() => _ComicScreenState();
}

class _ComicScreenState extends State<ComicScreen> {
  final _focusNode = FocusNode();
  final _pageCtrl = PageController();
  final _scrollCtrl = ScrollController();

  _ComicMode _mode = _ComicMode.single;
  int _currentPage = 0; // index of PageView (page or dual spread) or approximate webtoon page
  bool _autoPlaying = false;
  int _autoIntervalSec = 4; // 3 | 4 | 6 | 8 sec per page (or scroll speed in webtoon)
  Timer? _autoTimer;
  bool _showChapterDrawer = false;
  bool _hudVisible = true;
  Timer? _hudTimer;
  String _lastComicSid = '';
  String _lastChapterKey = '';
  int _maxWebtoonBuiltIdx = -1;
  final Set<String> _precachedUrls = {};
  DateTime _lastChapterJumpAt = DateTime.fromMillisecondsSinceEpoch(0);
  DateTime _lastWheelTurnAt = DateTime.fromMillisecondsSinceEpoch(0);

  @override
  void initState() {
    super.initState();
    _mode = widget.ctrl.comicDualPage ? _ComicMode.dual : _ComicMode.webtoon;
    _scrollCtrl.addListener(_onWebtoonScroll);
    HardwareKeyboard.instance.addHandler(_onHardwareKey);
  }

  @override
  void dispose() {
    HardwareKeyboard.instance.removeHandler(_onHardwareKey);
    _autoTimer?.cancel();
    _hudTimer?.cancel();
    _scrollCtrl.removeListener(_onWebtoonScroll);
    _scrollCtrl.dispose();
    _pageCtrl.dispose();
    _focusNode.dispose();
    super.dispose();
  }

  int _totalSlides(int imageCount) {
    if (imageCount <= 0) return 0;
    return _mode == _ComicMode.dual ? (imageCount / 2).ceil() : imageCount;
  }

  void _syncChapterChange() {
    final ctrl = widget.ctrl;
    final sid = ctrl.activeComic?.sid ?? '';
    if (sid != _lastComicSid) {
      _lastComicSid = sid;
      _showChapterDrawer = false;
      _precachedUrls.clear();
    }
    final key = '$sid:${ctrl.activeComicChapterIndex}:${ctrl.comicImages.length}';
    if (key != _lastChapterKey) {
      _lastChapterKey = key;
      _currentPage = 0;
      _maxWebtoonBuiltIdx = -1;
      WidgetsBinding.instance.addPostFrameCallback((_) {
        if (!mounted) return;
        if (_pageCtrl.hasClients) _pageCtrl.jumpToPage(0);
        if (_scrollCtrl.hasClients) _scrollCtrl.jumpTo(0);
        _prefetchWindow(0);
      });
    }
  }

  void _prefetchWindow(int slideIdx) {
    final ctrl = widget.ctrl;
    final imgs = ctrl.comicImages;
    if (imgs.isEmpty || !mounted) return;
    // Start strictly AFTER the currently visible page/spread:
    // Dual-page slideIdx displays [slideIdx*2, slideIdx*2+1], so next unshown image is (slideIdx+1)*2.
    final nextStart = _mode == _ComicMode.dual ? (slideIdx + 1) * 2 : slideIdx + 1;
    final rustLookahead = _mode == _ComicMode.webtoon ? 10 : 8;
    final decodeLookahead = _mode == _ComicMode.webtoon ? 5 : 4;

    if (nextStart < imgs.length) {
      // 1) Warm Rust proxy LRU byte cache (downloads + stripe descrambling off UI thread)
      final endRust = (nextStart + rustLookahead).clamp(0, imgs.length);
      final batch = <String>[];
      for (int i = nextStart; i < endRust; i++) {
        final u = imgs[i].displayUrl;
        if (u.isNotEmpty) batch.add(u);
      }
      ctrl.prefetchComicImages(batch);

      // 2) Pre-decode next 4-5 images into Flutter ImageCache for instant 0ms turns
      final endDecode = (nextStart + decodeLookahead).clamp(0, imgs.length);
      for (int i = nextStart; i < endDecode; i++) {
        final u = imgs[i].displayUrl;
        if (u.isNotEmpty && !_precachedUrls.contains(u)) {
          if (_precachedUrls.length > 240) _precachedUrls.clear();
          _precachedUrls.add(u);
          unawaited(
            precacheImage(NetworkImage(u), context).catchError((_) {
              _precachedUrls.remove(u);
            }),
          );
        }
      }
    }

    // 3) Preload next chapter's page list + first 6 images when nearing the end of current chapter
    final remaining = imgs.length - nextStart;
    if (remaining <= 6 || (imgs.isNotEmpty && nextStart * 5 >= imgs.length * 3)) {
      unawaited(ctrl.prefetchNextComicChapter(lookaheadPages: 6));
    }
  }

  void _onWebtoonScroll() {
    if (_mode != _ComicMode.webtoon || !_scrollCtrl.hasClients) return;
    final imgs = widget.ctrl.comicImages;
    if (imgs.isEmpty) return;
    final max = _scrollCtrl.position.maxScrollExtent;
    if (max <= 0) return;
    final approx = ((_scrollCtrl.offset / max) * (imgs.length - 1)).round().clamp(0, imgs.length - 1);
    if (approx != _currentPage) {
      setState(() => _currentPage = approx);
      _prefetchWindow(approx);
    }
  }

  void _flashHud() {
    if (!_hudVisible) setState(() => _hudVisible = true);
    _hudTimer?.cancel();
    if (widget.ctrl.comicImmersive) {
      _hudTimer = Timer(const Duration(seconds: 3), () {
        if (mounted && widget.ctrl.comicImmersive && !_showChapterDrawer) {
          setState(() => _hudVisible = false);
        }
      });
    }
  }

  void _jumpChapter(int delta, {bool fromRepeat = false}) {
    final ctrl = widget.ctrl;
    if (ctrl.loadingComic || ctrl.activeComic == null) return;
    final now = DateTime.now();
    final minGapMs = fromRepeat ? 900 : 380;
    if (now.difference(_lastChapterJumpAt).inMilliseconds < minGapMs) return;
    final nextIdx = ctrl.activeComicChapterIndex + delta;
    final chLen = ctrl.activeComic!.chapters.length;
    if (nextIdx < 0) {
      ctrl.showToast('已经是第一话第一页');
      return;
    }
    if (nextIdx >= chLen) {
      _stopAutoPlay();
      ctrl.showToast('已经是最后一话');
      return;
    }
    _lastChapterJumpAt = now;
    ctrl.loadComicChapter(nextIdx);
  }

  void _goToSlide(int target, {bool fromRepeat = false}) {
    final ctrl = widget.ctrl;
    if (ctrl.loadingComic) return;
    final total = _totalSlides(ctrl.comicImages.length);
    if (total <= 0) {
      if (target > 0) {
        _jumpChapter(1, fromRepeat: fromRepeat);
      } else if (target < 0) {
        _jumpChapter(-1, fromRepeat: fromRepeat);
      }
      return;
    }
    if (target < 0) {
      _jumpChapter(-1, fromRepeat: fromRepeat);
      return;
    }
    if (target >= total) {
      _jumpChapter(1, fromRepeat: fromRepeat);
      return;
    }
    setState(() => _currentPage = target);
    if (_mode != _ComicMode.webtoon && _pageCtrl.hasClients) {
      _pageCtrl.animateToPage(
        target,
        duration: const Duration(milliseconds: 220),
        curve: Curves.easeOutCubic,
      );
    }
    _prefetchWindow(target);
  }

  void _stepPage(int delta, {bool fromRepeat = false}) {
    final ctrl = widget.ctrl;
    if (ctrl.loadingComic) return;
    if (_mode == _ComicMode.webtoon) {
      if (!_scrollCtrl.hasClients) {
        if (delta > 0) {
          _jumpChapter(1, fromRepeat: fromRepeat);
        } else if (delta < 0) {
          _jumpChapter(-1, fromRepeat: fromRepeat);
        }
        return;
      }
      final pos = _scrollCtrl.position;
      final max = pos.maxScrollExtent;
      if (delta > 0 && (max <= 2 || pos.pixels >= max - 24)) {
        _jumpChapter(1, fromRepeat: fromRepeat);
        return;
      }
      if (delta < 0 && pos.pixels <= 24) {
        _jumpChapter(-1, fromRepeat: fromRepeat);
        return;
      }
      final next = (pos.pixels + delta * 520.0).clamp(0.0, max);
      _scrollCtrl.animateTo(
        next,
        duration: const Duration(milliseconds: 200),
        curve: Curves.easeOutCubic,
      );
      return;
    }
    _goToSlide(_currentPage + delta, fromRepeat: fromRepeat);
  }

  void _toggleAutoPlay() {
    if (_autoPlaying) {
      _stopAutoPlay();
    } else {
      _startAutoPlay();
    }
  }

  void _startAutoPlay() {
    _autoTimer?.cancel();
    setState(() => _autoPlaying = true);
    if (_mode == _ComicMode.webtoon) {
      // Smooth 30fps auto-scroll in webtoon mode
      _autoTimer = Timer.periodic(const Duration(milliseconds: 33), (_) {
        if (!mounted || !_scrollCtrl.hasClients) return;
        final speedPx = switch (_autoIntervalSec) {
          3 => 4.2,
          4 => 2.8,
          6 => 1.8,
          _ => 1.2,
        };
        final max = _scrollCtrl.position.maxScrollExtent;
        if (_scrollCtrl.offset >= max - 2) {
          final chLen = widget.ctrl.activeComic?.chapters.length ?? 0;
          if (widget.ctrl.activeComicChapterIndex + 1 < chLen) {
            _jumpChapter(1);
          } else {
            _stopAutoPlay();
          }
          return;
        }
        _scrollCtrl.jumpTo((_scrollCtrl.offset + speedPx).clamp(0.0, max));
      });
    } else {
      _autoTimer = Timer.periodic(Duration(seconds: _autoIntervalSec), (_) {
        if (!mounted) return;
        _goToSlide(_currentPage + 1);
      });
    }
    widget.ctrl.showToast(_mode == _ComicMode.webtoon ? '已开启自动滚屏（空格暂停）' : '已开启自动翻页：每 ${_autoIntervalSec}s 翻页');
  }

  void _stopAutoPlay() {
    _autoTimer?.cancel();
    _autoTimer = null;
    if (_autoPlaying) {
      setState(() => _autoPlaying = false);
    }
  }

  void _cycleAutoSpeed() {
    const opts = [3, 4, 6, 8];
    final next = opts[(opts.indexOf(_autoIntervalSec) + 1) % opts.length];
    setState(() => _autoIntervalSec = next);
    if (_autoPlaying) _startAutoPlay();
  }

  void _setMode(_ComicMode next) {
    final wasAuto = _autoPlaying;
    _stopAutoPlay();
    setState(() {
      _mode = next;
      _currentPage = 0;
    });
    widget.ctrl.setComicDualPage(next == _ComicMode.dual);
    WidgetsBinding.instance.addPostFrameCallback((_) {
      if (!mounted) return;
      if (_pageCtrl.hasClients) _pageCtrl.jumpToPage(0);
      _maxWebtoonBuiltIdx = -1;
      _prefetchWindow(0);
      if (wasAuto) _startAutoPlay();
    });
  }

  bool _onHardwareKey(KeyEvent event) {
    if (event is! KeyDownEvent && event is! KeyRepeatEvent) return false;
    if (!mounted) return false;
    final ctrl = widget.ctrl;
    if (ctrl.activeTab != NavTab.comic || ctrl.activeComic == null) return false;
    if (ctrl.commandPaletteOpen ||
        ctrl.sourceManageOpen ||
        ctrl.musicNowPlayingOpen ||
        ctrl.showOnboarding ||
        ctrl.inspectingDetail != null ||
        ctrl.inspectingActor != null) {
      return false;
    }
    if (HardwareKeyboard.instance.isMetaPressed ||
        HardwareKeyboard.instance.isControlPressed) {
      return false;
    }
    final focusWidget = FocusManager.instance.primaryFocus?.context?.widget;
    if (focusWidget is EditableText) return false;

    final isRepeat = event is KeyRepeatEvent;
    final key = event.logicalKey;
    final rtl = _mode == _ComicMode.dual && ctrl.comicRtl;

    if (key == LogicalKeyboardKey.arrowRight || key == LogicalKeyboardKey.keyD) {
      _stepPage(rtl ? -1 : 1, fromRepeat: isRepeat);
      return true;
    } else if (key == LogicalKeyboardKey.arrowLeft || key == LogicalKeyboardKey.keyA) {
      _stepPage(rtl ? 1 : -1, fromRepeat: isRepeat);
      return true;
    } else if (key == LogicalKeyboardKey.arrowDown ||
        key == LogicalKeyboardKey.keyS ||
        key == LogicalKeyboardKey.pageDown) {
      _stepPage(1, fromRepeat: isRepeat);
      return true;
    } else if (key == LogicalKeyboardKey.arrowUp ||
        key == LogicalKeyboardKey.keyW ||
        key == LogicalKeyboardKey.pageUp) {
      _stepPage(-1, fromRepeat: isRepeat);
      return true;
    } else if (!isRepeat && key == LogicalKeyboardKey.space) {
      _toggleAutoPlay();
      return true;
    } else if (!isRepeat && key == LogicalKeyboardKey.bracketLeft) {
      _jumpChapter(-1);
      return true;
    } else if (!isRepeat && key == LogicalKeyboardKey.bracketRight) {
      _jumpChapter(1);
      return true;
    } else if (!isRepeat && key == LogicalKeyboardKey.keyF) {
      ctrl.setComicImmersive(!ctrl.comicImmersive);
      _flashHud();
      return true;
    } else if (!isRepeat && key == LogicalKeyboardKey.escape) {
      if (_showChapterDrawer) {
        setState(() => _showChapterDrawer = false);
      } else if (ctrl.comicImmersive) {
        ctrl.setComicImmersive(false);
        setState(() => _hudVisible = true);
      } else {
        _stopAutoPlay();
        ctrl.closeComic();
      }
      return true;
    }
    return false;
  }

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final ctrl = widget.ctrl;
    final detail = ctrl.activeComic;

    if (detail == null) {
      final comicSources = ctrl.comicPlugins;
      return Center(
        child: Padding(
          padding: const EdgeInsets.fromLTRB(92, 24, 36, 24),
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 680),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                const YMTabIcon(glyph: YMTabGlyph.comic, size: 42, active: true),
                const SizedBox(height: 16),
                Text('宽屏漫画阅览室', style: TextStyle(color: c.text, fontSize: 20, fontWeight: FontWeight.w800)),
                const SizedBox(height: 8),
                Text(
                  '选择下方任意漫画源进入书库，点开漫画即可使用单页、日漫双页或懒加载条漫阅览。',
                  textAlign: TextAlign.center,
                  style: TextStyle(color: c.secondary, fontSize: 13.5),
                ),
                if (comicSources.isNotEmpty) ...[
                  const SizedBox(height: 18),
                  Wrap(
                    spacing: 8,
                    runSpacing: 8,
                    alignment: WrapAlignment.center,
                    children: comicSources.map((p) {
                      return YMControlSurface(
                        radius: 999,
                        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
                        onTap: () {
                          ctrl.setTab(NavTab.home);
                          ctrl.selectHomeSource(p.id);
                        },
                        child: Text(
                          p.name,
                          style: TextStyle(color: c.text, fontSize: 13, fontWeight: FontWeight.w600),
                        ),
                      );
                    }).toList(),
                  ),
                ],
                const SizedBox(height: 18),
                YMControlSurface(
                  radius: 999,
                  padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 9),
                  onTap: () => ctrl.setTab(NavTab.home),
                  child: Text('返回首页挑漫画', style: TextStyle(color: c.accent, fontSize: 13, fontWeight: FontWeight.w700)),
                ),
              ],
            ),
          ),
        ),
      );
    }

    _syncChapterChange();
    final chapter = detail.chapters.elementAtOrNull(ctrl.activeComicChapterIndex);
    final totalSlides = _totalSlides(ctrl.comicImages.length);
    final safeSlide = totalSlides > 0 ? _currentPage.clamp(0, totalSlides - 1) : 0;
    final immersive = ctrl.comicImmersive;
    final showChrome = !immersive || _hudVisible || _showChapterDrawer;

    return Focus(
      focusNode: _focusNode,
      child: MouseRegion(
        onHover: (_) {
          if (immersive) _flashHud();
        },
        child: Container(
          color: immersive ? const Color(0xFF070709) : c.bg,
          child: Stack(
            fit: StackFit.expand,
            children: [
              // Main Lazy Comic Stage (smoothly yields right margin when chapter drawer opens)
              AnimatedPadding(
                duration: const Duration(milliseconds: 220),
                curve: Curves.easeOutCubic,
                padding: EdgeInsets.fromLTRB(
                  immersive ? 12 : 88,
                  immersive ? 10 : 104,
                  _showChapterDrawer ? 318 : (immersive ? 12 : 24),
                  immersive ? 10 : 76,
                ),
                child: ctrl.loadingComic
                    ? YMComicPagesSkeleton(dualPage: _mode == _ComicMode.dual)
                    : ctrl.comicImages.isEmpty
                        ? Center(
                            child: ConstrainedBox(
                              constraints: const BoxConstraints(maxWidth: 460),
                              child: Column(
                                mainAxisSize: MainAxisSize.min,
                                children: [
                                  Text(
                                    ctrl.comicError ?? '当前章节暂无图片',
                                    textAlign: TextAlign.center,
                                    style: TextStyle(color: c.secondary, fontSize: 14),
                                  ),
                                  const SizedBox(height: 12),
                                  YMControlSurface(
                                    radius: 999,
                                    padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 7),
                                    onTap: () {
                                      if (detail.chapters.isEmpty) {
                                        ctrl.openComic(
                                          MediaItem(
                                            id: detail.id,
                                            pluginId: detail.pluginId,
                                            title: detail.title,
                                            cover: detail.cover,
                                            kind: 'comic',
                                          ),
                                          forceRefresh: true,
                                        );
                                      } else {
                                        ctrl.loadComicChapter(ctrl.activeComicChapterIndex, forceRefresh: true);
                                      }
                                    },
                                    child: Text('重新加载', style: TextStyle(color: c.accent, fontSize: 12.5, fontWeight: FontWeight.w700)),
                                  ),
                                ],
                              ),
                            ),
                          )
                        : _buildComicCanvas(c, ctrl, totalSlides),
              ),

              // Top Floating Reader Header (Back / Title / Chapter Picker / Fullscreen / Win Captions)
              Positioned(
                top: immersive ? 0 : 52,
                left: immersive ? 0 : 88,
                right: immersive ? 0 : 24,
                child: IgnorePointer(
                  ignoring: !showChrome,
                  child: AnimatedOpacity(
                    opacity: showChrome ? 1.0 : 0.0,
                    duration: const Duration(milliseconds: 180),
                    child: Container(
                      height: immersive ? 52 : 44,
                      decoration: immersive
                          ? BoxDecoration(
                              gradient: LinearGradient(
                                begin: Alignment.topCenter,
                                end: Alignment.bottomCenter,
                                colors: [Colors.black.withValues(alpha: 0.85), Colors.transparent],
                              ),
                            )
                          : null,
                      child: Stack(
                        fit: StackFit.expand,
                        children: [
                          if (immersive) WindowDragSurface(ctrl: ctrl),
                          Padding(
                            padding: EdgeInsets.only(
                              left: immersive && Platform.isMacOS ? 76 : (immersive ? 16 : 0),
                              right: immersive ? 12 : 0,
                            ),
                            child: Row(
                              children: [
                                YMControlSurface(
                                  radius: 999,
                                  height: 34,
                                  onMedia: immersive,
                                  padding: const EdgeInsets.symmetric(horizontal: 12),
                                  tooltip: '退出漫画返回上一页 (Esc)',
                                  onTap: () {
                                    _stopAutoPlay();
                                    ctrl.closeComic();
                                  },
                                  child: Row(
                                    mainAxisSize: MainAxisSize.min,
                                    children: [
                                      Icon(Icons.chevron_left_rounded,
                                          size: 18, color: immersive ? Colors.white : c.text),
                                      const SizedBox(width: 2),
                                      Text('返回',
                                          style: TextStyle(
                                            color: immersive ? Colors.white : c.text,
                                            fontSize: 12.5,
                                            fontWeight: FontWeight.w700,
                                          )),
                                    ],
                                  ),
                                ),
                                const SizedBox(width: 12),
                                Expanded(
                                  child: Row(
                                    children: [
                                      Flexible(
                                        child: Text(
                                          '${detail.title}  ·  ${chapter?.name ?? "第 ${ctrl.activeComicChapterIndex + 1} 话"}',
                                          maxLines: 1,
                                          overflow: TextOverflow.ellipsis,
                                          style: TextStyle(
                                            color: immersive ? Colors.white : c.text,
                                            fontSize: 14,
                                            fontWeight: FontWeight.w800,
                                          ),
                                        ),
                                      ),
                                      if (totalSlides > 0) ...[
                                        const SizedBox(width: 10),
                                        Container(
                                          padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 3),
                                          decoration: BoxDecoration(
                                            color: c.accentSoft,
                                            borderRadius: BorderRadius.circular(999),
                                          ),
                                          child: Text(
                                            '${safeSlide + 1} / $totalSlides',
                                            style: IdjFonts.monoStyle(
                                              color: c.accent,
                                              fontSize: 11.5,
                                              fontWeight: FontWeight.w800,
                                            ),
                                          ),
                                        ),
                                      ],
                                    ],
                                  ),
                                ),
                                YMControlSurface(
                                  radius: 999,
                                  height: 32,
                                  onMedia: immersive,
                                  focused: _showChapterDrawer,
                                  padding: const EdgeInsets.symmetric(horizontal: 11),
                                  onTap: () => setState(() => _showChapterDrawer = !_showChapterDrawer),
                                  child: Row(
                                    mainAxisSize: MainAxisSize.min,
                                    children: [
                                      Icon(Icons.menu_book_rounded,
                                          size: 14.5,
                                          color: _showChapterDrawer
                                              ? c.accent
                                              : (immersive ? Colors.white : c.text)),
                                      const SizedBox(width: 5),
                                      Text(
                                        '目录 (${detail.chapters.length})',
                                        style: TextStyle(
                                          color: _showChapterDrawer
                                              ? c.accent
                                              : (immersive ? Colors.white : c.text),
                                          fontSize: 12,
                                          fontWeight: FontWeight.w600,
                                        ),
                                      ),
                                    ],
                                  ),
                                ),
                                const SizedBox(width: 8),
                                YMControlSurface(
                                  radius: 999,
                                  height: 32,
                                  onMedia: immersive,
                                  focused: immersive,
                                  padding: const EdgeInsets.symmetric(horizontal: 11),
                                  tooltip: immersive ? '退出全屏沉浸 (F / Esc)' : '全屏沉浸阅读 (F)',
                                  onTap: () {
                                    ctrl.setComicImmersive(!immersive);
                                    _flashHud();
                                  },
                                  child: Row(
                                    mainAxisSize: MainAxisSize.min,
                                    children: [
                                      Icon(
                                        immersive ? Icons.fullscreen_exit_rounded : Icons.fullscreen_rounded,
                                        size: 16,
                                        color: immersive ? c.accent : c.text,
                                      ),
                                      const SizedBox(width: 4),
                                      Text(
                                        immersive ? '退出全屏' : '全屏',
                                        style: TextStyle(
                                          color: immersive ? c.accent : c.text,
                                          fontSize: 12,
                                          fontWeight: FontWeight.w700,
                                        ),
                                      ),
                                    ],
                                  ),
                                ),
                                if (immersive && !Platform.isMacOS) ...[
                                  const SizedBox(width: 10),
                                  WindowCaptionButtons(ctrl: ctrl, onMedia: true),
                                ],
                              ],
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                ),
              ),

              // Bottom Floating Reader Dock (Prev/Next Page & Chapter, Auto-Play, Reading Mode, Keyboard Hint)
              Positioned(
                bottom: 16,
                left: 0,
                right: 0,
                child: IgnorePointer(
                  ignoring: !showChrome,
                  child: AnimatedOpacity(
                    opacity: showChrome ? 1.0 : 0.0,
                    duration: const Duration(milliseconds: 180),
                    child: Center(
                      child: YMDockSurface(
                        radius: 999,
                        padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 7),
                        child: Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            YMControlSurface(
                              radius: 999,
                              height: 30,
                              padding: const EdgeInsets.symmetric(horizontal: 10),
                              tooltip: '上一话 ([)',
                              onTap: () => ctrl.loadComicChapter(ctrl.activeComicChapterIndex - 1),
                              child: Center(widthFactor: 1.0, child: Text('上一话', style: TextStyle(color: c.text, fontSize: 12))),
                            ),
                            const SizedBox(width: 6),
                            YMControlSurface(
                              circle: true,
                              width: 30,
                              height: 30,
                              tooltip: (_mode == _ComicMode.dual && ctrl.comicRtl)
                                  ? '上一页 (→ / ↑ / PgUp)'
                                  : '上一页 (← / ↑ / PgUp)',
                              onTap: () => _stepPage(-1),
                              child: Icon(Icons.chevron_left_rounded, size: 18, color: c.text),
                            ),
                            const SizedBox(width: 6),
                            YMControlSurface(
                              radius: 999,
                              height: 30,
                              focused: _autoPlaying,
                              padding: const EdgeInsets.symmetric(horizontal: 11),
                              tooltip: '自动翻页 / 自动滚屏 (Space)',
                              onTap: _toggleAutoPlay,
                              child: Row(
                                mainAxisSize: MainAxisSize.min,
                                children: [
                                  Icon(
                                    _autoPlaying ? Icons.pause_rounded : Icons.play_arrow_rounded,
                                    size: 15,
                                    color: _autoPlaying ? c.accent : c.text,
                                  ),
                                  const SizedBox(width: 4),
                                  Text(
                                    _autoPlaying ? '暂停自动' : '自动播放',
                                    style: TextStyle(
                                      color: _autoPlaying ? c.accent : c.text,
                                      fontSize: 12,
                                      fontWeight: FontWeight.w700,
                                    ),
                                  ),
                                ],
                              ),
                            ),
                            const SizedBox(width: 4),
                            YMControlSurface(
                              radius: 999,
                              height: 30,
                              padding: const EdgeInsets.symmetric(horizontal: 9),
                              tooltip: '点击切换自动播放速度',
                              onTap: _cycleAutoSpeed,
                              child: Center(
                                widthFactor: 1.0,
                                child: Text(
                                  '${_autoIntervalSec}s',
                                  style: IdjFonts.monoStyle(color: c.secondary, fontSize: 11.5, fontWeight: FontWeight.w700),
                                ),
                              ),
                            ),
                            const SizedBox(width: 6),
                            YMControlSurface(
                              circle: true,
                              width: 30,
                              height: 30,
                              tooltip: (_mode == _ComicMode.dual && ctrl.comicRtl)
                                  ? '下一页 (← / ↓ / PgDn)'
                                  : '下一页 (→ / ↓ / PgDn)',
                              onTap: () => _stepPage(1),
                              child: Icon(Icons.chevron_right_rounded, size: 18, color: c.text),
                            ),
                            const SizedBox(width: 10),
                            YMSegmentedTabs(
                              labels: const ['单页', '双页', '条漫'],
                              selectedIndex: _mode.index,
                              onChanged: (i) => _setMode(_ComicMode.values[i]),
                              height: 30,
                            ),
                            if (_mode == _ComicMode.dual) ...[
                              const SizedBox(width: 6),
                              YMControlSurface(
                                radius: 999,
                                height: 30,
                                padding: const EdgeInsets.symmetric(horizontal: 9),
                                tooltip: '切换日漫右翻/左翻方向',
                                onTap: () => ctrl.setComicRtl(!ctrl.comicRtl),
                                child: Center(
                                  widthFactor: 1.0,
                                  child: Text(
                                    ctrl.comicRtl ? '日漫 RTL' : '左→右',
                                    style: TextStyle(color: c.secondary, fontSize: 11.5, fontWeight: FontWeight.w600),
                                  ),
                                ),
                              ),
                            ],
                            const SizedBox(width: 8),
                            YMControlSurface(
                              radius: 999,
                              height: 30,
                              focused: true,
                              padding: const EdgeInsets.symmetric(horizontal: 10),
                              tooltip: '下一话 (])',
                              onTap: () => ctrl.loadComicChapter(ctrl.activeComicChapterIndex + 1),
                              child: Center(
                                widthFactor: 1.0,
                                child: Text('下一话', style: TextStyle(color: c.accent, fontSize: 12, fontWeight: FontWeight.w700)),
                              ),
                            ),
                          ],
                        ),
                      ),
                    ),
                  ),
                ),
              ),

              // Slide-out Chapter Directory Drawer
              AnimatedPositioned(
                duration: const Duration(milliseconds: 220),
                curve: Curves.easeOutCubic,
                top: immersive ? 58 : 102,
                bottom: 72,
                right: _showChapterDrawer ? 20 : -320,
                width: 286,
                child: YMDockSurface(
                  radius: 18,
                  padding: const EdgeInsets.all(14),
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          Text('章节目录 (${detail.chapters.length})',
                              style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w800)),
                          const Spacer(),
                          IconButton(
                            visualDensity: VisualDensity.compact,
                            onPressed: () => setState(() => _showChapterDrawer = false),
                            icon: Icon(Icons.close_rounded, color: c.secondary, size: 17),
                          ),
                        ],
                      ),
                      const SizedBox(height: 8),
                      Expanded(
                        child: ListView.separated(
                          itemCount: detail.chapters.length,
                          separatorBuilder: (_, _) => Divider(color: c.hairline, height: 1),
                          itemBuilder: (_, i) {
                            final ch = detail.chapters[i];
                            final on = i == ctrl.activeComicChapterIndex;
                            return ListTile(
                              dense: true,
                              contentPadding: const EdgeInsets.symmetric(horizontal: 8),
                              title: Text(
                                ch.name,
                                maxLines: 1,
                                overflow: TextOverflow.ellipsis,
                                style: TextStyle(
                                  color: on ? c.accent : c.text,
                                  fontSize: 13,
                                  fontWeight: on ? FontWeight.w800 : FontWeight.w500,
                                ),
                              ),
                              trailing: on ? Icon(Icons.check_rounded, color: c.accent, size: 16) : null,
                              onTap: () {
                                setState(() => _showChapterDrawer = false);
                                ctrl.loadComicChapter(i);
                              },
                            );
                          },
                        ),
                      ),
                    ],
                  ),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildComicCanvas(IdjColors c, AppController ctrl, int totalSlides) {
    if (_mode == _ComicMode.webtoon) {
      // Lazy-loaded vertical webtoon with FIXED minimum placeholder height so ListView
      // NEVER mounts or fires requests for the whole book at once (eliminates flashing & spoilers!)
      return Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 820),
          child: ListView.builder(
            controller: _scrollCtrl,
            scrollCacheExtent: const ScrollCacheExtent.pixels(2600),
            addAutomaticKeepAlives: false,
            itemCount: ctrl.comicImages.length,
            itemBuilder: (_, i) {
              if (i > _maxWebtoonBuiltIdx) {
                _maxWebtoonBuiltIdx = i;
                WidgetsBinding.instance.addPostFrameCallback((_) {
                  if (mounted) _prefetchWindow(i);
                });
              }
              return _LazyComicPage(
                key: ValueKey('comic_wt_${ctrl.activeComicChapterIndex}_$i'),
                url: ctrl.comicImages[i].displayUrl,
                pageNumber: i + 1,
                webtoon: true,
              );
            },
          ),
        ),
      );
    }

    // Single-Page or Dual-Page spread inside PageView.builder: strictly loads visible slide + 2 ahead!
    return Listener(
      onPointerSignal: (sig) {
        if (sig is PointerScrollEvent) {
          final now = DateTime.now();
          if (now.difference(_lastWheelTurnAt).inMilliseconds < 220) return;
          if (sig.scrollDelta.dy > 36) {
            _lastWheelTurnAt = now;
            _goToSlide(_currentPage + 1);
          } else if (sig.scrollDelta.dy < -36) {
            _lastWheelTurnAt = now;
            _goToSlide(_currentPage - 1);
          }
        }
      },
      child: Stack(
        fit: StackFit.expand,
        children: [
          PageView.builder(
            controller: _pageCtrl,
            reverse: _mode == _ComicMode.dual && ctrl.comicRtl,
            itemCount: totalSlides,
            onPageChanged: (idx) {
              setState(() => _currentPage = idx);
              _prefetchWindow(idx);
            },
            itemBuilder: (_, slideIdx) {
              if (_mode == _ComicMode.single) {
                return Center(
                  child: _LazyComicPage(
                    key: ValueKey('comic_sp_${ctrl.activeComicChapterIndex}_$slideIdx'),
                    url: ctrl.comicImages[slideIdx].displayUrl,
                    pageNumber: slideIdx + 1,
                    webtoon: false,
                  ),
                );
              }
              final first = ctrl.comicImages[slideIdx * 2];
              final second = slideIdx * 2 + 1 < ctrl.comicImages.length
                  ? ctrl.comicImages[slideIdx * 2 + 1]
                  : null;
              final leftImg = ctrl.comicRtl ? second : first;
              final rightImg = ctrl.comicRtl ? first : second;
              return Row(
                mainAxisAlignment: MainAxisAlignment.center,
                children: [
                  if (leftImg != null)
                    Expanded(
                      child: Align(
                        alignment: Alignment.centerRight,
                        child: _LazyComicPage(
                          key: ValueKey('comic_dp_${ctrl.activeComicChapterIndex}_${slideIdx}_L'),
                          url: leftImg.displayUrl,
                          pageNumber: slideIdx * 2 + (ctrl.comicRtl ? 2 : 1),
                          webtoon: false,
                        ),
                      ),
                    ),
                  if (leftImg != null && rightImg != null) const SizedBox(width: 6),
                  if (rightImg != null)
                    Expanded(
                      child: Align(
                        alignment: Alignment.centerLeft,
                        child: _LazyComicPage(
                          key: ValueKey('comic_dp_${ctrl.activeComicChapterIndex}_${slideIdx}_R'),
                          url: rightImg.displayUrl,
                          pageNumber: slideIdx * 2 + (ctrl.comicRtl ? 1 : 2),
                          webtoon: false,
                        ),
                      ),
                    ),
                ],
              );
            },
          ),
          // Subtle click-to-turn zones on left/right edges
          Positioned(
            left: 0,
            top: 64,
            bottom: 64,
            width: 84,
            child: MouseRegion(
              cursor: SystemMouseCursors.click,
              child: GestureDetector(
                behavior: HitTestBehavior.translucent,
                onTap: () => _goToSlide(_currentPage + (_mode == _ComicMode.dual && ctrl.comicRtl ? 1 : -1)),
              ),
            ),
          ),
          Positioned(
            right: 0,
            top: 64,
            bottom: 64,
            width: 84,
            child: MouseRegion(
              cursor: SystemMouseCursors.click,
              child: GestureDetector(
                behavior: HitTestBehavior.translucent,
                onTap: () => _goToSlide(_currentPage + (_mode == _ComicMode.dual && ctrl.comicRtl ? -1 : 1)),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

/// Fixed-placeholder lazy comic page image: prevents height=0 collapse in ListView so
/// Flutter never floods all 60 pages concurrently or flashes out-of-order pages!
class _LazyComicPage extends StatelessWidget {
  final String url;
  final int pageNumber;
  final bool webtoon;

  const _LazyComicPage({
    super.key,
    required this.url,
    required this.pageNumber,
    required this.webtoon,
  });

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final img = Image.network(
      url,
      fit: webtoon ? BoxFit.fitWidth : BoxFit.contain,
      gaplessPlayback: true,
      filterQuality: FilterQuality.medium,
      frameBuilder: (_, child, frame, wasSync) {
        if (wasSync || frame != null) {
          return child;
        }
        return _buildPlaceholder(c);
      },
      loadingBuilder: (_, child, progress) {
        if (progress == null) return child;
        return _buildPlaceholder(c, progress: progress);
      },
      errorBuilder: (_, _, _) => Container(
        height: webtoon ? 420 : double.infinity,
        color: c.surface,
        alignment: Alignment.center,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            Icon(Icons.broken_image_outlined, color: c.tertiary, size: 28),
            const SizedBox(height: 6),
            Text('第 $pageNumber 页加载失败', style: TextStyle(color: c.tertiary, fontSize: 12.5)),
          ],
        ),
      ),
    );
    if (webtoon) {
      return Padding(
        padding: const EdgeInsets.only(bottom: 4),
        child: img,
      );
    }
    return img;
  }

  Widget _buildPlaceholder(IdjColors c, {ImageChunkEvent? progress}) {
    final pct = (progress != null && (progress.expectedTotalBytes ?? 0) > 0)
        ? ((progress.cumulativeBytesLoaded / progress.expectedTotalBytes!) * 100).round()
        : null;
    return Container(
      height: webtoon ? 920 : 620,
      width: webtoon ? double.infinity : 460,
      color: c.surface.withValues(alpha: 0.65),
      alignment: Alignment.center,
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          YMSkeletonBox(width: 140, height: 12, radius: 999),
          const SizedBox(height: 12),
          Text(
            pct != null ? '第 $pageNumber 页 · $pct%' : '正在加载第 $pageNumber 页…',
            style: IdjFonts.monoStyle(color: c.tertiary, fontSize: 12),
          ),
        ],
      ),
    );
  }
}
