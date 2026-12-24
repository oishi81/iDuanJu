part of '../app_controller.dart';

extension AppControllerSourcesExt on AppController {
  // ==================== Computed Source Lists ====================

  /// Non-adult plugins always sort before adult plugins (preserving install order per tier).
  List<InstalledPlugin> get visiblePlugins {
    final list = plugins.where((p) => !p.adult || settings.showAdult).toList();
    final nonAdult = list.where((p) => !p.adult).toList();
    final adult = list.where((p) => p.adult).toList();
    return [...nonAdult, ...adult];
  }

  /// Prioritizes plugins that expose `isRank` categories (non-adult first, Apple CategoryView parity).
  List<InstalledPlugin> get rankCapablePlugins {
    final list = List<InstalledPlugin>.from(videoOnlyPlugins);
    int score(InstalledPlugin p) {
      int s = 0;
      if (p.cachedCategories.any((c) => c.isRank)) s += 8;
      if (!p.adult) s += 4;
      if (p.hasCap('peopleRank')) s += 2;
      if (p.type == 'shortdrama') s += 1;
      return s;
    }

    list.sort((a, b) => score(b).compareTo(score(a)));
    return list;
  }

  /// All enabled visible video/shortdrama/comic/live (+ 采集站) sources sorted by user custom `homeSourceOrder`.
  List<(String, String, String)> get allVideoSources => AppController.filterVideoSourceEntries(
    visiblePlugins,
    homeSourceOrder: settings.homeSourceOrder,
    maccmsSites: maccmsSites,
    includeMacCms: settings.enableMaccms || settings.enableTvbox,
    showAdult: settings.showAdult,
  );

  /// Sources displayed on the Home top bar (excludes sources folded into `hiddenHomeSources`; search still uses all).
  List<(String, String, String)> get videoSources {
    final all = allVideoSources;
    if (settings.hiddenHomeSources.isEmpty) return all;
    final hidden = settings.hiddenHomeSources.toSet();
    return all.where((s) => !hidden.contains(s.$1)).toList();
  }

  Future<void> setHomeSourceOrder(List<String> orderedIds) async {
    await updateSettings(settings.copyWith(homeSourceOrder: orderedIds));
  }

  Future<void> pinHomeSourceToTop(String id) async {
    final ids = allVideoSources.map((s) => s.$1).where((k) => k != id).toList();
    ids.insert(0, id);
    final nextHidden = settings.hiddenHomeSources.where((k) => k != id).toList();
    await updateSettings(settings.copyWith(homeSourceOrder: ids, hiddenHomeSources: nextHidden));
  }

  Future<void> setHomeSourceHidden(String id, bool hidden) async {
    final next = List<String>.from(settings.hiddenHomeSources);
    if (hidden) {
      if (!next.contains(id)) next.add(id);
    } else {
      next.remove(id);
    }
    await updateSettings(settings.copyWith(hiddenHomeSources: next));
    if (hidden && activeSourceId == id) {
      final first = videoSources.firstOrNull;
      if (first != null) {
        await selectHomeSource(first.$1);
      }
    }
  }

  Future<void> setHomeSourcesHiddenBatch(Iterable<String> ids, bool hidden) async {
    final target = ids.toSet();
    if (target.isEmpty) return;
    final next = List<String>.from(settings.hiddenHomeSources);
    if (hidden) {
      for (final id in target) {
        if (!next.contains(id)) next.add(id);
      }
    } else {
      next.removeWhere(target.contains);
    }
    await updateSettings(settings.copyWith(hiddenHomeSources: next));
    if (hidden && activeSourceId != null && target.contains(activeSourceId)) {
      final first = videoSources.firstOrNull;
      if (first != null) {
        await selectHomeSource(first.$1);
      }
    }
  }

  Future<void> showAllHomeSources() async {
    await updateSettings(settings.copyWith(hiddenHomeSources: const []));
    if (activeSourceId == null && videoSources.isNotEmpty) {
      await selectHomeSource(videoSources.first.$1);
    }
  }

  Future<void> resetHomeSourceOrder() async {
    await updateSettings(settings.copyWith(homeSourceOrder: const []));
  }

  // ==================== Home Folders, Aliases, Pinned Search & Speed Test ====================

  String displaySourceName(String id, String fallback) {
    final a = settings.homeAliases[id]?.trim();
    return (a != null && a.isNotEmpty) ? a : fallback;
  }

  Future<void> setHomeSourceAlias(String id, String? alias) async {
    final next = Map<String, String>.from(settings.homeAliases);
    final clean = alias?.trim() ?? '';
    if (clean.isEmpty) {
      next.remove(id);
    } else {
      next[id] = clean.length > 24 ? clean.substring(0, 24) : clean;
    }
    await updateSettings(settings.copyWith(homeAliases: next));
  }

  HomeFolderConfig? folderForSource(String sourceId) {
    for (final f in settings.homeFolders) {
      if (f.sourceKeys.contains(sourceId)) return f;
    }
    return null;
  }

  HomeFolderConfig? get activeHomeFolder => activeSourceId == null ? null : folderForSource(activeSourceId!);

