package app.iduanju.music

import android.content.Context
import androidx.compose.runtime.getValue
import app.iduanju.data.MusicPlaybackSession
import app.iduanju.data.MusicPlaybackSessionStore
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.Locale

enum class MusicSourceKind(
    val id: String,
    val label: String,
    val fullName: String,
    val isNAS: Boolean = false,
) {
    NETEASE("netease", "网易云", "网易云音乐"),
    QQ("qq", "QQ音乐", "QQ 音乐"),
    KUGOU("kugou", "酷狗", "酷狗音乐"),
    QISHUI("qishui", "汽水音乐", "汽水音乐"),
    ITUNES("itunes", "iTunes", "iTunes 试听"),
    NAVIDROME("navidrome", "Navidrome", "Navidrome / OpenSubsonic", isNAS = true),
    EMBY("emby", "Emby", "Emby / Jellyfin", isNAS = true),
    FNOS("fnos", "飞牛音乐", "飞牛音乐 (fnOS)", isNAS = true),
    PLUGIN("plugin", "插件源", "自定义音乐插件");

    companion object {
        fun fromId(raw: String?): MusicSourceKind = entries.firstOrNull { it.id == raw } ?: NETEASE

        fun fromPluginId(pluginId: String): MusicSourceKind? {
            val lower = pluginId.lowercase(Locale.ROOT)
            return when {
                lower == "com.iduanju.music.netease" || lower.contains("netease") || lower.contains("163") -> NETEASE
                lower == "com.iduanju.music.qq" || lower.endsWith(".qq") || lower.contains("qqmusic") -> QQ
                lower == "com.iduanju.music.kugou" || lower.contains("kugou") -> KUGOU
                lower == "com.iduanju.music.qishui" || lower.contains("qishui") || lower.contains("luna") -> QISHUI
                else -> null
            }
        }
    }
}

enum class MusicEntitlement(val badge: String) {
    FULL("完整版"),
    PREVIEW("试听"),
    CACHED("已缓存"),
    UNKNOWN("");
}

enum class MusicAudioQuality(
    val id: String,
    val label: String,
    val shortBadge: String,
    val detail: String,
) {
    STANDARD("standard", "标准音质", "128k", "128kbps MP3/AAC · 省流秒播"),
    EXHIGH("exhigh", "极高音质", "HQ 320k", "320kbps HQ · 高品质均衡"),
    LOSSLESS("lossless", "无损 FLAC", "FLAC", "CD 级无损 FLAC · 会员推荐"),
    HIRES("hires", "Hi-Res 母带", "Hi-Res", "最高解析度母带 · 优先 Hi-Res / FLAC");

    fun platformLabel(source: MusicSourceKind): String = when (source) {
        MusicSourceKind.NETEASE -> when (this) {
            HIRES -> "Hi-Res 母带 (网易云)"
            LOSSLESS -> "FLAC 无损 (网易云)"
            EXHIGH -> "极高 320k (网易云)"
            STANDARD -> "标准 128k (网易云)"
        }
        MusicSourceKind.QQ -> when (this) {
            HIRES, LOSSLESS -> "SQ 无损 FLAC (F000)"
            EXHIGH -> "HQ 320k MP3 (M800)"
            STANDARD -> "标准 128k / AAC"
        }
        MusicSourceKind.KUGOU -> when (this) {
            HIRES, LOSSLESS -> "FLAC 无损 (酷狗)"
            EXHIGH -> "高品 320k MP3"
            STANDARD -> "标准 128k MP3"
        }
        MusicSourceKind.QISHUI -> when (this) {
            HIRES, LOSSLESS -> "优先无损 / 最高 AAC 256k"
            EXHIGH -> "极高 AAC ~256k (highest)"
            STANDARD -> "标准 AAC 128k / 64k"
        }
        MusicSourceKind.NAVIDROME, MusicSourceKind.EMBY, MusicSourceKind.FNOS -> "原始文件直通（不转码）"
        MusicSourceKind.PLUGIN -> label
        MusicSourceKind.ITUNES -> "AAC 256k（30 秒预览）"
    }

    fun platformDetail(source: MusicSourceKind): String = when (source) {
        MusicSourceKind.NETEASE -> when (this) {
            HIRES -> "24-bit / 96–192 kHz FLAC · 需黑胶 SVIP，否则自动降级"
            LOSSLESS -> "16-bit / 44.1 kHz FLAC · 需黑胶 VIP"
            EXHIGH -> "MP3 320 kbps · 免费曲目与会员通用"
            STANDARD -> "MP3 128 kbps · 省流量快速起播"
        }
        MusicSourceKind.QQ -> when (this) {
            HIRES, LOSSLESS -> "16-bit / 44.1 kHz FLAC · 需登录绿钻账号"
            EXHIGH -> "MP3 320 kbps · 需登录 QQ 音乐"
            STANDARD -> "MP3 128k / M4A 96k · 自动向下兼容"
        }
        MusicSourceKind.KUGOU -> when (this) {
            HIRES, LOSSLESS -> "FLAC 16-bit 无损 · 需酷狗会员"
            EXHIGH -> "MP3 320 kbps · 平衡听感与流量"
            STANDARD -> "MP3 128 kbps · 省流量"
        }
        MusicSourceKind.QISHUI -> when (this) {
            HIRES, LOSSLESS -> "汽水直连最高多为 AAC 256k M4A，仅曲目带无损流时输出 FLAC"
            EXHIGH -> "M4A AAC ~256 kbps · 44.1 kHz（汽水最高直连档）"
            STANDARD -> "M4A AAC 128k / 64k · 省流"
        }
        MusicSourceKind.NAVIDROME, MusicSourceKind.EMBY, MusicSourceKind.FNOS ->
            "按个人曲库原始格式（FLAC / ALAC / WAV / MP3）直接解码"
        MusicSourceKind.PLUGIN -> detail
        MusicSourceKind.ITUNES -> "Apple 公共预览流（30 秒试听）"
    }

    companion object {
        fun fromId(raw: String?): MusicAudioQuality =
            entries.firstOrNull { it.id == raw } ?: HIRES

        fun supportedQualities(source: MusicSourceKind): List<MusicAudioQuality> = when (source) {
            MusicSourceKind.NETEASE, MusicSourceKind.PLUGIN -> listOf(HIRES, LOSSLESS, EXHIGH, STANDARD)
            MusicSourceKind.QQ, MusicSourceKind.KUGOU, MusicSourceKind.QISHUI -> listOf(LOSSLESS, EXHIGH, STANDARD)
            MusicSourceKind.NAVIDROME, MusicSourceKind.EMBY, MusicSourceKind.FNOS -> listOf(HIRES)
            MusicSourceKind.ITUNES -> listOf(EXHIGH)
        }
    }
}

