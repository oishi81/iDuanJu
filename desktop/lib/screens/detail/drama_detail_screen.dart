part of '../detail_actor_screens.dart';

/// 42:58 Cinema Detail Page matching Direction 1 Obsidian Doodle & STV/Views/DramaDetailView.swift.
class DramaDetailScreen extends StatefulWidget {
  final AppController ctrl;
  final MediaDetail? initialDetail;
  const DramaDetailScreen({super.key, required this.ctrl, this.initialDetail});

  @override
  State<DramaDetailScreen> createState() => _DramaDetailScreenState();
}

class _DramaDetailScreenState extends State<DramaDetailScreen> {
  int _selectedLine = 0;
  int _selectedGroup = 0;
  static const int _groupSize = 30;
  MediaDetail? _retainedDetail;
  String? _lastDetailSid;
  final ScrollController _rightScrollCtrl = ScrollController();

  @override
  void initState() {
    super.initState();
    _retainedDetail = widget.ctrl.inspectingDetail ?? widget.initialDetail;
    _lastDetailSid = _retainedDetail?.sid;
    _rightScrollCtrl.addListener(_onRightScroll);
  }

  @override
  void dispose() {
    _rightScrollCtrl.removeListener(_onRightScroll);
    _rightScrollCtrl.dispose();
    super.dispose();
  }

  void _onRightScroll() {
    if (!_rightScrollCtrl.hasClients) return;
    final pos = _rightScrollCtrl.position;
    if (pos.maxScrollExtent <= 0) return;
    if (pos.pixels >= pos.maxScrollExtent - 420) {
      final ctrl = widget.ctrl;
      final d = ctrl.inspectingDetail;
      if (d != null && d.nestedHasMore && !ctrl.loadingDetailMore && ctrl.detailMoreError == null) {
        ctrl.loadMoreDetailNested();
      }
    }
  }

  @override
  void didUpdateWidget(covariant DramaDetailScreen oldWidget) {
    super.didUpdateWidget(oldWidget);
    final live = widget.ctrl.inspectingDetail ?? widget.initialDetail;
    if (live != null) _retainedDetail = live;
  }

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final ctrl = widget.ctrl;
    final liveDetail = ctrl.inspectingDetail;
    if (liveDetail != null) _retainedDetail = liveDetail;
    final detail = liveDetail ?? widget.initialDetail ?? _retainedDetail;
    if (detail == null) return const SizedBox.shrink();
    if (_lastDetailSid != detail.sid) {
      final hadPrev = _lastDetailSid != null;
      _lastDetailSid = detail.sid;
      if (hadPrev) {
        _selectedLine = 0;
        _selectedGroup = 0;
        WidgetsBinding.instance.addPostFrameCallback((_) {
          if (mounted && _rightScrollCtrl.hasClients) {
            _rightScrollCtrl.jumpTo(0);
          }
        });
      }
    }

    final lines = detail.lines;
    final safeLine = _selectedLine < lines.length ? _selectedLine : 0;
    final eps = lines.isNotEmpty ? lines[safeLine].episodes : const <EpisodeItem>[];
    final groupCount = eps.isEmpty ? 0 : ((eps.length + _groupSize - 1) ~/ _groupSize);
    final safeGroup = _selectedGroup < groupCount ? _selectedGroup : 0;
    final startIdx = safeGroup * _groupSize;
    final endIdx = (startIdx + _groupSize).clamp(0, eps.length);
    final historyItem = ctrl.history.where((h) => h.sid == detail.sid).firstOrNull;
    final isFav = ctrl.isFavorited(detail.sid);

