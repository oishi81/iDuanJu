import 'package:material_ui/material_ui.dart';
import '../core/app_controller.dart';
import '../core/models.dart';
import '../theme/doodle_kit.dart';
import '../theme/idj_theme.dart';
import '../theme/motion_kit.dart';

/// Scheme B Channel-Folded Workbench for Home Top Source Bar (`顶部片源管理`):
/// - 3-card overview strip (首页显示 / 已收起 / 频道分组)
/// - Mode 0: 频道工作台 (virtualized collapsible buckets by type, per-bucket 全收起/全放回, 1-click jump + inline toggle + pin)
/// - Mode 1: 顶栏排序 (focused drag-to-reorder / pin / fold for visible Home bar items)
class SourceManageModal extends StatefulWidget {
  final AppController ctrl;
  final VoidCallback onClose;

  const SourceManageModal({
    super.key,
    required this.ctrl,
    required this.onClose,
  });

  @override
  State<SourceManageModal> createState() => _SourceManageModalState();
}

class _SourceManageModalState extends State<SourceManageModal> {
  static const List<String> _bucketOrder = ['shortdrama', 'video', 'comic', 'other'];
  static const List<String> _bucketOrder = ['shortdrama', 'video', 'cms', 'comic', 'other'];

  final _searchCtrl = TextEditingController();
  final _folderNameCtrl = TextEditingController();
  int _mode = 0; // 0: 频道工作台, 1: 顶栏排序, 2: 编辑/新建文件夹
  int _modeDir = 1;
  String _query = '';

  void _setMode(int next) {
    if (next == _mode) return;
    setState(() {
      _modeDir = next > _mode ? 1 : -1;
      _mode = next;
    });
  }
  String _filter = 'all'; // all | visible | hidden
  final Set<String> _collapsedBuckets = {};
  final Set<String> _autoCollapsedBuckets = {};
  String? _editingFolderId;
  String _folderIcon = 'folder';
  final List<String> _folderSelectedIds = [];

  @override
  void initState() {
    super.initState();
    final initFid = widget.ctrl.editingHomeFolderId;
    if (initFid != null) {
      widget.ctrl.editingHomeFolderId = null;
      _openFolderEditor(widget.ctrl.settings.homeFolders.where((f) => f.id == initFid).firstOrNull);
    }
  }

  void _openFolderEditor(HomeFolderConfig? folder) {
    setState(() {
      _mode = 2;
      _editingFolderId = folder?.id;
      _folderNameCtrl.text = folder?.name ?? '';
      _folderIcon = folder?.icon ?? 'folder';
      _folderSelectedIds
        ..clear()
        ..addAll(folder?.sourceKeys ?? const []);
    });
  }

  @override
  void dispose() {
    _searchCtrl.dispose();
    _folderNameCtrl.dispose();
    super.dispose();
  }