data class MusicTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val coverURL: String = "",
    val duration: Double = 0.0,
    val sourceId: String = MusicSourceKind.NETEASE.id,
    val sourceTrackId: String = "",
    val streamURL: String? = null,
    val qualityLabel: String = "SQ",
    val entitlementName: String = MusicEntitlement.UNKNOWN.name,
    val extraMeta: Map<String, String>? = null,
    val artistId: String? = null,
    val albumId: String? = null,
) {
    val source: MusicSourceKind get() = MusicSourceKind.fromId(sourceId)
    val entitlement: MusicEntitlement
        get() = runCatching { MusicEntitlement.valueOf(entitlementName) }.getOrDefault(MusicEntitlement.UNKNOWN)

    val primaryArtistName: String
        get() = artist.substringBefore("/").trim().ifEmpty { artist }

    val pluginId: String?
        get() = extraMeta?.get("pluginId")?.takeIf { it.isNotBlank() }

    val lxPlatform: String?
        get() = extraMeta?.get("lxPlatform")?.takeIf { it.isNotBlank() }

    val sourceDisplayLabel: String
        get() = extraMeta?.get("sourceName")?.takeIf { it.isNotBlank() }
            ?: pluginId?.let { pid ->
                if (pid.startsWith("mf:")) app.iduanju.IdjApp.instance.musicFreeStore.displayName(pid)
                else app.iduanju.IdjApp.instance.plugins.manifest(pid)?.name
            }
            ?: source.label

    val formattedDuration: String
        get() {
            val sec = duration.toInt().coerceAtLeast(0)
            return String.format(Locale.US, "%d:%02d", sec / 60, sec % 60)
        }
}

data class MusicAlbumSummary(
    val id: String,
    val name: String,
    val artist: String,
    val artistId: String?,
    val sourceId: String,
    val coverURL: String,
    val yearText: String?,
    val trackCount: Int,
)

data class MusicArtistDetail(
    val id: String,
    val name: String,
    val sourceId: String,
    val coverURL: String,
    val bio: String,
    val hotSongs: List<MusicTrack>,
    val albums: List<MusicAlbumSummary>,
)

data class MusicAlbumDetail(
    val id: String,
    val name: String,
    val artist: String,
    val artistId: String?,
    val sourceId: String,
    val coverURL: String,
    val releaseDate: String?,
    val company: String?,
    val description: String,
    val tracks: List<MusicTrack>,
)

data class MusicChart(
    val id: String,
    val name: String,
    val subtitle: String,
    val sourceId: String,
    val updatedLabel: String,
    val coverURLs: List<String>,
    val tracks: List<MusicTrack>,
    val pluginId: String? = null,
) {
    val source: MusicSourceKind get() = MusicSourceKind.fromId(sourceId)
    val displaySourceLabel: String
        get() = pluginId?.let { pid ->
            if (pid.startsWith("mf:")) app.iduanju.IdjApp.instance.musicFreeStore.displayName(pid)
            else app.iduanju.IdjApp.instance.plugins.manifest(pid)?.name
        } ?: source.label
}

data class MusicPlaylist(
    val id: String,
    val name: String,
    val subtitle: String,
    val coverURL: String = "",
    val tracks: List<MusicTrack> = emptyList(),
    val createdAtMs: Long = System.currentTimeMillis(),
    val sourceId: String? = null,
    val remoteId: String? = null,
    val trackCountHint: Int = 0,
    val playCountText: String? = null,
    val isSubscribed: Boolean = false,
    val pluginId: String? = null,
) {
    val source: MusicSourceKind? get() = sourceId?.takeIf { it.isNotBlank() }?.let { MusicSourceKind.fromId(it) }
    val isCloud: Boolean get() = (source != null || !pluginId.isNullOrBlank()) && !remoteId.isNullOrBlank()
    val displayTrackCount: Int get() = maxOf(tracks.size, trackCountHint)
    val displayCoverURL: String get() = coverURL.ifBlank { tracks.firstOrNull { it.coverURL.isNotBlank() }?.coverURL.orEmpty() }
}

data class MusicLyricLine(
    val id: Int,
    val time: Double,
    val text: String,
    val translation: String? = null,
    val romaji: String? = null,
)

data class MusicSignalPath(
    val sourceStage: String,
    val streamStage: String,
    val decodeStage: String,
    val processingStage: String = "无处理 · 原始直通",
    val outputStage: String,
    val deviceCapabilityNote: String = "",
    val isLossless: Boolean,
    val isCached: Boolean,
)

data class MusicAlternative(
    val id: String,
    val source: MusicSourceKind,
    val track: MusicTrack,
    val qualityLabel: String,
    val entitlement: MusicEntitlement,
    val streamURL: String,
    val headers: Map<String, String> = emptyMap(),
    val sourceLabel: String = "",
    val lxSourceId: String? = null,
) {
    val displaySourceName: String
        get() = sourceLabel.ifBlank { track.sourceDisplayLabel.ifBlank { source.fullName } }
}

data class MusicNASConfig(
    val id: String,
    val kindId: String,
    val name: String,
    val serverURL: String,
    val username: String,
    val passwordOrToken: String,
    val enabled: Boolean = true,
) {
    val kind: MusicSourceKind get() = MusicSourceKind.fromId(kindId)
}

data class MusicSourcePref(
    val id: String,
    val kindId: String,
    val enabled: Boolean = true,
    val customCookie: String? = null,
    val accountNickname: String? = null,
    val accountAvatarURL: String? = null,
) {
    val kind: MusicSourceKind get() = MusicSourceKind.fromId(kindId)
}

data class MusicSettings(
    val lrclibEnabled: Boolean = true,
    val musicBrainzEnabled: Boolean = true,
    val wifiOnlyCache: Boolean = true,
    val maxCacheMB: Int = 2048,
    val autoFallback: Boolean = true,
    val preferredQualityId: String? = null,
) {
    val preferredQuality: MusicAudioQuality
        get() = MusicAudioQuality.fromId(preferredQualityId)
}

