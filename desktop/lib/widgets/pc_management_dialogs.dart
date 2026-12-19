import 'dart:io';
import 'package:file_picker/file_picker.dart';
import 'package:material_ui/material_ui.dart';
import '../core/app_controller.dart';
import '../core/models.dart';
import '../screens/detail_actor_screens.dart';
import '../theme/doodle_kit.dart';
import '../theme/idj_theme.dart';
import 'desktop_chrome.dart';

/// Unified Modal for adding Plugins, Subscriptions, and Local Bundles/Backups.
/// Unified Modal for adding Plugins, Subscriptions, Local Bundles/Backups, or MacCMS Sites.
class AddPluginOrCmsDialog extends StatefulWidget {
  final AppController ctrl;
  final int initialTab; // 0: 在线链接/订阅, 1: 粘贴插件/JSON
  final int initialTab; // 0: 在线链接/订阅, 1: 粘贴插件/JSON, 2: MacCMS 采集站

  const AddPluginOrCmsDialog({
    super.key,
    required this.ctrl,
    this.initialTab = 0,
  });

  @override
  State<AddPluginOrCmsDialog> createState() => _AddPluginOrCmsDialogState();
}

class _AddPluginOrCmsDialogState extends State<AddPluginOrCmsDialog> {
  late int _tab;
  final _urlCtrl = TextEditingController();
  final _pasteCtrl = TextEditingController();
  final _cmsNameCtrl = TextEditingController();
  final _cmsApiCtrl = TextEditingController();
  bool _cmsAdult = false;

  @override
  void initState() {
    super.initState();
    _tab = widget.initialTab.clamp(0, 1);
    _tab = widget.initialTab.clamp(0, 2);
  }

  @override
  void dispose() {
    _urlCtrl.dispose();
    _pasteCtrl.dispose();
    _cmsNameCtrl.dispose();
    _cmsApiCtrl.dispose();
    super.dispose();
  }

  Future<void> _importUrl() async {
    final u = _urlCtrl.text.trim();
    if (u.isEmpty) {
      widget.ctrl.showToast('请输入订阅地址或插件链接');
      return;
    }
    final ok = await widget.ctrl.importUrlSmart(u);
    if (ok && mounted) Navigator.of(context).pop(true);
  }

  Future<void> _pickFile() async {
    final res = await FilePicker.platform.pickFiles(
      type: Platform.isMacOS ? FileType.any : FileType.custom,
      allowedExtensions: Platform.isMacOS ? null : ['idjplugin', 'idjbackup', 'json', 'js'],
      allowedExtensions: Platform.isMacOS ? null : ['idjplugin', 'idjbackup', 'json', 'js', 'm3u', 'm3u8'],
    );
    final path = res?.files.single.path;
    if (path == null) return;
    await widget.ctrl.handleDroppedFile(path);
    if (mounted) Navigator.of(context).pop(true);
  }

  Future<void> _importPasted() async {
    final text = _pasteCtrl.text.trim();
    if (text.isEmpty) {
      widget.ctrl.showToast('请先粘贴插件 JSON 内容');
      widget.ctrl.showToast('请先粘贴插件 JSON / M3U / TVBox 内容');
      return;
    }
    final ok = await widget.ctrl.installPluginText(text);
    if (ok && mounted) Navigator.of(context).pop(true);
  }

