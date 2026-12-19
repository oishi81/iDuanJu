part of '../plugins_screen.dart';

extension _PluginsScreenWorkbenchExt on _PluginsScreenState {
  // ==================== 1. 插件与订阅 (Scheme B: 频道折叠工作台) ====================

  String _bucketKeyFor(String type) => switch (type) {
    'shortdrama' => 'shortdrama',
    'novel' => 'novel',
    'comic' => 'comic',
    'music' => 'music',
    'video' => 'video',
    'live' => 'live',
    _ => 'other',
  };

  (String label, IconData icon, Color tint) _bucketMeta(IdjColors c, String key) => switch (key) {
    'shortdrama' => ('短剧', Icons.bolt_rounded, c.accent),
    'novel' => ('小说', Icons.menu_book_rounded, c.dark ? const Color(0xFF60A5FA) : const Color(0xFF2563EB)),
    'comic' => ('漫画', Icons.auto_stories_rounded, c.dark ? const Color(0xFFA78BFA) : const Color(0xFF7C3AED)),
    'music' => ('音乐', Icons.music_note_rounded, c.favorite),
    'video' => ('长视频', Icons.movie_rounded, c.accentWarm),
    'live' => ('直播', Icons.live_tv_rounded, c.danger),
    _ => ('其他', Icons.extension_rounded, c.secondary),
  };

  bool _isBucketCollapsed(String key, int count) {
    if (_pluginSearch.trim().isNotEmpty || _pluginFilter != 'all') return false;
    if (_collapsedBuckets.contains(key)) return true;
    if (count > 8 && !_autoCollapsedBuckets.contains(key)) {
      _autoCollapsedBuckets.add(key);
      _collapsedBuckets.add(key);
      return true;
    }
    return false;
  }

  String _formatRelativeTime(int ms) {
    if (ms <= 0) return '未同步';
    final dt = DateTime.fromMillisecondsSinceEpoch(ms);
    final diff = DateTime.now().difference(dt);
    if (diff.inMinutes < 1) return '刚刚';
    if (diff.inMinutes < 60) return '${diff.inMinutes} 分钟前';
    if (diff.inHours < 24) return '${diff.inHours} 小时前';
    if (diff.inDays < 7) return '${diff.inDays} 天前';
    return '${dt.month.toString().padLeft(2, '0')}-${dt.day.toString().padLeft(2, '0')}';
  }

