part of '../plugins_screen.dart';

extension _PluginsScreenSettingsExt on _PluginsScreenState {
  // ==================== 2. 运行日志 (Live Rust Sandbox Console) ====================

  Widget _buildLogsConsole(IdjColors c, AppController ctrl) {
    final selectedId = _selectedLogPluginId ?? ctrl.plugins.firstOrNull?.id;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        YMDoodleSectionHeader(
          title: '本地沙箱与代理日志',
          note: '127.0.0.1:${ctrl.core?.proxyPort ?? 0}',
          trailing: Row(
            mainAxisSize: MainAxisSize.min,
            children: [
              YMAsyncButton(label: '刷新', loadingLabel: '刷新中…', height: 32, onPressed: () => ctrl.refreshLogs()),
              const SizedBox(width: 8),
              YMAsyncButton(
                label: '清空',
                loadingLabel: '清空中…',
                height: 32,
                onPressed: () async {
                  await ctrl.core?.invoke('logs.clear');
                  await ctrl.refreshLogs();
                  ctrl.showToast('已清空运行日志');
                },
              ),
              if (selectedId != null) ...[
                const SizedBox(width: 8),
                YMAsyncButton(
                  label: '测试解析',
                  loadingLabel: '测试中…',
                  filled: true,
                  height: 32,
                  onPressed: () => ctrl.testPlugin(selectedId),
                ),
              ],
            ],
          ),
        ),
        const SizedBox(height: 12),
        Expanded(
          child: YMDockSurface(
            radius: 16,
            padding: const EdgeInsets.all(14),
            child: ctrl.logs.isEmpty
                ? Center(
                    child: Text('暂无沙箱运行日志', style: TextStyle(color: c.tertiary, fontSize: 13)),
                  )
                : ListView.builder(
                    itemCount: ctrl.logs.length,
                    itemBuilder: (_, i) {
                      final entry = ctrl.logs[i];
                      final lvlColor = switch (entry.level) {
                        'OK' => c.accent,
                        'ERR' => c.danger,
                        'WARN' => c.accentWarm,
                        _ => c.secondary,
                      };
                      final dt = DateTime.fromMillisecondsSinceEpoch(entry.tsMs);
                      final ts =
                          '${dt.hour.toString().padLeft(2, '0')}:${dt.minute.toString().padLeft(2, '0')}:${dt.second.toString().padLeft(2, '0')}';
                      return Padding(
                        padding: const EdgeInsets.only(bottom: 6),
                        child: SelectableText.rich(
                          TextSpan(
                            style: TextStyle(
                              color: c.text,
                              fontSize: 12.2,
                              fontFamily: IdjFonts.mono,
                              fontFamilyFallback: IdjFonts.monoFallback,
                              height: 1.45,
                            ),
                            children: [
                              TextSpan(
                                text: '$ts ',
                                style: TextStyle(color: c.tertiary),
                              ),
                              TextSpan(
                                text: '[${entry.level}] ',
                                style: TextStyle(color: lvlColor, fontWeight: FontWeight.w700),
                              ),
                              TextSpan(
                                text: '(${entry.scope}) ',
                                style: TextStyle(color: c.secondary),
                              ),
                              TextSpan(text: entry.message),
                            ],
                          ),
                        ),
                      );
                    },
                  ),
          ),
        ),
      ],
    );
  }

  // ==================== 3. 设置与同步 (Adult Toggle + Modules + Kernel + WebDAV) ====================

  Widget _buildSettingsAndSync(IdjColors c, AppController ctrl) {
    return Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Expanded(
          child: ListView(
            padding: const EdgeInsets.only(right: 24, bottom: 92),
            children: [
              const YMDoodleSectionHeader(title: '内容与可选模块'),
              const SizedBox(height: 10),
              _SettingSwitchRow(
                title: '显示成人内容（18+ 片源）',
                subtitle: '开启后显示已安装的 adult 插件（如黄果短剧），请确认您已满 18 周岁',
                value: ctrl.settings.showAdult,
                onChanged: (v) => ctrl.updateSettings(ctrl.settings.copyWith(showAdult: v)),
              ),
              _SettingSwitchRow(
                title: '启用 Telegram 频道标签',
                subtitle: '在左侧导航栏显示 Telegram 频道动态入口（支持公开频道、TG API 原画大视频与内置看图）',
                value: ctrl.settings.enableTelegram,
                onChanged: (v) => ctrl.updateSettings(ctrl.settings.copyWith(enableTelegram: v)),
              ),
              _SettingSwitchRow(
                title: '启用 TVBox / 直播标签',
                subtitle: '默认关闭，开启后在左侧导航栏显示 TVBox 直播与采集站入口',
                value: ctrl.settings.enableTvbox,
                onChanged: (v) => ctrl.updateSettings(ctrl.settings.copyWith(enableTvbox: v)),
              ),
              _SettingSwitchRow(
                title: '启用 MacCMS 采集站',
                subtitle: '支持用户手动添加公开 HTTPS 采集接口并参与全局聚合搜索',
                value: ctrl.settings.enableMaccms,
                onChanged: (v) => ctrl.updateSettings(ctrl.settings.copyWith(enableMaccms: v)),
              ),
              _SettingSwitchRow(
                title: '允许不安全的订阅/插件地址',
                subtitle: '自建反代专用：允许 http、任意端口、地址内凭证、IP 与内网地址导入插件或订阅（默认关闭）',
                value: ctrl.settings.allowInsecurePluginUrls,
                onChanged: (v) => ctrl.updateSettings(ctrl.settings.copyWith(allowInsecurePluginUrls: v)),
              ),
              const SizedBox(height: 24),
              const YMDoodleSectionHeader(title: '全局播放偏好与弹幕默认设置'),
              const SizedBox(height: 10),
              Container(
                padding: const EdgeInsets.symmetric(vertical: 12),
                decoration: BoxDecoration(
                  border: Border(bottom: BorderSide(color: c.hairline)),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Text(
                          '默认视频播放倍速',
                          style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                        ),
                        Text(
                          '${ctrl.settings.defaultPlaybackSpeed.toStringAsFixed(ctrl.settings.defaultPlaybackSpeed % 1 == 0 ? 1 : 2)}×',
                          style: IdjFonts.monoStyle(color: c.accent, fontSize: 12.5, fontWeight: FontWeight.w700),
                        ),
                      ],
                    ),
                    const SizedBox(height: 2),
                    Text('打开任意剧集或短剧时自动生效，不再需要每次手动调倍速', style: TextStyle(color: c.secondary, fontSize: 12)),
                    const SizedBox(height: 10),
                    Builder(
                      builder: (_) {
                        const speeds = [0.75, 1.0, 1.25, 1.5, 2.0];
                        int bestIdx = 1;
                        double bestDiff = 99;
                        for (int i = 0; i < speeds.length; i++) {
                          final diff = (speeds[i] - ctrl.settings.defaultPlaybackSpeed).abs();
                          if (diff < bestDiff) {
                            bestDiff = diff;
                            bestIdx = i;
                          }
                        }
                        return YMSegmentedTabs(
                          labels: const ['0.75×', '1.0×', '1.25×', '1.5×', '2.0×'],
                          selectedIndex: bestIdx,
                          onChanged: (i) => ctrl.setPlaybackSpeed(speeds[i], persistDefault: true),
                        );
                      },
                    ),
                  ],
                ),
              ),
              _SettingSwitchRow(
                title: '自动连播下一集',
                subtitle: '当前剧集播放完成后自动无缝切换至下一集',
                value: ctrl.settings.autoNextEpisode,
                onChanged: (v) => ctrl.updateSettings(ctrl.settings.copyWith(autoNextEpisode: v)),
              ),
              _SettingSwitchRow(
                title: '播完连刷推荐',
                subtitle: '当前剧集大结局播完后，自动倒计时连播下一季或同源推荐剧集',
                value: ctrl.settings.autoContinueNextDrama,
                onChanged: (v) => ctrl.updateSettings(ctrl.settings.copyWith(autoContinueNextDrama: v)),
              ),
              _SettingSwitchRow(
                title: 'HLS 智能去广告',
                subtitle: '自动识别并过滤 m3u8 播放列表中插播的异源/分段广告切片',
                value: ctrl.settings.hlsAdFilter,
                onChanged: (v) => ctrl.updateSettings(ctrl.settings.copyWith(hlsAdFilter: v)),
              ),
              _SettingSwitchRow(
                title: '硬件加速解码',
                subtitle: 'libmpv GPU 零拷贝纹理直出（macOS VideoToolbox / Windows D3D11）',
                value: ctrl.settings.hardwareDecode,
                onChanged: (v) => ctrl.updateSettings(ctrl.settings.copyWith(hardwareDecode: v)),
              ),
              _SettingSwitchRow(
                title: '默认开启弹幕',
                subtitle: '顶部防碰撞固定轨道渲染，支持红果官方弹幕流与小窗自适应',
                value: ctrl.settings.danmakuEnabled,
                onChanged: (v) => ctrl.updateSettings(ctrl.settings.copyWith(danmakuEnabled: v)),
              ),
              _SettingSwitchRow(
                title: '弹幕避让字幕区',
                subtitle: '自动保留底部约 18% 字幕安全区，防止滚动弹幕遮挡外挂或内嵌字幕',
                value: ctrl.settings.danmakuAvoidSubtitles,
                onChanged: (v) => ctrl.updateSettings(ctrl.settings.copyWith(danmakuAvoidSubtitles: v)),
              ),
              Container(
                padding: const EdgeInsets.symmetric(vertical: 12),
                decoration: BoxDecoration(
                  border: Border(bottom: BorderSide(color: c.hairline)),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Text(
                          '默认弹幕显示区域',
                          style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                        ),
                        Text(
                          '${(ctrl.settings.danmakuTopRatio * 100).round()}% 屏幕顶部',
                          style: IdjFonts.monoStyle(color: c.accent, fontSize: 12, fontWeight: FontWeight.w700),
                        ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    Builder(
                      builder: (_) {
                        const ratios = [0.25, 0.34, 0.50, 0.75, 1.00];
                        int bestIdx = 0;
                        double bestDiff = 99;
                        for (int i = 0; i < ratios.length; i++) {
                          final d = (ratios[i] - ctrl.settings.danmakuTopRatio).abs();
                          if (d < bestDiff) {
                            bestDiff = d;
                            bestIdx = i;
                          }
                        }
                        return YMSegmentedTabs(
                          labels: const ['1/4 屏', '1/3 屏', '半屏', '3/4 屏', '全屏'],
                          selectedIndex: bestIdx,
                          onChanged: (i) => ctrl.updateSettings(ctrl.settings.copyWith(danmakuTopRatio: ratios[i])),
                        );
                      },
                    ),
                    const SizedBox(height: 14),
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Text(
                          '默认弹幕字号',
                          style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                        ),
                        Text(
                          '${ctrl.settings.danmakuFontSize.round()} px',
                          style: IdjFonts.monoStyle(color: c.accent, fontSize: 12.5, fontWeight: FontWeight.w700),
                        ),
                      ],
                    ),
                    Slider(
                      value: ctrl.settings.danmakuFontSize.clamp(kDanmakuMinFontSize, kDanmakuMaxFontSize),
                      min: kDanmakuMinFontSize,
                      max: kDanmakuMaxFontSize,
                      divisions: 40,
                      activeColor: c.accent,
                      onChanged: (v) => ctrl.updateSettings(ctrl.settings.copyWith(danmakuFontSize: v.roundToDouble())),
                    ),
                    Wrap(
                      spacing: 8,
                      runSpacing: 8,
                      children: kDanmakuFontPresets.map((p) {
                        final on = (ctrl.settings.danmakuFontSize - p.size).abs() < 1.5;
                        return YMControlSurface(
                          radius: 999,
                          height: 28,
                          focused: on,
                          padding: const EdgeInsets.symmetric(horizontal: 11),
                          onTap: () => ctrl.updateSettings(ctrl.settings.copyWith(danmakuFontSize: p.size)),
                          child: Center(
                            child: Text(
                              '${p.label} ${p.size.round()}px',
                              style: TextStyle(
                                color: on ? c.accent : c.secondary,
                                fontSize: 12,
                                fontWeight: on ? FontWeight.w700 : FontWeight.w500,
                              ),
                            ),
                          ),
                        );
                      }).toList(),
                    ),
                    const SizedBox(height: 14),
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Text(
                          '默认弹幕速度',
                          style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                        ),
                        Text(
                          danmakuSpeedLabel(ctrl.settings.danmakuSpeed),
                          style: IdjFonts.monoStyle(color: c.accent, fontSize: 12.5, fontWeight: FontWeight.w700),
                        ),
                      ],
                    ),
                    Slider(
                      value: ctrl.settings.danmakuSpeed.clamp(kDanmakuMinSpeed, kDanmakuMaxSpeed),
                      min: kDanmakuMinSpeed,
                      max: kDanmakuMaxSpeed,
                      divisions: 30,
                      activeColor: c.accent,
                      onChanged: (v) => ctrl.updateSettings(ctrl.settings.copyWith(danmakuSpeed: (v * 20).round() / 20.0)),
                    ),
                    Wrap(
                      spacing: 8,
                      runSpacing: 8,
                      children: kDanmakuSpeedPresets.map((p) {
                        final on = (ctrl.settings.danmakuSpeed - p.speed).abs() < 0.06;
                        return YMControlSurface(
                          radius: 999,
                          height: 28,
                          focused: on,
                          padding: const EdgeInsets.symmetric(horizontal: 11),
                          onTap: () => ctrl.updateSettings(ctrl.settings.copyWith(danmakuSpeed: p.speed)),
                          child: Center(
                            child: Text(
                              '${p.label} ${p.speed.toStringAsFixed(2)}×',
                              style: TextStyle(
                                color: on ? c.accent : c.secondary,
                                fontSize: 12,
                                fontWeight: on ? FontWeight.w700 : FontWeight.w500,
                              ),
                            ),
                          ),
                        );
                      }).toList(),
                    ),
                    const SizedBox(height: 12),
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Text(
                          '默认弹幕不透明度',
                          style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                        ),
                        Text(
                          '${(ctrl.settings.danmakuOpacity * 100).round()}%',
                          style: IdjFonts.monoStyle(color: c.accent, fontSize: 12.5, fontWeight: FontWeight.w700),
                        ),
                      ],
                    ),
                    Slider(
                      value: ctrl.settings.danmakuOpacity.clamp(0.25, 1.0),
                      min: 0.25,
                      max: 1.0,
                      divisions: 15,
                      activeColor: c.accent,
                      onChanged: (v) => ctrl.updateSettings(ctrl.settings.copyWith(danmakuOpacity: v)),
                    ),
                  ],
                ),
              ),
              Container(
                padding: const EdgeInsets.symmetric(vertical: 12),
                decoration: BoxDecoration(
                  border: Border(bottom: BorderSide(color: c.hairline)),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Text(
                          '默认音乐音质',
                          style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                        ),
                        Text(
                          switch (ctrl.settings.musicPreferredQuality) {
                            'hires' => 'Hi-Res 母带',
                            'lossless' => '无损 FLAC',
                            'high' => '极高 320k',
                            _ => '标准 128k',
                          },
                          style: IdjFonts.monoStyle(color: c.accent, fontSize: 12, fontWeight: FontWeight.w700),
                        ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    Wrap(
                      spacing: 8,
                      runSpacing: 8,
                      children: const [
                        ('standard', '标准 128k'),
                        ('high', '极高 320k'),
                        ('lossless', '无损 FLAC'),
                        ('hires', 'Hi-Res'),
                      ].map((q) {
                        final on = ctrl.settings.musicPreferredQuality == q.$1;
                        return YMControlSurface(
                          radius: 999,
                          height: 30,
                          focused: on,
                          padding: const EdgeInsets.symmetric(horizontal: 12),
                          onTap: () => ctrl.setMusicPreferredQuality(q.$1, reResolveCurrent: ctrl.currentTrack != null),
                          child: Center(
                            widthFactor: 1.0,
                            child: Text(
                              q.$2,
                              style: TextStyle(
                                color: on ? c.accent : c.secondary,
                                fontSize: 12,
                                fontWeight: on ? FontWeight.w800 : FontWeight.w600,
                              ),
                            ),
                          ),
                        );
                      }).toList(),
                    ),
                    const SizedBox(height: 16),
                    Row(
                      mainAxisAlignment: MainAxisAlignment.spaceBetween,
                      children: [
                        Text(
                          '默认音乐音效 (EQ)',
                          style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                        ),
                        Text(
                          musicEqLabel(ctrl.settings.musicEqPreset),
                          style: IdjFonts.monoStyle(color: c.accent, fontSize: 12, fontWeight: FontWeight.w700),
                        ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    Wrap(
                      spacing: 8,
                      runSpacing: 8,
                      children: kMusicEqPresets.map((p) {
                        final on = ctrl.settings.musicEqPreset == p.id;
                        return YMControlSurface(
                          radius: 999,
                          height: 30,
                          focused: on,
                          padding: const EdgeInsets.symmetric(horizontal: 12),
                          tooltip: p.desc,
                          onTap: () => ctrl.setMusicEqPreset(p.id),
                          child: Center(
                            widthFactor: 1.0,
                            child: Text(
                              p.label,
                              style: TextStyle(
                                color: on ? c.accent : c.secondary,
                                fontSize: 12,
                                fontWeight: on ? FontWeight.w800 : FontWeight.w600,
                              ),
                            ),
                          ),
                        );
                      }).toList(),
                    ),
                  ],
                ),
              ),
              Container(
                padding: const EdgeInsets.symmetric(vertical: 12),
                decoration: BoxDecoration(
                  border: Border(bottom: BorderSide(color: c.hairline)),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Row(
                      children: [
                        Expanded(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              Text(
                                '短剧切集预缓冲（Win / Mac 通用）',
                                style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                              ),
                              const SizedBox(height: 2),
                              Text('后台提前解析并预载后续剧集视频流，切集时秒开不转圈', style: TextStyle(color: c.secondary, fontSize: 12)),
                            ],
                          ),
                        ),
                        YMAsyncButton(
                          label: '清缓存',
                          loadingLabel: '清理中…',
                          height: 28,
                          padding: const EdgeInsets.symmetric(horizontal: 10),
                          onPressed: () async {
                            await ctrl.core?.invoke('proxy.clear_cache');
                            ctrl.prebufferedEpisodeKeys.clear();
                            ctrl.showToast('已清空内存预缓冲缓存');
                          },
                        ),
                      ],
                    ),
                    const SizedBox(height: 10),
                    YMSegmentedTabs(
                      labels: const ['关闭', '预载 1 集', '预载 2 集', '预载 3 集'],
                      selectedIndex: ctrl.settings.prebufferEpisodes.clamp(0, 3),
                      onChanged: (i) => ctrl.updateSettings(ctrl.settings.copyWith(prebufferEpisodes: i)),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 24),
              const YMDoodleSectionHeader(title: '外观、字体与窗口托盘'),
              const SizedBox(height: 10),
              Container(
                padding: const EdgeInsets.symmetric(vertical: 12),
                decoration: BoxDecoration(
                  border: Border(bottom: BorderSide(color: c.hairline)),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '界面外观主题',
                      style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                    ),
                    const SizedBox(height: 2),
                    Text(
                      '支持跟随系统深浅色自动切换，或固定使用浅色暖纸 / 深色曜石界面',
                      style: TextStyle(color: c.secondary, fontSize: 12),
                    ),
                    const SizedBox(height: 10),
                    Builder(
                      builder: (_) {
                        final themeIdx = switch (ctrl.settings.themeMode) {
                          'system' => 0,
                          'light' => 1,
                          'dark' => 2,
                          _ => ctrl.settings.darkMode ? 2 : 1,
                        };
                        return YMSegmentedTabs(
                          labels: const ['跟随系统', '浅色', '深色'],
                          selectedIndex: themeIdx,
                          onChanged: (i) => ctrl.setThemeMode(const ['system', 'light', 'dark'][i]),
                        );
                      },
                    ),
                  ],
                ),
              ),
              Container(
                padding: const EdgeInsets.symmetric(vertical: 12),
                decoration: BoxDecoration(
                  border: Border(bottom: BorderSide(color: c.hairline)),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '界面固定字体',
                      style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                    ),
                    const SizedBox(height: 2),
                    Text(
                      '内置开源思源黑体 + JetBrains Mono，彻底替代 Windows 默认丑字体',
                      style: TextStyle(color: c.secondary, fontSize: 12),
                    ),
                    const SizedBox(height: 10),
                    YMSegmentedTabs(
                      labels: const ['内置思源黑体（推荐）', '系统原生字体'],
                      selectedIndex: ctrl.settings.fontPreset == 'system' ? 1 : 0,
                      onChanged: (i) =>
                          ctrl.updateSettings(ctrl.settings.copyWith(fontPreset: i == 1 ? 'system' : 'bundled')),
                    ),
                  ],
                ),
              ),
              _SettingSwitchRow(
                title: Platform.isMacOS ? '点击关闭按钮时隐藏到顶部菜单栏' : '点击关闭按钮时最小化到系统托盘',
                subtitle: Platform.isMacOS
                    ? '开启后点左上角关闭将隐藏到菜单栏后台运行（点程序坞图标或菜单栏可恢复）；关闭时直接退出'
                    : '开启后点右上角 × 将隐藏到托盘后台运行；关闭时点 × 直接彻底退出',
                value: ctrl.settings.closeToTray,
                onChanged: (v) => ctrl.updateSettings(ctrl.settings.copyWith(closeToTray: v)),
              ),
              Container(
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
                            '导航栏排序与命名',
                            style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                          ),
                          const SizedBox(height: 2),
                          Text(
                            ctrl.orderedVisibleNavTabs().map(ctrl.navTabLabel).join(' · '),
                            maxLines: 1,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(color: c.secondary, fontSize: 12),
                          ),
                        ],
                      ),
                    ),
                    const SizedBox(width: 10),
                    YMControlSurface(
                      radius: 999,
                      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 7),
                      onTap: () => showDialog<void>(
                        context: context,
                        builder: (_) => _BottomTabPrefsDialog(colors: c, ctrl: ctrl),
                      ),
                      child: Text(
                        '去设置',
                        style: TextStyle(color: c.accent, fontSize: 12.5, fontWeight: FontWeight.w700),
                      ),
                    ),
                  ],
                ),
              ),
              Container(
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
                            '顶部片源栏排序与隐藏',
                            style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                          ),
                          const SizedBox(height: 2),
                          Text(
                            '当前首页显示 ${ctrl.videoSources.length} 个 · 已收起 ${(ctrl.allVideoSources.length - ctrl.videoSources.length).clamp(0, 999)} 个',
                            style: TextStyle(color: c.secondary, fontSize: 12),
                          ),
                        ],
                      ),
                    ),
                    YMControlSurface(
                      radius: 999,
                      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 7),
                      onTap: () => ctrl.setSourceManageOpen(true),
                      child: Text(
                        '去管理',
                        style: TextStyle(color: c.accent, fontSize: 12.5, fontWeight: FontWeight.w700),
                      ),
                    ),
                  ],
                ),
              ),
              Container(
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
                            '初次使用新手引导',
                            style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                          ),
                          const SizedBox(height: 2),
                          Text('随时重新查看导入教程、滚轮横滑、小窗置顶与托盘操作提示', style: TextStyle(color: c.secondary, fontSize: 12)),
                        ],
                      ),
                    ),
                    YMControlSurface(
                      radius: 999,
                      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 7),
                      onTap: ctrl.reopenOnboarding,
                      child: Text(
                        '重新查看',
                        style: TextStyle(color: c.text, fontSize: 12.5, fontWeight: FontWeight.w600),
                      ),
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 24),
              const YMDoodleSectionHeader(title: '运行维护与缓存'),
              const SizedBox(height: 10),
              Container(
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
                            '重载插件运行时',
                            style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                          ),
                          const SizedBox(height: 2),
                          Text('重建 JS 沙箱工作池并清理发现页缓存，遇到插件异常卡死时可快速恢复', style: TextStyle(color: c.secondary, fontSize: 12)),
                        ],
                      ),
                    ),
                    const SizedBox(width: 10),
                    YMAsyncButton(
                      label: '重载运行时',
                      loadingLabel: '重载中…',
                      icon: Icons.restart_alt_rounded,
                      height: 32,
                      padding: const EdgeInsets.symmetric(horizontal: 14),
                      onPressed: ctrl.reloadPluginRuntime,
                    ),
                  ],
                ),
              ),
              Container(
                padding: const EdgeInsets.symmetric(vertical: 12),
                child: Row(
                  children: [
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            '清空封面图片缓存',
                            style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                          ),
                          const SizedBox(height: 2),
                          Text('释放客户端内存图片缓存与本地代理封面缓存，解决旧图不刷新问题', style: TextStyle(color: c.secondary, fontSize: 12)),
                        ],
                      ),
                    ),
                    const SizedBox(width: 10),
                    YMAsyncButton(
                      label: '清空封面缓存',
                      loadingLabel: '清理中…',
                      icon: Icons.cleaning_services_outlined,
                      height: 32,
                      padding: const EdgeInsets.symmetric(horizontal: 14),
                      onPressed: ctrl.clearCoverImageCache,
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
        Expanded(
          child: ListView(
            padding: const EdgeInsets.only(left: 12, bottom: 92),
            children: [
              _buildNetworkProxySection(c, ctrl),
              const SizedBox(height: 24),
              YMDoodleSectionHeader(
                title: Platform.isWindows ? '软件更新与版本' : '版本列表',
                note:
                    'v${ctrl.appVersion} · ${Platform.isMacOS ? "macOS" : (Platform.isWindows ? "Windows" : "Linux")}',
                trailing: Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    YMControlSurface(
                      radius: 999,
                      height: 32,
                      padding: const EdgeInsets.symmetric(horizontal: 12),
                      onTap: () => ctrl.openReleaseListModal(),
                      child: Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Icon(Icons.history_rounded, size: 15, color: c.text),
                          const SizedBox(width: 5),
                          Text(
                            '版本列表',
                            style: TextStyle(color: c.text, fontSize: 12.5, fontWeight: FontWeight.w600),
                          ),
                        ],
                      ),
                    ),
                    if (Platform.isWindows) ...[
                      const SizedBox(width: 8),
                      YMAsyncButton(
                        label: ctrl.checkingUpdate ? '检查中…' : '检查更新',
                        loadingLabel: '检查中…',
                        icon: Icons.system_update_alt_rounded,
                        focused: true,
                        height: 32,
                        padding: const EdgeInsets.symmetric(horizontal: 14),
                        onPressed: () => ctrl.checkForUpdate(manual: true),
                      ),
                    ],
                  ],
                ),
              ),
              const SizedBox(height: 8),
              if (Platform.isWindows)
                _SettingSwitchRow(
                  title: '启动时自动检测更新',
                  subtitle: '开启后每次启动自动检测 Windows 安装版新版本（每 6 小时至多一次），支持一键自动覆盖安装与版本回退',
                  value: ctrl.settings.autoCheckUpdate,
                  onChanged: (v) async {
                    await ctrl.updateSettings(ctrl.settings.copyWith(autoCheckUpdate: v));
                    ctrl.showToast(v ? '已开启启动自动检测更新' : '已关闭自动检测更新');
                  },
                ),
              Container(
                padding: const EdgeInsets.symmetric(vertical: 12),
                decoration: BoxDecoration(
                  border: Border(bottom: BorderSide(color: c.hairline)),
                ),
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      '更新加速镜像（可选）',
                      style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
                    ),
                    const SizedBox(height: 2),
                    Text(
                      '留空则直连 GitHub；国内网络可填写公开 HTTPS 镜像前缀，仅对官方发布地址生效',
                      style: TextStyle(color: c.secondary, fontSize: 12),
                    ),
                    const SizedBox(height: 10),
                    Row(
                      children: [
                        Expanded(
                          child: YMTextField(
                            controller: _updateMirrorCtrl,
                            placeholder: 'https://gh-proxy.com/（留空直连）',
                            mono: true,
                          ),
                        ),
                        const SizedBox(width: 8),
                        YMAsyncButton(
                          label: '保存',
                          loadingLabel: '保存中…',
                          height: 38,
                          padding: const EdgeInsets.symmetric(horizontal: 14),
                          onPressed: () async {
                            final err = await ctrl.setUpdateMirrorPrefix(_updateMirrorCtrl.text);
                            if (err != null) {
                              ctrl.showToast(err);
                            } else {
                              _updateMirrorCtrl.text = ctrl.settings.updateMirrorPrefix;
                            }
                          },
                        ),
                      ],
                    ),
                    const SizedBox(height: 8),
                    Wrap(
                      spacing: 8,
                      runSpacing: 6,
                      children: [
                        for (final preset in const [
                          ('直连', ''),
                          ('gh-proxy.com', 'https://gh-proxy.com/'),
                          ('ghfast.top', 'https://ghfast.top/'),
                        ])
                          YMControlSurface(
                            radius: 999,
                            height: 26,
                            focused: ctrl.settings.updateMirrorPrefix == preset.$2,
                            padding: const EdgeInsets.symmetric(horizontal: 10),
                            onTap: () async {
                              _updateMirrorCtrl.text = preset.$2;
                              final err = await ctrl.setUpdateMirrorPrefix(preset.$2);
                              if (err != null) ctrl.showToast(err);
                            },
                            child: Center(
                              widthFactor: 1.0,
                              child: Text(
                                preset.$1,
                                style: TextStyle(
                                  color: ctrl.settings.updateMirrorPrefix == preset.$2 ? c.accent : c.secondary,
                                  fontSize: 11.5,
                                  fontWeight: FontWeight.w600,
                                ),
                              ),
                            ),
                          ),
                      ],
                    ),
                  ],
                ),
              ),
              const SizedBox(height: 24),
              const YMDoodleSectionHeader(title: '跨端备份（兼容 iOS / Android）'),
              const SizedBox(height: 12),
              Text(
                '与手机端 100% 互通 .idjbackup 格式，双向合并观看进度、收藏与插件，并原样保留移动端小说等独立字段绝不覆盖。',
                style: TextStyle(color: c.secondary, fontSize: 13, height: 1.6),
              ),
              const SizedBox(height: 14),
              Row(
                children: [
                  YMAsyncButton(
                    label: '导入 .idjbackup',
                    loadingLabel: '导入中…',
                    icon: Icons.file_download_outlined,
                    radius: 12,
                    height: 38,
                    padding: const EdgeInsets.symmetric(horizontal: 16),
                    onPressed: _importBackup,
                  ),
                  const SizedBox(width: 10),
                  YMAsyncButton(
                    label: '导出 .idjbackup',
                    loadingLabel: '导出中…',
                    icon: Icons.file_upload_outlined,
                    radius: 12,
                    height: 38,
                    padding: const EdgeInsets.symmetric(horizontal: 16),
                    onPressed: _exportBackup,
                  ),
                ],
              ),
              const SizedBox(height: 26),
              _buildWebDavSection(c, ctrl),
            ],
          ),
        ),
      ],
    );
  }

  Map<String, dynamic> _currentWebDavConfig() {
    final rp = _wdPathCtrl.text.trim();
    return {
      'url': _wdUrlCtrl.text.trim(),
      'username': _wdUserCtrl.text.trim(),
      'password': _wdPassCtrl.text,
      'remotePath': rp.isEmpty ? 'iDuanJu/sync.idjbackup' : rp,
      'autoSync': _wdAutoSync,
    };
  }

  String _formatWebDavSyncTime(dynamic rawMs) {
    final ms = rawMs is num ? rawMs.toInt() : 0;
    if (ms <= 0) return '尚未同步';
    final dt = DateTime.fromMillisecondsSinceEpoch(ms);
    String two(int v) => v.toString().padLeft(2, '0');
    return '${dt.year}-${two(dt.month)}-${two(dt.day)} ${two(dt.hour)}:${two(dt.minute)}';
  }

  Widget _buildWebDavSection(IdjColors c, AppController ctrl) {
    final lastSyncText = _formatWebDavSyncTime(ctrl.settings.webdav?['lastSyncMs']);
    final hasSavedConfig = ctrl.settings.webdav != null && (ctrl.settings.webdav!['url'] ?? '').toString().trim().isNotEmpty;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        YMDoodleSectionHeader(
          title: 'WebDAV 双向同步',
          note: '最近同步：$lastSyncText',
        ),
        const SizedBox(height: 10),
        Wrap(
          spacing: 8,
          runSpacing: 6,
          children: [
            for (final preset in const [
              ('坚果云', 'https://dav.jianguoyun.com/dav/'),
              ('Alist', 'http://127.0.0.1:5244/dav/'),
              ('NAS', 'http://192.168.1.2:5005/'),
            ])
              YMControlSurface(
                radius: 999,
                height: 26,
                focused: _wdUrlCtrl.text.trim() == preset.$2,
                padding: const EdgeInsets.symmetric(horizontal: 10),
                onTap: () {
                  _rebuild(() {
                    _wdUrlCtrl.text = preset.$2;
                    if (_wdPathCtrl.text.trim().isEmpty) {
                      _wdPathCtrl.text = 'iDuanJu/sync.idjbackup';
                    }
                  });
                },
                child: Center(
                  widthFactor: 1.0,
                  child: Text(
                    '预设：${preset.$1}',
                    style: TextStyle(
                      color: _wdUrlCtrl.text.trim() == preset.$2 ? c.accent : c.secondary,
                      fontSize: 11.5,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ),
              ),
          ],
        ),
        const SizedBox(height: 10),
        YMTextField(controller: _wdUrlCtrl, placeholder: 'WebDAV 服务器地址 (https://...)', mono: true),
        const SizedBox(height: 10),
        Row(
          children: [
            Expanded(
              child: YMTextField(controller: _wdUserCtrl, placeholder: '账号'),
            ),
            const SizedBox(width: 10),
            Expanded(
              child: YMTextField(controller: _wdPassCtrl, placeholder: '密码 / 应用密钥', obscureText: true),
            ),
          ],
        ),
        const SizedBox(height: 10),
        YMTextField(
          controller: _wdPathCtrl,
          placeholder: '远端路径（默认 iDuanJu/sync.idjbackup）',
          mono: true,
        ),
        const SizedBox(height: 6),
        _SettingSwitchRow(
          title: '启动自动同步',
          subtitle: '应用启动时静默执行一次 WebDAV 双向合并，保持多端观看进度与片源一致',
          value: _wdAutoSync,
          onChanged: (v) async {
            _rebuild(() => _wdAutoSync = v);
            if (_wdUrlCtrl.text.trim().isNotEmpty || hasSavedConfig) {
              final merged = <String, dynamic>{
                ...(ctrl.settings.webdav ?? const <String, dynamic>{}),
                ..._currentWebDavConfig(),
              };
              await ctrl.updateSettings(ctrl.settings.copyWith(webdav: merged));
            }
          },
        ),
        if (ctrl.webdavStatusMessage != null) ...[
          const SizedBox(height: 10),
          Container(
            width: double.infinity,
            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 8),
            decoration: BoxDecoration(
              color: ctrl.webdavStatusOk == false
                  ? c.danger.withValues(alpha: 0.1)
                  : c.accentSoft,
              borderRadius: BorderRadius.circular(10),
              border: Border.all(
                color: ctrl.webdavStatusOk == false
                    ? c.danger.withValues(alpha: 0.32)
                    : c.accent.withValues(alpha: 0.25),
              ),
            ),
            child: Row(
              children: [
                Icon(
                  ctrl.webdavStatusOk == false
                      ? Icons.error_outline_rounded
                      : Icons.check_circle_outline_rounded,
                  size: 15,
                  color: ctrl.webdavStatusOk == false ? c.danger : c.accent,
                ),
                const SizedBox(width: 8),
                Expanded(
                  child: Text(
                    ctrl.webdavStatusMessage!,
                    style: TextStyle(
                      color: ctrl.webdavStatusOk == false ? c.danger : c.text,
                      fontSize: 12,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                ),
              ],
            ),
          ),
        ],
        const SizedBox(height: 12),
        Wrap(
          spacing: 8,
          runSpacing: 8,
          alignment: WrapAlignment.end,
          children: [
            YMAsyncButton(
              label: '测试并保存',
              loadingLabel: '测试中…',
              icon: Icons.verified_user_outlined,
              height: 36,
              padding: const EdgeInsets.symmetric(horizontal: 14),
              onPressed: () => ctrl.testAndSaveWebDav(_currentWebDavConfig()),
            ),
            YMAsyncButton(
              label: '立即双向同步',
              loadingLabel: '同步中…',
              icon: Icons.cloud_sync_rounded,
              focused: true,
              height: 36,
              padding: const EdgeInsets.symmetric(horizontal: 16),
              onPressed: () => ctrl.syncWebDav(_currentWebDavConfig()),
            ),
            YMAsyncButton(
              label: '仅上传',
              loadingLabel: '上传中…',
              icon: Icons.cloud_upload_outlined,
              height: 36,
              padding: const EdgeInsets.symmetric(horizontal: 14),
              onPressed: () => ctrl.pushWebDav(_currentWebDavConfig()),
            ),
            YMAsyncButton(
              label: '仅拉取',
              loadingLabel: '拉取中…',
              icon: Icons.cloud_download_outlined,
              height: 36,
              padding: const EdgeInsets.symmetric(horizontal: 14),
              onPressed: () => ctrl.pullWebDav(_currentWebDavConfig()),
            ),
            YMAsyncButton(
              label: '清除配置',
              loadingLabel: '清除中…',
              icon: Icons.delete_outline_rounded,
              height: 36,
              padding: const EdgeInsets.symmetric(horizontal: 14),
              onPressed: () async {
                final ok = await showDialog<bool>(
                  context: context,
                  builder: (dCtx) => AlertDialog(
                    backgroundColor: c.surface,
                    title: Text('清除 WebDAV 配置？', style: TextStyle(color: c.text, fontSize: 16, fontWeight: FontWeight.w800)),
                    content: Text(
                      '将清空已保存的 WebDAV 服务器凭据与本地同步基线（sync-base.json），不会删除云端已上传的备份文件。',
                      style: TextStyle(color: c.secondary, fontSize: 13, height: 1.5),
                    ),
                    actions: [
                      TextButton(
                        onPressed: () => Navigator.of(dCtx).pop(false),
                        child: Text('取消', style: TextStyle(color: c.secondary)),
                      ),
                      TextButton(
                        onPressed: () => Navigator.of(dCtx).pop(true),
                        child: Text('确认清除', style: TextStyle(color: c.danger, fontWeight: FontWeight.w700)),
                      ),
                    ],
                  ),
                );
                if (ok == true) {
                  await ctrl.clearWebDavConfig();
                  if (mounted) {
                    _rebuild(() {
                      _wdUrlCtrl.clear();
                      _wdUserCtrl.clear();
                      _wdPassCtrl.clear();
                      _wdPathCtrl.text = 'iDuanJu/sync.idjbackup';
                      _wdAutoSync = false;
                    });
                  }
                }
              },
            ),
          ],
        ),
      ],
    );
  }

  Widget _buildNetworkProxySection(IdjColors c, AppController ctrl) {
    final effectiveMode = _draftProxyMode ?? ctrl.settings.proxyMode;
    final modeIndex = switch (effectiveMode) {
      'manual' => 1,
      'direct' => 2,
      _ => 0,
    };
    final noteText = switch (ctrl.settings.proxyMode) {
      'manual' => ctrl.settings.proxyUrl.isEmpty ? '手动代理（待保存）' : ctrl.settings.proxyUrl,
      'direct' => '强制直连',
      _ => ctrl.detectedSystemProxy != null ? '系统代理 ${ctrl.detectedSystemProxy}' : '跟随系统',
    };
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        YMDoodleSectionHeader(
          title: '网络与代理',
          note: noteText,
          trailing: YMAsyncButton(
            label: ctrl.testingProxy ? '测试中…' : '测试连通性',
            loadingLabel: '测试中…',
            icon: Icons.network_check_rounded,
            height: 32,
            padding: const EdgeInsets.symmetric(horizontal: 14),
            onPressed: () => ctrl.testNetworkProxy(mode: effectiveMode, url: _proxyUrlCtrl.text.trim()),
          ),
        ),
        const SizedBox(height: 10),
        Container(
          padding: const EdgeInsets.symmetric(vertical: 12),
          decoration: BoxDecoration(
            border: Border(bottom: BorderSide(color: c.hairline)),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                '代理连接模式',
                style: TextStyle(color: c.text, fontSize: 14, fontWeight: FontWeight.w600),
              ),
              const SizedBox(height: 2),
              Text(
                '未开全局 / TUN 虚拟网卡时，可直接手动填写 Clash / v2rayN 本地 HTTP 或 SOCKS5 端口（自动绕过本机与局域网 NAS）',
                style: TextStyle(color: c.secondary, fontSize: 12, height: 1.45),
              ),
              const SizedBox(height: 10),
              YMSegmentedTabs(
                labels: const ['跟随系统代理', '手动设置代理', '直连（禁用代理）'],
                selectedIndex: modeIndex,
                onChanged: (i) async {
                  final targetMode = switch (i) {
                    1 => 'manual',
                    2 => 'direct',
                    _ => 'system',
                  };
                  if (targetMode == 'manual' && _proxyUrlCtrl.text.trim().isEmpty) {
                    _rebuild(() {
                      _draftProxyMode = 'manual';
                      _proxyUrlCtrl.text = 'http://127.0.0.1:7890';
                    });
                    final err = await ctrl.setNetworkProxy(mode: 'manual', url: _proxyUrlCtrl.text);
                    if (err != null) {
                      ctrl.showToast(err);
                    } else {
                      _rebuild(() {
                        _draftProxyMode = null;
                        _proxyUrlCtrl.text = ctrl.settings.proxyUrl;
                      });
                    }
                    return;
                  }
                  _rebuild(() => _draftProxyMode = targetMode);
                  final err = await ctrl.setNetworkProxy(mode: targetMode, url: _proxyUrlCtrl.text);
                  if (err != null) {
                    ctrl.showToast(err);
                  } else {
                    _rebuild(() {
                      _draftProxyMode = null;
                      _proxyUrlCtrl.text = ctrl.settings.proxyUrl;
                    });
                  }
                },
              ),
              if (effectiveMode == 'manual') ...[
                const SizedBox(height: 12),
                Row(
                  children: [
                    Expanded(
                      child: YMTextField(
                        controller: _proxyUrlCtrl,
                        placeholder: 'http://127.0.0.1:7890 或 socks5://127.0.0.1:10808',
                        mono: true,
                      ),
                    ),
                    const SizedBox(width: 8),
                    YMAsyncButton(
                      label: '保存',
                      loadingLabel: '保存中…',
                      focused: true,
                      height: 38,
                      padding: const EdgeInsets.symmetric(horizontal: 14),
                      onPressed: () async {
                        final err = await ctrl.setNetworkProxy(mode: 'manual', url: _proxyUrlCtrl.text);
                        if (err != null) {
                          ctrl.showToast(err);
                        } else {
                          _rebuild(() {
                            _draftProxyMode = null;
                            _proxyUrlCtrl.text = ctrl.settings.proxyUrl;
                          });
                        }
                      },
                    ),
                  ],
                ),
                const SizedBox(height: 8),
                Wrap(
                  spacing: 8,
                  runSpacing: 6,
                  children: [
                    for (final preset in const [
                      ('Clash (7890)', 'http://127.0.0.1:7890'),
                      ('Clash Verge (7897)', 'http://127.0.0.1:7897'),
                      ('v2rayN HTTP (10809)', 'http://127.0.0.1:10809'),
                      ('v2rayN SOCKS5 (10808)', 'socks5://127.0.0.1:10808'),
                    ])
                      YMControlSurface(
                        radius: 999,
                        height: 26,
                        focused: ctrl.settings.proxyMode == 'manual' && ctrl.settings.proxyUrl == preset.$2,
                        padding: const EdgeInsets.symmetric(horizontal: 10),
                        onTap: () async {
                          _proxyUrlCtrl.text = preset.$2;
                          final err = await ctrl.setNetworkProxy(mode: 'manual', url: preset.$2);
                          if (err != null) {
                            ctrl.showToast(err);
                          } else {
                            _rebuild(() {
                              _draftProxyMode = null;
                              _proxyUrlCtrl.text = ctrl.settings.proxyUrl;
                            });
                          }
                        },
                        child: Center(
                          widthFactor: 1.0,
                          child: Text(
                            preset.$1,
                            style: TextStyle(
                              color: ctrl.settings.proxyMode == 'manual' && ctrl.settings.proxyUrl == preset.$2
                                  ? c.accent
                                  : c.secondary,
                              fontSize: 11.5,
                              fontWeight: FontWeight.w600,
                            ),
                          ),
                        ),
                      ),
                  ],
                ),
              ] else if (effectiveMode == 'system') ...[
                const SizedBox(height: 8),
                Text(
                  ctrl.detectedSystemProxy != null
                      ? '当前已自动识别系统代理：${ctrl.detectedSystemProxy}'
                      : '当前未检测到系统代理；若代理工具仅监听本地端口而未开「系统代理」或「TUN 模式」，请切换至「手动设置代理」',
                  style: TextStyle(
                    color: ctrl.detectedSystemProxy != null ? c.accent : c.tertiary,
                    fontSize: 11.5,
                    height: 1.4,
                  ),
                ),
              ],
              if (ctrl.lastProxyTestMessage != null) ...[
                const SizedBox(height: 8),
                Text(
                  ctrl.lastProxyTestMessage!,
                  style: TextStyle(
                    color: ctrl.lastProxyTestOk == true ? c.accent : c.danger,
                    fontSize: 12,
                    fontWeight: FontWeight.w600,
                    height: 1.4,
                  ),
                ),
              ],
            ],
          ),
        ),
      ],
    );
  }
}

