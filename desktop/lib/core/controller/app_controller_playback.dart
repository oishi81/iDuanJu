part of '../app_controller.dart';

extension AppControllerPlaybackExt on AppController {
  // ==================== 42:58 Detail & Actor Profile ====================

  Future<void> openDetail(MediaItem item) async {
    if (core == null) return;
    final isComic = item.kind == 'comic' || plugins.any((p) => p.id == item.pluginId && p.type == 'comic');
    if (isComic) {
      await openComic(item);
      return;
    }
    final livePlugin = plugins.where((p) => p.id == item.pluginId && p.type == 'live').firstOrNull;
    if (livePlugin != null && !livePlugin.hasCap('detail')) {
      await openMedia(item);
      return;
    }
    inspectingActor = null;
    loadingDetail = true;
    detailError = null;
    loadingDetailMore = false;
    detailMoreError = null;
    inspectingDetail = MediaDetail(
      id: item.id,
      pluginId: item.pluginId,
      title: item.title,
      cover: item.cover,
      desc: '',
      tags: item.tags,
      actors: item.actors,
      lines: const [],
      chapters: const [],
    );
    notifyListeners();
    try {
      var detailJson =
          await core!.invoke('plugin.detail', {
                'pluginId': item.pluginId,
                'id': item.id,
                'title': item.title,
                'cover': item.cover,
              })
              as Map<String, dynamic>;
      final unauthMedia =
          (detailJson['unauthorizedMediaDomains'] as List?)
              ?.map((e) => e.toString().trim())
              .where((s) => s.isNotEmpty)
              .toList() ??
          const <String>[];
      if (unauthMedia.isNotEmpty) {
        var anyGranted = false;
        for (final host in unauthMedia.take(3)) {
          if (await requestPluginDomainAuth(item.pluginId, host)) {
            anyGranted = true;
          }
        }
        if (anyGranted) {
          detailJson =
              await core!.invoke('plugin.detail', {
                    'pluginId': item.pluginId,
                    'id': item.id,
                    'title': item.title,
                    'cover': item.cover,
                  })
                  as Map<String, dynamic>;
        }
      }
      final detail = MediaDetail.fromJson(detailJson);
      inspectingDetail = detail;
      _backfillCoverBySid(item.pluginId, item.id, detail.cover);
    } catch (e) {
      detailError = e.toString();
    } finally {
      loadingDetail = false;
      notifyListeners();
    }
  }

  Future<void> loadMoreDetailNested() async {
    if (core == null || loadingDetailMore) return;
    final cur = inspectingDetail;
    if (cur == null || !cur.nestedHasMore) return;
    final targetSid = cur.sid;
    loadingDetailMore = true;
    detailMoreError = null;
    notifyListeners();
    try {
      final params = <String, dynamic>{
        'pluginId': cur.pluginId,
        'id': cur.id,
        'page': cur.nestedNextPage,
      };
      if (cur.nestedNextCursor != null && cur.nestedNextCursor!.isNotEmpty) {
        params['cursor'] = cur.nestedNextCursor;
      }
      final nextJson = await core!.invoke('plugin.detail', params) as Map<String, dynamic>;
      final incoming = MediaDetail.fromJson(nextJson);
      final latest = inspectingDetail;
      if (latest == null || latest.sid != targetSid) return;
      final seen = latest.nestedItems.map((e) => e.id).toSet();
      final merged = List<MediaItem>.from(latest.nestedItems);
      var added = 0;
      for (final item in incoming.nestedItems) {
        if (seen.add(item.id)) {
          merged.add(item);
          added++;
        }
      }
      final mergedTotal = [latest.nestedTotal, incoming.nestedTotal, merged.length].reduce((a, b) => a > b ? a : b);
      final nextHasMore = added > 0 && incoming.nestedHasMore;
      final nextPage = incoming.nestedNextPage > latest.nestedNextPage
          ? incoming.nestedNextPage
          : (latest.nestedNextPage + 1);
      final nextCursor = (incoming.nestedNextCursor != null && incoming.nestedNextCursor!.isNotEmpty)
          ? incoming.nestedNextCursor
          : null;
      final nextLabel = (latest.episodeLabel.isEmpty || latest.episodeLabel.startsWith('共 '))
          ? (incoming.episodeLabel.isNotEmpty ? incoming.episodeLabel : '共 $mergedTotal 部作品')
          : latest.episodeLabel;
      inspectingDetail = latest.copyWith(
        episodeLabel: nextLabel,
        nestedItems: merged,
        nestedHasMore: nextHasMore,
        nestedTotal: mergedTotal,
        nestedNextPage: nextPage,
        nestedNextCursor: nextCursor,
        clearNestedNextCursor: nextCursor == null,
      );
    } catch (e) {
      if (inspectingDetail?.sid == targetSid) {
        detailMoreError = e.toString();
      }
    } finally {
      loadingDetailMore = false;
      notifyListeners();
    }
  }

  List<(String, String, String)> switchableSourcesFor(String currentPluginId) {
    return AppController.filterSwitchableSources(allVideoSources, currentPluginId);
  }

  String sourceDisplayNameFor(String pluginId) {
    final hit = allVideoSources.where((s) => s.$1 == pluginId).firstOrNull;
    if (hit != null) return displaySourceName(hit.$1, hit.$2);
    final p = plugins.where((x) => x.id == pluginId).firstOrNull;
    if (p != null) return displaySourceName(p.id, p.name);
    final m = maccmsSites.where((x) => x.key == pluginId).firstOrNull;
    if (m != null) return displaySourceName(m.key, m.name);
    return pluginId;
  }

  Future<void> switchDetailSource(MediaDetail from, MediaItem to) async {
    if (core != null) {
      final prevProg = history.where((h) => h.sid == from.sid).firstOrNull;
      final existingTarget = history.where((h) => h.sid == to.sid).firstOrNull;
      if (prevProg != null && existingTarget == null) {
        final aligned = WatchProgress(
          sid: to.sid,
          pluginId: to.pluginId,
          title: to.title,
          cover: to.cover,
          epIndex: math.max(0, prevProg.ep - 1),
          ep: math.max(1, prevProg.ep),
          sec: prevProg.sec,
          dur: prevProg.dur,
          updatedAtMs: DateTime.now().millisecondsSinceEpoch,
          epTitle: prevProg.epTitle,
        );
        try {
          await core!.invoke('history.upsert', aligned.toJson());
          await refreshSnapshot();
        } catch (_) {}
      }
    }
    await openDetail(to);
  }

  bool pluginSupportsPerson(String pluginId) =>
      visiblePlugins.any((p) => p.enabled && p.id == pluginId && p.hasCap('person'));

  Future<void> openActorProfile(String pluginId, String actorId, {String fallbackName = ''}) async {
    if (core == null) return;
    // Validate target plugin supports `person`; fallback to another person-capable plugin or global search!
    String resolvedPid = pluginId;
    if (actorId.isEmpty || !pluginSupportsPerson(resolvedPid)) {
      if (actorId.isNotEmpty) {
        final alt = visiblePlugins.where((p) => p.enabled && p.hasCap('person')).firstOrNull;
        if (alt != null && resolvedPid.isEmpty) {
          resolvedPid = alt.id;
        }
      }
    }
    if (actorId.isEmpty || !pluginSupportsPerson(resolvedPid)) {
      if (fallbackName.trim().isNotEmpty) {
        openSearch(fallbackName, pluginId: pluginId);
      }
      return;
    }
    loadingActor = true;
    actorError = null;
    inspectingActor = ActorProfileResult(
      actor: CelebrityItem(id: actorId, name: fallbackName, pluginId: resolvedPid),
    );
    notifyListeners();
    try {
      final res = await core!.invoke('plugin.person', {'pluginId': resolvedPid, 'id': actorId}) as Map<String, dynamic>;
      inspectingActor = ActorProfileResult.fromJson(res);
    } catch (e) {
      actorError = e.toString();
    } finally {
      loadingActor = false;
      notifyListeners();
    }
  }

