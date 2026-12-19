import 'dart:convert';
import 'package:material_ui/material_ui.dart' show ThemeMode;

final RegExp _kSignedCoverQueryRe = RegExp(
  r'(?:^|[?&])(?:x-signature|signature|sig|sign|auth_key)=',
  caseSensitive: false,
);
final RegExp _kHeicQueryParamRe = RegExp(
  r'(format|fmt)([=,/])(heic|heif)\b',
  caseSensitive: false,
);

/// Desktop (Windows/Linux Flutter Skia) cannot decode HEIC/HEIF images natively.
/// Rewrites unsigned direct `.heic`/`.heif` URLs to `.png` while leaving loopback Rust proxy
/// URLs (which already perform smart `.png` fetch + signed fallback + local HEIC->PNG transcode)
/// and cryptographically signed URLs untouched.
String normalizeDesktopCoverUrl(String raw) {
  final u = raw.trim();
  if (u.isEmpty) return '';
  final lower = u.toLowerCase();
  if (!lower.startsWith('http://') && !lower.startsWith('https://')) return u;
  if (lower.startsWith('http://127.0.0.1:') ||
      lower.startsWith('http://localhost:') ||
      lower.startsWith('http://[::1]:')) {
    return u;
  }

  final hashIdx = u.indexOf('#');
  final beforeFrag = hashIdx >= 0 ? u.substring(0, hashIdx) : u;
  final frag = hashIdx >= 0 ? u.substring(hashIdx) : '';
  final qIdx = beforeFrag.indexOf('?');
  final path = qIdx >= 0 ? beforeFrag.substring(0, qIdx) : beforeFrag;
  final query = qIdx >= 0 ? beforeFrag.substring(qIdx) : '';

  if (query.isNotEmpty && _kSignedCoverQueryRe.hasMatch(query)) {
    return u;
  }

  final lowerPath = path.toLowerCase();
  final newPath = (lowerPath.endsWith('.heic') || lowerPath.endsWith('.heif'))
      ? '${path.substring(0, path.length - 5)}.png'
      : path;
  final newQuery = query.isEmpty
      ? query
      : query.replaceAllMapped(_kHeicQueryParamRe, (m) => '${m[1]}${m[2]}png');
  return '$newPath$newQuery$frag';
}

class PluginSettingSpec {
  final String key;
  final String name;
  final String kind; // text | secret | select
  final String? defaultValue;
  final List<String> options;

  const PluginSettingSpec({
    required this.key,
    required this.name,
    required this.kind,
    this.defaultValue,
    this.options = const [],
  });

  factory PluginSettingSpec.fromJson(Map<String, dynamic> j) => PluginSettingSpec(
    key: (j['key'] ?? '').toString(),
    name: (j['name'] ?? j['key'] ?? '').toString(),
    kind: (j['type'] ?? 'text').toString(),
    defaultValue: j['default']?.toString(),
    options: ((j['options'] as List?) ?? const []).map((e) => e.toString()).toList(),
  );
}

class InstalledPlugin {
  final String id;
  final String name;
  final String version;
  final String author;
  final String description;
  final String type; // video | shortdrama | comic | live | music
  final bool adult;
  final bool enabled;
  final bool allowsLogin;
  final String? loginUrl;
  final List<String> capabilities;
  final List<String> httpDomains;
  final List<String> mediaDomains;
  final List<String> extraDomains;
  final Map<String, String> settings;
  final List<PluginSettingSpec> settingSpecs;
  final List<CategoryDef> cachedCategories;
  final int? lastLatencyMs;
  final String? lastError;

  const InstalledPlugin({
    required this.id,
    required this.name,
    required this.version,
    required this.author,
    required this.description,
    required this.type,
    required this.adult,
    required this.enabled,
    this.allowsLogin = false,
    this.loginUrl,
    required this.capabilities,
    required this.httpDomains,
    this.mediaDomains = const [],
    this.extraDomains = const [],
    this.settings = const {},
    this.settingSpecs = const [],
    this.cachedCategories = const [],
    this.lastLatencyMs,
    this.lastError,
  });

  bool hasCap(String cap) => capabilities.contains(cap);
  bool get supportsQrLogin => allowsLogin && hasCap('authQrStart') && hasCap('authQrPoll');
  String? get resolvedLoginUrl {
    final direct = loginUrl?.trim();
    if (direct != null && direct.isNotEmpty) return direct;
    for (final d in httpDomains) {
      final clean = d.trim().replaceFirst('*.', '');
      if (clean.isNotEmpty) return 'https://$clean/';
    }
    return null;
  }

  factory InstalledPlugin.fromJson(Map<String, dynamic> j) {
    final m = (j['manifest'] as Map<String, dynamic>?) ?? const {};
    final auth = (m['author'] as Map<String, dynamic>?) ?? const {};
    final perms = (m['permissions'] as Map<String, dynamic>?) ?? const {};
    return InstalledPlugin(
      id: (j['id'] ?? m['id'] ?? '').toString(),
      name: (m['name'] ?? j['id'] ?? '').toString(),
      version: (m['version'] ?? '1.0.0').toString(),
      author: (auth['name'] ?? '').toString(),
      description: (m['description'] ?? '').toString(),
      type: (m['type'] ?? 'video').toString(),
      adult: m['adult'] == true,
      enabled: j['enabled'] != false,
      allowsLogin: perms['login'] == true,
      loginUrl: m['loginUrl']?.toString(),
      capabilities: ((m['capabilities'] as List?) ?? const []).map((e) => e.toString()).toList(),
      httpDomains: ((perms['http'] as List?) ?? const []).map((e) => e.toString()).toList(),
      mediaDomains: ((perms['media'] as List?) ?? const []).map((e) => e.toString()).toList(),
      extraDomains: ((j['extraDomains'] as List?) ?? const []).map((e) => e.toString()).toList(),
      settings: ((j['settings'] as Map?) ?? const {}).map((k, v) => MapEntry(k.toString(), v.toString())),
      settingSpecs: ((m['settings'] as List?) ?? const [])
          .map((e) => PluginSettingSpec.fromJson(Map<String, dynamic>.from(e as Map)))
          .toList(),
      cachedCategories: ((j['cachedCategories'] as List?) ?? const [])
          .map((e) => CategoryDef.fromJson(Map<String, dynamic>.from(e as Map)))
          .toList(),
      lastLatencyMs: (j['lastLatencyMs'] as num?)?.toInt(),
      lastError: j['lastError']?.toString(),
    );
  }

  String get typeLabel => switch (type) {
    'shortdrama' => '短剧',
    'comic' => '漫画',
    'live' => '直播',
    'music' => '音乐',
    'novel' => '小说',
    _ => '影视',
  };
}

class PluginSubscriptionEntry {
  final String id;
  final String name;
  final String version;
  final String description;
  final String pluginType;
  final String url;
  final String? icon;
  final String author;

  const PluginSubscriptionEntry({
    required this.id,
    required this.name,
    this.version = '',
    this.description = '',
    this.pluginType = '',
    required this.url,
    this.icon,
    this.author = '',
  });

  String get typeLabel => switch (pluginType) {
    'shortdrama' => '短剧',
    'comic' => '漫画',
    'live' => '直播',
    'music' => '音乐',
    'novel' => '小说',
    'video' => '影视',
    _ => pluginType.isEmpty ? '插件' : pluginType,
  };

  factory PluginSubscriptionEntry.fromJson(Map<String, dynamic> j) => PluginSubscriptionEntry(
    id: (j['id'] ?? '').toString(),
    name: (j['name'] ?? j['id'] ?? '').toString(),
    version: (j['version'] ?? '').toString(),
    description: (j['description'] ?? '').toString(),
    pluginType: (j['type'] ?? j['pluginType'] ?? '').toString(),
    url: (j['url'] ?? j['manifest'] ?? '').toString(),
    icon: j['icon']?.toString(),
    author: (j['author'] ?? '').toString(),
  );
}

class PluginSubscription {
  final String url;
  final String name;
  final int updatedAtMs;
  final int pluginCount;
  final List<PluginSubscriptionEntry> entries;
  final String? lastError;
  final int cmsCount;

  const PluginSubscription({
    required this.url,
    required this.name,
    required this.updatedAtMs,
    required this.pluginCount,
    this.entries = const [],
    this.lastError,
    this.cmsCount = 0,
  });

  bool get hasError => (lastError ?? '').trim().isNotEmpty;

  factory PluginSubscription.fromJson(Map<String, dynamic> j) => PluginSubscription(
    url: (j['url'] ?? '').toString(),
    name: (j['name'] ?? '插件订阅').toString(),
    updatedAtMs: (j['updatedAtMs'] as num?)?.toInt() ?? 0,
    pluginCount: (j['pluginCount'] as num?)?.toInt() ?? 0,
    entries: ((j['entries'] as List?) ?? const [])
        .whereType<Map>()
        .map((e) => PluginSubscriptionEntry.fromJson(Map<String, dynamic>.from(e)))
        .toList(),
    lastError: (j['lastError'] as String?)?.trim().isNotEmpty == true
        ? (j['lastError'] as String).trim()
        : null,
    cmsCount: (j['cmsCount'] as num?)?.toInt() ?? 0,
  );
}

class PluginUpdateItem {
  final String id;
  final String name;
  final String currentVersion;
  final String latestVersion;
  final String downloadUrl;
  final String changelog;