  Future<bool> _confirmDangerDialog({
    required IdjColors c,
    required String title,
    required String message,
    String confirmLabel = '确认卸载',
  }) async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: c.surface,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(18),
          side: BorderSide(color: c.hairline),
        ),
        title: Text(
          title,
          style: TextStyle(color: c.text, fontSize: 16, fontWeight: FontWeight.w800),
        ),
        content: Text(message, style: TextStyle(color: c.secondary, fontSize: 13.5, height: 1.5)),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(false),
            child: Text('取消', style: TextStyle(color: c.secondary)),
          ),
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(true),
            child: Text(
              confirmLabel,
              style: TextStyle(color: c.danger, fontWeight: FontWeight.w700),
            ),
          ),
        ],
      ),
    );
    return ok == true;
  }

  Widget _buildPluginsAndSubscriptions(IdjColors c, AppController ctrl) {
    final activeMode = _pluginMode == 1 ? 1 : 0;
    final showCmsTab = ctrl.settings.enableMaccms || ctrl.maccmsSites.isNotEmpty;
    final activeMode = (!showCmsTab && _pluginMode == 2) ? 0 : _pluginMode;

    final totalPlugins = ctrl.plugins.length;
    final enabledPlugins = ctrl.plugins.where((p) => p.enabled).length;
    final brokenPlugins = ctrl.plugins.where((p) => (p.lastError ?? '').trim().isNotEmpty).length;
    final totalSubPlugins = ctrl.subscriptions.fold<int>(0, (acc, s) => acc + s.pluginCount);

    // Prune stale selections when plugins were removed
    final installedIds = ctrl.plugins.map((e) => e.id).toSet();
    _selectedIds.removeWhere((id) => !installedIds.contains(id));

    return Stack(
      children: [
        Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            // 1. 3-Card Health Overview Strip
            Row(
              children: [
                Expanded(
                  child: _buildHealthCard(
                    c,
                    label: '已启用 / 总计',
                    value: '$enabledPlugins',
                    suffix: ' / $totalPlugins',
                    sub: totalPlugins == 0 ? '零内置空壳 · 点击右上角导入' : '覆盖 ${_countActiveBuckets(ctrl.plugins)} 个内容频道',
                    dotColor: enabledPlugins > 0 ? c.ok : c.tertiary,
                    active: activeMode == 0 && _pluginFilter == 'enabled',
                    onTap: () => _rebuild(() {
                      _pluginMode = 0;
                      _pluginFilter = _pluginFilter == 'enabled' ? 'all' : 'enabled';
                    }),
                  ),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: _buildHealthCard(
                    c,
                    label: '运行异常',
                    value: '$brokenPlugins',
                    suffix: brokenPlugins == 0 ? '' : ' 个',
                    sub: brokenPlugins == 0 ? '所有已测试插件健康正常' : '点击立即定位异常插件',
                    dotColor: brokenPlugins > 0 ? c.danger : c.ok,
                    valueColor: brokenPlugins > 0 ? c.danger : c.text,
                    active: activeMode == 0 && _pluginFilter == 'broken',
                    onTap: () => _rebuild(() {
                      _pluginMode = 0;
                      _pluginFilter = _pluginFilter == 'broken' ? 'all' : 'broken';
                    }),
                  ),
                ),
                const SizedBox(width: 10),
                Expanded(
                  child: _buildHealthCard(
                    c,
                    label: '插件订阅源',
                    value: '${ctrl.subscriptions.length}',
                    suffix: ' 个',
                    sub: ctrl.subscriptions.isEmpty ? '支持 subscription.json 自动同步' : '累计关联 $totalSubPlugins 个插件包',
                    dotColor: ctrl.subscriptions.isNotEmpty ? c.accent : c.tertiary,
                    active: activeMode == 1,
                    onTap: () => _rebuild(() {
                      _pluginMode = 1;
                      _batchMode = false;
                      _selectedIds.clear();
                    }),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 12),

            // 2. Mode Switcher + Compact Workbench Actions
            Row(
              children: [
                Container(
                  padding: const EdgeInsets.all(3),
                  decoration: BoxDecoration(
                    color: c.surface,
                    borderRadius: BorderRadius.circular(12),
                    border: Border.all(color: c.hairline),
                  ),
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      _buildModePill(
                        c,
                        '频道工作台',
                        count: totalPlugins,
                        active: activeMode == 0,
                        onTap: () {
                          _rebuild(() => _pluginMode = 0);
                        },
                      ),
                      _buildModePill(
                        c,
                        '订阅源',
                        count: ctrl.subscriptions.length,
                        active: activeMode == 1,
                        onTap: () {
                          _rebuild(() {
                            _pluginMode = 1;
                            _batchMode = false;
                            _selectedIds.clear();
                          });
                        },
                      ),
                      if (showCmsTab)
                        _buildModePill(
                          c,
                          '采集站',
                          count: ctrl.maccmsSites.length,
                          active: activeMode == 2,
                          onTap: () {
                            _rebuild(() {
                              _pluginMode = 2;
                              _batchMode = false;
                              _selectedIds.clear();
                            });
                          },
                        ),
                    ],
                  ),
                ),
                const Spacer(),
                if (activeMode == 0 && ctrl.plugins.isNotEmpty) ...[
                  if (ctrl.pluginUpdates.isNotEmpty) ...[
                    YMAsyncButton(
                      label: ctrl.updatingAllPlugins ? '更新中…' : '一键更新全部 (${ctrl.pluginUpdates.length})',
                      icon: Icons.system_update_alt_rounded,
                      filled: true,
                      loading: ctrl.updatingAllPlugins,
                      height: 32,
                      padding: const EdgeInsets.symmetric(horizontal: 12),
                      onPressed: ctrl.updateAllPlugins,
                    ),
                    const SizedBox(width: 8),
                  ],
                  YMAsyncButton(
                    label: ctrl.checkingPluginUpdates ? '检查中…' : '检查更新',
                    icon: Icons.update_rounded,
                    loading: ctrl.checkingPluginUpdates,
                    height: 32,
                    padding: const EdgeInsets.symmetric(horizontal: 12),
                    onPressed: () => ctrl.checkPluginUpdates(),
                  ),
                  const SizedBox(width: 8),
                  YMAsyncButton(
                    label: _batchMode ? '完成批量' : '批量管理',
                    icon: _batchMode ? Icons.check_rounded : Icons.checklist_rounded,
                    focused: _batchMode,
                    height: 32,
                    padding: const EdgeInsets.symmetric(horizontal: 12),
                    onPressed: () async {
                      _rebuild(() {
                        _batchMode = !_batchMode;
                        if (!_batchMode) _selectedIds.clear();
                      });
                    },
                  ),
                  const SizedBox(width: 8),
                ],
                if (ctrl.subscriptions.isNotEmpty) ...[
                  YMAsyncButton(
                    label: ctrl.importingSource ? '同步中 ${ctrl.importingElapsedSec}s' : '刷新全部订阅',
                    icon: Icons.refresh_rounded,
                    loading: ctrl.importingSource,
                    height: 32,
                    padding: const EdgeInsets.symmetric(horizontal: 12),
                    onPressed: ctrl.refreshAllSubscriptions,
                  ),
                  const SizedBox(width: 8),
                ],
                YMAsyncButton(
                  label: '粘贴安装',
                  icon: Icons.content_paste_rounded,
                  height: 32,
                  padding: const EdgeInsets.symmetric(horizontal: 12),
                  onPressed: () => _openAddPluginModal(initialTab: 1),
                ),
                if (activeMode == 2 || (ctrl.settings.enableMaccms && activeMode != 1)) ...[
                  const SizedBox(width: 8),
                  YMAsyncButton(
                    label: '添加采集站',
                    icon: Icons.dns_rounded,
                    height: 32,
                    padding: const EdgeInsets.symmetric(horizontal: 12),
                    onPressed: () => _openAddPluginModal(initialTab: 2),
                  ),
                ],
              ],
            ),

            if (ctrl.importingSource) ...[
              const SizedBox(height: 10),
              Container(
                padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                decoration: BoxDecoration(
                  color: c.accentSoft,
                  borderRadius: BorderRadius.circular(10),
                  border: Border.all(color: c.accentLine),
                ),
                child: Row(
                  children: [
                    Icon(Icons.hourglass_top_rounded, size: 14, color: c.accent),
                    const SizedBox(width: 8),
                    Expanded(
                      child: Text(
                        ctrl.importingElapsedSec >= 8
                            ? '${ctrl.importingStatusText}（${ctrl.importingElapsedSec}s · 正在等待远端响应）'
                            : '${ctrl.importingStatusText}（${ctrl.importingElapsedSec}s）',
                        style: TextStyle(color: c.accent, fontSize: 12.5, fontWeight: FontWeight.w600),
                      ),
                    ),
                  ],
                ),
              ),
            ],
            const SizedBox(height: 12),

            // 3. Active Mode Content (Virtualized)
            Expanded(
              child: switch (activeMode) {
                1 => _buildSubscriptionsMode(c, ctrl),
                2 => _buildMacCmsMode(c, ctrl),
                _ => _buildChannelWorkbenchMode(c, ctrl),
              },
            ),
          ],
        ),

        // Floating Bottom Batch Bar (Channel Workbench)
        if (_batchMode && activeMode == 0)
          Positioned(left: 0, right: 0, bottom: 8, child: Center(child: _buildBatchDockBar(c, ctrl))),
      ],
    );
  }

  int _countActiveBuckets(List<InstalledPlugin> plugins) => plugins.map((p) => _bucketKeyFor(p.type)).toSet().length;

  Widget _buildHealthCard(
    IdjColors c, {
    required String label,
    required String value,
    String suffix = '',
    required String sub,
    required Color dotColor,
    Color? valueColor,
    bool active = false,
    required VoidCallback onTap,
  }) {
    return MouseRegion(
      cursor: SystemMouseCursors.click,
      child: GestureDetector(
        onTap: onTap,
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
          decoration: BoxDecoration(
            color: active ? c.accentSoft : c.surface,
            borderRadius: BorderRadius.circular(14),
            border: Border.all(color: active ? c.accentLine : c.hairline),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Container(
                    width: 7,
                    height: 7,
                    decoration: BoxDecoration(color: dotColor, shape: BoxShape.circle),
                  ),
                  const SizedBox(width: 6),
                  Text(
                    label,
                    style: TextStyle(color: c.secondary, fontSize: 11.5, fontWeight: FontWeight.w600),
                  ),
                ],
              ),
              const SizedBox(height: 5),
              Row(
                crossAxisAlignment: CrossAxisAlignment.baseline,
                textBaseline: TextBaseline.alphabetic,
                children: [
                  Text(
                    value,
                    style: TextStyle(
                      color: valueColor ?? c.text,
                      fontSize: 20,
                      fontWeight: FontWeight.w800,
                      fontFamily: IdjFonts.mono,
                      fontFamilyFallback: IdjFonts.monoFallback,
                    ),
                  ),
                  if (suffix.isNotEmpty)
                    Text(
                      suffix,
                      style: TextStyle(
                        color: c.secondary,
                        fontSize: 12.5,
                        fontWeight: FontWeight.w600,
                        fontFamily: IdjFonts.mono,
                        fontFamilyFallback: IdjFonts.monoFallback,
                      ),
                    ),
                ],
              ),
              const SizedBox(height: 2),
              Text(
                sub,
                maxLines: 1,
                overflow: TextOverflow.ellipsis,
                style: TextStyle(color: c.tertiary, fontSize: 11),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildModePill(
    IdjColors c,
    String label, {
    required int count,
    required bool active,
    required VoidCallback onTap,
  }) {
    return MouseRegion(
      cursor: SystemMouseCursors.click,
      child: GestureDetector(
        onTap: onTap,
        child: AnimatedContainer(
          duration: const Duration(milliseconds: 140),
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
          decoration: BoxDecoration(
            color: active ? c.accent : Colors.transparent,
            borderRadius: BorderRadius.circular(9),
          ),
          child: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              Text(
                label,
                style: TextStyle(
                  color: active ? c.onAccent : c.secondary,
                  fontSize: 12.5,
                  fontWeight: active ? FontWeight.w800 : FontWeight.w600,
                ),
              ),
              const SizedBox(width: 5),
              Text(
                '$count',
                style: TextStyle(
                  color: active ? c.onAccent.withValues(alpha: 0.82) : c.tertiary,
                  fontSize: 11.5,
                  fontWeight: FontWeight.w700,
                  fontFamily: IdjFonts.mono,
                  fontFamilyFallback: IdjFonts.monoFallback,
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildFilterChip(
    IdjColors c, {
    required String label,
    required bool active,
    Color? accent,
    required VoidCallback onTap,
  }) {
    final tint = accent ?? c.accent;
    return MouseRegion(
      cursor: SystemMouseCursors.click,
      child: GestureDetector(
        onTap: onTap,
        child: Container(
          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
          decoration: BoxDecoration(
            color: active ? tint.withValues(alpha: 0.18) : c.surface,
            borderRadius: BorderRadius.circular(999),
            border: Border.all(color: active ? tint.withValues(alpha: 0.55) : c.hairline),
          ),
          child: Text(
            label,
            style: TextStyle(
              color: active ? tint : c.secondary,
              fontSize: 12,
              fontWeight: active ? FontWeight.w700 : FontWeight.w500,
            ),
          ),
        ),
      ),
    );
  }

  List<InstalledPlugin> _filteredPlugins(AppController ctrl) {
    final q = _pluginSearch.trim().toLowerCase();
    return ctrl.plugins.where((p) {
      if (_pluginFilter == 'enabled' && !p.enabled) return false;
      if (_pluginFilter == 'disabled' && p.enabled) return false;
      if (_pluginFilter == 'broken' && (p.lastError ?? '').trim().isEmpty) return false;
      if (_pluginFilter == 'updatable' && !ctrl.pluginUpdates.containsKey(p.id)) return false;
      if (_pluginFilter == 'login' && !p.allowsLogin) return false;
      if (_pluginFilter == 'adult' && !p.adult) return false;
      if (q.isNotEmpty) {
        final hay = '${p.name} ${p.id} ${p.author} ${p.description} ${p.typeLabel}'.toLowerCase();
        if (!hay.contains(q)) return false;
      }
      return true;
    }).toList();
  }

  Widget _buildChannelWorkbenchMode(IdjColors c, AppController ctrl) {
    final filtered = _filteredPlugins(ctrl);
    final grouped = <String, List<InstalledPlugin>>{};
    for (final p in filtered) {
      grouped.putIfAbsent(_bucketKeyFor(p.type), () => []).add(p);
    }
    final activeBuckets = _bucketOrder.where((k) => (grouped[k]?.isNotEmpty ?? false)).toList();

    // Flatten headers & expanded rows into a single virtualized list for O(visible) rendering
    final rows = <_WorkbenchItem>[];
    for (final bk in activeBuckets) {
      final list = grouped[bk]!;
      final collapsed = _isBucketCollapsed(bk, list.length);
      rows.add(_WorkbenchItem.header(bucketKey: bk, plugins: list, collapsed: collapsed));
      if (!collapsed) {
        for (int i = 0; i < list.length; i++) {
          rows.add(
            _WorkbenchItem.plugin(bucketKey: bk, plugin: list[i], isFirst: i == 0, isLast: i == list.length - 1),
          );
        }
      }
      rows.add(_WorkbenchItem.spacer());
    }

    final anyCollapsed = activeBuckets.any((k) => _isBucketCollapsed(k, grouped[k]!.length));
    final brokenCount = ctrl.plugins.where((p) => (p.lastError ?? '').trim().isNotEmpty).length;
    final updatableCount = ctrl.plugins.where((p) => ctrl.pluginUpdates.containsKey(p.id)).length;
    final loginCount = ctrl.plugins.where((p) => p.allowsLogin).length;
    final adultCount = ctrl.plugins.where((p) => p.adult).length;
    final disabledCount = ctrl.plugins.where((p) => !p.enabled).length;

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        // Search + Filter Chips + Expand/Collapse Toolbar
        Row(
          children: [
            SizedBox(
              width: 280,
              height: 36,
              child: YMTextField(
                controller: _pluginSearchCtrl,
                placeholder: '搜索插件名、ID、作者或描述…',
                leadingIcon: Icons.search_rounded,
                onChanged: (v) => _rebuild(() => _pluginSearch = v),
              ),
            ),
            if (_pluginSearch.isNotEmpty) ...[
              const SizedBox(width: 6),
              YMAsyncIconButton(
                icon: Icons.close_rounded,
                tooltip: '清空搜索',
                onPressed: () async {
                  _pluginSearchCtrl.clear();
                  _rebuild(() => _pluginSearch = '');
                },
              ),
            ],
            const SizedBox(width: 10),
            Expanded(
              child: SingleChildScrollView(
                scrollDirection: Axis.horizontal,
                child: Row(
                  children: [
                    _buildFilterChip(
                      c,
                      label: '全部 ${ctrl.plugins.length}',
                      active: _pluginFilter == 'all',
                      onTap: () => _rebuild(() => _pluginFilter = 'all'),
                    ),
                    const SizedBox(width: 6),
                    _buildFilterChip(
                      c,
                      label: '已启用',
                      active: _pluginFilter == 'enabled',
                      accent: c.ok,
                      onTap: () => _rebuild(() => _pluginFilter = 'enabled'),
                    ),
                    if (disabledCount > 0) ...[
                      const SizedBox(width: 6),
                      _buildFilterChip(
                        c,
                        label: '已停用 $disabledCount',
                        active: _pluginFilter == 'disabled',
                        onTap: () => _rebuild(() => _pluginFilter = 'disabled'),
                      ),
                    ],
                    if (updatableCount > 0) ...[
                      const SizedBox(width: 6),
                      _buildFilterChip(
                        c,
                        label: '可更新 ($updatableCount)',
                        active: _pluginFilter == 'updatable',
                        accent: c.accent,
                        onTap: () => _rebuild(() => _pluginFilter = 'updatable'),
                      ),
                    ],
                    if (brokenCount > 0) ...[
                      const SizedBox(width: 6),
                      _buildFilterChip(
                        c,
                        label: '异常 $brokenCount',
                        active: _pluginFilter == 'broken',
                        accent: c.danger,
                        onTap: () => _rebuild(() => _pluginFilter = 'broken'),
                      ),
                    ],
                    if (loginCount > 0) ...[
                      const SizedBox(width: 6),
                      _buildFilterChip(
                        c,
                        label: '需登录 $loginCount',
                        active: _pluginFilter == 'login',
                        onTap: () => _rebuild(() => _pluginFilter = 'login'),
                      ),
                    ],
                    if (adultCount > 0) ...[
                      const SizedBox(width: 6),
                      _buildFilterChip(
                        c,
                        label: '18+ $adultCount',
                        active: _pluginFilter == 'adult',
                        accent: c.danger,
                        onTap: () => _rebuild(() => _pluginFilter = 'adult'),
                      ),
                    ],
                  ],
                ),
              ),
            ),
            if (activeBuckets.isNotEmpty && _pluginSearch.trim().isEmpty && _pluginFilter == 'all') ...[
              const SizedBox(width: 8),
              MouseRegion(
                cursor: SystemMouseCursors.click,
                child: GestureDetector(
                  onTap: () {
                    _rebuild(() {
                      if (anyCollapsed) {
                        _collapsedBuckets.clear();
                        _autoCollapsedBuckets.addAll(activeBuckets);
                      } else {
                        _collapsedBuckets.addAll(activeBuckets);
                        _autoCollapsedBuckets.addAll(activeBuckets);
                      }
                    });
                  },
                  child: Container(
                    padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                    decoration: BoxDecoration(
                      color: c.surface,
                      borderRadius: BorderRadius.circular(8),
                      border: Border.all(color: c.hairline),
                    ),
                    child: Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Icon(
                          anyCollapsed ? Icons.unfold_more_rounded : Icons.unfold_less_rounded,
                          size: 14,
                          color: c.secondary,
                        ),
                        const SizedBox(width: 4),
                        Text(
                          anyCollapsed ? '全部展开' : '全部收起',
                          style: TextStyle(color: c.secondary, fontSize: 12, fontWeight: FontWeight.w600),
                        ),
                      ],
                    ),
                  ),
                ),
              ),
            ],
          ],
        ),
        const SizedBox(height: 12),

        // Virtualized Channel Buckets & Plugin Rows
        Expanded(
          child: ctrl.plugins.isEmpty
              ? _buildEmptyCard(
                  c,
                  icon: Icons.extension_rounded,
                  title: '当前为零内置空壳状态',
                  subtitle: '点击右上角「添加插件 / 订阅」，或直接将 .idjplugin / .idjbackup 文件拖入窗口即可安装。',
                  actionLabel: '添加链接 / 订阅',
                  onAction: () => _openAddPluginModal(initialTab: 0),
                )
              : rows.isEmpty
              ? _buildEmptyCard(
                  c,
                  icon: Icons.filter_list_off_rounded,
                  title: '没有匹配的插件',
                  subtitle: '尝试更换关键词或清除当前筛选条件。',
                  actionLabel: '重置筛选',
                  onAction: () async {
                    _pluginSearchCtrl.clear();
                    _rebuild(() {
                      _pluginSearch = '';
                      _pluginFilter = 'all';
                    });
                  },
                )
              : ListView.builder(
                  padding: EdgeInsets.only(bottom: _batchMode ? 96 : 64),
                  itemCount: rows.length,
                  itemBuilder: (context, index) {
                    final item = rows[index];
                    if (item.isSpacer) return const SizedBox(height: 10);
                    if (item.isHeader) {
                      return _buildBucketHeader(
                        c,
                        ctrl,
                        bucketKey: item.bucketKey!,
                        plugins: item.bucketPlugins!,
                        collapsed: item.collapsed,
                      );
                    }
                    return IdjReorderMotionItem(
                      key: ValueKey('pwb_${item.plugin!.id}'),
                      index: index,
                      child: _buildWorkbenchPluginRow(c, ctrl, item.plugin!, isLast: item.isLast),
                    );
                  },
                ),
        ),
      ],
    );
  }

  Widget _buildBucketHeader(
    IdjColors c,
    AppController ctrl, {
    required String bucketKey,
    required List<InstalledPlugin> plugins,
    required bool collapsed,
  }) {
    final (label, icon, tint) = _bucketMeta(c, bucketKey);
    final enabledCount = plugins.where((p) => p.enabled).length;
    final brokenCount = plugins.where((p) => (p.lastError ?? '').trim().isNotEmpty).length;
    final allEnabled = enabledCount == plugins.length;
    final ids = plugins.map((p) => p.id).toList();
    final selectedInBucket = ids.where(_selectedIds.contains).length;

    return Container(
      decoration: BoxDecoration(
        color: c.surface,
        borderRadius: collapsed ? BorderRadius.circular(14) : const BorderRadius.vertical(top: Radius.circular(14)),
        border: Border.all(color: c.hairline),
      ),
      child: Material(
        color: Colors.transparent,
        child: InkWell(
          borderRadius: collapsed ? BorderRadius.circular(14) : const BorderRadius.vertical(top: Radius.circular(14)),
          onTap: () {
            if (_pluginSearch.trim().isNotEmpty || _pluginFilter != 'all') return;
            _rebuild(() {
              _autoCollapsedBuckets.add(bucketKey);
              if (collapsed) {
                _collapsedBuckets.remove(bucketKey);
              } else {
                _collapsedBuckets.add(bucketKey);
              }
            });
          },
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
            child: Row(
              children: [
                Icon(collapsed ? Icons.chevron_right_rounded : Icons.expand_more_rounded, size: 18, color: c.secondary),
                const SizedBox(width: 6),
                Container(
                  width: 28,
                  height: 28,
                  decoration: BoxDecoration(
                    color: tint.withValues(alpha: 0.16),
                    borderRadius: BorderRadius.circular(8),
                  ),
                  child: Icon(icon, size: 15, color: tint),
                ),
                const SizedBox(width: 10),
                Text(
                  label,
                  style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w800),
                ),
                const SizedBox(width: 8),
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 2),
                  decoration: BoxDecoration(color: c.elevated, borderRadius: BorderRadius.circular(999)),
                  child: Text(
                    '$enabledCount / ${plugins.length}',
                    style: TextStyle(
                      color: c.secondary,
                      fontSize: 11,
                      fontWeight: FontWeight.w700,
                      fontFamily: IdjFonts.mono,
                      fontFamilyFallback: IdjFonts.monoFallback,
                    ),
                  ),
                ),
                if (brokenCount > 0) ...[
                  const SizedBox(width: 6),
                  Container(
                    padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 2),
                    decoration: BoxDecoration(
                      color: c.danger.withValues(alpha: 0.15),
                      borderRadius: BorderRadius.circular(999),
                    ),
                    child: Text(
                      '$brokenCount 异常',
                      style: TextStyle(color: c.danger, fontSize: 10.5, fontWeight: FontWeight.w700),
                    ),
                  ),
                ],
                const Spacer(),
                if (_batchMode)
                  TextButton(
                    style: TextButton.styleFrom(
                      padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                      minimumSize: Size.zero,
                      tapTargetSize: MaterialTapTargetSize.shrinkWrap,
                    ),
                    onPressed: () {
                      _rebuild(() {
                        if (selectedInBucket == ids.length) {
                          _selectedIds.removeAll(ids);
                        } else {
                          _selectedIds.addAll(ids);
                        }
                      });
                    },
                    child: Text(
                      selectedInBucket == ids.length ? '取消本组' : '全选本组',
                      style: TextStyle(color: c.accent, fontSize: 12, fontWeight: FontWeight.w700),
                    ),
                  )
                else
                  MouseRegion(
                    cursor: SystemMouseCursors.click,
                    child: GestureDetector(
                      onTap: () => ctrl.togglePluginsBatch(ids, !allEnabled),
                      child: Container(
                        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 4),
                        decoration: BoxDecoration(
                          color: allEnabled ? c.elevated : tint.withValues(alpha: 0.15),
                          borderRadius: BorderRadius.circular(999),
                          border: Border.all(color: allEnabled ? c.hairline : tint.withValues(alpha: 0.45)),
                        ),
                        child: Text(
                          allEnabled ? '全停' : '全开',
                          style: TextStyle(
                            color: allEnabled ? c.secondary : tint,
                            fontSize: 11.5,
                            fontWeight: FontWeight.w700,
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

  Widget _buildWorkbenchPluginRow(IdjColors c, AppController ctrl, InstalledPlugin pl, {required bool isLast}) {
    final hiddenByAdult = pl.adult && !ctrl.settings.showAdult;
    final hasError = (pl.lastError ?? '').trim().isNotEmpty;
    final prof = ctrl.accountProfiles[pl.id];
    final pendingUpdate = ctrl.pluginUpdates[pl.id];
    final selected = _selectedIds.contains(pl.id);
    final dotColor = hasError ? c.danger : (pl.enabled && !hiddenByAdult ? c.ok : c.tertiary);

    return Container(
      decoration: BoxDecoration(
        color: selected ? c.accentSoft : c.surface.withValues(alpha: 0.65),
        borderRadius: isLast ? const BorderRadius.vertical(bottom: Radius.circular(14)) : BorderRadius.zero,
        border: Border(
          left: BorderSide(color: c.hairline),
          right: BorderSide(color: c.hairline),
          bottom: BorderSide(color: c.hairline),
        ),
      ),
      child: Material(
        color: Colors.transparent,
        child: InkWell(
          borderRadius: isLast ? const BorderRadius.vertical(bottom: Radius.circular(14)) : BorderRadius.zero,
          onTap: () async {
            if (_batchMode) {
              _rebuild(() {
                if (selected) {
                  _selectedIds.remove(pl.id);
                } else {
                  _selectedIds.add(pl.id);
                }
              });
              return;
            }
            await showDialog(
              context: context,
              builder: (_) => PluginConfigDialog(ctrl: ctrl, pluginId: pl.id),
            );
          },
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 10),
            child: Row(
              children: [
                if (_batchMode) ...[
                  Icon(
                    selected ? Icons.check_circle_rounded : Icons.radio_button_unchecked_rounded,
                    size: 19,
                    color: selected ? c.accent : c.tertiary,
                  ),
                  const SizedBox(width: 12),
                ] else ...[
                  Container(
                    width: 8,
                    height: 8,
                    decoration: BoxDecoration(color: dotColor, shape: BoxShape.circle),
                  ),
                  const SizedBox(width: 12),
                ],
                Expanded(
                  child: Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Row(
                        children: [
                          Flexible(
                            child: Text(
                              pl.name,
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(
                                color: pl.enabled ? c.text : c.secondary,
                                fontSize: 13.5,
                                fontWeight: FontWeight.w700,
                              ),
                            ),
                          ),
                          const SizedBox(width: 8),
                          Text('v${pl.version}', style: IdjFonts.monoStyle(color: c.tertiary, fontSize: 11)),
                          if (pl.lastLatencyMs != null) ...[
                            const SizedBox(width: 6),
                            Text(
                              '${pl.lastLatencyMs}ms',
                              style: IdjFonts.monoStyle(
                                color: pl.lastLatencyMs! > 2500 ? c.accentWarm : c.ok,
                                fontSize: 11,
                              ),
                            ),
                          ],
                          if (prof != null) ...[
                            const SizedBox(width: 6),
                            _buildMiniTag(c, '已登录 · ${prof.nickname}', color: c.ok),
                          ] else if (pl.allowsLogin) ...[
                            const SizedBox(width: 6),
                            _buildMiniTag(c, '需登录', color: c.secondary),
                          ],
                          if (hasError) ...[const SizedBox(width: 6), _buildMiniTag(c, '异常', color: c.danger)],
                          if (pendingUpdate != null) ...[
                            const SizedBox(width: 6),
                            _buildMiniTag(c, '可更新 v${pendingUpdate.latestVersion}', color: c.accent),
                          ],
                          if (pl.adult) ...[
                            const SizedBox(width: 6),
                            _buildMiniTag(c, hiddenByAdult ? '18+ 已隐藏' : '18+', color: c.danger),
                          ],
                        ],
                      ),
                      const SizedBox(height: 2),
                      Text(
                        hasError
                            ? '错误：${pl.lastError}'
                            : (pl.description.isNotEmpty ? '${pl.id}  ·  ${pl.description}' : pl.id),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(
                          color: hasError ? c.danger : c.tertiary,
                          fontSize: 11.5,
                          fontFamily: hasError ? null : IdjFonts.mono,
                          fontFamilyFallback: hasError ? null : IdjFonts.monoFallback,
                        ),
                      ),
                    ],
                  ),
                ),
                if (!_batchMode) ...[
                  if (pendingUpdate != null) ...[
                    const SizedBox(width: 8),
                    YMAsyncButton(
                      label: '更新',
                      icon: Icons.upgrade_rounded,
                      focused: true,
                      height: 28,
                      padding: const EdgeInsets.symmetric(horizontal: 10),
                      onPressed: () => ctrl.updateSinglePlugin(pendingUpdate),
                    ),
                  ],
                  const SizedBox(width: 8),
                  YMAsyncIconButton(
                    icon: Icons.play_arrow_rounded,
                    tooltip: '运行自检测试',
                    onPressed: () => ctrl.testPlugin(pl.id),
                  ),
                  const SizedBox(width: 6),
                  YMToggleSwitch(value: pl.enabled, onChanged: (v) => ctrl.togglePlugin(pl.id, v)),
                  const SizedBox(width: 4),
                  PopupMenuButton<String>(
                    tooltip: '更多操作',
                    color: c.surface,
                    shape: RoundedRectangleBorder(
                      borderRadius: BorderRadius.circular(12),
                      side: BorderSide(color: c.hairline),
                    ),
                    icon: Icon(Icons.more_horiz_rounded, color: c.secondary, size: 19),
                    onSelected: (action) async {
                      switch (action) {
                        case 'config':
                          await showDialog(
                            context: context,
                            builder: (_) => PluginConfigDialog(ctrl: ctrl, pluginId: pl.id),
                          );
                        case 'test':
                          await ctrl.testPlugin(pl.id);
                        case 'logs':
                          _rebuild(() {
                            _selectedLogPluginId = pl.id;
                            _subTab = 2;
                          });
                          await ctrl.refreshLogs();
                        case 'clear':
                          await ctrl.clearPluginData(pl.id);
                        case 'remove':
                          final ok = await _confirmDangerDialog(
                            c: c,
                            title: '卸载「${pl.name}」？',
                            message: '卸载后将移除该插件包及其本地沙箱数据，随时可从订阅或本地文件重新安装。',
                          );
                          if (ok) await ctrl.removePlugin(pl.id);
                      }
                    },
                    itemBuilder: (_) => [
                      PopupMenuItem(
                        value: 'config',
                        child: Row(
                          children: [
                            Icon(Icons.tune_rounded, size: 16, color: c.text),
                            const SizedBox(width: 8),
                            Text('配置参数与域名', style: TextStyle(color: c.text, fontSize: 13)),
                          ],
                        ),
                      ),
                      PopupMenuItem(
                        value: 'test',
                        child: Row(
                          children: [
                            Icon(Icons.play_arrow_rounded, size: 16, color: c.accent),
                            const SizedBox(width: 8),
                            Text('运行自检测试', style: TextStyle(color: c.text, fontSize: 13)),
                          ],
                        ),
                      ),
                      PopupMenuItem(
                        value: 'logs',
                        child: Row(
                          children: [
                            Icon(Icons.terminal_rounded, size: 16, color: c.secondary),
                            const SizedBox(width: 8),
                            Text('查看运行日志', style: TextStyle(color: c.text, fontSize: 13)),
                          ],
                        ),
                      ),
                      PopupMenuItem(
                        value: 'clear',
                        child: Row(
                          children: [
                            Icon(Icons.cleaning_services_rounded, size: 16, color: c.secondary),
                            const SizedBox(width: 8),
                            Text('清空缓存与登录态', style: TextStyle(color: c.text, fontSize: 13)),
                          ],
                        ),
                      ),
                      const PopupMenuDivider(),
                      PopupMenuItem(
                        value: 'remove',
                        child: Row(
                          children: [
                            Icon(Icons.delete_outline_rounded, size: 16, color: c.danger),
                            const SizedBox(width: 8),
                            Text(
                              '卸载插件',
                              style: TextStyle(color: c.danger, fontSize: 13, fontWeight: FontWeight.w700),
                            ),
                          ],
                        ),
                      ),
                    ],
                  ),
                ],
              ],
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildMiniTag(IdjColors c, String text, {required Color color}) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 1.5),
      decoration: BoxDecoration(color: color.withValues(alpha: 0.14), borderRadius: BorderRadius.circular(5)),
      child: Text(
        text,
        style: TextStyle(color: color, fontSize: 10.5, fontWeight: FontWeight.w700),
      ),
    );
  }
}