  /// Mixed top-bar items: each item is either `('source', sourceId, displayLabel, 0, icon)` or `('folder', folder.id, folder.name, memberCount, folder.icon)`.
  List<({String kind, String id, String label, int count, String icon, List<(String, String, String)> members})>
  get homeTopBarItems {
    final all = allVideoSources;
    final byId = {for (final s in all) s.$1: s};
    final hidden = settings.hiddenHomeSources.toSet();

    final validFolders = <String, ({HomeFolderConfig cfg, List<(String, String, String)> members})>{};
    final claimedIds = <String>{};
    for (final f in settings.homeFolders) {
      final members = <(String, String, String)>[];
      for (final k in f.sourceKeys) {
        final s = byId[k];
        if (s != null && !claimedIds.contains(k)) {
          claimedIds.add(k);
          members.add((s.$1, displaySourceName(s.$1, s.$2), s.$3));
        }
      }
      if (members.isNotEmpty) {
        validFolders[f.id] = (cfg: f, members: members);
      }
    }

    final rawTokens = <String>[];
    final seenTokens = <String>{};
    for (final f in validFolders.values) {
      final tok = 'folder:${f.cfg.id}';
      if (seenTokens.add(tok)) rawTokens.add(tok);
    }
    for (final s in all) {
      if (!claimedIds.contains(s.$1) && !hidden.contains(s.$1)) {
        if (seenTokens.add(s.$1)) rawTokens.add(s.$1);
      }
    }

    final order = settings.homeSourceOrder;
    if (order.isNotEmpty) {
      final rank = <String, int>{};
      for (int i = 0; i < order.length; i++) {
        rank.putIfAbsent(order[i], () => i);
      }
      rawTokens.sort((a, b) => (rank[a] ?? 100000).compareTo(rank[b] ?? 100000));
    }

    final out =
        <({String kind, String id, String label, int count, String icon, List<(String, String, String)> members})>[];
    for (final tok in rawTokens) {
      if (tok.startsWith('folder:')) {
        final fid = tok.substring('folder:'.length);
        final entry = validFolders[fid];
        if (entry != null) {
          out.add((
            kind: 'folder',
            id: fid,
            label: entry.cfg.name,
            count: entry.members.length,
            icon: entry.cfg.icon,
            members: entry.members,
          ));
        }
      } else {
        final s = byId[tok];
        if (s != null) {
          out.add((
            kind: 'source',
            id: s.$1,
            label: displaySourceName(s.$1, s.$2),
            count: 0,
            icon: '',
            members: const [],
          ));
        }
      }
    }
    return out;
  }

  Future<void> selectHomeFolder(String folderId) async {
    final item = homeTopBarItems.where((x) => x.kind == 'folder' && x.id == folderId).firstOrNull;
    if (item == null || item.members.isEmpty) return;
    final cfg = settings.homeFolders.where((f) => f.id == folderId).firstOrNull;
    final preferredId = cfg?.lastActiveKey;
    final target = item.members.where((m) => m.$1 == preferredId).firstOrNull ?? item.members.first;
    await selectHomeSource(target.$1);
  }

  Future<void> selectSourceInFolder(String folderId, String sourceId) async {
    final nextFolders = settings.homeFolders.map((f) {
      if (f.id == folderId && f.lastActiveKey != sourceId) {
        return f.copyWith(lastActiveKey: sourceId);
      }
      return f;
    }).toList();
    await updateSettings(settings.copyWith(homeFolders: nextFolders));
    await selectHomeSource(sourceId);
  }

  Future<HomeFolderConfig> createHomeFolder({
    required String name,
    String icon = 'folder',
    required List<String> sourceIds,
    bool locked = false,
  }) async {
    final cleanName = name.trim().isEmpty
        ? '新建文件夹'
        : (name.trim().length > 20 ? name.trim().substring(0, 20) : name.trim());
    final keys = sourceIds.map((e) => e.trim()).where((e) => e.isNotEmpty).toSet().toList();
    final fid = 'f_${DateTime.now().millisecondsSinceEpoch.toRadixString(36)}';
    final cleaned = settings.homeFolders
        .map((f) => f.copyWith(sourceKeys: f.sourceKeys.where((k) => !keys.contains(k)).toList()))
        .where((f) => f.sourceKeys.isNotEmpty)
        .toList();
    final folder = HomeFolderConfig(
      id: fid,
      name: cleanName,
      icon: icon,
      sourceKeys: keys,
      lastActiveKey: keys.firstOrNull,
      locked: locked,
    );
    final nextOrder = ['folder:$fid', ...settings.homeSourceOrder.where((t) => t != 'folder:$fid')];
    final nextHidden = settings.hiddenHomeSources.where((k) => !keys.contains(k)).toList();
    await updateSettings(
      settings.copyWith(homeFolders: [...cleaned, folder], homeSourceOrder: nextOrder, hiddenHomeSources: nextHidden),
    );
    return folder;
  }

  Future<void> updateHomeFolder(HomeFolderConfig updated) async {
    final keys = updated.sourceKeys.map((e) => e.trim()).where((e) => e.isNotEmpty).toSet().toList();
    if (keys.isEmpty) {
      await dissolveHomeFolder(updated.id);
      return;
    }
    final nextFolders = <HomeFolderConfig>[];
    for (final f in settings.homeFolders) {
      if (f.id == updated.id) {
        nextFolders.add(
          updated.copyWith(
            name: updated.name.trim().isEmpty ? '文件夹' : updated.name.trim(),
            sourceKeys: keys,
            lastActiveKey: keys.contains(updated.lastActiveKey) ? updated.lastActiveKey : keys.first,
          ),
        );
      } else {
        final rem = f.sourceKeys.where((k) => !keys.contains(k)).toList();
        if (rem.isNotEmpty) {
          nextFolders.add(
            f.copyWith(sourceKeys: rem, lastActiveKey: rem.contains(f.lastActiveKey) ? f.lastActiveKey : rem.first),
          );
        }
      }
    }
    final nextHidden = settings.hiddenHomeSources.where((k) => !keys.contains(k)).toList();
    await updateSettings(settings.copyWith(homeFolders: nextFolders, hiddenHomeSources: nextHidden));
  }

  Future<void> moveSourceToHomeFolder(String sourceId, String folderId) async {
    final nextFolders = <HomeFolderConfig>[];
    for (final f in settings.homeFolders) {
      if (f.id == folderId) {
        final keys = [...f.sourceKeys.where((k) => k != sourceId), sourceId];
        nextFolders.add(f.copyWith(sourceKeys: keys, lastActiveKey: sourceId));
      } else {
        final rem = f.sourceKeys.where((k) => k != sourceId).toList();
        if (rem.isNotEmpty) {
          nextFolders.add(
            f.copyWith(sourceKeys: rem, lastActiveKey: rem.contains(f.lastActiveKey) ? f.lastActiveKey : rem.first),
          );
        }
      }
    }
    final nextHidden = settings.hiddenHomeSources.where((k) => k != sourceId).toList();
    await updateSettings(settings.copyWith(homeFolders: nextFolders, hiddenHomeSources: nextHidden));
  }

