import 'dart:async';
import 'dart:io';

import 'package:desktop_drop/desktop_drop.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter/services.dart';

import '../core/app_controller.dart';
import '../core/models.dart';
import '../core/search_grouper.dart';
import '../theme/doodle_kit.dart';
import '../theme/idj_theme.dart';
import '../theme/motion_kit.dart';
import '../theme/skeleton_kit.dart';
import '../widgets/desktop_chrome.dart';
import '../widgets/source_manage_modal.dart';
import 'detail_actor_screens.dart';
import 'discover_screen.dart';
import 'home_screen.dart';
import 'music_now_playing_overlay.dart';
import 'music_screen.dart';
import 'novel_screen.dart';
import 'onboarding_overlay.dart';
import 'player_screen.dart';
import 'plugins_screen.dart';
import 'telegram_screen.dart';
import 'comic_screen.dart';
import 'tvbox_comic_screens.dart';

part 'shell/desktop_shell_chrome.dart';
part 'shell/desktop_shell_command_palette.dart';

/// Direction 1 · Obsidian Doodle Desktop Shell (Frameless titlebar, floating crayon rail, drag-drop, ⌘K, mini music dock).
class DesktopShell extends StatefulWidget {
  final AppController ctrl;
  const DesktopShell({super.key, required this.ctrl});

  @override
  State<DesktopShell> createState() => _DesktopShellState();
}

class _DesktopShellState extends State<DesktopShell> {
  bool _draggingFile = false;
  final _cmdSearchCtrl = TextEditingController();
  final _cmdSearchFocus = FocusNode(debugLabel: 'DesktopCommandSearch');
  final _cmdPickerFilterCtrl = TextEditingController();
  bool _cmdPickerOpen = false;
  bool _groupSameTitle = true;
  final Set<String> _expandedSearchGroups = {};
  bool _cmdOpenedByKeyboard = true;
  Timer? _suggestTimer;
  String _lastSyncedSearchQuery = '';
  final Set<NavTab> _visitedTabs = {NavTab.home};
  NavTab _lastActiveTab = NavTab.home;
  int _tabDirection = 1;
  bool _miniBarManualCollapsed = false;
  Offset? _miniBarOffset;

  void _rebuild(VoidCallback fn) => setState(fn);

  @override
  void dispose() {
    _suggestTimer?.cancel();
    _cmdSearchCtrl.dispose();
    _cmdSearchFocus.dispose();
    _cmdPickerFilterCtrl.dispose();
    super.dispose();
  }

  Rect _miniMusicDockRect(Size bounds, AppController ctrl) {
    final autoCompact = ctrl.activeTab == NavTab.comic;
    final collapsed = _miniBarManualCollapsed || autoCompact;
    final dockW = collapsed ? 54.0 : 388.0;
    final dockH = collapsed ? 54.0 : 58.0;
    final maxX = (bounds.width - dockW - 14).clamp(14.0, bounds.width);
    final maxY = (bounds.height - dockH - 14).clamp(56.0, bounds.height);
    final raw = _miniBarOffset ?? Offset(maxX - 8, maxY - 4);
    final left = raw.dx.clamp(14.0, maxX);
    final top = raw.dy.clamp(56.0, maxY);
    return Rect.fromLTWH(left, top, dockW, dockH);
  }

  Widget? _buildDetailOriginPreview(IdjColors c, AppController ctrl) {
    final cover = ctrl.inspectingDetail?.cover ?? IdjMotionOrigin.detailCoverUrl ?? '';
    if (cover.isEmpty) return null;
    return DecoratedBox(
      decoration: BoxDecoration(color: c.surface),
      child: Image.network(
        cover,
        fit: BoxFit.cover,
        gaplessPlayback: true,
        errorBuilder: (_, _, _) => ColoredBox(color: c.surface),
      ),
    );
  }

  Widget? _buildActorOriginPreview(IdjColors c, AppController ctrl) {
    final avatar = ctrl.inspectingActor?.actor.avatar ?? IdjMotionOrigin.actorAvatarUrl ?? '';
    if (avatar.isEmpty) return null;
    return DecoratedBox(
      decoration: BoxDecoration(color: c.surface),
      child: Image.network(
        avatar,
        fit: BoxFit.cover,
        gaplessPlayback: true,
        errorBuilder: (_, _, _) => ColoredBox(color: c.surface),
      ),
    );
  }