  const PluginUpdateItem({
    required this.id,
    required this.name,
    required this.currentVersion,
    required this.latestVersion,
    required this.downloadUrl,
    this.changelog = '',
  });

  factory PluginUpdateItem.fromJson(Map<String, dynamic> j) => PluginUpdateItem(
    id: (j['id'] ?? '').toString(),
    name: (j['name'] ?? j['id'] ?? '').toString(),
    currentVersion: (j['currentVersion'] ?? '').toString(),
    latestVersion: (j['latestVersion'] ?? '').toString(),
    downloadUrl: (j['downloadUrl'] ?? '').toString(),
    changelog: (j['changelog'] ?? '').toString(),
  );
}

/// Semver-like version comparison (`> 0` if [a] is newer than [b]).
int comparePluginVersions(String a, String b) {
  List<int> parse(String s) {
    final cleaned = s.trim().replaceFirst(RegExp(r'^[vV]'), '').split(RegExp(r'[-+]')).first;
    return cleaned.split('.').map((p) => int.tryParse(p.trim()) ?? 0).toList();
  }

  final pa = parse(a);
  final pb = parse(b);
  final maxLen = pa.length > pb.length ? pa.length : pb.length;
  for (int i = 0; i < maxLen; i++) {
    final va = i < pa.length ? pa[i] : 0;
    final vb = i < pb.length ? pb[i] : 0;
    if (va != vb) return va.compareTo(vb);
  }
  return 0;
}

class PluginAccountProfile {
  final String id;
  final String nickname;
  final String avatarUrl;
  final String subtitle;
  final String vipLabel;
  final int? level;
  final int? playlistCount;
  final int cookieCount;
  final int? lastSyncedAtMs;
  final String lastSyncNote;

  const PluginAccountProfile({
    this.id = '',
    required this.nickname,
    this.avatarUrl = '',
    this.subtitle = '',
    this.vipLabel = '',
    this.level,
    this.playlistCount,
    this.cookieCount = 0,
    this.lastSyncedAtMs,
    this.lastSyncNote = '',
  });

  factory PluginAccountProfile.fromJson(Map<String, dynamic> j) => PluginAccountProfile(
    id: (j['id'] ?? '').toString(),
    nickname: (j['nickname'] ?? '').toString(),
    avatarUrl: normalizeDesktopCoverUrl((j['avatarUrl'] ?? '').toString()),
    subtitle: (j['subtitle'] ?? '').toString(),
    vipLabel: (j['vipLabel'] ?? '').toString(),
    level: (j['level'] as num?)?.toInt(),
    playlistCount: (j['playlistCount'] as num?)?.toInt(),
    cookieCount: (j['cookieCount'] as num?)?.toInt() ?? 0,
    lastSyncedAtMs: (j['lastSyncedAtMs'] as num?)?.toInt(),
    lastSyncNote: (j['lastSyncNote'] ?? '').toString(),
  );
}

class QrLoginSession {
  final String pluginId;
  final String token;
  final String? qrImageBase64;
  final String? qrUrl;
  final int expiresIn;
  final Map<String, dynamic> extra;

  const QrLoginSession({
    required this.pluginId,
    required this.token,
    this.qrImageBase64,
    this.qrUrl,
    this.expiresIn = 180,
    this.extra = const {},
  });

  factory QrLoginSession.fromJson(Map<String, dynamic> j) => QrLoginSession(
    pluginId: (j['pluginId'] ?? '').toString(),
    token: (j['token'] ?? '').toString(),
    qrImageBase64: j['qrImageBase64']?.toString(),
    qrUrl: j['qrUrl']?.toString(),
    expiresIn: (j['expiresIn'] as num?)?.toInt() ?? 180,
    extra: j['extra'] is Map ? Map<String, dynamic>.from(j['extra'] as Map) : const {},
  );
}

class CategoryDef {
  final String id;
  final String name;
  final bool isRank;
  final String? group;
  final bool isHome;

  const CategoryDef({required this.id, required this.name, this.isRank = false, this.group, this.isHome = false});

  String? get resolvedGroup {
    final g = group?.trim();
    if (g != null && g.isNotEmpty) return g;
    final dot = name.indexOf('·');
    if (dot > 0) return name.substring(0, dot);
    return null;
  }

  String get shortDisplayName {
    if (group != null && group!.trim().isNotEmpty) return name;
    final dot = name.indexOf('·');
    return dot >= 0 ? name.substring(dot + 1) : name;
  }

  factory CategoryDef.fromJson(Map<String, dynamic> j) => CategoryDef(
    id: (j['id'] ?? '').toString(),
    name: (j['name'] ?? '').toString(),
    isRank: j['isRank'] == true,
    group: j['group']?.toString(),
    isHome: j['isHome'] == true,
  );
}

/// Formats raw integer play/heat/follower counts (e.g. `7776837` -> `777.7万热度`)
/// while preserving already formatted strings (e.g. `120.5万`, `1.2亿`).
String formatCnCount(String raw, {String suffix = ''}) {
  final s = raw.trim();
  if (s.isEmpty) return '';
  if (s.endsWith('万')) {
    final wan = double.tryParse(s.substring(0, s.length - 1));
    if (wan != null && wan >= 10000) {
      final v = (wan / 10000).toStringAsFixed(1).replaceFirst(RegExp(r'\.0$'), '');
      return '$v亿$suffix';
    }
    return s;
  }
  final n = double.tryParse(s);
  if (n == null) return s;
  if (n >= 100000000) {
    final v = (n / 100000000).toStringAsFixed(1).replaceFirst(RegExp(r'\.0$'), '');
    return '$v亿$suffix';
  }
  if (n >= 10000) {
    final v = (n / 10000).toStringAsFixed(1).replaceFirst(RegExp(r'\.0$'), '');
    return '$v万$suffix';
  }
  return '${n.round()}$suffix';
}

class MediaItem {
  final String id;
  final String pluginId;
  final String title;
  final String cover;
  final String remarks;
  final String? subtitle;
  final String? score;
  final String? year;
  final int? rank;
  final String? playCount;
  final int? episodeCount;
  final bool isNew;
  final String? orientation;
  final List<String> tags;
  final List<String> actors;
  final List<String> badges;
  final String? kind;

  const MediaItem({
    required this.id,
    required this.pluginId,
    required this.title,
    required this.cover,
    this.remarks = '',
    this.subtitle,
    this.score,
    this.year,
    this.rank,
    this.playCount,
    this.episodeCount,
    this.isNew = false,
    this.orientation,
    this.tags = const [],
    this.actors = const [],
    this.badges = const [],
    this.kind,
  });

  String get sid => '$pluginId:$id';
  bool get isLandscape => orientation == 'landscape';

  MediaItem withCover(String newCover) => MediaItem(
    id: id,
    pluginId: pluginId,
    title: title,
    cover: newCover,
    remarks: remarks,
    subtitle: subtitle,
    score: score,
    year: year,
    rank: rank,
    playCount: playCount,
    episodeCount: episodeCount,
    isNew: isNew,
    orientation: orientation,
    tags: tags,
    actors: actors,
    badges: badges,
    kind: kind,
  );

  String get formattedPlayCount =>
      (playCount != null && playCount!.isNotEmpty) ? formatCnCount(playCount!, suffix: '热度') : '';

  String get displayMeta {
    final parts = <String>[];
    if (playCount != null && playCount!.isNotEmpty) {
      parts.add(formatCnCount(playCount!, suffix: '热度'));
    }
    if (episodeCount != null && episodeCount! > 0) parts.add('$episodeCount集');
    if (parts.isEmpty && remarks.isNotEmpty) parts.add(remarks);
    if (parts.isEmpty && tags.isNotEmpty) parts.add(tags.take(2).join(' · '));
    return parts.join(' · ');
  }

  factory MediaItem.fromJson(Map<String, dynamic> j) => MediaItem(
    id: (j['id'] ?? '').toString(),
    pluginId: (j['pluginId'] ?? '').toString(),
    title: (j['title'] ?? '').toString(),
    cover: normalizeDesktopCoverUrl((j['cover'] ?? '').toString()),
    remarks: (j['remarks'] ?? '').toString(),
    subtitle: j['subtitle']?.toString(),
    score: j['score']?.toString(),
    year: j['year']?.toString(),
    rank: (j['rank'] as num?)?.toInt(),
    playCount: j['playCount']?.toString(),
    episodeCount: (j['episodeCount'] as num?)?.toInt(),
    isNew: j['isNew'] == true,
    orientation: j['orientation']?.toString(),
    tags: ((j['tags'] as List?) ?? const []).map((e) => e.toString()).toList(),
    actors: ((j['actors'] as List?) ?? const []).map((e) => e.toString()).toList(),
    badges: ((j['badges'] as List?) ?? const []).map((e) => e.toString()).toList(),
    kind: j['kind']?.toString(),
  );
}

class FilterOption {
  final String id;
  final String name;

  const FilterOption({required this.id, required this.name});

  factory FilterOption.fromJson(Map<String, dynamic> j) =>
      FilterOption(id: (j['id'] ?? '').toString(), name: (j['name'] ?? '').toString());
}

class FilterRow {
  final String type;
  final String name;
  final int? selectType;
  final List<FilterOption> items;

  const FilterRow({required this.type, required this.name, this.selectType, required this.items});