  Future<void> removeSourceFromHomeFolder(String sourceId) async {
    final nextFolders = <HomeFolderConfig>[];
    for (final f in settings.homeFolders) {
      final rem = f.sourceKeys.where((k) => k != sourceId).toList();
      if (rem.isNotEmpty) {
        nextFolders.add(
          f.copyWith(sourceKeys: rem, lastActiveKey: rem.contains(f.lastActiveKey) ? f.lastActiveKey : rem.first),
        );
      }
    }
    final aliveFolderTokens = nextFolders.map((f) => 'folder:${f.id}').toSet();
    final nextOrder = settings.homeSourceOrder
        .where((t) => !t.startsWith('folder:') || aliveFolderTokens.contains(t))
        .toList();
    await updateSettings(settings.copyWith(homeFolders: nextFolders, homeSourceOrder: nextOrder));
  }

  Future<void> dissolveHomeFolder(String folderId, {bool foldMembers = false}) async {
    final target = settings.homeFolders.where((f) => f.id == folderId).firstOrNull;
    if (target == null) return;
    final nextFolders = settings.homeFolders.where((f) => f.id != folderId).toList();
    final tok = 'folder:$folderId';
    final nextOrder = List<String>.from(settings.homeSourceOrder);
    final pos = nextOrder.indexOf(tok);
    if (pos >= 0) {
      nextOrder.removeAt(pos);
      final ins = target.sourceKeys.where((k) => !nextOrder.contains(k)).toList();
      nextOrder.insertAll(pos.clamp(0, nextOrder.length), ins);
    }
    final nextHidden = List<String>.from(settings.hiddenHomeSources);
    if (foldMembers) {
      for (final k in target.sourceKeys) {
        if (!nextHidden.contains(k)) nextHidden.add(k);
      }
    }
    await updateSettings(
      settings.copyWith(homeFolders: nextFolders, homeSourceOrder: nextOrder, hiddenHomeSources: nextHidden),
    );
  }

  Future<void> pinTopBarToken(String token) async {
    final curTokens = homeTopBarItems.map((x) => x.kind == 'folder' ? 'folder:${x.id}' : x.id).toList();
    final nextOrder = [
      token,
      ...curTokens.where((t) => t != token),
      ...settings.homeSourceOrder.where((t) => !curTokens.contains(t) && t != token),
    ];
    final nextHidden = token.startsWith('folder:')
        ? settings.hiddenHomeSources
        : settings.hiddenHomeSources.where((k) => k != token).toList();
    await updateSettings(settings.copyWith(homeSourceOrder: nextOrder, hiddenHomeSources: nextHidden));
  }

  Future<void> autoGroupHomeFolders() async {
    final all = allVideoSources;
    final cmsKeys = maccmsSites.map((e) => e.key).toSet();
    final shorts = all.where((s) => !cmsKeys.contains(s.$1) && s.$3 == 'shortdrama').map((s) => s.$1).toList();
    final vods = all.where((s) => !cmsKeys.contains(s.$1) && s.$3 == 'video').map((s) => s.$1).toList();
    final cms = all.where((s) => cmsKeys.contains(s.$1)).map((s) => s.$1).toList();
    final lives = all.where((s) => s.$3 == 'live').map((s) => s.$1).toList();

    final folders = <HomeFolderConfig>[];
    if (shorts.length >= 2) {
      folders.add(
        HomeFolderConfig(id: 'f_auto_short', name: '短剧', icon: 'bolt', sourceKeys: shorts, lastActiveKey: shorts.first),
      );
    }
    if (vods.length >= 2) {
      folders.add(
        HomeFolderConfig(id: 'f_auto_vod', name: '影视', icon: 'film', sourceKeys: vods, lastActiveKey: vods.first),
      );
    }
    if (lives.length >= 2) {
      folders.add(
        HomeFolderConfig(id: 'f_auto_live', name: '直播', icon: 'live', sourceKeys: lives, lastActiveKey: lives.first),
      );
    }
    if (cms.length >= 2) {
      folders.add(
        HomeFolderConfig(id: 'f_auto_cms', name: '采集站', icon: 'server', sourceKeys: cms, lastActiveKey: cms.first),
      );
    }
    if (folders.isEmpty) {
      showToast('同类型片源不足 2 个，暂无需自动归组');
      return;
    }
    final order = folders.map((f) => 'folder:${f.id}').toList();
    await updateSettings(settings.copyWith(homeFolders: folders, homeSourceOrder: order, hiddenHomeSources: const []));
    showToast('已按类型一键生成 ${folders.length} 个顶栏文件夹');
  }

  Future<void> disableSourceById(String id) async {
    if (maccmsSites.any((s) => s.key == id)) {
      await toggleMacCmsSite(id, false);
      showToast('已停用采集站');
    } else if (plugins.any((p) => p.id == id)) {
      await togglePlugin(id, false);
      showToast('已停用片源插件');
    }
  }

  Future<void> disableFolderSourcesBatch(String folderId) async {
    final folder = settings.homeFolders.where((f) => f.id == folderId).firstOrNull;
    if (folder == null || folder.sourceKeys.isEmpty) return;
    final cmsSet = maccmsSites.map((s) => s.key).toSet();
    final pIds = <String>[];
    for (final k in folder.sourceKeys) {
      if (cmsSet.contains(k)) {
        await toggleMacCmsSite(k, false);
      } else {
        pIds.add(k);
      }
    }
    for (final pid in pIds) {
      await togglePlugin(pid, false);
    }
    showToast('已停用「${folder.name}」组内 ${folder.sourceKeys.length} 个片源');
  }

  bool isPinnedSearchSource(String id) => settings.pinnedSearchSources.contains(id);

  Future<void> togglePinnedSearchSource(String id) async {
    final cur = List<String>.from(settings.pinnedSearchSources);
    if (cur.contains(id)) {
      cur.remove(id);
    } else {
      cur.insert(0, id);
    }
    await updateSettings(settings.copyWith(pinnedSearchSources: cur));
  }

