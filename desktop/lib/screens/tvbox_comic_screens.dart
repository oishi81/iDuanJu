import 'dart:async';
import 'dart:io';
import 'package:flutter/gestures.dart';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';
import 'package:media_kit_video/media_kit_video.dart';
import '../core/app_controller.dart';
import '../core/models.dart';
import '../theme/doodle_kit.dart';
import '../theme/idj_theme.dart';
import '../theme/skeleton_kit.dart';
import '../widgets/desktop_chrome.dart';
import '../widgets/pc_management_dialogs.dart';

// ==================== 1. TVBox & Live TV (with Fullscreen Immersive Theater Mode) ====================

class TvBoxScreen extends StatefulWidget {
  final AppController ctrl;
  const TvBoxScreen({super.key, required this.ctrl});

  @override
  State<TvBoxScreen> createState() => _TvBoxScreenState();
}

class _TvBoxScreenState extends State<TvBoxScreen> {
  final _focusNode = FocusNode();
  final _sourceSearchCtrl = TextEditingController();
  int _selectedSourceIdx = 0;
  String? _selectedGroup;
  String _sourceQuery = '';
  String? _loadingLiveId;
  TvChannel? _playingChannel;
  bool _immersiveHudVisible = true;
  bool _immersiveChannelDrawer = false;
  Timer? _hudTimer;

  @override
  void dispose() {
    _hudTimer?.cancel();
    _sourceSearchCtrl.dispose();
    _focusNode.dispose();
    super.dispose();
  }

  Future<void> _loadLiveSource(String id) async {
    if (_loadingLiveId == id) return;
    setState(() => _loadingLiveId = id);
    try {
      await widget.ctrl.loadLiveSource(id);
    } finally {
      if (mounted && _loadingLiveId == id) {
        setState(() => _loadingLiveId = null);
      }
    }
  }

  void _selectLiveSource(int idx, LivePlaylistSource src) {
    setState(() {
      _selectedSourceIdx = idx;
      _selectedGroup = null;
    });
    if (src.channels.isEmpty && (src.url?.isNotEmpty ?? false)) {
      unawaited(_loadLiveSource(src.id));
    }
  }

  Future<void> _openAddLiveDialog() async {
    await showDialog<bool>(
      context: context,
      builder: (_) => AddLiveSourceDialog(ctrl: widget.ctrl),
    );
  }

  void _flashHud() {
    if (!_immersiveHudVisible) {
      setState(() => _immersiveHudVisible = true);
    }
    _hudTimer?.cancel();
    _hudTimer = Timer(const Duration(seconds: 3), () {
      if (mounted && widget.ctrl.tvImmersive && !_immersiveChannelDrawer) {
        setState(() => _immersiveHudVisible = false);
      }
    });
  }

  void _enterImmersive() {
    widget.ctrl.setTvImmersive(true);
    _focusNode.requestFocus();
    _flashHud();
  }

  void _exitImmersive() {
    _hudTimer?.cancel();
    setState(() {
      _immersiveChannelDrawer = false;
      _immersiveHudVisible = true;
    });
    widget.ctrl.setTvImmersive(false);
  }

  void _zapChannel(List<TvChannel> channels, int delta) {
    if (channels.isEmpty) return;
    final curIdx = _playingChannel == null
        ? -1
        : channels.indexWhere((ch) => ch.url == _playingChannel!.url);
    final nextIdx = curIdx < 0
        ? 0
        : (curIdx + delta + channels.length) % channels.length;
    final target = channels[nextIdx];
    setState(() => _playingChannel = target);
    widget.ctrl.playLiveChannel(target);
    _flashHud();
  }

