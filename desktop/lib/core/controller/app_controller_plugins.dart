part of '../app_controller.dart';

extension AppControllerPluginsExt on AppController {
  // ==================== Generic Plugin QR & Cookie Login ====================

  Future<QrLoginSession> startQrLogin(String pluginId) async {
    final res = await core!.invoke('plugin.auth_qr_start', {
      'pluginId': pluginId,
    }) as Map<String, dynamic>;
    return QrLoginSession.fromJson(res);
  }

  Future<Map<String, dynamic>> pollQrLogin(QrLoginSession session) async {
    final res = await core!.invoke('plugin.auth_qr_poll', {
      'pluginId': session.pluginId,
      'token': session.token,
      'extra': session.extra,
    }) as Map<String, dynamic>;
    if (res['status'] == 'confirmed') {
      await refreshSnapshot();
      unawaited(syncAccount(session.pluginId));
      musicHubLoaded = false;
    }
    return res;
  }

  Future<Map<String, dynamic>> importPluginCookies(
    String pluginId, {
    String url = '',
    required String cookies,
  }) async {
    if (core == null) throw const RpcException('E_INTERNAL', '核心引擎未就绪');
    final res = await core!.invoke('plugin.import_cookies', {
      'pluginId': pluginId,
      'url': url,
      'cookies': cookies,
    }) as Map<String, dynamic>;
    await refreshSnapshot();
    if (res['loggedIn'] == true) {
      musicHubLoaded = false;
      unawaited(syncAccount(pluginId));
    }
    return res;
  }

  Future<void> refreshAccountProfile(String pluginId) async {
    if (core == null) return;
    try {
      await core!.invoke('plugin.account_profile', {'pluginId': pluginId});
      await refreshSnapshot();
    } catch (e) {
      showToast('刷新账号资料失败：$e');
    }
  }

  Future<void> syncAccount(String pluginId) async {
    if (core == null) return;
    try {
      final res = await core!.invoke('plugin.account_sync', {
        'pluginId': pluginId,
      }) as Map<String, dynamic>;
      await refreshSnapshot();
      if (plugins.any((p) => p.id == pluginId && p.type == 'music')) {
        musicHubLoaded = false;
        unawaited(ensureMusicHubLoaded(force: true));
      }
      final note = (res['note'] ?? '').toString();
      showToast(
        note.isNotEmpty
            ? note
            : '云端同步完成：历史 ${res['historySynced'] ?? 0} 条 · 收藏 ${res['favoritesSynced'] ?? 0} 条',
      );
    } catch (e) {
      showToast('账号同步失败：$e');
    }
  }

  Future<void> logoutAccount(String pluginId) async {
    if (core == null) return;
    try {
      await core!.invoke('plugin.account_logout', {'pluginId': pluginId});
      await refreshSnapshot();
      if (plugins.any((p) => p.id == pluginId && p.type == 'music')) {
        musicHubLoaded = false;
        musicCloudPlaylists = [];
      }
      showToast('已退出账号');
    } catch (e) {
      showToast('退出账号失败：$e');
    }
  }

  // ==================== Plugins, Subscriptions, Search & Library ====================

  Future<bool> _runImportTask(
    String initialStatus,
    Future<void> Function() task,
  ) async {
    if (importingSource) {
      showToast('正在导入其他片源，请稍候…');
      return false;
    }
    importingSource = true;
    importingStatusText = initialStatus;
    importingElapsedSec = 0;
    _importTimer?.cancel();
    _importTimer = Timer.periodic(const Duration(seconds: 1), (_) {
      if (_disposed || !importingSource) return;
      importingElapsedSec++;
      notifyListeners();
    });
    notifyListeners();
    try {
      await task();
      return true;
    } finally {
      _importTimer?.cancel();
      importingSource = false;
      importingStatusText = '';
      importingElapsedSec = 0;
      notifyListeners();
    }
  }

  Future<bool> importUrlSmart(String rawUrl) async {
    final url = rawUrl.trim();
    if (url.isEmpty || core == null) return false;
    bool ok = false;
    await _runImportTask('正在连接并解析订阅地址…', () async {
      try {
        if (url.toLowerCase().endsWith('.m3u') ||
            url.toLowerCase().endsWith('.m3u8')) {
          importingStatusText = '正在拉取 M3U 直播列表…';
          notifyListeners();
          await core!.invoke('tvbox.import_m3u', {'url': url, 'name': '订阅直播源'});
          showToast('已导入 M3U 直播列表');
        } else if (url.toLowerCase().endsWith('.js') ||
            url.contains('plugins.json')) {
          importingStatusText = '正在下载并校验音乐音源脚本…';
          notifyListeners();
          await core!.invoke('music.import_url', {'url': url});
          showToast('已导入音乐插件源');
        } else {
          importingStatusText = '正在拉取插件订阅与脚本包…';
          notifyListeners();
          final res = await core!.invoke('plugin.install_url', {
            'url': url,
          }) as Map<String, dynamic>;
          final cnt = (res['installed'] as List?)?.length ?? 0;
          showToast('已安装 $cnt 个插件');
        }
        importingStatusText = '正在刷新片库快照…';
        notifyListeners();
        invalidateDiscoverCaches();
        await refreshSnapshot();
        await refreshLogs();
        if (activeSourceId == null && videoSources.isNotEmpty) {
          await selectHomeSource(videoSources.first.$1);
        }
        ok = true;
      } catch (e) {
        showToast('导入失败：$e');
      }
    });
    return ok;
  }

  Future<void> refreshSubscription(String url) async {
    if (core == null || url.trim().isEmpty) return;
    await _runImportTask('正在刷新订阅源…', () async {
      try {
        final res = await core!.invoke('plugin.refresh_subscriptions', {
          'url': url.trim(),
        }) as Map<String, dynamic>;
        invalidateDiscoverCaches();
        await refreshSnapshot();
        await refreshLogs();
        final err = res['error']?.toString().trim() ?? '';
        if (err.isNotEmpty) {
          showToast('刷新订阅失败：$err');
        } else {
          final cnt = (res['refreshed'] as num?)?.toInt() ?? 0;
          showToast(cnt > 0 ? '订阅已刷新，已自动更新 $cnt 个已装插件' : '订阅目录已刷新');
        }
      } catch (e) {
        showToast('刷新订阅失败：$e');
      }
    });
  }