object MusicLyricsParser {
    private val timeRegex = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val krcLineRegex = Regex("""^\[(\d+),(\d+)](.*)$""")
    private val krcWordTagRegex = Regex("""<[^>]+>""")
    private val creditWords = listOf("作词", "作曲", "编曲", "制作", "混音", "母带", "录音", "吉他", "和声", "出品", "监制", "词：", "曲：", "词:", "曲:")

    fun decodeHtmlEntities(input: String): String {
        if (!input.contains('&')) return input
        return input
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&quot;", "\"")
            .replace("&#34;", "\"")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
    }

    fun parse(main: String, translation: String? = null, romaji: String? = null): List<MusicLyricLine> {
        val base = parseSingle(main)
        if (base.isEmpty()) return emptyList()
        val trans = translation?.takeIf { it.isNotBlank() }?.let { parseSingle(it) }.orEmpty()
        val roma = romaji?.takeIf { it.isNotBlank() }?.let { parseSingle(it) }.orEmpty()

        return base.mapIndexed { idx, (time, text) ->
            val tMatch = trans.minByOrNull { kotlin.math.abs(it.first - time) }?.takeIf { kotlin.math.abs(it.first - time) < 0.85 }?.second
            val rMatch = roma.minByOrNull { kotlin.math.abs(it.first - time) }?.takeIf { kotlin.math.abs(it.first - time) < 0.85 }?.second
            MusicLyricLine(id = idx, time = time, text = text, translation = tMatch, romaji = rMatch)
        }
    }

    private fun parseSingle(raw: String): List<Pair<Double, String>> {
        val out = ArrayList<Pair<Double, String>>()
        for (line in decodeHtmlEntities(raw).lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val matches = timeRegex.findAll(trimmed).toList()
            if (matches.isNotEmpty()) {
                val content = timeRegex.replace(trimmed, "").trim()
                if (content.isEmpty()) continue
                for (m in matches) {
                    val min = m.groupValues[1].toDoubleOrNull() ?: continue
                    val sec = m.groupValues[2].toDoubleOrNull() ?: continue
                    val fracStr = m.groupValues[3]
                    val frac = when (fracStr.length) {
                        0 -> 0.0
                        1 -> (fracStr.toDoubleOrNull() ?: 0.0) / 10.0
                        2 -> (fracStr.toDoubleOrNull() ?: 0.0) / 100.0
                        else -> (fracStr.take(3).toDoubleOrNull() ?: 0.0) / 1000.0
                    }
                    out += (min * 60.0 + sec + frac) to content
                }
            } else {
                val km = krcLineRegex.matchEntire(trimmed) ?: continue
                val startMs = km.groupValues[1].toDoubleOrNull() ?: continue
                val text = krcWordTagRegex.replace(km.groupValues[3], "")
                    .replace("  ", " ")
                    .trim()
                if (text.isNotEmpty()) {
                    out += (startMs / 1000.0) to text
                }
            }
        }
        return out.sortedBy { it.first }
    }

    fun pickYueqianHook(lines: List<MusicLyricLine>): String? {
        val good = lines.map { it.text.trim() }.filter { t ->
            t.length in 6..26 && creditWords.none { t.contains(it) }
        }
        if (good.isEmpty()) return null
        return good[(good.size / 3).coerceAtMost(good.lastIndex)]
    }
}

data class MusicSyncMeta(
    val favAdded: Map<String, Long> = emptyMap(),
    val favDeleted: Map<String, Long> = emptyMap(),
    val recentsPlayedAt: Map<String, Long> = emptyMap(),
    val deletedPlaylists: Map<String, Long> = emptyMap(),
    val deletedNas: Map<String, Long> = emptyMap(),
    val sourceUpdatedAt: Map<String, Long> = emptyMap(),
    val sourceLoggedOutAt: Map<String, Long> = emptyMap(),
)