  String _bucketKeyFor((String, String, String) s) {
  String _bucketKeyFor((String, String, String) s, Set<String> cmsKeys) {
    if (cmsKeys.contains(s.$1)) return 'cms';
    return switch (s.$3) {
      'shortdrama' => 'shortdrama',
      'video' => 'video',
      'comic' => 'comic',
      'live' => 'live',
      _ => 'other',
    };
  }

  (String label, IconData icon, Color tint) _bucketMeta(IdjColors c, String key) => switch (key) {
        'shortdrama' => ('短剧插件', Icons.bolt_rounded, c.accent),
        'video' => ('长视频插件', Icons.movie_rounded, c.dark ? const Color(0xFF60A5FA) : const Color(0xFF2563EB)),
        'cms' => ('采集站', Icons.dns_rounded, c.accentWarm),
        'comic' => ('漫画插件', Icons.auto_stories_rounded, c.dark ? const Color(0xFFA78BFA) : const Color(0xFF7C3AED)),
        'live' => ('直播插件', Icons.live_tv_rounded, c.dark ? const Color(0xFFF87171) : const Color(0xFFDC2626)),
        _ => ('其他片源', Icons.extension_rounded, c.secondary),
      };

  String _typeTag((String, String, String) s) {
  String _typeTag((String, String, String) s, Set<String> cmsKeys) {
    if (cmsKeys.contains(s.$1)) return '采集站';
    return switch (s.$3) {
      'shortdrama' => '短剧',
      'comic' => '漫画',
      'live' => '直播',
      _ => '影视',
    };
  }

  bool _isCollapsed(String key, int count) {
    if (_query.trim().isNotEmpty || _filter != 'all') return false;
    if (_collapsedBuckets.contains(key)) return true;
    if (count > 8 && !_autoCollapsedBuckets.contains(key)) {
      _autoCollapsedBuckets.add(key);
      _collapsedBuckets.add(key);
      return true;
    }
    return false;
  }

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final ctrl = widget.ctrl;
    final all = ctrl.allVideoSources;
    final cmsKeys = ctrl.maccmsSites.map((e) => e.key).toSet();
    final hiddenSet = ctrl.settings.hiddenHomeSources.toSet();
    final visible = all.where((s) => !hiddenSet.contains(s.$1)).toList();
    final hidden = all.where((s) => hiddenSet.contains(s.$1)).toList();
    final bucketCount = all.map(_bucketKeyFor).toSet().length;
    final bucketCount = all.map((s) => _bucketKeyFor(s, cmsKeys)).toSet().length;
    final q = _query.trim().toLowerCase();

    bool matches((String, String, String) s) {
      final isHidden = hiddenSet.contains(s.$1);
      if (_filter == 'visible' && isHidden) return false;
      if (_filter == 'hidden' && !isHidden) return false;
      if (q.isEmpty) return true;
      final bkLabel = _bucketMeta(c, _bucketKeyFor(s)).$1;
      final bkLabel = _bucketMeta(c, _bucketKeyFor(s, cmsKeys)).$1;
      return '${s.$2} ${s.$1} $bkLabel'.toLowerCase().contains(q);
    }

    final filteredAll = all.where(matches).toList();
    final filteredVisible = visible.where((s) {
      if (q.isEmpty) return true;
      final bkLabel = _bucketMeta(c, _bucketKeyFor(s)).$1;
      final bkLabel = _bucketMeta(c, _bucketKeyFor(s, cmsKeys)).$1;
      return '${s.$2} ${s.$1} $bkLabel'.toLowerCase().contains(q);
    }).toList();

    return GestureDetector(
      onTap: widget.onClose,
      child: Container(
        color: Colors.black.withValues(alpha: 0.62),
        alignment: Alignment.center,
        padding: const EdgeInsets.all(28),
        child: GestureDetector(
          onTap: () {},
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: 680, maxHeight: 720),
            child: YMDockSurface(
              radius: 22,
              padding: const EdgeInsets.fromLTRB(22, 18, 22, 18),
              child: Column(
                mainAxisSize: MainAxisSize.min,
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  // Header
                  Row(
                    children: [
                      Container(
                        width: 34,
                        height: 34,
                        decoration: BoxDecoration(color: c.accentSoft, borderRadius: BorderRadius.circular(10)),
                        child: Icon(Icons.tune_rounded, color: c.accent, size: 18),
                      ),
                      const SizedBox(width: 11),
                      Expanded(
                        child: Column(
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              '首页频道管理',
                              style: TextStyle(color: c.text, fontSize: 16.5, fontWeight: FontWeight.w800),
                            ),
                            const SizedBox(height: 2),
                            Text(
                              '首页显示 ${visible.length} 个 · 已收起 ${hidden.length} 个（收起后全局搜索仍可用）',
                              style: TextStyle(color: c.secondary, fontSize: 12),
                            ),
                          ],
                        ),
                      ),
                      YMControlSurface(
                        circle: true,
                        width: 32,
                        height: 32,
                        onTap: widget.onClose,
                        child: Icon(Icons.close_rounded, color: c.secondary, size: 17),
                      ),
                    ],
                  ),
                  const SizedBox(height: 12),

                  // 1. 3-Card Health Overview Strip
                  Row(
                    children: [
                      Expanded(
                        child: _buildOverviewCard(
                          c,
                          label: '首页显示',
                          value: '${visible.length}',
                          suffix: '/${all.length}',
                          dotColor: visible.isNotEmpty ? c.ok : c.tertiary,
                          active: _mode == 0 && _filter == 'visible',
                          onTap: () => setState(() {
                            _mode = 0;
                            _filter = _filter == 'visible' ? 'all' : 'visible';
                          }),
                        ),
                      ),
                      const SizedBox(width: 8),
                      Expanded(
                        child: _buildOverviewCard(
                          c,
                          label: '已收起',
                          value: '${hidden.length}',
                          dotColor: hidden.isNotEmpty ? c.accentWarm : c.tertiary,
                          valueColor: hidden.isNotEmpty ? c.accentWarm : c.text,
                          active: _mode == 0 && _filter == 'hidden',
                          onTap: () => setState(() {
                            _mode = 0;
                            _filter = _filter == 'hidden' ? 'all' : 'hidden';
                          }),
                        ),
                      ),
                      const SizedBox(width: 8),
                      Expanded(
                        child: _buildOverviewCard(
                          c,
                          label: '频道分组',
                          value: '$bucketCount',
                          suffix: ' 类',
                          dotColor: c.accent,
                          active: _mode == 1,
                          onTap: () => setState(() => _mode = _mode == 1 ? 0 : 1),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 12),

                  // 2. Mode switcher + search + speed test
                  Row(
                    children: [
                      YMSegmentedTabs(
                        labels: ['频道工作台 (${all.length})', '顶栏排序 (${ctrl.homeTopBarItems.length})', '文件夹 (${ctrl.settings.homeFolders.length})'],
                        selectedIndex: _mode,
                        onChanged: (i) {
                          if (i == 2 && _mode != 2) {
                            _modeDir = 1;
                            _openFolderEditor(ctrl.settings.homeFolders.firstOrNull);
                          } else {
                            _setMode(i);
                          }
                        },
                      ),
                      const SizedBox(width: 10),
                      Expanded(
                        child: YMTextField(
                          controller: _searchCtrl,
                          placeholder: '搜索片源名或分组…',
                          leadingIcon: Icons.search_rounded,
                          onChanged: (v) => setState(() => _query = v),
                        ),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  // Quick Folder & Speed-Test Governance Bar
                  Row(
                    children: [
                      YMControlSurface(
                        radius: 999,
                        height: 29,
                        padding: const EdgeInsets.symmetric(horizontal: 11),
                        onTap: ctrl.testingSourceSpeed ? null : ctrl.runSourcesSpeedTest,
                        child: Row(
                          mainAxisSize: MainAxisSize.min,
                          children: [
                            Icon(Icons.bolt_rounded, size: 14, color: c.accent),
                            const SizedBox(width: 4),
                            Text(
                              ctrl.testingSourceSpeed ? '并发测速中…' : '一键连通测速',
                              style: TextStyle(color: c.text, fontSize: 12, fontWeight: FontWeight.w600),
                            ),
                          ],
                        ),
                      ),
                      if (ctrl.deadTestedSourceCount > 0) ...[
                        const SizedBox(width: 7),
                        YMControlSurface(
                          radius: 999,
                          height: 29,
                          padding: const EdgeInsets.symmetric(horizontal: 11),
                          onTap: ctrl.disableDeadTestedSources,
                          child: Text(
                            '停用 ${ctrl.deadTestedSourceCount} 个失效源',
                            style: const TextStyle(color: Color(0xFFFF453A), fontSize: 12, fontWeight: FontWeight.w700),
                          ),
                        ),
                      ],
                      if (ctrl.sourceLatencyMs.isNotEmpty) ...[
                        const SizedBox(width: 7),
                        YMControlSurface(
                          radius: 999,
                          height: 29,
                          padding: const EdgeInsets.symmetric(horizontal: 11),
                          onTap: ctrl.sortHomeSourcesByLatency,
                          child: Text('按速度排序', style: TextStyle(color: c.secondary, fontSize: 12, fontWeight: FontWeight.w600)),
                        ),
                      ],
                      const Spacer(),
                      YMControlSurface(
                        radius: 999,
                        height: 29,
                        padding: const EdgeInsets.symmetric(horizontal: 11),
                        onTap: ctrl.autoGroupHomeFolders,
                        child: Text('按类型一键建组', style: TextStyle(color: c.secondary, fontSize: 12, fontWeight: FontWeight.w600)),
                      ),
                      const SizedBox(width: 7),
                      YMControlSurface(
                        radius: 999,
                        height: 29,
                        focused: true,
                        padding: const EdgeInsets.symmetric(horizontal: 11),
                        onTap: () => _openFolderEditor(null),
                        child: Text('+ 新建文件夹', style: TextStyle(color: c.accent, fontSize: 12, fontWeight: FontWeight.w700)),
                      ),
                    ],
                  ),
                  const SizedBox(height: 10),
                  Divider(color: c.hairline, height: 1),
                  const SizedBox(height: 10),

                  // 3. Body (directional continuity switcher)
                  Flexible(
                    fit: FlexFit.loose,
                    child: IdjDirectionalSwitcher(
                      direction: _modeDir,
                      duration: IdjMotion.drawer,
                      child: KeyedSubtree(
                        key: ValueKey('src_mode_$_mode'),
                        child: _mode == 0
                            ? _buildChannelWorkbench(c, ctrl, all, visible, hidden, filteredAll, hiddenSet)
                            ? _buildChannelWorkbench(c, ctrl, all, visible, hidden, filteredAll, hiddenSet, cmsKeys)
                            : (_mode == 1
                                ? _buildOrderMode(c, ctrl, visible, filteredVisible, hidden, q.isEmpty)
                                ? _buildOrderMode(c, ctrl, visible, filteredVisible, hidden, cmsKeys, q.isEmpty)
                                : _buildFolderEditorMode(c, ctrl, all)),
                      ),
                    ),
                  ),
                ],
              ),
            ),
          ),
        ),
      ),
    );
  }

  Widget _buildOverviewCard(
    IdjColors c, {
    required String label,
    required String value,
    String suffix = '',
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
          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 9),
          decoration: BoxDecoration(
            color: active ? c.accentSoft : c.surface.withValues(alpha: 0.72),
            borderRadius: BorderRadius.circular(13),
            border: Border.all(color: active ? c.accentLine : c.hairline),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Container(width: 6, height: 6, decoration: BoxDecoration(color: dotColor, shape: BoxShape.circle)),
                  const SizedBox(width: 6),
                  Text(label, style: TextStyle(color: c.secondary, fontSize: 11, fontWeight: FontWeight.w600)),
                ],
              ),
              const SizedBox(height: 4),
              Row(
                crossAxisAlignment: CrossAxisAlignment.baseline,
                textBaseline: TextBaseline.alphabetic,
                children: [
                  Text(
                    value,
                    style: IdjFonts.monoStyle(
                      color: valueColor ?? c.text,
                      fontSize: 18,
                      fontWeight: FontWeight.w800,
                    ),
                  ),
                  if (suffix.isNotEmpty)
                    Text(
                      suffix,
                      style: IdjFonts.monoStyle(color: c.secondary, fontSize: 11.5, fontWeight: FontWeight.w600),
                    ),
                ],
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildFolderEditorMode(IdjColors c, AppController ctrl, List<(String, String, String)> all) {
    final folders = ctrl.settings.homeFolders;
    final q = _query.trim().toLowerCase();
    final candidates = q.isEmpty
        ? all
        : all.where((s) => s.$2.toLowerCase().contains(q) || s.$1.toLowerCase().contains(q)).toList();

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        if (folders.isNotEmpty) ...[
          SingleChildScrollView(
            scrollDirection: Axis.horizontal,
            child: Row(
              children: [
                ...folders.map((f) {
                  final sel = _editingFolderId == f.id;
                  return Padding(
                    padding: const EdgeInsets.only(right: 7),
                    child: YMControlSurface(
                      radius: 999,
                      focused: sel,
                      padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
                      onTap: () => _openFolderEditor(f),
                      child: Text('${f.name} (${f.sourceKeys.length})', style: TextStyle(color: sel ? c.accent : c.secondary, fontSize: 12.5, fontWeight: FontWeight.w700)),
                    ),
                  );
                }),
                YMControlSurface(
                  radius: 999,
                  focused: _editingFolderId == null,
                  padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
                  onTap: () => _openFolderEditor(null),
                  child: Text('+ 新建', style: TextStyle(color: _editingFolderId == null ? c.accent : c.secondary, fontSize: 12.5, fontWeight: FontWeight.w700)),
                ),
              ],
            ),
          ),
          const SizedBox(height: 10),
        ],
        Row(
          children: [
            Expanded(
              child: YMTextField(
                controller: _folderNameCtrl,
                placeholder: '文件夹名称（如：短剧、影视、漫画）…',
                placeholder: '文件夹名称（如：短剧、影视、采集站）…',
                leadingIcon: Icons.folder_rounded,
              ),
            ),
            const SizedBox(width: 10),
            for (final entry in [('folder', '默认'), ('bolt', '短剧'), ('film', '影视'), ('live', '直播'), ('server', '采集')])
              Padding(
                padding: const EdgeInsets.only(left: 5),
                child: YMControlSurface(
                  radius: 999,
                  focused: _folderIcon == entry.$1,
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                  onTap: () => setState(() => _folderIcon = entry.$1),
                  child: Text(entry.$2, style: TextStyle(color: _folderIcon == entry.$1 ? c.accent : c.secondary, fontSize: 12, fontWeight: FontWeight.w600)),
                ),
              ),
          ],
        ),
        const SizedBox(height: 10),
        Expanded(
          child: GridView.builder(
            itemCount: candidates.length,
            gridDelegate: const SliverGridDelegateWithFixedCrossAxisCount(
              crossAxisCount: 3,
              mainAxisSpacing: 7,
              crossAxisSpacing: 8,
              childAspectRatio: 4.1,
            ),
            itemBuilder: (_, i) {
              final s = candidates[i];
              final checked = _folderSelectedIds.contains(s.$1);
              final lat = ctrl.sourceLatencyMs[s.$1];
              return YMControlSurface(
                radius: 11,
                focused: checked,
                padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 6),
                onTap: () => setState(() {
                  if (checked) {
                    _folderSelectedIds.remove(s.$1);
                  } else {
                    _folderSelectedIds.add(s.$1);
                  }
                }),
                child: Row(
                  children: [
                    Icon(checked ? Icons.check_circle_rounded : Icons.radio_button_unchecked_rounded, size: 15, color: checked ? c.accent : c.tertiary),
                    const SizedBox(width: 7),
                    Expanded(
                      child: Text(
                        ctrl.displaySourceName(s.$1, s.$2),
                        maxLines: 1,
                        overflow: TextOverflow.ellipsis,
                        style: TextStyle(color: c.text, fontSize: 12.5, fontWeight: checked ? FontWeight.w700 : FontWeight.w500),
                      ),
                    ),
                    if (lat != null)
                      Text(
                        lat > 0 ? '${lat}ms' : '失效',
                        style: IdjFonts.monoStyle(color: lat > 0 ? c.ok : const Color(0xFFFF453A), fontSize: 10.5),
                      ),
                  ],
                ),
              );
            },
          ),
        ),
        const SizedBox(height: 10),
        Row(
          mainAxisAlignment: MainAxisAlignment.end,
          children: [
            if (_editingFolderId != null)
              YMControlSurface(
                radius: 999,
                height: 34,
                padding: const EdgeInsets.symmetric(horizontal: 14),
                onTap: () async {
                  final fid = _editingFolderId!;
                  await ctrl.dissolveHomeFolder(fid);
                  setState(() => _mode = 0);
                },
                child: const Text('解散此文件夹', style: TextStyle(color: Color(0xFFFF453A), fontSize: 12.5, fontWeight: FontWeight.w700)),
              ),
            const Spacer(),
            YMControlSurface(
              radius: 999,
              height: 34,
              focused: _folderSelectedIds.isNotEmpty,
              padding: const EdgeInsets.symmetric(horizontal: 18),
              onTap: _folderSelectedIds.isEmpty
                  ? null
                  : () async {
                      final name = _folderNameCtrl.text.trim().isEmpty ? '精选分组' : _folderNameCtrl.text.trim();
                      if (_editingFolderId == null) {
                        await ctrl.createHomeFolder(name: name, icon: _folderIcon, sourceIds: List<String>.from(_folderSelectedIds));
                      } else {
                        await ctrl.updateHomeFolder(HomeFolderConfig(
                          id: _editingFolderId!,
                          name: name,
                          icon: _folderIcon,
                          sourceKeys: List<String>.from(_folderSelectedIds),
                        ));
                      }
                      setState(() => _mode = 0);
                    },
              child: Text(
                _folderSelectedIds.isEmpty ? '请勾选至少 1 个片源' : '保存文件夹 (${_folderSelectedIds.length})',
                style: TextStyle(color: _folderSelectedIds.isNotEmpty ? c.accent : c.tertiary, fontSize: 13, fontWeight: FontWeight.w800),
              ),
            ),
          ],
        ),
      ],
    );
  }