  Future<void> runSourcesSpeedTest() async {
    if (testingSourceSpeed || core == null) return;
    testingSourceSpeed = true;
    notifyListeners();
    try {
      final all = allVideoSources;
      const chunk = 6;
      for (int i = 0; i < all.length; i += chunk) {
        final slice = all.skip(i).take(chunk).toList();
        await Future.wait(
          slice.map((s) async {
            final sw = Stopwatch()..start();
            try {
              final res =
                  await core!.invoke('plugin.home', {'pluginId': s.$1}).timeout(const Duration(seconds: 8))
                      as Map<String, dynamic>;
              sw.stop();
              final items = (res['items'] as List?) ?? const [];
              final cats = (res['categories'] as List?) ?? const [];
              sourceLatencyMs[s.$1] = (items.isNotEmpty || cats.isNotEmpty)
                  ? sw.elapsedMilliseconds.clamp(1, 9999)
                  : -1;
            } catch (_) {
              sourceLatencyMs[s.$1] = -1;
            }
          }),
        );
        notifyListeners();
      }
      final dead = sourceLatencyMs.values.where((v) => v < 0).length;
      showToast(dead > 0 ? '测速完成：发现 $dead 个超时或空结果片源' : '测速完成：全部片源连通正常');
    } finally {
      testingSourceSpeed = false;
      notifyListeners();
    }
  }

  int get deadTestedSourceCount =>
      sourceLatencyMs.entries.where((e) => e.value < 0 && allVideoSources.any((s) => s.$1 == e.key)).length;

  Future<void> disableDeadTestedSources() async {
    final deadIds = sourceLatencyMs.entries.where((e) => e.value < 0).map((e) => e.key).toSet();
    if (deadIds.isEmpty) return;
    final cmsSet = maccmsSites.map((s) => s.key).toSet();
    final pIds = <String>[];
    for (final id in deadIds) {
      if (cmsSet.contains(id)) {
        await toggleMacCmsSite(id, false);
      } else if (plugins.any((p) => p.id == id)) {
        pIds.add(id);
      }
      sourceLatencyMs.remove(id);
    }
    for (final pid in pIds) {
      await togglePlugin(pid, false);
    }
    showToast('已一键停用 ${deadIds.length} 个失效片源');
  }

  Future<void> sortHomeSourcesByLatency() async {
    if (sourceLatencyMs.isEmpty) {
      await runSourcesSpeedTest();
    }
    final all = allVideoSources.map((s) => s.$1).toList();
    all.sort((a, b) {
      final la = sourceLatencyMs[a];
      final lb = sourceLatencyMs[b];
      final va = (la == null || la < 0) ? 999999 : la;
      final vb = (lb == null || lb < 0) ? 999999 : lb;
      return va.compareTo(vb);
    });
    await setHomeSourceOrder(all);
    showToast('已按实测响应延迟从快到慢排序');
  }

  Future<void> completeOnboarding() async {
    showOnboarding = false;
    notifyListeners();
    if (!settings.onboardingCompleted) {
      await updateSettings(settings.copyWith(onboardingCompleted: true));
    }
  }

  void reopenOnboarding() {
    showOnboarding = true;
    notifyListeners();
  }

  void setSourceManageOpen(bool open) {
    if (sourceManageOpen == open) return;
    sourceManageOpen = open;
    notifyListeners();
  }

  Future<void> hideToTray() async {
    // 关窗到托盘等价于「退到后台」：会话落盘 + 自动同步一次（与安卓 ON_STOP 对齐）
    unawaited(saveMusicPlaybackSession(force: true).catchError((_) {}));
    unawaited(autoSyncWebDavOnExit().catchError((_) {}));
    try {
      await windowManager.hide();
      showToast('已最小化到系统托盘，点击托盘图标可随时恢复');
    } catch (_) {
      await windowManager.minimize();
    }
  }

  Future<void> restoreFromTray() async {
    try {
      if (await windowManager.isMinimized()) {
        await windowManager.restore();
      }
      await windowManager.show();
      await windowManager.focus();
    } catch (_) {}
  }

  Future<void> quitApp() async {
    if (_quitting) return;
    _quitting = true;
    try {
      await persistMiniWindowBounds();
    } catch (_) {}
    // 退出前把播放会话落盘并把最新状态同步到云端（开启自动同步时），失败不阻塞退出
    try {
      await saveMusicPlaybackSession(force: true).timeout(const Duration(seconds: 3));
    } catch (_) {}
    try {
      await autoSyncWebDavOnExit();
    } catch (_) {}
    try {
      await videoPlayer.stop();
      await musicPlayer.stop();
    } catch (_) {}
    // Always remove the system tray icon before exiting so Windows (Shell_NotifyIcon NIM_DELETE)
    // and macOS (NSStatusBar) never leave a ghost icon until hovered (#112 / #118).
    try {
      await trayManager.destroy();
    } catch (_) {}
    if (Platform.isWindows || Platform.isMacOS) {
      await Future<void>.delayed(const Duration(milliseconds: 250));
    }
    try {
      await windowManager.setPreventClose(false);
      await windowManager.destroy();
    } catch (_) {}
    exit(0);
  }

  void setWindowMaximized(bool v) {
    if (windowMaximized == v) return;
    windowMaximized = v;
    notifyListeners();
  }

  void setWindowFullScreen(bool v) {
    if (windowFullScreen == v) return;
    windowFullScreen = v;
    notifyListeners();
  }

  Future<void> togglePlayerFullScreen([bool? force]) async {
    try {
      final actual = await windowManager.isFullScreen();
      final next = force ?? !actual;
      if (next && miniDramaWindowMode) {
        await toggleMiniDramaWindow();
      }
      await windowManager.setFullScreen(next);
      windowFullScreen = next;
      notifyListeners();
    } catch (e) {
      showToast('全屏切换失败：$e');
    }
  }

  List<InstalledPlugin> get videoOnlyPlugins => AppController.filterVideoOnlyPlugins(visiblePlugins);

  List<InstalledPlugin> get filterCapablePlugins => videoOnlyPlugins.where((p) => p.hasCap('filterPanel')).toList();

  List<InstalledPlugin> get peopleRankPlugins =>
      visiblePlugins.where((p) => p.enabled && p.hasCap('peopleRank')).toList();