  Future<void> removeSubscription(String url) async {
    if (core == null) return;
    try {
      await core!.invoke('plugin.remove_subscription', {'url': url});
      await refreshSnapshot();
      showToast('已移除订阅记录');
    } catch (e) {
      showToast('移除订阅失败：$e');
    }
  }

  Future<void> removeFailedSubscriptions() async {
    if (core == null) return;
    try {
      final res = await core!.invoke('plugin.remove_failed_subscriptions') as Map<String, dynamic>;
      await refreshSnapshot();
      final cnt = (res['removedCount'] as num?)?.toInt() ?? 0;
      showToast(cnt > 0 ? '已清理 $cnt 个失效订阅' : '没有需要清理的失效订阅');
    } catch (e) {
      showToast('清理失效订阅失败：$e');
    }
  }

  Future<bool> installSubscriptionEntry(PluginSubscriptionEntry entry) async {
    if (core == null || entry.url.trim().isEmpty) return false;
    try {
      await core!.invoke('plugin.install_subscription_entry', {'url': entry.url.trim()});
      invalidateDiscoverCaches();
      pluginUpdates.remove(entry.id);
      await refreshSnapshot();
      await refreshLogs();
      if (activeSourceId == null && videoSources.isNotEmpty) {
        await selectHomeSource(videoSources.first.$1);
      }
      showToast('已安装/更新插件「${entry.name}」');
      return true;
    } catch (e) {
      showToast('安装「${entry.name}」失败：$e');
      return false;
    }
  }

  Future<void> installSubscriptionAll(String subUrl) async {
    if (core == null || subUrl.trim().isEmpty) return;
    await _runImportTask('正在并发安装/更新订阅内全部插件…', () async {
      try {
        final res = await core!.invoke('plugin.install_subscription_all', {
          'url': subUrl.trim(),
        }) as Map<String, dynamic>;
        invalidateDiscoverCaches();
        await refreshSnapshot();
        await refreshLogs();
        final okCnt = (res['refreshed'] as num?)?.toInt() ?? 0;
        final failCnt = (res['failed'] as num?)?.toInt() ?? 0;
        if (activeSourceId == null && videoSources.isNotEmpty) {
          await selectHomeSource(videoSources.first.$1);
        }
        showToast(
          failCnt > 0 ? '已完成：安装/更新 $okCnt 个，$failCnt 个失败' : '已安装/更新 $okCnt 个插件',
        );
      } catch (e) {
        showToast('批量安装失败：$e');
      }
    });
  }

  Future<void> refreshAllSubscriptions() async {
    if (core == null) return;
    await _runImportTask('正在并发刷新全部订阅并检查更新…', () async {
      try {
        final res = await core!.invoke(
          'plugin.refresh_subscriptions',
        ) as Map<String, dynamic>;
        invalidateDiscoverCaches();
        await refreshSnapshot();
        await refreshLogs();
        final okCnt = (res['refreshed'] as num?)?.toInt() ?? 0;
        final failCnt = (res['failed'] as num?)?.toInt() ?? 0;
        showToast(
          failCnt > 0
              ? '订阅刷新完成：更新 $okCnt 个插件，$failCnt 项失败'
              : (okCnt > 0 ? '订阅已刷新，已自动更新 $okCnt 个插件' : '全部订阅目录已是最新'),
        );
        if (activeSourceId != null) {
          await selectHomeSource(activeSourceId!);
        }
      } catch (e) {
        showToast('刷新订阅失败：$e');
      }
    });
  }

  /// Silent background auto-refresh for subscriptions every 6 hours (guarded against concurrent runs).
  Future<void> autoRefreshSubscriptionsIfNeeded() async {
    if (core == null ||
        _disposed ||
        !settings.autoRefreshSubscriptions ||
        subscriptions.isEmpty ||
        _autoRefreshingSubs ||
        importingSource) {
      return;
    }
    const sixHoursMs = 6 * 60 * 60 * 1000;
    final nowMs = DateTime.now().millisecondsSinceEpoch;
    if (settings.lastAutoRefreshSubsMs > 0 && nowMs - settings.lastAutoRefreshSubsMs < sixHoursMs) {
      return;
    }
    _autoRefreshingSubs = true;
    try {
      await core!.invoke('plugin.refresh_subscriptions');
      if (!_disposed) {
        await refreshSnapshot();
      }
    } catch (_) {
      // Silent background refresh
    } finally {
      _autoRefreshingSubs = false;
    }
  }

  Future<void> checkPluginUpdates({bool silent = false}) async {
    if (core == null || checkingPluginUpdates) return;
    checkingPluginUpdates = true;
    notifyListeners();
    try {
      final res = await core!.invoke('plugin.check_updates');
      if (_disposed) return;
      final list = (res is List)
          ? res
              .whereType<Map>()
              .map((e) => PluginUpdateItem.fromJson(Map<String, dynamic>.from(e)))
              .where((u) => u.id.isNotEmpty && u.downloadUrl.isNotEmpty)
              .toList()
          : const <PluginUpdateItem>[];
      pluginUpdates = {for (final u in list) u.id: u};
      if (!silent) {
        showToast(list.isEmpty ? '所有插件均已是最新版本' : '检测到 ${list.length} 个插件有新版本');
      }
    } catch (e) {
      if (!silent && !_disposed) {
        showToast('检查插件更新失败：$e');
      }
    } finally {
      if (!_disposed) {
        checkingPluginUpdates = false;
        notifyListeners();
      }
    }
  }