    return Container(
      color: c.bg,
      child: Stack(
        fit: StackFit.expand,
        children: [
          // Diffused full-bleed ambient poster aura (downsampled 160px + RepaintBoundary)
          if (detail.cover.isNotEmpty)
            Positioned(
              top: 0,
              left: 0,
              right: 0,
              height: 460,
              child: RepaintBoundary(
                child: ImageFiltered(
                  imageFilter: ImageFilter.blur(sigmaX: 16, sigmaY: 16),
                  child: Opacity(
                    opacity: c.dark ? 0.24 : 0.14,
                    child: Image.network(
                      detail.cover,
                      cacheWidth: 160,
                      fit: BoxFit.cover,
                      filterQuality: FilterQuality.low,
                      gaplessPlayback: true,
                      errorBuilder: (_, _, _) => const SizedBox.shrink(),
                    ),
                  ),
                ),
              ),
            ),
          Positioned.fill(
            child: DecoratedBox(
              decoration: BoxDecoration(
                gradient: LinearGradient(
                  begin: Alignment.topCenter,
                  end: Alignment.bottomCenter,
                  colors: [c.bg.withValues(alpha: 0.45), c.bg.withValues(alpha: 0.92), c.bg],
                  stops: const [0.0, 0.48, 0.78],
                ),
              ),
            ),
          ),

          // Main 42:58 Split Layout
          Padding(
            padding: const EdgeInsets.fromLTRB(92, 64, 36, 28),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                // Top Back Bar
                Row(
                  children: [
                    YMControlSurface(
                      radius: 999,
                      height: 36,
                      padding: const EdgeInsets.symmetric(horizontal: 14),
                      onTap: ctrl.closeOverlays,
                      child: Row(
                        mainAxisSize: MainAxisSize.min,
                        children: [
                          Icon(Icons.arrow_back_rounded, size: 16, color: c.text),
                          const SizedBox(width: 6),
                          Text(
                            '返回',
                            style: TextStyle(color: c.text, fontSize: 13, fontWeight: FontWeight.w600),
                          ),
                        ],
                      ),
                    ),
                    const SizedBox(width: 12),
                    if (ctrl.loadingDetail) const YMCrayonWave(active: true, width: 20, height: 10),
                    const Spacer(),
                    if (detail.episodeLabel.isNotEmpty)
                      Text(
                        detail.episodeLabel,
                        style: TextStyle(
                          color: c.secondary,
                          fontSize: 12.5,
                          fontFamily: IdjFonts.mono,
                          fontFamilyFallback: IdjFonts.monoFallback,
                        ),
                      ),
                  ],
                ),
                const SizedBox(height: 22),

                // 42:58 Body
                Expanded(
                  child: Row(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      // Left 42% Sticky Poster + Play CTA + Stats
                      SizedBox(
                        width: 310,
                        child: SingleChildScrollView(
                          child: Column(
                            crossAxisAlignment: CrossAxisAlignment.start,
                            children: [
                              AspectRatio(
                                aspectRatio: 2 / 3,
                                child: ClipRRect(
                                  borderRadius: BorderRadius.circular(18),
                                  child: detail.cover.isNotEmpty
                                      ? Image.network(
                                          detail.cover,
                                          cacheWidth: (310 * MediaQuery.devicePixelRatioOf(context)).round(),
                                          fit: BoxFit.cover,
                                          gaplessPlayback: true,
                                          errorBuilder: (_, _, _) => Container(color: c.surface),
                                        )
                                      : Container(
                                          color: c.surface,
                                          alignment: Alignment.center,
                                          child: Icon(Icons.movie_outlined, color: c.tertiary, size: 42),
                                        ),
                                ),
                              ),
                              const SizedBox(height: 18),
                              Row(
                                children: [
                                  if (detail.blocks.isEmpty && detail.nestedItems.isEmpty) ...[
                                    Expanded(
                                      child: MouseRegion(
                                        cursor: SystemMouseCursors.click,
                                        child: Builder(
                                          builder: (_) {
                                            final nowSec = DateTime.now().millisecondsSinceEpoch ~/ 1000;
                                            final isUpcoming = eps.isEmpty &&
                                                (detail.releaseTime > nowSec ||
                                                    detail.episodeLabel.contains('预约') ||
                                                    detail.episodeLabel.contains('暂未上线'));
                                            String? releaseHint;
                                            if (detail.releaseTime > 0) {
                                              final dt = DateTime.fromMillisecondsSinceEpoch(detail.releaseTime * 1000);
                                              releaseHint = '预计 ${dt.month} 月 ${dt.day} 日上线';
                                            } else {
                                              final m = RegExp(r'(20\d{2})-(\d{1,2})-(\d{1,2})').firstMatch(detail.episodeLabel);
                                              if (m != null) releaseHint = '预计 ${int.parse(m.group(2)!)} 月 ${int.parse(m.group(3)!)} 日上线';
                                            }
                                            if (isUpcoming) {
                                              final label = isFav
                                                  ? (releaseHint != null ? '已预约 · $releaseHint' : '已预约（已同步书架）')
                                                  : (releaseHint != null ? '预约 · $releaseHint' : '预约上线');
                                              return GestureDetector(
                                                onTap: () => ctrl.toggleFavorite(detail),
                                                child: Container(
                                                  height: 46,
                                                  decoration: BoxDecoration(
                                                    color: isFav ? c.accentSoft : c.accent,
                                                    borderRadius: BorderRadius.circular(999),
                                                    border: isFav ? Border.all(color: c.accent.withValues(alpha: 0.42)) : null,
                                                  ),
                                                  alignment: Alignment.center,
                                                  child: Row(
                                                    mainAxisAlignment: MainAxisAlignment.center,
                                                    children: [
                                                      Icon(
                                                        isFav ? Icons.notifications_active_rounded : Icons.notifications_none_rounded,
                                                        color: isFav ? c.accent : c.onAccent,
                                                        size: 19,
                                                      ),
                                                      const SizedBox(width: 6),
                                                      Flexible(
                                                        child: Text(
                                                          label,
                                                          maxLines: 1,
                                                          overflow: TextOverflow.ellipsis,
                                                          style: TextStyle(
                                                            color: isFav ? c.accent : c.onAccent,
                                                            fontSize: 14,
                                                            fontWeight: FontWeight.w800,
                                                          ),
                                                        ),
                                                      ),
                                                    ],
                                                  ),
                                                ),
                                              );
                                            }
                                            return GestureDetector(
                                              onTap: eps.isEmpty
                                                  ? null
                                                  : () => ctrl.playFromDetail(
                                                      detail,
                                                      lineIndex: safeLine,
                                                      episodeIndex: historyItem?.epIndex ?? 0,
                                                    ),
                                              child: ClipRRect(
                                                borderRadius: BorderRadius.circular(999),
                                                child: Container(
                                                  height: 46,
                                                  color: eps.isEmpty ? c.surface : c.text,
                                                  child: Stack(
                                                    alignment: Alignment.center,
                                                    children: [
                                                      Row(
                                                        mainAxisAlignment: MainAxisAlignment.center,
                                                        children: [
                                                          Icon(
                                                            Icons.play_arrow_rounded,
                                                            color: eps.isEmpty ? c.tertiary : c.bg,
                                                            size: 22,
                                                          ),
                                                          const SizedBox(width: 6),
                                                          Text(
                                                            historyItem != null
                                                                ? '继续第 ${historyItem.ep} 集'
                                                                : (eps.isEmpty ? '正在获取分集…' : '立即播放'),
                                                            style: TextStyle(
                                                              color: eps.isEmpty ? c.tertiary : c.bg,
                                                              fontSize: 14.5,
                                                              fontWeight: FontWeight.w800,
                                                            ),
                                                          ),
                                                        ],
                                                      ),
                                                      if (historyItem != null && historyItem.ratio > 0)
                                                        Positioned(
                                                          left: 0,
                                                          right: 0,
                                                          bottom: 0,
                                                          height: 3.5,
                                                          child: FractionallySizedBox(
                                                            alignment: Alignment.centerLeft,
                                                            widthFactor: historyItem.ratio.clamp(0.08, 1.0),
                                                            child: Container(color: c.accent),
                                                          ),
                                                        ),
                                                    ],
                                                  ),
                                                ),
                                              ),
                                            );
                                          },
                                        ),
                                      ),
                                    ),
                                    const SizedBox(width: 10),
                                  ],
                                  YMControlSurface(
                                    circle: true,
                                    width: 46,
                                    height: 46,
                                    tooltip: isFav ? '取消收藏' : '加入收藏',
                                    onTap: () => ctrl.toggleFavorite(detail),
                                    child: Icon(
                                      isFav ? Icons.favorite_rounded : Icons.favorite_border_rounded,
                                      color: isFav ? c.favorite : c.text,
                                      size: 20,
                                    ),
                                  ),
                                  if (ctrl.switchableSourcesFor(detail.pluginId).isNotEmpty) ...[
                                    const SizedBox(width: 10),
                                    YMControlSurface(
                                      circle: true,
                                      width: 46,
                                      height: 46,
                                      tooltip: '换源（搜索其他片源同名剧集）',
                                      onTap: () => showDialog<void>(
                                        context: context,
                                        builder: (_) => _SwitchSourceDialog(ctrl: ctrl, detail: detail),
                                      ),
                                      child: Icon(Icons.swap_horiz_rounded, color: c.text, size: 20),
                                    ),
                                  ],
                                ],
                              ),
                              const SizedBox(height: 16),
                              // Inline Metrics Row
                              Wrap(
                                spacing: 22,
                                runSpacing: 10,
                                children: [
                                  if (detail.rating > 0)
                                    _StatBadge(
                                      label: '评分',
                                      value: detail.rating.toStringAsFixed(1),
                                      valueColor: c.accentWarm,
                                    ),
                                  if (detail.hotText.isNotEmpty)
                                    _StatBadge(label: '热度', value: formatCnCount(detail.hotText), valueColor: c.accent),
                                  if (detail.totalEps > 0)
                                    _StatBadge(label: '集数', value: '${detail.totalEps} 集', valueColor: c.text),
                                  if (detail.favoriteCount > 0)
                                    _StatBadge(
                                      label: '追剧',
                                      value: formatCnCount('${detail.favoriteCount}'),
                                      valueColor: c.text,
                                    ),
                                ],
                              ),
                            ],
                          ),
                        ),
                      ),
                      const SizedBox(width: 36),

                      // Right 58% Scrollable Metadata, Cast, Seasons & Episode Matrix
                      Expanded(
                        child: ListView(
                          controller: _rightScrollCtrl,
                          padding: const EdgeInsets.only(bottom: 72),
                          children: [
                            Row(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Expanded(
                                  child: Text(
                                    detail.title,
                                    style: TextStyle(
                                      color: c.text,
                                      fontSize: 30,
                                      fontWeight: FontWeight.w800,
                                      letterSpacing: -0.5,
                                    ),
                                  ),
                                ),
                                const SizedBox(width: 12),
                                if (ctrl.switchableSourcesFor(detail.pluginId).isNotEmpty) ...[
                                  YMControlSurface(
                                    radius: 999,
                                    height: 32,
                                    padding: const EdgeInsets.symmetric(horizontal: 12),
                                    tooltip: '切换到其他已启用片源的同名剧集',
                                    onTap: () => showDialog<void>(
                                      context: context,
                                      builder: (_) => _SwitchSourceDialog(ctrl: ctrl, detail: detail),
                                    ),
                                    child: Row(
                                      mainAxisSize: MainAxisSize.min,
                                      children: [
                                        Icon(Icons.swap_horiz_rounded, size: 14, color: c.accent),
                                        const SizedBox(width: 4),
                                        Text(
                                          '换源',
                                          style: TextStyle(color: c.text, fontSize: 12, fontWeight: FontWeight.w600),
                                        ),
                                      ],
                                    ),
                                  ),
                                  const SizedBox(width: 8),
                                ],
                                YMControlSurface(
                                  radius: 999,
                                  height: 32,
                                  padding: const EdgeInsets.symmetric(horizontal: 12),
                                  tooltip: '搜索同名/同系列剧集',
                                  onTap: () => ctrl.openSearch(
                                    SeasonParser.baseTitle(detail.title),
                                    pluginId: detail.pluginId,
                                  ),
                                  child: Row(
                                    mainAxisSize: MainAxisSize.min,
                                    children: [
                                      Icon(Icons.search_rounded, size: 14, color: c.accent),
                                      const SizedBox(width: 4),
                                      Text(
                                        '搜全系列',
                                        style: TextStyle(color: c.text, fontSize: 12, fontWeight: FontWeight.w600),
                                      ),
                                    ],
                                  ),
                                ),
                              ],
                            ),
                            if (detail.tags.isNotEmpty || (detail.author != null && detail.author!.isNotEmpty)) ...[
                              const SizedBox(height: 10),
                              Wrap(
                                spacing: 8,
                                runSpacing: 6,
                                children: [
                                  if (detail.author != null && detail.author!.isNotEmpty)
                                    Text(
                                      detail.author!,
                                      style: TextStyle(color: c.accent, fontSize: 13, fontWeight: FontWeight.w700),
                                    ),
                                  ...detail.tags.map(
                                    (t) => InkWell(
                                      borderRadius: BorderRadius.circular(6),
                                      onTap: () => ctrl.openSearch(t, pluginId: detail.pluginId),
                                      child: Padding(
                                        padding: const EdgeInsets.symmetric(horizontal: 4, vertical: 2),
                                        child: Text('#$t', style: TextStyle(color: c.secondary, fontSize: 13)),
                                      ),
                                    ),
                                  ),
                                ],
                              ),
                            ],
                            if (detail.nestedItems.isNotEmpty) ...[
                              const SizedBox(height: 18),
                              _RichNestedListSection(detail: detail, ctrl: ctrl),
                              _RichNestedListSection(items: detail.nestedItems, ctrl: ctrl),
                            ] else if (detail.blocks.isNotEmpty) ...[
                              const SizedBox(height: 18),
                              _RichDetailBlocksSection(detail: detail, ctrl: ctrl),
                            ] else if (detail.desc.isNotEmpty) ...[
                              const SizedBox(height: 16),
                              Text(detail.desc, style: TextStyle(color: c.secondary, fontSize: 14, height: 1.72)),
                            ],
                            if (ctrl.detailError != null) ...[
                              const SizedBox(height: 16),
                              Text('详情加载异常：${ctrl.detailError}', style: TextStyle(color: c.danger, fontSize: 13)),
                            ],

                            // Multi-Season Poster Shelf (`同系列剧集 · 共 N 季`)
                            if (detail.seasons.length > 1) ...[
                              const SizedBox(height: 24),
                              Builder(
                                builder: (shelfCtx) {
                                  final sortedSeasons = SeasonParser.sorted(detail.seasons);
                                  final dpr = MediaQuery.devicePixelRatioOf(shelfCtx);
                                  final thumbCacheW = (108 * dpr).round();
                                  return Column(
                                    crossAxisAlignment: CrossAxisAlignment.start,
                                    children: [
                                      YMDoodleSectionHeader(
                                        title: '同系列剧集',
                                        note: '共 ${sortedSeasons.length} 季',
                                      ),
                                      const SizedBox(height: 12),
                                      HorizontalWheelScrollView(
                                        height: 196,
                                        arrowTopOffset: 62,
                                        child: Row(
                                          crossAxisAlignment: CrossAxisAlignment.start,
                                          children: List.generate(sortedSeasons.length, (i) {
                                            final s = sortedSeasons[i];
                                            final isCurrent = s.id == detail.id;
                                            final seasonLabel = SeasonParser.label(s, sortedSeasons) ?? '第${i + 1}季';
                                            final epPart = (s.episodeCount != null && s.episodeCount! > 0)
                                                ? '${s.episodeCount}集'
                                                : (s.remarks.isNotEmpty ? s.remarks : '');
                                            final sublabel = epPart.isNotEmpty ? '$seasonLabel · $epPart' : seasonLabel;
                                            return Padding(
                                              padding: EdgeInsets.only(right: i < sortedSeasons.length - 1 ? 14 : 0),
                                              child: MouseRegion(
                                                cursor: isCurrent ? SystemMouseCursors.basic : SystemMouseCursors.click,
                                                child: GestureDetector(
                                                  onTap: isCurrent ? null : () => ctrl.openDetail(s),
                                                  child: SizedBox(
                                                    width: 108,
                                                    child: Column(
                                                      crossAxisAlignment: CrossAxisAlignment.start,
                                                      children: [
                                                        Container(
                                                          width: 108,
                                                          height: 144,
                                                          decoration: BoxDecoration(
                                                            borderRadius: BorderRadius.circular(12),
                                                            border: Border.all(
                                                              color: isCurrent ? c.accent : c.hairline,
                                                              width: isCurrent ? 2.2 : 1.0,
                                                            ),
                                                          ),
                                                          child: ClipRRect(
                                                            borderRadius: BorderRadius.circular(10),
                                                            child: Stack(
                                                              fit: StackFit.expand,
                                                              children: [
                                                                s.cover.isNotEmpty
                                                                    ? Image.network(
                                                                        s.cover,
                                                                        cacheWidth: thumbCacheW,
                                                                        fit: BoxFit.cover,
                                                                        gaplessPlayback: true,
                                                                        errorBuilder: (_, _, _) => Container(
                                                                          color: c.surface,
                                                                          alignment: Alignment.center,
                                                                          child: Icon(
                                                                            Icons.movie_outlined,
                                                                            color: c.tertiary,
                                                                            size: 26,
                                                                          ),
                                                                        ),
                                                                      )
                                                                    : Container(
                                                                        color: c.surface,
                                                                        alignment: Alignment.center,
                                                                        child: Icon(
                                                                          Icons.movie_outlined,
                                                                          color: c.tertiary,
                                                                          size: 26,
                                                                        ),
                                                                      ),
                                                                if (isCurrent)
                                                                  Positioned(
                                                                    top: 6,
                                                                    left: 6,
                                                                    child: Container(
                                                                      padding: const EdgeInsets.symmetric(
                                                                        horizontal: 6,
                                                                        vertical: 2,
                                                                      ),
                                                                      decoration: BoxDecoration(
                                                                        color: c.accent,
                                                                        borderRadius: BorderRadius.circular(6),
                                                                      ),
                                                                      child: Text(
                                                                        '当前',
                                                                        style: TextStyle(
                                                                          color: c.onAccent,
                                                                          fontSize: 10,
                                                                          fontWeight: FontWeight.w800,
                                                                        ),
                                                                      ),
                                                                    ),
                                                                  ),
                                                              ],
                                                            ),
                                                          ),
                                                        ),
                                                        const SizedBox(height: 6),
                                                        Text(
                                                          s.title,
                                                          maxLines: 1,
                                                          overflow: TextOverflow.ellipsis,
                                                          style: TextStyle(
                                                            color: isCurrent ? c.accent : c.text,
                                                            fontSize: 12.5,
                                                            fontWeight: isCurrent ? FontWeight.w800 : FontWeight.w600,
                                                          ),
                                                        ),
                                                        const SizedBox(height: 2),
                                                        Text(
                                                          sublabel,
                                                          maxLines: 1,
                                                          overflow: TextOverflow.ellipsis,
                                                          style: TextStyle(
                                                            color: isCurrent
                                                                ? c.accent.withValues(alpha: 0.85)
                                                                : c.secondary,
                                                            fontSize: 11,
                                                          ),
                                                        ),
                                                      ],
                                                    ),
                                                  ),
                                                ),
                                              ),
                                            );
                                          }),
                                        ),
                                      ),
                                    ],
                                  );
                                },
                              ),
                            ],

                            // Clickable Cast Row (`cast`) -> ActorProfileScreen if `person` supported, else source-scoped search!
                            if (detail.cast.isNotEmpty) ...[
                              const SizedBox(height: 24),
                              YMDoodleSectionHeader(title: '主演阵容', note: '${detail.cast.length} 位'),
                              const SizedBox(height: 12),
                              HorizontalWheelScrollView(
                                height: 108,
                                arrowTopOffset: 18,
                                child: Row(
                                  children: List.generate(detail.cast.length, (i) {
                                    final actor = detail.cast[i];
                                    final canPerson = actor.id.isNotEmpty && ctrl.pluginSupportsPerson(detail.pluginId);
                                    return Padding(
                                      padding: EdgeInsets.only(right: i < detail.cast.length - 1 ? 14 : 0),
                                      child: MouseRegion(
                                        cursor: SystemMouseCursors.click,
                                        child: Tooltip(
                                          message: canPerson ? '查看演员主页' : '搜索「${actor.name}」相关作品',
                                          child: Builder(
                                            builder: (chipCtx) => GestureDetector(
                                              onTap: () {
                                                if (canPerson) {
                                                  IdjMotionOrigin.captureActor(
                                                    chipCtx,
                                                    borderRadius: 999.0,
                                                    avatarUrl: actor.avatar,
                                                    name: actor.name,
                                                  );
                                                  ctrl.openActorProfile(
                                                    detail.pluginId,
                                                    actor.id,
                                                    fallbackName: actor.name,
                                                  );
                                                } else {
                                                  ctrl.openSearch(actor.name, pluginId: detail.pluginId);
                                                }
                                              },
                                              child: SizedBox(
                                                width: 76,
                                                child: Column(
                                                  children: [
                                                    Container(
                                                      width: 60,
                                                      height: 60,
                                                      decoration: BoxDecoration(
                                                        shape: BoxShape.circle,
                                                        color: c.surface,
                                                        border: Border.all(
                                                          color: c.text.withValues(alpha: 0.22),
                                                          width: 1.5,
                                                        ),
                                                      ),
                                                      child: ClipOval(
                                                        child: actor.avatar.isNotEmpty
                                                            ? Image.network(
                                                                actor.avatar,
                                                                cacheWidth: (64 * MediaQuery.devicePixelRatioOf(context)).round(),
                                                                fit: BoxFit.cover,
                                                                gaplessPlayback: true,
                                                                errorBuilder: (_, _, _) => _AvatarInitial(actor.name),
                                                              )
                                                            : _AvatarInitial(actor.name),
                                                      ),
                                                    ),
                                                    const SizedBox(height: 6),
                                                    Text(
                                                      actor.name,
                                                      maxLines: 1,
                                                      overflow: TextOverflow.ellipsis,
                                                      style: TextStyle(
                                                        color: c.text,
                                                        fontSize: 12,
                                                        fontWeight: FontWeight.w600,
                                                      ),
                                                    ),
                                                    if (actor.role.isNotEmpty)
                                                      Text(
                                                        actor.role,
                                                        maxLines: 1,
                                                        overflow: TextOverflow.ellipsis,
                                                        style: TextStyle(color: c.tertiary, fontSize: 10.5),
                                                      ),
                                                  ],
                                                ),
                                              ),
                                            ),
                                          ),
                                        ),
                                      ),
                                    );
                                  }),
                                ),
                              ),
                            ] else if (detail.actors.isNotEmpty) ...[
                              const SizedBox(height: 22),
                              YMDoodleSectionHeader(title: '演员表', note: '点击搜作品'),
                              const SizedBox(height: 10),
                              Wrap(
                                spacing: 8,
                                runSpacing: 8,
                                children: detail.actors.take(16).map((name) {
                                  return YMControlSurface(
                                    radius: 999,
                                    padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
                                    onTap: () => ctrl.openSearch(name, pluginId: detail.pluginId),
                                    child: Text(name, style: TextStyle(color: c.text, fontSize: 12.5)),
                                  );
                                }).toList(),
                              ),
                            ],

                            // Play Lines & Grouped Episode Matrix
                            if (detail.blocks.isEmpty && detail.nestedItems.isEmpty) ...[
                              if (ctrl.loadingDetail && lines.isEmpty)
                                const YMDetailBodySkeleton()
                              else if (lines.isNotEmpty) ...[
                                const SizedBox(height: 24),
                                YMDoodleSectionHeader(title: '选集播放', note: '共 ${eps.length} 集'),
                                if (lines.length > 1) ...[
                                  const SizedBox(height: 12),
                                  Wrap(
                                    spacing: 8,
                                    runSpacing: 8,
                                    children: List.generate(lines.length, (i) {
                                      final on = i == safeLine;
                                      return YMControlSurface(
                                        radius: 999,
                                        focused: on,
                                        padding: const EdgeInsets.symmetric(horizontal: 14, vertical: 7),
                                        onTap: () => setState(() {
                                          _selectedLine = i;
                                          _selectedGroup = 0;
                                        }),
                                        child: Text(
                                          lines[i].name,
                                          style: TextStyle(
                                            color: on ? c.accent : c.secondary,
                                            fontSize: 12.5,
                                            fontWeight: on ? FontWeight.w700 : FontWeight.w500,
                                          ),
                                        ),
                                      );
                                    }),
                                  ),
                                ],
                                if (groupCount > 1) ...[
                                  const SizedBox(height: 12),
                                  HorizontalWheelScrollView(
                                    height: 34,
                                    child: Row(
                                      children: List.generate(groupCount, (g) {
                                        final lo = g * _groupSize + 1;
                                        final hi = ((g + 1) * _groupSize).clamp(1, eps.length);
                                        final on = g == safeGroup;
                                        return Padding(
                                          padding: EdgeInsets.only(right: g < groupCount - 1 ? 8 : 0),
                                          child: YMControlSurface(
                                            radius: 999,
                                            focused: on,
                                            padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
                                            onTap: () => setState(() => _selectedGroup = g),
                                            child: Text(
                                              '$lo-$hi',
                                              style: TextStyle(
                                                color: on ? c.accent : c.secondary,
                                                fontSize: 12,
                                                fontFamily: IdjFonts.mono,
                                                fontFamilyFallback: IdjFonts.monoFallback,
                                                fontWeight: on ? FontWeight.w700 : FontWeight.w500,
                                              ),
                                            ),
                                          ),
                                        );
                                      }),
                                    ),
                                  ),
                                ],
                                const SizedBox(height: 14),
                                GridView.builder(
                                  shrinkWrap: true,
                                  physics: const NeverScrollableScrollPhysics(),
                                  itemCount: endIdx - startIdx,
                                  gridDelegate: const SliverGridDelegateWithMaxCrossAxisExtent(
                                    maxCrossAxisExtent: 92,
                                    mainAxisExtent: 38,
                                    crossAxisSpacing: 8,
                                    mainAxisSpacing: 8,
                                  ),
                                  itemBuilder: (_, offset) {
                                    final idx = startIdx + offset;
                                    final ep = eps[idx];
                                    final watched = historyItem != null && historyItem.epIndex == idx;
                                    return YMControlSurface(
                                      radius: 10,
                                      focused: watched,
                                      padding: const EdgeInsets.symmetric(horizontal: 8),
                                      onTap: () => ctrl.playFromDetail(detail, lineIndex: safeLine, episodeIndex: idx),
                                      child: Center(
                                        child: Text(
                                          ep.name,
                                          maxLines: 1,
                                          overflow: TextOverflow.ellipsis,
                                          style: TextStyle(
                                            color: watched ? c.accent : c.text,
                                            fontSize: 12.5,
                                            fontWeight: watched ? FontWeight.w800 : FontWeight.w500,
                                          ),
                                        ),
                                      ),
                                    );
                                  },
                                ),
                              ],
                            ],
                          ],
                        ),
                      ),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}

class _RichNestedListSection extends StatefulWidget {
  final MediaDetail detail;
  final List<MediaItem> items;
  final AppController ctrl;

  const _RichNestedListSection({required this.detail, required this.ctrl});
  const _RichNestedListSection({required this.items, required this.ctrl});

  @override
  State<_RichNestedListSection> createState() => _RichNestedListSectionState();
}

class _RichNestedListSectionState extends State<_RichNestedListSection> {
  bool _gridMode = true;

  bool get _prefersLandscape {
    final sample = widget.detail.nestedItems.take(8).toList();
    final sample = widget.items.take(8).toList();
    final wide = sample.where((x) => x.orientation == 'landscape').length;
    return wide >= ((sample.length + 1) ~/ 2).clamp(1, 8);
  }

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final items = widget.detail.nestedItems;
    final total = widget.detail.nestedTotal > items.length ? widget.detail.nestedTotal : items.length;
    final hasMore = widget.detail.nestedHasMore;
    final badgeText = (hasMore && total > items.length)
        ? '已加载 ${items.length} / 共 $total 部'
        : '共 $total 部';
    final items = widget.items;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Text('作品列表', style: TextStyle(color: c.text, fontSize: 17, fontWeight: FontWeight.w800)),
            const SizedBox(width: 8),
            Container(
              padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 3),
              decoration: BoxDecoration(color: c.surface, borderRadius: BorderRadius.circular(999)),
              child: Text(badgeText, style: TextStyle(color: c.secondary, fontSize: 12, fontWeight: FontWeight.w600)),
              child: Text('共 ${items.length} 部', style: TextStyle(color: c.secondary, fontSize: 12, fontWeight: FontWeight.w600)),
            ),
            const Spacer(),
            YMControlSurface(
              circle: true,
              width: 34,
              height: 34,
              tooltip: _gridMode ? '切换为列表视图' : '切换为海报网格',
              onTap: () => setState(() => _gridMode = !_gridMode),
              child: Icon(_gridMode ? Icons.view_list_rounded : Icons.grid_view_rounded, color: c.secondary, size: 18),
            ),
          ],
        ),
        const SizedBox(height: 12),
        if (_gridMode)
          LayoutBuilder(
            builder: (_, constraints) {
              final isWide = _prefersLandscape;
              final cols = isWide
                  ? (constraints.maxWidth >= 820 ? 3 : 2)
                  : (constraints.maxWidth >= 820 ? 4 : 3);
              final aspect = isWide ? (16 / 9) : (3 / 4);
              return GridView.builder(
                shrinkWrap: true,
                physics: const NeverScrollableScrollPhysics(),
                itemCount: items.length,
                gridDelegate: SliverGridDelegateWithFixedCrossAxisCount(
                  crossAxisCount: cols,
                  crossAxisSpacing: 14,
                  mainAxisSpacing: 16,
                  childAspectRatio: isWide ? 1.12 : 0.56,
                ),
                itemBuilder: (_, idx) {
                  final item = items[idx];
                  final meta = item.remarks.isNotEmpty ? item.remarks : item.displayMeta;
                  final badge = meta.split('·').first.trim();
                  return MouseRegion(
                    cursor: SystemMouseCursors.click,
                    child: GestureDetector(
                      onTap: () => widget.ctrl.openDetail(item),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          AspectRatio(
                            aspectRatio: aspect,
                            child: ClipRRect(
                              borderRadius: BorderRadius.circular(12),
                              child: Stack(
                                fit: StackFit.expand,
                                children: [
                                  if (item.cover.isNotEmpty)
                                    Image.network(
                                      item.cover,
                                      cacheWidth: (240 * MediaQuery.devicePixelRatioOf(context)).round(),
                                      fit: BoxFit.cover,
                                      gaplessPlayback: true,
                                      errorBuilder: (_, _, _) => Container(color: c.surface),
                                    )
                                  else
                                    Container(color: c.surface),
                                  if (badge.isNotEmpty && badge.length <= 12)
                                    Positioned(
                                      right: 6,
                                      bottom: 6,
                                      child: Container(
                                        padding: const EdgeInsets.symmetric(horizontal: 6, vertical: 2),
                                        decoration: BoxDecoration(
                                          color: Colors.black.withValues(alpha: 0.70),
                                          borderRadius: BorderRadius.circular(6),
                                        ),
                                        child: Text(badge, style: const TextStyle(color: Colors.white, fontSize: 10.5, fontWeight: FontWeight.w700)),
                                      ),
                                    ),
                                ],
                              ),
                            ),
                          ),
                          const SizedBox(height: 6),
                          Text(
                            item.title,
                            maxLines: 2,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(color: c.text, fontSize: 13.5, fontWeight: FontWeight.w700, height: 1.3),
                          ),
                          if (meta.isNotEmpty) ...[
                            const SizedBox(height: 3),
                            Text(meta, maxLines: 1, overflow: TextOverflow.ellipsis, style: TextStyle(color: c.secondary, fontSize: 11.5)),
                          ],
                        ],
                      ),
                    ),
                  );
                },
              );
            },
          )
        else
          ...items.map((item) {
            final meta = item.remarks.isNotEmpty ? item.remarks : item.displayMeta;
            return Padding(
              padding: const EdgeInsets.only(bottom: 10),
              child: YMControlSurface(
                radius: 14,
                padding: const EdgeInsets.all(10),
                onTap: () => widget.ctrl.openDetail(item),
                child: Row(
                  children: [
                    if (item.cover.isNotEmpty) ...[
                      ClipRRect(
                        borderRadius: BorderRadius.circular(10),
                        child: Image.network(
                          item.cover,
                          width: 136,
                          height: 80,
                          cacheWidth: (136 * MediaQuery.devicePixelRatioOf(context)).round(),
                          fit: BoxFit.cover,
                          gaplessPlayback: true,
                          errorBuilder: (_, _, _) => Container(width: 136, height: 80, color: c.surface),
                        ),
                      ),
                      const SizedBox(width: 12),
                    ],
                    Expanded(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          Text(
                            item.title,
                            maxLines: 2,
                            overflow: TextOverflow.ellipsis,
                            style: TextStyle(color: c.text, fontSize: 14.5, fontWeight: FontWeight.w700),
                          ),
                          if (meta.isNotEmpty) ...[
                            const SizedBox(height: 6),
                            Text(
                              meta,
                              maxLines: 2,
                              overflow: TextOverflow.ellipsis,
                              style: TextStyle(color: c.secondary, fontSize: 12),
                            ),
                          ],
                        ],
                      ),
                    ),
                  ],
                ),
              ),
            );
          }),
        if (widget.ctrl.loadingDetailMore) ...[
          const SizedBox(height: 16),
          Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              const YMCrayonWave(active: true, width: 22, height: 10),
              const SizedBox(width: 10),
              Text('正在加载更多…', style: TextStyle(color: c.secondary, fontSize: 12.5, fontWeight: FontWeight.w600)),
            ],
          ),
        ] else if (widget.ctrl.detailMoreError != null && hasMore) ...[
          const SizedBox(height: 14),
          Center(
            child: Column(
              children: [
                Text(
                  widget.ctrl.detailMoreError!,
                  maxLines: 2,
                  overflow: TextOverflow.ellipsis,
                  style: TextStyle(color: c.danger, fontSize: 12),
                ),
                const SizedBox(height: 8),
                YMControlSurface(
                  radius: 999,
                  height: 34,
                  padding: const EdgeInsets.symmetric(horizontal: 16),
                  onTap: widget.ctrl.loadMoreDetailNested,
                  child: Row(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      Icon(Icons.refresh_rounded, size: 15, color: c.accent),
                      const SizedBox(width: 6),
                      Text('重试加载更多', style: TextStyle(color: c.text, fontSize: 12.5, fontWeight: FontWeight.w600)),
                    ],
                  ),
                ),
              ],
            ),
          ),
        ] else if (hasMore) ...[
          const SizedBox(height: 16),
          Center(
            child: YMControlSurface(
              radius: 999,
              height: 36,
              padding: const EdgeInsets.symmetric(horizontal: 18),
              onTap: widget.ctrl.loadMoreDetailNested,
              child: Row(
                mainAxisSize: MainAxisSize.min,
                children: [
                  Icon(Icons.expand_more_rounded, size: 16, color: c.accent),
                  const SizedBox(width: 4),
                  Text('加载更多', style: TextStyle(color: c.text, fontSize: 12.5, fontWeight: FontWeight.w600)),
                ],
              ),
            ),
          ),
        ] else if (items.length > 24) ...[
          const SizedBox(height: 16),
          Center(
            child: Text(
              '已加载全部 $total 部',
              style: TextStyle(color: c.secondary.withValues(alpha: 0.72), fontSize: 12),
            ),
          ),
        ],
      ],
    );
  }
}

