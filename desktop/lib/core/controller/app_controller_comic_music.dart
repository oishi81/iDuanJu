part of '../app_controller.dart';

extension AppControllerComicMusicExt on AppController {
  // ==================== Comic ====================

  Future<void> openComic(MediaItem item, {bool forceRefresh = false}) async {
    if (core == null) return;
    if (activeTab != NavTab.comic) _returnTab = activeTab;
    inspectingDetail = null;
    comicImmersive = false;
    activeTab = NavTab.comic;
    // Reuse already-loaded comic instantly when clicking back into the same book
    if (!forceRefresh &&
        activeComic != null &&
        activeComic!.id == item.id &&
        activeComic!.pluginId == item.pluginId &&
        comicImages.isNotEmpty) {
      notifyListeners();
      return;
    }
    final gen = ++_comicGen;
    final incomingSid = '${item.pluginId}:${item.id}';
    if (activeComic?.sid != incomingSid) {
      _prefetchedComicImageUrls.clear();
    }
    activeComic = MediaDetail(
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
    activeComicChapterIndex = 0;
    comicImages = [];
    comicError = null;
    loadingComic = true;
    notifyListeners();
    try {
      final detailJson = await core!.invoke('plugin.detail', {
        'pluginId': item.pluginId,
        'id': item.id,
      }) as Map<String, dynamic>;
      if (gen != _comicGen) return;
      final loaded = MediaDetail.fromJson(detailJson);
      activeComic = loaded.title.isEmpty
          ? MediaDetail(
              id: loaded.id,
              pluginId: loaded.pluginId,
              title: item.title,
              cover: loaded.cover.isNotEmpty ? loaded.cover : item.cover,
              desc: loaded.desc,
              author: loaded.author,
              tags: loaded.tags.isNotEmpty ? loaded.tags : item.tags,
              actors: loaded.actors,
              lines: loaded.lines,
              chapters: loaded.chapters,
            )
          : loaded;
      activeComicChapterIndex = 0;
      if (activeComic!.chapters.isNotEmpty) {
        await loadComicChapter(0, forceRefresh: forceRefresh, generation: gen);
      } else {
        comicError = '该漫画暂无可读章节';
      }
    } catch (e) {
      if (gen != _comicGen) return;
      comicError = '打开漫画失败：$e';
      showToast(comicError!);
    } finally {
      if (gen == _comicGen) {
        loadingComic = false;
        notifyListeners();
      }
    }
  }

  bool isComicChapterCached(int idx) {
    final comic = activeComic;
    if (comic == null || idx < 0 || idx >= comic.chapters.length) return false;
    return _comicChapterCache.containsKey(
      '${comic.sid}:${comic.chapters[idx].id}',
    );
  }

  void prefetchComicImages(List<String> urls) {
    if (core == null || urls.isEmpty) return;
    final fresh = <String>[];
    for (final raw in urls) {
      final u = raw.trim();
      if (u.isEmpty || _prefetchedComicImageUrls.contains(u)) continue;
      if (_prefetchedComicImageUrls.length > 512) {
        _prefetchedComicImageUrls.clear();
      }
      _prefetchedComicImageUrls.add(u);
      fresh.add(u);
    }
    if (fresh.isEmpty) return;
    unawaited(
      core!
          .invoke('proxy.prefetch_images', {'urls': fresh})
          .catchError((_) => null),
    );
  }

  Future<void> prefetchNextComicChapter({int lookaheadPages = 6}) async {
    final comic = activeComic;
    if (core == null || comic == null) return;
    final nextIdx = activeComicChapterIndex + 1;
    if (nextIdx >= comic.chapters.length) return;
    final nextChapterId = comic.chapters[nextIdx].id;
    final cacheKey = '${comic.sid}:$nextChapterId';
    final cached = _comicChapterCache[cacheKey];
    if (cached != null) {
      if (cached.isNotEmpty) {
        prefetchComicImages(
          cached.take(lookaheadPages).map((e) => e.displayUrl).toList(),
        );
      }
      return;
    }
    if (!_prefetchingComicChapters.add(cacheKey)) return;
    try {
      final res = await core!.invoke('plugin.pages', {
        'pluginId': comic.pluginId,
        'id': comic.id,
        'mangaId': comic.id,
        'chapterId': nextChapterId,
      }) as Map<String, dynamic>;
      final imgs = ((res['images'] as List?) ?? const [])
          .map(
            (e) => ComicImageItem.fromJson(Map<String, dynamic>.from(e as Map)),
          )
          .toList();
      if (imgs.isNotEmpty) {
        if (_comicChapterCache.length > 24) {
          _comicChapterCache.remove(_comicChapterCache.keys.first);
        }
        _comicChapterCache[cacheKey] = imgs;
        prefetchComicImages(
          imgs.take(lookaheadPages).map((e) => e.displayUrl).toList(),
        );
      }
    } catch (_) {
      // Silent background prefetch failure — foreground load will retry normally.
    } finally {
      _prefetchingComicChapters.remove(cacheKey);
    }
  }

  Future<void> loadComicChapter(
    int idx, {
    bool forceRefresh = false,
    int? generation,
  }) async {
    if (core == null || activeComic == null) return;
    if (idx < 0 || idx >= activeComic!.chapters.length) return;
    final gen = generation ?? ++_comicGen;
    activeComicChapterIndex = idx;
    final chapterId = activeComic!.chapters[idx].id;
    final cacheKey = '${activeComic!.sid}:$chapterId';
    if (!forceRefresh && _comicChapterCache.containsKey(cacheKey)) {
      comicImages = _comicChapterCache[cacheKey]!;
      comicError = null;
      loadingComic = false;
      notifyListeners();
      if (comicImages.isNotEmpty) {
        prefetchComicImages(
          comicImages.take(8).map((e) => e.displayUrl).toList(),
        );
        if (comicImages.length <= 6) {
          unawaited(prefetchNextComicChapter());
        }
      }
      return;
    }
    comicImages = [];
    comicError = null;
    loadingComic = true;
    notifyListeners();
    try {
      final res = await core!.invoke('plugin.pages', {
        'pluginId': activeComic!.pluginId,
        'id': activeComic!.id,
        'mangaId': activeComic!.id,
        'chapterId': chapterId,
      }) as Map<String, dynamic>;
      if (gen != _comicGen) return;
      final imgs = ((res['images'] as List?) ?? const [])
          .map(
            (e) => ComicImageItem.fromJson(Map<String, dynamic>.from(e as Map)),
          )
          .toList();
      comicImages = imgs;
      if (imgs.isNotEmpty) {
        if (_comicChapterCache.length > 24) {
          _comicChapterCache.remove(_comicChapterCache.keys.first);
        }
        _comicChapterCache[cacheKey] = imgs;
        prefetchComicImages(imgs.take(8).map((e) => e.displayUrl).toList());
        if (imgs.length <= 6) {
          unawaited(prefetchNextComicChapter());
        }
      } else {
        comicError = '当前章节未返回图片';
      }
    } catch (e) {
      if (gen != _comicGen) return;
      comicError = '加载章节失败：$e';
      showToast(comicError!);
    } finally {
      if (gen == _comicGen) {
        loadingComic = false;
        notifyListeners();
      }
    }
  }

  // ==================== Unified Yimeng Music Hub ====================

  Future<void> ensureMusicHubLoaded({bool force = false}) async {
    if (core == null) return;
    if (loadingMusicHub) return;
    if (musicHubLoaded && !force) return;
    await refreshLocalMusicPlaylists();
    if (unifiedMusicSources.where((s) => s.enabled).isEmpty) return;

    loadingMusicHub = true;
    notifyListeners();
    try {
      final results = await Future.wait([
        core!.invoke('music.charts').catchError((_) => {'charts': []}),
        core!.invoke('music.playlists').catchError((_) => {'playlists': []}),
        core!.invoke('music.daily').catchError((_) => {'tracks': []}),
        core!.invoke('music.fm').catchError((_) => {'tracks': []}),
        core!
            .invoke('music.account_playlists')
            .catchError((_) => {'playlists': []}),
      ]);
      final chartsMap = results[0] as Map<String, dynamic>;
      final plMap = results[1] as Map<String, dynamic>;
      final dailyMap = results[2] as Map<String, dynamic>;
      final fmMap = results[3] as Map<String, dynamic>;
      final cloudMap = results[4] as Map<String, dynamic>;

      musicCharts = ((chartsMap['charts'] as List?) ?? const [])
          .map((e) => MusicChart.fromJson(Map<String, dynamic>.from(e as Map)))
          .toList();
      musicPlaylists = ((plMap['playlists'] as List?) ?? const [])
          .map(
            (e) => MusicPlaylist.fromJson(Map<String, dynamic>.from(e as Map)),
          )
          .toList();
      musicDailyTracks = ((dailyMap['tracks'] as List?) ?? const [])
          .map((e) => MusicTrack.fromJson(Map<String, dynamic>.from(e as Map)))
          .toList();
      musicFmTracks = ((fmMap['tracks'] as List?) ?? const [])
          .map((e) => MusicTrack.fromJson(Map<String, dynamic>.from(e as Map)))
          .toList();
      musicFmLabel = (fmMap['sourceLabel'] ?? '私人 FM').toString();
      musicCloudPlaylists = ((cloudMap['playlists'] as List?) ?? const [])
          .map(
            (e) => MusicPlaylist.fromJson(Map<String, dynamic>.from(e as Map)),
          )
          .toList();
      musicHubLoaded = true;
    } catch (e) {
      showToast('加载音乐广场失败：$e');
    } finally {
      loadingMusicHub = false;
      notifyListeners();
    }
  }

  Future<List<MusicTrack>> fetchPlaylistTracks(MusicPlaylist pl) async {
    if (pl.tracks.isNotEmpty) return pl.tracks;
    if (core == null) return const [];
    try {
      final res = await core!.invoke('music.playlist_detail', {
        'pluginId': pl.pluginId,
        'id': pl.id,
      }) as Map<String, dynamic>;
      return ((res['tracks'] as List?) ?? const [])
          .map((e) => MusicTrack.fromJson(Map<String, dynamic>.from(e as Map)))
          .toList();
    } catch (e) {
      showToast('读取歌单失败：$e');
      return const [];
    }
  }

  void clearMusicSearch() {
    _musicSearchGen++;
    musicSearchQuery = '';
    musicSearchPluginId = '';
    musicSearchPage = 1;
    musicSearchHasMore = false;
    loadingMoreMusicSearch = false;
    hasCompletedMusicSearch = false;
    musicSearchQueriedSources = 0;
    searchingMusic = false;
    musicResults = [];
    musicSearchPlaylists = [];
    notifyListeners();
  }

  Future<void> searchMusic(String query, {String pluginId = ''}) async {
    final q = query.trim();
    if (q.isEmpty) {
      clearMusicSearch();
      return;
    }
    if (core == null) return;
    final gen = ++_musicSearchGen;
    musicSearchQuery = q;
    musicSearchPluginId = pluginId;
    musicSearchPage = 1;
    musicSearchHasMore = false;
    loadingMoreMusicSearch = false;
    hasCompletedMusicSearch = false;
    musicSearchQueriedSources = 0;
    musicResults = [];
    searchingMusic = true;
    notifyListeners();
    unawaited(searchMusicPlaylists(q, pluginId: pluginId, limit: 24));
    try {
      final res = await core!.invoke('music.search', {
        'query': q,
        'page': 1,
        'limit': 50,
        if (pluginId.isNotEmpty) 'pluginId': pluginId,
      }) as Map<String, dynamic>;
      if (gen != _musicSearchGen) return;
      final seen = <String>{};
      final rawList = (res['tracks'] as List?) ?? (res['items'] as List?) ?? const [];
      musicResults = rawList
          .whereType<Map>()
          .map((e) => MusicTrack.fromJson(Map<String, dynamic>.from(e)))
          .where((t) => seen.add(t.uid))
          .toList();
      musicSearchHasMore = (res['hasMore'] as bool?) ?? false;
      musicSearchQueriedSources = (res['queriedSources'] as num?)?.toInt() ?? 0;
      hasCompletedMusicSearch = true;
    } catch (e) {
      if (gen != _musicSearchGen) return;
      hasCompletedMusicSearch = true;
      showToast('搜歌失败：$e');
    } finally {
      if (gen == _musicSearchGen) {
        searchingMusic = false;
        notifyListeners();
      }
    }
  }

  Future<void> loadMoreMusicSearch() async {
    final q = musicSearchQuery.trim();
    if (core == null ||
        q.isEmpty ||
        searchingMusic ||
        loadingMoreMusicSearch ||
        !musicSearchHasMore) {
      return;
    }
    final gen = _musicSearchGen;
    final nextPage = musicSearchPage + 1;
    loadingMoreMusicSearch = true;
    notifyListeners();
    try {
      final res = await core!.invoke('music.search', {
        'query': q,
        'page': nextPage,
        'limit': 50,
        if (musicSearchPluginId.isNotEmpty) 'pluginId': musicSearchPluginId,
      }) as Map<String, dynamic>;
      if (gen != _musicSearchGen) return;
      final seen = musicResults.map((t) => t.uid).toSet();
      final rawList = (res['tracks'] as List?) ?? (res['items'] as List?) ?? const [];
      final incoming = rawList
          .whereType<Map>()
          .map((e) => MusicTrack.fromJson(Map<String, dynamic>.from(e)))
          .where((t) => seen.add(t.uid))
          .toList();
      if (incoming.isNotEmpty) {
        musicResults = [...musicResults, ...incoming];
        musicSearchPage = nextPage;
        musicSearchHasMore = (res['hasMore'] as bool?) ?? false;
      } else {
        musicSearchHasMore = false;
      }
    } catch (e) {
      if (gen == _musicSearchGen) {
        showToast('加载更多歌曲失败：$e');
      }
    } finally {
      if (gen == _musicSearchGen) {
        loadingMoreMusicSearch = false;
        notifyListeners();
      }
    }
  }

  Future<void> searchMusicPlaylists(
    String query, {
    String pluginId = '',
    int limit = 18,
  }) async {
    final q = query.trim();
    final gen = ++_musicPlaylistSearchGen;
    if (q.isEmpty) {
      musicPlaylistSearchQuery = '';
      musicSearchPlaylists = [];
      musicPlaylistSearchOnlineSources = 0;
      searchingMusicPlaylists = false;
      notifyListeners();
      return;
    }
    if (core == null) return;
    musicPlaylistSearchQuery = q;
    searchingMusicPlaylists = true;
    notifyListeners();
    try {
      final res = await core!.invoke('music.search_playlists', {
        'query': q,
        if (pluginId.isNotEmpty) 'pluginId': pluginId,
        'limit': limit,
      }) as Map<String, dynamic>;
      if (gen != _musicPlaylistSearchGen) return;
      musicSearchPlaylists = ((res['playlists'] as List?) ?? const [])
          .map((e) => MusicPlaylist.fromJson(Map<String, dynamic>.from(e as Map)))
          .toList();
      musicPlaylistSearchOnlineSources =
          (res['onlineSources'] as num?)?.toInt() ?? 0;
    } catch (_) {
      if (gen != _musicPlaylistSearchGen) return;
      musicSearchPlaylists = [];
    } finally {
      if (gen == _musicPlaylistSearchGen) {
        searchingMusicPlaylists = false;
        notifyListeners();
      }
    }
  }

  /// 从快照/同步回来的播放会话恢复（不自动播）：装队列/曲目/进度/播放模式，音乐页控制栏随之出现。
  /// 已在本机播着（且已加载过音源）时不打扰。
  void adoptMusicSession(Map<String, dynamic>? session) {
    if (session == null) return;
    if (currentTrack != null && !musicSessionNeedsLoad) return;
    final ts = (session['updatedAtMs'] as num?)?.toInt() ?? 0;
    if (musicSessionNeedsLoad && ts <= _musicSessionTs) return;
    if (currentTrack != null) {
      // 恢复态：换成时间更新的那份会话
      currentTrack = null;
      musicSessionNeedsLoad = false;
      musicPendingResume = Duration.zero;
    }
    _applyMusicSession(session);
  }

  void _applyMusicSession(Map<String, dynamic> session) {
    final trackJson = session['track'];
    if (trackJson is! Map) return;
    final track = MusicTrack.fromJson(Map<String, dynamic>.from(trackJson));
    if (track.id.trim().isEmpty) return;
    final queue = <MusicTrack>[];
    final rawQ = session['queue'];
    if (rawQ is List) {
      for (final e in rawQ) {
        if (e is Map) queue.add(MusicTrack.fromJson(Map<String, dynamic>.from(e)));
      }
    }
    if (queue.isEmpty) queue.add(track);
    var idx = (session['index'] as num?)?.toInt() ?? 0;
    if (idx < 0 || idx >= queue.length) idx = queue.indexWhere((t) => t.uid == track.uid);
    if (idx < 0) {
      queue.insert(0, track);
      idx = 0;
    }
    musicQueue = queue;
    musicQueueIndex = idx;
    currentTrack = track;
    final posMs = (session['positionMs'] as num?)?.toInt() ?? 0;
    musicPosition = Duration(milliseconds: posMs < 0 ? 0 : posMs);
    musicDuration = Duration(milliseconds: track.durationMs);
    musicPositionNotifier.value = musicPosition;
    musicDurationNotifier.value = musicDuration;
    musicPlaying = false;
    musicSessionNeedsLoad = true;
    musicPendingResume = musicPosition;
    _musicSessionTs = (session['updatedAtMs'] as num?)?.toInt() ?? 0;
    _musicSessionKey = '';
    _musicSessionPos = const Duration(seconds: -100);
    final mode = switch ((session['playMode'] ?? '').toString()) {
      'single' || 'loopOne' || 'loop_one' => 'single',
      'shuffle' => 'shuffle',
      _ => 'loop',
    };
    if (settings.musicPlayMode != mode) {
      unawaited(updateSettings(settings.copyWith(musicPlayMode: mode)));
    }
    notifyListeners();
  }

  /// 播放/暂停统一入口：恢复出来的会话还没解析音源，先解析再按上次进度续播。
  Future<void> toggleMusicPlayPause() async {
    final track = currentTrack;
    if (track == null) return;
    if (musicSessionNeedsLoad) {
      final resume = musicPendingResume;
      musicSessionNeedsLoad = false;
      await playMusicTrack(track, queue: musicQueue);
      if (resume.inMilliseconds > 1500 && currentTrack?.uid == track.uid) {
        await Future<void>.delayed(const Duration(milliseconds: 250));
        await musicPlayer.seek(resume);
        musicPosition = resume;
        musicPositionNotifier.value = resume;
      }
      notifyListeners();
      return;
    }
    await musicPlayer.playOrPause();
  }

  /// 把播放会话（曲目/队列/进度/播放模式）交给 Rust 落盘，随 `portable.music.playback` 跨端同步。
  /// [force] = true 忽略去抖（暂停、切歌、退出这类关键时机）。
  Future<void> saveMusicPlaybackSession({bool force = false}) async {
    if (core == null || _disposed) return;
    final track = currentTrack;
    if (track == null) {
      if (!force) return;
      _musicSessionKey = '';
      _musicSessionPos = const Duration(seconds: -100);
      try {
        await core!.invoke('music.save_playback', {'track': null});
      } catch (_) {}
      return;
    }
    // 本机会话存整个队列（上限 2000 首）：重启恢复后随机/列表模式仍覆盖整张歌单。
    // 跨端同步归档里的 60 首窗口由 Rust 导出时再截（sync/music.rs 的 MAX_PLAYBACK_QUEUE）。
    const maxQueue = 2000;
    final pos = musicSessionNeedsLoad ? musicPendingResume : musicPosition;
    final queue = musicQueue;
    final rawIndex = musicQueueIndex < 0 ? 0 : musicQueueIndex;
    final start = queue.length > maxQueue ? (rawIndex - maxQueue ~/ 2).clamp(0, queue.length - maxQueue) : 0;
    final count = queue.length > maxQueue ? maxQueue : queue.length;
    final index = (rawIndex - start).clamp(0, count > 0 ? count - 1 : 0);
    // 先去抖再造队列副本 / 序列化：播放时位置回调每秒数次
    final key = '${track.uid}|$count|$index|${settings.musicPlayMode}';
    if (!force && key == _musicSessionKey && (pos - _musicSessionPos).abs() < const Duration(seconds: 15)) {
      return;
    }
    _musicSessionKey = key;
    _musicSessionPos = pos;
    final window = queue.length > maxQueue ? queue.sublist(start, start + maxQueue) : queue;
    try {
      await core!.invoke('music.save_playback', {
        'track': track.toJson(),
        'queue': window.map((t) => t.toJson()).toList(),
        'index': index,
        'positionMs': pos.inMilliseconds < 0 ? 0 : pos.inMilliseconds,
        'playMode': settings.musicPlayMode,
      });
    } catch (_) {}
  }

  Future<void> playMusicTrack(
    MusicTrack track, {
    List<MusicTrack>? queue,
  }) async {
    if (core == null) return;
    if (queue != null && queue.isNotEmpty) {
      musicQueue = List<MusicTrack>.from(queue);
      musicQueueIndex = musicQueue.indexWhere((t) => t.uid == track.uid);
      if (musicQueueIndex < 0) {
        musicQueue.insert(0, track);
        musicQueueIndex = 0;
      }
    } else if (musicQueue.isEmpty) {
      musicQueue = [track];
      musicQueueIndex = 0;
    } else {
      final idx = musicQueue.indexWhere((t) => t.uid == track.uid);
      if (idx >= 0) {
        musicQueueIndex = idx;
      } else {
        musicQueue.insert(0, track);
        musicQueueIndex = 0;
      }
    }
    // 新的一次播放：随机模式预定的下一首作废（下一次重新随机）
    _musicShuffleNextUid = '';
    // 真正开始解析播放了：恢复态标记清掉（续播位置由调用方 seek）
    musicSessionNeedsLoad = false;
    musicPendingResume = Duration.zero;
    currentTrack = track;
    _musicPlayGen++;
    final gen = _musicPlayGen;
    // 上一轮提前解析好的下一首：命中的直接用，其余一律作废
    final Map<String, dynamic>? prefetched =
        _musicPrefetchUid == track.uid ? _musicPrefetchRes : null;
    invalidateMusicPrefetch();
    _musicPlayWatchdog?.cancel();
    _musicFailedUrls.clear();
    _musicActiveUrl = '';
    currentLyricsLrc = '';
    currentLyricsTrans = '';
    currentLyricsSource = '';
    currentAudioQuality = '';
    currentAudioSource = track.platform;
    notifyListeners();
    // 切歌先停掉正在放的旧音频：新歌解析最长 35 秒，不然旧歌会继续放几十秒
    if (musicPlaying || musicPosition > Duration.zero) {
      await musicPlayer.stop().catchError((_) {});
      musicPlaying = false;
      musicPosition = Duration.zero;
      musicPositionNotifier.value = Duration.zero;
    }

    try {
      final res = (prefetched ??
          await core!.invoke('music.resolve', {
            'pluginId': track.pluginId,
            'track': track.toJson(),
            'quality': settings.musicPreferredQuality,
          })) as Map<String, dynamic>;
      if (gen != _musicPlayGen) return;
      final url = (res['proxiedUrl'] ?? res['url'] ?? '').toString();
      if (url.isEmpty) throw const RpcException('E_PLAY', '未能解析歌曲直链');
      currentAudioQuality = (res['quality'] ?? '').toString();
      currentAudioSource = (res['actualSource'] ?? track.platform).toString();

      // Backfill missing cover / album from resolve payload or cached hub playlists
      final resolvedCover = (res['cover'] ?? '').toString();
      final resolvedAlbum = (res['album'] ?? '').toString();
      String finalCover = track.cover.isNotEmpty ? track.cover : resolvedCover;
      if (finalCover.isEmpty) {
        finalCover = _findFallbackCoverForTrack(track);
      }
      final finalAlbum = track.album.isNotEmpty ? track.album : resolvedAlbum;
      if (finalCover != track.cover || finalAlbum != track.album) {
        final enriched = track.copyWith(cover: finalCover, album: finalAlbum);
        currentTrack = enriched;
        if (musicQueueIndex >= 0 &&
            musicQueueIndex < musicQueue.length &&
            musicQueue[musicQueueIndex].uid == track.uid) {
          musicQueue[musicQueueIndex] = enriched;
        }
      }

      await _openMusicStream(url, gen);
      unawaited(saveMusicPlaybackSession(force: true));
      notifyListeners();

      // Fetch synced lyrics from native plugin first, then LRCLIB fallback
      core!
          .invoke('music.lyrics', {
            'pluginId': track.pluginId,
            'id': track.id,
            'title': track.title,
            'artist': track.artist,
            'extraHash': track.extraHash ?? '',
          })
          .then((v) {
            if (v is Map && currentTrack?.uid == track.uid) {
              currentLyricsLrc = (v['lrc'] ?? '').toString();
              currentLyricsTrans = (v['trans'] ?? '').toString();
              currentLyricsSource = (v['source'] ?? '').toString();
              notifyListeners();
            }
          })
          .catchError((_) {});
    } catch (e) {
      if (gen != _musicPlayGen) return;
      showToast('播放歌曲失败：$e');
      await _autoAdvanceMusicAfterFailure(track);
    }
  }

  /// 打开音频直链，并启动「打开后迟迟没开始播放」的看门狗（防死链静默卡住）。
  Future<void> _openMusicStream(String url, int gen) async {
    _musicActiveUrl = url;
    await videoPlayer.pause();
    await _applyMusicEqPreset(settings.musicEqPreset);
    await musicPlayer.open(Media(url));
    _musicPlayWatchdog?.cancel();
    _musicPlayWatchdog = Timer(const Duration(seconds: 12), () {
      if (_disposed || gen != _musicPlayGen) return;
      if (musicPlaying || musicPosition > Duration.zero) return;
      unawaited(handleMusicPlaybackFailure('长时间未能开始播放'));
    });
  }

  /// 当前歌曲播放失败时的自动兜底：
  /// 1) 记下失败直链；2) 依次尝试其他已启用音源（music.alternatives）；
  /// 3) 其它音源也不可用则自动跳到下一首（整张歌单都失败则停止并提示）。
  Future<void> handleMusicPlaybackFailure(String reason) async {
    if (_disposed || core == null) return;
    if (_musicHealing || currentTrack == null) return;
    final track = currentTrack!;
    final gen = _musicPlayGen;
    _musicHealing = true;
    _musicPlayWatchdog?.cancel();
    if (_musicActiveUrl.isNotEmpty) _musicFailedUrls.add(_musicActiveUrl);
    List<Map<String, dynamic>> alts = const [];
    try {
      alts = await fetchMusicAlternatives(track);
    } catch (_) {
      alts = const [];
    } finally {
      _musicHealing = false;
    }
    if (_disposed || gen != _musicPlayGen) return;
    for (final alt in alts) {
      final url = (alt['proxiedUrl'] ?? alt['url'] ?? '').toString();
      if (url.isEmpty || _musicFailedUrls.contains(url)) continue;
      currentAudioQuality = (alt['quality'] ?? '').toString();
      currentAudioSource = (alt['sourceLabel'] ?? currentAudioSource).toString();
      invalidateMusicPrefetch();
      _musicPlayGen++;
      final altGen = _musicPlayGen;
      notifyListeners();
      showToast('「${track.title}」$reason，已自动切换音源：$currentAudioSource');
      await _openMusicStream(url, altGen);
      return;
    }
    await _autoAdvanceMusicAfterFailure(track);
  }

  /// 一首歌彻底无源可用时自动跳到下一首；连续整张歌单都失败则停止，避免无限循环。
  Future<void> _autoAdvanceMusicAfterFailure(MusicTrack failed) async {
    if (musicQueue.length <= 1) {
      showToast('「${failed.title}」暂无可用音源');
      return;
    }
    _musicAutoSkipStreak++;
    if (_musicAutoSkipStreak >= musicQueue.length) {
      _musicAutoSkipStreak = 0;
      showToast('歌单内连续 ${musicQueue.length} 首都无法播放，已停止自动跳过');
      return;
    }
    showToast('「${failed.title}」暂无可用音源，自动播放下一首');
    await playNextMusic();
  }

  Future<List<Map<String, dynamic>>> fetchMusicAlternatives(MusicTrack track) async {
    if (core == null) return const [];
    try {
      final res = await core!.invoke('music.alternatives', {
        'pluginId': track.pluginId,
        'track': track.toJson(),
        'quality': settings.musicPreferredQuality,
      }) as Map<String, dynamic>;
      return ((res['alternatives'] as List?) ?? const [])
          .whereType<Map>()
          .map((e) => Map<String, dynamic>.from(e))
          .toList();
    } catch (_) {
      return const [];
    }
  }

  Future<void> switchMusicToAlternative(Map<String, dynamic> alt) async {
    final url = (alt['proxiedUrl'] ?? alt['url'] ?? '').toString();
    if (url.isEmpty) return;
    final lxId = (alt['lxSourceId'] ?? '').toString();
    if (lxId.isNotEmpty && core != null) {
      try {
        await core!.invoke('music.promote_source', {'id': lxId});
        await refreshSnapshot();
      } catch (_) {}
    }
    final resumePos = musicPosition;
    currentAudioQuality = (alt['quality'] ?? '').toString();
    currentAudioSource = (alt['sourceLabel'] ?? currentAudioSource).toString();
    invalidateMusicPrefetch();
    _musicPlayGen++;
    _musicFailedUrls.clear();
    await _openMusicStream(url, _musicPlayGen);
    if (resumePos.inMilliseconds > 1500) {
      await Future.delayed(const Duration(milliseconds: 220));
      await musicPlayer.seek(resumePos);
    }
    notifyListeners();
    showToast('已切换音源：$currentAudioSource');
  }

  Future<void> promoteAndResolveMusicSource(String sourceId, String sourceName) async {
    if (core == null) return;
    try {
      await core!.invoke('music.promote_source', {'id': sourceId});
      await refreshSnapshot();
      final track = currentTrack;
      if (track != null) {
        final resumePos = musicPosition;
        final res = await core!.invoke('music.resolve', {
          'pluginId': track.pluginId,
          'track': track.toJson(),
          'quality': settings.musicPreferredQuality,
        }) as Map<String, dynamic>;
        final url = (res['proxiedUrl'] ?? res['url'] ?? '').toString();
        if (url.isNotEmpty) {
          currentAudioQuality = (res['quality'] ?? '').toString();
          currentAudioSource = (res['actualSource'] ?? sourceName).toString();
          invalidateMusicPrefetch();
          _musicPlayGen++;
          _musicFailedUrls.clear();
          await _openMusicStream(url, _musicPlayGen);
          if (resumePos.inMilliseconds > 1500) {
            await Future.delayed(const Duration(milliseconds: 220));
            await musicPlayer.seek(resumePos);
          }
          notifyListeners();
          showToast('已置顶并切换至「$sourceName」');
          return;
        }
      }
      showToast('已将「$sourceName」设为优先音源');
    } catch (e) {
      showToast('切换音源失败：$e');
    }
  }

  String _findFallbackCoverForTrack(MusicTrack target) {
    for (final list in [
      musicFavorites,
      musicResults,
      musicDailyTracks,
      musicFmTracks,
      ...musicCharts.map((c) => c.tracks),
      ...musicPlaylists.map((p) => p.tracks),
      ...musicCloudPlaylists.map((p) => p.tracks),
      ...musicLocalPlaylists.map((p) => p.tracks),
    ]) {
      for (final t in list) {
        if ((t.uid == target.uid ||
                (t.title == target.title && t.artist == target.artist)) &&
            t.cover.isNotEmpty) {
          return t.cover;
        }
      }
    }
    return '';
  }

  Future<void> setMusicPreferredQuality(String quality, {bool reResolveCurrent = false}) async {
    final normalized = switch (quality) {
      'standard' || 'high' || 'lossless' || 'hires' => quality,
      _ => 'high',
    };
    await updateSettings(settings.copyWith(musicPreferredQuality: normalized));
    final label = switch (normalized) {
      'hires' => 'Hi-Res 母带',
      'lossless' => '无损 FLAC',
      'high' => '极高 320k',
      _ => '标准 128k',
    };
    final track = currentTrack;
    if (reResolveCurrent && track != null && core != null) {
      try {
        final resumePos = musicPosition;
        final res = await core!.invoke('music.resolve', {
          'pluginId': track.pluginId,
          'track': track.toJson(),
          'quality': normalized,
        }) as Map<String, dynamic>;
        final url = (res['proxiedUrl'] ?? res['url'] ?? '').toString();
        if (url.isNotEmpty) {
          currentAudioQuality = (res['quality'] ?? '').toString();
          currentAudioSource = (res['actualSource'] ?? currentAudioSource).toString();
          invalidateMusicPrefetch();
          _musicPlayGen++;
          _musicFailedUrls.clear();
          await _openMusicStream(url, _musicPlayGen);
          if (resumePos.inMilliseconds > 1500) {
            await Future.delayed(const Duration(milliseconds: 220));
            await musicPlayer.seek(resumePos);
          }
          notifyListeners();
          showToast('默认音质已设为 $label（当前：$currentAudioQuality）');
          return;
        }
      } catch (_) {}
    }
    showToast('默认音质已设为 $label');
  }

  Future<void> setMusicEqPreset(String preset) async {
    await updateSettings(settings.copyWith(musicEqPreset: preset));
    final label = switch (preset) {
      'bass' => '重低音 Bass',
      'pop' => '流行人声 Pop',
      'rock' => '摇滚现场 Rock',
      'jazz' => '爵士暖调 Jazz',
      'surround' => '3D 环绕空间',
      'vocal' => '清澈人声 Vocal',
      _ => '原声纯净',
    };
    showToast('已切换音效：$label');
  }

  Future<void> cycleMusicPlayMode() async {
    final next = switch (settings.musicPlayMode) {
      'loop' => 'single',
      'single' => 'shuffle',
      _ => 'loop',
    };
    await updateSettings(settings.copyWith(musicPlayMode: next));
    await saveMusicPlaybackSession(force: true);
    final label = switch (next) {
      'single' => '单曲循环',
      'shuffle' => '随机播放',
      _ => '列表循环',
    };
    showToast('播放模式：$label');
  }

  void removeFromMusicQueue(int index) {
    if (index < 0 || index >= musicQueue.length) return;
    invalidateMusicPrefetch();
    _musicShuffleNextUid = '';
    final removingCurrent = index == musicQueueIndex;
    musicQueue.removeAt(index);
    if (musicQueue.isEmpty) {
      musicQueueIndex = -1;
      currentTrack = null;
      musicPosition = Duration.zero;
      musicDuration = Duration.zero;
      musicPositionNotifier.value = Duration.zero;
      musicDurationNotifier.value = Duration.zero;
      _musicPlayGen++;
      _musicPlayWatchdog?.cancel();
      musicPlayer.stop();
    } else if (removingCurrent) {
      final nextIdx = index.clamp(0, musicQueue.length - 1);
      playMusicTrack(musicQueue[nextIdx]);
    } else if (index < musicQueueIndex) {
      musicQueueIndex--;
    }
    notifyListeners();
  }

  void reorderMusicQueue(int oldIndex, int newIndex) {
    if (oldIndex < 0 || oldIndex >= musicQueue.length) return;
    if (newIndex < 0 || newIndex >= musicQueue.length) return;
    if (oldIndex == newIndex) return;
    invalidateMusicPrefetch();
    _musicShuffleNextUid = '';
    final activeUid = currentTrack?.uid;
    final moved = musicQueue.removeAt(oldIndex);
    musicQueue.insert(newIndex, moved);
    if (activeUid != null) {
      musicQueueIndex = musicQueue.indexWhere((t) => t.uid == activeUid);
    }
    notifyListeners();
  }

  void clearMusicQueue() {
    invalidateMusicPrefetch();
    _musicShuffleNextUid = '';
    musicQueue.clear();
    musicQueueIndex = -1;
    musicSessionNeedsLoad = false;
    musicPendingResume = Duration.zero;
    currentTrack = null;
    musicPosition = Duration.zero;
    musicDuration = Duration.zero;
    musicPositionNotifier.value = Duration.zero;
    musicDurationNotifier.value = Duration.zero;
    musicNowPlayingOpen = false;
    _musicPlayGen++;
    _musicPlayWatchdog?.cancel();
    musicPlayer.stop();
    unawaited(saveMusicPlaybackSession(force: true));
    notifyListeners();
  }

  void playTrackNextInQueue(MusicTrack track) {
    final existingIdx = musicQueue.indexWhere((t) => t.uid == track.uid);
    if (existingIdx == musicQueueIndex) return;
    invalidateMusicPrefetch();
    _musicShuffleNextUid = '';
    if (existingIdx >= 0) {
      musicQueue.removeAt(existingIdx);
      if (existingIdx < musicQueueIndex) musicQueueIndex--;
    }
    final insertAt = (musicQueueIndex + 1).clamp(0, musicQueue.length);
    musicQueue.insert(insertAt, track);
    notifyListeners();
    showToast('已将「${track.title}」设为下一首播放');
  }

  Future<void> setMusicVolume(double v, {bool persist = false}) async {
    final clamped = v.clamp(0.0, 1.0).toDouble();
    musicVolume = clamped;
    musicMuted = clamped <= 0.001;
    unawaited(musicPlayer.setVolume(effectiveMusicVolume * 100.0).catchError((_) {}));
    if (persist && (settings.musicVolume - clamped).abs() > 0.005) {
      await updateSettings(settings.copyWith(musicVolume: clamped));
    } else {
      notifyListeners();
    }
  }

  void toggleMusicMute() {
    if (musicMuted || musicVolume <= 0.001) {
      musicMuted = false;
      if (musicVolume <= 0.01) {
        musicVolume = 0.5;
      }
    } else {
      musicMuted = true;
    }
    unawaited(musicPlayer.setVolume(effectiveMusicVolume * 100.0).catchError((_) {}));
    notifyListeners();
  }

  void openMusicAlbum(MusicTrack track) {
    final album = track.album.trim();
    if (album.isEmpty) return;
    pendingAlbumTrack = track;
    musicAlbumTrigger++;
    musicNowPlayingOpen = false;
    activeTab = NavTab.music;
    musicSubTab = 0;
    notifyListeners();
  }

  Future<List<MusicTrack>> fetchAlbumTracks(MusicTrack track) async {
    final album = track.album.trim();
    if (core == null || album.isEmpty) return [track];
    final normAlbum = album.toLowerCase();
    final query = track.artist.trim().isNotEmpty ? '$album ${track.artist.trim()}' : album;
    try {
      final res = await core!.invoke('music.search', {'query': query}) as Map<String, dynamic>;
      var all = ((res['tracks'] as List?) ?? const [])
          .map((e) => MusicTrack.fromJson(Map<String, dynamic>.from(e as Map)))
          .toList();
      if (all.isEmpty && query != album) {
        final fallback = await core!.invoke('music.search', {'query': album}) as Map<String, dynamic>;
        all = ((fallback['tracks'] as List?) ?? const [])
            .map((e) => MusicTrack.fromJson(Map<String, dynamic>.from(e as Map)))
            .toList();
      }
      final exact = all.where((t) => t.album.trim().toLowerCase() == normAlbum).toList();
      final partial = exact.isNotEmpty
          ? exact
          : all.where((t) => t.album.trim().toLowerCase().contains(normAlbum) || normAlbum.contains(t.album.trim().toLowerCase())).toList();
      final picked = partial.isNotEmpty ? partial : all;
      final seen = <String>{};
      final out = <MusicTrack>[];
      void addUnique(MusicTrack item) {
        final k = '${item.title.trim().toLowerCase()}|${item.artist.trim().toLowerCase()}';
        if (seen.add(k)) out.add(item);
      }
      for (final t in picked) {
        addUnique(t);
      }
      if (!out.any((t) => t.uid == track.uid)) {
        addUnique(track);
      }
      return out.isNotEmpty ? out : [track];
    } catch (_) {
      return [track];
    }
  }

  void jumpToMusicSearch(String keyword) {
    final q = keyword.trim();
    if (q.isEmpty) return;
    musicSearchQuery = q;
    musicSearchTrigger++;
    musicNowPlayingOpen = false;
    activeTab = NavTab.music;
    musicSubTab = 0;
    notifyListeners();
    unawaited(searchMusic(q));
  }

  Future<void> playNextMusic() async {
    if (musicQueue.isEmpty) return;
    final picked = pickNextMusicIndex(create: true);
    final nextIdx = (picked >= 0 && picked < musicQueue.length)
        ? picked
        : (musicQueueIndex + 1) % musicQueue.length;
    // 随机模式下预定的下一首已被消费，下一次重新随机
    if (settings.musicPlayMode == 'shuffle') _musicShuffleNextUid = '';
    await playMusicTrack(musicQueue[nextIdx]);
  }

  Future<void> playPrevMusic() async {
    if (musicQueue.isEmpty) return;
    _musicShuffleNextUid = '';
    final prevIdx =
        (musicQueueIndex - 1 + musicQueue.length) % musicQueue.length;
    await playMusicTrack(musicQueue[prevIdx]);
  }

  bool isMusicFavorited(MusicTrack t) =>
      musicFavorites.any((x) => x.canonicalKey == t.canonicalKey);

  Future<void> toggleMusicFavorite(MusicTrack t) async {
    if (core == null) return;
    final res = await core!.invoke(
      'music.favorite_toggle',
      t.toJson(),
    ) as Map<String, dynamic>;
    await refreshSnapshot();
    showToast(res['favorited'] == true ? '已收藏到音乐典藏' : '已移出音乐典藏');
  }

  List<MusicPlaylist> _parseLocalPlaylistsPayload(dynamic raw) {
    if (raw is! List) return musicLocalPlaylists;
    return raw
        .whereType<Map>()
        .map((e) => MusicPlaylist.fromJson(Map<String, dynamic>.from(e)))
        .toList();
  }

  Future<void> refreshLocalMusicPlaylists() async {
    if (core == null) return;
    try {
      final res = await core!.invoke('music.local_playlists') as Map<String, dynamic>;
      musicLocalPlaylists = _parseLocalPlaylistsPayload(res['playlists']);
      notifyListeners();
    } catch (_) {}
  }

  Future<MusicPlaylist?> createLocalMusicPlaylist(
    String name, {
    MusicTrack? initialTrack,
  }) async {
    final trimmed = name.trim();
    if (core == null || trimmed.isEmpty) return null;
    try {
      final res = await core!.invoke('music.create_playlist', {
        'name': trimmed,
        if (initialTrack != null) 'track': initialTrack.toJson(),
      }) as Map<String, dynamic>;
      musicLocalPlaylists = _parseLocalPlaylistsPayload(res['playlists']);
      notifyListeners();
      final created = res['playlist'] is Map
          ? MusicPlaylist.fromJson(Map<String, dynamic>.from(res['playlist'] as Map))
          : musicLocalPlaylists.firstOrNull;
      showToast(initialTrack != null ? '已创建「$trimmed」并加入歌曲' : '已创建本机歌单「$trimmed」');
      return created;
    } catch (e) {
      showToast('创建歌单失败：$e');
      return null;
    }
  }

  Future<bool> renameLocalMusicPlaylist(String id, String name) async {
    final trimmed = name.trim();
    if (core == null || id.isEmpty || trimmed.isEmpty) return false;
    try {
      final res = await core!.invoke('music.rename_playlist', {
        'id': id,
        'name': trimmed,
      }) as Map<String, dynamic>;
      musicLocalPlaylists = _parseLocalPlaylistsPayload(res['playlists']);
      notifyListeners();
      showToast('歌单已重命名为「$trimmed」');
      return true;
    } catch (e) {
      showToast('重命名歌单失败：$e');
      return false;
    }
  }

  Future<bool> deleteLocalMusicPlaylist(String id) async {
    if (core == null || id.isEmpty) return false;
    try {
      final res = await core!.invoke('music.delete_playlist', {'id': id}) as Map<String, dynamic>;
      musicLocalPlaylists = _parseLocalPlaylistsPayload(res['playlists']);
      notifyListeners();
      showToast('已删除本机歌单');
      return true;
    } catch (e) {
      showToast('删除歌单失败：$e');
      return false;
    }
  }

  Future<({int added, int skipped, MusicPlaylist? playlist})?> cloneMusicPlaylistToLocal(
    String name,
    List<MusicTrack> tracks,
  ) async {
    if (core == null) return null;
    final trimmed = name.trim().isEmpty ? '克隆歌单' : name.trim();
    try {
      final res = await core!.invoke('music.clone_playlist', {
        'name': trimmed,
        'tracks': tracks.map((t) => t.toJson()).toList(),
      }) as Map<String, dynamic>;
      musicLocalPlaylists = _parseLocalPlaylistsPayload(res['playlists']);
      notifyListeners();
      final added = (res['added'] as num?)?.toInt() ?? 0;
      final skipped = (res['skipped'] as num?)?.toInt() ?? 0;
      final merged = res['merged'] == true;
      final pl = res['playlist'] is Map
          ? MusicPlaylist.fromJson(Map<String, dynamic>.from(res['playlist'] as Map))
          : null;
      if (merged) {
        showToast(added > 0 ? '已合并到本机歌单「$trimmed」（新增 $added 首）' : '本机歌单「$trimmed」已包含全部歌曲');
      } else {
        showToast('已克隆到本机歌单「$trimmed」（共 $added 首）');
      }
      return (added: added, skipped: skipped, playlist: pl);
    } catch (e) {
      showToast('克隆歌单失败：$e');
      return null;
    }
  }

  Future<bool> addTrackToLocalPlaylist(String playlistId, MusicTrack track) async {
    if (core == null || playlistId.isEmpty) return false;
    try {
      final res = await core!.invoke('music.add_track_to_playlist', {
        'playlistId': playlistId,
        'track': track.toJson(),
      }) as Map<String, dynamic>;
      musicLocalPlaylists = _parseLocalPlaylistsPayload(res['playlists']);
      notifyListeners();
      final added = res['added'] == true;
      showToast(added ? '已收藏到本机歌单' : '歌曲已在该本机歌单中');
      return added;
    } catch (e) {
      showToast('加入歌单失败：$e');
      return false;
    }
  }

  Future<bool> removeTrackFromLocalPlaylist(String playlistId, String trackId) async {
    if (core == null || playlistId.isEmpty || trackId.isEmpty) return false;
    try {
      final res = await core!.invoke('music.remove_track_from_playlist', {
        'playlistId': playlistId,
        'trackId': trackId,
      }) as Map<String, dynamic>;
      musicLocalPlaylists = _parseLocalPlaylistsPayload(res['playlists']);
      notifyListeners();
      showToast('已从此歌单移除');
      return true;
    } catch (e) {
      showToast('移除歌曲失败：$e');
      return false;
    }
  }

  Future<void> addNavidromeNas({
    required String name,
    required String serverUrl,
    required String username,
    required String password,
  }) async {
    await addPersonalNas(
      kind: 'navidrome',
      name: name,
      serverUrl: serverUrl,
      username: username,
      password: password,
    );
  }

  Future<bool> addPersonalNas({
    required String kind,
    required String name,
    required String serverUrl,
    required String username,
    required String password,
  }) async {
    if (core == null) return false;
    final kindLabel = switch (kind) {
      'emby' => 'Emby',
      'jellyfin' => 'Jellyfin',
      'fnos' => '飞牛音乐 fnOS',
      _ => 'Navidrome',
    };
    try {
      await core!.invoke('music.add_nas', {
        'name': name.trim().isEmpty ? kindLabel : name.trim(),
        'config': {
          'kind': kind,
          'serverUrl': serverUrl.trim(),
          'username': username.trim(),
          'password': password,
        },
      });
      await refreshSnapshot();
      musicHubLoaded = false;
      showToast('已添加 $kindLabel 个人曲库');
      return true;
    } catch (e) {
      showToast('添加 NAS 失败：$e');
      return false;
    }
  }

  Future<Map<String, dynamic>?> testPersonalNas({
    required String kind,
    required String serverUrl,
    required String username,
    required String password,
  }) async {
    if (core == null) return null;
    try {
      final res = await core!.invoke('music.test_nas', {
        'config': {
          'kind': kind,
          'serverUrl': serverUrl.trim(),
          'username': username.trim(),
          'password': password,
        },
      }) as Map<String, dynamic>;
      return res;
    } catch (e) {
      showToast('连接测试失败：$e');
      return null;
    }
  }

  Future<List<MusicTrack>> fetchNasTracks(String sourceId) async {
    if (core == null) return const [];
    try {
      final res = await core!.invoke('music.nas_tracks', {
        'id': sourceId,
      }) as Map<String, dynamic>;
      return ((res['tracks'] as List?) ?? const [])
          .map((e) => MusicTrack.fromJson(Map<String, dynamic>.from(e as Map)))
          .toList();
    } catch (e) {
      showToast('拉取 NAS 曲库失败：$e');
      return const [];
    }
  }

  Future<bool> importMusicScript(
    String script, {
    String protocol = 'auto',
  }) async {
    if (core == null || script.trim().isEmpty) return false;
    final proto = protocol == 'auto'
        ? ((script.contains('globalThis.lx') || script.contains('lx.on'))
              ? 'lx'
              : 'musicfree')
        : protocol;
    try {
      await core!.invoke('music.import_script', {
        'script': script,
        'protocol': proto,
      });
      await refreshSnapshot();
      musicHubLoaded = false;
      showToast('已导入 ${proto == "lx" ? "洛雪" : "MusicFree"} 音乐脚本');
      return true;
    } catch (e) {
      showToast('导入脚本失败：$e');
      return false;
    }
  }

  // ==================== 下一首预解析（剩余 60 秒） ====================

  /// 下一首将要播放的索引。随机模式下 [create] 会当场随机选定并记住（uid 记在 [_musicShuffleNextUid]），
  /// 保证预解析的目标和随后 [playNextMusic] 真正播放的是同一首。
  int pickNextMusicIndex({bool create = false}) {
    if (musicQueue.isEmpty) return -1;
    if (musicQueue.length == 1) return 0;
    if (settings.musicPlayMode != 'shuffle') {
      return (musicQueueIndex + 1) % musicQueue.length;
    }
    if (_musicShuffleNextUid.isNotEmpty) {
      final idx = musicQueue.indexWhere((t) => t.uid == _musicShuffleNextUid);
      if (idx >= 0 && idx != musicQueueIndex) return idx;
      _musicShuffleNextUid = '';
    }
    if (!create) return -1;
    final candidates = <int>[];
    for (var i = 0; i < musicQueue.length; i++) {
      if (i != musicQueueIndex) candidates.add(i);
    }
    if (candidates.isEmpty) return -1;
    final pick = candidates[math.Random().nextInt(candidates.length)];
    _musicShuffleNextUid = musicQueue[pick].uid;
    return pick;
  }

  /// 作废进行中/已到手的下一首预解析（切歌 / 换源 / 换音质 / 改队列）。
  void invalidateMusicPrefetch() {
    _musicPrefetchGen++;
    _musicPrefetchingUid = '';
    _musicPrefetchUid = '';
    _musicPrefetchRes = null;
    _musicPrefetchFailedUid = '';
  }

  /// 播放位置流每 ~200ms 调用一次：剩余 60 秒内把下一首解析好（只解析不下载）。
  void _maybePrefetchNextMusic(Duration pos) {
    if (core == null || currentTrack == null || !musicPlaying) return;
    if (settings.musicPlayMode == 'single' || musicQueue.length <= 1) return;
    if (musicDuration <= Duration.zero) return;
    final rem = musicDuration - pos;
    if (rem <= const Duration(seconds: 1) ||
        rem > const Duration(seconds: 60)) {
      return;
    }
    final nextIdx = pickNextMusicIndex(create: true);
    if (nextIdx < 0 || nextIdx >= musicQueue.length) return;
    final next = musicQueue[nextIdx];
    if (_musicPrefetchUid == next.uid) return;
    if (_musicPrefetchingUid == next.uid) return;
    // 同一首失败过一次就不再重试，避免 60 秒里反复请求音源
    if (_musicPrefetchFailedUid == next.uid) return;
    final nowMs = DateTime.now().millisecondsSinceEpoch;
    if (nowMs - _musicPrefetchCheckMs < 1500) return;
    _musicPrefetchCheckMs = nowMs;
    _musicPrefetchingUid = next.uid;
    final gen = ++_musicPrefetchGen;
    core!.invoke('music.resolve', {
      'pluginId': next.pluginId,
      'track': next.toJson(),
      'quality': settings.musicPreferredQuality,
    }).then<void>((raw) {
      if (gen != _musicPrefetchGen) return;
      _musicPrefetchingUid = '';
      if (raw is Map) {
        final res = Map<String, dynamic>.from(raw);
        final url = (res['proxiedUrl'] ?? res['url'] ?? '').toString();
        if (url.isNotEmpty) {
          _musicPrefetchUid = next.uid;
          _musicPrefetchRes = res;
          return;
        }
      }
      _musicPrefetchFailedUid = next.uid;
    }).catchError((_) {
      if (gen != _musicPrefetchGen) return;
      _musicPrefetchingUid = '';
      _musicPrefetchFailedUid = next.uid;
    });
  }
}