  Widget _buildFilterPill(IdjColors c, String label, bool active, {Color? accent, required VoidCallback onTap}) {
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

  Widget _buildChannelWorkbench(
    IdjColors c,
    AppController ctrl,
    List<(String, String, String)> all,
    List<(String, String, String)> visible,
    List<(String, String, String)> hidden,
    List<(String, String, String)> filtered,
    Set<String> hiddenSet,
    Set<String> cmsKeys,
  ) {
    final grouped = <String, List<(String, String, String)>>{};
    for (final s in filtered) {
      grouped.putIfAbsent(_bucketKeyFor(s), () => []).add(s);
      grouped.putIfAbsent(_bucketKeyFor(s, cmsKeys), () => []).add(s);
    }
    final activeBuckets = _bucketOrder.where((k) => (grouped[k]?.isNotEmpty ?? false)).toList();
    final rows = <_SourceWorkbenchRow>[];
    for (final bk in activeBuckets) {
      final list = grouped[bk]!;
      final collapsed = _isCollapsed(bk, list.length);
      rows.add(_SourceWorkbenchRow.header(bucketKey: bk, items: list, collapsed: collapsed));
      if (!collapsed) {
        for (int i = 0; i < list.length; i++) {
          rows.add(_SourceWorkbenchRow.item(source: list[i], isLast: i == list.length - 1));
        }
      }
      rows.add(_SourceWorkbenchRow.spacer());
    }
    final anyCollapsed = activeBuckets.any((k) => _isCollapsed(k, grouped[k]!.length));
    final firstVisibleId = visible.firstOrNull?.$1;

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      mainAxisSize: MainAxisSize.min,
      children: [
        // Filter chips + expand/collapse all
        Row(
          children: [
            _buildFilterPill(c, '全部 ${all.length}', _filter == 'all', onTap: () => setState(() => _filter = 'all')),
            const SizedBox(width: 6),
            _buildFilterPill(c, '首页显示 ${visible.length}', _filter == 'visible', accent: c.ok, onTap: () => setState(() => _filter = 'visible')),
            if (hidden.isNotEmpty || _filter == 'hidden') ...[
              const SizedBox(width: 6),
              _buildFilterPill(c, '已收起 ${hidden.length}', _filter == 'hidden', accent: c.accentWarm, onTap: () => setState(() => _filter = 'hidden')),
            ],
            const Spacer(),
            if (activeBuckets.isNotEmpty && _query.trim().isEmpty && _filter == 'all')
              MouseRegion(
                cursor: SystemMouseCursors.click,
                child: GestureDetector(
                  onTap: () {
                    setState(() {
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
                    padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 5),
                    decoration: BoxDecoration(
                      color: c.surface,
                      borderRadius: BorderRadius.circular(8),
                      border: Border.all(color: c.hairline),
                    ),
                    child: Text(
                      anyCollapsed ? '全部展开' : '全部收起',
                      style: TextStyle(color: c.secondary, fontSize: 11.5, fontWeight: FontWeight.w600),
                    ),
                  ),
                ),
              ),
          ],
        ),
        const SizedBox(height: 10),
        if (rows.isEmpty)
          Padding(
            padding: const EdgeInsets.symmetric(vertical: 36),
            child: Center(
              child: Column(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Text('未匹配到相关片源', style: TextStyle(color: c.tertiary, fontSize: 13.5)),
                  if (_query.isNotEmpty || _filter != 'all') ...[
                    const SizedBox(height: 10),
                    YMControlSurface(
                      radius: 999,
                      height: 30,
                      padding: const EdgeInsets.symmetric(horizontal: 14),
                      onTap: () {
                        _searchCtrl.clear();
                        setState(() {
                          _query = '';
                          _filter = 'all';
                        });
                      },
                      child: Center(
                        widthFactor: 1.0,
                        child: Text('重置筛选', style: TextStyle(color: c.accent, fontSize: 12, fontWeight: FontWeight.w700)),
                      ),
                    ),
                  ],
                ],
              ),
            ),
          )
        else
          Flexible(
            fit: FlexFit.loose,
            child: ListView.builder(
              shrinkWrap: true,
              itemCount: rows.length,
              itemBuilder: (context, index) {
                final row = rows[index];
                if (row.isSpacer) return const SizedBox(height: 10);
                if (row.isHeader) {
                  return _buildBucketHeader(
                    c,
                    ctrl,
                    bucketKey: row.bucketKey!,
                    items: row.bucketItems!,
                    collapsed: row.collapsed,
                    hiddenSet: hiddenSet,
                  );
                }
                final s = row.source!;
                final isHidden = hiddenSet.contains(s.$1);
                final isActive = ctrl.activeSourceId == s.$1;
                return IdjReorderMotionItem(
                  key: ValueKey('wb_${s.$1}'),
                  index: index,
                  child: Container(
                  decoration: BoxDecoration(
                    color: isActive ? c.accentSoft : c.surface.withValues(alpha: 0.65),
                    borderRadius: row.isLast ? const BorderRadius.vertical(bottom: Radius.circular(14)) : BorderRadius.zero,
                    border: Border(
                      left: BorderSide(color: c.hairline),
                      right: BorderSide(color: c.hairline),
                      bottom: BorderSide(color: c.hairline),
                    ),
                  ),
                  child: Material(
                    color: Colors.transparent,
                    child: InkWell(
                      borderRadius: row.isLast ? const BorderRadius.vertical(bottom: Radius.circular(14)) : BorderRadius.zero,
                      onTap: () async {
                        if (isHidden) await ctrl.setHomeSourceHidden(s.$1, false);
                        await ctrl.selectHomeSource(s.$1);
                        widget.onClose();
                      },
                      child: Padding(
                        padding: const EdgeInsets.symmetric(horizontal: 13, vertical: 8),
                        child: Row(
                          children: [
                            Container(
                              width: 7,
                              height: 7,
                              decoration: BoxDecoration(
                                color: isActive ? c.accent : (isHidden ? c.tertiary : c.ok),
                                shape: BoxShape.circle,
                              ),
                            ),
                            const SizedBox(width: 10),
                            Expanded(
                              child: Row(
                                children: [
                                  Flexible(
                                    child: Text(
                                      s.$2,
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                      style: TextStyle(
                                        color: isActive ? c.accent : (isHidden ? c.secondary : c.text),
                                        fontSize: 13.5,
                                        fontWeight: isActive ? FontWeight.w800 : FontWeight.w600,
                                      ),
                                    ),
                                  ),
                                  if (isActive) ...[
                                    const SizedBox(width: 7),
                                    Container(
                                      padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 1.5),
                                      decoration: BoxDecoration(color: c.accent.withValues(alpha: 0.16), borderRadius: BorderRadius.circular(5)),
                                      child: Text('当前', style: TextStyle(color: c.accent, fontSize: 10.5, fontWeight: FontWeight.w700)),
                                    ),
                                  ] else if (isHidden) ...[
                                    const SizedBox(width: 7),
                                    Container(
                                      padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 1.5),
                                      decoration: BoxDecoration(color: c.elevated, borderRadius: BorderRadius.circular(5)),
                                      child: Text('已收起', style: TextStyle(color: c.tertiary, fontSize: 10.5, fontWeight: FontWeight.w600)),
                                    ),
                                  ],
                                ],
                              ),
                            ),
                            if (!isHidden && s.$1 != firstVisibleId && visible.length > 1) ...[
                              _SmallActionIcon(
                                icon: Icons.vertical_align_top_rounded,
                                tooltip: '置顶到最前',
                                onTap: () => ctrl.pinHomeSourceToTop(s.$1),
                              ),
                              const SizedBox(width: 4),
                            ],
                            YMToggleSwitch(
                              value: !isHidden,
                              onChanged: (show) => ctrl.setHomeSourceHidden(s.$1, !show),
                            ),
                          ],
                        ),
                      ),
                    ),
                  ),
                ),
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
    required List<(String, String, String)> items,
    required bool collapsed,
    required Set<String> hiddenSet,
  }) {
    final (label, icon, tint) = _bucketMeta(c, bucketKey);
    final shownCount = items.where((s) => !hiddenSet.contains(s.$1)).length;
    final targetHide = shownCount > 0;
    final ids = items.map((s) => s.$1).toList();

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
            if (_query.trim().isNotEmpty || _filter != 'all') return;
            setState(() {
              _autoCollapsedBuckets.add(bucketKey);
              if (collapsed) {
                _collapsedBuckets.remove(bucketKey);
              } else {
                _collapsedBuckets.add(bucketKey);
              }
            });
          },
          child: Padding(
            padding: const EdgeInsets.symmetric(horizontal: 13, vertical: 9),
            child: Row(
              children: [
                Icon(collapsed ? Icons.chevron_right_rounded : Icons.expand_more_rounded, size: 18, color: c.secondary),
                const SizedBox(width: 6),
                Container(
                  width: 26,
                  height: 26,
                  decoration: BoxDecoration(color: tint.withValues(alpha: 0.16), borderRadius: BorderRadius.circular(7)),
                  child: Icon(icon, size: 14, color: tint),
                ),
                const SizedBox(width: 9),
                Text(label, style: TextStyle(color: c.text, fontSize: 13.5, fontWeight: FontWeight.w800)),
                const SizedBox(width: 7),
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 1.5),
                  decoration: BoxDecoration(color: c.elevated, borderRadius: BorderRadius.circular(999)),
                  child: Text(
                    '$shownCount/${items.length}',
                    style: IdjFonts.monoStyle(color: c.secondary, fontSize: 11, fontWeight: FontWeight.w700),
                  ),
                ),
                const Spacer(),
                MouseRegion(
                  cursor: SystemMouseCursors.click,
                  child: GestureDetector(
                    onTap: () => ctrl.setHomeSourcesHiddenBatch(ids, targetHide),
                    child: Container(
                      padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 3.5),
                      decoration: BoxDecoration(
                        color: targetHide ? c.elevated : tint.withValues(alpha: 0.15),
                        borderRadius: BorderRadius.circular(999),
                        border: Border.all(color: targetHide ? c.hairline : tint.withValues(alpha: 0.45)),
                      ),
                      child: Text(
                        targetHide ? '全收起' : '全放回',
                        style: TextStyle(color: targetHide ? c.secondary : tint, fontSize: 11.5, fontWeight: FontWeight.w700),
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

  Widget _buildOrderMode(
    IdjColors c,
    AppController ctrl,
    List<(String, String, String)> fullVisible,
    List<(String, String, String)> filteredVisible,
    List<(String, String, String)> hidden,
    Set<String> cmsKeys,
    bool canDragReorder,
  ) {
    void moveStep(String id, int delta) {
      final ids = fullVisible.map((e) => e.$1).toList();
      final idx = ids.indexOf(id);
      if (idx == -1) return;
      final next = (idx + delta).clamp(0, ids.length - 1);
      if (next == idx) return;
      final item = ids.removeAt(idx);
      ids.insert(next, item);
      final hiddenIds = ctrl.allVideoSources.map((e) => e.$1).where((k) => !ids.contains(k)).toList();
      ctrl.setHomeSourceOrder([...ids, ...hiddenIds]);
    }

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      mainAxisSize: MainAxisSize.min,
      children: [
        Row(
          children: [
            Text(
              canDragReorder ? '拖动右侧 ≡ 或点 ↑↓ 调整顶栏顺序' : '清空搜索词即可拖拽排序',
              style: TextStyle(color: c.tertiary, fontSize: 12),
            ),
            const Spacer(),
            if (hidden.isNotEmpty) ...[
              YMControlSurface(
                radius: 999,
                height: 27,
                padding: const EdgeInsets.symmetric(horizontal: 11),
                onTap: ctrl.showAllHomeSources,
                child: Center(
                  widthFactor: 1.0,
                  child: Text('全部放回', style: TextStyle(color: c.accent, fontSize: 11.5, fontWeight: FontWeight.w700)),
                ),
              ),
              const SizedBox(width: 8),
            ],
            if (ctrl.settings.homeSourceOrder.isNotEmpty)
              YMControlSurface(
                radius: 999,
                height: 27,
                padding: const EdgeInsets.symmetric(horizontal: 11),
                onTap: ctrl.resetHomeSourceOrder,
                child: Center(
                  widthFactor: 1.0,
                  child: Text('恢复默认顺序', style: TextStyle(color: c.secondary, fontSize: 11.5)),
                ),
              ),
          ],
        ),
        const SizedBox(height: 10),
        if (filteredVisible.isEmpty)
          Padding(
            padding: const EdgeInsets.symmetric(vertical: 32),
            child: Center(child: Text('当前没有首页显示的片源', style: TextStyle(color: c.tertiary, fontSize: 13.5))),
          )
        else
          Flexible(
            fit: FlexFit.loose,
            child: Container(
              decoration: BoxDecoration(
                color: c.surface.withValues(alpha: 0.72),
                borderRadius: BorderRadius.circular(14),
                border: Border.all(color: c.hairline),
              ),
              child: canDragReorder
                  ? ReorderableListView.builder(
                      shrinkWrap: true,
                      buildDefaultDragHandles: false,
                      itemCount: filteredVisible.length,
                      onReorderItem: (oldIndex, newIndex) {
                        final ids = fullVisible.map((e) => e.$1).toList();
                        final moved = ids.removeAt(oldIndex);
                        ids.insert(newIndex, moved);
                        final hiddenIds = ctrl.allVideoSources.map((e) => e.$1).where((k) => !ids.contains(k)).toList();
                        ctrl.setHomeSourceOrder([...ids, ...hiddenIds]);
                      },
                      itemBuilder: (_, i) {
                        final s = filteredVisible[i];
                        return _buildVisibleRow(
                          key: ValueKey('vis_${s.$1}'),
                          c: c,
                          ctrl: ctrl,
                          source: s,
                          cmsKeys: cmsKeys,
                          index: i,
                          total: filteredVisible.length,
                          showDragHandle: true,
                          onMoveUp: () => moveStep(s.$1, -1),
                          onMoveDown: () => moveStep(s.$1, 1),
                        );
                      },
                    )
                  : ListView.builder(
                      shrinkWrap: true,
                      itemCount: filteredVisible.length,
                      itemBuilder: (_, i) {
                        final s = filteredVisible[i];
                        return IdjReorderMotionItem(
                          key: ValueKey('vis_${s.$1}'),
                          index: i,
                          child: _buildVisibleRow(
                            c: c,
                            ctrl: ctrl,
                            source: s,
                            cmsKeys: cmsKeys,
                            index: i,
                            total: filteredVisible.length,
                            showDragHandle: false,
                            onMoveUp: () => moveStep(s.$1, -1),
                            onMoveDown: () => moveStep(s.$1, 1),
                          ),
                        );
                      },
                    ),
            ),
          ),
        if (hidden.isNotEmpty) ...[
          const SizedBox(height: 10),
          MouseRegion(
            cursor: SystemMouseCursors.click,
            child: GestureDetector(
              onTap: () => setState(() {
                _mode = 0;
                _filter = 'hidden';
              }),
              child: Container(
                padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                decoration: BoxDecoration(
                  color: c.surface.withValues(alpha: 0.6),
                  borderRadius: BorderRadius.circular(11),
                  border: Border.all(color: c.hairline),
                ),
                child: Row(
                  children: [
                    Icon(Icons.visibility_off_outlined, size: 14, color: c.secondary),
                    const SizedBox(width: 8),
                    Expanded(
                      child: Text(
                        '另有 ${hidden.length} 个已收起（搜索仍可用），点击去工作台按分类放回',
                        style: TextStyle(color: c.secondary, fontSize: 12),
                      ),
                    ),
                    Icon(Icons.chevron_right_rounded, size: 16, color: c.tertiary),
                  ],
                ),
              ),
            ),
          ),
        ],
      ],
    );
  }

  Widget _buildVisibleRow({
    Key? key,
    required IdjColors c,
    required AppController ctrl,
    required (String, String, String) source,
    required Set<String> cmsKeys,
    required int index,
    required int total,
    required bool showDragHandle,
    required VoidCallback onMoveUp,
    required VoidCallback onMoveDown,
  }) {
    final active = ctrl.activeSourceId == source.$1;
    return Container(
      key: key,
      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 9),
      decoration: index < total - 1 ? BoxDecoration(border: Border(bottom: BorderSide(color: c.hairline))) : null,
      child: Row(
        children: [
          SizedBox(
            width: 22,
            child: Text(
              '${index + 1}',
              textAlign: TextAlign.center,
              style: IdjFonts.monoStyle(
                color: index == 0 || active ? c.accent : c.tertiary,
                fontSize: 11.5,
                fontWeight: FontWeight.w700,
              ),
            ),
          ),
          const SizedBox(width: 8),
          Expanded(
            child: Row(
              children: [
                Flexible(
                  child: Text(
                    source.$2,
                    maxLines: 1,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(
                      color: active ? c.accent : c.text,
                      fontSize: 13.5,
                      fontWeight: active ? FontWeight.w800 : FontWeight.w600,
                    ),
                  ),
                ),
                const SizedBox(width: 8),
                Container(
                  padding: const EdgeInsets.symmetric(horizontal: 7, vertical: 2),
                  decoration: BoxDecoration(color: c.elevated.withValues(alpha: 0.7), borderRadius: BorderRadius.circular(6)),
                  child: Text(_typeTag(source), style: TextStyle(color: c.secondary, fontSize: 11)),
                  child: Text(_typeTag(source, cmsKeys), style: TextStyle(color: c.secondary, fontSize: 11)),
                ),
              ],
            ),
          ),
          if (index > 0)
            _SmallActionIcon(
              icon: Icons.vertical_align_top_rounded,
              tooltip: '置顶到最前',
              onTap: () => ctrl.pinHomeSourceToTop(source.$1),
            ),
          _SmallActionIcon(icon: Icons.keyboard_arrow_up_rounded, tooltip: '上移', dimmed: index == 0, onTap: index > 0 ? onMoveUp : null),
          _SmallActionIcon(icon: Icons.keyboard_arrow_down_rounded, tooltip: '下移', dimmed: index >= total - 1, onTap: index < total - 1 ? onMoveDown : null),
          const SizedBox(width: 4),
          YMControlSurface(
            radius: 999,
            height: 26,
            padding: const EdgeInsets.symmetric(horizontal: 9),
            tooltip: '从首页顶栏隐藏（全局搜索仍可用）',
            onTap: () => ctrl.setHomeSourceHidden(source.$1, true),
            child: Center(widthFactor: 1.0, child: Text('收起', style: TextStyle(color: c.secondary, fontSize: 11.5))),
          ),
          if (showDragHandle) ...[
            const SizedBox(width: 6),
            ReorderableDragStartListener(
              index: index,
              child: MouseRegion(
                cursor: SystemMouseCursors.grab,
                child: Padding(
                  padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 4),
                  child: Icon(Icons.drag_handle_rounded, color: c.tertiary, size: 18),
                ),
              ),
            ),
          ],
        ],
      ),
    );
  }
}

class _SourceWorkbenchRow {
  final bool isHeader;
  final bool isSpacer;
  final String? bucketKey;
  final List<(String, String, String)>? bucketItems;
  final bool collapsed;
  final (String, String, String)? source;
  final bool isLast;

  const _SourceWorkbenchRow._({
    this.isHeader = false,
    this.isSpacer = false,
    this.bucketKey,
    this.bucketItems,
    this.collapsed = false,
    this.source,
    this.isLast = false,
  });

  factory _SourceWorkbenchRow.header({
    required String bucketKey,
    required List<(String, String, String)> items,
    required bool collapsed,
  }) =>
      _SourceWorkbenchRow._(isHeader: true, bucketKey: bucketKey, bucketItems: items, collapsed: collapsed);

  factory _SourceWorkbenchRow.item({
    required (String, String, String) source,
    required bool isLast,
  }) =>
      _SourceWorkbenchRow._(source: source, isLast: isLast);

  factory _SourceWorkbenchRow.spacer() => const _SourceWorkbenchRow._(isSpacer: true);
}

class _SmallActionIcon extends StatelessWidget {
  final IconData icon;
  final String tooltip;
  final bool dimmed;
  final VoidCallback? onTap;

  const _SmallActionIcon({
    required this.icon,
    required this.tooltip,
    this.dimmed = false,
    this.onTap,
  });

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    return Tooltip(
      message: tooltip,
      child: MouseRegion(
        cursor: onTap != null ? SystemMouseCursors.click : SystemMouseCursors.basic,
        child: GestureDetector(
          onTap: onTap,
          child: Opacity(
            opacity: dimmed ? 0.28 : 0.85,
            child: SizedBox(width: 28, height: 28, child: Icon(icon, size: 17, color: c.text)),
          ),
        ),
      ),
    );
  }
}