class _RichDetailBlocksSection extends StatefulWidget {
  final MediaDetail detail;
  final AppController ctrl;

  const _RichDetailBlocksSection({required this.detail, required this.ctrl});

  @override
  State<_RichDetailBlocksSection> createState() => _RichDetailBlocksSectionState();
}

class _RichDetailBlocksSectionState extends State<_RichDetailBlocksSection> {
  String? _activePlayerId;

  List<({String key, DetailBlock? single, List<DetailBlock>? videoGroup})> _groupBlocks(List<DetailBlock> blocks) {
    final out = <({String key, DetailBlock? single, List<DetailBlock>? videoGroup})>[];
    var i = 0;
    while (i < blocks.length) {
      final blk = blocks[i];
      if (blk.type == 'video') {
        final grp = <DetailBlock>[blk];
        var j = i + 1;
        while (j < blocks.length && blocks[j].type == 'video' && blocks[j].poster == blk.poster) {
          grp.add(blocks[j]);
          j++;
        }
        out.add((key: 'vg-$i', single: null, videoGroup: grp));
        i = j;
      } else {
        out.add((key: 'b-$i', single: blk, videoGroup: null));
        i++;
      }
    }
    return out;
  }

  void _openLightbox(BuildContext context, List<String> images, String initialUrl) {
    final pages = images.isNotEmpty ? images : [initialUrl];
    final initialIndex = pages.indexOf(initialUrl).clamp(0, pages.length - 1);
    showDialog<void>(
      context: context,
      barrierColor: Colors.black.withValues(alpha: 0.90),
      builder: (ctx) => _RichGalleryLightbox(images: pages, initialIndex: initialIndex),
    );
  }

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final detail = widget.detail;
    final items = _groupBlocks(detail.blocks);
    final galleryImages = detail.blocks
        .where((b) => b.type == 'image' && (b.url?.isNotEmpty ?? false))
        .map((b) => b.url!)
        .toList();

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: items.map((entry) {
        if (entry.videoGroup != null) {
          return Padding(
            padding: const EdgeInsets.only(bottom: 16),
            child: _InlineBlockVideoPlayer(
              key: ValueKey(entry.key),
              groupId: entry.key,
              variants: entry.videoGroup!,
              fallbackPoster: detail.cover,
              activePlayerId: _activePlayerId,
              onActivate: (id) => setState(() => _activePlayerId = id),
              onFullscreen: (blk) {
                setState(() => _activePlayerId = null);
                widget.ctrl.playDirectBlockVideo(detail, blk);
              },
            ),
          );
        }
        final block = entry.single!;
        if (block.type == 'text') {
          final text = block.text ?? '';
          if (text.isEmpty) return const SizedBox.shrink();
          return Padding(
            padding: EdgeInsets.only(top: block.isHeading ? 8 : 0, bottom: 12),
            child: SelectableText(
              text,
              style: TextStyle(
                color: block.isHeading ? c.text : c.secondary,
                fontSize: block.isHeading ? 18 : 14.5,
                fontWeight: block.isHeading ? FontWeight.w800 : FontWeight.w400,
                height: block.isHeading ? 1.4 : 1.75,
              ),
            ),
          );
        }
        if (block.type == 'image') {
          final u = block.url ?? '';
          if (u.isEmpty) return const SizedBox.shrink();
          return Padding(
            padding: const EdgeInsets.only(bottom: 14),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                MouseRegion(
                  cursor: SystemMouseCursors.click,
                  child: GestureDetector(
                    onTap: () => _openLightbox(context, galleryImages, u),
                    child: ClipRRect(
                      borderRadius: BorderRadius.circular(14),
                      child: Container(
                        constraints: const BoxConstraints(maxHeight: 460),
                        width: double.infinity,
                        color: c.surface,
                        child: Image.network(
                          u,
                          cacheWidth: (720 * MediaQuery.devicePixelRatioOf(context)).round(),
                          fit: BoxFit.contain,
                          gaplessPlayback: true,
                          errorBuilder: (_, _, _) => SizedBox(
                            height: 180,
                            child: Center(child: Icon(Icons.broken_image_outlined, color: c.tertiary, size: 28)),
                          ),
                        ),
                      ),
                    ),
                  ),
                ),
                if (block.caption != null && block.caption!.isNotEmpty) ...[
                  const SizedBox(height: 6),
                  Text(block.caption!, style: TextStyle(color: c.tertiary, fontSize: 12)),
                ],
              ],
            ),
          );
        }
        if (block.type == 'audio') {
          return Padding(
            padding: const EdgeInsets.only(bottom: 14),
            child: _InlineBlockAudioPlayer(
              key: ValueKey(entry.key),
              blockId: entry.key,
              block: block,
              activePlayerId: _activePlayerId,
              onActivate: (id) => setState(() => _activePlayerId = id),
            ),
          );
        }
        return const SizedBox.shrink();
      }).toList(),
    );
  }
}