  /// Saved user preference wins over the source's default layout so choosing 16:9 影院
  /// is remembered across opens instead of snapping back to 9:16 for shortdramas.
  bool _preferredVerticalDrama(bool contentDefault) => switch (settings.dramaAspectMode) {
    'vertical' => true,
    'landscape' => false,
    _ => contentDefault,
  };

  Future<void> playFromDetail(MediaDetail detail, {int lineIndex = 0, int? episodeIndex}) async {
    if (floatingVideoActive) {
      await closeFloatingVideo();
    }
    if (activeTab != NavTab.player) _returnTab = activeTab;
    musicNowPlayingOpen = false;
    final isNewDrama = activeDetail?.sid != detail.sid;
    await _resetVideoStageForNewPlayback(clearPlayCache: isNewDrama);
    _backfillCoverBySid(detail.pluginId, detail.id, detail.cover);
    final isShort = plugins.any((p) => p.id == detail.pluginId && p.type == 'shortdrama');
    verticalDramaMode = _preferredVerticalDrama(isShort);
    activeLiveChannelTitle = null;
    activeDetail = detail;
    inspectingDetail = null;
    inspectingActor = null;
    activeTab = NavTab.player;
    final prev = history.where((h) => h.sid == detail.sid).firstOrNull;
    final targetEp = episodeIndex ?? prev?.epIndex ?? 0;
    final eps = detail.lines.elementAtOrNull(lineIndex)?.episodes ?? const [];
    final safeEp = (targetEp >= 0 && targetEp < eps.length) ? targetEp : 0;
    notifyListeners();
    if (eps.isNotEmpty) {
      await playEpisode(lineIndex, safeEp);
    } else {
      _openingVideo = false;
      playerBuffering = false;
      playerError = '未找到可播放分集';
      notifyListeners();
    }
  }

  Future<void> openMedia(MediaItem item) async {
    if (core == null) return;
    final isComic = item.kind == 'comic' || plugins.any((p) => p.id == item.pluginId && p.type == 'comic');
    if (isComic) {
      await openComic(item);
      return;
    }
    if (floatingVideoActive) {
      await closeFloatingVideo();
    }
    if (activeTab != NavTab.player) _returnTab = activeTab;
    musicNowPlayingOpen = false;
    final incomingSid = '${item.pluginId}:${item.id}';
    final isNewDrama = activeDetail?.sid != incomingSid;
    await _resetVideoStageForNewPlayback(clearPlayCache: isNewDrama);
    final gen = _playGen;
    final isShort = item.kind == 'shortdrama' || plugins.any((p) => p.id == item.pluginId && p.type == 'shortdrama');
    verticalDramaMode = _preferredVerticalDrama(isShort);
    activeLiveChannelTitle = null;
    inspectingDetail = null;
    inspectingActor = null;
    // Immediately replace activeDetail with a lightweight shell for the new item so the stage
    // shows Drama B's title & cover curtain instead of Drama A's title/frame while fetching detail!
    activeDetail = MediaDetail(
      id: item.id,
      pluginId: item.pluginId,
      title: item.title,
      cover: item.cover,
      desc: '',
      tags: item.tags,
      actors: item.actors,
      lines: const [],
      chapters: const [],
    );
    activeTab = NavTab.player;
    loadingPlayer = true;
    playerError = null;
    notifyListeners();
    try {
      final detailJson =
          await core!.invoke('plugin.detail', {
                'pluginId': item.pluginId,
                'id': item.id,
                'title': item.title,
                'cover': item.cover,
              })
              as Map<String, dynamic>;
      if (_disposed || gen != _playGen) return;
      activeDetail = MediaDetail.fromJson(detailJson);
      _backfillCoverBySid(item.pluginId, item.id, activeDetail!.cover);
      activeLineIndex = 0;
      final prev = isPlayingLive ? null : history.where((h) => h.sid == activeDetail!.sid).firstOrNull;
      activeEpisodeIndex = prev?.epIndex ?? 0;
      if (activeDetail!.lines.isNotEmpty && activeDetail!.lines.first.episodes.isNotEmpty) {
        final eps = activeDetail!.lines.first.episodes;
        if (activeEpisodeIndex >= eps.length) activeEpisodeIndex = 0;
        await playEpisode(0, activeEpisodeIndex);
      } else {
        _openingVideo = false;
        playerBuffering = false;
        playerError = '未找到可播放分集';
      }
    } catch (e) {
      if (_disposed || gen != _playGen) return;
      _openingVideo = false;
      playerBuffering = false;
      playerError = e.toString();
    } finally {
      if (!_disposed && gen == _playGen) {
        loadingPlayer = false;
        notifyListeners();
      }
    }
  }

  Future<void> seekVideo(Duration target) async {
    await videoPlayer.seek(target);
  }

  void _fetchDanmakuAsyncIfNeeded(int gen, MediaDetail detail, int lineIdx, int epIdx) {
    if (core == null || AppController.isDirectPluginId(detail.pluginId)) return;
    final hasDanmakuCap = plugins.any((p) => p.id == detail.pluginId && p.hasCap('danmaku'));
    if (!hasDanmakuCap) return;
    final line = detail.lines.elementAtOrNull(lineIdx);
    final ep = line?.episodes.elementAtOrNull(epIdx);
    if (line == null || ep == null) return;
    final cacheKey = '${detail.sid}:$lineIdx:$epIdx';

    unawaited(() async {
      try {
        final dmRes = await core!.invoke('plugin.danmaku', {
          'pluginId': detail.pluginId,
          'id': detail.id,
          'seriesId': detail.id,
          'episodeId': ep.id,
          'episodeKey': ep.id,
          'line': line.name,
        });
        if (_disposed || dmRes is! Map) return;
        final rawItems = (dmRes['items'] as List?) ?? const [];
        final parsed = rawItems
            .whereType<Map>()
            .map((e) => DanmakuItem.fromJson(Map<String, dynamic>.from(e)))
            .where((d) => d.text.trim().isNotEmpty)
            .toList();
        if (parsed.isEmpty) return;

        final cached = _episodePlayCache[cacheKey];
        if (cached != null) {
          _episodePlayCache[cacheKey] = _CachedEpisodePlay(
            cached.result.copyWith(danmaku: parsed),
            cached.fetchedAt,
          );
        }
        if (gen == _playGen &&
            activeDetail?.sid == detail.sid &&
            activeLineIndex == lineIdx &&
            activeEpisodeIndex == epIdx &&
            activePlayResult != null &&
            activePlayResult!.danmaku.isEmpty) {
          activePlayResult = activePlayResult!.copyWith(danmaku: parsed);
          notifyListeners();
        }
      } catch (_) {}
    }());
  }