  Widget? _buildMiniDockOriginPreview(IdjColors c, AppController ctrl) {
    final track = ctrl.currentTrack;
    if (track == null) return null;
    return Container(
      color: c.dockBg,
      padding: const EdgeInsets.symmetric(horizontal: 20),
      alignment: Alignment.center,
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          ClipRRect(
            borderRadius: BorderRadius.circular(14),
            child: track.cover.isNotEmpty
                ? Image.network(
                    track.cover,
                    width: 64,
                    height: 64,
                    fit: BoxFit.cover,
                    gaplessPlayback: true,
                    errorBuilder: (_, _, _) => Container(
                      width: 64,
                      height: 64,
                      color: c.surface,
                      child: Icon(Icons.music_note_rounded, color: c.accent, size: 28),
                    ),
                  )
                : Container(
                    width: 64,
                    height: 64,
                    color: c.surface,
                    child: Icon(Icons.music_note_rounded, color: c.accent, size: 28),
                  ),
          ),
          const SizedBox(width: 16),
          Flexible(
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  track.title,
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(color: c.text, fontSize: 18, fontWeight: FontWeight.w800),
                ),
                if (track.artist.isNotEmpty) ...[
                  const SizedBox(height: 4),
                  Text(
                    track.artist,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(color: c.secondary, fontSize: 13),
                  ),
                ],
              ],
            ),
          ),
          const SizedBox(width: 18),
          Container(
            width: 44,
            height: 44,
            decoration: BoxDecoration(color: c.accent, shape: BoxShape.circle),
            child: Icon(
              ctrl.musicPlaying ? Icons.pause_rounded : Icons.play_arrow_rounded,
              color: c.onAccent,
              size: 24,
            ),
          ),
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final ctrl = widget.ctrl;
    return ListenableBuilder(
      listenable: ctrl,
      builder: (context, _) {
        final isDark = switch (ctrl.settings.themeMode) {
          'system' => MediaQuery.platformBrightnessOf(context) == Brightness.dark,
          'light' => false,
          'dark' => true,
          _ => ctrl.settings.darkMode,
        };
        final palette = isDark ? IdjColors.darkPalette : IdjColors.lightPalette;

        return IdjThemeScope(
          colors: palette,
          child: Builder(
            builder: (context) {
              final c = context.idj;
              final inPlayer = ctrl.activeTab == NavTab.player || ctrl.miniDramaWindowMode;
              final inImmersive =
                  inPlayer ||
                  (ctrl.activeTab == NavTab.comic && ctrl.comicImmersive) ||
                  (ctrl.activeTab == NavTab.tvbox && ctrl.tvImmersive);
              final viewingMusicNowPlayingTab = ctrl.activeTab == NavTab.music && ctrl.musicSubTab == 3;
              final showMiniMusic =
                  ctrl.currentTrack != null &&
                  !inPlayer &&
                  !ctrl.musicNowPlayingOpen &&
                  !viewingMusicNowPlayingTab;

              if (ctrl.activeTab != NavTab.player) {
                _visitedTabs.add(ctrl.activeTab);
                if (ctrl.activeTab != _lastActiveTab) {
                  final orderedTabs = ctrl.orderedVisibleNavTabs();
                  final oldIdx = orderedTabs.indexOf(_lastActiveTab);
                  final newIdx = orderedTabs.indexOf(ctrl.activeTab);
                  if (oldIdx >= 0 && newIdx >= 0 && oldIdx != newIdx) {
                    _tabDirection = newIdx > oldIdx ? 1 : -1;
                  }
                  _lastActiveTab = ctrl.activeTab;
                }
              }

          return CallbackShortcuts(
            bindings: {
              const SingleActivator(LogicalKeyboardKey.keyK, meta: true): () {
                _cmdOpenedByKeyboard = true;
                if (!ctrl.commandPaletteOpen) ctrl.ensureHotSearchLoaded();
                ctrl.setCommandPalette(!ctrl.commandPaletteOpen);
              },
              const SingleActivator(LogicalKeyboardKey.keyK, control: true): () {
                _cmdOpenedByKeyboard = true;
                if (!ctrl.commandPaletteOpen) ctrl.ensureHotSearchLoaded();
                ctrl.setCommandPalette(!ctrl.commandPaletteOpen);
              },
              const SingleActivator(LogicalKeyboardKey.keyH, meta: true, shift: true): () => ctrl.toggleBossHide(),
              const SingleActivator(LogicalKeyboardKey.f11): () {
                if (ctrl.activeTab == NavTab.player && !ctrl.miniDramaWindowMode) {
                  ctrl.togglePlayerFullScreen();
                } else if (ctrl.activeTab == NavTab.tvbox) {
                  ctrl.setTvImmersive(!ctrl.tvImmersive);
                }
              },
              const SingleActivator(LogicalKeyboardKey.escape): () {
                if (ctrl.pendingDomainAuth != null) {
                  ctrl.resolvePendingDomainAuth(null);
                } else if (ctrl.hasOpenTelegramOverlay) {
                  ctrl.closeTopTelegramOverlay();
                } else if (ctrl.sourceManageOpen) {
                  ctrl.setSourceManageOpen(false);
                } else if (ctrl.commandPaletteOpen) {
                  ctrl.setCommandPalette(false);
                } else if (ctrl.musicNowPlayingOpen || ctrl.inspectingActor != null || ctrl.inspectingDetail != null) {
                  ctrl.closeOverlays();
                } else if (ctrl.windowFullScreen) {
                  ctrl.togglePlayerFullScreen(false);
                } else if (ctrl.activeTab == NavTab.comic && ctrl.comicImmersive) {
                  ctrl.setComicImmersive(false);
                } else if (ctrl.activeTab == NavTab.tvbox && ctrl.tvImmersive) {
                  ctrl.setTvImmersive(false);
                }
              },
            },
            child: Focus(
              autofocus: true,
              child: DropTarget(
                onDragEntered: (_) => setState(() => _draggingFile = true),
                onDragExited: (_) => setState(() => _draggingFile = false),
                onDragDone: (details) async {
                  setState(() => _draggingFile = false);
                  for (final f in details.files) {
                    await ctrl.handleDroppedFile(f.path);
                  }
                },
                child: Scaffold(
                  backgroundColor: c.bg,
                  body: LayoutBuilder(
                    builder: (shellCtx, shellBox) {
                      final detailOrigin = IdjMotionOrigin.toLocalRect(shellCtx, IdjMotionOrigin.freshDetailRect);
                      final actorOrigin = IdjMotionOrigin.toLocalRect(shellCtx, IdjMotionOrigin.freshActorRect);
                      final miniDockCollapsed = _miniBarManualCollapsed || ctrl.activeTab == NavTab.comic;
                      final miniDockOrigin = ctrl.currentTrack != null
                          ? _miniMusicDockRect(shellBox.biggest, ctrl)
                          : null;

                      return Stack(
                        children: [
                          // Active Screen Canvas (keep-alive tabs + directional continuity transitions)
                          Positioned.fill(child: _buildActiveScreen(c, ctrl)),

                          // Mode b: 42:58 Cinema Detail Overlay (card-rect origin morph, opaque, interruptible)
                          Positioned.fill(
                            child: IdjRectMorphOverlay(
                              visible: ctrl.inspectingDetail != null,
                              originRect: detailOrigin,
                              originRadius: IdjMotionOrigin.detailRadius,
                              surfaceColor: c.bg,
                              duration: IdjMotion.expand,
                              originPreview: _buildDetailOriginPreview(c, ctrl),
                              child: ctrl.inspectingDetail != null
                                  ? DramaDetailScreen(
                                      key: ValueKey('detail_${ctrl.inspectingDetail!.sid}'),
                                      ctrl: ctrl,
                                      initialDetail: ctrl.inspectingDetail,
                                    )
                                  : null,
                            ),
                          ),

                          // Mode b: Actor Profile & Filmography Overlay (card/avatar-rect origin morph, opaque, interruptible)
                          Positioned.fill(
                            child: IdjRectMorphOverlay(
                              visible: ctrl.inspectingActor != null,
                              originRect: actorOrigin,
                              originRadius: IdjMotionOrigin.actorRadius,
                              surfaceColor: c.bg,
                              duration: IdjMotion.expand,
                              originPreview: _buildActorOriginPreview(c, ctrl),
                              child: ctrl.inspectingActor != null
                                  ? ActorProfileScreen(
                                      key: ValueKey('actor_${ctrl.inspectingActor!.actor.id}'),
                                      ctrl: ctrl,
                                      initialProfile: ctrl.inspectingActor,
                                    )
                                  : null,
                            ),
                          ),

                          // Integrated Transparent Desktop Titlebar (hidden in Player / Comic Fullscreen / TV Immersive)
                          if (!ctrl.miniDramaWindowMode && !inImmersive)
                            Positioned(
                              top: 0,
                              left: 0,
                              right: 0,
                              height: 50,
                              child: _buildTopTitlebar(c, ctrl, inPlayer),
                            ),

                          // Left Floating Obsidian Doodle Navigation Rail (auto-hidden in Player & Immersive modes)
                          if (!inImmersive)
                            Positioned(left: 14, top: 0, bottom: 0, child: Center(child: _buildFloatingRail(c, ctrl))),

                          // Freely Draggable & Collapsible Yimeng Mini Music Dock (auto-tucks in Comic Reader!)
                          if (showMiniMusic) _buildDraggableMiniMusicDock(c, ctrl, shellBox.biggest),

                          // Mode c: Global Full-Bleed Music Now Playing Overlay (morphs from mini dock rect, opaque, interruptible)
                          Positioned.fill(
                            child: IdjRectMorphOverlay(
                              visible: ctrl.musicNowPlayingOpen,
                              originRect: miniDockOrigin,
                              originRadius: miniDockCollapsed ? 27.0 : 29.0,
                              surfaceColor: c.bg,
                              duration: IdjMotion.miniDockExpand,
                              originPreview: _buildMiniDockOriginPreview(c, ctrl),
                              child: ctrl.musicNowPlayingOpen
                                  ? MusicNowPlayingOverlay(key: const ValueKey('music_overlay'), ctrl: ctrl)
                                  : null,
                            ),
                          ),

                          // Drag-Drop Overlay Halo
                          if (_draggingFile)
                            Positioned.fill(
                              child: Container(
                                color: c.bg.withValues(alpha: 0.84),
                                padding: const EdgeInsets.all(36),
                                child: CustomPaint(
                                  painter: SketchRimPainter(
                                    color: c.accent,
                                    radius: 24,
                                    strokeWidth: 2,
                                    dash: 10,
                                    gap: 7,
                                  ),
                                  child: Center(
                                    child: Column(
                                      mainAxisSize: MainAxisSize.min,
                                      children: [
                                        Icon(Icons.file_download_outlined, color: c.accent, size: 42),
                                        const SizedBox(height: 12),
                                        Text(
                                          '松手导入 .idjplugin / MusicFree / M3U / .idjbackup 或播放本地视频',
                                          style: TextStyle(color: c.text, fontSize: 16, fontWeight: FontWeight.w700),
                                        ),
                                      ],
                                    ),
                                  ),
                                ),
                              ),
                            ),

                          // Mode d: ⌘K Global Command Palette Modal (top-anchored continuity + focus transfer/return)
                          Positioned.fill(
                            child: IdjTopAnchoredOverlay(
                              visible: ctrl.commandPaletteOpen,
                              keyboardTriggered: _cmdOpenedByKeyboard,
                              initialFocusNode: _cmdSearchFocus,
                              onDismiss: () {
                                _cmdPickerOpen = false;
                                ctrl.setCommandPalette(false);
                              },
                              child: ctrl.commandPaletteOpen ? _buildCommandPalette(c, ctrl) : null,
                            ),
                          ),

                          // Mode f: Top-right corner-anchored Source Management Modal
                          Positioned.fill(
                            child: IdjCornerRevealOverlay(
                              visible: ctrl.sourceManageOpen,
                              originAlignment: Alignment.topRight,
                              duration: IdjMotion.drawer,
                              child: ctrl.sourceManageOpen
                                  ? SourceManageModal(
                                      key: const ValueKey('source_manage'),
                                      ctrl: ctrl,
                                      onClose: () => ctrl.setSourceManageOpen(false),
                                    )
                                  : null,
                            ),
                          ),

                          // First-Launch Interactive Onboarding Guide
                          Positioned.fill(
                            child: IgnorePointer(
                              ignoring: !ctrl.showOnboarding,
                              child: AnimatedSwitcher(
                                duration: const Duration(milliseconds: 220),
                                switchInCurve: Curves.easeOutCubic,
                                transitionBuilder: _modalFadeScaleTransition,
                                child: ctrl.showOnboarding
                                    ? OnboardingOverlay(key: const ValueKey('onboarding'), ctrl: ctrl)
                                    : const SizedBox.shrink(),
                              ),
                            ),
                          ),

                          // Global Interactive Importing Progress Banner (prevents silent freeze on slow networks)
                          if (ctrl.importingSource)
                            Positioned(
                              top: 56,
                              left: 0,
                              right: 0,
                              child: Center(
                                child: ConstrainedBox(
                                  constraints: const BoxConstraints(maxWidth: 520),
                                  child: YMDockSurface(
                                    radius: 16,
                                    padding: const EdgeInsets.fromLTRB(16, 10, 16, 10),
                                    child: Column(
                                      mainAxisSize: MainAxisSize.min,
                                      children: [
                                        Row(
                                          mainAxisSize: MainAxisSize.min,
                                          children: [
                                            Icon(Icons.cloud_download_outlined, size: 16, color: c.accent),
                                            const SizedBox(width: 8),
                                            Flexible(
                                              child: Text(
                                                ctrl.importingElapsedSec >= 8
                                                    ? '${ctrl.importingStatusText}（${ctrl.importingElapsedSec}s · 网络较慢，请稍候…）'
                                                    : '${ctrl.importingStatusText}（${ctrl.importingElapsedSec}s）',
                                                maxLines: 1,
                                                overflow: TextOverflow.ellipsis,
                                                style: TextStyle(
                                                  color: c.text,
                                                  fontSize: 12.8,
                                                  fontWeight: FontWeight.w700,
                                                ),
                                              ),
                                            ),
                                          ],
                                        ),
                                        const SizedBox(height: 7),
                                        ClipRRect(
                                          borderRadius: BorderRadius.circular(999),
                                          child: LinearProgressIndicator(
                                            minHeight: 3,
                                            backgroundColor: c.hairline,
                                            valueColor: AlwaysStoppedAnimation<Color>(c.accent),
                                          ),
                                        ),
                                      ],
                                    ),
                                  ),
                                ),
                              ),
                            ),

                          // Quiet Obsidian Toast (width-clamped so long errors never overflow)
                          if (ctrl.toastMessage != null)
                            Positioned(
                              top: ctrl.importingSource ? 114 : 60,
                              left: 0,
                              right: 0,
                              child: Center(
                                child: ConstrainedBox(
                                  constraints: const BoxConstraints(maxWidth: 440),
                                  child: YMDockSurface(
                                    radius: 999,
                                    padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 9),
                                    child: Text(
                                      ctrl.toastMessage!,
                                      maxLines: 2,
                                      overflow: TextOverflow.ellipsis,
                                      style: TextStyle(color: c.text, fontSize: 13, fontWeight: FontWeight.w600),
                                    ),
                                  ),
                                ),
                              ),
                            ),

                          // Runtime Plugin Domain Permission Prompt (#79)
                          if (ctrl.pendingDomainAuth != null)
                            Positioned.fill(
                              child: _DomainAuthModal(
                                req: ctrl.pendingDomainAuth!,
                                onSelectRule: ctrl.resolvePendingDomainAuth,
                              ),
                            ),

                          // App Update Prompt (Windows installer auto-update)
                          if (ctrl.availableUpdate != null && ctrl.pendingDomainAuth == null)
                            Positioned.fill(
                              child: _UpdateAvailableModal(
                                release: ctrl.availableUpdate!,
                                currentVersion: ctrl.appVersion,
                                installing: ctrl.installingReleaseTag == ctrl.availableUpdate!.tag,
                                onDownload: () {
                                  final rel = ctrl.availableUpdate!;
                                  if (Platform.isWindows && rel.isInstaller) {
                                    unawaited(ctrl.installOrDownloadRelease(rel));
                                  } else {
                                    ctrl.dismissAvailableUpdate();
                                    unawaited(ctrl.openExternalUrl(rel.downloadUrl));
                                  }
                                },
                                onOpenReleaseList: () {
                                  ctrl.dismissAvailableUpdate();
                                  unawaited(ctrl.openReleaseListModal());
                                },
                                onOpenReleasePage: () {
                                  final url = ctrl.availableUpdate!.htmlUrl;
                                  ctrl.dismissAvailableUpdate();
                                  unawaited(ctrl.openExternalUrl(url));
                                },
                                onLater: ctrl.dismissAvailableUpdate,
                                onIgnore: () => unawaited(ctrl.ignoreAvailableUpdate()),
                              ),
                            ),

                          // Platform Release History / Rollback Modal
                          if (ctrl.showReleaseListModal && ctrl.pendingDomainAuth == null)
                            Positioned.fill(
                              child: _ReleaseListModal(
                                currentVersion: ctrl.appVersion,
                                loading: ctrl.loadingReleaseList,
                                error: ctrl.releaseListError,
                                releases: ctrl.releaseList,
                                installingTag: ctrl.installingReleaseTag,
                                onRefresh: () => unawaited(ctrl.loadReleaseList()),
                                onInstallOrDownload: (rel) => unawaited(ctrl.installOrDownloadRelease(rel)),
                                onOpenReleasePage: (rel) => unawaited(ctrl.openExternalUrl(rel.htmlUrl)),
                                onClose: ctrl.closeReleaseListModal,
                              ),
                            ),

                          // Global Built-In Fullscreen Telegram Photo Viewer
                          if (ctrl.tgImageViewerTarget != null)
                            Positioned.fill(
                              child: TgImageViewerOverlay(
                                ctrl: ctrl,
                                urls: ctrl.tgImageViewerTarget!.urls,
                                initialIndex: ctrl.tgImageViewerTarget!.initialIndex,
                                title: ctrl.tgImageViewerTarget!.title,
                              ),
                            ),
                        ],
                      );
                    },
                  ),
                ),
              ),
            ),
          );
        },
      ),
    );
      },
    );
  }

  static Widget _modalFadeScaleTransition(Widget child, Animation<double> anim) {
    final scaleAnim = Tween<double>(
      begin: 0.965,
      end: 1.0,
    ).animate(CurvedAnimation(parent: anim, curve: IdjMotion.continuityCurve));
    return FadeTransition(
      opacity: anim,
      child: ScaleTransition(scale: scaleAnim, child: child),
    );
  }

  static const _cachedTabs = <NavTab>[
    NavTab.home,
    NavTab.discover,
    NavTab.tvbox,
    NavTab.comic,
    NavTab.novel,
    NavTab.music,
    NavTab.telegram,
    NavTab.plugins,
  ];

  Widget _buildTabWidget(NavTab tab, AppController ctrl) => switch (tab) {
    NavTab.home => HomeScreen(ctrl: ctrl),
    NavTab.discover => DiscoverScreen(ctrl: ctrl),
    NavTab.tvbox => TvBoxScreen(ctrl: ctrl),
    NavTab.comic => ComicScreen(ctrl: ctrl),
    NavTab.novel => NovelScreen(ctrl: ctrl),
    NavTab.music => MusicScreen(ctrl: ctrl),
    NavTab.telegram => TelegramScreen(ctrl: ctrl),
    NavTab.plugins => PluginsScreen(ctrl: ctrl),
    NavTab.player => const SizedBox.shrink(),
  };

  Widget _buildActiveScreen(IdjColors c, AppController ctrl) {
    if (!ctrl.initialized) {
      return const YMBootHomeSkeleton();
    }
    final inPlayer = ctrl.activeTab == NavTab.player || ctrl.miniDramaWindowMode;
    return Stack(
      fit: StackFit.expand,
      children: [
        // Keep-alive tab layers: inactive tabs go strictly Offstage + TickerMode(false)
        // so ZERO bleed-through or frozen opacity can EVER occur, while scroll/image state stays warm!
        for (final tab in _cachedTabs)
          if (_visitedTabs.contains(tab))
            Positioned.fill(
              key: ValueKey('keepalive_${tab.name}'),
              child: _KeepAliveTabLayer(
                active: !inPlayer && ctrl.activeTab == tab,
                direction: _tabDirection,
                bgColor: c.bg,
                child: _buildTabWidget(tab, ctrl),
              ),
            ),

        // Full-bleed Video Player layer with smooth fade-in transition
        Positioned.fill(
          child: IgnorePointer(
            ignoring: !inPlayer,
            child: AnimatedSwitcher(
              duration: const Duration(milliseconds: 220),
              switchInCurve: Curves.easeOutCubic,
              switchOutCurve: Curves.easeInCubic,
              child: inPlayer
                  ? PlayerScreen(key: const ValueKey('player_screen'), ctrl: ctrl)
                  : const SizedBox.shrink(),
            ),
          ),
        ),
      ],
    );
  }
}