  KeyEventResult _handleKey(FocusNode node, KeyEvent event, List<TvChannel> filtered) {
    if (event is! KeyDownEvent) return KeyEventResult.ignored;
    final key = event.logicalKey;
    if (key == LogicalKeyboardKey.keyF) {
      if (widget.ctrl.tvImmersive) {
        _exitImmersive();
      } else if (_playingChannel != null) {
        _enterImmersive();
      }
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.escape && widget.ctrl.tvImmersive) {
      if (_immersiveChannelDrawer) {
        setState(() => _immersiveChannelDrawer = false);
      } else {
        _exitImmersive();
      }
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.keyC && widget.ctrl.tvImmersive) {
      setState(() => _immersiveChannelDrawer = !_immersiveChannelDrawer);
      _flashHud();
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.arrowUp && widget.ctrl.tvImmersive) {
      _zapChannel(filtered, -1);
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.arrowDown && widget.ctrl.tvImmersive) {
      _zapChannel(filtered, 1);
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.space && _playingChannel != null) {
      widget.ctrl.videoPlayer.playOrPause();
      _flashHud();
      return KeyEventResult.handled;
    } else if (key == LogicalKeyboardKey.keyM && _playingChannel != null) {
      widget.ctrl.toggleVideoMute();
      _flashHud();
      return KeyEventResult.handled;
    } else if ((key == LogicalKeyboardKey.equal || key == LogicalKeyboardKey.numpadAdd) &&
        _playingChannel != null) {
      widget.ctrl.stepVideoVolume(0.05);
      _flashHud();
      return KeyEventResult.handled;
    } else if ((key == LogicalKeyboardKey.minus || key == LogicalKeyboardKey.numpadSubtract) &&
        _playingChannel != null) {
      widget.ctrl.stepVideoVolume(-0.05);
      _flashHud();
      return KeyEventResult.handled;
    }
    return KeyEventResult.ignored;
  }

  IconData _volumeIcon(double vol, bool muted) {
    if (muted || vol <= 0.001) return Icons.volume_off_rounded;
    if (vol < 0.5) return Icons.volume_down_rounded;
    return Icons.volume_up_rounded;
  }

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final ctrl = widget.ctrl;