  Future<void> playEpisode(
    int lineIdx,
    int epIdx, {
    bool bypassCache = false,
    bool forceSoftware = false,
    bool isAutoRefresh = false,
    bool seamlessAuto = false,
    double previousEpisodeDurationSec = 0.0,
  }) async {
    if (core == null || activeDetail == null) return;
    if (lineIdx >= activeDetail!.lines.length) return;
    final detail = activeDetail!;
    final line = detail.lines[lineIdx];
    if (epIdx < 0 || epIdx >= line.episodes.length) return;

    if (!seamlessAuto &&
        !_openingVideo &&
        !AppController.isDirectPluginId(detail.pluginId) &&
        !isPlayingLive &&
        (activeLineIndex != lineIdx || activeEpisodeIndex != epIdx)) {
      await _saveCurrentProgress(videoPlayer.state.position, forceCloudReport: true);
    }

    _playGen++;
    final gen = _playGen;
    _prebufferScheduledGen = -1;
    _advancingFromCompletion = false;
    _blackScreenWatchdog?.cancel();
    _lastKnownVideoDurationSec = 0.0;
    _lastMidPlaybackErrorAt = null;
    _lastMidPlaybackError = null;
    selectedExternalSubtitleUrl = null;
    subtitlesDisabled = false;
    pendingNextDrama = null;
    danmakuTransitionSeq++;
    danmakuLastTransitionSeamless = seamlessAuto;
    danmakuPreviousEpisodeDurationSec = seamlessAuto ? previousEpisodeDurationSec : 0.0;
    _openingVideo = true;
    _awaitingOpenResult = false;
    _pendingOpenError = null;
    _retriedFreshPlay = isAutoRefresh;
    _recoveryAnchor = null;
    if (!isAutoRefresh) _recoveryAttempts = 0;
    _episodeWatchedMs = 0;
    _episodeWatchTickAt = null;
    _lastProgressSaveAt = null;
    _wasVideoPlaying = false;
    activeLineIndex = lineIdx;
    activeEpisodeIndex = epIdx;

    final cacheKey = '${detail.sid}:$lineIdx:$epIdx';
    final cached = bypassCache ? null : _episodePlayCache[cacheKey];
    final cacheValid =
        cached != null && AppController.isEpisodeCacheEntryValid(cached.result, cached.fetchedAt, DateTime.now());
    final smoothAutoHandoff = seamlessAuto && cacheValid && !forceSoftware && !floatingVideoActive;

    videoFirstFrameReady = smoothAutoHandoff;
    playerBuffering = !smoothAutoHandoff;
    usingSoftwareFallback = forceSoftware;
    playerError = null;
    loadingPlayer = !cacheValid;
    notifyListeners();

    if (!floatingVideoActive && !smoothAutoHandoff) {
      try {
        await videoPlayer.stop();
      } catch (_) {}
      await _configureMpvProperties(useHardware: forceSoftware ? false : settings.hardwareDecode);
      if (_disposed || gen != _playGen) return;
    }

    final ep = line.episodes[epIdx];
    final resumeMs = (isPlayingLive || seamlessAuto) ? 0 : _resumePositionMs(detail.sid, epIdx);
    try {
      final PlayResult playRes;
      var skippedDanmaku = false;
      if (detail.pluginId == 'telegram') {
        playRes = PlayResult(
          streams: [StreamItem(name: ep.name, url: ep.id, proxiedUrl: ep.id, format: 'mp4', headers: const {})],
          danmaku: const [],
        );
      } else if (cacheValid) {
        playRes = cached.result;
      } else {
        skippedDanmaku = true;
        final resJson = await core!.invoke('plugin.play', {
          'pluginId': detail.pluginId,
          'id': detail.id,
          'episodeId': ep.id,
          'line': line.name,
          'skipDanmaku': true,
        }) as Map<String, dynamic>;
        if (_disposed || gen != _playGen) return;
        playRes = PlayResult.fromJson(resJson);
        if (playRes.streams.isNotEmpty) {
          _episodePlayCache[cacheKey] = _CachedEpisodePlay(playRes, DateTime.now());
          prebufferedEpisodeKeys.add(cacheKey);
        }
      }

      activePlayResult = playRes;
      activeStreamIndex = 0;
      loadingPlayer = false;
      if (activePlayResult!.streams.isEmpty) {
        _openingVideo = false;
        playerBuffering = false;
        playerError = '插件未返回有效播放流';
      } else {
        final stream = activePlayResult!.streams.first;
        _activeStreamUrl = stream.playableUrl;
        _activeStreamHeaders = stream.headers;
        _interruptMusicForVideo();
        if (floatingVideoActive && Platform.isMacOS) {
          _openingVideo = false;
          videoFirstFrameReady = true;
          playerBuffering = false;
          await AppController._floatingChannel.invokeMethod('loadEpisode', {
            'url': stream.playableUrl,
            'headers': stream.headers,
            'title': detail.title,
            'episodeTitle': ep.name,
            'episodeIndex': epIdx,
            'episodeCount': line.episodes.length,
            'episodeNames': line.episodes.map((e) => e.name).toList(),
            'isFavorited': isFavorited(detail.sid),
            'positionMs': isPlayingLive ? 0 : resumeMs,
            'rate': effectiveVideoRate,
            'isVertical': verticalDramaMode,
            'isLive': isPlayingLive,
          });
          _schedulePrebufferNextEpisodes(gen);
        } else {
          _awaitingOpenResult = true;
          _pendingOpenError = null;
          await videoPlayer.open(_buildVideoMedia(stream.playableUrl, stream.headers));
          if (_disposed || gen != _playGen) return;
          await videoPlayer.setRate(effectiveVideoRate);
          if (!isPlayingLive && resumeMs > 0) {
            await Future<void>.delayed(const Duration(milliseconds: 220));
            if (_disposed || gen != _playGen) return;
            try {
              await videoPlayer.seek(Duration(milliseconds: resumeMs));
            } catch (_) {}
          }
          _openingVideo = false;
          _flushPendingOpenError(gen);
          _checkMarkFirstFrameReady();
          _armBlackScreenWatchdog(gen);
          if (playRes.subtitles.isNotEmpty && !subtitlesDisabled) {
            final preferredSub = playRes.subtitles.where((s) => s.lang.toLowerCase().startsWith('zh')).firstOrNull ??
                playRes.subtitles.first;
            selectedExternalSubtitleUrl = preferredSub.url;
            unawaited(
              videoPlayer
                  .setSubtitleTrack(
                    SubtitleTrack.uri(
                      preferredSub.url,
                      title: preferredSub.displayLabel,
                      language: preferredSub.lang,
                    ),
                  )
                  .catchError((_) {}),
            );
          }
          if ((skippedDanmaku || playRes.danmaku.isEmpty) && detail.pluginId != 'telegram') {
            _fetchDanmakuAsyncIfNeeded(gen, detail, lineIdx, epIdx);
          }
          // Start warming upcoming episodes in parallel once current stream is opened
          _schedulePrebufferNextEpisodes(gen);
        }
        if (!isPlayingLive) {
          await _saveCurrentProgress(Duration(milliseconds: resumeMs));
        }
      }
    } catch (e) {
      if (_disposed || gen != _playGen) return;
      _openingVideo = false;
      playerBuffering = false;
      playerError = e.toString();
    } finally {
      if (!_disposed && gen == _playGen) {
        loadingPlayer = false;
        notifyListeners();
      }
    }
  }

