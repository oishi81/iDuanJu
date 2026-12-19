import 'dart:io';

import 'package:file_picker/file_picker.dart';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../core/app_controller.dart';
import '../core/models.dart';
import '../theme/doodle_kit.dart';
import '../theme/idj_theme.dart';
import '../theme/motion_kit.dart';
import '../widgets/desktop_chrome.dart';
import '../widgets/pc_management_dialogs.dart';
import 'detail_actor_screens.dart';
import 'music_now_playing_overlay.dart';

part 'plugins/plugins_screen_workbench.dart';
part 'plugins/plugins_screen_sources.dart';
part 'plugins/plugins_screen_settings.dart';

const List<String> _bucketOrder = ['shortdrama', 'novel', 'comic', 'music', 'video', 'live', 'other'];

/// Complete Mobile-Parity Profile + Plugin Workbench (`我的 / 片源`):
/// 4 sub-tabs: 片库与账号 (QR Login + History + Favorites) / 插件与订阅 / 运行日志 / 设置与同步.
class PluginsScreen extends StatefulWidget {
  final AppController ctrl;
  const PluginsScreen({super.key, required this.ctrl});

  @override
  State<PluginsScreen> createState() => _PluginsScreenState();
}

class _PluginsScreenState extends State<PluginsScreen> {
  final _wdUrlCtrl = TextEditingController();
  final _wdUserCtrl = TextEditingController();
  final _wdPassCtrl = TextEditingController();
  final _wdPathCtrl = TextEditingController();
  bool _wdAutoSync = false;
  final _proxyUrlCtrl = TextEditingController();
  final _updateMirrorCtrl = TextEditingController();
  String? _draftProxyMode;
  final _pluginSearchCtrl = TextEditingController();
  final _subSearchCtrl = TextEditingController();
  final _cmsSearchCtrl = TextEditingController();
  int _subTab = 0; // 0: 片库与账号, 1: 插件与订阅, 2: 运行日志, 3: 设置与同步
  int _subTabDir = 1;
  String? _selectedLogPluginId;

  void _selectSubTab(int next) {
    if (next == _subTab) return;
    setState(() {
      _subTabDir = next > _subTab ? 1 : -1;
      _subTab = next;
    });
  }

  // Scheme B: Channel-Folded Plugin Workbench state
  int _pluginMode = 0; // 0: 频道工作台, 1: 订阅源
  int _pluginMode = 0; // 0: 频道工作台, 1: 订阅源, 2: 采集站
  String _pluginSearch = '';
  String _pluginFilter = 'all'; // all | enabled | disabled | broken | login | adult
  String _subSearch = '';
  String _cmsSearch = '';
  String _cmsFilter = 'all'; // all | enabled | disabled | adult
  bool _batchMode = false;
  final Set<String> _selectedIds = {};
  final Set<String> _collapsedBuckets = {};
  final Set<String> _autoCollapsedBuckets = {};

  void _rebuild(VoidCallback fn) => setState(fn);

  @override
  void initState() {
    super.initState();
    final wd = widget.ctrl.settings.webdav;
    if (wd != null) {
      _wdUrlCtrl.text = (wd['url'] ?? '').toString();
      _wdUserCtrl.text = (wd['username'] ?? '').toString();
      _wdPassCtrl.text = (wd['password'] ?? '').toString();
      final rp = (wd['remotePath'] ?? '').toString().trim();
      _wdPathCtrl.text = rp.isNotEmpty ? rp : 'iDuanJu/sync.idjbackup';
      _wdAutoSync = wd['autoSync'] == true;
    } else {
      _wdPathCtrl.text = 'iDuanJu/sync.idjbackup';
      _wdAutoSync = false;
    }
    _proxyUrlCtrl.text = widget.ctrl.settings.proxyUrl;
    _updateMirrorCtrl.text = widget.ctrl.settings.updateMirrorPrefix;
  }

  @override
  void dispose() {
    _wdUrlCtrl.dispose();
    _wdUserCtrl.dispose();
    _wdPassCtrl.dispose();
    _wdPathCtrl.dispose();
    _proxyUrlCtrl.dispose();
    _updateMirrorCtrl.dispose();
    _pluginSearchCtrl.dispose();
    _subSearchCtrl.dispose();
    _cmsSearchCtrl.dispose();
    super.dispose();
  }