    if (!ctrl.settings.enableTvbox) {
      return Center(
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 460),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              const YMTabIcon(glyph: YMTabGlyph.tvbox, size: 42, active: true),
              const SizedBox(height: 16),
              Text('TVBox 与直播模块默认关闭', style: TextStyle(color: c.text, fontSize: 19, fontWeight: FontWeight.w800)),
              const SizedBox(height: 8),
              Text(
                '与移动端 v1.0.0 保持一致，启用后可导入用户自己的 M3U 直播列表或 TVBox HTTPS 采集配置。',
                textAlign: TextAlign.center,
                style: TextStyle(color: c.secondary, fontSize: 13.5, height: 1.5),
              ),
              const SizedBox(height: 20),
              MouseRegion(
                cursor: SystemMouseCursors.click,
                child: GestureDetector(
                  onTap: () => ctrl.updateSettings(ctrl.settings.copyWith(enableTvbox: true)),
                  child: Container(
                    padding: const EdgeInsets.symmetric(horizontal: 22, vertical: 11),
                    decoration: BoxDecoration(color: c.accent, borderRadius: BorderRadius.circular(999)),
                    child: Text('启用 TVBox / 直播', style: TextStyle(color: c.onAccent, fontSize: 14, fontWeight: FontWeight.w800)),
                  ),
                ),
              ),
            ],
          ),
        ),
      );
    }

    final liveSrc = ctrl.liveSources.isNotEmpty
        ? ctrl.liveSources[_selectedSourceIdx.clamp(0, ctrl.liveSources.length - 1)]
        : null;
    final groups = liveSrc?.channels.map((ch) => ch.group).toSet().toList() ?? const <String>[];
    final activeGroup = _selectedGroup ?? groups.firstOrNull;
    final filtered = liveSrc == null
        ? const <TvChannel>[]
        : liveSrc.channels.where((ch) => activeGroup == null || ch.group == activeGroup).toList();

    // Fullscreen Immersive Live TV Theater
    if (ctrl.tvImmersive) {
      return Focus(
        focusNode: _focusNode,
        autofocus: true,
        onKeyEvent: (n, e) => _handleKey(n, e, filtered),
        child: MouseRegion(
          onHover: (_) => _flashHud(),
          child: Container(
            color: Colors.black,
            child: Stack(
              fit: StackFit.expand,
              children: [
                GestureDetector(
                  behavior: HitTestBehavior.opaque,
                  onTap: () {
                    if (_immersiveChannelDrawer) {
                      setState(() => _immersiveChannelDrawer = false);
                    } else {
                      setState(() => _immersiveHudVisible = !_immersiveHudVisible);
                      if (_immersiveHudVisible) _flashHud();
                    }
                  },
                  onDoubleTap: _exitImmersive,
                  child: Video(controller: ctrl.videoController, controls: NoVideoControls),
                ),

                // Top Immersive Drag & Action Bar
                Positioned(
                  top: 0,
                  left: 0,
                  right: 0,
                  child: IgnorePointer(
                    ignoring: !_immersiveHudVisible,
                    child: AnimatedOpacity(
                      opacity: _immersiveHudVisible ? 1.0 : 0.0,
                      duration: const Duration(milliseconds: 200),
                      child: Container(
                        height: 60,
                        decoration: BoxDecoration(
                          gradient: LinearGradient(
                            begin: Alignment.topCenter,
                            end: Alignment.bottomCenter,
                            colors: [Colors.black.withValues(alpha: 0.82), Colors.transparent],
                          ),
                        ),
                        child: Stack(
                          fit: StackFit.expand,
                          children: [
                            WindowDragSurface(ctrl: ctrl),
                            Padding(
                              padding: EdgeInsets.fromLTRB(Platform.isMacOS ? 78 : 18, 10, 14, 10),
                              child: Row(
                                children: [
                                  YMControlSurface(
                                    radius: 999,
                                    height: 34,
                                    onMedia: true,
                                    padding: const EdgeInsets.symmetric(horizontal: 13),
                                    onTap: _exitImmersive,
                                    child: const Row(
                                      mainAxisSize: MainAxisSize.min,
                                      children: [
                                        Icon(Icons.fullscreen_exit_rounded, color: Colors.white, size: 17),
                                        SizedBox(width: 5),
                                        Text('退出沉浸', style: TextStyle(color: Colors.white, fontSize: 12.5, fontWeight: FontWeight.w700)),
                                      ],
                                    ),
                                  ),
                                  const SizedBox(width: 12),
                                  Container(
                                    width: 7,
                                    height: 7,
                                    decoration: BoxDecoration(color: c.accent, shape: BoxShape.circle),
                                  ),
                                  const SizedBox(width: 8),
                                  Expanded(
                                    child: Text(
                                      _playingChannel != null
                                          ? '${_playingChannel!.name}  ·  ${_playingChannel!.group}'
                                          : '电视直播沉浸模式',
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                      style: const TextStyle(color: Colors.white, fontSize: 15, fontWeight: FontWeight.w800),
                                    ),
                                  ),
                                  YMControlSurface(
                                    radius: 999,
                                    height: 34,
                                    onMedia: true,
                                    focused: _immersiveChannelDrawer,
                                    padding: const EdgeInsets.symmetric(horizontal: 13),
                                    tooltip: '展开/收起频道列表 (C)',
                                    onTap: () => setState(() => _immersiveChannelDrawer = !_immersiveChannelDrawer),
                                    child: Row(
                                      mainAxisSize: MainAxisSize.min,
                                      children: [
                                        Icon(Icons.list_rounded,
                                            color: _immersiveChannelDrawer ? c.accent : Colors.white, size: 17),
                                        const SizedBox(width: 5),
                                        Text(
                                          '频道 (${filtered.length})',
                                          style: TextStyle(
                                            color: _immersiveChannelDrawer ? c.accent : Colors.white,
                                            fontSize: 12.5,
                                            fontWeight: FontWeight.w700,
                                          ),
                                        ),
                                      ],
                                    ),
                                  ),
                                  if (!Platform.isMacOS) ...[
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

                // Bottom Immersive Control Pill
                Positioned(
                  left: 0,
                  right: 0,
                  bottom: 20,
                  child: IgnorePointer(
                    ignoring: !_immersiveHudVisible,
                    child: AnimatedOpacity(
                      opacity: _immersiveHudVisible ? 1.0 : 0.0,
                      duration: const Duration(milliseconds: 200),
                      child: Center(
                        child: YMDockSurface(
                          radius: 999,
                          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
                          child: Row(
                            mainAxisSize: MainAxisSize.min,
                            children: [
                              YMControlSurface(
                                radius: 999,
                                height: 32,
                                padding: const EdgeInsets.symmetric(horizontal: 11),
                                onTap: () => _zapChannel(filtered, -1),
                                child: Row(
                                  mainAxisSize: MainAxisSize.min,
                                  children: [
                                    Icon(Icons.keyboard_arrow_up_rounded, size: 17, color: c.text),
                                    const SizedBox(width: 2),
                                    Text('上一台', style: TextStyle(color: c.text, fontSize: 12)),
                                  ],
                                ),
                              ),
                              const SizedBox(width: 8),
                              StreamBuilder<bool>(
                                stream: ctrl.videoPlayer.stream.playing,
                                initialData: ctrl.videoPlayer.state.playing,
                                builder: (_, snap) {
                                  final playing = snap.data == true;
                                  return YMControlSurface(
                                    circle: true,
                                    width: 34,
                                    height: 34,
                                    focused: true,
                                    onTap: () => ctrl.videoPlayer.playOrPause(),
                                    child: Icon(
                                      playing ? Icons.pause_rounded : Icons.play_arrow_rounded,
                                      size: 19,
                                      color: c.accent,
                                    ),
                                  );
                                },
                              ),
                              const SizedBox(width: 8),
                              YMControlSurface(
                                radius: 999,
                                height: 32,
                                padding: const EdgeInsets.symmetric(horizontal: 11),
                                onTap: () => _zapChannel(filtered, 1),
                                child: Row(
                                  mainAxisSize: MainAxisSize.min,
                                  children: [
                                    Icon(Icons.keyboard_arrow_down_rounded, size: 17, color: c.text),
                                    const SizedBox(width: 2),
                                    Text('下一台', style: TextStyle(color: c.text, fontSize: 12)),
                                  ],
                                ),
                              ),
                              const SizedBox(width: 10),
                              Builder(
                                builder: (_) {
                                  final vol = ctrl.effectiveVideoVolume;
                                  final muted = ctrl.videoMuted || vol <= 0.001;
                                  final pct = (vol * 100).round();
                                  return Row(
                                    mainAxisSize: MainAxisSize.min,
                                    children: [
                                      YMControlSurface(
                                        circle: true,
                                        width: 32,
                                        height: 32,
                                        tooltip: muted ? '取消静音 (M)' : '静音 (M)',
                                        onTap: () {
                                          ctrl.toggleVideoMute();
                                          _flashHud();
                                        },
                                        child: Icon(
                                          _volumeIcon(vol, muted),
                                          size: 16,
                                          color: muted ? c.accent : c.text,
                                        ),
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
                                              _flashHud();
                                            },
                                            onChangeEnd: (v) => ctrl.setVideoVolume(v, persist: true),
                                          ),
                                        ),
                                      ),
                                      SizedBox(
                                        width: 32,
                                        child: Text(
                                          '$pct%',
                                          textAlign: TextAlign.right,
                                          style: IdjFonts.monoStyle(color: c.secondary, fontSize: 11),
                                        ),
                                      ),
                                    ],
                                  );
                                },
                              ),
                              const SizedBox(width: 10),
                              Text(
                                '↑↓ 换台 · M/± 音量 · C 频道 · Esc 退出',
                                style: IdjFonts.monoStyle(color: c.secondary, fontSize: 11),
                              ),
                            ],
                          ),
                        ),
                      ),
                    ),
                  ),
                ),

                // Slide-out Glass Channel Drawer over Immersive Live Video
                AnimatedPositioned(
                  duration: const Duration(milliseconds: 220),
                  curve: Curves.easeOutCubic,
                  top: 66,
                  bottom: 20,
                  right: _immersiveChannelDrawer ? 16 : -340,
                  width: 310,
                  child: YMDockSurface(
                    radius: 18,
                    padding: const EdgeInsets.all(14),
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Row(
                          children: [
                            Text('直播频道切换', style: TextStyle(color: c.text, fontSize: 14.5, fontWeight: FontWeight.w800)),
                            const Spacer(),
                            IconButton(
                              visualDensity: VisualDensity.compact,
                              onPressed: () => setState(() => _immersiveChannelDrawer = false),
                              icon: Icon(Icons.close_rounded, color: c.secondary, size: 17),
                            ),
                          ],
                        ),
                        const SizedBox(height: 8),
                        HorizontalWheelScrollView(
                          height: 30,
                          child: Row(
                            children: groups.map((g) {
                              final on = g == activeGroup;
                              return Padding(
                                padding: const EdgeInsets.only(right: 6),
                                child: YMControlSurface(
                                  radius: 999,
                                  focused: on,
                                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                                  onTap: () => setState(() => _selectedGroup = g),
                                  child: Text(g, style: TextStyle(color: on ? c.accent : c.secondary, fontSize: 11.5)),
                                ),
                              );
                            }).toList(),
                          ),
                        ),
                        const SizedBox(height: 10),
                        Expanded(
                          child: ListView.separated(
                            itemCount: filtered.length,
                            separatorBuilder: (_, _) => Divider(color: c.hairline, height: 1),
                            itemBuilder: (_, i) {
                              final ch = filtered[i];
                              final on = _playingChannel?.url == ch.url;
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
                                trailing: on ? Icon(Icons.equalizer_rounded, color: c.accent, size: 16) : null,
                                onTap: () {
                                  setState(() => _playingChannel = ch);
                                  ctrl.playLiveChannel(ch);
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

    // Standard Split Channel-List + Preview Monitor Mode
    return Focus(
      focusNode: _focusNode,
      onKeyEvent: (n, e) => _handleKey(n, e, filtered),
      child: Padding(
        padding: const EdgeInsets.fromLTRB(92, 62, 28, 24),
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            YMDoodleSectionHeader(
              title: 'TVBox 与直播',
              note: ctrl.liveSources.isEmpty ? null : '${ctrl.liveSources.length} 个直播列表',
              trailing: YMAsyncButton(
                label: '导入直播源 / TVBox',
                icon: Icons.add_rounded,
                filled: true,
                height: 34,
                loading: ctrl.importingSource,
                onPressed: _openAddLiveDialog,
              ),
            ),
            if (ctrl.liveSources.isNotEmpty) ...[
              if (ctrl.liveSources.length > 8) ...[
                const SizedBox(height: 10),
                SizedBox(
                  width: 300,
                  child: YMTextField(
                    controller: _sourceSearchCtrl,
                    placeholder: '筛选 ${ctrl.liveSources.length} 个直播源…',
                    leadingIcon: Icons.search_rounded,
                    onChanged: (v) => setState(() => _sourceQuery = v.trim().toLowerCase()),
                  ),
                ),
              ],
              const SizedBox(height: 10),
              HorizontalWheelScrollView(
                height: 34,
                child: Row(
                  children: [
                    for (int i = 0; i < ctrl.liveSources.length; i++)
                      if (_sourceQuery.isEmpty ||
                          ctrl.liveSources[i].name.toLowerCase().contains(_sourceQuery))
                        Builder(
                          builder: (_) {
                            final src = ctrl.liveSources[i];
                            final on = i == _selectedSourceIdx.clamp(0, ctrl.liveSources.length - 1);
                            final label = src.channels.isNotEmpty
                                ? '${src.name} (${src.channels.length})'
                                : src.name;
                            return Padding(
                              padding: const EdgeInsets.only(right: 8),
                              child: YMControlSurface(
                                radius: 999,
                                height: 32,
                                focused: on,
                                padding: const EdgeInsets.only(left: 12, right: 6),
                                onTap: () => _selectLiveSource(i, src),
                                child: Row(
                                  mainAxisSize: MainAxisSize.min,
                                  children: [
                                    Text(
                                      label,
                                      style: TextStyle(
                                        color: on ? c.accent : c.text,
                                        fontSize: 12.5,
                                        fontWeight: on ? FontWeight.w700 : FontWeight.w500,
                                      ),
                                    ),
                                    const SizedBox(width: 4),
                                    GestureDetector(
                                      onTap: () async {
                                        await ctrl.removeLiveSource(src.id);
                                        if (mounted) {
                                          setState(() {
                                            _selectedSourceIdx = 0;
                                            _selectedGroup = null;
                                          });
                                        }
                                      },
                                      child: Icon(Icons.close_rounded, size: 14, color: c.tertiary),
                                    ),
                                  ],
                                ),
                              ),
                            );
                          },
                        ),
                  ],
                ),
              ),
            ],
            const SizedBox(height: 14),
            Expanded(
              child: liveSrc == null
                  ? Center(
                      child: Column(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Text(
                            '暂无直播列表，点击下方按钮导入 M3U / TVBox 配置，或直接拖入 .m3u / .json 文件',
                            style: TextStyle(color: c.secondary, fontSize: 14),
                          ),
                          const SizedBox(height: 14),
                          YMAsyncButton(
                            label: '导入直播源 / TVBox',
                            icon: Icons.live_tv_rounded,
                            filled: true,
                            height: 38,
                            onPressed: _openAddLiveDialog,
                          ),
                        ],
                      ),
                    )
                  : Row(
                      children: [
                        // Left 300px Channel Groups + Channel List
                        SizedBox(
                          width: 300,
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              HorizontalWheelScrollView(
                                height: 32,
                                child: Row(
                                  children: groups.map((g) {
                                    final on = g == activeGroup;
                                    return Padding(
                                      padding: const EdgeInsets.only(right: 6),
                                      child: YMControlSurface(
                                        radius: 999,
                                        focused: on,
                                        padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 5),
                                        onTap: () => setState(() => _selectedGroup = g),
                                        child: Text(g, style: TextStyle(color: on ? c.accent : c.secondary, fontSize: 12)),
                                      ),
                                    );
                                  }).toList(),
                                ),
                              ),
                              const SizedBox(height: 12),
                              Expanded(
                                child: _loadingLiveId == liveSrc.id
                                    ? Center(
                                        child: Column(
                                          mainAxisSize: MainAxisSize.min,
                                          children: [
                                            const SizedBox(
                                              width: 22,
                                              height: 22,
                                              child: CircularProgressIndicator(strokeWidth: 2),
                                            ),
                                            const SizedBox(height: 10),
                                            Text(
                                              '正在加载「${liveSrc.name}」频道…',
                                              style: TextStyle(color: c.secondary, fontSize: 12.5),
                                            ),
                                          ],
                                        ),
                                      )
                                    : filtered.isEmpty && (liveSrc.url?.isNotEmpty ?? false)
                                        ? Center(
                                            child: Column(
                                              mainAxisSize: MainAxisSize.min,
                                              children: [
                                                Text(
                                                  '尚未加载该直播源频道',
                                                  style: TextStyle(color: c.secondary, fontSize: 13),
                                                ),
                                                const SizedBox(height: 10),
                                                YMAsyncButton(
                                                  label: '加载频道列表',
                                                  icon: Icons.refresh_rounded,
                                                  height: 34,
                                                  onPressed: () => _loadLiveSource(liveSrc.id),
                                                ),
                                              ],
                                            ),
                                          )
                                        : ListView.separated(
                                            itemCount: filtered.length,
                                            separatorBuilder: (_, _) => Divider(color: c.hairline, height: 1),
                                            itemBuilder: (_, i) {
                                              final ch = filtered[i];
                                              final on = _playingChannel?.url == ch.url;
                                              return ListTile(
                                                dense: true,
                                                contentPadding: const EdgeInsets.symmetric(horizontal: 8),
                                                title: Text(
                                                  ch.name,
                                                  maxLines: 1,
                                                  overflow: TextOverflow.ellipsis,
                                                  style: TextStyle(
                                                    color: on ? c.accent : c.text,
                                                    fontSize: 13.5,
                                                    fontWeight: on ? FontWeight.w700 : FontWeight.w500,
                                                  ),
                                                ),
                                                trailing: on
                                                    ? Icon(Icons.equalizer_rounded, color: c.accent, size: 17)
                                                    : null,
                                                onTap: () {
                                                  setState(() => _playingChannel = ch);
                                                  ctrl.playLiveChannel(ch);
                                                },
                                              );
                                            },
                                          ),
                              ),
                            ],
                          ),
                        ),
                        const SizedBox(width: 18),
                        // Right Live Monitor Stage with 1-click Immersive Theater button!
                        Expanded(
                          child: ClipRRect(
                            borderRadius: BorderRadius.circular(18),
                            child: Container(
                              color: Colors.black,
                              child: _playingChannel == null
                                  ? Center(
                                      child: Text('点击左侧频道即刻预览直播（支持双击或按 F 进入沉浸剧场模式）',
                                          style: TextStyle(color: c.secondary, fontSize: 14)),
                                    )
                                  : Stack(
                                      fit: StackFit.expand,
                                      children: [
                                        GestureDetector(
                                          onDoubleTap: _enterImmersive,
                                          child: Video(controller: ctrl.videoController),
                                        ),
                                        Positioned(
                                          top: 14,
                                          right: 14,
                                          child: YMControlSurface(
                                            radius: 999,
                                            height: 34,
                                            onMedia: true,
                                            focused: true,
                                            padding: const EdgeInsets.symmetric(horizontal: 13),
                                            tooltip: '进入沉浸全屏看电视 (F)',
                                            onTap: _enterImmersive,
                                            child: Row(
                                              mainAxisSize: MainAxisSize.min,
                                              children: [
                                                Icon(Icons.fullscreen_rounded, size: 17, color: c.accent),
                                                const SizedBox(width: 5),
                                                Text('沉浸模式',
                                                    style: TextStyle(color: c.accent, fontSize: 12.5, fontWeight: FontWeight.w700)),
                                              ],
                                            ),
                                          ),
                                        ),
                                        Positioned(
                                          bottom: 14,
                                          right: 14,
                                          child: Builder(
                                            builder: (_) {
                                              final vol = ctrl.effectiveVideoVolume;
                                              final muted = ctrl.videoMuted || vol <= 0.001;
                                              final pct = (vol * 100).round();
                                              return YMDockSurface(
                                                radius: 999,
                                                padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                                                child: Row(
                                                  mainAxisSize: MainAxisSize.min,
                                                  children: [
                                                    YMControlSurface(
                                                      circle: true,
                                                      width: 28,
                                                      height: 28,
                                                      tooltip: muted ? '取消静音 (M)' : '静音 (M)',
                                                      onTap: ctrl.toggleVideoMute,
                                                      child: Icon(
                                                        _volumeIcon(vol, muted),
                                                        size: 15,
                                                        color: muted ? c.accent : c.text,
                                                      ),
                                                    ),
                                                    const SizedBox(width: 4),
                                                    SizedBox(
                                                      width: 80,
                                                      child: SliderTheme(
                                                        data: SliderThemeData(
                                                          trackHeight: 3,
                                                          activeTrackColor: c.accent,
                                                          inactiveTrackColor: Colors.white.withValues(alpha: 0.24),
                                                          thumbColor: Colors.white,
                                                          thumbShape: const RoundSliderThumbShape(enabledThumbRadius: 5),
                                                          overlayShape: const RoundSliderOverlayShape(overlayRadius: 10),
                                                        ),
                                                        child: Slider(
                                                          value: vol,
                                                          onChanged: (v) => ctrl.setVideoVolume(v),
                                                          onChangeEnd: (v) => ctrl.setVideoVolume(v, persist: true),
                                                        ),
                                                      ),
                                                    ),
                                                    SizedBox(
                                                      width: 32,
                                                      child: Text(
                                                        '$pct%',
                                                        textAlign: TextAlign.right,
                                                        style: IdjFonts.monoStyle(color: c.secondary, fontSize: 11),
                                                      ),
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
                      ],
                    ),
            ),
          ],
        ),
      ),
    );
  }
}
