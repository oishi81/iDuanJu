part of '../desktop_shell.dart';

extension _DesktopShellChromeExt on _DesktopShellState {
  Widget _buildTopTitlebar(IdjColors c, AppController ctrl, bool inPlayer) {
    final sources = ctrl.videoSources;
    final topItems = ctrl.homeTopBarItems;
    final allSources = ctrl.allVideoSources;
    final hiddenCount = (allSources.length - sources.length).clamp(0, 999);
    final showHomeSourceBar =
        ctrl.activeTab == NavTab.home &&
        ctrl.inspectingDetail == null &&
        ctrl.inspectingActor == null &&
        allSources.isNotEmpty;

    return SizedBox(
      height: 50,
      child: Stack(
        fit: StackFit.expand,
        children: [
          WindowDragSurface(ctrl: ctrl),
          Container(
            padding: EdgeInsets.only(left: Platform.isMacOS ? 84 : 16, right: Platform.isMacOS ? 18 : 10),
            alignment: Alignment.center,
            child: Row(
              children: [
                ClipRRect(
                  borderRadius: BorderRadius.circular(7),
                  child: Image.asset('assets/app_icon.png', width: 22, height: 22),
                ),
                const SizedBox(width: 8),
                Text(
                  'i短剧',
                  style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w800),
                ),
                const SizedBox(width: 14),
                // Source channels on Home (direct mouse-wheel horizontal scroll + left/right arrows + Manage modal!)
                if (showHomeSourceBar) ...[
                  Expanded(
                    child: topItems.isEmpty
                        ? Align(
                            alignment: Alignment.centerLeft,
                            child: Text('已收起全部 $hiddenCount 个片源', style: TextStyle(color: c.tertiary, fontSize: 12.5)),
                          )
                        : HorizontalWheelScrollView(
                            height: 42,
                            child: IdjSlidingCapsuleTabs(
                              itemCount: topItems.length,
                              selectedIndex: topItems.indexWhere(
                                (it) => it.kind == 'folder'
                                    ? it.members.any((m) => m.$1 == ctrl.activeSourceId)
                                    : ctrl.activeSourceId == it.id,
                              ),
                              height: 33,
                              spacing: 6,
                              capsuleColor: c.accentSoft,
                              capsuleBorderColor: c.accentLine,
                              itemBuilder: (idx, on) {
                                final it = topItems[idx];
                                final isFolder = it.kind == 'folder';
                                return GestureDetector(
                                  behavior: HitTestBehavior.opaque,
                                  onSecondaryTapDown: (details) =>
                                      _showTopBarContextMenu(context, c, ctrl, details.globalPosition, it),
                                  onTap: () {
                                    if (isFolder) {
                                      if (on) {
                                        ctrl.editingHomeFolderId = it.id;
                                        ctrl.setSourceManageOpen(true);
                                      } else {
                                        ctrl.selectHomeFolder(it.id);
                                      }
                                    } else {
                                      ctrl.selectHomeSource(it.id);
                                    }
                                  },
                                  child: MouseRegion(
                                    cursor: SystemMouseCursors.click,
                                    child: Container(
                                      height: 33,
                                      padding: const EdgeInsets.symmetric(horizontal: 12),
                                      alignment: Alignment.center,
                                      child: isFolder
                                          ? Row(
                                              mainAxisSize: MainAxisSize.min,
                                              children: [
                                                Icon(
                                                  _folderIconData(it.icon),
                                                  size: 14,
                                                  color: on ? c.accent : c.secondary,
                                                ),
                                                const SizedBox(width: 5),
                                                Text(
                                                  it.label,
                                                  style: TextStyle(
                                                    color: on ? c.text : c.secondary,
                                                    fontSize: 13.5,
                                                    fontWeight: on ? FontWeight.w800 : FontWeight.w600,
                                                  ),
                                                ),
                                                const SizedBox(width: 5),
                                                Container(
                                                  padding: const EdgeInsets.symmetric(horizontal: 5.5, vertical: 1),
                                                  decoration: BoxDecoration(
                                                    color: on ? c.accent : c.surface,
                                                    borderRadius: BorderRadius.circular(999),
                                                  ),
                                                  child: Text(
                                                    '${it.count}',
                                                    style: IdjFonts.monoStyle(
                                                      color: on ? c.onAccent : c.secondary,
                                                      fontSize: 10.5,
                                                      fontWeight: FontWeight.w800,
                                                    ),
                                                  ),
                                                ),
                                              ],
                                            )
                                          : Text(
                                              it.label,
                                              style: TextStyle(
                                                color: on ? c.text : c.secondary,
                                                fontSize: 13.5,
                                                fontWeight: on ? FontWeight.w800 : FontWeight.w600,
                                              ),
                                            ),
                                    ),
                                  ),
                                );
                              },
                            ),
                          ),
                  ),
                  const SizedBox(width: 6),
                  YMControlSurface(
                    radius: 999,
                    height: 30,
                    focused: hiddenCount > 0,
                    padding: const EdgeInsets.symmetric(horizontal: 10),
                    tooltip: '顶部片源管理：排序、置顶、收起隐藏（滚轮可直接横滑源栏）',
                    onTap: () => ctrl.setSourceManageOpen(true),
                    child: Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Icon(Icons.tune_rounded, size: 13.5, color: hiddenCount > 0 ? c.accent : c.secondary),
                        const SizedBox(width: 4),
                        Text(
                          hiddenCount > 0 ? '管理 ($hiddenCount隐)' : '管理',
                          style: TextStyle(
                            color: hiddenCount > 0 ? c.accent : c.secondary,
                            fontSize: 12,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(width: 10),
                ] else
                  const Spacer(),

                // Unified Right Controls (YMControlSurface — zero discordant glass pills!)
                if (!inPlayer) ...[
                  if (ctrl.floatingVideoActive) ...[
                    YMControlSurface(
                      radius: 999,
                      height: 34,
                      focused: true,
                      padding: const EdgeInsets.symmetric(horizontal: 12),
                      tooltip: '独立悬浮窗播放中 — 点击无缝回到主窗口',
                      onTap: ctrl.restoreFloatingVideoToMain,
                      child: Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Icon(Icons.picture_in_picture_alt_rounded, size: 15, color: c.accent),
                          const SizedBox(width: 6),
                          ConstrainedBox(
                            constraints: const BoxConstraints(maxWidth: 160),
                            child: Text(
                              '悬浮窗 · ${ctrl.activeDetail?.title ?? ctrl.activeLiveChannelTitle ?? "播放中"}',
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(color: c.accent, fontSize: 12.5, fontWeight: FontWeight.w700),
                            ),
                          ),
                          const SizedBox(width: 6),
                          Text('回主窗', style: TextStyle(color: c.secondary, fontSize: 11.5)),
                        ],
                      ),
                    ),
                    const SizedBox(width: 6),
                    YMControlSurface(
                      circle: true,
                      width: 32,
                      height: 32,
                      tooltip: '关闭独立悬浮窗',
                      onTap: ctrl.closeFloatingVideo,
                      child: Icon(Icons.close_rounded, size: 15, color: c.secondary),
                    ),
                    const SizedBox(width: 8),
                  ] else if (ctrl.hasActiveVideo) ...[
                    YMControlSurface(
                      radius: 999,
                      height: 34,
                      padding: const EdgeInsets.symmetric(horizontal: 12),
                      tooltip: '回到正在播放的画面',
                      onTap: () => ctrl.setTab(NavTab.player),
                      child: Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Icon(Icons.play_circle_outline_rounded, size: 15, color: c.accent),
                          const SizedBox(width: 5),
                          Text(
                            '继续播放',
                            style: TextStyle(color: c.text, fontSize: 12.5, fontWeight: FontWeight.w600),
                          ),
                        ],
                      ),
                    ),
                    const SizedBox(width: 8),
                  ],
                  YMControlSurface(
                    radius: 999,
                    height: 34,
                    width: 196,
                    padding: const EdgeInsets.symmetric(horizontal: 12),
                    onTap: () {
                      _cmdOpenedByKeyboard = false;
                      ctrl.ensureHotSearchLoaded();
                      ctrl.setCommandPalette(true);
                    },
                    child: Row(
                      children: [
                        YMTabIcon(glyph: YMTabGlyph.search, size: 14, colorOverride: c.secondary),
                        const SizedBox(width: 8),
                        Expanded(
                          child: Text('搜索剧集、歌曲', style: TextStyle(color: c.tertiary, fontSize: 12.5)),
                        ),
                        Text(
                          Platform.isMacOS ? '⌘K' : 'Ctrl+K',
                          style: IdjFonts.monoStyle(color: c.secondary, fontSize: 10.5),
                        ),
                      ],
                    ),
                  ),
                  const SizedBox(width: 8),
                  YMControlSurface(
                    circle: true,
                    width: 34,
                    height: 34,
                    tooltip: c.dark ? '切到暖纸昼光' : '切到深黑曜石',
                    onTap: () => ctrl.toggleTheme(
                      currentPlatformBrightness: MediaQuery.platformBrightnessOf(context),
                    ),
                    child: Icon(
                      c.dark ? Icons.wb_sunny_outlined : Icons.dark_mode_outlined,
                      size: 16,
                      color: c.text,
                    ),
                  ),
                ],
                if (!Platform.isMacOS) ...[
                  const SizedBox(width: 10),
                  Container(width: 1, height: 18, color: c.hairline),
                  const SizedBox(width: 6),
                  WindowCaptionButtons(ctrl: ctrl),
                ],
              ],
            ),
          ),
        ],
      ),
    );
  }

  YMTabGlyph _railGlyphFor(NavTab tab) => switch (tab) {
    NavTab.home => YMTabGlyph.home,
    NavTab.discover => YMTabGlyph.discover,
    NavTab.tvbox => YMTabGlyph.tvbox,
    NavTab.comic => YMTabGlyph.comic,
    NavTab.novel => YMTabGlyph.novel,
    NavTab.music => YMTabGlyph.music,
    NavTab.telegram => YMTabGlyph.telegram,
    NavTab.plugins => YMTabGlyph.profile,
    NavTab.player => YMTabGlyph.home,
  };

  Widget _buildFloatingRail(IdjColors c, AppController ctrl) {
    final orderedTabs = ctrl.orderedVisibleNavTabs();
    final items = <(NavTab, YMTabGlyph, String)>[
      for (final tab in orderedTabs) (tab, _railGlyphFor(tab), ctrl.navTabLabel(tab)),
    ];
    final expanded = ctrl.railExpanded;
    final selectedIdx = items.indexWhere((it) => it.$1 == ctrl.activeTab);
    return YMDockSurface(
      radius: 28,
      padding: const EdgeInsets.symmetric(vertical: 8, horizontal: 6),
      child: SizedBox(
        width: expanded ? 168 : 48,
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            IdjSlidingCapsuleRail(
              itemCount: items.length,
              selectedIndex: selectedIdx,
              expanded: expanded,
              capsuleColor: c.text.withValues(alpha: 0.11),
              capsuleBorderColor: c.accentLine.withValues(alpha: 0.32),
              itemBuilder: (idx, active) {
                final it = items[idx];
                return MouseRegion(
                  cursor: SystemMouseCursors.click,
                  child: Tooltip(
                    message: expanded ? '' : it.$3,
                    child: GestureDetector(
                      behavior: HitTestBehavior.opaque,
                      onTap: () => ctrl.setTab(it.$1),
                      child: Container(
                        height: 42,
                        padding: EdgeInsets.symmetric(horizontal: expanded ? 12 : 0),
                        child: Row(
                          mainAxisAlignment: expanded ? MainAxisAlignment.start : MainAxisAlignment.center,
                          children: [
                            YMTabIcon(glyph: it.$2, size: 20, active: active),
                            if (expanded) ...[
                              const SizedBox(width: 11),
                              Expanded(
                                child: Text(
                                  it.$3,
                                  maxLines: 1,
                                  overflow: TextOverflow.ellipsis,
                                  style: TextStyle(
                                    color: active ? c.accent : c.text,
                                    fontSize: 13.5,
                                    fontWeight: active ? FontWeight.w700 : FontWeight.w500,
                                  ),
                                ),
                              ),
                            ],
                          ],
                        ),
                      ),
                    ),
                  ),
                );
              },
            ),
            const SizedBox(height: 6),
            Divider(color: c.hairline, height: 1, indent: 8, endIndent: 8),
            const SizedBox(height: 6),
            MouseRegion(
              cursor: SystemMouseCursors.click,
              child: GestureDetector(
                onTap: ctrl.toggleRailExpanded,
                child: SizedBox(
                  height: 32,
                  child: Icon(
                    expanded ? Icons.chevron_left_rounded : Icons.chevron_right_rounded,
                    color: c.secondary,
                    size: 18,
                  ),
                ),
              ),
            ),
          ],
        ),
      ),
    );
  }

  Widget _buildDraggableMiniMusicDock(IdjColors c, AppController ctrl, Size bounds) {
    final t = ctrl.currentTrack!;
    final autoCompact = ctrl.activeTab == NavTab.comic;
    final collapsed = _miniBarManualCollapsed || autoCompact;
    final dockW = collapsed ? 54.0 : 452.0;
    final dockH = collapsed ? 54.0 : 60.0;
    final maxX = (bounds.width - dockW - 16).clamp(16.0, bounds.width);
    final maxY = (bounds.height - dockH - 14).clamp(56.0, bounds.height);
    final raw = _miniBarOffset ?? Offset(maxX - 8, maxY - 2);
    final left = raw.dx.clamp(16.0, maxX);
    final top = raw.dy.clamp(56.0, maxY);
    final avatarCachePx = (54 * MediaQuery.devicePixelRatioOf(context)).round();

    return Positioned(
      left: left,
      top: top,
      child: GestureDetector(
        onPanUpdate: (details) {
          _rebuild(() {
            final cur = _miniBarOffset ?? Offset(left, top);
            _miniBarOffset = Offset(
              (cur.dx + details.delta.dx).clamp(16.0, maxX),
              (cur.dy + details.delta.dy).clamp(56.0, maxY),
            );
          });
        },
        child: AnimatedSwitcher(
          duration: const Duration(milliseconds: 200),
          switchInCurve: Curves.easeOutCubic,
          child: collapsed
              ? Tooltip(
                  key: const ValueKey('mini_collapsed'),
                  message: '${t.title} · 拖动移动位置 / 点击展开音乐条 / 双击打开全屏播放',
                  child: MouseRegion(
                    cursor: SystemMouseCursors.grab,
                    child: GestureDetector(
                      onTap: () {
                        if (autoCompact) {
                          ctrl.setMusicNowPlayingOpen(true);
                        } else {
                          _rebuild(() => _miniBarManualCollapsed = false);
                        }
                      },
                      onDoubleTap: () => ctrl.setMusicNowPlayingOpen(true),
                      child: Container(
                        width: 54,
                        height: 54,
                        padding: const EdgeInsets.all(3),
                        decoration: BoxDecoration(
                          color: c.dockBg,
                          shape: BoxShape.circle,
                          border: Border.all(
                            color: ctrl.musicPlaying ? c.accent : c.hairline,
                            width: ctrl.musicPlaying ? 1.8 : 1.0,
                          ),
                          boxShadow: [
                            BoxShadow(
                              color: Colors.black.withValues(alpha: 0.34),
                              blurRadius: 16,
                              offset: const Offset(0, 6),
                            ),
                          ],
                        ),
                        child: Stack(
                          fit: StackFit.expand,
                          children: [
                            ClipOval(
                              child: t.cover.isNotEmpty
                                  ? Image.network(
                                      t.cover,
                                      cacheWidth: avatarCachePx,
                                      cacheHeight: avatarCachePx,
                                      fit: BoxFit.cover,
                                      gaplessPlayback: true,
                                      errorBuilder: (_, _, _) => Container(
                                        color: c.surface,
                                        child: Icon(Icons.music_note_rounded, color: c.accent, size: 22),
                                      ),
                                    )
                                  : Container(
                                      color: c.surface,
                                      child: Icon(Icons.music_note_rounded, color: c.accent, size: 22),
                                    ),
                            ),
                            Align(
                              alignment: Alignment.bottomRight,
                              child: Container(
                                width: 18,
                                height: 18,
                                decoration: BoxDecoration(color: c.accent, shape: BoxShape.circle),
                                child: Icon(
                                  ctrl.musicPlaying ? Icons.graphic_eq_rounded : Icons.play_arrow_rounded,
                                  color: c.onAccent,
                                  size: 12,
                                ),
                              ),
                            ),
                          ],
                        ),
                      ),
                    ),
                  ),
                )
              : CodaDesktopMiniPlayerPill(
                  key: const ValueKey('mini_expanded'),
                  colors: c,
                  ctrl: ctrl,
                  track: t,
                  onExpand: () => ctrl.setMusicNowPlayingOpen(true),
                  onCollapse: () => _rebuild(() => _miniBarManualCollapsed = true),
                ),
        ),
      ),
    );
  }

  IconData _folderIconData(String icon) => switch (icon) {
    'bolt' => Icons.bolt_rounded,
    'film' => Icons.movie_rounded,
    'live' => Icons.live_tv_rounded,
    'server' => Icons.dns_rounded,
    'sparkles' => Icons.auto_awesome_rounded,
    _ => Icons.folder_rounded,
  };

  Future<void> _showTopBarContextMenu(
    BuildContext context,
    IdjColors c,
    AppController ctrl,
    Offset pos,
    ({String kind, String id, String label, int count, String icon, List<(String, String, String)> members}) item,
  ) async {
    final isFolder = item.kind == 'folder';
    final folders = ctrl.settings.homeFolders;
    final res = await showIdjCornerMenu<String>(
      context: context,
      globalPosition: Offset(pos.dx, pos.dy + 6),
      backgroundColor: c.elevated,
      borderColor: c.hairline,
      entries: isFolder
          ? <IdjCornerMenuEntry<String>>[
              IdjCornerMenuEntry(
                value: 'edit_folder',
                child: Row(
                  children: [
                    Icon(Icons.edit_note_rounded, size: 17, color: c.secondary),
                    const SizedBox(width: 9),
                    Text('编辑文件夹', style: TextStyle(color: c.text, fontSize: 13)),
                  ],
                ),
              ),
              IdjCornerMenuEntry(
                value: 'edit_folder',
                child: Row(
                  children: [
                    Icon(Icons.add_circle_outline_rounded, size: 16, color: c.secondary),
                    const SizedBox(width: 9),
                    Text('添加 / 移出片源', style: TextStyle(color: c.text, fontSize: 13)),
                  ],
                ),
              ),
              IdjCornerMenuEntry(
                value: 'search_folder',
                child: Row(
                  children: [
                    Icon(Icons.search_rounded, size: 16, color: c.accent),
                    const SizedBox(width: 9),
                    Text('仅在此文件夹搜剧', style: TextStyle(color: c.text, fontSize: 13)),
                  ],
                ),
              ),
              IdjCornerMenuEntry(
                value: 'disable_folder',
                child: Row(
                  children: [
                    Icon(Icons.pause_circle_outline_rounded, size: 16, color: c.secondary),
                    const SizedBox(width: 9),
                    Text('整组停用片源', style: TextStyle(color: c.text, fontSize: 13)),
                  ],
                ),
              ),
              IdjCornerMenuEntry(
                value: 'pin_top',
                child: Row(
                  children: [
                    Icon(Icons.push_pin_outlined, size: 16, color: c.secondary),
                    const SizedBox(width: 9),
                    Text('置顶此文件夹', style: TextStyle(color: c.text, fontSize: 13)),
                  ],
                ),
              ),
              const IdjCornerMenuEntry.divider(),
              const IdjCornerMenuEntry(
                value: 'dissolve_folder',
                child: Row(
                  children: [
                    Icon(Icons.delete_outline_rounded, size: 16, color: Color(0xFFFF453A)),
                    SizedBox(width: 9),
                    Text(
                      '解散文件夹',
                      style: TextStyle(color: Color(0xFFFF453A), fontSize: 13, fontWeight: FontWeight.w600),
                    ),
                  ],
                ),
              ),
            ]
          : <IdjCornerMenuEntry<String>>[
              IdjCornerMenuEntry(
                value: 'pin_top',
                child: Row(
                  children: [
                    Icon(Icons.push_pin_outlined, size: 16, color: c.secondary),
                    const SizedBox(width: 9),
                    Text('置顶到最前', style: TextStyle(color: c.text, fontSize: 13)),
                  ],
                ),
              ),
              ...folders.map(
                (f) => IdjCornerMenuEntry(
                  value: 'move_to:${f.id}',
                  child: Row(
                    children: [
                      Icon(Icons.folder_outlined, size: 16, color: c.accent),
                      const SizedBox(width: 9),
                      Expanded(
                        child: Text(
                          '加入「${f.name}」(${f.sourceKeys.length})',
                          style: TextStyle(color: c.text, fontSize: 12.8),
                        ),
                      ),
                    ],
                  ),
                ),
              ),
              IdjCornerMenuEntry(
                value: 'new_folder_with_src',
                child: Row(
                  children: [
                    Icon(Icons.create_new_folder_outlined, size: 16, color: c.accent),
                    const SizedBox(width: 9),
                    Text(
                      '新建文件夹并移入…',
                      style: TextStyle(color: c.accent, fontSize: 13, fontWeight: FontWeight.w600),
                    ),
                  ],
                ),
              ),
              IdjCornerMenuEntry(
                value: 'rename_alias',
                child: Row(
                  children: [
                    Icon(Icons.edit_outlined, size: 16, color: c.secondary),
                    const SizedBox(width: 9),
                    Text('修改顶栏短别名', style: TextStyle(color: c.text, fontSize: 13)),
                  ],
                ),
              ),
              IdjCornerMenuEntry(
                value: 'fold_src',
                child: Row(
                  children: [
                    Icon(Icons.visibility_off_outlined, size: 16, color: c.secondary),
                    const SizedBox(width: 9),
                    Text('仅从顶栏收起 (保留搜剧)', style: TextStyle(color: c.text, fontSize: 13)),
                  ],
                ),
              ),
              const IdjCornerMenuEntry.divider(),
              const IdjCornerMenuEntry(
                value: 'disable_src',
                child: Row(
                  children: [
                    Icon(Icons.pause_circle_outline_rounded, size: 16, color: Color(0xFFFF453A)),
                    SizedBox(width: 9),
                    Text(
                      '停用该片源',
                      style: TextStyle(color: Color(0xFFFF453A), fontSize: 13, fontWeight: FontWeight.w600),
                    ),
                  ],
                ),
              ),
            ],
    );

    if (res == null || !context.mounted) return;
    if (res == 'edit_folder') {
      ctrl.editingHomeFolderId = item.id;
      ctrl.setSourceManageOpen(true);
    } else if (res == 'search_folder') {
      ctrl.setSearchPluginFilter('folder:${item.id}');
      ctrl.setCommandPalette(true);
    } else if (res == 'disable_folder') {
      await ctrl.disableFolderSourcesBatch(item.id);
    } else if (res == 'pin_top') {
      await ctrl.pinTopBarToken(isFolder ? 'folder:${item.id}' : item.id);
    } else if (res == 'dissolve_folder') {
      await ctrl.dissolveHomeFolder(item.id);
      ctrl.showToast('已解散「${item.label}」，片源已放回顶栏');
    } else if (res.startsWith('move_to:')) {
      final fid = res.substring('move_to:'.length);
      await ctrl.moveSourceToHomeFolder(item.id, fid);
      ctrl.showToast('已移入文件夹');
    } else if (res == 'new_folder_with_src') {
      final created = await ctrl.createHomeFolder(name: '精选分组', sourceIds: [item.id]);
      ctrl.editingHomeFolderId = created.id;
      ctrl.setSourceManageOpen(true);
    } else if (res == 'rename_alias') {
      _promptRenameAlias(context, c, ctrl, item.id, item.label);
    } else if (res == 'fold_src') {
      await ctrl.setHomeSourceHidden(item.id, true);
      ctrl.showToast('已从顶栏收起「${item.label}」（全局搜索仍可用）');
    } else if (res == 'disable_src') {
      await ctrl.disableSourceById(item.id);
    }
  }

  Future<void> _promptRenameAlias(
    BuildContext context,
    IdjColors c,
    AppController ctrl,
    String sourceId,
    String currentLabel,
  ) async {
    final textCtrl = TextEditingController(text: ctrl.settings.homeAliases[sourceId] ?? currentLabel);
    await showDialog<void>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: c.elevated,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(18),
          side: BorderSide(color: c.hairline),
        ),
        title: Text(
          '修改顶栏短别名',
          style: TextStyle(color: c.text, fontSize: 16, fontWeight: FontWeight.w800),
        ),
        content: SizedBox(
          width: 340,
          child: YMTextField(controller: textCtrl, placeholder: '输入短别名（留空恢复原名）…', leadingIcon: Icons.edit_outlined),
        ),
        actions: [
          TextButton(
            onPressed: () {
              ctrl.setHomeSourceAlias(sourceId, null);
              Navigator.of(ctx).pop();
            },
            child: Text('恢复原名', style: TextStyle(color: c.secondary)),
          ),
          TextButton(
            onPressed: () {
              ctrl.setHomeSourceAlias(sourceId, textCtrl.text);
              Navigator.of(ctx).pop();
            },
            child: Text(
              '保存',
              style: TextStyle(color: c.accent, fontWeight: FontWeight.w700),
            ),
          ),
        ],
      ),
    );
  }
}