class _BottomTabPrefsDialog extends StatefulWidget {
  final IdjColors colors;
  final AppController ctrl;

  const _BottomTabPrefsDialog({required this.colors, required this.ctrl});

  @override
  State<_BottomTabPrefsDialog> createState() => _BottomTabPrefsDialogState();
}

class _BottomTabPrefsDialogState extends State<_BottomTabPrefsDialog> {
  late List<NavTab> _order;
  late Map<NavTab, TextEditingController> _labelCtrls;

  @override
  void initState() {
    super.initState();
    _order = List<NavTab>.from(widget.ctrl.orderedAllRailNavTabs());
    _labelCtrls = {
      for (final tab in AppController.defaultRailTabOrder)
        tab: TextEditingController(
          text: widget.ctrl.settings.bottomTabLabels[AppController.navTabCanonicalKey(tab)] ?? '',
        ),
    };
  }

  @override
  void dispose() {
    for (final tc in _labelCtrls.values) {
      tc.dispose();
    }
    super.dispose();
  }

  YMTabGlyph _glyphFor(NavTab tab) => switch (tab) {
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

  String? _visibilityHint(NavTab tab) => switch (tab) {
    NavTab.comic => widget.ctrl.comicPlugins.isEmpty ? '安装漫画插件后显示' : null,
    NavTab.novel => widget.ctrl.novelPlugins.isEmpty ? '安装小说插件后显示' : null,
    NavTab.telegram => !widget.ctrl.settings.enableTelegram ? '未开启频道标签' : null,
    _ => null,
  };

  void _move(int index, int delta) {
    final target = index + delta;
    if (target < 0 || target >= _order.length) return;
    setState(() {
      final moved = _order.removeAt(index);
      _order.insert(target, moved);
    });
  }

  Future<void> _resetDefaults() async {
    await widget.ctrl.resetBottomTabPrefs();
    if (!mounted) return;
    setState(() {
      _order = List<NavTab>.from(AppController.defaultRailTabOrder);
      for (final tc in _labelCtrls.values) {
        tc.clear();
      }
    });
  }

  Future<void> _save() async {
    final orderKeys = _order.map(AppController.navTabCanonicalKey).toList();
    final labels = <String, String>{};
    for (final entry in _labelCtrls.entries) {
      final trimmed = AppController.clampNavTabLabel(entry.value.text);
      if (trimmed.isNotEmpty) {
        labels[AppController.navTabCanonicalKey(entry.key)] = trimmed;
      }
    }
    await widget.ctrl.saveBottomTabPrefs(orderKeys, labels);
    if (mounted) Navigator.of(context).pop();
  }

  @override
  Widget build(BuildContext context) {
    final c = widget.colors;
    return IdjThemeScope(
      colors: c,
      child: Dialog(
        backgroundColor: c.surface,
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(20),
          side: BorderSide(color: c.hairline),
        ),
        child: ConstrainedBox(
          constraints: const BoxConstraints(maxWidth: 560, maxHeight: 620),
          child: Padding(
            padding: const EdgeInsets.fromLTRB(22, 20, 22, 18),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            '导航栏排序与命名',
                            style: TextStyle(color: c.text, fontSize: 16.5, fontWeight: FontWeight.w800),
                          ),
                          const SizedBox(height: 3),
                          Text(
                            '拖动或点击箭头调整顺序；留空名称将恢复该项默认名（建议 2–4 个汉字，最多 12 字），配置会通过 WebDAV 多端同步',
                            style: TextStyle(color: c.secondary, fontSize: 12, height: 1.4),
                          ),
                        ],
                      ),
                    ),
                    IconButton(
                      onPressed: () => Navigator.of(context).pop(),
                      icon: Icon(Icons.close_rounded, color: c.secondary, size: 19),
                    ),
                  ],
                ),
                const SizedBox(height: 14),
                Expanded(
                  child: Container(
                    decoration: BoxDecoration(
                      color: c.bg.withValues(alpha: 0.5),
                      borderRadius: BorderRadius.circular(14),
                      border: Border.all(color: c.hairline),
                    ),
                    child: ReorderableListView.builder(
                      buildDefaultDragHandles: false,
                      padding: const EdgeInsets.symmetric(vertical: 6, horizontal: 8),
                      itemCount: _order.length,
                      onReorderItem: (oldIndex, newIndex) {
                        setState(() {
                          final moved = _order.removeAt(oldIndex);
                          _order.insert(newIndex, moved);
                        });
                      },
                      itemBuilder: (_, idx) {
                        final tab = _order[idx];
                        final defLabel = AppController.defaultNavTabLabel(tab);
                        final tc = _labelCtrls[tab]!;
                        final visHint = _visibilityHint(tab);
                        return Container(
                          key: ValueKey('nav_pref_${tab.name}'),
                          margin: const EdgeInsets.symmetric(vertical: 4),
                          padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
                          decoration: BoxDecoration(
                            color: c.surface,
                            borderRadius: BorderRadius.circular(12),
                            border: Border.all(color: c.hairline),
                          ),
                          child: Row(
                            children: [
                              ReorderableDragStartListener(
                                index: idx,
                                child: MouseRegion(
                                  cursor: SystemMouseCursors.grab,
                                  child: Padding(
                                    padding: const EdgeInsets.only(right: 8),
                                    child: Icon(Icons.drag_indicator_rounded, color: c.tertiary, size: 18),
                                  ),
                                ),
                              ),
                              YMTabIcon(glyph: _glyphFor(tab), size: 18, active: visHint == null),
                              const SizedBox(width: 10),
                              SizedBox(
                                width: 88,
                                child: Column(
                                  crossAxisAlignment: CrossAxisAlignment.start,
                                  mainAxisSize: MainAxisSize.min,
                                  children: [
                                    Text(
                                      defLabel,
                                      maxLines: 1,
                                      overflow: TextOverflow.ellipsis,
                                      style: TextStyle(
                                        color: c.text,
                                        fontSize: 13.2,
                                        fontWeight: FontWeight.w700,
                                      ),
                                    ),
                                    if (visHint != null)
                                      Text(
                                        visHint,
                                        maxLines: 1,
                                        overflow: TextOverflow.ellipsis,
                                        style: TextStyle(color: c.tertiary, fontSize: 10.5),
                                      ),
                                  ],
                                ),
                              ),
                              const SizedBox(width: 10),
                              Expanded(
                                child: ValueListenableBuilder<TextEditingValue>(
                                  valueListenable: tc,
                                  builder: (_, val, _) => TextField(
                                    controller: tc,
                                    inputFormatters: [LengthLimitingTextInputFormatter(12)],
                                    style: TextStyle(color: c.text, fontSize: 13),
                                    decoration: InputDecoration(
                                      isDense: true,
                                      hintText: '默认：$defLabel（2–4 字）',
                                      hintStyle: TextStyle(color: c.tertiary, fontSize: 12),
                                      contentPadding: const EdgeInsets.symmetric(horizontal: 10, vertical: 8),
                                      filled: true,
                                      fillColor: c.bg.withValues(alpha: 0.65),
                                      border: OutlineInputBorder(
                                        borderRadius: BorderRadius.circular(9),
                                        borderSide: BorderSide(color: c.hairline),
                                      ),
                                      enabledBorder: OutlineInputBorder(
                                        borderRadius: BorderRadius.circular(9),
                                        borderSide: BorderSide(color: c.hairline),
                                      ),
                                      focusedBorder: OutlineInputBorder(
                                        borderRadius: BorderRadius.circular(9),
                                        borderSide: BorderSide(color: c.accent),
                                      ),
                                      suffixIcon: val.text.isNotEmpty
                                          ? IconButton(
                                              tooltip: '恢复默认名称',
                                              iconSize: 15,
                                              padding: EdgeInsets.zero,
                                              constraints: const BoxConstraints(minWidth: 26, minHeight: 26),
                                              onPressed: tc.clear,
                                              icon: Icon(Icons.close_rounded, color: c.secondary),
                                            )
                                          : null,
                                    ),
                                  ),
                                ),
                              ),
                              const SizedBox(width: 6),
                              IconButton(
                                tooltip: '上移',
                                visualDensity: VisualDensity.compact,
                                iconSize: 17,
                                onPressed: idx > 0 ? () => _move(idx, -1) : null,
                                icon: Icon(
                                  Icons.arrow_upward_rounded,
                                  color: idx > 0 ? c.secondary : c.tertiary.withValues(alpha: 0.35),
                                ),
                              ),
                              IconButton(
                                tooltip: '下移',
                                visualDensity: VisualDensity.compact,
                                iconSize: 17,
                                onPressed: idx < _order.length - 1 ? () => _move(idx, 1) : null,
                                icon: Icon(
                                  Icons.arrow_downward_rounded,
                                  color: idx < _order.length - 1 ? c.secondary : c.tertiary.withValues(alpha: 0.35),
                                ),
                              ),
                            ],
                          ),
                        );
                      },
                    ),
                  ),
                ),
                const SizedBox(height: 14),
                Row(
                  children: [
                    YMControlSurface(
                      radius: 999,
                      padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 8),
                      onTap: _resetDefaults,
                      child: Text(
                        '恢复默认',
                        style: TextStyle(color: c.secondary, fontSize: 12.5, fontWeight: FontWeight.w600),
                      ),
                    ),
                    const Spacer(),
                    YMControlSurface(
                      radius: 999,
                      padding: const EdgeInsets.symmetric(horizontal: 16, vertical: 8),
                      onTap: () => Navigator.of(context).pop(),
                      child: Text(
                        '取消',
                        style: TextStyle(color: c.secondary, fontSize: 12.5, fontWeight: FontWeight.w600),
                      ),
                    ),
                    const SizedBox(width: 8),
                    YMControlSurface(
                      radius: 999,
                      focused: true,
                      padding: const EdgeInsets.symmetric(horizontal: 18, vertical: 8),
                      onTap: _save,
                      child: Text(
                        '保存',
                        style: TextStyle(color: c.accent, fontSize: 12.5, fontWeight: FontWeight.w700),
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