class MusicStore(private val ctx: Context) {
    companion object {
        const val FAVORITES_KEY = "stv.music.favorites"
        const val PLAYLISTS_KEY = "stv.music.playlists"
        const val CLOUD_PLAYLISTS_KEY = "stv.music.cloudPlaylists"
        const val RECENTS_KEY = "stv.music.recents"
        const val SOURCES_KEY = "stv.music.sources"
        const val NAS_KEY = "stv.music.nas"
        const val SETTINGS_KEY = "stv.music.settings"
        const val SYNC_META_KEY = "stv.music.syncMeta"

        data class MergedMusicState(
            val favorites: List<MusicTrack>,
            val recents: List<MusicTrack>,
            val playlists: List<MusicPlaylist>,
            val nas: List<MusicNASConfig>,
            val sources: List<MusicSourcePref>,
            val meta: MusicSyncMeta,
        )

        fun mergeState(
            localFavs: List<MusicTrack>,
            localRecents: List<MusicTrack>,
            localPlaylists: List<MusicPlaylist>,
            localNas: List<MusicNASConfig>,
            localSources: List<MusicSourcePref>,
            localMeta: MusicSyncMeta,
            incomingFavs: List<MusicTrack>,
            incomingRecents: List<MusicTrack>,
            incomingPlaylists: List<MusicPlaylist>,
            incomingNas: List<MusicNASConfig>,
            incomingSources: List<MusicSourcePref>,
            incomingMeta: MusicSyncMeta,
        ): MergedMusicState {
            val favAdded = LinkedHashMap(localMeta.favAdded)
            for ((k, v) in incomingMeta.favAdded) if (v > (favAdded[k] ?: 0L)) favAdded[k] = v
            val favDeleted = LinkedHashMap(localMeta.favDeleted)
            for ((k, v) in incomingMeta.favDeleted) if (v > (favDeleted[k] ?: 0L)) favDeleted[k] = v
            val recentsAt = LinkedHashMap(localMeta.recentsPlayedAt)
            for ((k, v) in incomingMeta.recentsPlayedAt) if (v > (recentsAt[k] ?: 0L)) recentsAt[k] = v
            val delPls = LinkedHashMap(localMeta.deletedPlaylists)
            for ((k, v) in incomingMeta.deletedPlaylists) if (v > (delPls[k] ?: 0L)) delPls[k] = v
            val delNas = LinkedHashMap(localMeta.deletedNas)
            for ((k, v) in incomingMeta.deletedNas) if (v > (delNas[k] ?: 0L)) delNas[k] = v
            val srcUpd = LinkedHashMap(localMeta.sourceUpdatedAt)
            val srcOut = LinkedHashMap(localMeta.sourceLoggedOutAt)

            // 1. Favorites with LWW tombstones
            val favById = LinkedHashMap<String, MusicTrack>()
            for (t in incomingFavs + localFavs) if (!favById.containsKey(t.id)) favById[t.id] = t
            val aliveFavIds = ArrayList<String>()
            for (id in favById.keys) {
                val a = favAdded[id] ?: 0L
                val d = favDeleted[id] ?: 0L
                if (d > 0L && a <= d) continue
                if (d > 0L && a > d) favDeleted.remove(id)
                aliveFavIds += id
            }
            aliveFavIds.sortByDescending { favAdded[it] ?: 0L }
            val mergedFavs = aliveFavIds.mapNotNull { favById[it] }
            val aliveFavSet = aliveFavIds.toHashSet()
            favAdded.keys.retainAll(aliveFavSet)

            // 2. Recents merged newest-first
            val recById = LinkedHashMap<String, MusicTrack>()
            for (t in localRecents + incomingRecents) if (!recById.containsKey(t.id)) recById[t.id] = t
            val mergedRecents = recById.keys.sortedByDescending { recentsAt[it] ?: 0L }.take(120).mapNotNull { recById[it] }

            // 3. Playlists merged by id, union tracks, honoring deletions
            val plById = LinkedHashMap<String, MusicPlaylist>()
            for (pl in localPlaylists) if (!plById.containsKey(pl.id)) plById[pl.id] = pl
            for (pl in incomingPlaylists) {
                val cur = plById[pl.id]
                if (cur != null) {
                    val seen = cur.tracks.mapTo(HashSet()) { it.id }
                    val mergedTracks = cur.tracks + pl.tracks.filter { seen.add(it.id) }
                    plById[pl.id] = cur.copy(tracks = mergedTracks, subtitle = "${mergedTracks.size} 首歌曲")
                } else {
                    plById[pl.id] = pl
                }
            }
            val mergedPlaylists = plById.values.filter { pl ->
                val d = delPls[pl.id] ?: 0L
                !(d > 0L && pl.createdAtMs <= d)
            }

            // 4. NAS configs unioned by id, honoring deletions
            val nasById = LinkedHashMap<String, MusicNASConfig>()
            for (n in incomingNas + localNas) if (!nasById.containsKey(n.id)) nasById[n.id] = n
            val mergedNas = nasById.values.filter { (delNas[it.id] ?: 0L) <= 0L }

            // 5. Music source prefs & account login cookies (LWW per platform — never wipe local login with empty remote!)
            val mergedSources = localSources.toMutableList()
            if (mergedSources.isEmpty()) mergedSources.addAll(incomingSources)
            for (inc in incomingSources) {
                val k = inc.kind.id
                val incCookie = inc.customCookie?.trim()?.takeIf { it.isNotEmpty() }
                val hasIncCookie = incCookie != null
                val incU = incomingMeta.sourceUpdatedAt[k] ?: if (hasIncCookie) 1L else 0L
                val incO = incomingMeta.sourceLoggedOutAt[k] ?: 0L

                val idx = mergedSources.indexOfFirst { it.kind == inc.kind }
                if (idx >= 0) {
                    val cur = mergedSources[idx]
                    val locCookie = cur.customCookie?.trim()?.takeIf { it.isNotEmpty() }
                    val hasLocCookie = locCookie != null
                    val locU = localMeta.sourceUpdatedAt[k] ?: if (hasLocCookie) 1L else 0L
                    val locO = localMeta.sourceLoggedOutAt[k] ?: 0L
                    val bestO = maxOf(locO, incO)
                    val bestU = maxOf(locU, incU)
                    if (bestO > 0L) srcOut[k] = bestO
                    if (bestU > 0L) srcUpd[k] = bestU

                    if (bestO > bestU) {
                        mergedSources[idx] = cur.copy(customCookie = null, accountNickname = null, accountAvatarURL = null)
                    } else if (hasIncCookie && (!hasLocCookie || incU >= locU)) {
                        mergedSources[idx] = cur.copy(
                            customCookie = incCookie,
                            accountNickname = inc.accountNickname?.takeIf { it.isNotBlank() } ?: cur.accountNickname,
                            accountAvatarURL = inc.accountAvatarURL?.takeIf { it.isNotBlank() } ?: cur.accountAvatarURL,
                        )
                    }
                } else {
                    val added = if (incO > incU) inc.copy(customCookie = null, accountNickname = null, accountAvatarURL = null) else inc
                    mergedSources.add(added)
                    if (incO > 0L) srcOut[k] = maxOf(srcOut[k] ?: 0L, incO)
                    if (incU > 0L) srcUpd[k] = maxOf(srcUpd[k] ?: 0L, incU)
                }
            }

            return MergedMusicState(
                favorites = mergedFavs,
                recents = mergedRecents,
                playlists = mergedPlaylists,
                nas = mergedNas,
                sources = mergedSources,
                meta = MusicSyncMeta(
                    favAdded = favAdded,
                    favDeleted = favDeleted,
                    recentsPlayedAt = recentsAt,
                    deletedPlaylists = delPls,
                    deletedNas = delNas,
                    sourceUpdatedAt = srcUpd,
                    sourceLoggedOutAt = srcOut,
                ),
            )
        }
    }

    private val gson = Gson()
    private val sp get() = ctx.getSharedPreferences("idj", Context.MODE_PRIVATE)
    val cacheDir: File = File(ctx.cacheDir, "MusicAudioCache").apply { mkdirs() }
    private val nasTracksCacheFile: File = File(ctx.cacheDir, "MusicNASTracks.json")
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val nasTracksByConfig = LinkedHashMap<String, List<MusicTrack>>()