String _fmtBlockClock(Duration d) {
  final total = d.inSeconds < 0 ? 0 : d.inSeconds;
  final h = total ~/ 3600;
  final m = (total % 3600) ~/ 60;
  final s = total % 60;
  if (h > 0) return '$h:${m.toString().padLeft(2, '0')}:${s.toString().padLeft(2, '0')}';
  return '${m.toString().padLeft(2, '0')}:${s.toString().padLeft(2, '0')}';
}

class _InlineBlockVideoPlayer extends StatefulWidget {
  final String groupId;
  final List<DetailBlock> variants;
  final String fallbackPoster;
  final String? activePlayerId;
  final ValueChanged<String?> onActivate;
  final ValueChanged<DetailBlock> onFullscreen;

  const _InlineBlockVideoPlayer({
    super.key,
    required this.groupId,
    required this.variants,
    required this.fallbackPoster,
    required this.activePlayerId,
    required this.onActivate,
    required this.onFullscreen,
  });

  @override
  State<_InlineBlockVideoPlayer> createState() => _InlineBlockVideoPlayerState();
}

class _InlineBlockVideoPlayerState extends State<_InlineBlockVideoPlayer> {
  int _selectedIdx = 0;
  Player? _player;
  VideoController? _videoController;
  final List<StreamSubscription<dynamic>> _subs = [];
  bool _playing = false;
  bool _buffering = false;
  bool _muted = false;
  bool _showControls = true;
  Duration _pos = Duration.zero;
  Duration _dur = Duration.zero;