  Future<bool> updateSinglePlugin(PluginUpdateItem item) async {
    if (core == null || item.downloadUrl.isEmpty) return false;
    try {
      await core!.invoke('plugin.install_subscription_entry', {'url': item.downloadUrl});
      pluginUpdates = Map<String, PluginUpdateItem>.from(pluginUpdates)..remove(item.id);
      invalidateDiscoverCaches();
      await refreshSnapshot();
      await refreshLogs();
      showToast('已更新「${item.name}」至 v${item.latestVersion}');
      return true;
    } catch (e) {
      showToast('更新「${item.name}」失败：$e');
      return false;
    }
  }

  Future<void> updateAllPlugins() async {
    if (core == null || updatingAllPlugins || pluginUpdates.isEmpty) return;
    updatingAllPlugins = true;
    notifyListeners();
    int ok = 0;
    int fail = 0;
    try {
      final targets = pluginUpdates.values.toList();
      final remaining = Map<String, PluginUpdateItem>.from(pluginUpdates);
      for (final item in targets) {
        try {
          await core!.invoke('plugin.install_subscription_entry', {'url': item.downloadUrl});
          remaining.remove(item.id);
          ok++;
        } catch (_) {
          fail++;
        }
      }
      pluginUpdates = remaining;
      invalidateDiscoverCaches();
      await refreshSnapshot();
      await refreshLogs();
      showToast(fail > 0 ? '批量更新完成：成功 $ok 个，失败 $fail 个' : '已一键更新全部 $ok 个插件');
    } finally {
      if (!_disposed) {
        updatingAllPlugins = false;
        notifyListeners();
      }
    }
  }

  Future<void> reloadPluginRuntime() async {
    if (core == null) return;
    try {
      final res = await core!.invoke('plugin.reload_runtime') as Map<String, dynamic>;
      invalidateDiscoverCaches();
      await refreshSnapshot();
      await refreshLogs();
      showToast('已重载插件运行时（${res['pluginCount'] ?? plugins.length} 个插件）');
    } catch (e) {
      showToast('重载插件运行时失败：$e');
    }
  }

  Future<void> clearCoverImageCache() async {
    try {
      PaintingBinding.instance.imageCache.clear();
      PaintingBinding.instance.imageCache.clearLiveImages();
      int removedItems = 0;
      if (core != null) {
        final res = await core!.invoke('proxy.clear_image_cache');
        if (res is Map) {
          removedItems = (res['removedItems'] as num?)?.toInt() ?? 0;
        }
      }
      prebufferedEpisodeKeys.clear();
      showToast(removedItems > 0 ? '已清空封面缓存与代理缓存（释放 $removedItems 项）' : '已清空封面缓存');
    } catch (e) {
      showToast('清空封面缓存失败：$e');
    }
  }

  String _formatBackupSummary(dynamic res) {
    if (res is! Map) return '备份导入完成';
    final parts = <String>[];
    final p = (res['plugins'] as num?)?.toInt() ?? 0;
    final sub = (res['subscriptions'] as num?)?.toInt() ?? 0;
    final h = (res['history'] as num?)?.toInt() ?? 0;
    final f = (res['favorites'] as num?)?.toInt() ?? 0;
    final c = (res['cmsSites'] as num?)?.toInt() ?? 0;
    final m = (res['musicPlugins'] as num?)?.toInt() ?? 0;
    if (p > 0) parts.add('插件 $p 个');
    if (sub > 0) parts.add('订阅 $sub 个');
    if (h > 0) parts.add('历史 $h 条');
    if (f > 0) parts.add('收藏 $f 部');
    if (c > 0) parts.add('采集站 $c 个');
    if (m > 0) parts.add('音乐/NAS $m 个');
    return parts.isEmpty ? '已恢复备份配置与偏好' : '备份恢复成功：${parts.join(" · ")}';
  }

  Future<bool> _looksLikeBackupFile(String filePath) async {
    try {
      final f = File(filePath);
      final raf = await f.open();
      try {
        final head = await raf.read(256);
        if (head.length >= 5 &&
            head[0] == 0x49 &&
            head[1] == 0x44 &&
            head[2] == 0x4A &&
            head[3] == 0x42 &&
            head[4] == 0x01) {
          return true;
        }
        final headText = String.fromCharCodes(
          head.where((b) => b >= 9 && b < 127),
        );
        return headText.contains('idjbackup-v1');
      } finally {
        await raf.close();
      }
    } catch (_) {
      return false;
    }
  }

  Future<void> handleDroppedFile(String filePath) async {
    if (core == null) return;
    final lower = filePath.toLowerCase();
    if (lower.endsWith('.mp4') ||
        lower.endsWith('.mkv') ||
        lower.endsWith('.mov') ||
        lower.endsWith('.ts') ||
        lower.endsWith('.flv')) {
      await playLocalFile(filePath);
      return;
    }
    final isBackup =
        lower.endsWith('.idjbackup') || await _looksLikeBackupFile(filePath);
    final fileName = filePath.split(Platform.pathSeparator).last;
    await _runImportTask('正在导入本地文件 $fileName…', () async {
      try {
        if (isBackup) {
          final res = await core!.invoke('backup.import_file', {
            'path': filePath,
          });
          invalidateDiscoverCaches();
          musicHubLoaded = false;
          await refreshSnapshot();
          await refreshLogs();
          if (activeSourceId == null && videoSources.isNotEmpty) {
            await selectHomeSource(videoSources.first.$1);
          }
          showToast(_formatBackupSummary(res));
        } else if (lower.endsWith('.idjplugin')) {
          await core!.invoke('plugin.install_file', {'path': filePath});
          invalidateDiscoverCaches();
          await refreshSnapshot();
          await refreshLogs();
          showToast('已安装插件包');
          if (activeSourceId == null && videoSources.isNotEmpty) {
            await selectHomeSource(videoSources.first.$1);
          }
        } else if (lower.endsWith('.js')) {
          final script = await File(filePath).readAsString();
          final proto =
              script.contains('globalThis.lx') || script.contains('lx.on')
              ? 'lx'
              : 'musicfree';
          await core!.invoke('music.import_script', {
            'script': script,
            'protocol': proto,
          });
          await refreshSnapshot();
          showToast('已导入音乐脚本 ($proto)');
        } else if (lower.endsWith('.m3u') || lower.endsWith('.m3u8')) {
          final content = await File(filePath).readAsString();
          await core!.invoke('tvbox.import_m3u', {
            'content': content,
            'name': fileName,
          });
          await refreshSnapshot();
          showToast('已导入本地 M3U 直播源');
        } else if (lower.endsWith('.json') || lower.endsWith('.txt')) {
          final content = await File(filePath).readAsString();
          if (_looksLikeTvboxOrLive(content)) {
            await core!.invoke('tvbox.import_json', {
              'content': content,
              'name': fileName,
            });
            await refreshSnapshot();
            showToast('已导入 TVBox / 直播配置');
          } else {
            await core!.invoke('plugin.install_text', {
              'text': content,
              'originUrl': filePath,
            });
            invalidateDiscoverCaches();
            await refreshSnapshot();
            if (activeSourceId == null && videoSources.isNotEmpty) {
              await selectHomeSource(videoSources.first.$1);
            }
            showToast('已安装插件 JSON');
          }
        } else {
          showToast('不支持的文件类型：$fileName');
        }
      } catch (e) {
        showToast('处理文件失败：$e');
      }
    });
  }

