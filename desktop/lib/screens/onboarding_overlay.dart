import 'dart:io';
import 'package:file_picker/file_picker.dart';
import 'package:material_ui/material_ui.dart';
import '../core/app_controller.dart';
import '../theme/doodle_kit.dart';
import '../theme/idj_theme.dart';
import '../widgets/desktop_chrome.dart';

/// First-Launch Interactive Onboarding Guide (Obsidian Doodle 3-step modal):
/// Step 0: Welcome & Zero-Builtin Shell Overview
/// Step 1: One-step Source / Mobile `.idjbackup` Import with live slow-network progress
/// Step 2: OS-tailored Desktop Shortcuts, Horizontal Wheel Bar, Mini Window & System Tray
class OnboardingOverlay extends StatefulWidget {
  final AppController ctrl;
  const OnboardingOverlay({super.key, required this.ctrl});

  @override
  State<OnboardingOverlay> createState() => _OnboardingOverlayState();
}

class _OnboardingOverlayState extends State<OnboardingOverlay> {
  int _step = 0;
  final _urlCtrl = TextEditingController();

  @override
  void dispose() {
    _urlCtrl.dispose();
    super.dispose();
  }

  Future<void> _pickLocalFile() async {
    final res = await FilePicker.platform.pickFiles(
      type: Platform.isMacOS ? FileType.any : FileType.custom,
      allowedExtensions: Platform.isMacOS ? null : ['idjplugin', 'idjbackup', 'json', 'js', 'm3u', 'm3u8'],
    );
    final path = res?.files.single.path;
    if (path != null) {
      await widget.ctrl.handleDroppedFile(path);
    }
  }

  Future<void> _submitUrl() async {
    final url = _urlCtrl.text.trim();
    if (url.isEmpty) return;
    final ok = await widget.ctrl.importUrlSmart(url);
    if (ok && mounted) {
      _urlCtrl.clear();
    }
  }

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final ctrl = widget.ctrl;
    final shortcutKey = Platform.isMacOS ? '⌘K' : 'Ctrl+K';