  bool get _isActive => widget.activePlayerId == widget.groupId;
  DetailBlock get _current => widget.variants[_selectedIdx.clamp(0, widget.variants.length - 1)];

  String _lineLabel(DetailBlock blk, int idx) {
    final cap = blk.caption?.trim() ?? '';
    if (cap.isNotEmpty) {
      final head = cap.split('/').first.trim();
      if (head.isNotEmpty && head.length <= 14) return head;
    }
    return '${(blk.format ?? 'mp4').toUpperCase()} ${idx + 1}';
  }

  @override
  void didUpdateWidget(covariant _InlineBlockVideoPlayer oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.activePlayerId == widget.groupId && widget.activePlayerId != widget.groupId) {
      _teardown();
    }
  }

  @override
  void dispose() {
    _teardown();
    super.dispose();
  }

  Future<void> _startPlayback() async {
    await _teardown();
    final blk = _current;
    final target = (blk.proxiedUrl?.isNotEmpty ?? false) ? blk.proxiedUrl! : (blk.url ?? '');
    if (target.isEmpty) return;
    final p = Player();
    final vc = VideoController(p);
    _player = p;
    _videoController = vc;
    _subs.add(p.stream.playing.listen((v) { if (mounted) setState(() => _playing = v); }));
    _subs.add(p.stream.buffering.listen((v) { if (mounted) setState(() => _buffering = v); }));
    _subs.add(p.stream.position.listen((v) { if (mounted) setState(() => _pos = v); }));
    _subs.add(p.stream.duration.listen((v) { if (mounted) setState(() => _dur = v); }));
    if (mounted) setState(() { _buffering = true; _showControls = true; });
    await p.setVolume(_muted ? 0 : 100);
    await p.open(Media(target));
  }

  Future<void> _teardown() async {
    for (final s in _subs) {
      await s.cancel();
    }
    _subs.clear();
    final p = _player;
    _player = null;
    _videoController = null;
    if (p != null) {
      await p.dispose();
    }
    if (mounted) {
      setState(() {
        _playing = false;
        _buffering = false;
        _pos = Duration.zero;
        _dur = Duration.zero;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final blk = _current;
    final poster = (blk.poster != null && blk.poster!.isNotEmpty) ? blk.poster! : widget.fallbackPoster;
    final fmt = (blk.format ?? 'mp4').toUpperCase();

    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        AspectRatio(
          aspectRatio: 16 / 9,
          child: ClipRRect(
            borderRadius: BorderRadius.circular(14),
            child: Stack(
              fit: StackFit.expand,
              children: [
                if (_isActive && _videoController != null) ...[
                  Container(color: Colors.black),
                  GestureDetector(
                    onTap: () => setState(() => _showControls = !_showControls),
                    child: Video(controller: _videoController!, controls: NoVideoControls),
                  ),
                  if (_buffering)
                    const Center(child: CircularProgressIndicator(color: Colors.white, strokeWidth: 2.5)),
                  if (_showControls) ...[
                    Positioned(
                      top: 10,
                      left: 10,
                      right: 10,
                      child: Row(
                        children: [
                          Container(
                            padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                            decoration: BoxDecoration(color: Colors.black.withValues(alpha: 0.56), borderRadius: BorderRadius.circular(999)),
                            child: Text(fmt, style: const TextStyle(color: Colors.white, fontSize: 10.5, fontWeight: FontWeight.w800)),
                          ),
                          const Spacer(),
                          IconButton(
                            onPressed: () {
                              setState(() => _muted = !_muted);
                              _player?.setVolume(_muted ? 0 : 100);
                            },
                            icon: Icon(_muted ? Icons.volume_off_rounded : Icons.volume_up_rounded, color: Colors.white, size: 18),
                            style: IconButton.styleFrom(backgroundColor: Colors.black.withValues(alpha: 0.52)),
                          ),
                          const SizedBox(width: 6),
                          IconButton(
                            onPressed: () => widget.onFullscreen(blk),
                            icon: const Icon(Icons.fullscreen_rounded, color: Colors.white, size: 20),
                            style: IconButton.styleFrom(backgroundColor: Colors.black.withValues(alpha: 0.52)),
                            tooltip: '全屏播放',
                          ),
                        ],
                      ),
                    ),
                    Positioned(
                      left: 0,
                      right: 0,
                      bottom: 0,
                      child: Container(
                        padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 6),
                        decoration: BoxDecoration(
                          gradient: LinearGradient(
                            begin: Alignment.topCenter,
                            end: Alignment.bottomCenter,
                            colors: [Colors.transparent, Colors.black.withValues(alpha: 0.78)],
                          ),
                        ),
                        child: Row(
                          children: [
                            IconButton(
                              onPressed: () => _player?.playOrPause(),
                              icon: Icon(_playing ? Icons.pause_rounded : Icons.play_arrow_rounded, color: Colors.white, size: 22),
                            ),
                            Text(_fmtBlockClock(_pos), style: const TextStyle(color: Colors.white, fontSize: 11)),
                            Expanded(
                              child: Slider(
                                value: _dur.inMilliseconds > 0 ? (_pos.inMilliseconds / _dur.inMilliseconds).clamp(0.0, 1.0) : 0.0,
                                activeColor: c.accent,
                                onChanged: (v) {
                                  if (_dur.inMilliseconds > 0) {
                                    _player?.seek(Duration(milliseconds: (v * _dur.inMilliseconds).round()));
                                  }
                                },
                              ),
                            ),
                            Text(_fmtBlockClock(_dur), style: TextStyle(color: Colors.white.withValues(alpha: 0.75), fontSize: 11)),
                          ],
                        ),
                      ),
                    ),
                  ],
                ] else ...[
                  MouseRegion(
                    cursor: SystemMouseCursors.click,
                    child: GestureDetector(
                      onTap: () {
                        widget.onActivate(widget.groupId);
                        _startPlayback();
                      },
                      child: Stack(
                        fit: StackFit.expand,
                        children: [
                          if (poster.isNotEmpty)
                            Image.network(
                              poster,
                              cacheWidth: (480 * MediaQuery.devicePixelRatioOf(context)).round(),
                              fit: BoxFit.cover,
                              gaplessPlayback: true,
                              errorBuilder: (_, _, _) => Container(color: c.surface),
                            )
                          else
                            Container(color: c.surface),
                          Container(color: Colors.black.withValues(alpha: 0.30)),
                          Center(
                            child: Container(
                              width: 60,
                              height: 60,
                              decoration: BoxDecoration(
                                shape: BoxShape.circle,
                                color: Colors.black.withValues(alpha: 0.56),
                                border: Border.all(color: Colors.white.withValues(alpha: 0.4), width: 1.2),
                              ),
                              child: const Icon(Icons.play_arrow_rounded, color: Colors.white, size: 34),
                            ),
                          ),
                          Positioned(
                            top: 10,
                            right: 10,
                            child: Container(
                              padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
                              decoration: BoxDecoration(
                                color: Colors.black.withValues(alpha: 0.62),
                                borderRadius: BorderRadius.circular(999),
                              ),
                              child: Text(
                                widget.variants.length > 1 ? '$fmt · ${widget.variants.length} 线路' : fmt,
                                style: const TextStyle(color: Colors.white, fontSize: 10.5, fontWeight: FontWeight.w800),
                              ),
                            ),
                          ),
                        ],
                      ),
                    ),
                  ),
                ],
              ],
            ),
          ),
        ),
        if (widget.variants.length > 1) ...[
          const SizedBox(height: 8),
          Wrap(
            spacing: 8,
            runSpacing: 6,
            children: List.generate(widget.variants.length, (idx) {
              final on = idx == _selectedIdx;
              return MouseRegion(
                cursor: SystemMouseCursors.click,
                child: GestureDetector(
                  onTap: () {
                    if (idx == _selectedIdx) return;
                    setState(() => _selectedIdx = idx);
                    if (_isActive) _startPlayback();
                  },
                  child: Container(
                    padding: const EdgeInsets.symmetric(horizontal: 11, vertical: 5),
                    decoration: BoxDecoration(
                      color: on ? c.accent : c.surface,
                      borderRadius: BorderRadius.circular(999),
                    ),
                    child: Text(
                      _lineLabel(widget.variants[idx], idx),
                      style: TextStyle(
                        color: on ? c.onAccent : c.secondary,
                        fontSize: 12,
                        fontWeight: on ? FontWeight.w700 : FontWeight.w500,
                      ),
                    ),
                  ),
                ),
              );
            }),
          ),
        ] else if (blk.caption != null && blk.caption!.isNotEmpty) ...[
          const SizedBox(height: 6),
          Text(blk.caption!, style: TextStyle(color: c.secondary, fontSize: 12.5)),
        ],
      ],
    );
  }
}