  /// 关闭「播放失败」浮层（不改变当前播放进度/线路选择）。
  /// 同时把本次播放的后续 watchdog / mpv 错误静音，避免弹窗关掉后马上又弹回来。
  void dismissPlayerError() {
    if (playerError == null) return;
    playerError = null;
    videoErrorDismissed = true;
    playerBuffering = false;
    loadingPlayer = false;
    _openingVideo = false;
    _awaitingOpenResult = false;
    _pendingOpenError = null;
    _blackScreenWatchdog?.cancel();
    notifyListeners();
  }

  Future<void> retryPlayback({bool forceSoftware = false}) async {
    if (activeDetail != null && !AppController.isDirectPluginId(activeDetail!.pluginId)) {
      await playEpisode(activeLineIndex, activeEpisodeIndex, bypassCache: true, forceSoftware: forceSoftware);
    } else if (_activeStreamUrl != null && _activeStreamUrl!.isNotEmpty) {
      final gen = ++_playGen;
      _openingVideo = true;
      _awaitingOpenResult = false;
      _pendingOpenError = null;
      _retriedFreshPlay = false;
      videoFirstFrameReady = false;
      playerBuffering = true;
      playerError = null;
      videoErrorDismissed = false;
      usingSoftwareFallback = forceSoftware;
      notifyListeners();
      await videoPlayer.stop();
      await _configureMpvProperties(useHardware: forceSoftware ? false : settings.hardwareDecode);
      _awaitingOpenResult = true;
      await videoPlayer.open(_buildVideoMedia(_activeStreamUrl!, _activeStreamHeaders));
      await videoPlayer.setRate(effectiveVideoRate);
      _openingVideo = false;
      _flushPendingOpenError(gen);
      _armBlackScreenWatchdog(gen);
    }
  }

  void _schedulePrebufferNextEpisodes(int gen) {
    if (_prebufferScheduledGen == gen) return;
    final count = settings.prebufferEpisodes.clamp(0, 3);
    if (isPlayingLive ||
        count <= 0 ||
        core == null ||
        activeDetail == null ||
        AppController.isDirectPluginId(activeDetail!.pluginId)) {
      return;
    }
    _prebufferScheduledGen = gen;
    final detail = activeDetail!;
    final lineIdx = activeLineIndex;
    final curEp = activeEpisodeIndex;
    final line = detail.lines.elementAtOrNull(lineIdx);
    if (line == null || line.episodes.length <= 1) return;

    unawaited(() async {
      // Short grace delay so current episode gets full bandwidth for its first second
      await Future<void>.delayed(const Duration(milliseconds: 900));
      for (int delta = 1; delta <= count; delta++) {
        if (_disposed || gen != _playGen || activeDetail?.sid != detail.sid) {
          return;
        }
        final nextIdx = curEp + delta;
        if (nextIdx >= line.episodes.length) break;
        final key = '${detail.sid}:$lineIdx:$nextIdx';
        PlayResult? playRes;
        final existing = _episodePlayCache[key];
        if (existing != null &&
            AppController.isEpisodeCacheEntryValid(existing.result, existing.fetchedAt, DateTime.now())) {
          playRes = existing.result;
        } else {
          try {
            final ep = line.episodes[nextIdx];
            final resJson = await core!.invoke('plugin.play', {
              'pluginId': detail.pluginId,
              'id': detail.id,
              'episodeId': ep.id,
              'line': line.name,
            }) as Map<String, dynamic>;
            if (_disposed || gen != _playGen || activeDetail?.sid != detail.sid) {
              return;
            }
            final parsed = PlayResult.fromJson(resJson);
            if (parsed.streams.isNotEmpty) {
              _episodePlayCache[key] = _CachedEpisodePlay(parsed, DateTime.now());
              prebufferedEpisodeKeys.add(key);
              playRes = parsed;
              notifyListeners();
            }
          } catch (_) {
            continue;
          }
        }
        final firstUrl = playRes?.streams.firstOrNull?.playableUrl;
        if (firstUrl != null && firstUrl.isNotEmpty) {
          try {
            await core!.invoke('proxy.prefetch', {'url': firstUrl});
          } catch (_) {}
        }
      }
    }());
  }

  Future<void> selectStream(int index) async {
    final streams = activePlayResult?.streams ?? const [];
    if (index < 0 || index >= streams.length) return;
    // 手动切清晰度 / 断流换流都要接着原来的播放点（必须在 stop() 之前取：stop 会把 position 清零）
    final anchor = _recoveryAnchor ?? _capturePlaybackAnchor();
    final gen = ++_playGen;
    _prebufferScheduledGen = -1;
    _advancingFromCompletion = false;
    _blackScreenWatchdog?.cancel();
    _openingVideo = true;
    _awaitingOpenResult = false;
    _pendingOpenError = null;
    videoFirstFrameReady = false;
    playerBuffering = true;
    playerError = null;
    activeStreamIndex = index;
    final s = streams[index];
    _activeStreamUrl = s.playableUrl;
    _activeStreamHeaders = s.headers;
    notifyListeners();
    try {
      await videoPlayer.stop();
      _awaitingOpenResult = true;
      await videoPlayer.open(_buildVideoMedia(s.playableUrl, s.headers));
      if (_disposed || gen != _playGen) return;
      await videoPlayer.setRate(effectiveVideoRate);
      _recoveryAnchor = anchor;
      await _seekToRecoveryAnchor(gen, anchor);
      if (_disposed || gen != _playGen) return;
      _openingVideo = false;
      _flushPendingOpenError(gen);
      _checkMarkFirstFrameReady();
      _armBlackScreenWatchdog(gen);
      _schedulePrebufferNextEpisodes(gen);
    } catch (e) {
      _openingVideo = false;
      playerBuffering = false;
      playerError = '切换清晰度失败：$e';
    }
    notifyListeners();
  }

  Future<void> playLocalFile(String path) async {
    if (floatingVideoActive) {
      await closeFloatingVideo();
    }
    if (activeTab != NavTab.player) _returnTab = activeTab;
    musicNowPlayingOpen = false;
    await _resetVideoStageForNewPlayback(clearPlayCache: true);
    final gen = _playGen;
    activeDetail = MediaDetail(
      id: path,
      pluginId: 'local',
      title: path.split(Platform.pathSeparator).last,
      cover: '',
      desc: path,
      tags: const ['本地文件'],
      actors: const [],
      lines: [
        PlayLine(
          name: '本地播放',
          episodes: [EpisodeItem(id: path, name: '本地媒体')],
        ),
      ],
      chapters: const [],
    );
    activeLiveChannelTitle = null;
    inspectingDetail = null;
    activeTab = NavTab.player;
    _activeStreamUrl = Uri.file(path).toString();
    _activeStreamHeaders = const {};
    _interruptMusicForVideo();
    await videoPlayer.open(Media(path));
    await videoPlayer.setRate(playbackSpeed);
    _openingVideo = false;
    _checkMarkFirstFrameReady();
    _armBlackScreenWatchdog(gen);
    showToast('正在播放本地文件');
    notifyListeners();
  }