  Future<void> _addCms() async {
    final api = _cmsApiCtrl.text.trim();
    if (api.isEmpty) {
      widget.ctrl.showToast('请输入苹果 CMS 采集接口地址');
      return;
    }
    final ok = await widget.ctrl.addMacCmsSite(
      name: _cmsNameCtrl.text,
      api: api,
      adult: _cmsAdult,
    );
    if (ok && mounted) Navigator.of(context).pop(true);
  }

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    return Dialog(
      backgroundColor: Colors.transparent,
      child: YMDockSurface(
        radius: 24,
        padding: const EdgeInsets.all(24),
        child: SizedBox(
          width: 580,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Container(
                    width: 36,
                    height: 36,
                    decoration: BoxDecoration(color: c.accentSoft, borderRadius: BorderRadius.circular(11)),
                    child: Icon(Icons.extension_rounded, color: c.accent, size: 20),
                  ),
                  const SizedBox(width: 12),
                  Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text('添加插件与订阅',
                      Text('添加插件 / 订阅 / 采集站',
                          style: TextStyle(color: c.text, fontSize: 17, fontWeight: FontWeight.w800)),
                      Text('支持 .idjplugin、订阅源与跨端 .idjbackup 备份',
                      Text('支持 .idjplugin、订阅源、跨端 .idjbackup 备份与 MacCMS 采集接口',
                          style: TextStyle(color: c.secondary, fontSize: 11.5)),
                    ],
                  ),
                  const Spacer(),
                  IconButton(
                    visualDensity: VisualDensity.compact,
                    onPressed: () => Navigator.of(context).pop(false),
                    icon: Icon(Icons.close_rounded, color: c.secondary, size: 20),
                  ),
                ],
              ),
              const SizedBox(height: 16),
              YMSegmentedTabs(
                labels: const ['在线链接 / 订阅', '粘贴内容 / 文件'],
                labels: const ['在线链接 / 订阅', '粘贴内容 / 文件', 'MacCMS 采集站'],
                selectedIndex: _tab,
                onChanged: (i) => setState(() => _tab = i),
              ),
              const SizedBox(height: 18),
              AnimatedSwitcher(
                duration: const Duration(milliseconds: 180),
                child: switch (_tab) {
                  0 => Column(
                      key: const ValueKey('p_url'),
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text('插件或订阅地址', style: TextStyle(color: c.text, fontSize: 13.5, fontWeight: FontWeight.w700)),
                        const SizedBox(height: 6),
                        Text('支持 subscription.json、.idjplugin 与 MusicFree plugins.json',
                        Text('支持 subscription.json、.idjplugin、MusicFree plugins.json 或 .m3u 直播链接',
                            style: TextStyle(color: c.secondary, fontSize: 12)),
                        const SizedBox(height: 12),
                        YMTextField(
                          controller: _urlCtrl,
                          placeholder: 'https://example.com/subscription.json',
                          leadingIcon: Icons.link_rounded,
                          mono: true,
                          onSubmitted: (_) => _importUrl(),
                        ),
                        const SizedBox(height: 18),
                        Row(
                          children: [
                            YMAsyncButton(
                              label: '导入本地文件 / 备份',
                              loadingLabel: '导入中…',
                              icon: Icons.folder_open_rounded,
                              height: 38,
                              onPressed: _pickFile,
                            ),
                            const Spacer(),
                            YMAsyncButton(
                              label: '立即导入',
                              loadingLabel: '正在拉取…',
                              icon: Icons.download_rounded,
                              filled: true,
                              height: 38,
                              loading: widget.ctrl.importingSource,
                              onPressed: _importUrl,
                            ),
                          ],
                        ),
                      ],
                    ),
                  _ => Column(
                  1 => Column(
                      key: const ValueKey('p_paste'),
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text('直接粘贴插件包 JSON',
                        Text('直接粘贴插件包 JSON、TVBox 配置或 M3U 列表',
                            style: TextStyle(color: c.text, fontSize: 13.5, fontWeight: FontWeight.w700)),
                        const SizedBox(height: 10),
                        Container(
                          height: 164,
                          decoration: BoxDecoration(
                            color: c.surface,
                            borderRadius: BorderRadius.circular(14),
                            border: Border.all(color: c.hairline),
                          ),
                          padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                          child: TextField(
                            controller: _pasteCtrl,
                            maxLines: null,
                            expands: true,
                            style: IdjFonts.monoStyle(color: c.text, fontSize: 12, height: 1.4),
                            decoration: InputDecoration(
                              border: InputBorder.none,
                              hintText: '粘贴 .idjplugin 全文 JSON…',
                              hintText: '粘贴 .idjplugin 全文 / TVBox JSON / #EXTM3U 直播源…',
                              hintStyle: TextStyle(color: c.tertiary, fontSize: 12.5),
                            ),
                          ),
                        ),
                        const SizedBox(height: 16),
                        Row(
                          children: [
                            YMAsyncButton(
                              label: '选择本地文件',
                              loadingLabel: '导入中…',
                              icon: Icons.upload_file_rounded,
                              height: 38,
                              onPressed: _pickFile,
                            ),
                            const Spacer(),
                            YMAsyncButton(
                              label: '解析并安装',
                              loadingLabel: '安装中…',
                              icon: Icons.check_rounded,
                              filled: true,
                              height: 38,
                              onPressed: _importPasted,
                            ),
                          ],
                        ),
                      ],
                    ),
                  _ => Column(
                      key: const ValueKey('p_cms'),
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text('添加公开苹果 CMS (MacCMS v10) 采集站',
                            style: TextStyle(color: c.text, fontSize: 13.5, fontWeight: FontWeight.w700)),
                        const SizedBox(height: 6),
                        Text('仅支持标准 HTTPS JSON 接口（如 https://example.com/api.php/provide/vod/）',
                            style: TextStyle(color: c.secondary, fontSize: 12)),
                        const SizedBox(height: 12),
                        YMTextField(
                          controller: _cmsNameCtrl,
                          placeholder: '站点显示名称（例如：XX 资源站）',
                          leadingIcon: Icons.label_outline_rounded,
                        ),
                        const SizedBox(height: 10),
                        YMTextField(
                          controller: _cmsApiCtrl,
                          placeholder: 'https://example.com/api.php/provide/vod/',
                          leadingIcon: Icons.dns_rounded,
                          mono: true,
                          onSubmitted: (_) => _addCms(),
                        ),
                        const SizedBox(height: 12),
                        Row(
                          children: [
                            Text('标记为成人片源（18+）', style: TextStyle(color: c.text, fontSize: 13, fontWeight: FontWeight.w600)),
                            const SizedBox(width: 10),
                            YMToggleSwitch(value: _cmsAdult, onChanged: (v) => setState(() => _cmsAdult = v)),
                            const Spacer(),
                            YMAsyncButton(
                              label: '添加采集站',
                              loadingLabel: '添加中…',
                              icon: Icons.add_rounded,
                              filled: true,
                              height: 38,
                              onPressed: _addCms,
                            ),
                          ],
                        ),
                      ],
                    ),
                },
              ),
            ],
          ),
        ),
      ),
    );
  }
}