  /// Main Profile account list excludes `music` plugins (which manage login inside Music Hub).
  List<InstalledPlugin> get loginCapablePlugins =>
      visiblePlugins.where((p) => p.enabled && p.allowsLogin && p.type != 'music').toList();

  List<InstalledPlugin> get comicPlugins => visiblePlugins.where((p) => p.enabled && p.type == 'comic').toList();

  /// Unified music sources: ALL `type: "music"` idj1 plugins + MusicFree + LX + NAS!
  List<UnifiedMusicSource> get unifiedMusicSources {
    final out = <UnifiedMusicSource>[];
    for (final p in plugins) {
      if (p.type != 'music') continue;
      out.add(
        UnifiedMusicSource(
          id: p.id,
          name: p.name,
          protocol: 'idj1',
          version: p.version,
          author: p.author,
          loginUrl: p.resolvedLoginUrl,
          enabled: p.enabled,
          capabilities: p.capabilities,
          allowsLogin: p.allowsLogin,
          supportsQrLogin: p.supportsQrLogin,
          profile: accountProfiles[p.id],
        ),
      );
    }
    for (final m in musicPlugins) {
      out.add(
        UnifiedMusicSource(
          id: m.id,
          name: m.name,
          protocol: m.protocol,
          version: m.version,
          author: m.author,
          sourceUrl: m.sourceUrl,
          nasKind: m.nasKind,
          enabled: m.enabled,
          capabilities: m.capabilities,
        ),
      );
    }
    return out;
  }

  List<String> get homeGroups {
    final groups = <String>[];
    for (final c in homeCategories) {
      final g = c.resolvedGroup;
      if (g != null && !groups.contains(g)) {
        groups.add(g);
      }
    }
    return groups;
  }

  List<CategoryDef> get visibleHomeSubCategories {
    final groups = homeGroups;
    if (groups.isEmpty) return homeCategories;
    final g = (activeHomeGroup != null && groups.contains(activeHomeGroup)) ? activeHomeGroup! : groups.first;
    return homeCategories.where((c) => c.resolvedGroup == g).toList();
  }

  void invalidateDiscoverCaches() {
    _actorRankGen++;
    discoverPluginId = null;
    discoverCategories = [];
    discoverRankGroup = null;
    discoverRankCatId = null;
    discoverRankItems = [];
    discoverRankOffset = 0;
    discoverRankSessionId = null;
    filterPluginId = null;
    filterRows = [];
    filterItems = [];
    filterOffset = 0;
    filterSessionId = null;
    actorRankPluginId = null;
    rankedActors = [];
    actorRankOffset = 0;
    actorRankSessionId = '';
    actorRankHasMore = true;
    loadingActorRank = false;
    hotSearchItems = [];
    musicHubLoaded = false;
    _episodePlayCache.clear();
    prebufferedEpisodeKeys.clear();
  }

  // ==================== Shell & UI State ====================

  bool get hasActiveVideo => activeDetail != null || activeLiveChannelTitle != null;
  bool get isPlayingLive => AppController.resolveIsPlayingLive(
    activeLiveChannelTitle: activeLiveChannelTitle,
    activeDetail: activeDetail,
    plugins: plugins,
  );
  double get effectiveVideoRate => AppController.effectiveRateFor(playbackSpeed, isLive: isPlayingLive);
  double get effectiveVideoVolume => videoMuted ? 0.0 : videoVolume.clamp(0.0, 1.0).toDouble();
  double get effectiveMusicVolume => musicMuted ? 0.0 : musicVolume.clamp(0.0, 1.0).toDouble();

  void showToast(String msg) {
    toastMessage = msg;
    _toastTimer?.cancel();
    _toastTimer = Timer(const Duration(seconds: 3), () {
      toastMessage = null;
      notifyListeners();
    });
    notifyListeners();
  }

  void setMusicNowPlayingOpen(bool open) {
    if (musicNowPlayingOpen == open) return;
    musicNowPlayingOpen = open;
    notifyListeners();
  }

  void setMusicSubTab(int idx) {
    if (musicSubTab == idx) return;
    musicSubTab = idx;
    notifyListeners();
  }

  void closeOverlays() {
    if (closeTopTelegramOverlay()) {
      return;
    }
    if (musicNowPlayingOpen) {
      musicNowPlayingOpen = false;
      notifyListeners();
      return;
    }
    if (inspectingActor != null || loadingActor) {
      inspectingActor = null;
      loadingActor = false;
      actorError = null;
      notifyListeners();
      return;
    }
    if (inspectingDetail != null || loadingDetail) {
      inspectingDetail = null;
      loadingDetail = false;
      detailError = null;
      notifyListeners();
    }
  }

  void setTab(NavTab tab) {
    if (tab == NavTab.player && !hasActiveVideo) {
      showToast('请先选择一部剧集或直播开始播放');
      return;
    }
    if (tab == NavTab.player && floatingVideoActive) {
      restoreFloatingVideoToMain();
      return;
    }
    final leavingPlayer = activeTab == NavTab.player && tab != NavTab.player;
    if (tab != NavTab.player) {
      _returnTab = tab;
    } else {
      musicNowPlayingOpen = false;
    }
    inspectingDetail = null;
    inspectingActor = null;
    loadingDetail = false;
    loadingActor = false;
    activeTab = tab;
    if (leavingPlayer && !floatingVideoActive) {
      if (!_openingVideo &&
          activeDetail != null &&
          !AppController.isDirectPluginId(activeDetail!.pluginId) &&
          !isPlayingLive) {
        unawaited(_saveCurrentProgress(videoPlayer.state.position, forceCloudReport: true));
      }
      videoPlayer.pause();
      _maybeResumeMusicAfterVideo();
    }
    if (tab == NavTab.discover) {
      ensureDiscoverLoaded();
    } else if (tab == NavTab.music) {
      ensureMusicHubLoaded();
    } else if (tab == NavTab.telegram) {
      ensureTelegramLoaded();
    } else if (tab == NavTab.plugins) {
      refreshLogs();
    }
    notifyListeners();
  }