  bool _looksLikeTvboxOrLive(String text) {
    final t = text.trim();
    if (t.isEmpty || t.contains('"manifest"')) return false;
    return t.contains('#EXTM3U') ||
        t.contains('#EXTINF') ||
        t.contains('#genre#') ||
        t.contains('"sites"') ||
        t.contains('"lives"') ||
        t.contains('"pingtai"') ||
        t.contains('"zhubo"') ||
        t.contains('"storeHouse"') ||
        (t.contains('"urls"') && !t.contains('"plugins"'));
  }

  Future<bool> importLiveUrl(String rawUrl, {String name = ''}) async {
    final url = rawUrl.trim();
    if (url.isEmpty || core == null) return false;
    bool ok = false;
    await _runImportTask('正在解析直播源 / TVBox 配置…', () async {
      try {
        final res = await core!.invoke('tvbox.import_json', {
          'url': url,
          if (name.trim().isNotEmpty) 'name': name.trim(),
        }) as Map<String, dynamic>;
        final sites = (res['addedSites'] as num?)?.toInt() ?? 0;
        final lives = (res['addedLives'] as num?)?.toInt() ?? 0;
        if (!settings.enableTvbox) {
          await updateSettings(settings.copyWith(enableTvbox: true));
        }
        invalidateDiscoverCaches();
        await refreshSnapshot();
        await refreshLogs();
        final parts = <String>[
          if (sites > 0) '$sites 个站点',
          if (lives > 0) '$lives 个直播源',
        ];
        showToast(parts.isEmpty ? '配置已存在或无可新增项' : '已导入 ${parts.join(" · ")}');
        ok = true;
      } catch (e) {
        showToast('导入直播源失败：$e');
      }
    });
    return ok;
  }

  Future<bool> loadLiveSource(String id, {bool silent = false}) async {
    if (core == null || id.isEmpty) return false;
    try {
      await core!.invoke('tvbox.load_live', {'id': id});
      await refreshSnapshot();
      return true;
    } catch (e) {
      if (!silent) showToast('加载直播频道失败：$e');
      return false;
    }
  }

  Future<bool> installPluginText(String text) async {
    if (core == null || text.trim().isEmpty) return false;
    bool ok = false;
    await _runImportTask('正在解析并安装粘贴内容…', () async {
      try {
        final trimmed = text.trim();
        if (trimmed.contains('#EXTM3U') || trimmed.contains('#genre#')) {
          await core!.invoke('tvbox.import_m3u', {
            'content': trimmed,
            'name': '粘贴直播列表',
          });
          showToast('已导入直播列表');
        } else if (_looksLikeTvboxOrLive(trimmed)) {
          final res = await core!.invoke('tvbox.import_json', {
            'content': trimmed,
          }) as Map<String, dynamic>;
          final sites = (res['addedSites'] as num?)?.toInt() ?? 0;
          final lives = (res['addedLives'] as num?)?.toInt() ?? 0;
          showToast('已导入 TVBox（$sites 个站点 · $lives 个直播源）');
        } else {
          await core!.invoke('plugin.install_text', {
            'text': trimmed,
            'originUrl': 'paste',
          });
          showToast('已安装插件');
        }
        invalidateDiscoverCaches();
        musicHubLoaded = false;
        await refreshSnapshot();
        await refreshLogs();
        if (activeSourceId == null && videoSources.isNotEmpty) {
          await selectHomeSource(videoSources.first.$1);
        }
        ok = true;
      } catch (e) {
        showToast('解析失败：$e');
      }
    });
    return ok;
  }

  Future<bool> importLiveText(String content, {String name = ''}) async {
    if (core == null || content.trim().isEmpty) return false;
    try {
      final trimmed = content.trim();
      final res = await core!.invoke('tvbox.import_json', {
        'content': trimmed,
        if (name.trim().isNotEmpty) 'name': name.trim(),
      }) as Map<String, dynamic>;
      final sites = (res['addedSites'] as num?)?.toInt() ?? 0;
      final lives = (res['addedLives'] as num?)?.toInt() ?? 0;
      final parts = <String>[
        if (sites > 0) '$sites 个站点',
        if (lives > 0) '$lives 个直播源',
      ];
      showToast(parts.isEmpty ? '已导入直播源' : '已导入 ${parts.join(" · ")}');
      await refreshSnapshot();
      return true;
    } catch (e) {
      showToast('导入直播源失败：$e');
      return false;
    }
  }