/// Per-plugin Settings, Extra Mirror Domains & Login Management Modal (mobile parity).
class PluginConfigDialog extends StatefulWidget {
  final AppController ctrl;
  final String pluginId;

  const PluginConfigDialog({
    super.key,
    required this.ctrl,
    required this.pluginId,
  });

  @override
  State<PluginConfigDialog> createState() => _PluginConfigDialogState();
}

class _PluginConfigDialogState extends State<PluginConfigDialog> {
  final Map<String, TextEditingController> _settingCtrls = {};
  final _domainCtrl = TextEditingController();

  InstalledPlugin? get _plugin => widget.ctrl.plugins.where((p) => p.id == widget.pluginId).firstOrNull;

  @override
  void initState() {
    super.initState();
    final pl = _plugin;
    if (pl != null) {
      for (final spec in pl.settingSpecs) {
        final cur = pl.settings[spec.key] ?? spec.defaultValue ?? '';
        _settingCtrls[spec.key] = TextEditingController(text: cur);
      }
    }
  }

  @override
  void dispose() {
    for (final c in _settingCtrls.values) {
      c.dispose();
    }
    _domainCtrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final ctrl = widget.ctrl;
    final pl = _plugin;
    if (pl == null) {
      return const SizedBox.shrink();
    }
    final prof = ctrl.accountProfiles[pl.id];

    return Dialog(
      backgroundColor: Colors.transparent,
      child: YMDockSurface(
        radius: 24,
        padding: const EdgeInsets.all(24),
        child: SizedBox(
          width: 560,
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxHeight: 620),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Container(
                      width: 36,
                      height: 36,
                      decoration: BoxDecoration(color: c.accentSoft, borderRadius: BorderRadius.circular(11)),
                      child: Icon(Icons.tune_rounded, color: c.accent, size: 20),
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text('${pl.name} · 插件配置',
                              style: TextStyle(color: c.text, fontSize: 16.5, fontWeight: FontWeight.w800)),
                          Text('v${pl.version} · ${pl.id} · ${pl.author}',
                              maxLines: 1,
                              overflow: TextOverflow.ellipsis,
                              style: IdjFonts.monoStyle(color: c.secondary, fontSize: 11.5)),
                        ],
                      ),
                    ),
                    IconButton(
                      visualDensity: VisualDensity.compact,
                      onPressed: () => Navigator.of(context).pop(),
                      icon: Icon(Icons.close_rounded, color: c.secondary, size: 20),
                    ),
                  ],
                ),
                const SizedBox(height: 14),
                Divider(color: c.hairline, height: 1),
                const SizedBox(height: 14),
                Flexible(
                  child: SingleChildScrollView(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        // Account quick section if allowsLogin
                        if (pl.allowsLogin) ...[
                          Text('账号与登录态', style: TextStyle(color: c.text, fontSize: 13.5, fontWeight: FontWeight.w700)),
                          const SizedBox(height: 8),
                          Container(
                            padding: const EdgeInsets.all(12),
                            decoration: BoxDecoration(
                              color: c.surface,
                              borderRadius: BorderRadius.circular(14),
                              border: Border.all(color: c.hairline),
                            ),
                            child: Row(
                              children: [
                                Expanded(
                                  child: Text(
                                    prof != null
                                        ? '已登录：${prof.nickname}${prof.cookieCount > 0 ? "（会话 ${prof.cookieCount} 项）" : ""}'
                                        : '尚未登录该插件账号',
                                    style: TextStyle(
                                      color: prof != null ? c.accent : c.secondary,
                                      fontSize: 13,
                                      fontWeight: FontWeight.w600,
                                    ),
                                  ),
                                ),
                                YMAsyncButton(
                                  label: prof != null ? '重新登录 / Cookie' : '账号登录',
                                  focused: true,
                                  height: 30,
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
                                    if (mounted) setState(() {});
                                  },
                                ),
                              ],
                            ),
                          ),
                          const SizedBox(height: 18),
                        ],

                        // Plugin custom manifest settings
                        if (pl.settingSpecs.isNotEmpty) ...[
                          Row(
                            children: [
                              Text('插件参数设置', style: TextStyle(color: c.text, fontSize: 13.5, fontWeight: FontWeight.w700)),
                              const Spacer(),
                              YMAsyncButton(
                                label: '保存参数',
                                loadingLabel: '保存中…',
                                filled: true,
                                height: 30,
                                onPressed: () async {
                                  final map = <String, String>{};
                                  for (final e in _settingCtrls.entries) {
                                    map[e.key] = e.value.text;
                                  }
                                  await ctrl.updatePluginSettings(pl.id, map);
                                  if (mounted) setState(() {});
                                },
                              ),
                            ],
                          ),
                          const SizedBox(height: 10),
                          ...pl.settingSpecs.map((spec) {
                            final tc = _settingCtrls[spec.key]!;
                            return Padding(
                              padding: const EdgeInsets.only(bottom: 10),
                              child: Column(
                                crossAxisAlignment: CrossAxisAlignment.start,
                                children: [
                                  Text(spec.name, style: TextStyle(color: c.secondary, fontSize: 12, fontWeight: FontWeight.w600)),
                                  const SizedBox(height: 5),
                                  if (spec.kind == 'select' && spec.options.isNotEmpty)
                                    Wrap(
                                      spacing: 6,
                                      runSpacing: 6,
                                      children: spec.options.map((opt) {
                                        final on = tc.text == opt;
                                        return YMControlSurface(
                                          radius: 999,
                                          height: 30,
                                          focused: on,
                                          padding: const EdgeInsets.symmetric(horizontal: 12),
                                          onTap: () => setState(() => tc.text = opt),
                                          child: Center(
                                            widthFactor: 1.0,
                                            child: Text(opt,
                                                style: TextStyle(
                                                    color: on ? c.accent : c.secondary,
                                                    fontSize: 12,
                                                    fontWeight: on ? FontWeight.w700 : FontWeight.w500)),
                                          ),
                                        );
                                      }).toList(),
                                    )
                                  else
                                    YMTextField(
                                      controller: tc,
                                      placeholder: spec.defaultValue ?? spec.key,
                                      obscureText: spec.kind == 'secret',
                                    ),
                                ],
                              ),
                            );
                          }),
                          const SizedBox(height: 12),
                        ],

                        // Authorized Domains & Mirror Domains
                        Text('授权访问域名（站点更换镜像时可在此追加）',
                            style: TextStyle(color: c.text, fontSize: 13.5, fontWeight: FontWeight.w700)),
                        const SizedBox(height: 8),
                        Wrap(
                          spacing: 6,
                          runSpacing: 6,
                          children: [
                            ...pl.httpDomains.map((d) => Container(
                                  padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 4),
                                  decoration: BoxDecoration(
                                    color: c.surface,
                                    borderRadius: BorderRadius.circular(8),
                                    border: Border.all(color: c.hairline),
                                  ),
                                  child: Text(d, style: IdjFonts.monoStyle(color: c.secondary, fontSize: 11.5)),
                                )),
                            ...pl.extraDomains.map((d) => Container(
                                  padding: const EdgeInsets.fromLTRB(9, 3, 4, 3),
                                  decoration: BoxDecoration(
                                    color: c.accentSoft,
                                    borderRadius: BorderRadius.circular(8),
                                    border: Border.all(color: c.accent.withValues(alpha: 0.45)),
                                  ),
                                  child: Row(
                                    mainAxisSize: MainAxisSize.min,
                                    children: [
                                      Text(d, style: IdjFonts.monoStyle(color: c.accent, fontSize: 11.5, fontWeight: FontWeight.w700)),
                                      const SizedBox(width: 4),
                                      GestureDetector(
                                        onTap: () async {
                                          await ctrl.removePluginExtraDomain(pl.id, d);
                                          if (mounted) setState(() {});
                                        },
                                        child: Icon(Icons.close_rounded, size: 14, color: c.accent),
                                      ),
                                    ],
                                  ),
                                )),
                          ],
                        ),
                        const SizedBox(height: 10),
                        Row(
                          children: [
                            Expanded(
                              child: YMTextField(
                                controller: _domainCtrl,
                                placeholder: '添加镜像域名（如 mirror.example.com）',
                                leadingIcon: Icons.public_rounded,
                                mono: true,
                              ),
                            ),
                            const SizedBox(width: 8),
                            YMAsyncButton(
                              label: '授权域名',
                              loadingLabel: '添加中…',
                              focused: true,
                              height: 38,
                              onPressed: () async {
                                final ok = await ctrl.addPluginExtraDomain(pl.id, _domainCtrl.text);
                                if (ok && mounted) {
                                  _domainCtrl.clear();
                                  setState(() {});
                                }
                              },
                            ),
                          ],
                        ),
                      ],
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