    var favorites by mutableStateOf<List<MusicTrack>>(emptyList())
        private set
    var playlists by mutableStateOf<List<MusicPlaylist>>(emptyList())
        private set
    var cloudPlaylists by mutableStateOf<List<MusicPlaylist>>(emptyList())
        private set
    var syncingCloudPlaylists by mutableStateOf(false)
        private set
    var recents by mutableStateOf<List<MusicTrack>>(emptyList())
        private set
    var sourcePrefs by mutableStateOf<List<MusicSourcePref>>(emptyList())
        private set
    var nasConfigs by mutableStateOf<List<MusicNASConfig>>(emptyList())
        private set
    var syncMeta: MusicSyncMeta = MusicSyncMeta()
        private set
    var settings by mutableStateOf(MusicSettings())
        private set
    var nasTracks by mutableStateOf<List<MusicTrack>>(emptyList())
        private set
    var cacheBytes by mutableLongStateOf(0L)
        private set
    var cachedCount by mutableStateOf(0)
        private set
    private val playbackSessionStore = MusicPlaybackSessionStore(ctx)
    /** 上次播放会话（曲目/队列/进度/播放模式）：本机重启续播 + `portable.music.playback` 跨端续播。 */
    internal var playbackSession by mutableStateOf<MusicPlaybackSession?>(null)
        private set

    init {
        reloadFromPrefs()
        loadCachedNASTracksAsync()
        ioScope.launch {
            purgeLegacyDotAudioFiles()
            val (count, bytes) = computeCacheStatsOffMain()
            withContext(Dispatchers.Main) {
                cachedCount = count
                cacheBytes = bytes
            }
        }
    }

    fun reloadFromPrefs() {
        favorites = loadList(FAVORITES_KEY, object : TypeToken<List<MusicTrack>>() {}) ?: emptyList()
        playlists = loadList(PLAYLISTS_KEY, object : TypeToken<List<MusicPlaylist>>() {}) ?: emptyList()
        cloudPlaylists = loadList(CLOUD_PLAYLISTS_KEY, object : TypeToken<List<MusicPlaylist>>() {}) ?: emptyList()
        recents = loadList(RECENTS_KEY, object : TypeToken<List<MusicTrack>>() {}) ?: emptyList()
        nasConfigs = loadList(NAS_KEY, object : TypeToken<List<MusicNASConfig>>() {}) ?: emptyList()
        syncMeta = runCatching {
            sp.getString(SYNC_META_KEY, null)?.let { gson.fromJson(it, MusicSyncMeta::class.java) }
        }.getOrNull() ?: MusicSyncMeta()
        settings = runCatching {
            sp.getString(SETTINGS_KEY, null)?.let { gson.fromJson(it, MusicSettings::class.java) }
        }.getOrNull() ?: MusicSettings()

        // Zero built-in online music platforms: only external `type: "music"` plugins + personal NAS + LX scripts.
        val loadedSources = loadList(SOURCES_KEY, object : TypeToken<List<MusicSourcePref>>() {})
        sourcePrefs = loadedSources.orEmpty().filter { it.kind == MusicSourceKind.PLUGIN }
        playbackSession = playbackSessionStore.load()
        AppAudioArbiter.reloadFromPrefs()
    }

    internal fun savePlaybackSession(session: MusicPlaybackSession?) {
        playbackSession = session
        // 存整个队列，编码+写盘走后台线程（主线程每 15 秒一次的轮询里调用）
        playbackSessionStore.saveAsync(session)
    }

    val enabledOnlineSources: List<MusicSourceKind>
        get() = if (app.iduanju.IdjApp.instance.plugins.musicPlugins().isEmpty() && app.iduanju.IdjApp.instance.musicFreeStore.enabledPlugins().isEmpty()) {
            emptyList()
        } else {
            listOf(MusicSourceKind.PLUGIN)
        }

    fun cookieMap(): Map<MusicSourceKind, String> = buildMap {
        sourcePrefs.forEach { p ->
            p.customCookie?.trim()?.takeIf { it.isNotEmpty() }?.let { put(p.kind, it) }
        }
    }

    fun isSourceLoggedIn(kind: MusicSourceKind): Boolean =
        if (kind == MusicSourceKind.PLUGIN) hasAnyLoggedInSource
        else sourcePrefs.firstOrNull { it.kind == kind }?.customCookie?.trim()?.isNotEmpty() == true

    fun isTrackLoggedIn(track: MusicTrack): Boolean {
        val pid = track.pluginId?.trim().orEmpty()
        if (pid.isNotEmpty()) return app.iduanju.IdjApp.instance.pluginAccounts.isLoggedIn(pid)
        return isSourceLoggedIn(track.source)
    }

    fun isFavorite(track: MusicTrack): Boolean =
        favorites.any { it.id == track.id || (it.title == track.title && it.artist == track.artist) }

    fun toggleFavorite(track: MusicTrack) {
        val now = System.currentTimeMillis()
        val next = favorites.toMutableList()
        val idx = next.indexOfFirst { it.id == track.id || (it.title == track.title && it.artist == track.artist) }
        val added = LinkedHashMap(syncMeta.favAdded)
        val deleted = LinkedHashMap(syncMeta.favDeleted)
        if (idx >= 0) {
            val removed = next.removeAt(idx)
            val prevAdd = maxOf(added[removed.id] ?: 0L, added[track.id] ?: 0L)
            added.remove(removed.id); added.remove(track.id)
            deleted[removed.id] = maxOf(now, prevAdd + 1L)
            deleted[track.id] = maxOf(now, prevAdd + 1L)
        } else {
            val prevDel = deleted[track.id] ?: 0L
            next.add(0, track)
            added[track.id] = maxOf(now, prevDel + 1L)
            deleted.remove(track.id)
        }
        favorites = next
        syncMeta = syncMeta.copy(favAdded = added, favDeleted = deleted)
        save(FAVORITES_KEY, next)
        save(SYNC_META_KEY, syncMeta)
    }

    fun recordRecent(track: MusicTrack) {
        val now = System.currentTimeMillis()
        val next = recents.filterNot { it.id == track.id }.toMutableList()
        next.add(0, track)
        if (next.size > 120) next.subList(120, next.size).clear()
        val playedAt = LinkedHashMap(syncMeta.recentsPlayedAt)
        playedAt[track.id] = maxOf(now, (playedAt[track.id] ?: 0L) + 1L)
        val activeIds = next.mapTo(HashSet()) { it.id }
        playedAt.keys.retainAll(activeIds)
        recents = next
        syncMeta = syncMeta.copy(recentsPlayedAt = playedAt)
        save(RECENTS_KEY, next)
        save(SYNC_META_KEY, syncMeta)
    }