  Future<void> closePlayer() async {
    if (!floatingVideoActive &&
        !_openingVideo &&
        activeDetail != null &&
        !AppController.isDirectPluginId(activeDetail!.pluginId) &&
        !isPlayingLive) {
      await _saveCurrentProgress(videoPlayer.state.position, forceCloudReport: true);
    }
    if (windowFullScreen) {
      await togglePlayerFullScreen(false);
    }
    if (miniDramaWindowMode) {
      await toggleMiniDramaWindow();
    }
    setTab(_returnTab == NavTab.player ? NavTab.home : _returnTab);
  }

  void toggleRailExpanded() {
    railExpanded = !railExpanded;
    notifyListeners();
  }

  void setCommandPalette(bool open) {
    commandPaletteOpen = open;
    if (!open) searchSuggestions = [];
    notifyListeners();
  }

  List<NavTab> orderedVisibleNavTabs() {
    final visible = <NavTab>[
      NavTab.home,
      NavTab.discover,
      if (settings.enableTvbox) NavTab.tvbox,
      if (comicPlugins.isNotEmpty) NavTab.comic,
      if (novelPlugins.isNotEmpty) NavTab.novel,
      NavTab.music,
      if (settings.enableTelegram) NavTab.telegram,
      NavTab.plugins,
    ];
    return AppController.resolveOrderedNavTabs(
      savedOrder: settings.bottomTabOrder,
      visibleTabs: visible,
    );
  }

  List<NavTab> orderedAllRailNavTabs() => AppController.resolveOrderedNavTabs(
    savedOrder: settings.bottomTabOrder,
    visibleTabs: AppController.defaultRailTabOrder,
  );

  String navTabLabel(NavTab tab) =>
      AppController.resolveNavTabLabel(tab, settings.bottomTabLabels);

  Future<void> saveBottomTabPrefs(
    List<String> order,
    Map<String, String> labels,
  ) async {
    final mergedOrder = AppController.mergeBottomTabOrderForSave(
      desktopOrder: order,
      existingOrder: settings.bottomTabOrder,
    );
    final mergedLabels = AppController.mergeBottomTabLabelsForSave(
      desktopLabels: labels,
      existingLabels: settings.bottomTabLabels,
    );
    await updateSettings(
      settings.copyWith(
        bottomTabOrder: mergedOrder,
        bottomTabLabels: mergedLabels,
      ),
    );
    showToast('导航栏排序与名称已保存');
  }

  Future<void> resetBottomTabPrefs() async {
    await updateSettings(
      settings.copyWith(
        bottomTabOrder: const [],
        bottomTabLabels: const {},
      ),
    );
    showToast('已恢复默认导航栏排序与名称');
  }

  Future<void> setThemeMode(String mode) async {
    final normalized = (mode == 'system' || mode == 'light' || mode == 'dark') ? mode : 'dark';
    final nextDark = switch (normalized) {
      'light' => false,
      'dark' => true,
      _ => settings.darkMode,
    };
    await updateSettings(settings.copyWith(themeMode: normalized, darkMode: nextDark));
  }

  Future<void> toggleTheme({Brightness? currentPlatformBrightness}) async {
    final currentlyDark = switch (settings.themeMode) {
      'light' => false,
      'dark' => true,
      'system' => (currentPlatformBrightness ?? Brightness.dark) == Brightness.dark,
      _ => settings.darkMode,
    };
    await setThemeMode(currentlyDark ? 'light' : 'dark');
  }

  Future<void> updateSettings(AppSettings next) async {
    final adultChanged = next.showAdult != settings.showAdult;
    final hwChanged = next.hardwareDecode != settings.hardwareDecode;
    final eqChanged = next.musicEqPreset != settings.musicEqPreset;
    final autoNextChanged = next.autoNextEpisode != settings.autoNextEpisode;
    final speedChanged = (next.defaultPlaybackSpeed - settings.defaultPlaybackSpeed).abs() > 0.01;
    final volChanged = (next.videoVolume - settings.videoVolume).abs() > 0.005;
    final musicVolChanged = (next.musicVolume - settings.musicVolume).abs() > 0.005;
    final patch = next.changedFieldsSince(settings);
    settings = next;
    _syncThemeNotifier();
    if (speedChanged) {
      playbackSpeed = next.defaultPlaybackSpeed.clamp(0.5, 3.0);
      if (!isPlayingLive) {
        unawaited(videoPlayer.setRate(playbackSpeed).catchError((_) {}));
      }
    }
    if (volChanged) {
      videoVolume = next.videoVolume.clamp(0.0, 1.0).toDouble();
      videoMuted = videoVolume <= 0.001;
      unawaited(videoPlayer.setVolume(effectiveVideoVolume * 100.0).catchError((_) {}));
    }
    if (musicVolChanged) {
      musicVolume = next.musicVolume.clamp(0.0, 1.0).toDouble();
      musicMuted = musicVolume <= 0.001;
      unawaited(musicPlayer.setVolume(effectiveMusicVolume * 100.0).catchError((_) {}));
    }
    notifyListeners();
    if (hwChanged) {
      unawaited(_configureMpvProperties(useHardware: next.hardwareDecode));
    }
    if (autoNextChanged) {
      if (next.autoNextEpisode && hasActiveVideo && !floatingVideoActive && !isPlayingLive) {
        _schedulePrebufferNextEpisodes(_playGen);
      }
    }
    if (!next.enableTelegram && activeTab == NavTab.telegram) {
      setTab(NavTab.home);
    }
    if (eqChanged) {
      unawaited(_applyMusicEqPreset(next.musicEqPreset));
    }
    if (core == null) return;
    try {
      await core!.invoke('settings.update', patch);
      if (adultChanged) {
        if (tgFeedLoaded) {
          unawaited(loadTelegramFeed(reset: true));
        }
        if (!next.showAdult && activeSourceId != null && !videoSources.any((s) => s.$1 == activeSourceId)) {
          final first = videoSources.firstOrNull;
          if (first != null) await selectHomeSource(first.$1);
        } else if (next.showAdult && activeSourceId == null && videoSources.isNotEmpty) {
          await selectHomeSource(videoSources.first.$1);
        }
      }
    } catch (e) {
      showToast('保存设置失败：$e');
    }
  }