  Future<void> _pickPluginFile() async {
    final res = await FilePicker.platform.pickFiles(
      type: Platform.isMacOS ? FileType.any : FileType.custom,
      allowedExtensions: Platform.isMacOS ? null : ['idjplugin', 'idjbackup', 'json', 'js'],
      allowedExtensions: Platform.isMacOS ? null : ['idjplugin', 'idjbackup', 'json', 'js', 'm3u', 'm3u8'],
    );
    final path = res?.files.single.path;
    if (path != null) await widget.ctrl.handleDroppedFile(path);
  }

  Future<void> _exportBackup() async {
    final path = await FilePicker.platform.saveFile(
      dialogTitle: '导出跨端 .idjbackup 备份',
      fileName: 'iDuanJu-Desktop.idjbackup',
    );
    if (path != null && widget.ctrl.core != null) {
      try {
        await widget.ctrl.core!.invoke('backup.export_file', {'path': path});
        widget.ctrl.showToast('备份已导出至 $path');
      } catch (e) {
        widget.ctrl.showToast('导出失败：$e');
      }
    }
  }

  Future<void> _importBackup() async {
    final res = await FilePicker.platform.pickFiles(
      type: Platform.isMacOS ? FileType.any : FileType.custom,
      allowedExtensions: Platform.isMacOS ? null : ['idjbackup'],
    );
    final path = res?.files.single.path;
    if (path != null) await widget.ctrl.handleDroppedFile(path);
  }

  Future<void> _openAddPluginModal({int initialTab = 0}) async {
    await showDialog<bool>(
      context: context,
      builder: (_) => AddPluginOrCmsDialog(ctrl: widget.ctrl, initialTab: initialTab),
    );
  }

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final ctrl = widget.ctrl;