  Future<void> playDirectBlockVideo(MediaDetail detail, DetailBlock block) async {
    final playUrl = block.playableUrl;
    if (playUrl.isEmpty) {
      showToast('视频地址无效');
      return;
    }
    if (floatingVideoActive) {
      await closeFloatingVideo();
    }
    if (activeTab != NavTab.player) _returnTab = activeTab;
    musicNowPlayingOpen = false;
    await _resetVideoStageForNewPlayback(clearPlayCache: true);
    final gen = _playGen;
    final clipTitle = (block.caption != null && block.caption!.isNotEmpty) ? block.caption! : detail.title;
    verticalDramaMode = false;
    activeLiveChannelTitle = null;
    activeDetail = MediaDetail(
      id: '${detail.id}#block',
      pluginId: detail.pluginId,
      title: clipTitle,
      cover: (block.poster != null && block.poster!.isNotEmpty) ? block.poster! : detail.cover,
      desc: detail.desc,
      tags: detail.tags,
      actors: const [],
      lines: [
        PlayLine(
          name: '正文视频',
          episodes: [EpisodeItem(id: playUrl, name: clipTitle)],
        ),
      ],
      chapters: const [],
    );
    activeLineIndex = 0;
    activeEpisodeIndex = 0;
    activePlayResult = PlayResult(
      streams: [
        StreamItem(
          name: (block.format ?? 'mp4').toUpperCase(),
          url: block.url ?? playUrl,
          proxiedUrl: block.proxiedUrl,
          format: block.format ?? 'mp4',
          headers: block.headers,
        ),
      ],
      danmaku: const [],
    );
    activeStreamIndex = 0;
    inspectingDetail = null;
    inspectingActor = null;
    activeTab = NavTab.player;
    _activeStreamUrl = playUrl;
    _activeStreamHeaders = block.headers;
    _interruptMusicForVideo();
    notifyListeners();
    try {
      await _configureMpvProperties(useHardware: settings.hardwareDecode);
      _awaitingOpenResult = true;
      _pendingOpenError = null;
      await videoPlayer.open(_buildVideoMedia(playUrl, block.headers));
      if (_disposed || gen != _playGen) return;
      await videoPlayer.setRate(playbackSpeed);
      _openingVideo = false;
      _flushPendingOpenError(gen);
      _checkMarkFirstFrameReady();
      _armBlackScreenWatchdog(gen);
    } catch (e) {
      if (gen == _playGen) {
        playerError = e.toString();
        _openingVideo = false;
      }
    }
    notifyListeners();
  }

  Future<void> playLiveChannel(TvChannel ch) async {
    if (floatingVideoActive) {
      await closeFloatingVideo();
    }
    musicNowPlayingOpen = false;
    await _resetVideoStageForNewPlayback(clearPlayCache: true);
    final gen = _playGen;
    activeDetail = null;
    activePlayResult = null;
    activeLiveChannelTitle = ch.name;
    var playUrl = ch.url;
    final needsLocalProxy =
        (settings.proxyMode == 'manual' && settings.proxyUrl.isNotEmpty) ||
        (settings.proxyMode == 'system' && detectedSystemProxy != null);
    if (needsLocalProxy &&
        core != null &&
        (playUrl.startsWith('http://') || playUrl.startsWith('https://')) &&
        !playUrl.startsWith('http://127.0.0.1:') &&
        !playUrl.startsWith('http://localhost:')) {
      try {
        final wrapped = await core!.invoke('proxy.wrap_stream', {'url': playUrl});
        if (_disposed || gen != _playGen) return;
        if (wrapped is Map) {
          final u = (wrapped['url'] ?? '').toString().trim();
          if (u.isNotEmpty) playUrl = u;
        }
      } catch (_) {}
    }
    _activeStreamUrl = playUrl;
    _activeStreamHeaders = const {};
    _interruptMusicForVideo();
    _awaitingOpenResult = true;
    _pendingOpenError = null;
    await videoPlayer.open(Media(playUrl));
    if (_disposed || gen != _playGen) return;
    await videoPlayer.setRate(1.0);
    _openingVideo = false;
    _flushPendingOpenError(gen);
    _checkMarkFirstFrameReady();
    _armBlackScreenWatchdog(gen);
    notifyListeners();
  }

  Future<void> setPlaybackSpeed(double speed, {bool persistDefault = true}) async {
    playbackSpeed = speed;
    if (!isPlayingLive) {
      await videoPlayer.setRate(speed);
    }
    if (persistDefault && (settings.defaultPlaybackSpeed - speed).abs() > 0.01) {
      await updateSettings(settings.copyWith(defaultPlaybackSpeed: speed));
    } else {
      notifyListeners();
    }
  }

  Future<void> setVideoVolume(double v, {bool persist = false}) async {
    final clamped = v.clamp(0.0, 1.0).toDouble();
    videoVolume = clamped;
    videoMuted = clamped <= 0.001;
    unawaited(videoPlayer.setVolume(effectiveVideoVolume * 100.0).catchError((_) {}));
    if (persist && (settings.videoVolume - clamped).abs() > 0.005) {
      await updateSettings(settings.copyWith(videoVolume: clamped));
    } else {
      notifyListeners();
    }
  }

  Future<void> stepVideoVolume(double delta) async {
    final base = videoMuted ? 0.0 : videoVolume;
    final snapped = ((base + delta) * 20).round() / 20.0;
    await setVideoVolume(snapped.clamp(0.0, 1.0).toDouble(), persist: true);
  }

  Future<void> toggleVideoMute() async {
    if (videoMuted || videoVolume <= 0.001) {
      videoMuted = false;
      if (videoVolume <= 0.01) {
        videoVolume = 0.5;
      }
    } else {
      videoMuted = true;
    }
    unawaited(videoPlayer.setVolume(effectiveVideoVolume * 100.0).catchError((_) {}));
    notifyListeners();
  }

  /// Some sources (e.g. 红果 `category/landpage`) return empty/broken covers in list APIs while the
  /// detail API has a usable one. Push the detail cover back so the filter/search grids stop showing
  /// blank posters after the user has opened the drama.
  void _backfillCoverBySid(String pluginId, String id, String cover) {
    if (cover.isEmpty) return;
    final idx = filterItems.indexWhere((e) => e.pluginId == pluginId && e.id == id);
    if (idx < 0 || filterItems[idx].cover == cover) return;
    final next = List<MediaItem>.from(filterItems);
    next[idx] = next[idx].withCover(cover);
    filterItems = next;
  }

  void toggleVerticalDramaMode(bool vertical) {
    verticalDramaMode = vertical;
    unawaited(updateSettings(settings.copyWith(dramaAspectMode: vertical ? 'vertical' : 'landscape')));
    notifyListeners();
  }

  void togglePlayerDrawer() {
    playerDrawerOpen = !playerDrawerOpen;
    notifyListeners();
  }

  // ==================== Player P0 Controls: Seasons, Sleep Timer, Aspect, Tracks, HUD & Auto-Continue ====================

  BoxFit get videoBoxFit => videoFillMode ? BoxFit.cover : BoxFit.contain;

  void toggleVideoFillMode([bool? fill]) {
    final next = fill ?? !videoFillMode;
    if (videoFillMode == next) return;
    videoFillMode = next;
    notifyListeners();
  }

  void toggleTechHud([bool? show]) {
    final next = show ?? !showTechHud;
    if (showTechHud == next) return;
    showTechHud = next;
    notifyListeners();
  }

  Future<Map<String, String>> readMpvTechInfo() async {
    final out = <String, String>{};
    final platform = videoPlayer.platform;
    if (platform is! NativePlayer) return out;
    const keys = [
      'video-codec',
      'width',
      'height',
      'estimated-vf-fps',
      'hwdec-current',
      'video-bitrate',
      'demuxer-cache-duration',
      'audio-codec-name',
    ];
    for (final k in keys) {
      try {
        final v = await platform.getProperty(k);
        if (v.trim().isNotEmpty) {
          out[k] = v.trim();
        }
      } catch (_) {}
    }
    return out;
  }