class _InlineBlockAudioPlayer extends StatefulWidget {
  final String blockId;
  final DetailBlock block;
  final String? activePlayerId;
  final ValueChanged<String?> onActivate;

  const _InlineBlockAudioPlayer({
    super.key,
    required this.blockId,
    required this.block,
    required this.activePlayerId,
    required this.onActivate,
  });

  @override
  State<_InlineBlockAudioPlayer> createState() => _InlineBlockAudioPlayerState();
}

class _InlineBlockAudioPlayerState extends State<_InlineBlockAudioPlayer> {
  Player? _player;
  final List<StreamSubscription<dynamic>> _subs = [];
  bool _playing = false;
  Duration _pos = Duration.zero;
  Duration _dur = Duration.zero;

  bool get _isActive => widget.activePlayerId == widget.blockId;

  @override
  void didUpdateWidget(covariant _InlineBlockAudioPlayer oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.activePlayerId == widget.blockId && widget.activePlayerId != widget.blockId) {
      _teardown();
    }
  }

  @override
  void dispose() {
    _teardown();
    super.dispose();
  }

  Future<void> _start() async {
    await _teardown();
    final target = (widget.block.proxiedUrl?.isNotEmpty ?? false) ? widget.block.proxiedUrl! : (widget.block.url ?? '');
    if (target.isEmpty) return;
    final p = Player();
    _player = p;
    _subs.add(p.stream.playing.listen((v) { if (mounted) setState(() => _playing = v); }));
    _subs.add(p.stream.position.listen((v) { if (mounted) setState(() => _pos = v); }));
    _subs.add(p.stream.duration.listen((v) { if (mounted) setState(() => _dur = v); }));
    await p.open(Media(target));
  }

  Future<void> _teardown() async {
    for (final s in _subs) {
      await s.cancel();
    }
    _subs.clear();
    final p = _player;
    _player = null;
    if (p != null) await p.dispose();
    if (mounted) setState(() { _playing = false; _pos = Duration.zero; _dur = Duration.zero; });
  }

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    final title = (widget.block.caption?.isNotEmpty ?? false)
        ? widget.block.caption!
        : '音频 · ${(widget.block.format ?? 'mp3').toUpperCase()}';
    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: c.surface,
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: c.hairline),
      ),
      child: Row(
        children: [
          MouseRegion(
            cursor: SystemMouseCursors.click,
            child: GestureDetector(
              onTap: () {
                if (_isActive && _player != null) {
                  _player!.playOrPause();
                } else {
                  widget.onActivate(widget.blockId);
                  _start();
                }
              },
              child: Container(
                width: 40,
                height: 40,
                decoration: BoxDecoration(color: c.accent, shape: BoxShape.circle),
                child: Icon(_isActive && _playing ? Icons.pause_rounded : Icons.play_arrow_rounded, color: c.onAccent, size: 22),
              ),
            ),
          ),
          const SizedBox(width: 12),
          Expanded(
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Text(title, style: TextStyle(color: c.text, fontSize: 13.5, fontWeight: FontWeight.w700), maxLines: 1, overflow: TextOverflow.ellipsis),
                Row(
                  children: [
                    Text(_fmtBlockClock(_pos), style: TextStyle(color: c.tertiary, fontSize: 11)),
                    Expanded(
                      child: Slider(
                        value: _dur.inMilliseconds > 0 ? (_pos.inMilliseconds / _dur.inMilliseconds).clamp(0.0, 1.0) : 0.0,
                        activeColor: c.accent,
                        onChanged: (v) {
                          if (_dur.inMilliseconds > 0) {
                            _player?.seek(Duration(milliseconds: (v * _dur.inMilliseconds).round()));
                          }
                        },
                      ),
                    ),
                    Text(_fmtBlockClock(_dur), style: TextStyle(color: c.tertiary, fontSize: 11)),
                  ],
                ),
              ],
            ),
          ),
        ],
      ),
    );
  }
}