  Future<void> refreshSnapshot() async {
    if (core == null) return;
    final data = await core!.invoke('library.snapshot') as Map<String, dynamic>;
    plugins = ((data['plugins'] as List?) ?? const [])
        .map((e) => InstalledPlugin.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList();
    subscriptions = ((data['subscriptions'] as List?) ?? const [])
        .map((e) => PluginSubscription.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList();
    musicPlugins = ((data['musicPlugins'] as List?) ?? const [])
        .map((e) => MusicPluginConfig.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList();
    maccmsSites = ((data['maccmsSites'] as List?) ?? const [])
        .map((e) => MacCmsSite.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList();
    liveSources = ((data['liveSources'] as List?) ?? const [])
        .map((e) => LivePlaylistSource.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList();
    history = ((data['history'] as List?) ?? const [])
        .map((e) => WatchProgress.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList();
    favorites = ((data['favorites'] as List?) ?? const [])
        .map((e) => FavoriteMedia.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList();
    musicFavorites = ((data['musicFavorites'] as List?) ?? const [])
        .map((e) => MusicTrack.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList();
    if (data['musicLocalPlaylists'] is List) {
      musicLocalPlaylists = (data['musicLocalPlaylists'] as List)
          .whereType<Map>()
          .map((e) => MusicPlaylist.fromJson(Map<String, dynamic>.from(e)))
          .toList();
    }
    final rawProfs = data['accountProfiles'];
    if (rawProfs is Map) {
      accountProfiles = rawProfs.map(
        (k, v) => MapEntry(k.toString(), PluginAccountProfile.fromJson(Map<String, dynamic>.from(v as Map))),
      );
    } else {
      accountProfiles = {};
    }
    if (data['settings'] is Map) {
      settings = AppSettings.fromJson(Map<String, dynamic>.from(data['settings'] as Map));
      _syncThemeNotifier();
    }
    if (data['tgChannels'] is List) {
      tgChannels = (data['tgChannels'] as List)
          .whereType<Map>()
          .map((e) => TgChannel.fromJson(Map<String, dynamic>.from(e)))
          .where((c) => c.username.isNotEmpty)
          .toList();
    }
    if (data['tgRules'] is List) {
      tgRules = (data['tgRules'] as List)
          .whereType<Map>()
          .map((e) => TgRule.fromJson(Map<String, dynamic>.from(e)))
          .toList();
    }
    if (data['tgFilterMode'] is String) {
      tgFilterMode = (data['tgFilterMode'] as String).trim();
    }
    if (data['tgHeuristics'] is bool) {
      tgHeuristics = data['tgHeuristics'] == true;
    }
    if (data['tgBaseUrl'] is String && (data['tgBaseUrl'] as String).trim().isNotEmpty) {
      tgBaseUrl = (data['tgBaseUrl'] as String).trim();
    }
    if (data['tgAuth'] is Map) {
      tgAuth = TdAuthStatus.fromJson(Map<String, dynamic>.from(data['tgAuth'] as Map));
    }
    if (data['proxyStatus'] is Map) {
      final ps = Map<String, dynamic>.from(data['proxyStatus'] as Map);
      final sys = ps['systemProxy']?.toString().trim();
      detectedSystemProxy = (sys != null && sys.isNotEmpty) ? sys : null;
    }
    IdjDesktopHttpOverrides.configure(
      mode: settings.proxyMode,
      manualUrl: settings.proxyUrl,
      detectedSystemUrl: detectedSystemProxy,
    );
    if (novelPluginId == null || !novelPlugins.any((p) => p.id == novelPluginId)) {
      novelPluginId = novelPlugins.isEmpty ? null : novelPlugins.first.id;
    }
    // 播放会话（跨端续播）：本机还没播着时采用快照里时间更新的那份（启动恢复 / 同步带回）
    if (data['musicPlayback'] is Map) {
      adoptMusicSession(Map<String, dynamic>.from(data['musicPlayback'] as Map));
    }
    notifyListeners();
    await loadNovelShelf();
  }

  // ==================== App Update Check ====================

  Future<void> checkForUpdate({required bool manual}) async {
    if (core == null || checkingUpdate) return;
    if (!Platform.isWindows) return;
    if (!manual && !settings.autoCheckUpdate) return;
    checkingUpdate = true;
    notifyListeners();
    try {
      final res = await core!.invoke('app.check_update', {'manual': manual}) as Map<String, dynamic>;
      if (_disposed) return;
      final hasUpdate = res['hasUpdate'] == true;
      final relMap = res['release'];
      if (hasUpdate && relMap is Map) {
        availableUpdate = AppReleaseInfo.fromJson(Map<String, dynamic>.from(relMap));
      } else if (manual) {
        final ver = (res['currentVersion'] ?? appVersion).toString();
        showToast('已是最新版本（v$ver）');
      }
    } catch (e) {
      if (manual && !_disposed) {
        final hint = (settings.updateMirrorPrefix.isEmpty && settings.proxyMode != 'manual')
            ? '（可在下方配置网络代理或更新加速镜像）'
            : '';
        showToast('检查更新失败：$e$hint');
      }
    } finally {
      if (!_disposed) {
        checkingUpdate = false;
        notifyListeners();
      }
    }
  }

  Future<void> openReleaseListModal() async {
    showReleaseListModal = true;
    notifyListeners();
    await loadReleaseList();
  }

  void closeReleaseListModal() {
    if (!showReleaseListModal) return;
    showReleaseListModal = false;
    notifyListeners();
  }

  Future<void> loadReleaseList() async {
    if (core == null || loadingReleaseList) return;
    loadingReleaseList = true;
    releaseListError = null;
    notifyListeners();
    try {
      final res = await core!.invoke('app.list_releases', {}) as Map<String, dynamic>;
      if (_disposed) return;
      isInstalledWindows = res['isInstalledWindows'] == true;
      final raw = res['releases'];
      if (raw is List) {
        releaseList = raw.whereType<Map>().map((e) => AppReleaseInfo.fromJson(Map<String, dynamic>.from(e))).toList();
      } else {
        releaseList = const [];
      }
    } catch (e) {
      if (!_disposed) {
        releaseListError = e.toString().replaceFirst(RegExp(r'^\[[^\]]+\]\s*'), '');
      }
    } finally {
      if (!_disposed) {
        loadingReleaseList = false;
        notifyListeners();
      }
    }
  }

  Future<void> installOrDownloadRelease(AppReleaseInfo release) async {
    if (Platform.isWindows && release.isInstaller && core != null) {
      if (installingReleaseTag != null) return;
      installingReleaseTag = release.tag;
      notifyListeners();
      try {
        showToast('正在下载 v${release.version} 安装包并校验 SHA-256…');
        await core!.invoke('app.install_windows_release', {
          'assetUrl': release.assetUrl,
          'assetName': release.assetName,
          if (release.sha256 != null && release.sha256!.isNotEmpty) 'sha256': release.sha256,
        });
        if (_disposed) return;
        showToast('安装程序已启动，即将自动覆盖安装并重启…');
        availableUpdate = null;
        showReleaseListModal = false;
        notifyListeners();
        await Future<void>.delayed(const Duration(milliseconds: 500));
        exit(0);
      } catch (e) {
        if (!_disposed) {
          final msg = e.toString().replaceFirst(RegExp(r'^\[[^\]]+\]\s*'), '');
          showToast('下载或启动安装程序失败：$msg');
        }
      } finally {
        if (!_disposed) {
          installingReleaseTag = null;
          notifyListeners();
        }
      }
      return;
    }
    await openExternalUrl(release.downloadUrl);
  }

  void dismissAvailableUpdate() {
    if (availableUpdate == null) return;
    availableUpdate = null;
    notifyListeners();
  }

  Future<void> ignoreAvailableUpdate() async {
    final tag = availableUpdate?.tag;
    availableUpdate = null;
    notifyListeners();
    if (core == null || tag == null || tag.isEmpty) return;
    try {
      final res = await core!.invoke('app.ignore_update', {'tag': tag});
      if (!_disposed && res is Map) {
        settings = AppSettings.fromJson(Map<String, dynamic>.from(res));
        notifyListeners();
      }
      showToast('已忽略此版本更新提醒');
    } catch (_) {}
  }

  Future<String?> setUpdateMirrorPrefix(String raw) async {
    if (core == null) return '核心尚未就绪';
    try {
      final res = await core!.invoke('app.set_update_mirror', {'mirror': raw}) as Map<String, dynamic>;
      if (!_disposed && res['settings'] is Map) {
        settings = AppSettings.fromJson(Map<String, dynamic>.from(res['settings'] as Map));
        notifyListeners();
      }
      final saved = (res['mirror'] ?? '').toString();
      showToast(saved.isEmpty ? '已恢复直连 GitHub 更新' : '已保存更新加速镜像');
      return null;
    } catch (e) {
      return e.toString().replaceFirst(RegExp(r'^\[[^\]]+\]\s*'), '');
    }
  }

  Future<String?> setNetworkProxy({required String mode, required String url}) async {
    if (core == null) return '核心尚未就绪';
    try {
      final res = await core!.invoke('app.set_proxy', {'mode': mode, 'url': url}) as Map<String, dynamic>;
      if (_disposed) return null;
      if (res['settings'] is Map) {
        settings = AppSettings.fromJson(Map<String, dynamic>.from(res['settings'] as Map));
      }
      if (res['status'] is Map) {
        final st = Map<String, dynamic>.from(res['status'] as Map);
        final sys = st['systemProxy']?.toString().trim();
        detectedSystemProxy = (sys != null && sys.isNotEmpty) ? sys : null;
      }
      IdjDesktopHttpOverrides.configure(
        mode: settings.proxyMode,
        manualUrl: settings.proxyUrl,
        detectedSystemUrl: detectedSystemProxy,
      );
      lastProxyTestOk = null;
      lastProxyTestMessage = null;
      notifyListeners();
      final label = switch (settings.proxyMode) {
        'manual' => '已启用手动代理：${settings.proxyUrl}',
        'direct' => '已切换为强制直连（禁用代理）',
        _ => detectedSystemProxy != null ? '已跟随系统代理（$detectedSystemProxy）' : '已切换为跟随系统代理',
      };
      showToast(label);
      return null;
    } catch (e) {
      return e.toString().replaceFirst(RegExp(r'^\[[^\]]+\]\s*'), '');
    }
  }

  Future<void> testNetworkProxy({required String mode, required String url}) async {
    if (core == null || testingProxy) return;
    testingProxy = true;
    lastProxyTestOk = null;
    lastProxyTestMessage = null;
    notifyListeners();
    try {
      final res = await core!.invoke('app.test_proxy', {'mode': mode, 'url': url}) as Map<String, dynamic>;
      if (_disposed) return;
      final ms = (res['elapsedMs'] as num?)?.toInt() ?? 0;
      final status = (res['status'] as num?)?.toInt() ?? 200;
      final sys = res['systemProxy']?.toString().trim();
      if (sys != null && sys.isNotEmpty) {
        detectedSystemProxy = sys;
      }
      lastProxyTestOk = true;
      lastProxyTestMessage = '代理连通正常 · ${ms}ms（HTTP $status）';
      showToast(lastProxyTestMessage!);
    } catch (e) {
      if (_disposed) return;
      final clean = e.toString().replaceFirst(RegExp(r'^\[[^\]]+\]\s*'), '');
      lastProxyTestOk = false;
      lastProxyTestMessage = clean;
      showToast(clean);
    } finally {
      if (!_disposed) {
        testingProxy = false;
        notifyListeners();
      }
    }
  }

  Future<void> openExternalUrl(String rawUrl) async {
    final uri = Uri.tryParse(rawUrl.trim());
    if (uri == null || (uri.scheme != 'https' && uri.scheme != 'http')) {
      showToast('无效的外部链接');
      return;
    }
    try {
      if (Platform.isMacOS) {
        await Process.run('open', [uri.toString()]);
      } else if (Platform.isWindows) {
        await Process.run('rundll32', ['url.dll,FileProtocolHandler', uri.toString()]);
      } else {
        await Process.run('xdg-open', [uri.toString()]);
      }
    } catch (e) {
      showToast('打开浏览器失败：$e');
    }
  }
}