    return Padding(
      padding: const EdgeInsets.fromLTRB(92, 62, 32, 24),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              IdjSlidingCapsuleTabs(
                itemCount: 4,
                selectedIndex: _subTab,
                height: 34,
                spacing: 8,
                capsuleColor: c.accentSoft,
                capsuleBorderColor: c.accentLine,
                itemBuilder: (idx, active) {
                  final label = switch (idx) {
                    0 => '片库与账号',
                    1 => '插件与订阅 (${ctrl.plugins.length})',
                    2 => '运行日志',
                    _ => '设置与同步',
                  };
                  return MouseRegion(
                    cursor: SystemMouseCursors.click,
                    child: GestureDetector(
                      behavior: HitTestBehavior.opaque,
                      onTap: () {
                        _selectSubTab(idx);
                        if (idx == 2) ctrl.refreshLogs();
                      },
                      child: Container(
                        height: 34,
                        padding: const EdgeInsets.symmetric(horizontal: 14),
                        alignment: Alignment.center,
                        child: Text(
                          label,
                          style: TextStyle(
                            color: active ? c.text : c.secondary,
                            fontSize: 13.5,
                            fontWeight: active ? FontWeight.w800 : FontWeight.w600,
                          ),
                        ),
                      ),
                    ),
                  );
                },
              ),
              const Spacer(),
              YMAsyncButton(
                label: '导入本地文件 / 备份',
                loadingLabel: '导入中…',
                icon: Icons.folder_open_rounded,
                height: 34,
                onPressed: _pickPluginFile,
              ),
              const SizedBox(width: 8),
              YMAsyncButton(
                label: '添加插件 / 订阅',
                icon: Icons.add_rounded,
                filled: true,
                height: 34,
                onPressed: () => _openAddPluginModal(initialTab: 0),
              ),
            ],
          ),
          const SizedBox(height: 18),
          Expanded(
            child: IdjDirectionalSwitcher(
              direction: _subTabDir,
              duration: IdjMotion.capsule,
              child: KeyedSubtree(
                key: ValueKey('plugins_sub_$_subTab'),
                child: switch (_subTab) {
                  0 => _buildLibraryAndAccounts(c, ctrl),
                  1 => _buildPluginsAndSubscriptions(c, ctrl),
                  2 => _buildLogsConsole(c, ctrl),
                  _ => _buildSettingsAndSync(c, ctrl),
                },
              ),
            ),
          ),
        ],
      ),
    );
  }

  // ==================== 0. 片库与账号 (Accounts QR Login + History + Favorites) ====================

  Widget _buildLibraryAndAccounts(IdjColors c, AppController ctrl) {
    final loginPlugins = ctrl.loginCapablePlugins;
    return ListView(
      padding: const EdgeInsets.only(bottom: 92),
      children: [
        if (loginPlugins.isNotEmpty) ...[
          YMDoodleSectionHeader(title: '插件账号与云同步', note: '${loginPlugins.length} 个支持登录的插件'),
          const SizedBox(height: 12),
          GridView.builder(
            shrinkWrap: true,
            physics: const NeverScrollableScrollPhysics(),
            itemCount: loginPlugins.length,
            gridDelegate: const SliverGridDelegateWithFixedCrossAxisCount(
              crossAxisCount: 2,
              crossAxisSpacing: 14,
              mainAxisSpacing: 12,
              mainAxisExtent: 96,
            ),
            itemBuilder: (_, i) {
              final pl = loginPlugins[i];
              final prof = ctrl.accountProfiles[pl.id];
              return YMDockSurface(
                radius: 16,
                padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 12),
                child: Row(
                  children: [
                    if (prof != null) ...[
                      ClipOval(
                        child: prof.avatarUrl.isNotEmpty
                            ? Image.network(
                                prof.avatarUrl,
                                width: 44,
                                height: 44,
                                fit: BoxFit.cover,
                                gaplessPlayback: true,
                                errorBuilder: (_, _, _) =>
                                    _CircleBadge(prof.nickname.isNotEmpty ? prof.nickname[0] : 'U'),
                              )
                            : _CircleBadge(prof.nickname.isNotEmpty ? prof.nickname[0] : 'U'),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          mainAxisAlignment: MainAxisAlignment.center,
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Row(
                              children: [
                                Flexible(
                                  child: Text(
                                    prof.nickname,
                                    maxLines: 1,
                                    overflow: TextOverflow.ellipsis,
                                    style: TextStyle(color: c.text, fontSize: 14.5, fontWeight: FontWeight.w700),
                                  ),
                                ),
                                const SizedBox(width: 6),
                                Text(
                                  pl.name,
                                  style: TextStyle(color: c.accent, fontSize: 11.5, fontWeight: FontWeight.w700),
                                ),
                                if (prof.vipLabel.isNotEmpty) ...[
                                  const SizedBox(width: 6),
                                  Text(
                                    prof.vipLabel,
                                    style: TextStyle(color: c.accentWarm, fontSize: 11, fontWeight: FontWeight.w800),
                                  ),
                                ],
                              ],
                            ),
                            const SizedBox(height: 2),
                            Text(
                              [
                                    if (prof.id.isNotEmpty) 'ID:${prof.id}',
                                    if (prof.subtitle.isNotEmpty) prof.subtitle,
                                    if (prof.lastSyncNote.isNotEmpty) prof.lastSyncNote,
                                    if (prof.cookieCount > 0) '会话 ${prof.cookieCount} 项',
                                  ].isNotEmpty
                                  ? [
                                      if (prof.id.isNotEmpty) 'ID:${prof.id}',
                                      if (prof.subtitle.isNotEmpty) prof.subtitle,
                                      if (prof.lastSyncNote.isNotEmpty) prof.lastSyncNote,
                                      if (prof.cookieCount > 0) '会话 ${prof.cookieCount} 项',
                                    ].join(' · ')
                                  : '已连接，观看进度与收藏自动同步',
                              maxLines: 2,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(color: c.secondary, fontSize: 11.5),
                            ),
                          ],
                        ),
                      ),
                      const SizedBox(width: 8),
                      YMAsyncButton(
                        label: '同步',
                        loadingLabel: '同步中',
                        focused: true,
                        height: 30,
                        padding: const EdgeInsets.symmetric(horizontal: 11),
                        onPressed: () => ctrl.syncAccount(pl.id),
                      ),
                      const SizedBox(width: 6),
                      YMAsyncButton(
                        label: '退出',
                        loadingLabel: '退出中',
                        danger: true,
                        height: 30,
                        padding: const EdgeInsets.symmetric(horizontal: 11),
                        onPressed: () => ctrl.logoutAccount(pl.id),
                      ),
                    ] else ...[
                      Container(
                        width: 44,
                        height: 44,
                        decoration: BoxDecoration(color: c.accentSoft, shape: BoxShape.circle),
                        child: Icon(
                          pl.supportsQrLogin ? Icons.qr_code_scanner_rounded : Icons.login_rounded,
                          color: c.accent,
                          size: 22,
                        ),
                      ),
                      const SizedBox(width: 12),
                      Expanded(
                        child: Column(
                          mainAxisAlignment: MainAxisAlignment.center,
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              '${pl.name} 登录',
                              style: TextStyle(color: c.text, fontSize: 14.5, fontWeight: FontWeight.w700),
                            ),
                            const SizedBox(height: 2),
                            Text(
                              pl.supportsQrLogin ? '支持扫码与浏览器 Cookie 登录，同步进度与收藏' : '支持浏览器打开官网并导入 Cookie 登录同步',
                              maxLines: 2,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(color: c.secondary, fontSize: 11.5),
                            ),
                          ],
                        ),
                      ),
                      const SizedBox(width: 8),
                      YMAsyncButton(
                        label: pl.supportsQrLogin ? '去扫码' : '去登录',
                        filled: true,
                        height: 32,
                        padding: const EdgeInsets.symmetric(horizontal: 14),
                        onPressed: () async {
                          await showDialog(
                            context: context,
                            builder: (_) => QrLoginDialog(
                              ctrl: ctrl,
                              pluginId: pl.id,
                              pluginName: pl.name,
                              supportsQr: pl.supportsQrLogin,
                              loginUrl: pl.resolvedLoginUrl,
                            ),
                          );
                        },
                      ),
                    ],
                  ],
                ),
              );
            },
          ),
          const SizedBox(height: 26),
        ],

        // Watch History
        YMDoodleSectionHeader(
          title: '观看历史',
          note: '${ctrl.history.length} 条',
          trailing: ctrl.history.isNotEmpty
              ? YMAsyncButton(label: '清空历史', loadingLabel: '清空中…', height: 30, onPressed: ctrl.clearHistory)
              : null,
        ),
        const SizedBox(height: 12),
        if (ctrl.history.isEmpty)
          Padding(
            padding: const EdgeInsets.symmetric(vertical: 14),
            child: Text('暂无观看记录，播放任意剧集后会自动记录续播位置。', style: TextStyle(color: c.secondary, fontSize: 13)),
          )
        else
          GridView.builder(
            shrinkWrap: true,
            physics: const NeverScrollableScrollPhysics(),
            itemCount: ctrl.history.take(12).length,
            gridDelegate: const SliverGridDelegateWithFixedCrossAxisCount(
              crossAxisCount: 4,
              crossAxisSpacing: 14,
              mainAxisSpacing: 12,
              childAspectRatio: 2.35,
            ),
            itemBuilder: (_, i) {
              final h = ctrl.history[i];
              return YMDockSurface(
                radius: 14,
                padding: const EdgeInsets.all(8),
                child: Row(
                  children: [
                    MouseRegion(
                      cursor: SystemMouseCursors.click,
                      child: GestureDetector(
                        onTap: () => ctrl.openMedia(
                          MediaItem(
                            id: h.sid.contains(':') ? h.sid.split(':').sublist(1).join(':') : h.sid,
                            pluginId: h.pluginId,
                            title: h.title,
                            cover: h.cover,
                          ),
                        ),
                        child: ClipRRect(
                          borderRadius: BorderRadius.circular(8),
                          child: h.cover.isNotEmpty
                              ? Image.network(
                                  h.cover,
                                  width: 52,
                                  height: 70,
                                  fit: BoxFit.cover,
                                  errorBuilder: (_, _, _) => Container(width: 52, height: 70, color: c.surface),
                                )
                              : Container(width: 52, height: 70, color: c.surface),
                        ),
                      ),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: GestureDetector(
                        onTap: () => ctrl.openMedia(
                          MediaItem(
                            id: h.sid.contains(':') ? h.sid.split(':').sublist(1).join(':') : h.sid,
                            pluginId: h.pluginId,
                            title: h.title,
                            cover: h.cover,
                          ),
                        ),
                        child: Column(
                          mainAxisAlignment: MainAxisAlignment.center,
                          crossAxisAlignment: CrossAxisAlignment.start,
                          children: [
                            Text(
                              h.title,
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(color: c.text, fontSize: 13.5, fontWeight: FontWeight.w700),
                            ),
                            const SizedBox(height: 3),
                            Text(h.epTitle ?? '第 ${h.ep} 集', style: TextStyle(color: c.accent, fontSize: 11.5)),
                          ],
                        ),
                      ),
                    ),
                    IconButton(
                      visualDensity: VisualDensity.compact,
                      onPressed: () => ctrl.removeHistory(h.sid),
                      icon: Icon(Icons.close_rounded, color: c.tertiary, size: 16),
                    ),
                  ],
                ),
              );
            },
          ),

        const SizedBox(height: 26),
        YMDoodleSectionHeader(title: '我的收藏', note: '${ctrl.favorites.length} 部'),
        const SizedBox(height: 12),
        if (ctrl.favorites.isEmpty)
          Padding(
            padding: const EdgeInsets.symmetric(vertical: 14),
            child: Text('在首页头图、详情页或播放器中点击 ♥ 即可收藏剧集。', style: TextStyle(color: c.secondary, fontSize: 13)),
          )
        else
          GridView.builder(
            shrinkWrap: true,
            physics: const NeverScrollableScrollPhysics(),
            itemCount: ctrl.favorites.length,
            gridDelegate: const SliverGridDelegateWithFixedCrossAxisCount(
              crossAxisCount: 6,
              crossAxisSpacing: 14,
              mainAxisSpacing: 18,
              childAspectRatio: 0.60,
            ),
            itemBuilder: (_, i) {
              final f = ctrl.favorites[i];
              final item = MediaItem(
                id: f.sid.contains(':') ? f.sid.split(':').sublist(1).join(':') : f.sid,
                pluginId: f.pluginId,
                title: f.title,
                cover: f.cover,
              );
              return Stack(
                children: [
                  MediaPosterCard(item: item, onTap: () => ctrl.openDetail(item)),
                  Positioned(
                    top: 6,
                    right: 6,
                    child: YMControlSurface(
                      circle: true,
                      onMedia: true,
                      width: 28,
                      height: 28,
                      onTap: () => ctrl.toggleFavoriteItem(item),
                      child: Icon(Icons.favorite_rounded, color: c.favorite, size: 14),
                    ),
                  ),
                ],
              );
            },
          ),
      ],
    );
  }
}