class _KeepAliveTabLayer extends StatefulWidget {
  final bool active;
  final int direction;
  final Color bgColor;
  final Widget child;

  const _KeepAliveTabLayer({required this.active, required this.direction, required this.bgColor, required this.child});

  @override
  State<_KeepAliveTabLayer> createState() => _KeepAliveTabLayerState();
}

class _KeepAliveTabLayerState extends State<_KeepAliveTabLayer> with SingleTickerProviderStateMixin {
  late final AnimationController _ac;
  late final Animation<double> _fade;

  @override
  void initState() {
    super.initState();
    _ac = AnimationController(vsync: this, duration: IdjMotion.capsule, value: widget.active ? 1.0 : 0.0);
    _fade = CurvedAnimation(parent: _ac, curve: IdjMotion.continuityCurve);
  }

  @override
  void didUpdateWidget(covariant _KeepAliveTabLayer old) {
    super.didUpdateWidget(old);
    if (widget.active && !old.active) {
      final reduced = IdjMotion.isReducedMotion(context);
      _ac.duration = reduced ? IdjMotion.reducedFade : IdjMotion.capsule;
      _ac.forward(from: 0.0);
    } else if (!widget.active && old.active) {
      _ac.value = 0.0;
    }
  }

  @override
  void dispose() {
    _ac.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final reduced = IdjMotion.isReducedMotion(context);
    final dir = widget.direction >= 0 ? 1.0 : -1.0;
    return Offstage(
      offstage: !widget.active,
      child: TickerMode(
        enabled: widget.active,
        child: ColoredBox(
          color: widget.bgColor,
          child: AnimatedBuilder(
            animation: _fade,
            builder: (_, child) {
              if (reduced) {
                return Opacity(opacity: _fade.value.clamp(0.0, 1.0), child: child);
              }
              final offsetY = (1.0 - _fade.value) * 14.0 * dir;
              return Opacity(
                opacity: _fade.value.clamp(0.0, 1.0),
                child: Transform.translate(offset: Offset(0, offsetY), transformHitTests: false, child: child),
              );
            },
            child: widget.child,
          ),
        ),
      ),
    );
  }
}