/// Clean Modal for importing Live M3U / TVBox JSON sources (replaces cramped header text field).
class AddLiveSourceDialog extends StatefulWidget {
  final AppController ctrl;
  const AddLiveSourceDialog({super.key, required this.ctrl});

  @override
  State<AddLiveSourceDialog> createState() => _AddLiveSourceDialogState();
}

class _AddLiveSourceDialogState extends State<AddLiveSourceDialog> {
  int _tab = 0;
  final _nameCtrl = TextEditingController();
  final _urlCtrl = TextEditingController();
  final _pasteCtrl = TextEditingController();

  @override
  void dispose() {
    _nameCtrl.dispose();
    _urlCtrl.dispose();
    _pasteCtrl.dispose();
    super.dispose();
  }

  Future<void> _importUrl() async {
    final u = _urlCtrl.text.trim();
    if (u.isEmpty) {
      widget.ctrl.showToast('请输入 M3U / TXT 或 TVBox 多仓 JSON 链接');
      return;
    }
    final ok = await widget.ctrl.importLiveUrl(u, name: _nameCtrl.text);
    if (ok && mounted) Navigator.of(context).pop(true);
  }

  Future<void> _importPasted() async {
    final text = _pasteCtrl.text.trim();
    if (text.isEmpty) {
      widget.ctrl.showToast('请先粘贴 M3U 或 TVBox JSON 内容');
      return;
    }
    final ok = await widget.ctrl.importLiveText(text, name: _nameCtrl.text);
    if (ok && mounted) Navigator.of(context).pop(true);
  }