    fun createPlaylist(name: String, tracks: List<MusicTrack> = emptyList()): MusicPlaylist {
        val clean = name.trim().ifEmpty { "新建歌单" }
        val pl = MusicPlaylist(
            id = "pl-${System.currentTimeMillis()}-${(100..999).random()}",
            name = clean,
            subtitle = "${tracks.size} 首歌曲",
            coverURL = tracks.firstOrNull { it.coverURL.isNotBlank() }?.coverURL.orEmpty(),
            tracks = tracks,
        )
        val next = listOf(pl) + playlists
        playlists = next
        save(PLAYLISTS_KEY, next)
        return pl
    }

    fun cloneChartAsPlaylist(name: String, tracks: List<MusicTrack>): Pair<Int, Int> {
        val seen = HashSet<String>()
        val dedup = ArrayList<MusicTrack>()
        var skipped = 0
        for (t in tracks) {
            val k = "${t.title.lowercase(Locale.ROOT)}|${t.artist.lowercase(Locale.ROOT)}"
            if (seen.add(k)) dedup += t else skipped++
        }
        createPlaylist(name, dedup)
        return dedup.size to skipped
    }

    fun addTrack(track: MusicTrack, playlistId: String) {
        val next = playlists.map { pl ->
            if (pl.id != playlistId) pl
            else if (pl.tracks.any { it.id == track.id }) pl
            else {
                val updated = pl.tracks + track
                pl.copy(
                    tracks = updated,
                    subtitle = "${updated.size} 首歌曲",
                    coverURL = pl.coverURL.ifBlank { track.coverURL },
                )
            }
        }
        playlists = next
        save(PLAYLISTS_KEY, next)
    }

    fun renamePlaylist(id: String, name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val next = playlists.map { pl ->
            if (pl.id == id) pl.copy(name = clean) else pl
        }
        playlists = next
        save(PLAYLISTS_KEY, next)
    }

    fun removeTrack(trackId: String, playlistId: String) {
        val next = playlists.map { pl ->
            if (pl.id != playlistId) pl
            else {
                val updated = pl.tracks.filterNot { it.id == trackId }
                val nextCover = if (pl.coverURL.isNotBlank() && updated.any { it.coverURL == pl.coverURL }) {
                    pl.coverURL
                } else {
                    updated.firstOrNull { it.coverURL.isNotBlank() }?.coverURL.orEmpty()
                }
                pl.copy(
                    tracks = updated,
                    subtitle = "${updated.size} 首歌曲",
                    coverURL = nextCover,
                )
            }
        }
        playlists = next
        save(PLAYLISTS_KEY, next)
    }

    fun deletePlaylist(id: String) {
        val now = System.currentTimeMillis()
        val next = playlists.filterNot { it.id == id }
        val delPls = LinkedHashMap(syncMeta.deletedPlaylists)
        delPls[id] = maxOf(now, (delPls[id] ?: 0L) + 1L)
        playlists = next
        syncMeta = syncMeta.copy(deletedPlaylists = delPls)
        save(PLAYLISTS_KEY, next)
        save(SYNC_META_KEY, syncMeta)
    }

    fun setSourceEnabled(id: String, enabled: Boolean) {
        val next = sourcePrefs.map { if (it.id == id) it.copy(enabled = enabled) else it }
        sourcePrefs = next
        save(SOURCES_KEY, next)
    }

    fun moveSource(id: String, up: Boolean) {
        val idx = sourcePrefs.indexOfFirst { it.id == id }
        if (idx < 0) return
        val target = if (up) idx - 1 else idx + 1
        if (target !in sourcePrefs.indices) return
        val next = sourcePrefs.toMutableList()
        val item = next.removeAt(idx)
        next.add(target, item)
        sourcePrefs = next
        save(SOURCES_KEY, next)
    }

    fun setCookie(id: String, cookie: String?) {
        val clean = cookie?.trim()?.takeIf { it.isNotEmpty() }
        val kind = sourcePrefs.firstOrNull { it.id == id }?.kind
        val now = System.currentTimeMillis()
        val next = sourcePrefs.map {
            if (it.id == id) {
                if (clean == null) it.copy(customCookie = null, accountNickname = null, accountAvatarURL = null)
                else it.copy(customCookie = clean)
            } else it
        }
        sourcePrefs = next
        if (kind != null) {
            val upd = LinkedHashMap(syncMeta.sourceUpdatedAt)
            val out = LinkedHashMap(syncMeta.sourceLoggedOutAt)
            if (clean == null) {
                out[kind.id] = maxOf(now, (upd[kind.id] ?: 0L) + 1L)
            } else {
                upd[kind.id] = maxOf(now, (out[kind.id] ?: 0L) + 1L)
            }
            syncMeta = syncMeta.copy(sourceUpdatedAt = upd, sourceLoggedOutAt = out)
            save(SYNC_META_KEY, syncMeta)
        }
        save(SOURCES_KEY, next)
        if (clean == null && kind != null) {
            val filtered = cloudPlaylists.filterNot { it.source == kind }
            if (filtered.size != cloudPlaylists.size) {
                cloudPlaylists = filtered
                save(CLOUD_PLAYLISTS_KEY, filtered)
            }
        }
    }

    fun setSourceAccount(id: String, cookie: String, nickname: String?, avatarURL: String?) {
        val kind = sourcePrefs.firstOrNull { it.id == id }?.kind
        val now = System.currentTimeMillis()
        val next = sourcePrefs.map {
            if (it.id == id) it.copy(customCookie = cookie.trim(), accountNickname = nickname, accountAvatarURL = avatarURL)
            else it
        }
        sourcePrefs = next
        if (kind != null) {
            val upd = LinkedHashMap(syncMeta.sourceUpdatedAt)
            val prevOut = syncMeta.sourceLoggedOutAt[kind.id] ?: 0L
            upd[kind.id] = maxOf(now, prevOut + 1L)
            syncMeta = syncMeta.copy(sourceUpdatedAt = upd)
            save(SYNC_META_KEY, syncMeta)
        }
        save(SOURCES_KEY, next)
    }

    fun logoutSource(id: String) = setCookie(id, null)

    val hasAnyLoggedInSource: Boolean
        get() {
            val ia = app.iduanju.IdjApp.instance
            return ia.plugins.musicPlugins().any { ia.pluginAccounts.isLoggedIn(it.id) }
        }

    val loginFingerprint: String
        get() {
            val ia = app.iduanju.IdjApp.instance
            return ia.plugins.musicPlugins().mapNotNull { p ->
                val prof = ia.pluginAccounts.profile(p.id) ?: return@mapNotNull null
                "${p.id}:${prof.id}:${prof.nickname}"
            }.joinToString("|")
        }