  Future<void> removeLiveSource(String id) async {
    if (core == null) return;
    try {
      await core!.invoke('tvbox.remove_live', {'id': id});
      await refreshSnapshot();
      showToast('已移除直播源');
    } catch (e) {
      showToast('移除失败：$e');
    }
  }

  Future<bool> addMacCmsSite({
    required String name,
    required String api,
    bool adult = false,
  }) async {
    if (core == null) return false;
    try {
      await core!.invoke('maccms.add', {
        'name': name.trim(),
        'api': api.trim(),
        'adult': adult,
      });
      if (!settings.enableMaccms) {
        await updateSettings(settings.copyWith(enableMaccms: true));
      }
      await refreshSnapshot();
      showToast('已添加采集站');
      return true;
    } catch (e) {
      showToast('添加采集站失败：$e');
      return false;
    }
  }

  Future<void> toggleMacCmsSite(String key, bool enabled) async {
    if (core == null) return;
    await core!.invoke('maccms.toggle', {'key': key, 'enabled': enabled});
    await refreshSnapshot();
  }

  Future<void> removeMacCmsSite(String key) async {
    if (core == null) return;
    await core!.invoke('maccms.remove', {'key': key});
    await refreshSnapshot();
    showToast('已移除采集站');
  }

  Future<void> updatePluginSettings(
    String id,
    Map<String, String> values,
  ) async {
    if (core == null) return;
    try {
      await core!.invoke('plugin.update_settings', {
        'id': id,
        'settings': values,
      });
      invalidateDiscoverCaches();
      await refreshSnapshot();
      showToast('插件参数已保存');
    } catch (e) {
      showToast('保存参数失败：$e');
    }
  }

  bool _pluginAlreadyAllowsHost(String pluginId, String host) {
    final p = plugins.where((x) => x.id == pluginId).firstOrNull;
    if (p == null) return false;
    final allRules = <String>[
      ...p.httpDomains,
      ...p.mediaDomains,
      ...p.extraDomains,
    ];
    final h = host.toLowerCase();
    for (final raw in allRules) {
      final r = raw.trim().toLowerCase();
      if (r.startsWith('*.')) {
        final suffix = r.substring(2);
        if (h == suffix || h.endsWith('.$suffix')) return true;
      } else if (h == r) {
        return true;
      }
    }
    return false;
  }

  String _pluginDisplayName(String pluginId) {
    final p = plugins.where((x) => x.id == pluginId).firstOrNull;
    return p?.name ?? pluginId;
  }

  void _clearDomainAuthDenials(String pluginId) {
    final prefix = '$pluginId#';
    _deniedDomainAuthUntil.removeWhere((k, _) => k.startsWith(prefix));
  }

  Future<bool> requestPluginDomainAuth(String pluginId, String rawHost) async {
    if (core == null) return false;
    final host = rawHost.trim().toLowerCase();
    if (host.isEmpty || !host.contains('.')) return false;
    if (_pluginAlreadyAllowsHost(pluginId, host)) return true;

    final key = '$pluginId#$host';
    final deniedUntil = _deniedDomainAuthUntil[key];
    if (deniedUntil != null && deniedUntil.isAfter(DateTime.now())) {
      return false;
    }

    final existing = _inflightDomainAuth[key];
    if (existing != null) {
      return await existing;
    }

    final completer = Completer<bool>();
    _inflightDomainAuth[key] = completer.future;

    final prev = _domainDialogSerial;
    final releaseGate = Completer<void>();
    _domainDialogSerial = releaseGate.future;

    () async {
      try {
        await prev;
        await refreshSnapshot();
        if (_pluginAlreadyAllowsHost(pluginId, host)) {
          completer.complete(true);
          return;
        }
        final untilNow = _deniedDomainAuthUntil[key];
        if (untilNow != null && untilNow.isAfter(DateTime.now())) {
          completer.complete(false);
          return;
        }
        final decisionCompleter = Completer<String?>();
        pendingDomainAuth = PendingDomainAuthRequest(
          pluginId: pluginId,
          pluginName: _pluginDisplayName(pluginId),
          host: host,
          wildcard: AppController.suggestedWildcardDomain(host),
          finish: (chosenRule) {
            if (!decisionCompleter.isCompleted) {
              decisionCompleter.complete(chosenRule);
            }
          },
        );
        notifyListeners();

        final chosen = await decisionCompleter.future.timeout(
          const Duration(seconds: 60),
          onTimeout: () => null,
        );
        pendingDomainAuth = null;
        notifyListeners();

        if (chosen != null && chosen.isNotEmpty) {
          await core!.invoke('plugin.add_domain', {
            'id': pluginId,
            'domain': chosen,
          });
          _clearDomainAuthDenials(pluginId);
          invalidateDiscoverCaches();
          await refreshSnapshot();
          showToast('已授权域名：$chosen');
          completer.complete(true);
        } else {
          _deniedDomainAuthUntil[key] = DateTime.now().add(
            const Duration(seconds: 60),
          );
          completer.complete(false);
        }
      } catch (_) {
        pendingDomainAuth = null;
        notifyListeners();
        if (!completer.isCompleted) completer.complete(false);
      } finally {
        _inflightDomainAuth.remove(key);
        if (!releaseGate.isCompleted) releaseGate.complete();
      }
    }();

    return completer.future;
  }

  void resolvePendingDomainAuth(String? chosenRule) {
    final req = pendingDomainAuth;
    if (req == null) return;
    req.finish(chosenRule);
  }

  Future<bool> addPluginExtraDomain(String id, String domain) async {
    if (core == null || domain.trim().isEmpty) return false;
    try {
      await core!.invoke('plugin.add_domain', {
        'id': id,
        'domain': domain.trim(),
      });
      _clearDomainAuthDenials(id);
      await refreshSnapshot();
      showToast('已授权域名：${domain.trim()}');
      return true;
    } catch (e) {
      showToast('添加域名失败：$e');
      return false;
    }
  }