  Future<void> selectAudioTrack(AudioTrack track) async {
    try {
      await videoPlayer.setAudioTrack(track);
      notifyListeners();
      showToast('音轨已切换：${track.title ?? track.language ?? track.id}');
    } catch (e) {
      showToast('切换音轨失败：$e');
    }
  }

  Future<void> selectEmbeddedSubtitleTrack(SubtitleTrack track) async {
    try {
      selectedExternalSubtitleUrl = null;
      subtitlesDisabled = track == SubtitleTrack.no();
      await videoPlayer.setSubtitleTrack(track);
      notifyListeners();
      if (subtitlesDisabled) {
        showToast('字幕已关闭');
      } else {
        showToast('字幕已切换：${track.title ?? track.language ?? track.id}');
      }
    } catch (e) {
      showToast('切换字幕失败：$e');
    }
  }

  Future<void> selectExternalSubtitle(SubtitleItem item) async {
    try {
      selectedExternalSubtitleUrl = item.url;
      subtitlesDisabled = false;
      await videoPlayer.setSubtitleTrack(
        SubtitleTrack.uri(item.url, title: item.displayLabel, language: item.lang),
      );
      notifyListeners();
      showToast('已加载外挂字幕：${item.displayLabel}');
    } catch (e) {
      showToast('加载外挂字幕失败：$e');
    }
  }

  Future<void> disableSubtitles() async {
    await selectEmbeddedSubtitleTrack(SubtitleTrack.no());
  }

  String _formatSleepCountdown(Duration rem) {
    final totalSec = rem.inSeconds.clamp(0, 86400);
    final m = (totalSec ~/ 60).toString().padLeft(2, '0');
    final s = (totalSec % 60).toString().padLeft(2, '0');
    return '$m:$s';
  }

  void setSleepTimer(int minutes, {bool silent = false}) {
    _sleepTimerTick?.cancel();
    _sleepTimerTick = null;
    if (minutes == 0) {
      final wasEndOfEp = sleepTimerMode == -1;
      sleepTimerMode = 0;
      sleepTimerEndsAt = null;
      sleepTimerLabelNotifier.value = null;
      if (wasEndOfEp && settings.autoNextEpisode && hasActiveVideo && !floatingVideoActive && !isPlayingLive) {
        _schedulePrebufferNextEpisodes(_playGen);
      }
      notifyListeners();
      if (!silent) showToast('已关闭定时关闭');
      return;
    }
    if (minutes == -1) {
      sleepTimerMode = -1;
      sleepTimerEndsAt = null;
      sleepTimerLabelNotifier.value = '本集播完';
      notifyListeners();
      if (!silent) showToast('已设定时：本集播完自动暂停');
      return;
    }
    sleepTimerMode = minutes;
    sleepTimerEndsAt = DateTime.now().add(Duration(minutes: minutes));
    sleepTimerLabelNotifier.value = _formatSleepCountdown(Duration(minutes: minutes));
    _sleepTimerTick = Timer.periodic(const Duration(seconds: 1), (_) {
      if (_disposed || sleepTimerEndsAt == null) {
        _sleepTimerTick?.cancel();
        return;
      }
      final rem = sleepTimerEndsAt!.difference(DateTime.now());
      if (rem <= Duration.zero) {
        _sleepTimerTick?.cancel();
        _sleepTimerTick = null;
        sleepTimerMode = 0;
        sleepTimerEndsAt = null;
        sleepTimerLabelNotifier.value = null;
        unawaited(videoPlayer.pause().catchError((_) {}));
        unawaited(musicPlayer.pause().catchError((_) {}));
        showToast('定时关闭已触发，已暂停播放');
        notifyListeners();
      } else {
        sleepTimerLabelNotifier.value = _formatSleepCountdown(rem);
      }
    });
    notifyListeners();
    if (!silent) showToast('已设定时：$minutes 分钟后暂停播放');
  }

  Future<void> switchPlayerSeason(MediaItem season) async {
    if (activeDetail != null && activeDetail!.id == season.id && activeDetail!.pluginId == season.pluginId) {
      return;
    }
    dismissNextDramaOverlay(rememberSkipped: false);
    await openMedia(season);
  }

  void dismissNextDramaOverlay({bool rememberSkipped = true}) {
    final cur = pendingNextDrama;
    if (cur == null) return;
    if (rememberSkipped) {
      _skippedNextDramaSids.add(cur.item.sid);
    }
    pendingNextDrama = null;
    notifyListeners();
  }

  Future<void> playPendingNextDrama() async {
    final rec = pendingNextDrama;
    if (rec == null) return;
    pendingNextDrama = null;
    notifyListeners();
    await openMedia(rec.item);
  }

  Future<void> _triggerFinaleAutoContinue(MediaDetail finishedDetail) async {
    if (_disposed || _resolvingNextDrama || pendingNextDrama != null || isPlayingLive) return;
    if (!settings.autoContinueNextDrama || sleepTimerMode == -1) return;
    _resolvingNextDrama = true;
    try {
      final rec = await resolveNextDramaRecommendation(finishedDetail);
      if (_disposed || activeDetail?.sid != finishedDetail.sid || sleepTimerMode == -1) return;
      if (rec != null) {
        pendingNextDrama = rec;
        notifyListeners();
      }
    } finally {
      _resolvingNextDrama = false;
    }
  }