class _WorkbenchItem {
  final bool isHeader;
  final bool isSpacer;
  final String? bucketKey;
  final List<InstalledPlugin>? bucketPlugins;
  final bool collapsed;
  final InstalledPlugin? plugin;
  final bool isFirst;
  final bool isLast;

  const _WorkbenchItem._({
    this.isHeader = false,
    this.isSpacer = false,
    this.bucketKey,
    this.bucketPlugins,
    this.collapsed = false,
    this.plugin,
    this.isFirst = false,
    this.isLast = false,
  });

  factory _WorkbenchItem.header({
    required String bucketKey,
    required List<InstalledPlugin> plugins,
    required bool collapsed,
  }) => _WorkbenchItem._(isHeader: true, bucketKey: bucketKey, bucketPlugins: plugins, collapsed: collapsed);

  factory _WorkbenchItem.plugin({
    required String bucketKey,
    required InstalledPlugin plugin,
    required bool isFirst,
    required bool isLast,
  }) => _WorkbenchItem._(bucketKey: bucketKey, plugin: plugin, isFirst: isFirst, isLast: isLast);

  factory _WorkbenchItem.spacer() => const _WorkbenchItem._(isSpacer: true);
}

class _CircleBadge extends StatelessWidget {
  final String text;
  const _CircleBadge(this.text);

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    return Container(
      width: 44,
      height: 44,
      decoration: BoxDecoration(color: c.accentSoft, shape: BoxShape.circle),
      alignment: Alignment.center,
      child: Text(
        text,
        style: TextStyle(color: c.accent, fontSize: 18, fontWeight: FontWeight.w800),
      ),
    );
  }
}

class _SettingSwitchRow extends StatelessWidget {
  final String title;
  final String subtitle;
  final bool value;
  final ValueChanged<bool> onChanged;

  const _SettingSwitchRow({required this.title, required this.subtitle, required this.value, required this.onChanged});

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    return Container(
      padding: const EdgeInsets.symmetric(vertical: 12),
      decoration: BoxDecoration(
        border: Border(bottom: BorderSide(color: c.hairline)),
      ),
      child: Row(
        children: [
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(
                  title,
                  style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                ),
                const SizedBox(height: 2),
                Text(subtitle, style: TextStyle(color: c.secondary, fontSize: 12)),
              ],
            ),
          ),
          const SizedBox(width: 12),
          YMToggleSwitch(value: value, onChanged: onChanged),
        ],
      ),
    );
  }
}