class _RichGalleryLightbox extends StatefulWidget {
  final List<String> images;
  final int initialIndex;
  const _RichGalleryLightbox({required this.images, required this.initialIndex});

  @override
  State<_RichGalleryLightbox> createState() => _RichGalleryLightboxState();
}

class _RichGalleryLightboxState extends State<_RichGalleryLightbox> {
  late final PageController _pageCtrl;
  late int _index;

  @override
  void initState() {
    super.initState();
    _index = widget.initialIndex;
    _pageCtrl = PageController(initialPage: widget.initialIndex);
  }

  @override
  void dispose() {
    _pageCtrl.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final total = widget.images.length;
    return Stack(
      children: [
        PageView.builder(
          controller: _pageCtrl,
          itemCount: total,
          onPageChanged: (i) => setState(() => _index = i),
          itemBuilder: (_, idx) => GestureDetector(
            onTap: () => Navigator.of(context).pop(),
            child: Center(
              child: InteractiveViewer(minScale: 0.8, maxScale: 4.0, child: Image.network(widget.images[idx], fit: BoxFit.contain)),
            ),
          ),
        ),
        if (total > 1)
          Positioned(
            top: 24,
            left: 24,
            child: Container(
              padding: const EdgeInsets.symmetric(horizontal: 12, vertical: 6),
              decoration: BoxDecoration(color: Colors.black.withValues(alpha: 0.6), borderRadius: BorderRadius.circular(999)),
              child: Text('${_index + 1} / $total', style: const TextStyle(color: Colors.white, fontSize: 13, fontWeight: FontWeight.w700)),
            ),
          ),
        if (total > 1 && _index > 0)
          Positioned(
            left: 24,
            top: 0,
            bottom: 0,
            child: Center(
              child: YMControlSurface(
                circle: true,
                width: 44,
                height: 44,
                onMedia: true,
                onTap: () => _pageCtrl.previousPage(duration: const Duration(milliseconds: 220), curve: Curves.easeOut),
                child: const Icon(Icons.chevron_left_rounded, color: Colors.white, size: 26),
              ),
            ),
          ),
        if (total > 1 && _index < total - 1)
          Positioned(
            right: 24,
            top: 0,
            bottom: 0,
            child: Center(
              child: YMControlSurface(
                circle: true,
                width: 44,
                height: 44,
                onMedia: true,
                onTap: () => _pageCtrl.nextPage(duration: const Duration(milliseconds: 220), curve: Curves.easeOut),
                child: const Icon(Icons.chevron_right_rounded, color: Colors.white, size: 26),
              ),
            ),
          ),
        Positioned(
          top: 24,
          right: 24,
          child: YMControlSurface(
            circle: true,
            width: 40,
            height: 40,
            onMedia: true,
            tooltip: '关闭预览',
            onTap: () => Navigator.of(context).pop(),
            child: const Icon(Icons.close_rounded, color: Colors.white, size: 20),
          ),
        ),
      ],
    );
  }
}

class _StatBadge extends StatelessWidget {
  final String label;
  final String value;
  final Color valueColor;

  const _StatBadge({required this.label, required this.value, required this.valueColor});

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      mainAxisSize: MainAxisSize.min,
      children: [
        Text(label, style: TextStyle(color: c.tertiary, fontSize: 11)),
        const SizedBox(height: 2),
        Text(
          value,
          style: TextStyle(
            color: valueColor,
            fontSize: 14.5,
            fontWeight: FontWeight.w800,
            fontFamily: IdjFonts.mono,
            fontFamilyFallback: IdjFonts.monoFallback,
          ),
        ),
      ],
    );
  }
}

class _AvatarInitial extends StatelessWidget {
  final String name;
  const _AvatarInitial(this.name);

  @override
  Widget build(BuildContext context) {
    final c = context.idj;
    return Container(
      color: c.accentSoft,
      alignment: Alignment.center,
      child: Text(
        name.isNotEmpty ? name.substring(0, 1) : '?',
        style: TextStyle(color: c.accent, fontSize: 20, fontWeight: FontWeight.w800),
      ),
    );
  }
}