  /// 3-tier finale recommendation resolver:
  /// Tier 1: Next season in `detail.seasons` (or same-plugin search matching `baseTitle` + higher season number).
  /// Tier 2: `detail.recommendations` or same-plugin pool from home/discover/filter (excluding current id & watched).
  /// Tier 3: First unseen item from same-plugin hot/home feed.
  Future<NextDramaRecommendation?> resolveNextDramaRecommendation(MediaDetail current) async {
    final watchedSids = history
        .where((h) => h.dur > 0 && h.sec / h.dur >= 0.90)
        .map((h) => h.sid)
        .toSet();
    bool allowed(MediaItem m) =>
        m.id.isNotEmpty &&
        m.id != current.id &&
        !watchedSids.contains(m.sid) &&
        !_skippedNextDramaSids.contains(m.sid);

    // Tier 1a: Next season from `detail.seasons`
    final seasons = SeasonParser.sorted(current.seasons);
    if (seasons.length > 1) {
      final idx = seasons.indexWhere((s) => s.id == current.id);
      if (idx >= 0) {
        for (final s in seasons.skip(idx + 1)) {
          if (s.id != current.id && !_skippedNextDramaSids.contains(s.sid)) {
            return NextDramaRecommendation(item: s, tier: 1);
          }
        }
      } else {
        final curInfo = SeasonParser.parse(current.title);
        final nextSeason = seasons
            .where((s) => s.id != current.id && !_skippedNextDramaSids.contains(s.sid) && SeasonParser.parse(s.title).number > curInfo.number)
            .firstOrNull;
        if (nextSeason != null) {
          return NextDramaRecommendation(item: nextSeason, tier: 1);
        }
      }
    }

    // Tier 1b: Same-plugin search for `baseTitle` matching `currentSeason + 1` when plugin omitted `seasons`
    if (seasons.length <= 1 && core != null && !AppController.isDirectPluginId(current.pluginId)) {
      final hasSearch = plugins.any((p) => p.id == current.pluginId && p.hasCap('search'));
      final curInfo = SeasonParser.parse(current.title);
      final base = SeasonParser.baseTitle(current.title);
      final normBase = SeasonParser.normalizeBase(current.title);
      if (hasSearch && base.isNotEmpty) {
        try {
          final res = await core!.invoke('plugin.search', {
            'keyword': base,
            'pluginId': current.pluginId,
            'page': 1,
          }) as Map<String, dynamic>;
          final items = ((res['items'] as List?) ?? const [])
              .whereType<Map>()
              .map((e) => MediaItem.fromJson(Map<String, dynamic>.from(e)))
              .where((m) => m.id != current.id && !_skippedNextDramaSids.contains(m.sid))
              .toList();
          final nextCandidates = items.where((m) {
            final mi = SeasonParser.parse(m.title);
            return SeasonParser.normalizeBase(m.title) == normBase && mi.number > curInfo.number;
          }).toList()
            ..sort((a, b) => SeasonParser.parse(a.title).number.compareTo(SeasonParser.parse(b.title).number));
          if (nextCandidates.isNotEmpty) {
            return NextDramaRecommendation(item: nextCandidates.first, tier: 1);
          }
        } catch (_) {}
      }
    }

    // Tier 2a: `detail.recommendations`
    final detailRec = current.recommendations.where(allowed).firstOrNull;
    if (detailRec != null) {
      return NextDramaRecommendation(item: detailRec, tier: 2);
    }

    // Tier 2b: Same-plugin pool from current home/discover/filter items (prefer tag overlap)
    final seenIds = <String>{current.id};
    final samePluginPool = <MediaItem>[];
    for (final m in [...homeItems, ...discoverRankItems, ...filterItems]) {
      if (m.pluginId == current.pluginId && seenIds.add(m.id)) {
        samePluginPool.add(m);
      }
    }
    final allowedPool = samePluginPool.where(allowed).toList();
    if (allowedPool.isNotEmpty) {
      final curTags = current.tags.toSet();
      if (curTags.isNotEmpty) {
        final tagged = allowedPool.where((m) => m.tags.any(curTags.contains)).toList()
          ..sort(
            (a, b) => b.tags.where(curTags.contains).length.compareTo(a.tags.where(curTags.contains).length),
          );
        if (tagged.isNotEmpty) {
          return NextDramaRecommendation(item: tagged.first, tier: 2);
        }
      }
      return NextDramaRecommendation(item: allowedPool.first, tier: 2);
    }

    // Tier 3: First unseen item from same-plugin hot/home list (fetch home if local pool empty)
    if (samePluginPool.isNotEmpty) {
      final fallback = samePluginPool.where((m) => !_skippedNextDramaSids.contains(m.sid)).firstOrNull;
      if (fallback != null) {
        return NextDramaRecommendation(item: fallback, tier: 3);
      }
    }
    if (core != null && !AppController.isDirectPluginId(current.pluginId)) {
      try {
        final res = await core!.invoke('plugin.home', {'pluginId': current.pluginId}) as Map<String, dynamic>;
        final items = ((res['items'] as List?) ?? const [])
            .whereType<Map>()
            .map((e) => MediaItem.fromJson(Map<String, dynamic>.from(e)))
            .toList();
        final pick = items.where(allowed).firstOrNull ??
            items.where((m) => m.id != current.id && !_skippedNextDramaSids.contains(m.sid)).firstOrNull;
        if (pick != null) {
          return NextDramaRecommendation(item: pick, tier: 3);
        }
      } catch (_) {}
    }
    return null;
  }

  void setComicDualPage(bool dual) {
    comicDualPage = dual;
    notifyListeners();
  }

  void setComicRtl(bool rtl) {
    comicRtl = rtl;
    notifyListeners();
  }

  void setComicImmersive(bool on) {
    if (comicImmersive == on) return;
    comicImmersive = on;
    notifyListeners();
  }

  void closeComic() {
    comicImmersive = false;
    activeTab = _returnTab == NavTab.comic ? NavTab.home : _returnTab;
    notifyListeners();
  }

  void setTvImmersive(bool on) {
    if (tvImmersive == on) return;
    tvImmersive = on;
    notifyListeners();
  }

  Future<void> popOutFloatingVideo() async {
    if (!hasActiveVideo) {
      showToast('请先选择剧集开始播放后再弹出独立悬浮窗');
      return;
    }
    if (!Platform.isMacOS || _activeStreamUrl == null || _activeStreamUrl!.isEmpty) {
      await toggleMiniDramaWindow();
      return;
    }
    try {
      final posMs = videoPlayer.state.position.inMilliseconds;
      final vol = effectiveVideoVolume * 100.0;
      await videoPlayer.pause();
      if (windowFullScreen) {
        await togglePlayerFullScreen(false);
      }
      if (miniDramaWindowMode) {
        await toggleMiniDramaWindow();
      }
      final detail = activeDetail;
      final eps = detail?.lines.elementAtOrNull(activeLineIndex)?.episodes ?? const [];
      await AppController._floatingChannel.invokeMethod('open', {
        'url': _activeStreamUrl!,
        'headers': _activeStreamHeaders,
        'title': detail?.title ?? (activeLiveChannelTitle ?? '正在播放'),
        'episodeTitle': eps.elementAtOrNull(activeEpisodeIndex)?.name ?? '',
        'episodeIndex': activeEpisodeIndex,
        'episodeCount': eps.length,
        'episodeNames': eps.map((e) => e.name).toList(),
        'isFavorited': detail != null && isFavorited(detail.sid),
        'positionMs': isPlayingLive ? 0 : posMs,
        'rate': effectiveVideoRate,
        'volume': vol,
        'isVertical': verticalDramaMode,
        'isLive': isPlayingLive,
      });
      floatingVideoActive = true;
      // Return main window immediately to full-size browsing so user can search/browse while watching!
      activeTab = _returnTab == NavTab.player ? NavTab.home : _returnTab;
      notifyListeners();
      showToast('已弹出独立置顶悬浮窗 — 主窗可继续找剧，支持游戏超置顶');
    } catch (_) {
      await toggleMiniDramaWindow();
    }
  }

  Future<void> restoreFloatingVideoToMain() async {
    if (!floatingVideoActive) {
      if (hasActiveVideo) setTab(NavTab.player);
      return;
    }
    if (Platform.isMacOS) {
      try {
        await AppController._floatingChannel.invokeMethod('restore');
        return;
      } catch (_) {}
    }
    floatingVideoActive = false;
    activeTab = NavTab.player;
    notifyListeners();
  }

  Future<void> closeFloatingVideo() async {
    if (!floatingVideoActive) return;
    floatingVideoActive = false;
    if (Platform.isMacOS) {
      try {
        await AppController._floatingChannel.invokeMethod('close');
      } catch (_) {}
    }
    notifyListeners();
  }