    fun findPlaylistById(id: String): MusicPlaylist? =
        playlists.firstOrNull { it.id == id }
            ?: cloudPlaylists.firstOrNull { it.id == id }
            ?: MusicProviderHub.findCachedRemotePlaylist(id)

    fun updateCloudPlaylistTracks(playlistId: String, tracks: List<MusicTrack>) {
        if (tracks.isEmpty()) return
        val idx = cloudPlaylists.indexOfFirst { it.id == playlistId }
        if (idx < 0) return
        val next = cloudPlaylists.toMutableList()
        val cur = next[idx]
        next[idx] = cur.copy(tracks = tracks, trackCountHint = maxOf(cur.trackCountHint, tracks.size))
        cloudPlaylists = next
        save(CLOUD_PLAYLISTS_KEY, next)
    }

    suspend fun syncCloudPlaylists(): Int {
        val ia = app.iduanju.IdjApp.instance
        val loggedIn = ia.plugins.musicPlugins("accountPlaylists").filter { ia.pluginAccounts.isLoggedIn(it.id) }
        if (loggedIn.isEmpty()) {
            if (cloudPlaylists.isNotEmpty()) {
                cloudPlaylists = emptyList()
                save(CLOUD_PLAYLISTS_KEY, cloudPlaylists)
            }
            return 0
        }
        if (syncingCloudPlaylists) return cloudPlaylists.size
        syncingCloudPlaylists = true
        return try {
            val fetched = withContext(Dispatchers.IO) {
                loggedIn.flatMap { rec -> PluginMusic(rec.id).accountPlaylists() }
            }
            if (fetched.isNotEmpty()) {
                val existing = cloudPlaylists.associate { it.id to it.tracks }
                val merged = fetched.map { pl ->
                    if (pl.tracks.isEmpty()) {
                        val cached = existing[pl.id]
                        if (!cached.isNullOrEmpty()) pl.copy(tracks = cached) else pl
                    } else pl
                }
                cloudPlaylists = merged
                save(CLOUD_PLAYLISTS_KEY, merged)
            }
            cloudPlaylists.size
        } finally {
            syncingCloudPlaylists = false
        }
    }

    fun saveNAS(config: MusicNASConfig) {
        val next = nasConfigs.toMutableList()
        val idx = next.indexOfFirst { it.id == config.id }
        if (idx >= 0) next[idx] = config else next.add(0, config)
        val delNas = LinkedHashMap(syncMeta.deletedNas)
        delNas.remove(config.id)
        nasConfigs = next
        syncMeta = syncMeta.copy(deletedNas = delNas)
        save(NAS_KEY, next)
        save(SYNC_META_KEY, syncMeta)
    }

    fun deleteNAS(id: String) {
        val now = System.currentTimeMillis()
        val next = nasConfigs.filterNot { it.id == id }
        val delNas = LinkedHashMap(syncMeta.deletedNas)
        delNas[id] = maxOf(now, (delNas[id] ?: 0L) + 1L)
        nasConfigs = next
        nasTracksByConfig.remove(id)
        rebuildNASTracksAndPersist()
        syncMeta = syncMeta.copy(deletedNas = delNas)
        save(NAS_KEY, next)
        save(SYNC_META_KEY, syncMeta)
    }

    fun applyMergedState(merged: MergedMusicState) {
        favorites = merged.favorites
        recents = merged.recents
        playlists = merged.playlists
        nasConfigs = merged.nas
        sourcePrefs = merged.sources
        syncMeta = merged.meta
        sp.edit()
            .putString(FAVORITES_KEY, gson.toJson(favorites))
            .putString(RECENTS_KEY, gson.toJson(recents))
            .putString(PLAYLISTS_KEY, gson.toJson(playlists))
            .putString(NAS_KEY, gson.toJson(nasConfigs))
            .putString(SOURCES_KEY, gson.toJson(sourcePrefs))
            .putString(SYNC_META_KEY, gson.toJson(syncMeta))
            .commit()
    }

    fun updateNASTracks(tracks: List<MusicTrack>, configId: String? = null) {
        if (!configId.isNullOrBlank()) {
            nasTracksByConfig[configId] = tracks
            rebuildNASTracksAndPersist()
        } else {
            nasTracksByConfig.clear()
            if (tracks.isNotEmpty()) nasTracksByConfig["_default"] = tracks
            nasTracks = tracks
            persistNASTracksAsync(LinkedHashMap(nasTracksByConfig))
        }
    }

    private fun rebuildNASTracksAndPersist() {
        val validIds = nasConfigs.mapTo(HashSet()) { it.id }
        val merged = ArrayList<MusicTrack>()
        val seen = HashSet<String>()
        for (cfg in nasConfigs) {
            for (t in nasTracksByConfig[cfg.id].orEmpty()) {
                if (seen.add(t.id)) merged += t
            }
        }
        if (merged.isEmpty()) {
            for (t in nasTracksByConfig["_default"].orEmpty()) {
                if (seen.add(t.id)) merged += t
            }
        }
        nasTracks = merged
        val snapshot = LinkedHashMap<String, List<MusicTrack>>()
        nasTracksByConfig.forEach { (k, v) -> if (k in validIds || k == "_default") snapshot[k] = v }
        persistNASTracksAsync(snapshot)
    }

    private fun loadCachedNASTracksAsync() {
        ioScope.launch {
            val loaded = runCatching {
                if (!nasTracksCacheFile.isFile) return@runCatching null
                val type = object : TypeToken<Map<String, List<MusicTrack>>>() {}.type
                gson.fromJson<Map<String, List<MusicTrack>>>(nasTracksCacheFile.readText(), type)
            }.getOrNull() ?: return@launch
            if (loaded.isEmpty()) return@launch
            withContext(Dispatchers.Main) {
                if (nasTracks.isNotEmpty()) return@withContext
                val validIds = nasConfigs.mapTo(HashSet()) { it.id }
                nasTracksByConfig.clear()
                loaded.forEach { (k, v) ->
                    if (k in validIds || (k == "_default" && validIds.isNotEmpty())) {
                        nasTracksByConfig[k] = v
                    }
                }
                val merged = ArrayList<MusicTrack>()
                val seen = HashSet<String>()
                for (cfg in nasConfigs) {
                    for (t in nasTracksByConfig[cfg.id].orEmpty()) {
                        if (seen.add(t.id)) merged += t
                    }
                }
                if (merged.isEmpty()) merged += nasTracksByConfig["_default"].orEmpty()
                nasTracks = merged
            }
        }
    }