  Future<void> removePluginExtraDomain(String id, String domain) async {
    if (core == null) return;
    try {
      await core!.invoke('plugin.remove_domain', {'id': id, 'domain': domain});
      _clearDomainAuthDenials(id);
      await refreshSnapshot();
      showToast('已移除域名：$domain');
    } catch (e) {
      showToast('移除域名失败：$e');
    }
  }

  Future<void> togglePlugin(String id, bool enabled) async {
    if (core == null) return;
    await core!.invoke('plugin.toggle', {'id': id, 'enabled': enabled});
    invalidateDiscoverCaches();
    await refreshSnapshot();
  }

  Future<void> togglePluginsBatch(Iterable<String> ids, bool enabled) async {
    if (core == null) return;
    final list = ids.toSet().toList();
    if (list.isEmpty) return;
    int changed = 0;
    for (final id in list) {
      try {
        await core!.invoke('plugin.toggle', {'id': id, 'enabled': enabled});
        changed++;
      } catch (_) {}
    }
    invalidateDiscoverCaches();
    await refreshSnapshot();
    showToast(enabled ? '已批量启用 $changed 个插件' : '已批量停用 $changed 个插件');
  }

  Future<void> removePlugin(String id) async {
    if (core == null) return;
    await core!.invoke('plugin.remove', {'id': id});
    if (activeSourceId == id) {
      activeSourceId = null;
      homeItems = [];
      homeCategories = [];
    }
    invalidateDiscoverCaches();
    await refreshSnapshot();
    showToast('已移除插件');
  }

  Future<void> removePluginsBatch(Iterable<String> ids) async {
    if (core == null) return;
    final list = ids.toSet().toList();
    if (list.isEmpty) return;
    int removed = 0;
    for (final id in list) {
      try {
        await core!.invoke('plugin.remove', {'id': id});
        if (activeSourceId == id) {
          activeSourceId = null;
          homeItems = [];
          homeCategories = [];
        }
        removed++;
      } catch (_) {}
    }
    invalidateDiscoverCaches();
    await refreshSnapshot();
    showToast('已批量卸载 $removed 个插件');
  }

  Future<void> clearPluginData(String id) async {
    if (core == null) return;
    await core!.invoke('plugin.clear_data', {'id': id});
    invalidateDiscoverCaches();
    await refreshSnapshot();
    showToast('已清空该插件缓存与登录态');
  }

  Future<void> testPlugin(String id) async {
    if (core == null) return;
    try {
      final res = await core!.invoke('plugin.test', {
        'pluginId': id,
      }) as Map<String, dynamic>;
      await refreshSnapshot();
      await refreshLogs();
      showToast('测试通过：${res['itemCount']} 条内容 (${res['latencyMs']}ms)');
    } catch (e) {
      await refreshLogs();
      showToast('测试失败：$e');
    }
  }

  Future<void> fetchSuggestions(String keyword) async {
    final q = keyword.trim();
    if (core == null || q.isEmpty) {
      searchSuggestions = [];
      notifyListeners();
      return;
    }
    try {
      final res = await core!.invoke('plugin.suggestions', {
        'keyword': q,
        'limit': 6,
      }) as Map<String, dynamic>;
      searchSuggestions = ((res['items'] as List?) ?? const [])
          .map((e) => MediaItem.fromJson(Map<String, dynamic>.from(e as Map)))
          .toList();
      notifyListeners();
    } catch (_) {}
  }

  void openSearch(String query, {String? pluginId}) {
    final trimmed = query.trim();
    final validPid =
        (pluginId != null &&
            pluginId.isNotEmpty &&
            videoOnlyPlugins.any((p) => p.id == pluginId && p.hasCap('search')))
        ? pluginId
        : '';
    searchQuery = trimmed;
    searchPluginId = validPid;
    commandPaletteOpen = true;
    notifyListeners();
    if (trimmed.isNotEmpty) {
      searchAllMedia(trimmed, pluginId: validPid);
    } else {
      ensureHotSearchLoaded();
    }
  }

  void setSearchPluginFilter(String pluginId) {
    if (searchPluginId == pluginId) return;
    searchPluginId = pluginId;
    notifyListeners();
    if (searchQuery.trim().isNotEmpty) {
      searchAllMedia(searchQuery, pluginId: pluginId);
    }
  }

  Future<void> ensureHotSearchLoaded() async {
    if (hotSearchItems.isNotEmpty || core == null) return;
    if (homeItems.isNotEmpty) {
      hotSearchItems = homeItems.take(12).toList();
      notifyListeners();
      return;
    }
    final p = rankCapablePlugins.firstOrNull;
    if (p == null) return;
    try {
      final h = await core!.invoke('plugin.home', {
        'pluginId': p.id,
      }) as Map<String, dynamic>;
      final items = ((h['items'] as List?) ?? const [])
          .map((e) => MediaItem.fromJson(Map<String, dynamic>.from(e as Map)))
          .take(12)
          .toList();
      if (items.isNotEmpty) {
        hotSearchItems = items;
        notifyListeners();
      }
    } catch (_) {}
  }