  Future<void> toggleMiniDramaWindow() async {
    if (!miniDramaWindowMode && !hasActiveVideo) {
      showToast('请先选择剧集开始播放后再开启小窗');
      return;
    }
    try {
      if (!miniDramaWindowMode) {
        if (windowFullScreen) {
          await windowManager.setFullScreen(false);
          windowFullScreen = false;
        }
        _savedWindowBounds = await windowManager.getBounds();
        _verticalModeBeforeMini = verticalDramaMode;
        miniDramaWindowMode = true;
        verticalDramaMode = true;
        await windowManager.setAlwaysOnTop(true);
        await windowManager.setMinimumSize(const Size(320, 560));
        final savedW = settings.miniWindowWidth >= 320 ? settings.miniWindowWidth.toDouble() : 360.0;
        final savedH = settings.miniWindowHeight >= 560 ? settings.miniWindowHeight.toDouble() : 640.0;
        await windowManager.setSize(Size(savedW, savedH));
        if (settings.miniWindowWidth > 0 && settings.miniWindowHeight > 0) {
          await windowManager.setPosition(Offset(settings.miniWindowX.toDouble(), settings.miniWindowY.toDouble()));
        }
      } else {
        // Remember where/size the mini window was so the next 9:16 session reopens identically.
        unawaited(persistMiniWindowBounds());
        miniDramaWindowMode = false;
        if (_verticalModeBeforeMini != null) {
          verticalDramaMode = _verticalModeBeforeMini!;
          _verticalModeBeforeMini = null;
        } else {
          verticalDramaMode = _preferredVerticalDrama(verticalDramaMode);
        }
        await windowManager.setAlwaysOnTop(false);
        await windowManager.setMinimumSize(const Size(960, 640));
        if (_savedWindowBounds != null) {
          await windowManager.setBounds(_savedWindowBounds!);
        } else {
          await windowManager.setSize(const Size(1360, 860));
        }
      }
      notifyListeners();
    } catch (e) {
      showToast('窗口模式切换失败：$e');
    }
  }

  /// Leaving mini mode saves its bounds; quitting while still in mini mode has to save them too,
  /// so callers must run this before the window is destroyed.
  Future<void> persistMiniWindowBounds() async {
    if (!miniDramaWindowMode) return;
    try {
      final b = await windowManager.getBounds();
      if (b.width <= 0 || b.height <= 0) return;
      await updateSettings(
        settings.copyWith(
          miniWindowWidth: b.width.round(),
          miniWindowHeight: b.height.round(),
          miniWindowX: b.left.round(),
          miniWindowY: b.top.round(),
        ),
      );
    } catch (_) {}
  }

  Future<void> toggleBossHide() async {
    await videoPlayer.pause();
    await musicPlayer.pause();
    await windowManager.minimize();
  }

  void _interruptMusicForVideo() {
    if (musicPlaying) {
      _musicWasPlayingBeforeVideo = true;
      _musicInterruptedAt = DateTime.now();
      musicPlayer.pause();
    }
  }

  void _maybeResumeMusicAfterVideo() {
    if (!_musicWasPlayingBeforeVideo) return;
    _musicWasPlayingBeforeVideo = false;
    final elapsed = _musicInterruptedAt != null
        ? DateTime.now().difference(_musicInterruptedAt!)
        : const Duration(minutes: 10);
    if (settings.musicResumePolicy == 'always' || (settings.musicResumePolicy == 'smart' && elapsed.inMinutes <= 3)) {
      musicPlayer.play();
    }
  }

  /// Saved position of this episode, or 0 when it should start over. Nearly finished episodes
  /// and live channels never resume.
  int _resumePositionMs(String sid, int epIdx) {
    if (isPlayingLive) return 0;
    final saved = history.where((h) => h.sid == sid && h.epIndex == epIdx).firstOrNull;
    if (saved == null) return 0;
    final ms = (saved.sec * 1000).round();
    if (ms <= 3000) return 0;
    if (saved.dur > 0 && saved.sec / saved.dur >= 0.95) return 0;
    return ms;
  }

  Future<void> _saveCurrentProgress(Duration pos, {int? overrideDurationMs, bool forceCloudReport = false}) async {
    final detail = activeDetail;
    if (isPlayingLive || core == null || detail == null || AppController.isDirectPluginId(detail.pluginId)) {
      return;
    }
    final lineIdx = activeLineIndex;
    final epIdx = activeEpisodeIndex;
    final line = detail.lines.elementAtOrNull(lineIdx);
    final ep = line?.episodes.elementAtOrNull(epIdx);
    final rawPosMs = pos.inMilliseconds < 0 ? 0 : pos.inMilliseconds;
    final durMs = (overrideDurationMs != null && overrideDurationMs > 0)
        ? overrideDurationMs
        : videoPlayer.state.duration.inMilliseconds;
    final epNumber = epIdx + 1;
    final prog = WatchProgress(
      sid: detail.sid,
      pluginId: detail.pluginId,
      title: detail.title,
      cover: detail.cover,
      epIndex: epIdx,
      ep: epNumber,
      sec: rawPosMs / 1000.0,
      dur: durMs > 0 ? durMs / 1000.0 : 0.0,
      updatedAtMs: DateTime.now().millisecondsSinceEpoch,
      epTitle: ep?.name ?? '第$epNumber集',
    );
    try {
      final res = await core!.invoke('history.upsert', prog.toJson());
      if (!_disposed && res is List) {
        history = res.whereType<Map>().map((e) => WatchProgress.fromJson(Map<String, dynamic>.from(e))).toList();
        notifyListeners();
      }
      final epId = ep?.id ?? '';
      if (accountProfiles.containsKey(detail.pluginId) && epId.isNotEmpty && rawPosMs > 0) {
        final now = DateTime.now();
        final reportKey = '${detail.pluginId}:${detail.id}:$epId';
        final prevReportAt = _lastCloudReportByKey[reportKey];
        final shouldReport = forceCloudReport
            ? (_lastForcedReportSig != '$reportKey:$rawPosMs' ||
                  _lastForcedReportAt == null ||
                  now.difference(_lastForcedReportAt!).inMilliseconds >= 1500)
            : (prevReportAt == null || now.difference(prevReportAt).inSeconds >= 20);
        if (shouldReport) {
          _lastCloudReportByKey[reportKey] = now;
          if (forceCloudReport) {
            _lastForcedReportSig = '$reportKey:$rawPosMs';
            _lastForcedReportAt = now;
          }
          final watchedMs = _episodeWatchedMs > 0 ? _episodeWatchedMs : math.max(1500, rawPosMs);
          final accMs = math.max(1000, watchedMs);
          unawaited(
            core!
                .invoke('plugin.account_report_progress', {
                  'pluginId': detail.pluginId,
                  'seriesId': detail.id,
                  'episodeId': epId,
                  'episodeNumber': epNumber,
                  'positionMs': rawPosMs,
                  'durationMs': durMs > 0 ? durMs : math.max(rawPosMs + 1000, 1000),
                  'accumulatedMs': accMs,
                })
                .then((rep) {
                  if (_disposed || rep is! Map) return;
                  final note = (rep['note'] ?? '').toString().trim();
                  final existing = accountProfiles[detail.pluginId];
                  if (note.isNotEmpty && existing != null) {
                    accountProfiles = Map<String, PluginAccountProfile>.from(accountProfiles)
                      ..[detail.pluginId] = PluginAccountProfile(
                        id: existing.id,
                        nickname: existing.nickname,
                        avatarUrl: existing.avatarUrl,
                        subtitle: existing.subtitle,
                        vipLabel: existing.vipLabel,
                        level: existing.level,
                        cookieCount: existing.cookieCount,
                        lastSyncedAtMs: rep['ok'] == true
                            ? DateTime.now().millisecondsSinceEpoch
                            : existing.lastSyncedAtMs,
                        lastSyncNote: note,
                        playlistCount: existing.playlistCount,
                      );
                    notifyListeners();
                  }
                })
                .catchError((_) {}),
          );
        }
      }
    } catch (_) {}
  }
}