class _DomainAuthModal extends StatelessWidget {
  final PendingDomainAuthRequest req;
  final void Function(String? chosenRule) onSelectRule;

  const _DomainAuthModal({required this.req, required this.onSelectRule});

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    return ColoredBox(
      color: Colors.black.withValues(alpha: 0.56),
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 440),
          child: YMDockSurface(
            radius: 22,
            padding: const EdgeInsets.fromLTRB(24, 22, 24, 20),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              children: [
                Container(
                  width: 46,
                  height: 46,
                  decoration: BoxDecoration(color: c.accent.withValues(alpha: 0.16), shape: BoxShape.circle),
                  child: Icon(Icons.language_rounded, color: c.accent, size: 24),
                ),
                const SizedBox(height: 14),
                Text(
                  '允许插件访问新域名？',
                  style: TextStyle(color: c.text, fontSize: 17, fontWeight: FontWeight.w800),
                ),
                const SizedBox(height: 8),
                Text(
                  '插件「${req.pluginName}」请求访问未声明的公网域名：',
                  textAlign: TextAlign.center,
                  style: TextStyle(color: c.secondary, fontSize: 13),
                ),
                const SizedBox(height: 10),
                Container(
                  width: double.infinity,
                  padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
                  decoration: BoxDecoration(
                    color: c.bg.withValues(alpha: 0.72),
                    borderRadius: BorderRadius.circular(12),
                    border: Border.all(color: c.hairline, width: 0.8),
                  ),
                  child: SelectableText(
                    req.host,
                    textAlign: TextAlign.center,
                    style: TextStyle(
                      color: c.text,
                      fontSize: 13.5,
                      fontWeight: FontWeight.w700,
                      fontFamily: 'monospace',
                    ),
                  ),
                ),
                const SizedBox(height: 10),
                Text(
                  '部分站点会定期更换域名或使用独立接口/图床域名。确认信任后会自动加入该插件的域名权限并继续加载。',
                  textAlign: TextAlign.center,
                  style: TextStyle(color: c.tertiary, fontSize: 12, height: 1.45),
                ),
                const SizedBox(height: 18),
                if (req.wildcard != null) ...[
                  SizedBox(
                    width: double.infinity,
                    height: 40,
                    child: FilledButton(
                      style: FilledButton.styleFrom(
                        backgroundColor: c.accent,
                        foregroundColor: c.onAccent,
                        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(999)),
                      ),
                      onPressed: () => onSelectRule(req.wildcard),
                      child: Text(
                        '允许 ${req.wildcard}（含子域名）',
                        style: const TextStyle(fontSize: 13.5, fontWeight: FontWeight.w700),
                      ),
                    ),
                  ),
                  const SizedBox(height: 8),
                  SizedBox(
                    width: double.infinity,
                    height: 38,
                    child: OutlinedButton(
                      style: OutlinedButton.styleFrom(
                        foregroundColor: c.text,
                        side: BorderSide(color: c.hairline),
                        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(999)),
                      ),
                      onPressed: () => onSelectRule(req.host),
                      child: Text('仅允许 ${req.host}', style: const TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
                    ),
                  ),
                ] else
                  SizedBox(
                    width: double.infinity,
                    height: 40,
                    child: FilledButton(
                      style: FilledButton.styleFrom(
                        backgroundColor: c.accent,
                        foregroundColor: c.onAccent,
                        shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(999)),
                      ),
                      onPressed: () => onSelectRule(req.host),
                      child: Text(
                        '允许 ${req.host}',
                        style: const TextStyle(fontSize: 13.5, fontWeight: FontWeight.w700),
                      ),
                    ),
                  ),
                const SizedBox(height: 6),
                TextButton(
                  onPressed: () => onSelectRule(null),
                  child: Text(
                    '拒绝 (Esc)',
                    style: TextStyle(color: c.secondary, fontSize: 12.5, fontWeight: FontWeight.w600),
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

class _UpdateAvailableModal extends StatelessWidget {
  final AppReleaseInfo release;
  final String currentVersion;
  final bool installing;
  final VoidCallback onDownload;
  final VoidCallback onOpenReleaseList;
  final VoidCallback onOpenReleasePage;
  final VoidCallback onLater;
  final VoidCallback onIgnore;

  const _UpdateAvailableModal({
    required this.release,
    required this.currentVersion,
    this.installing = false,
    required this.onDownload,
    required this.onOpenReleaseList,
    required this.onOpenReleasePage,
    required this.onLater,
    required this.onIgnore,
  });

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final sizeMb = release.assetSize > 0 ? '${(release.assetSize / 1048576.0).toStringAsFixed(1)} MB' : '';
    final notes = release.notes.trim().isEmpty ? release.name : release.notes.trim();
    return ColoredBox(
      color: Colors.black.withValues(alpha: 0.56),
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 480, maxHeight: 560),
          child: YMDockSurface(
            radius: 22,
            padding: const EdgeInsets.fromLTRB(24, 22, 24, 18),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Row(
                  children: [
                    Container(
                      width: 44,
                      height: 44,
                      decoration: BoxDecoration(color: c.accent.withValues(alpha: 0.16), shape: BoxShape.circle),
                      child: Icon(Icons.system_update_alt_rounded, color: c.accent, size: 22),
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            '发现新版本 v${release.version}',
                            style: TextStyle(color: c.text, fontSize: 17, fontWeight: FontWeight.w800),
                          ),
                          const SizedBox(height: 2),
                          Text(
                            [
                              '当前 v$currentVersion',
                              if (release.assetName.isNotEmpty) release.assetName,
                              if (sizeMb.isNotEmpty) sizeMb,
                            ].join(' · '),
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(color: c.secondary, fontSize: 12),
                          ),
                        ],
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 14),
                Flexible(
                  child: Container(
                    padding: const EdgeInsets.all(14),
                    decoration: BoxDecoration(
                      color: c.bg.withValues(alpha: 0.65),
                      borderRadius: BorderRadius.circular(14),
                      border: Border.all(color: c.hairline, width: 0.8),
                    ),
                    child: SingleChildScrollView(
                      child: SelectableText(notes, style: TextStyle(color: c.text, fontSize: 13, height: 1.55)),
                    ),
                  ),
                ),
                if (release.sha256 != null && release.sha256!.isNotEmpty) ...[
                  const SizedBox(height: 8),
                  Text(
                    'SHA-256: ${release.sha256!.substring(0, release.sha256!.length.clamp(0, 24))}…',
                    style: IdjFonts.monoStyle(color: c.tertiary, fontSize: 11),
                  ),
                ],
                const SizedBox(height: 16),
                SizedBox(
                  height: 40,
                  child: FilledButton.icon(
                    style: FilledButton.styleFrom(
                      backgroundColor: c.accent,
                      foregroundColor: c.onAccent,
                      shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(999)),
                    ),
                    onPressed: installing ? null : onDownload,
                    icon: installing
                        ? SizedBox(
                            width: 16,
                            height: 16,
                            child: CircularProgressIndicator(strokeWidth: 2, color: c.onAccent),
                          )
                        : Icon(
                            (Platform.isWindows && release.isInstaller)
                                ? Icons.system_update_alt_rounded
                                : Icons.download_rounded,
                            size: 18,
                          ),
                    label: Text(
                      installing
                          ? '正在下载并校验安装包…'
                          : (Platform.isWindows && release.isInstaller)
                          ? '立即下载并自动更新 (.exe)'
                          : (Platform.isMacOS ? '下载 macOS 安装包 (.dmg)' : '下载 Windows 安装包 (.zip)'),
                      style: const TextStyle(fontSize: 13.5, fontWeight: FontWeight.w700),
                    ),
                  ),
                ),
                const SizedBox(height: 8),
                Row(
                  children: [
                    Expanded(
                      child: SizedBox(
                        height: 36,
                        child: OutlinedButton(
                          style: OutlinedButton.styleFrom(
                            foregroundColor: c.text,
                            side: BorderSide(color: c.hairline),
                            shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(999)),
                          ),
                          onPressed: installing ? null : onOpenReleaseList,
                          child: const Text('版本列表', style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
                        ),
                      ),
                    ),
                    const SizedBox(width: 8),
                    Expanded(
                      child: SizedBox(
                        height: 36,
                        child: OutlinedButton(
                          style: OutlinedButton.styleFrom(
                            foregroundColor: c.text,
                            side: BorderSide(color: c.hairline),
                            shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(999)),
                          ),
                          onPressed: installing ? null : onOpenReleasePage,
                          child: const Text('GitHub 发布页', style: TextStyle(fontSize: 13, fontWeight: FontWeight.w600)),
                        ),
                      ),
                    ),
                  ],
                ),
                const SizedBox(height: 6),
                Row(
                  mainAxisAlignment: MainAxisAlignment.center,
                  children: [
                    TextButton(
                      onPressed: installing ? null : onLater,
                      child: Text(
                        '稍后提醒',
                        style: TextStyle(color: c.secondary, fontSize: 12.5, fontWeight: FontWeight.w600),
                      ),
                    ),
                    Text('·', style: TextStyle(color: c.tertiary)),
                    TextButton(
                      onPressed: installing ? null : onIgnore,
                      child: Text(
                        '忽略此版本',
                        style: TextStyle(color: c.tertiary, fontSize: 12.5, fontWeight: FontWeight.w600),
                      ),
                    ),
                  ],
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}

int _compareVersionStrings(String a, String b) {
  List<int> parse(String s) {
    final clean = s.trim().replaceFirst(RegExp(r'^[vV]'), '');
    final m = RegExp(r'^\d+(?:\.\d+)*').firstMatch(clean);
    if (m == null) return const [0];
    return m.group(0)!.split('.').map((e) => int.tryParse(e) ?? 0).toList();
  }

  final va = parse(a);
  final vb = parse(b);
  final len = va.length > vb.length ? va.length : vb.length;
  for (var i = 0; i < len; i++) {
    final x = i < va.length ? va[i] : 0;
    final y = i < vb.length ? vb[i] : 0;
    if (x != y) return x.compareTo(y);
  }
  return 0;
}

class _ReleaseListModal extends StatelessWidget {
  final String currentVersion;
  final bool loading;
  final String? error;
  final List<AppReleaseInfo> releases;
  final String? installingTag;
  final VoidCallback onRefresh;
  final ValueChanged<AppReleaseInfo> onInstallOrDownload;
  final ValueChanged<AppReleaseInfo> onOpenReleasePage;
  final VoidCallback onClose;

  const _ReleaseListModal({
    required this.currentVersion,
    required this.loading,
    required this.error,
    required this.releases,
    required this.installingTag,
    required this.onRefresh,
    required this.onInstallOrDownload,
    required this.onOpenReleasePage,
    required this.onClose,
  });

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final platformLabel = Platform.isWindows ? 'Windows' : (Platform.isMacOS ? 'macOS' : 'Linux');
    final busy = installingTag != null;
    return ColoredBox(
      color: Colors.black.withValues(alpha: 0.56),
      child: Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 620, maxHeight: 620),
          child: YMDockSurface(
            radius: 22,
            padding: const EdgeInsets.fromLTRB(24, 20, 24, 18),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Row(
                  children: [
                    Icon(Icons.history_rounded, color: c.accent, size: 22),
                    const SizedBox(width: 10),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            '$platformLabel 版本列表',
                            style: TextStyle(color: c.text, fontSize: 17, fontWeight: FontWeight.w800),
                          ),
                          const SizedBox(height: 2),
                          Text(
                            Platform.isWindows
                                ? '当前 v$currentVersion · 安装版 (.exe) 支持一键升级或回退到历史版本'
                                : '当前 v$currentVersion · 点击下载对应版本安装包，可按需手动升级或回退',
                            style: TextStyle(color: c.secondary, fontSize: 12),
                          ),
                        ],
                      ),
                    ),
                    IconButton(
                      tooltip: '刷新列表',
                      onPressed: (loading || busy) ? null : onRefresh,
                      icon: Icon(Icons.refresh_rounded, color: c.secondary, size: 20),
                    ),
                    IconButton(
                      tooltip: '关闭',
                      onPressed: busy ? null : onClose,
                      icon: Icon(Icons.close_rounded, color: c.secondary, size: 20),
                    ),
                  ],
                ),
                const SizedBox(height: 12),
                Expanded(
                  child: loading && releases.isEmpty
                      ? Center(
                          child: Column(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              CircularProgressIndicator(strokeWidth: 2.2, color: c.accent),
                              const SizedBox(height: 12),
                              Text('正在拉取 $platformLabel 历史版本…', style: TextStyle(color: c.secondary, fontSize: 13)),
                            ],
                          ),
                        )
                      : error != null && releases.isEmpty
                      ? Center(
                          child: Column(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              Text(
                                error!,
                                style: TextStyle(color: c.secondary, fontSize: 13),
                                textAlign: TextAlign.center,
                              ),
                              const SizedBox(height: 12),
                              FilledButton(onPressed: onRefresh, child: const Text('重试')),
                            ],
                          ),
                        )
                      : releases.isEmpty
                      ? Center(
                          child: Text('暂无可用的 $platformLabel 发布版本', style: TextStyle(color: c.secondary, fontSize: 13)),
                        )
                      : ListView.separated(
                          itemCount: releases.length,
                          separatorBuilder: (_, _) => const SizedBox(height: 10),
                          itemBuilder: (context, idx) {
                            final rel = releases[idx];
                            final cmp = _compareVersionStrings(rel.version, currentVersion);
                            final isCurrent = cmp == 0;
                            final isOlder = cmp < 0;
                            final isThisInstalling = installingTag == rel.tag;
                            final sizeMb = rel.assetSize > 0
                                ? '${(rel.assetSize / 1048576.0).toStringAsFixed(1)} MB'
                                : '';
                            final dateStr = rel.publishedAt.length >= 10 ? rel.publishedAt.substring(0, 10) : '';
                            final actionLabel = isThisInstalling
                                ? '下载安装中…'
                                : (Platform.isWindows && rel.isInstaller)
                                ? (isOlder ? '回退安装' : (isCurrent ? '重新安装' : '一键更新'))
                                : (isOlder ? '下载旧版' : '下载');
                            return Container(
                              padding: const EdgeInsets.all(14),
                              decoration: BoxDecoration(
                                color: c.bg.withValues(alpha: 0.65),
                                borderRadius: BorderRadius.circular(14),
                                border: Border.all(
                                  color: isCurrent ? c.accent.withValues(alpha: 0.65) : c.hairline,
                                  width: isCurrent ? 1.2 : 0.8,
                                ),
                              ),
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Row(
                                    children: [
                                      Text(
                                        'v${rel.version}',
                                        style: TextStyle(color: c.text, fontSize: 15, fontWeight: FontWeight.w800),
                                      ),
                                      const SizedBox(width: 8),
                                      if (isCurrent)
                                        _versionBadge(c, '当前版本', c.accent)
                                      else if (idx == 0)
                                        _versionBadge(c, '最新', c.accent),
                                      if (Platform.isWindows) ...[
                                        const SizedBox(width: 6),
                                        _versionBadge(c, rel.isInstaller ? '安装版 .exe' : '便携版 .zip', c.secondary),
                                      ],
                                      const Spacer(),
                                      if (dateStr.isNotEmpty)
                                        Text(dateStr, style: TextStyle(color: c.tertiary, fontSize: 11.5)),
                                    ],
                                  ),
                                  const SizedBox(height: 4),
                                  Text(
                                    [
                                      if (rel.assetName.isNotEmpty) rel.assetName,
                                      if (sizeMb.isNotEmpty) sizeMb,
                                    ].join(' · '),
                                    maxLines: 1,
                                    overflow: TextOverflow.ellipsis,
                                    style: IdjFonts.monoStyle(color: c.tertiary, fontSize: 11),
                                  ),
                                  if (rel.notes.trim().isNotEmpty) ...[
                                    const SizedBox(height: 6),
                                    Text(
                                      rel.notes.trim(),
                                      maxLines: 3,
                                      overflow: TextOverflow.ellipsis,
                                      style: TextStyle(color: c.secondary, fontSize: 12.5, height: 1.45),
                                    ),
                                  ],
                                  const SizedBox(height: 10),
                                  Row(
                                    mainAxisAlignment: MainAxisAlignment.end,
                                    children: [
                                      TextButton(
                                        onPressed: busy ? null : () => onOpenReleasePage(rel),
                                        child: Text('发布说明', style: TextStyle(color: c.secondary, fontSize: 12)),
                                      ),
                                      const SizedBox(width: 8),
                                      FilledButton.tonal(
                                        onPressed: busy ? null : () => onInstallOrDownload(rel),
                                        style: FilledButton.styleFrom(
                                          backgroundColor: (cmp > 0) ? c.accent : c.accent.withValues(alpha: 0.14),
                                          foregroundColor: (cmp > 0) ? c.onAccent : c.accent,
                                          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
                                          shape: RoundedRectangleBorder(borderRadius: BorderRadius.circular(999)),
                                        ),
                                        child: Text(
                                          actionLabel,
                                          style: const TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700),
                                        ),
                                      ),
                                    ],
                                  ),
                                ],
                              ),
                            );
                          },
                        ),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }

  Widget _versionBadge(IdjColors c, String label, Color color) => Container(
    padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 2),
    decoration: BoxDecoration(color: color.withValues(alpha: 0.15), borderRadius: BorderRadius.circular(999)),
    child: Text(
      label,
      style: TextStyle(color: color, fontSize: 10.5, fontWeight: FontWeight.w700),
    ),
  );
}