    private fun persistNASTracksAsync(snapshot: Map<String, List<MusicTrack>>) {
        ioScope.launch {
            runCatching {
                if (snapshot.isEmpty()) {
                    if (nasTracksCacheFile.exists()) nasTracksCacheFile.delete()
                } else {
                    val tmp = File(nasTracksCacheFile.parentFile, "${nasTracksCacheFile.name}.tmp")
                    tmp.writeText(gson.toJson(snapshot))
                    if (!tmp.renameTo(nasTracksCacheFile)) {
                        nasTracksCacheFile.writeText(tmp.readText())
                        tmp.delete()
                    }
                }
            }
        }
    }

    fun updateSettings(transform: (MusicSettings) -> MusicSettings) {
        settings = transform(settings)
        save(SETTINGS_KEY, settings)
    }

    // LRU Audio Cache

    private fun cacheStem(track: MusicTrack): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(track.id.toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }

    private fun detectAudioExtension(bytes: ByteArray, sourceUrl: String? = null): String? {
        if (bytes.size < 12) return null
        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        val b2 = bytes[2].toInt() and 0xFF
        val b3 = bytes[3].toInt() and 0xFF
        if (b0 == 0x3C || b0 == 0x7B) return null // reject HTML / JSON
        if (b0 == 0x66 && b1 == 0x4C && b2 == 0x61 && b3 == 0x43) return "flac"
        if (bytes[4].toInt() == 0x66 && bytes[5].toInt() == 0x74 && bytes[6].toInt() == 0x79 && bytes[7].toInt() == 0x70) return "m4a"
        if ((b0 == 0x49 && b1 == 0x44 && b2 == 0x33) || (b0 == 0xFF && (b1 and 0xE0) == 0xE0)) return "mp3"
        if (b0 == 0x52 && b1 == 0x49 && b2 == 0x46 && b3 == 0x46) return "wav"
        val ext = sourceUrl?.substringBefore('?')?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()
        return if (ext in setOf("mp3", "m4a", "flac", "aac", "wav")) ext else null
    }

    private fun purgeLegacyDotAudioFiles() {
        runCatching { cacheDir.listFiles()?.filter { it.extension.equals("audio", true) }?.forEach { it.delete() } }
    }

    fun cachedFile(track: MusicTrack): File? {
        val stem = cacheStem(track)
        for (ext in listOf("flac", "wav", "m4a", "mp3", "aac")) {
            val f = File(cacheDir, "$stem.$ext")
            if (f.isFile && f.length() > 16_000L) {
                f.setLastModified(System.currentTimeMillis())
                return f
            }
        }
        return null
    }

    fun removeCachedFile(track: MusicTrack) {
        val stem = cacheStem(track)
        ioScope.launch {
            runCatching {
                for (ext in listOf("flac", "wav", "m4a", "mp3", "aac")) {
                    File(cacheDir, "$stem.$ext").takeIf { it.exists() }?.delete()
                }
            }
            val (count, bytes) = computeCacheStatsOffMain()
            withContext(Dispatchers.Main) {
                cachedCount = count
                cacheBytes = bytes
            }
        }
    }

    /** Writes cached audio bytes + runs LRU eviction off the UI thread; only updates Compose counters on Main. */
    fun cacheAudioBytesOffMain(bytes: ByteArray, track: MusicTrack, sourceUrl: String? = null) {
        if (bytes.size < 16_000) return
        val ext = detectAudioExtension(bytes, sourceUrl) ?: return
        val maxMB = settings.maxCacheMB
        runCatching {
            val stem = cacheStem(track)
            for (oldExt in listOf("flac", "wav", "m4a", "mp3", "aac")) {
                if (oldExt != ext) File(cacheDir, "$stem.$oldExt").takeIf { it.exists() }?.delete()
            }
            val f = File(cacheDir, "$stem.$ext")
            f.writeBytes(bytes)
            evictCacheIfNeeded(maxMB)
        }
        val (count, totalBytes) = computeCacheStatsOffMain()
        ioScope.launch(Dispatchers.Main) {
            cachedCount = count
            cacheBytes = totalBytes
        }
    }

    fun cacheAudioBytes(bytes: ByteArray, track: MusicTrack, sourceUrl: String? = null) {
        ioScope.launch { cacheAudioBytesOffMain(bytes, track, sourceUrl) }
    }

    fun clearCache() {
        cachedCount = 0
        cacheBytes = 0L
        ioScope.launch {
            runCatching { cacheDir.listFiles()?.forEach { it.delete() } }
            val (count, bytes) = computeCacheStatsOffMain()
            withContext(Dispatchers.Main) {
                cachedCount = count
                cacheBytes = bytes
            }
        }
    }

    fun refreshCacheStats() {
        ioScope.launch {
            val (count, bytes) = computeCacheStatsOffMain()
            withContext(Dispatchers.Main) {
                cachedCount = count
                cacheBytes = bytes
            }
        }
    }

    private fun computeCacheStatsOffMain(): Pair<Int, Long> {
        val files = cacheDir.listFiles()?.filter { it.isFile }.orEmpty()
        return files.size to files.sumOf { it.length() }
    }

    private fun evictCacheIfNeeded(maxCacheMB: Int = settings.maxCacheMB) {
        val maxBytes = maxCacheMB.coerceAtLeast(128).toLong() * 1024L * 1024L
        val files = cacheDir.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() }.orEmpty()
        var total = files.sumOf { it.length() }
        for (f in files) {
            if (total <= maxBytes) break
            val len = f.length()
            if (f.delete()) total -= len
        }
    }

    val formattedCacheSize: String
        get() {
            val mb = cacheBytes.toDouble() / (1024.0 * 1024.0)
            return if (mb >= 1024.0) String.format(Locale.US, "%.2f GB", mb / 1024.0)
            else String.format(Locale.US, "%.1f MB", mb)
        }

    private fun <T> loadList(key: String, type: TypeToken<T>): T? = runCatching {
        sp.getString(key, null)?.let { gson.fromJson<T>(it, type.type) }
    }.getOrNull()

    private fun save(key: String, value: Any) {
        sp.edit().putString(key, gson.toJson(value)).apply()
    }
}