  factory FilterRow.fromJson(Map<String, dynamic> j) => FilterRow(
    type: (j['type'] ?? '').toString(),
    name: (j['name'] ?? '').toString(),
    selectType: (j['selectType'] as num?)?.toInt(),
    items: ((j['items'] as List?) ?? const [])
        .map((e) => FilterOption.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList(),
  );
}

class CelebrityItem {
  final String id;
  final String name;
  final String avatar;
  final String role;
  final String intro;
  final String pluginId;

  const CelebrityItem({
    required this.id,
    required this.name,
    this.avatar = '',
    this.role = '',
    this.intro = '',
    this.pluginId = '',
  });

  factory CelebrityItem.fromJson(Map<String, dynamic> j) => CelebrityItem(
    id: (j['id'] ?? '').toString(),
    name: (j['name'] ?? '').toString(),
    avatar: normalizeDesktopCoverUrl((j['avatar'] ?? '').toString()),
    role: (j['role'] ?? '').toString(),
    intro: (j['intro'] ?? '').toString(),
    pluginId: (j['pluginId'] ?? '').toString(),
  );
}

class RankedActorItem {
  final int rank;
  final String id;
  final String name;
  final String avatar;
  final String score;
  final String intro;
  final List<String> subTitles;
  final int change; // 1 up, 2 down, 3 flat
  final int changeNum;
  final String gender; // all | male | female
  final String pluginId;

  const RankedActorItem({
    required this.rank,
    required this.id,
    required this.name,
    this.avatar = '',
    this.score = '',
    this.intro = '',
    this.subTitles = const [],
    this.change = 3,
    this.changeNum = 0,
    this.gender = 'all',
    this.pluginId = '',
  });

  factory RankedActorItem.fromJson(Map<String, dynamic> j) => RankedActorItem(
    rank: (j['rank'] as num?)?.toInt() ?? 0,
    id: (j['id'] ?? '').toString(),
    name: (j['name'] ?? '').toString(),
    avatar: normalizeDesktopCoverUrl((j['avatar'] ?? '').toString()),
    score: (j['score'] ?? '').toString(),
    intro: (j['intro'] ?? '').toString(),
    subTitles: ((j['subTitles'] as List?) ?? const []).map((e) => e.toString()).toList(),
    change: (j['change'] as num?)?.toInt() ?? 3,
    changeNum: (j['changeNum'] as num?)?.toInt() ?? 0,
    gender: (j['gender'] ?? 'all').toString(),
    pluginId: (j['pluginId'] ?? '').toString(),
  );
}

class ActorProfileResult {
  final CelebrityItem actor;
  final List<CelebrityItem> related;
  final List<MediaItem> works;
  final int total;

  const ActorProfileResult({required this.actor, this.related = const [], this.works = const [], this.total = 0});