    return Container(
      color: Colors.black.withValues(alpha: 0.72),
      alignment: Alignment.center,
      padding: const EdgeInsets.all(28),
      child: ConstrainedBox(
        constraints: const BoxConstraints(maxWidth: 660),
        child: YMDockSurface(
          radius: 24,
          padding: const EdgeInsets.fromLTRB(28, 24, 28, 22),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              // Top bar: brand + step pill + skip
              Row(
                children: [
                  ClipRRect(
                    borderRadius: BorderRadius.circular(10),
                    child: Image.asset('assets/app_icon.png', width: 32, height: 32),
                  ),
                  const SizedBox(width: 10),
                  Text(
                    'i短剧 桌面版 · 快速上手',
                    style: TextStyle(color: c.text, fontSize: 16, fontWeight: FontWeight.w800),
                  ),
                  const SizedBox(width: 10),
                  Container(
                    padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 3),
                    decoration: BoxDecoration(
                      color: c.accentSoft,
                      borderRadius: BorderRadius.circular(999),
                    ),
                    child: Text(
                      '${_step + 1} / 3',
                      style: IdjFonts.monoStyle(color: c.accent, fontSize: 11.5, fontWeight: FontWeight.w800),
                    ),
                  ),
                  const Spacer(),
                  MouseRegion(
                    cursor: SystemMouseCursors.click,
                    child: GestureDetector(
                      onTap: ctrl.completeOnboarding,
                      child: Padding(
                        padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 4),
                        child: Text('跳过引导', style: TextStyle(color: c.secondary, fontSize: 12.5)),
                      ),
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 20),

              // Step body
              AnimatedSwitcher(
                duration: const Duration(milliseconds: 200),
                child: switch (_step) {
                  0 => _buildStepWelcome(c),
                  1 => _buildStepImport(c, ctrl),
                  _ => _buildStepTips(c, shortcutKey),
                },
              ),

              const SizedBox(height: 22),
              Divider(color: c.hairline, height: 1),
              const SizedBox(height: 16),

              // Footer navigation
              Row(
                children: [
                  // Step dots
                  Row(
                    children: List.generate(3, (i) {
                      final active = i == _step;
                      return GestureDetector(
                        onTap: () => setState(() => _step = i),
                        child: AnimatedContainer(
                          duration: const Duration(milliseconds: 180),
                          margin: const EdgeInsets.only(right: 6),
                          width: active ? 22 : 7,
                          height: 7,
                          decoration: BoxDecoration(
                            color: active ? c.accent : c.tertiary.withValues(alpha: 0.35),
                            borderRadius: BorderRadius.circular(999),
                          ),
                        ),
                      );
                    }),
                  ),
                  const Spacer(),
                  if (_step > 0) ...[
                    YMControlSurface(
                      radius: 999,
                      height: 38,
                      padding: const EdgeInsets.symmetric(horizontal: 16),
                      onTap: () => setState(() => _step--),
                      child: Center(
                        widthFactor: 1.0,
                        child: Text('上一步', style: TextStyle(color: c.text, fontSize: 13, fontWeight: FontWeight.w600)),
                      ),
                    ),
                    const SizedBox(width: 10),
                  ],
                  MouseRegion(
                    cursor: SystemMouseCursors.click,
                    child: GestureDetector(
                      onTap: () {
                        if (_step < 2) {
                          setState(() => _step++);
                        } else {
                          ctrl.completeOnboarding();
                        }
                      },
                      child: Container(
                        height: 38,
                        padding: const EdgeInsets.symmetric(horizontal: 22),
                        alignment: Alignment.center,
                        decoration: BoxDecoration(
                          color: c.accent,
                          borderRadius: BorderRadius.circular(999),
                        ),
                        child: Text(
                          _step < 2 ? '下一步' : '开始使用 i短剧',
                          style: TextStyle(color: c.onAccent, fontSize: 13.5, fontWeight: FontWeight.w800),
                        ),
                      ),
                    ),
                  ),
                ],
              ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _buildStepWelcome(IdjColors c) {
    final cards = [
      (Icons.extension_outlined, '零内置纯净空壳', '不内置任何第三方内容源，支持 .idjplugin 沙箱插件、订阅源与 MusicFree 自由扩展。'),
      (Icons.extension_outlined, '零内置纯净空壳', '不内置任何第三方内容源，支持 .idjplugin 沙箱插件、订阅源、MusicFree、M3U 与采集站自由扩展。'),
      (Icons.sync_rounded, '与手机端 100% 互通', '直接导入 iOS / Android 导出的 .idjbackup 备份或配置 WebDAV，无缝同步片源、历史、收藏与 NAS。'),
      (Icons.picture_in_picture_alt_rounded, '9:16 竖屏小窗 & 预缓冲', '置顶摸鱼小窗、滚轮切集、全局默认倍速与弹幕设置，后台提前预载后续剧集实现零等待切集。'),
      (Icons.headphones_rounded, '译梦音乐 & 四协议 NAS', '聚合音源 + Navidrome / Emby / Jellyfin / 飞牛音乐，同步歌词、7 段 EQ 与可折叠拖动迷你条。'),
    ];

    return Column(
      key: const ValueKey('step0'),
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          '欢迎来到 i短剧 桌面放映厅',
          style: TextStyle(color: c.text, fontSize: 22, fontWeight: FontWeight.w800, letterSpacing: -0.3),
        ),
        const SizedBox(height: 6),
        Text(
          'Rust 本地解密代理内核 + 桌面原生级播放体验，只需 1 分钟即可开始追剧听歌。',
          style: TextStyle(color: c.secondary, fontSize: 13.5, height: 1.5),
        ),
        const SizedBox(height: 18),
        GridView.builder(
          shrinkWrap: true,
          physics: const NeverScrollableScrollPhysics(),
          itemCount: cards.length,
          gridDelegate: const SliverGridDelegateWithFixedCrossAxisCount(
            crossAxisCount: 2,
            crossAxisSpacing: 12,
            mainAxisSpacing: 12,
            mainAxisExtent: 108,
          ),
          itemBuilder: (_, i) {
            final item = cards[i];
            return Container(
              padding: const EdgeInsets.all(14),
              decoration: BoxDecoration(
                color: c.surface.withValues(alpha: 0.78),
                borderRadius: BorderRadius.circular(14),
                border: Border.all(color: c.hairline),
              ),
              child: Column(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Row(
                    children: [
                      Icon(item.$1, size: 17, color: c.accent),
                      const SizedBox(width: 7),
                      Text(item.$2, style: TextStyle(color: c.text, fontSize: 13.5, fontWeight: FontWeight.w700)),
                    ],
                  ),
                  const SizedBox(height: 6),
                  Text(
                    item.$3,
                    maxLines: 3,
                    overflow: TextOverflow.ellipsis,
                    style: TextStyle(color: c.secondary, fontSize: 12, height: 1.4),
                  ),
                ],
              ),
            );
          },
        ),
      ],
    );
  }

  Widget _buildStepImport(IdjColors c, AppController ctrl) {
    final totalInstalled = ctrl.plugins.length + ctrl.musicPlugins.length;
    final totalInstalled = ctrl.plugins.length + ctrl.musicPlugins.length + ctrl.maccmsSites.length;
    return Column(
      key: const ValueKey('step1'),
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          '接入片源或同步手机备份',
          style: TextStyle(color: c.text, fontSize: 21, fontWeight: FontWeight.w800),
        ),
        const SizedBox(height: 6),
        Text(
          '粘贴你的插件订阅链接，或直接选择手机端导出的 .idjbackup / .idjplugin 文件（也可稍后随时拖入窗口导入）。',
          style: TextStyle(color: c.secondary, fontSize: 13, height: 1.5),
        ),
        const SizedBox(height: 18),
        Row(
          children: [
            Expanded(
              child: YMTextField(
                controller: _urlCtrl,
                placeholder: '粘贴订阅地址 (subscription.json) / .idjplugin / MusicFree 链接',
                leadingIcon: Icons.link_rounded,
                onSubmitted: (_) => _submitUrl(),
              ),
            ),
            const SizedBox(width: 10),
            ImportActionButton(
              ctrl: ctrl,
              label: '立即导入',
              onTap: _submitUrl,
            ),
          ],
        ),
        if (ctrl.importingSource) ...[
          const SizedBox(height: 10),
          Row(
            children: [
              Icon(Icons.hourglass_top_rounded, size: 14, color: c.accent),
              const SizedBox(width: 6),
              Expanded(
                child: Text(
                  ctrl.importingElapsedSec >= 8
                      ? '${ctrl.importingStatusText}（${ctrl.importingElapsedSec}s · 当前网络较慢，仍在等待远端响应）'
                      : '${ctrl.importingStatusText}（${ctrl.importingElapsedSec}s）',
                  style: TextStyle(color: c.accent, fontSize: 12.5, fontWeight: FontWeight.w600),
                ),
              ),
            ],
          ),
        ],
        const SizedBox(height: 14),
        Row(
          children: [
            YMAsyncButton(
              label: '导入本地 .idjplugin / .idjbackup 备份',
              loadingLabel: '正在解析导入…',
              icon: Icons.folder_open_rounded,
              radius: 12,
              height: 38,
              loading: ctrl.importingSource,
              padding: const EdgeInsets.symmetric(horizontal: 14),
              onPressed: _pickLocalFile,
            ),
            const Spacer(),
            if (totalInstalled > 0)
              Container(
                padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 6),
                decoration: BoxDecoration(
                  color: c.ok.withValues(alpha: 0.16),
                  borderRadius: BorderRadius.circular(999),
                  border: Border.all(color: c.ok.withValues(alpha: 0.45)),
                ),
                child: Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Icon(Icons.check_circle_rounded, size: 14, color: c.ok),
                    const SizedBox(width: 5),
                    Text('已接入 $totalInstalled 个片源',
                        style: TextStyle(color: c.ok, fontSize: 12.5, fontWeight: FontWeight.w700)),
                  ],
                ),
              ),
          ],
        ),
        const SizedBox(height: 14),
        Container(
          padding: const EdgeInsets.all(12),
          decoration: BoxDecoration(
            color: c.surface.withValues(alpha: 0.65),
            borderRadius: BorderRadius.circular(12),
            border: Border.all(color: c.hairline),
          ),
          child: Row(
            children: [
              Icon(Icons.info_outline_rounded, size: 16, color: c.secondary),
              const SizedBox(width: 8),
              Expanded(
                child: Text(
                  '小贴士：如果手机端已配置好所有片源，在手机「我的 → 备份与同步」导出 .idjbackup 拖进这里即可一键复刻全部片源和进度。',
                  style: TextStyle(color: c.secondary, fontSize: 12, height: 1.45),
                ),
              ),
            ],
          ),
        ),
      ],
    );
  }

  Widget _buildStepTips(IdjColors c, String shortcutKey) {
    final tips = [
      (
        Icons.swap_horiz_rounded,
        '顶部片源栏：直接滚轮横滑 + 排序隐藏',
        '导入很多源时，鼠标放在顶部栏直接上下滚动滚轮即可横向滑动（也有左右箭头）；点右侧「管理」随时置顶、排序或收起不常用的源。',
      ),
      (
        Icons.smart_display_outlined,
        '短剧 / 直播 / 漫画沉浸快捷键',
        '短剧竖屏滚轮切集、长按 2.0×、按 P 弹出小窗；电视直播与漫画按 F 进入沉浸全屏，漫画按 Space 自动滚动翻页。',
      ),
      (
        Icons.search_rounded,
        '全局秒搜 $shortcutKey · 可拖动音乐迷你条',
        '按下 $shortcutKey 聚合检索全站剧集与音乐；底部音乐迷你条可自由拖动或点击收起为边缘悬浮胶囊，看漫画绝不遮挡。',
      ),
      (
        Icons.desktop_windows_rounded,
        Platform.isMacOS ? '菜单栏托盘 & 独立悬浮窗' : '右上角窗口栏 & 系统托盘常驻',
        Platform.isMacOS
            ? '点击菜单栏图标可一键呼出/暂停；独立悬浮窗支持拖动、透明度和游戏超置顶。'
            : '右上角随时最小化到托盘、最大化或关闭；右键右下角系统托盘图标可一键恢复、暂停或彻底退出。',
      ),
    ];

    return Column(
      key: const ValueKey('step2'),
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Text(
          '桌面效率操作速览',
          style: TextStyle(color: c.text, fontSize: 21, fontWeight: FontWeight.w800),
        ),
        const SizedBox(height: 6),
        Text(
          '记住这几个顺手交互，PC 追短剧比手机更爽（之后随时可在「我的 → 设置与同步」重看引导）。',
          style: TextStyle(color: c.secondary, fontSize: 13),
        ),
        const SizedBox(height: 14),
        ...tips.map((t) => Container(
              margin: const EdgeInsets.only(bottom: 9),
              padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 11),
              decoration: BoxDecoration(
                color: c.surface.withValues(alpha: 0.72),
                borderRadius: BorderRadius.circular(13),
                border: Border.all(color: c.hairline),
              ),
              child: Row(
                crossAxisAlignment: CrossAxisAlignment.start,
                children: [
                  Container(
                    width: 30,
                    height: 30,
                    decoration: BoxDecoration(color: c.accentSoft, borderRadius: BorderRadius.circular(9)),
                    child: Icon(t.$1, color: c.accent, size: 17),
                  ),
                  const SizedBox(width: 12),
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        Text(t.$2, style: TextStyle(color: c.text, fontSize: 13.5, fontWeight: FontWeight.w700)),
                        const SizedBox(height: 2),
                        Text(t.$3, style: TextStyle(color: c.secondary, fontSize: 12, height: 1.4)),
                      ],
                    ),
                  ),
                ],
              ),
            )),
      ],
    );
  }
}