  Future<void> searchAllMedia(
    String keyword, {
    String? pluginId,
    bool loadMore = false,
  }) async {
    var q = keyword.trim();
    if (core == null || q.isEmpty) return;
    var pid = pluginId ?? searchPluginId;

    // Support `@片源名 关键词` inline syntax
    if (q.startsWith('@') && q.contains(' ')) {
      final sp = q.indexOf(' ');
      final token = q.substring(1, sp).trim().toLowerCase();
      final rest = q.substring(sp + 1).trim();
      if (token.isNotEmpty && rest.isNotEmpty) {
        final matchSrc = allVideoSources.where((s) {
          final disp = displaySourceName(s.$1, s.$2).toLowerCase();
          return disp.contains(token) ||
              s.$2.toLowerCase().contains(token) ||
              s.$1.toLowerCase().contains(token);
        }).firstOrNull;
        if (matchSrc != null) {
          pid = matchSrc.$1;
          q = rest;
        }
      }
    }

    if (loadMore && (loadingMoreSearch || !searchHasMore)) return;

    searchQuery = q;
    searchPluginId = pid;
    if (loadMore) {
      loadingMoreSearch = true;
    } else {
      searchingMedia = true;
      searchPage = 1;
      searchNextCursor = null;
      searchHasMore = false;
      searchResults = [];
      searchHiddenCount = 0;
    }
    notifyListeners();
    try {
      final page = loadMore ? searchPage + 1 : 1;
      if (pid.startsWith('folder:')) {
        final fid = pid.substring('folder:'.length);
        final folder = settings.homeFolders
            .where((f) => f.id == fid)
            .firstOrNull;
        final memberIds = folder?.sourceKeys ?? const <String>[];
        final merged = <MediaItem>[];
        final seen = searchResults.map((e) => e.sid).toSet();
        var anyMore = false;
        await Future.wait(
          memberIds.map((mid) async {
            try {
              final r = await core!.invoke('plugin.search', {
                'keyword': q,
                'pluginId': mid,
                'page': page,
              }) as Map<String, dynamic>;
              final list = ((r['items'] as List?) ?? const [])
                  .map(
                    (e) =>
                        MediaItem.fromJson(Map<String, dynamic>.from(e as Map)),
                  )
                  .toList();
              if (r['hasMore'] == true && list.isNotEmpty) anyMore = true;
              for (final it in list) {
                if (seen.add(it.sid)) merged.add(it);
              }
            } catch (_) {}
          }),
        );
        searchResults = loadMore ? [...searchResults, ...merged] : merged;
        searchHasMore = anyMore && merged.isNotEmpty;
        searchPage = page;
        searchNextCursor = null;
      } else {
        final res = await core!.invoke('plugin.search', {
          'keyword': q,
          'pluginId': pid,
          'page': page,
          if (loadMore &&
              searchNextCursor != null &&
              searchNextCursor!.isNotEmpty)
            'cursor': searchNextCursor,
        }) as Map<String, dynamic>;
        final fetched = ((res['items'] as List?) ?? const [])
            .map((e) => MediaItem.fromJson(Map<String, dynamic>.from(e as Map)))
            .toList();
        if (loadMore) {
          final seen = searchResults.map((e) => e.sid).toSet();
          final fresh = fetched.where((e) => !seen.contains(e.sid)).toList();
          searchResults = [...searchResults, ...fresh];
          searchHasMore = res['hasMore'] == true && fresh.isNotEmpty;
        } else {
          searchResults = fetched;
          searchHasMore = res['hasMore'] == true && fetched.isNotEmpty;
        }
        searchPage = page;
        searchNextCursor = res['nextCursor']?.toString();
      }
      // 首屏结果按相关性排序并丢掉完全不相关的（源关键词没命中仍返回整页推荐的情况）。
      if (!loadMore) {
        final (kept, dropped) =
            SearchResultGrouper.partitionRelevant(searchResults, q);
        searchHiddenCount = dropped;
        searchResults = SearchResultGrouper.rankByQuery(kept, q);
      }
    } catch (e) {
      showToast('聚合搜索失败：$e');
    } finally {
      searchingMedia = false;
      loadingMoreSearch = false;
      notifyListeners();
    }
  }

  Future<void> toggleFavorite(MediaDetail detail) async {
    if (core == null) return;
    final fav = FavoriteMedia(
      sid: detail.sid,
      pluginId: detail.pluginId,
      title: detail.title,
      cover: detail.cover,
      updatedAtMs: DateTime.now().millisecondsSinceEpoch,
    );
    final res = await core!.invoke(
      'favorite.toggle',
      fav.toJson(),
    ) as Map<String, dynamic>;
    final added = res['favorited'] == true;
    unawaited(
      core!
          .invoke('plugin.account_set_favorite', {
            'pluginId': detail.pluginId,
            'id': detail.id,
            'seriesId': detail.id,
            'favorited': added,
          })
          .catchError((_) {}),
    );
    await refreshSnapshot();
    if (floatingVideoActive &&
        Platform.isMacOS &&
        activeDetail?.sid == detail.sid) {
      unawaited(
        AppController._floatingChannel
            .invokeMethod('updateFavorite', {'isFavorited': added})
            .catchError((_) {}),
      );
    }
    showToast(added ? '已加入收藏' : '已取消收藏');
  }

  Future<void> toggleFavoriteItem(MediaItem item) async {
    if (core == null) return;
    final fav = FavoriteMedia(
      sid: item.sid,
      pluginId: item.pluginId,
      title: item.title,
      cover: item.cover,
      updatedAtMs: DateTime.now().millisecondsSinceEpoch,
    );
    final res = await core!.invoke(
      'favorite.toggle',
      fav.toJson(),
    ) as Map<String, dynamic>;
    await refreshSnapshot();
    showToast(res['favorited'] == true ? '已加入收藏' : '已取消收藏');
  }

  Future<void> removeHistory(String sid) async {
    if (core == null) return;
    await core!.invoke('history.remove', {'sid': sid});
    await refreshSnapshot();
  }

  Future<void> clearHistory() async {
    if (core == null) return;
    await core!.invoke('history.clear');
    await refreshSnapshot();
    showToast('已清空观看历史');
  }

  bool isFavorited(String sid) => favorites.any((f) => f.sid == sid);