  Future<void> _pickFile() async {
    final res = await FilePicker.platform.pickFiles(
      type: Platform.isMacOS ? FileType.any : FileType.custom,
      allowedExtensions: Platform.isMacOS ? null : ['m3u', 'm3u8', 'json', 'txt'],
    );
    final path = res?.files.single.path;
    if (path == null) return;
    await widget.ctrl.handleDroppedFile(path);
    if (mounted) Navigator.of(context).pop(true);
  }

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    return Dialog(
      backgroundColor: Colors.transparent,
      child: YMDockSurface(
        radius: 24,
        padding: const EdgeInsets.all(24),
        child: SizedBox(
          width: 560,
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Container(
                    width: 36,
                    height: 36,
                    decoration: BoxDecoration(color: c.accentSoft, borderRadius: BorderRadius.circular(11)),
                    child: Icon(Icons.live_tv_rounded, color: c.accent, size: 20),
                  ),
                  const SizedBox(width: 12),
                  Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text('导入直播源 / TVBox 配置',
                          style: TextStyle(color: c.text, fontSize: 17, fontWeight: FontWeight.w800)),
                      Text('支持 M3U/M3U8、TXT 频道表与 TVBox 单/多仓 JSON 配置',
                          style: TextStyle(color: c.secondary, fontSize: 11.5)),
                    ],
                  ),
                  const Spacer(),
                  IconButton(
                    visualDensity: VisualDensity.compact,
                    onPressed: () => Navigator.of(context).pop(false),
                    icon: Icon(Icons.close_rounded, color: c.secondary, size: 20),
                  ),
                ],
              ),
              const SizedBox(height: 16),
              YMSegmentedTabs(
                labels: const ['在线订阅链接', '粘贴 M3U / JSON'],
                selectedIndex: _tab,
                onChanged: (i) => setState(() => _tab = i),
              ),
              const SizedBox(height: 16),
              if (_tab == 0) ...[
                YMTextField(
                  controller: _urlCtrl,
                  placeholder: 'https://example.com/iptv.m3u 或 http://.../json.txt',
                  leadingIcon: Icons.link_rounded,
                  mono: true,
                  onSubmitted: (_) => _importUrl(),
                ),
                const SizedBox(height: 16),
                Row(
                  children: [
                    YMAsyncButton(
                      label: '导入本地 .m3u / .json',
                      loadingLabel: '导入中…',
                      icon: Icons.folder_open_rounded,
                      height: 38,
                      onPressed: _pickFile,
                    ),
                    const Spacer(),
                    YMAsyncButton(
                      label: '立即导入',
                      loadingLabel: '解析中…',
                      icon: Icons.download_rounded,
                      filled: true,
                      height: 38,
                      loading: widget.ctrl.importingSource,
                      onPressed: _importUrl,
                    ),
                  ],
                ),
              ] else ...[
                YMTextField(
                  controller: _nameCtrl,
                  placeholder: '列表名称（可选，例如：高清电视直播）',
                  leadingIcon: Icons.label_outline_rounded,
                ),
                const SizedBox(height: 10),
                Container(
                  height: 150,
                  decoration: BoxDecoration(
                    color: c.surface,
                    borderRadius: BorderRadius.circular(14),
                    border: Border.all(color: c.hairline),
                  ),
                  padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
                  child: TextField(
                    controller: _pasteCtrl,
                    maxLines: null,
                    expands: true,
                    style: IdjFonts.monoStyle(color: c.text, fontSize: 12, height: 1.4),
                    decoration: InputDecoration(
                      border: InputBorder.none,
                      hintText: '直接粘贴 #EXTM3U 文本或 TVBox JSON…',
                      hintStyle: TextStyle(color: c.tertiary, fontSize: 12.5),
                    ),
                  ),
                ),
                const SizedBox(height: 14),
                Row(
                  mainAxisAlignment: MainAxisAlignment.end,
                  children: [
                    YMAsyncButton(
                      label: '解析并保存',
                      loadingLabel: '保存中…',
                      icon: Icons.check_rounded,
                      filled: true,
                      height: 38,
                      onPressed: _importPasted,
                    ),
                  ],
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}