  factory ActorProfileResult.fromJson(Map<String, dynamic> j) => ActorProfileResult(
    actor: CelebrityItem.fromJson(Map<String, dynamic>.from((j['actor'] as Map?) ?? const {})),
    related: ((j['related'] as List?) ?? const [])
        .map((e) => CelebrityItem.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList(),
    works: ((j['works'] as List?) ?? const [])
        .map((e) => MediaItem.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList(),
    total: (j['total'] as num?)?.toInt() ?? 0,
  );
}

class EpisodeItem {
  final String id;
  final String name;
  final int duration;

  const EpisodeItem({required this.id, required this.name, this.duration = 0});

  factory EpisodeItem.fromJson(Map<String, dynamic> j) => EpisodeItem(
    id: (j['id'] ?? '').toString(),
    name: (j['name'] ?? '').toString(),
    duration: (j['duration'] as num?)?.toInt() ?? 0,
  );
}

class PlayLine {
  final String name;
  final List<EpisodeItem> episodes;

  const PlayLine({required this.name, required this.episodes});

  factory PlayLine.fromJson(Map<String, dynamic> j) => PlayLine(
    name: (j['name'] ?? '默认线路').toString(),
    episodes: ((j['episodes'] as List?) ?? const [])
        .map((e) => EpisodeItem.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList(),
  );
}

class ComicChapter {
  final String id;
  final String name;

  const ComicChapter({required this.id, required this.name});

  factory ComicChapter.fromJson(Map<String, dynamic> j) =>
      ComicChapter(id: (j['id'] ?? '').toString(), name: (j['name'] ?? '').toString());
}

class DetailBlock {
  final String type; // text | image | video
  final String? text;
  final String? style; // heading
  final String? url;
  final String? proxiedUrl;
  final String? format;
  final String? poster;
  final Map<String, String> headers;
  final String? caption;

  const DetailBlock({
    required this.type,
    this.text,
    this.style,
    this.url,
    this.proxiedUrl,
    this.format,
    this.poster,
    this.headers = const {},
    this.caption,
  });

  bool get isHeading => style == 'heading';
  String get playableUrl => (proxiedUrl != null && proxiedUrl!.isNotEmpty) ? proxiedUrl! : (url ?? '');

  factory DetailBlock.fromJson(Map<String, dynamic> j) => DetailBlock(
    type: (j['type'] ?? '').toString(),
    text: j['text']?.toString(),
    style: j['style']?.toString(),
    url: j['url']?.toString(),
    proxiedUrl: j['proxiedUrl']?.toString(),
    format: j['format']?.toString(),
    poster: j['poster']?.toString(),
    headers: ((j['headers'] as Map?) ?? const {}).map((k, v) => MapEntry(k.toString(), v.toString())),
    caption: j['caption']?.toString(),
  );
}

class MediaDetail {
  final String id;
  final String pluginId;
  final String title;
  final String cover;
  final String desc;
  final String? author;
  final double rating;
  final String ratingCount;
  final String hotText;
  final int favoriteCount;
  final String episodeLabel;
  final int releaseTime;
  final int totalEps;
  final List<String> tags;
  final List<String> actors;
  final List<CelebrityItem> cast;
  final List<MediaItem> seasons;
  final List<MediaItem> recommendations;
  final List<PlayLine> lines;
  final List<ComicChapter> chapters;
  final List<DetailBlock> blocks;
  final List<MediaItem> nestedItems;
  final bool nestedHasMore;
  final int nestedTotal;
  final int nestedNextPage;
  final String? nestedNextCursor;

  const MediaDetail({
    required this.id,
    required this.pluginId,
    required this.title,
    required this.cover,
    required this.desc,
    this.author,
    this.rating = 0,
    this.ratingCount = '',
    this.hotText = '',
    this.favoriteCount = 0,
    this.episodeLabel = '',
    this.releaseTime = 0,
    this.totalEps = 0,
    required this.tags,
    required this.actors,
    this.cast = const [],
    this.seasons = const [],
    this.recommendations = const [],
    required this.lines,
    required this.chapters,
    this.blocks = const [],
    this.nestedItems = const [],
    this.nestedHasMore = false,
    this.nestedTotal = 0,
    this.nestedNextPage = 2,
    this.nestedNextCursor,
  });

  String get sid => '$pluginId:$id';

  MediaDetail copyWith({
    String? episodeLabel,
    List<MediaItem>? nestedItems,
    bool? nestedHasMore,
    int? nestedTotal,
    int? nestedNextPage,
    String? nestedNextCursor,
    bool clearNestedNextCursor = false,
  }) => MediaDetail(
    id: id,
    pluginId: pluginId,
    title: title,
    cover: cover,
    desc: desc,
    author: author,
    rating: rating,
    ratingCount: ratingCount,
    hotText: hotText,
    favoriteCount: favoriteCount,
    episodeLabel: episodeLabel ?? this.episodeLabel,
    releaseTime: releaseTime,
    totalEps: totalEps,
    tags: tags,
    actors: actors,
    cast: cast,
    seasons: seasons,
    recommendations: recommendations,
    lines: lines,
    chapters: chapters,
    blocks: blocks,
    nestedItems: nestedItems ?? this.nestedItems,
    nestedHasMore: nestedHasMore ?? this.nestedHasMore,
    nestedTotal: nestedTotal ?? this.nestedTotal,
    nestedNextPage: nestedNextPage ?? this.nestedNextPage,
    nestedNextCursor: clearNestedNextCursor ? null : (nestedNextCursor ?? this.nestedNextCursor),
  );

  factory MediaDetail.fromJson(Map<String, dynamic> j) => MediaDetail(
    id: (j['id'] ?? '').toString(),
    pluginId: (j['pluginId'] ?? '').toString(),
    title: (j['title'] ?? '').toString(),
    cover: normalizeDesktopCoverUrl((j['cover'] ?? '').toString()),
    desc: (j['desc'] ?? '').toString(),
    author: j['author']?.toString(),
    rating: (j['rating'] as num?)?.toDouble() ?? 0,
    ratingCount: (j['ratingCount'] ?? '').toString(),
    hotText: (j['hotText'] ?? '').toString(),
    favoriteCount: (j['favoriteCount'] as num?)?.toInt() ?? 0,
    episodeLabel: (j['episodeLabel'] ?? '').toString(),
    releaseTime: (j['releaseTime'] as num?)?.toInt() ?? 0,
    totalEps: (j['totalEps'] as num?)?.toInt() ?? 0,
    tags: ((j['tags'] as List?) ?? const []).map((e) => e.toString()).toList(),
    actors: ((j['actors'] as List?) ?? const []).map((e) => e.toString()).toList(),
    cast: ((j['cast'] as List?) ?? const [])
        .map((e) => CelebrityItem.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList(),
    seasons: ((j['seasons'] as List?) ?? const [])
        .map((e) => MediaItem.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList(),
    recommendations: ((j['recommendations'] as List?) ?? const [])
        .whereType<Map>()
        .map((e) => MediaItem.fromJson(Map<String, dynamic>.from(e)))
        .toList(),
    lines: ((j['lines'] as List?) ?? const [])
        .map((e) => PlayLine.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList(),
    chapters: ((j['chapters'] as List?) ?? const [])
        .map((e) => ComicChapter.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList(),
    blocks: ((j['blocks'] as List?) ?? const [])
        .map((e) => DetailBlock.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList(),
    nestedItems: ((j['nestedItems'] as List?) ?? const [])
        .map((e) => MediaItem.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList(),
    nestedHasMore: j['nestedHasMore'] == true,
    nestedTotal: (j['nestedTotal'] as num?)?.toInt() ?? 0,
    nestedNextPage: (j['nestedNextPage'] as num?)?.toInt() ?? 2,
    nestedNextCursor: (j['nestedNextCursor'] as String?)?.trim().isNotEmpty == true
        ? (j['nestedNextCursor'] as String).trim()
        : null,
  );
}

class StreamItem {
  final String name;
  final String url;
  final String? proxiedUrl;
  final String format;
  final Map<String, String> headers;

  const StreamItem({
    required this.name,
    required this.url,
    this.proxiedUrl,
    required this.format,
    required this.headers,
  });

  String get playableUrl => (proxiedUrl != null && proxiedUrl!.isNotEmpty) ? proxiedUrl! : url;

  factory StreamItem.fromJson(Map<String, dynamic> j) => StreamItem(
    name: (j['name'] ?? '默认').toString(),
    url: (j['url'] ?? '').toString(),
    proxiedUrl: j['proxiedUrl']?.toString(),
    format: (j['format'] ?? 'mp4').toString(),
    headers: ((j['headers'] as Map?) ?? const {}).map((k, v) => MapEntry(k.toString(), v.toString())),
  );
}

class DanmakuItem {
  final double time;
  final String text;
  final String color;
  final String mode;
  final int likes;

  const DanmakuItem({
    required this.time,
    required this.text,
    this.color = '#FFFFFF',
    this.mode = 'scroll',
    this.likes = 0,
  });

  factory DanmakuItem.fromJson(Map<String, dynamic> j) => DanmakuItem(
    time: (j['time'] as num?)?.toDouble() ?? 0,
    text: (j['text'] ?? '').toString(),
    color: (j['color'] ?? '#FFFFFF').toString(),
    mode: (j['mode'] ?? 'scroll').toString(),
    likes: (j['likes'] as num?)?.toInt() ?? 0,
  );
}

class SubtitleItem {
  final String url;
  final String lang;
  final String format;

  const SubtitleItem({
    required this.url,
    this.lang = 'zh',
    this.format = 'vtt',
  });

  String get displayLabel {
    final l = lang.trim();
    final f = format.trim().toUpperCase();
    final langName = switch (l.toLowerCase()) {
      'zh' || 'zh-cn' || 'zh-hans' || 'chi' || 'zho' => '简体中文',
      'zh-tw' || 'zh-hant' || 'zh-hk' => '繁体中文',
      'en' || 'en-us' || 'eng' => 'English',
      'ja' || 'jpn' => '日本語',
      'ko' || 'kor' => '한국어',
      '' => '外挂字幕',
      _ => l,
    };
    return f.isEmpty ? langName : '$langName ($f)';
  }

  factory SubtitleItem.fromJson(Map<String, dynamic> j) => SubtitleItem(
    url: (j['url'] ?? '').toString(),
    lang: (j['lang'] ?? 'zh').toString(),
    format: (j['format'] ?? 'vtt').toString(),
  );
}

class PlayResult {
  final List<StreamItem> streams;
  final List<SubtitleItem> subtitles;
  final List<DanmakuItem> danmaku;
  final int? expiresAt;
  final double? skipIntroEnd;

  const PlayResult({
    required this.streams,
    this.subtitles = const [],
    required this.danmaku,
    this.expiresAt,
    this.skipIntroEnd,
  });

  PlayResult copyWith({
    List<StreamItem>? streams,
    List<SubtitleItem>? subtitles,
    List<DanmakuItem>? danmaku,
    int? expiresAt,
    double? skipIntroEnd,
  }) => PlayResult(
    streams: streams ?? this.streams,
    subtitles: subtitles ?? this.subtitles,
    danmaku: danmaku ?? this.danmaku,
    expiresAt: expiresAt ?? this.expiresAt,
    skipIntroEnd: skipIntroEnd ?? this.skipIntroEnd,
  );

  /// Returns true when `expiresAt` (unix seconds or milliseconds) is already expired
  /// or within [safetyMargin] of expiring.
  bool isExpiredAt(DateTime now, {Duration safetyMargin = const Duration(seconds: 20)}) {
    final raw = expiresAt;
    if (raw == null || raw <= 0) return false;
    final expMs = raw > 10000000000 ? raw : raw * 1000;
    return now.millisecondsSinceEpoch >= expMs - safetyMargin.inMilliseconds;
  }

  factory PlayResult.fromJson(Map<String, dynamic> j) => PlayResult(
    streams: ((j['streams'] as List?) ?? const [])
        .map((e) => StreamItem.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList(),
    subtitles: ((j['subtitles'] as List?) ?? const [])
        .whereType<Map>()
        .map((e) => SubtitleItem.fromJson(Map<String, dynamic>.from(e)))
        .where((s) => s.url.trim().isNotEmpty)
        .toList(),
    danmaku: ((j['danmaku'] as List?) ?? const [])
        .map((e) => DanmakuItem.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList(),
    expiresAt: (j['expiresAt'] as num?)?.toInt(),
    skipIntroEnd: (j['skipIntroEnd'] as num?)?.toDouble(),
  );
}

class ComicImageItem {
  final String url;
  final String? proxiedUrl;

  const ComicImageItem({required this.url, this.proxiedUrl});

  String get displayUrl => (proxiedUrl != null && proxiedUrl!.isNotEmpty) ? proxiedUrl! : url;

  factory ComicImageItem.fromJson(Map<String, dynamic> j) =>
      ComicImageItem(url: (j['url'] ?? '').toString(), proxiedUrl: j['proxiedUrl']?.toString());
}

class MusicPluginConfig {
  final String id;
  final String protocol;
  final String name;
  final String version;
  final String author;
  final String? sourceUrl;
  final String? nasKind;
  final bool enabled;
  final List<String> capabilities;

  const MusicPluginConfig({
    required this.id,
    required this.protocol,
    required this.name,
    required this.version,
    required this.author,
    this.sourceUrl,
    this.nasKind,
    required this.enabled,
    required this.capabilities,
  });

  factory MusicPluginConfig.fromJson(Map<String, dynamic> j) {
    final nas = j['nasConfig'] is Map ? Map<String, dynamic>.from(j['nasConfig'] as Map) : null;
    return MusicPluginConfig(
      id: (j['id'] ?? '').toString(),
      protocol: (j['protocol'] ?? 'musicfree').toString(),
      name: (j['name'] ?? '').toString(),
      version: (j['version'] ?? '1.0.0').toString(),
      author: (j['author'] ?? '').toString(),
      sourceUrl: j['sourceUrl']?.toString() ?? nas?['serverUrl']?.toString(),
      nasKind: nas?['kind']?.toString(),
      enabled: j['enabled'] != false,
      capabilities: ((j['capabilities'] as List?) ?? const []).map((e) => e.toString()).toList(),
    );
  }
}

class UnifiedMusicSource {
  final String id;
  final String name;
  final String protocol; // idj1 | musicfree | lx | nas
  final String version;
  final String author;
  final String? sourceUrl;
  final String? nasKind;
  final String? loginUrl;
  final bool enabled;
  final List<String> capabilities;
  final bool allowsLogin;
  final bool supportsQrLogin;
  final PluginAccountProfile? profile;

  const UnifiedMusicSource({
    required this.id,
    required this.name,
    required this.protocol,
    required this.version,
    required this.author,
    this.sourceUrl,
    this.nasKind,
    this.loginUrl,
    required this.enabled,
    required this.capabilities,
    this.allowsLogin = false,
    this.supportsQrLogin = false,
    this.profile,
  });

  String get protocolLabel {
    if (protocol == 'nas') {
      return switch ((nasKind ?? '').toLowerCase()) {
        'emby' => 'Emby NAS',
        'jellyfin' => 'Jellyfin NAS',
        'fnos' => '飞牛音乐 fnOS',
        _ => 'Navidrome NAS',
      };
    }
    return switch (protocol) {
      'idj1' => '订阅音源',
      'lx' => '洛雪源',
      _ => 'MusicFree',
    };
  }
}

class MusicTrack {
  final String id;
  final String pluginId;
  final String platform;
  final String title;
  final String artist;
  final String album;
  final String cover;
  final int durationMs;
  final String qualityLabel;
  final String entitlement;
  final String? extraHash;
  final String? artistId;
  final String? albumId;
  final String? lxPlatform;
  final String? streamUrl;
  final Map<String, String> streamHeaders;
  final Map<String, dynamic>? raw;

  const MusicTrack({
    required this.id,
    required this.pluginId,
    required this.platform,
    required this.title,
    required this.artist,
    required this.album,
    required this.cover,
    required this.durationMs,
    this.qualityLabel = '标准',
    this.entitlement = 'full',
    this.extraHash,
    this.artistId,
    this.albumId,
    this.lxPlatform,
    this.streamUrl,
    this.streamHeaders = const {},
    this.raw,
  });

  String get uid => '$pluginId:$id';

  /// Cross-platform canonical key matching Rust `canonical_track_key`, so heart-state
  /// highlights correctly for music favorites synced from iOS / Android.
  String get canonicalKey {
    final lower = platform.trim().toLowerCase();
    final builtin = switch (lower) {
      'netease' || 'qq' || 'kugou' || 'qishui' || 'navidrome' || 'emby' || 'fnos' || 'itunes' => lower,
      'jellyfin' => 'emby',
      _ when lower.contains('飞牛') => 'fnos',
      _ => null,
    };
    final rawPid = pluginId.trim();
    final rawId = id.trim();
    if (builtin != null) {
      var sid = rawId;
      if (sid.startsWith('$builtin:')) {
        sid = sid.substring(builtin.length + 1);
      } else if (rawPid.isNotEmpty && sid.startsWith('$rawPid:')) {
        sid = sid.substring(rawPid.length + 1);
      }
      return '$builtin:$sid';
    }
    String stripMarker(String s) {
      if (s.startsWith('plugin:')) return s.substring(7);
      if (s.startsWith('mf:')) return s.substring(3);
      return s;
    }

    final full = rawId.contains(':') ? rawId : '$rawPid:$rawId';
    final bareFull = stripMarker(full);
    final barePid = stripMarker(rawPid);
    if (barePid.isNotEmpty && bareFull.startsWith('$barePid:')) {
      return bareFull;
    }
    if (barePid.isNotEmpty && !rawId.contains(':')) {
      return '$barePid:$rawId';
    }
    return bareFull;
  }

  MusicTrack copyWith({String? cover, String? album, String? qualityLabel}) => MusicTrack(
    id: id,
    pluginId: pluginId,
    platform: platform,
    title: title,
    artist: artist,
    album: album ?? this.album,
    cover: cover ?? this.cover,
    durationMs: durationMs,
    qualityLabel: qualityLabel ?? this.qualityLabel,
    entitlement: entitlement,
    extraHash: extraHash,
    artistId: artistId,
    albumId: albumId,
    lxPlatform: lxPlatform,
    streamUrl: streamUrl,
    streamHeaders: streamHeaders,
    raw: raw,
  );

  Map<String, dynamic> toJson() => {
    'id': id,
    'pluginId': pluginId,
    'platform': platform,
    'title': title,
    'artist': artist,
    'album': album,
    'cover': cover,
    'durationMs': durationMs,
    'qualityLabel': qualityLabel,
    'entitlement': entitlement,
    'extraHash': extraHash,
    'artistId': artistId,
    'albumId': albumId,
    'lxPlatform': lxPlatform,
    'streamUrl': streamUrl,
    'streamHeaders': streamHeaders,
    'raw': raw,
  };

  factory MusicTrack.fromJson(Map<String, dynamic> j) => MusicTrack(
    id: (j['id'] ?? '').toString(),
    pluginId: (j['pluginId'] ?? '').toString(),
    platform: (j['platform'] ?? '').toString(),
    title: (j['title'] ?? '').toString(),
    artist: (j['artist'] ?? '').toString(),
    album: (j['album'] ?? '').toString(),
    cover: normalizeDesktopCoverUrl((j['cover'] ?? '').toString()),
    durationMs: (j['durationMs'] as num?)?.toInt() ?? 0,
    qualityLabel: (j['qualityLabel'] ?? '标准').toString(),
    entitlement: (j['entitlement'] ?? 'full').toString(),
    extraHash: j['extraHash']?.toString(),
    artistId: j['artistId']?.toString(),
    albumId: j['albumId']?.toString(),
    lxPlatform: j['lxPlatform']?.toString(),
    streamUrl: j['streamUrl']?.toString(),
    streamHeaders: ((j['streamHeaders'] as Map?) ?? const {}).map((k, v) => MapEntry(k.toString(), v.toString())),
    raw: j['raw'] is Map ? Map<String, dynamic>.from(j['raw'] as Map) : null,
  );
}

class MusicChart {
  final String id;
  final String pluginId;
  final String pluginName;
  final String name;
  final String subtitle;
  final String updatedLabel;
  final List<String> covers;
  final List<MusicTrack> tracks;

  const MusicChart({
    required this.id,
    required this.pluginId,
    required this.pluginName,
    required this.name,
    required this.subtitle,
    required this.updatedLabel,
    required this.covers,
    required this.tracks,
  });

  factory MusicChart.fromJson(Map<String, dynamic> j) => MusicChart(
    id: (j['id'] ?? '').toString(),
    pluginId: (j['pluginId'] ?? '').toString(),
    pluginName: (j['pluginName'] ?? '').toString(),
    name: (j['name'] ?? '').toString(),
    subtitle: (j['subtitle'] ?? '').toString(),
    updatedLabel: (j['updatedLabel'] ?? '').toString(),
    covers: ((j['covers'] as List?) ?? const []).map((e) => normalizeDesktopCoverUrl(e.toString())).toList(),
    tracks: ((j['tracks'] as List?) ?? const [])
        .map((e) => MusicTrack.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList(),
  );
}

class MusicPlaylist {
  final String id;
  final String pluginId;
  final String pluginName;
  final String name;
  final String subtitle;
  final String cover;
  final int trackCount;
  final String playCountText;
  final bool isSubscribed;
  final int createdAtMs;
  final List<MusicTrack> tracks;

  const MusicPlaylist({
    required this.id,
    required this.pluginId,
    required this.pluginName,
    required this.name,
    required this.subtitle,
    required this.cover,
    required this.trackCount,
    required this.playCountText,
    this.isSubscribed = false,
    this.createdAtMs = 0,
    required this.tracks,
  });

  bool get isLocal => pluginId == 'local';

  Map<String, dynamic> toJson() => {
    'id': id,
    'pluginId': pluginId,
    'pluginName': pluginName,
    'name': name,
    'subtitle': subtitle,
    'cover': cover,
    'trackCount': trackCount,
    'playCountText': playCountText,
    'isSubscribed': isSubscribed,
    'createdAtMs': createdAtMs,
    'tracks': tracks.map((t) => t.toJson()).toList(),
  };

  factory MusicPlaylist.fromJson(Map<String, dynamic> j) {
    final parsedTracks = ((j['tracks'] as List?) ?? const [])
        .whereType<Map>()
        .map((e) => MusicTrack.fromJson(Map<String, dynamic>.from(e)))
        .toList();
    final rawCount = (j['trackCount'] as num?)?.toInt();
    return MusicPlaylist(
      id: (j['id'] ?? '').toString(),
      pluginId: (j['pluginId'] ?? '').toString(),
      pluginName: (j['pluginName'] ?? '').toString(),
      name: (j['name'] ?? '').toString(),
      subtitle: (j['subtitle'] ?? '').toString(),
      cover: normalizeDesktopCoverUrl((j['cover'] ?? j['coverURL'] ?? '').toString()),
      trackCount: (rawCount != null && rawCount > 0) ? rawCount : parsedTracks.length,
      playCountText: formatCnCount((j['playCountText'] ?? '').toString()),
      isSubscribed: j['isSubscribed'] == true,
      createdAtMs: (j['createdAtMs'] as num?)?.toInt() ?? 0,
      tracks: parsedTracks,
    );
  }
}

class MacCmsSite {
  final String key;
  final String name;
  final String api;
  final bool adult;
  final bool enabled;

  const MacCmsSite({
    required this.key,
    required this.name,
    required this.api,
    this.adult = false,
    required this.enabled,
  });

  factory MacCmsSite.fromJson(Map<String, dynamic> j) => MacCmsSite(
    key: (j['key'] ?? '').toString(),
    name: (j['name'] ?? '').toString(),
    api: (j['api'] ?? '').toString(),
    adult: j['adult'] == true,
    enabled: j['enabled'] != false,
  );
}

class TvChannel {
  final String id;
  final String group;
  final String name;
  final String url;
  final String? logo;
  final int? latencyMs;

  const TvChannel({
    required this.id,
    required this.group,
    required this.name,
    required this.url,
    this.logo,
    this.latencyMs,
  });

  factory TvChannel.fromJson(Map<String, dynamic> j) => TvChannel(
    id: (j['id'] ?? '').toString(),
    group: (j['group'] ?? '默认频道').toString(),
    name: (j['name'] ?? '').toString(),
    url: (j['url'] ?? '').toString(),
    logo: j['logo']?.toString(),
    latencyMs: (j['latencyMs'] as num?)?.toInt(),
  );
}

class LivePlaylistSource {
  final String id;
  final String name;
  final String? url;
  final List<TvChannel> channels;

  const LivePlaylistSource({required this.id, required this.name, this.url, required this.channels});

  factory LivePlaylistSource.fromJson(Map<String, dynamic> j) => LivePlaylistSource(
    id: (j['id'] ?? '').toString(),
    name: (j['name'] ?? '').toString(),
    url: j['url']?.toString(),
    channels: ((j['channels'] as List?) ?? const [])
        .map((e) => TvChannel.fromJson(Map<String, dynamic>.from(e as Map)))
        .toList(),
  );
}

class WatchProgress {
  final String sid;
  final String pluginId;
  final String title;
  final String cover;
  final int epIndex;
  final int ep;
  final double sec;
  final double dur;
  final int updatedAtMs;
  final String? epTitle;

  const WatchProgress({
    required this.sid,
    required this.pluginId,
    required this.title,
    required this.cover,
    required this.epIndex,
    required this.ep,
    required this.sec,
    required this.dur,
    required this.updatedAtMs,
    this.epTitle,
  });

  double get ratio => dur > 0 ? (sec / dur).clamp(0.0, 1.0) : 0.0;

  Map<String, dynamic> toJson() => {
    'sid': sid,
    'pluginId': pluginId,
    'title': title,
    'cover': cover,
    'epIndex': epIndex,
    'ep': ep,
    'sec': sec,
    'dur': dur,
    'updatedAtMs': updatedAtMs,
    'epTitle': epTitle,
  };

  factory WatchProgress.fromJson(Map<String, dynamic> j) => WatchProgress(
    sid: (j['sid'] ?? '').toString(),
    pluginId: (j['pluginId'] ?? '').toString(),
    title: (j['title'] ?? '').toString(),
    cover: normalizeDesktopCoverUrl((j['cover'] ?? '').toString()),
    epIndex: (j['epIndex'] as num?)?.toInt() ?? 0,
    ep: (j['ep'] as num?)?.toInt() ?? 1,
    sec: (j['sec'] as num?)?.toDouble() ?? 0,
    dur: (j['dur'] as num?)?.toDouble() ?? 0,
    updatedAtMs: (j['updatedAtMs'] as num?)?.toInt() ?? 0,
    epTitle: j['epTitle']?.toString(),
  );
}

class FavoriteMedia {
  final String sid;
  final String pluginId;
  final String title;
  final String cover;
  final int updatedAtMs;

  const FavoriteMedia({
    required this.sid,
    required this.pluginId,
    required this.title,
    required this.cover,
    required this.updatedAtMs,
  });

  Map<String, dynamic> toJson() => {
    'sid': sid,
    'pluginId': pluginId,
    'title': title,
    'cover': cover,
    'updatedAtMs': updatedAtMs,
  };

  factory FavoriteMedia.fromJson(Map<String, dynamic> j) => FavoriteMedia(
    sid: (j['sid'] ?? '').toString(),
    pluginId: (j['pluginId'] ?? '').toString(),
    title: (j['title'] ?? '').toString(),
    cover: normalizeDesktopCoverUrl((j['cover'] ?? '').toString()),
    updatedAtMs: (j['updatedAtMs'] as num?)?.toInt() ?? 0,
  );
}

class HomeFolderConfig {
  final String id;
  final String name;
  final String icon;
  final List<String> sourceKeys;
  final String? lastActiveKey;
  final bool locked;

  const HomeFolderConfig({
    required this.id,
    required this.name,
    this.icon = 'folder',
    this.sourceKeys = const [],
    this.lastActiveKey,
    this.locked = false,
  });

  HomeFolderConfig copyWith({
    String? id,
    String? name,
    String? icon,
    List<String>? sourceKeys,
    String? lastActiveKey,
    bool? locked,
  }) => HomeFolderConfig(
    id: id ?? this.id,
    name: name ?? this.name,
    icon: icon ?? this.icon,
    sourceKeys: sourceKeys ?? this.sourceKeys,
    lastActiveKey: lastActiveKey ?? this.lastActiveKey,
    locked: locked ?? this.locked,
  );

  Map<String, dynamic> toJson() => {
    'id': id,
    'name': name,
    'icon': icon,
    'sourceKeys': sourceKeys,
    'lastActiveKey': lastActiveKey,
    'locked': locked,
  };

  factory HomeFolderConfig.fromJson(Map<String, dynamic> j) {
    final keys = ((j['sourceKeys'] as List?) ?? const [])
        .map((e) => e.toString().replaceFirst('site:', '').replaceFirst('plugin:', '').replaceFirst('cms:', '').trim())
        .where((e) => e.isNotEmpty)
        .toSet()
        .toList();
    final rawLast = j['lastActiveKey']
        ?.toString()
        .replaceFirst('site:', '')
        .replaceFirst('plugin:', '')
        .replaceFirst('cms:', '')
        .trim();
    return HomeFolderConfig(
      id: (j['id'] ?? '').toString(),
      name: (j['name'] ?? '文件夹').toString(),
      icon: (j['icon'] ?? 'folder').toString(),
      sourceKeys: keys,
      lastActiveKey: (rawLast != null && rawLast.isNotEmpty && keys.contains(rawLast)) ? rawLast : keys.firstOrNull,
      locked: j['locked'] == true,
    );
  }
}

const double kDanmakuMinFontSize = 12.0;
const double kDanmakuMaxFontSize = 52.0;
const double kDanmakuMinSpeed = 0.50;
const double kDanmakuMaxSpeed = 2.00;

const List<({String label, double size})> kDanmakuFontPresets = [
  (label: '小', size: 16.0),
  (label: '标准', size: 20.0),
  (label: '偏大', size: 26.0),
  (label: '大屏', size: 34.0),
  (label: '超大', size: 42.0),
  (label: '巨幕', size: 52.0),
];

const List<({String label, double speed})> kDanmakuSpeedPresets = [
  (label: '超慢', speed: 0.55),
  (label: '极慢', speed: 0.70),
  (label: '较慢', speed: 0.85),
  (label: '适中', speed: 1.00),
  (label: '较快', speed: 1.25),
  (label: '极快', speed: 1.55),
  (label: '飞速', speed: 1.95),
];

String danmakuSpeedLabel(double speed) {
  var best = kDanmakuSpeedPresets[3];
  var bestDiff = 99.0;
  for (final p in kDanmakuSpeedPresets) {
    final d = (p.speed - speed).abs();
    if (d < bestDiff) {
      bestDiff = d;
      best = p;
    }
  }
  return '${best.label} · ${speed.toStringAsFixed(2)}×';
}

class AppSettings {
  final bool darkMode;
  final String themeMode; // 'system' | 'light' | 'dark'
  final bool enableTvbox;
  final bool enableMaccms;
  final bool enableTelegram;
  final bool showAdult;
  final bool hardwareDecode;
  final bool danmakuEnabled;
  final double danmakuOpacity;
  final double danmakuTopRatio;
  final double danmakuFontSize;
  final double danmakuSpeed;
  final bool danmakuAvoidSubtitles;
  final bool hlsAdFilter;
  final double defaultPlaybackSpeed;
  final double videoVolume;
  final double musicVolume;
  final bool autoNextEpisode;
  final bool autoContinueNextDrama;
  final int prebufferEpisodes;
  final String fontPreset; // 'bundled' | 'system'
  final double novelFontSize;
  final double novelLineHeight;
  final String novelTheme; // 'default' | 'paper' | 'green' | 'dark'
  final String musicEqPreset; // 'flat' | 'bass' | 'pop' | 'rock' | 'jazz' | 'surround' | 'vocal'
  final String musicPreferredQuality; // 'standard' | 'high' | 'lossless' | 'hires'
  final String musicPlayMode; // 'loop' | 'single' | 'shuffle'
  final bool closeToTray;
  final bool onboardingCompleted;
  final List<String> homeSourceOrder;
  final List<String> hiddenHomeSources;
  final List<HomeFolderConfig> homeFolders;
  final Map<String, String> homeAliases;
  final List<String> bottomTabOrder;
  final Map<String, String> bottomTabLabels;
  final List<String> pinnedSearchSources;
  final String musicResumePolicy;
  final bool autoCheckUpdate;
  final bool autoRefreshSubscriptions;
  final int lastAutoRefreshSubsMs;
  final String updateMirrorPrefix;
  final String ignoredUpdateTag;
  final int lastUpdateCheckMs;
  final String proxyMode; // 'system' | 'manual' | 'direct'
  final String proxyUrl;
  final String dramaAspectMode; // '' 跟随片源 | 'vertical' 9:16 | 'landscape' 16:9
  final int miniWindowWidth;
  final int miniWindowHeight;
  final int miniWindowX;
  final int miniWindowY;
  final bool allowInsecurePluginUrls;
  final Map<String, dynamic>? webdav;

  const AppSettings({
    this.darkMode = true,
    this.themeMode = 'dark',
    this.enableTvbox = false,
    this.enableMaccms = false,
    this.enableTelegram = true,
    this.showAdult = false,
    this.hardwareDecode = true,
    this.danmakuEnabled = true,
    this.danmakuOpacity = 0.86,
    this.danmakuTopRatio = 0.24,
    this.danmakuFontSize = 20.0,
    this.danmakuSpeed = 1.0,
    this.danmakuAvoidSubtitles = true,
    this.hlsAdFilter = true,
    this.defaultPlaybackSpeed = 1.0,
    this.videoVolume = 1.0,
    this.musicVolume = 1.0,
    this.autoNextEpisode = true,
    this.autoContinueNextDrama = true,
    this.prebufferEpisodes = 2,
    this.fontPreset = 'bundled',
    this.novelFontSize = 16.0,
    this.novelLineHeight = 1.85,
    this.novelTheme = 'default',
    this.musicEqPreset = 'flat',
    this.musicPreferredQuality = 'high',
    this.musicPlayMode = 'loop',
    this.closeToTray = false,
    this.onboardingCompleted = false,
    this.homeSourceOrder = const [],
    this.hiddenHomeSources = const [],
    this.homeFolders = const [],
    this.homeAliases = const {},
    this.bottomTabOrder = const [],
    this.bottomTabLabels = const {},
    this.pinnedSearchSources = const [],
    this.musicResumePolicy = 'smart',
    this.autoCheckUpdate = true,
    this.autoRefreshSubscriptions = true,
    this.lastAutoRefreshSubsMs = 0,
    this.updateMirrorPrefix = '',
    this.ignoredUpdateTag = '',
    this.lastUpdateCheckMs = 0,
    this.proxyMode = 'system',
    this.proxyUrl = '',
    this.dramaAspectMode = '',
    this.miniWindowWidth = 0,
    this.miniWindowHeight = 0,
    this.miniWindowX = 0,
    this.miniWindowY = 0,
    this.allowInsecurePluginUrls = false,
    this.webdav,
  });

  ThemeMode get resolvedThemeMode => switch (themeMode) {
    'system' => ThemeMode.system,
    'light' => ThemeMode.light,
    'dark' => ThemeMode.dark,
    _ => darkMode ? ThemeMode.dark : ThemeMode.light,
  };

  AppSettings copyWith({
    bool? darkMode,
    String? themeMode,
    bool? enableTvbox,
    bool? enableMaccms,
    bool? enableTelegram,
    bool? showAdult,
    bool? hardwareDecode,
    bool? danmakuEnabled,
    double? danmakuOpacity,
    double? danmakuTopRatio,
    double? danmakuFontSize,
    double? danmakuSpeed,
    bool? danmakuAvoidSubtitles,
    bool? hlsAdFilter,
    double? defaultPlaybackSpeed,
    double? videoVolume,
    double? musicVolume,
    bool? autoNextEpisode,
    bool? autoContinueNextDrama,
    int? prebufferEpisodes,
    String? fontPreset,
    double? novelFontSize,
    double? novelLineHeight,
    String? novelTheme,
    String? musicEqPreset,
    String? musicPreferredQuality,
    String? musicPlayMode,
    bool? closeToTray,
    bool? onboardingCompleted,
    List<String>? homeSourceOrder,
    List<String>? hiddenHomeSources,
    List<HomeFolderConfig>? homeFolders,
    Map<String, String>? homeAliases,
    List<String>? bottomTabOrder,
    Map<String, String>? bottomTabLabels,
    List<String>? pinnedSearchSources,
    String? musicResumePolicy,
    bool? autoCheckUpdate,
    bool? autoRefreshSubscriptions,
    int? lastAutoRefreshSubsMs,
    String? updateMirrorPrefix,
    String? ignoredUpdateTag,
    int? lastUpdateCheckMs,
    String? proxyMode,
    String? proxyUrl,
    String? dramaAspectMode,
    int? miniWindowWidth,
    int? miniWindowHeight,
    int? miniWindowX,
    int? miniWindowY,
    bool? allowInsecurePluginUrls,
    Map<String, dynamic>? webdav,
    bool clearWebdav = false,
  }) => AppSettings(
    darkMode: darkMode ?? this.darkMode,
    themeMode: themeMode ?? this.themeMode,
    enableTvbox: enableTvbox ?? this.enableTvbox,
    enableMaccms: enableMaccms ?? this.enableMaccms,
    enableTelegram: enableTelegram ?? this.enableTelegram,
    showAdult: showAdult ?? this.showAdult,
    hardwareDecode: hardwareDecode ?? this.hardwareDecode,
    danmakuEnabled: danmakuEnabled ?? this.danmakuEnabled,
    danmakuOpacity: danmakuOpacity ?? this.danmakuOpacity,
    danmakuTopRatio: danmakuTopRatio ?? this.danmakuTopRatio,
    danmakuFontSize: danmakuFontSize ?? this.danmakuFontSize,
    danmakuSpeed: danmakuSpeed ?? this.danmakuSpeed,
    danmakuAvoidSubtitles: danmakuAvoidSubtitles ?? this.danmakuAvoidSubtitles,
    hlsAdFilter: hlsAdFilter ?? this.hlsAdFilter,
    defaultPlaybackSpeed: defaultPlaybackSpeed ?? this.defaultPlaybackSpeed,
    videoVolume: videoVolume ?? this.videoVolume,
    musicVolume: musicVolume ?? this.musicVolume,
    autoNextEpisode: autoNextEpisode ?? this.autoNextEpisode,
    autoContinueNextDrama: autoContinueNextDrama ?? this.autoContinueNextDrama,
    prebufferEpisodes: prebufferEpisodes ?? this.prebufferEpisodes,
    fontPreset: fontPreset ?? this.fontPreset,
    novelFontSize: novelFontSize ?? this.novelFontSize,
    novelLineHeight: novelLineHeight ?? this.novelLineHeight,
    novelTheme: novelTheme ?? this.novelTheme,
    musicEqPreset: musicEqPreset ?? this.musicEqPreset,
    musicPreferredQuality: musicPreferredQuality ?? this.musicPreferredQuality,
    musicPlayMode: musicPlayMode ?? this.musicPlayMode,
    closeToTray: closeToTray ?? this.closeToTray,
    onboardingCompleted: onboardingCompleted ?? this.onboardingCompleted,
    homeSourceOrder: homeSourceOrder ?? this.homeSourceOrder,
    hiddenHomeSources: hiddenHomeSources ?? this.hiddenHomeSources,
    homeFolders: homeFolders ?? this.homeFolders,
    homeAliases: homeAliases ?? this.homeAliases,
    bottomTabOrder: bottomTabOrder ?? this.bottomTabOrder,
    bottomTabLabels: bottomTabLabels ?? this.bottomTabLabels,
    pinnedSearchSources: pinnedSearchSources ?? this.pinnedSearchSources,
    musicResumePolicy: musicResumePolicy ?? this.musicResumePolicy,
    autoCheckUpdate: autoCheckUpdate ?? this.autoCheckUpdate,
    autoRefreshSubscriptions: autoRefreshSubscriptions ?? this.autoRefreshSubscriptions,
    lastAutoRefreshSubsMs: lastAutoRefreshSubsMs ?? this.lastAutoRefreshSubsMs,
    updateMirrorPrefix: updateMirrorPrefix ?? this.updateMirrorPrefix,
    ignoredUpdateTag: ignoredUpdateTag ?? this.ignoredUpdateTag,
    lastUpdateCheckMs: lastUpdateCheckMs ?? this.lastUpdateCheckMs,
    proxyMode: proxyMode ?? this.proxyMode,
    proxyUrl: proxyUrl ?? this.proxyUrl,
    dramaAspectMode: dramaAspectMode ?? this.dramaAspectMode,
    miniWindowWidth: miniWindowWidth ?? this.miniWindowWidth,
    miniWindowHeight: miniWindowHeight ?? this.miniWindowHeight,
    miniWindowX: miniWindowX ?? this.miniWindowX,
    miniWindowY: miniWindowY ?? this.miniWindowY,
    allowInsecurePluginUrls: allowInsecurePluginUrls ?? this.allowInsecurePluginUrls,
    webdav: clearWebdav ? null : (webdav ?? this.webdav),
  );

  Map<String, dynamic> toJson() => {
    'darkMode': darkMode,
    'themeMode': themeMode,
    'enableTvbox': enableTvbox,
    'enableMaccms': enableMaccms,
    'enableTelegram': enableTelegram,
    'showAdult': showAdult,
    'hardwareDecode': hardwareDecode,
    'danmakuEnabled': danmakuEnabled,
    'danmakuOpacity': danmakuOpacity,
    'danmakuTopRatio': danmakuTopRatio,
    'danmakuFontSize': danmakuFontSize,
    'danmakuSpeed': danmakuSpeed,
    'danmakuAvoidSubtitles': danmakuAvoidSubtitles,
    'hlsAdFilter': hlsAdFilter,
    'defaultPlaybackSpeed': defaultPlaybackSpeed,
    'videoVolume': videoVolume,
    'musicVolume': musicVolume,
    'autoNextEpisode': autoNextEpisode,
    'autoContinueNextDrama': autoContinueNextDrama,
    'prebufferEpisodes': prebufferEpisodes,
    'fontPreset': fontPreset,
    'novelFontSize': novelFontSize,
    'novelLineHeight': novelLineHeight,
    'novelTheme': novelTheme,
    'musicEqPreset': musicEqPreset,
    'musicPreferredQuality': musicPreferredQuality,
    'musicPlayMode': musicPlayMode,
    'closeToTray': closeToTray,
    'onboardingCompleted': onboardingCompleted,
    'homeSourceOrder': homeSourceOrder,
    'hiddenHomeSources': hiddenHomeSources,
    'homeFolders': homeFolders.map((e) => e.toJson()).toList(),
    'homeAliases': homeAliases,
    'bottomTabOrder': bottomTabOrder,
    'bottomTabLabels': bottomTabLabels,
    'pinnedSearchSources': pinnedSearchSources,
    'musicResumePolicy': musicResumePolicy,
    'autoCheckUpdate': autoCheckUpdate,
    'autoRefreshSubscriptions': autoRefreshSubscriptions,
    'lastAutoRefreshSubsMs': lastAutoRefreshSubsMs,
    'updateMirrorPrefix': updateMirrorPrefix,
    'ignoredUpdateTag': ignoredUpdateTag,
    'lastUpdateCheckMs': lastUpdateCheckMs,
    'proxyMode': proxyMode,
    'proxyUrl': proxyUrl,
    'dramaAspectMode': dramaAspectMode,
    'miniWindowWidth': miniWindowWidth,
    'miniWindowHeight': miniWindowHeight,
    'miniWindowX': miniWindowX,
    'miniWindowY': miniWindowY,
    'allowInsecurePluginUrls': allowInsecurePluginUrls,
    'webdav': webdav,
  };

  /// 与 [previous] 相比改动过的字段，供 `settings.update` 按字段更新，
  /// 避免 WebDAV 同步期间用界面手里的旧整份设置覆盖同步结果。
  Map<String, dynamic> changedFieldsSince(AppSettings previous) {
    final before = previous.toJson();
    return {
      for (final entry in toJson().entries)
        if (jsonEncode(before[entry.key]) != jsonEncode(entry.value)) entry.key: entry.value,
    };
  }

  factory AppSettings.fromJson(Map<String, dynamic> j) {
    final dark = j['darkMode'] != false;
    final rawMode = (j['themeMode'] ?? '').toString().trim().toLowerCase();
    final resolvedMode = (rawMode == 'system' || rawMode == 'light' || rawMode == 'dark')
        ? rawMode
        : (dark ? 'dark' : 'light');
    final rawNovelTheme = (j['novelTheme'] ?? 'default').toString().trim().toLowerCase();
    final resolvedNovelTheme = (rawNovelTheme == 'paper' || rawNovelTheme == 'green' || rawNovelTheme == 'dark')
        ? rawNovelTheme
        : 'default';
    return AppSettings(
      darkMode: resolvedMode == 'light' ? false : (resolvedMode == 'dark' ? true : dark),
      themeMode: resolvedMode,
      enableTvbox: j['enableTvbox'] == true,
      enableMaccms: j['enableMaccms'] == true,
      enableTelegram: j['enableTelegram'] != false,
      showAdult: j['showAdult'] == true,
      hardwareDecode: j['hardwareDecode'] != false,
      danmakuEnabled: j['danmakuEnabled'] != false,
      danmakuOpacity: (j['danmakuOpacity'] as num?)?.toDouble() ?? 0.86,
      danmakuTopRatio: (j['danmakuTopRatio'] as num?)?.toDouble() ?? 0.24,
      danmakuFontSize:
          ((j['danmakuFontSize'] as num?)?.toDouble() ?? 20.0).clamp(kDanmakuMinFontSize, kDanmakuMaxFontSize).toDouble(),
      danmakuSpeed:
          ((j['danmakuSpeed'] as num?)?.toDouble() ?? 1.0).clamp(kDanmakuMinSpeed, kDanmakuMaxSpeed).toDouble(),
      danmakuAvoidSubtitles: j['danmakuAvoidSubtitles'] != false,
      hlsAdFilter: j['hlsAdFilter'] != false,
      defaultPlaybackSpeed: (j['defaultPlaybackSpeed'] as num?)?.toDouble() ?? 1.0,
      videoVolume: ((j['videoVolume'] as num?)?.toDouble() ?? 1.0).clamp(0.0, 1.0).toDouble(),
      musicVolume: ((j['musicVolume'] as num?)?.toDouble() ?? 1.0).clamp(0.0, 1.0).toDouble(),
      autoNextEpisode: j['autoNextEpisode'] != false,
      autoContinueNextDrama: j['autoContinueNextDrama'] != false,
      prebufferEpisodes: (j['prebufferEpisodes'] as num?)?.toInt() ?? 2,
      fontPreset: (j['fontPreset'] ?? 'bundled').toString(),
      novelFontSize: ((j['novelFontSize'] as num?)?.toDouble() ?? 16.0).clamp(13.0, 24.0).toDouble(),
      novelLineHeight: ((j['novelLineHeight'] as num?)?.toDouble() ?? 1.85).clamp(1.4, 2.3).toDouble(),
      novelTheme: resolvedNovelTheme,
      musicEqPreset: (j['musicEqPreset'] ?? 'flat').toString(),
      musicPreferredQuality: (j['musicPreferredQuality'] ?? 'high').toString(),
      musicPlayMode: (j['musicPlayMode'] ?? 'loop').toString(),
      closeToTray: j['closeToTray'] == true,
      onboardingCompleted: j['onboardingCompleted'] == true,
      homeSourceOrder: ((j['homeSourceOrder'] as List?) ?? const []).map((e) => e.toString()).toList(),
      hiddenHomeSources: ((j['hiddenHomeSources'] as List?) ?? const []).map((e) => e.toString()).toList(),
      homeFolders: ((j['homeFolders'] as List?) ?? const [])
          .whereType<Map>()
          .map((e) => HomeFolderConfig.fromJson(Map<String, dynamic>.from(e)))
          .where((f) => f.id.isNotEmpty && f.sourceKeys.isNotEmpty)
          .toList(),
      homeAliases: j['homeAliases'] is Map
          ? Map<String, String>.fromEntries(
              (j['homeAliases'] as Map).entries
                  .map((e) => MapEntry(e.key.toString(), e.value.toString()))
                  .where((e) => e.value.trim().isNotEmpty),
            )
          : const {},
      bottomTabOrder: ((j['bottomTabOrder'] as List?) ?? const [])
          .map((e) => e.toString().trim())
          .where((s) => s.isNotEmpty)
          .toList(),
      bottomTabLabels: j['bottomTabLabels'] is Map
          ? Map<String, String>.fromEntries(
              (j['bottomTabLabels'] as Map).entries
                  .map((e) => MapEntry(e.key.toString().trim(), e.value.toString().trim()))
                  .where((e) => e.key.isNotEmpty && e.value.isNotEmpty),
            )
          : const {},
      pinnedSearchSources: ((j['pinnedSearchSources'] as List?) ?? const []).map((e) => e.toString()).toList(),
      musicResumePolicy: (j['musicResumePolicy'] ?? 'smart').toString(),
      autoCheckUpdate: j['autoCheckUpdate'] != false,
      autoRefreshSubscriptions: j['autoRefreshSubscriptions'] != false,
      lastAutoRefreshSubsMs: (j['lastAutoRefreshSubsMs'] as num?)?.toInt() ?? 0,
      updateMirrorPrefix: (j['updateMirrorPrefix'] ?? '').toString(),
      ignoredUpdateTag: (j['ignoredUpdateTag'] ?? '').toString(),
      lastUpdateCheckMs: (j['lastUpdateCheckMs'] as num?)?.toInt() ?? 0,
      proxyMode: () {
        final m = (j['proxyMode'] ?? 'system').toString().trim().toLowerCase();
        return (m == 'manual' || m == 'direct') ? m : 'system';
      }(),
      proxyUrl: (j['proxyUrl'] ?? '').toString().trim(),
      dramaAspectMode: () {
        final m = (j['dramaAspectMode'] ?? '').toString().trim().toLowerCase();
        return (m == 'vertical' || m == 'landscape') ? m : '';
      }(),
      miniWindowWidth: (j['miniWindowWidth'] as num?)?.toInt() ?? 0,
      miniWindowHeight: (j['miniWindowHeight'] as num?)?.toInt() ?? 0,
      miniWindowX: (j['miniWindowX'] as num?)?.toInt() ?? 0,
      miniWindowY: (j['miniWindowY'] as num?)?.toInt() ?? 0,
      allowInsecurePluginUrls: j['allowInsecurePluginUrls'] == true,
      webdav: j['webdav'] is Map ? Map<String, dynamic>.from(j['webdav'] as Map) : null,
    );
  }
}

class AppReleaseInfo {
  final String tag;
  final String version;
  final String name;
  final String notes;
  final String assetUrl;
  final String downloadUrl;
  final String assetName;
  final int assetSize;
  final String? sha256;
  final String htmlUrl;
  final String publishedAt;
  final bool isInstaller;

  const AppReleaseInfo({
    required this.tag,
    required this.version,
    required this.name,
    required this.notes,
    required this.assetUrl,
    required this.downloadUrl,
    required this.assetName,
    required this.assetSize,
    this.sha256,
    required this.htmlUrl,
    this.publishedAt = '',
    this.isInstaller = false,
  });

  factory AppReleaseInfo.fromJson(Map<String, dynamic> j) => AppReleaseInfo(
    tag: (j['tag'] ?? '').toString(),
    version: (j['version'] ?? '').toString(),
    name: (j['name'] ?? '').toString(),
    notes: (j['notes'] ?? '').toString(),
    assetUrl: (j['assetUrl'] ?? '').toString(),
    downloadUrl: (j['downloadUrl'] ?? j['assetUrl'] ?? '').toString(),
    assetName: (j['assetName'] ?? '').toString(),
    assetSize: (j['assetSize'] as num?)?.toInt() ?? 0,
    sha256: j['sha256']?.toString(),
    htmlUrl: (j['htmlUrl'] ?? '').toString(),
    publishedAt: (j['publishedAt'] ?? '').toString(),
    isInstaller: j['isInstaller'] == true || (j['assetName'] ?? '').toString().toLowerCase().endsWith('.exe'),
  );
}

class CoreLogEntry {
  final int tsMs;
  final String scope;
  final String level;
  final String message;

  const CoreLogEntry({required this.tsMs, required this.scope, required this.level, required this.message});

  factory CoreLogEntry.fromJson(Map<String, dynamic> j) => CoreLogEntry(
    tsMs: (j['tsMs'] as num?)?.toInt() ?? 0,
    scope: (j['scope'] ?? '').toString(),
    level: (j['level'] ?? 'INFO').toString(),
    message: (j['message'] ?? '').toString(),
  );
}