  Future<void> autoSyncWebDavOnLaunchIfNeeded() async {
    if (core == null || _disposed || webdavSyncing) return;
    final wd = settings.webdav;
    if (wd == null || wd['autoSync'] != true) return;
    final url = (wd['url'] ?? '').toString().trim();
    if (url.isEmpty) return;
    webdavSyncing = true;
    notifyListeners();
    try {
      await core!.invoke('sync.webdav_sync', {'config': wd});
      if (_disposed) return;
      invalidateDiscoverCaches();
      await refreshSnapshot();
      webdavStatusOk = true;
      webdavStatusMessage = '启动自动同步已完成';
    } catch (e) {
      if (!_disposed) {
        webdavStatusOk = false;
        webdavStatusMessage = '启动自动同步失败：${e.toString().replaceFirst(RegExp(r'^\[[^\]]+\]\s*'), '')}';
      }
    } finally {
      if (!_disposed) {
        webdavSyncing = false;
        notifyListeners();
      }
    }
  }

  /// 退出 / 最小化到托盘前自动同步一次（与安卓 ON_STOP 对齐）：12 秒超时，失败只记状态不阻塞退出。
  Future<void> autoSyncWebDavOnExit() async {
    if (core == null || _disposed || webdavSyncing) return;
    final wd = settings.webdav;
    if (wd == null || wd['autoSync'] != true) return;
    final url = (wd['url'] ?? '').toString().trim();
    if (url.isEmpty) return;
    webdavSyncing = true;
    try {
      await core!.invoke('sync.webdav_sync', {'config': wd}).timeout(const Duration(seconds: 12));
      if (_disposed) return;
      invalidateDiscoverCaches();
      await refreshSnapshot();
      webdavStatusOk = true;
      webdavStatusMessage = '退出前自动同步已完成';
    } catch (e) {
      webdavStatusOk = false;
      webdavStatusMessage =
          '退出前自动同步失败：${e.toString().replaceFirst(RegExp(r'^\[[^\]]+\]\s*'), '')}';
    } finally {
      webdavSyncing = false;
    }
  }

  Future<bool> testAndSaveWebDav(Map<String, dynamic> cfg) async {
    if (core == null || webdavSyncing) return false;
    webdavSyncing = true;
    notifyListeners();
    try {
      final res = await core!.invoke('sync.webdav_test', {'config': cfg, 'save': true}) as Map<String, dynamic>;
      if (_disposed) return false;
      await refreshSnapshot();
      await refreshLogs();
      final ms = (res['elapsedMs'] as num?)?.toInt() ?? 0;
      webdavStatusOk = true;
      webdavStatusMessage = '连接测试通过并已保存（${ms}ms）';
      showToast(webdavStatusMessage!);
      return true;
    } catch (e) {
      if (!_disposed) {
        final msg = e.toString().replaceFirst(RegExp(r'^\[[^\]]+\]\s*'), '');
        webdavStatusOk = false;
        webdavStatusMessage = '连接测试失败：$msg';
        showToast(webdavStatusMessage!);
      }
      return false;
    } finally {
      if (!_disposed) {
        webdavSyncing = false;
        notifyListeners();
      }
    }
  }

  Future<void> syncWebDav(Map<String, dynamic>? cfg) async {
    if (core == null || webdavSyncing) return;
    webdavSyncing = true;
    notifyListeners();
    try {
      await core!.invoke('sync.webdav_sync', {'config': cfg});
      if (_disposed) return;
      invalidateDiscoverCaches();
      await refreshSnapshot();
      await refreshLogs();
      webdavStatusOk = true;
      webdavStatusMessage = 'WebDAV 双向同步完成';
      showToast(webdavStatusMessage!);
    } catch (e) {
      if (!_disposed) {
        final msg = e.toString().replaceFirst(RegExp(r'^\[[^\]]+\]\s*'), '');
        webdavStatusOk = false;
        webdavStatusMessage = '同步失败：$msg';
        showToast(webdavStatusMessage!);
      }
    } finally {
      if (!_disposed) {
        webdavSyncing = false;
        notifyListeners();
      }
    }
  }

  Future<void> pushWebDav(Map<String, dynamic>? cfg) async {
    if (core == null || webdavSyncing) return;
    webdavSyncing = true;
    notifyListeners();
    try {
      await core!.invoke('sync.webdav_push', {'config': cfg});
      if (_disposed) return;
      await refreshSnapshot();
      await refreshLogs();
      webdavStatusOk = true;
      webdavStatusMessage = '已将本机配置仅上传至 WebDAV';
      showToast(webdavStatusMessage!);
    } catch (e) {
      if (!_disposed) {
        final msg = e.toString().replaceFirst(RegExp(r'^\[[^\]]+\]\s*'), '');
        webdavStatusOk = false;
        webdavStatusMessage = '上传失败：$msg';
        showToast(webdavStatusMessage!);
      }
    } finally {
      if (!_disposed) {
        webdavSyncing = false;
        notifyListeners();
      }
    }
  }

  Future<void> pullWebDav(Map<String, dynamic>? cfg) async {
    if (core == null || webdavSyncing) return;
    webdavSyncing = true;
    notifyListeners();
    try {
      await core!.invoke('sync.webdav_pull', {'config': cfg});
      if (_disposed) return;
      invalidateDiscoverCaches();
      await refreshSnapshot();
      await refreshLogs();
      webdavStatusOk = true;
      webdavStatusMessage = '已按云端优先完成拉取恢复';
      showToast(webdavStatusMessage!);
    } catch (e) {
      if (!_disposed) {
        final msg = e.toString().replaceFirst(RegExp(r'^\[[^\]]+\]\s*'), '');
        webdavStatusOk = false;
        webdavStatusMessage = '拉取失败：$msg';
        showToast(webdavStatusMessage!);
      }
    } finally {
      if (!_disposed) {
        webdavSyncing = false;
        notifyListeners();
      }
    }
  }

  Future<void> clearWebDavConfig() async {
    if (core == null || webdavSyncing) return;
    webdavSyncing = true;
    notifyListeners();
    try {
      await core!.invoke('sync.webdav_clear');
      if (_disposed) return;
      await refreshSnapshot();
      await refreshLogs();
      webdavStatusOk = null;
      webdavStatusMessage = '已清除 WebDAV 配置与本地基线';
      showToast(webdavStatusMessage!);
    } catch (e) {
      if (!_disposed) {
        showToast('清除配置失败：$e');
      }
    } finally {
      if (!_disposed) {
        webdavSyncing = false;
        notifyListeners();
      }
    }
  }
}
