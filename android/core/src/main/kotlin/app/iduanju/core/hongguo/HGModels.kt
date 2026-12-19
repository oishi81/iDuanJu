package app.iduanju.core.hongguo

data class HGSeries(
    var seriesId: String = "",
    var title: String = "",
    var cover: String = "",
    var subtitle: String? = null,
    var author: String? = null,
    var episodeCount: Int = 0,
    var duration: Int = 0,
    var playCount: Long = 0,
    var followCount: Long = 0,
    var onlineTime: Long = 0,
    var orientation: String? = null,
    var isNew: Boolean = false,
    var tags: List<String> = emptyList(),
    var rank: Int = 0,
    var isLive: Boolean = false,
)

data class HGEpisode(val ep: Int, val vid: String, val duration: Int = 0, val title: String = "", val page: String? = null, val media: String? = null)

data class VideoCategory(val id: String, val name: String, val isRank: Boolean = false, val group: String? = null, val isHome: Boolean = false)

/** Identifies a live channel across refreshes when episode numbers shift. */
data class LiveChannelKey(val number: Int, val group: String, val name: String) {
    fun find(channels: List<HGEpisode>): Int {
        val byNumber = channels.indexOfFirst { it.ep == number }
        val named = if (name.isEmpty()) emptyList() else channels.indices.filter { channels[it].title == name }
        if (named.isEmpty()) return byNumber
        val near = if (group.isEmpty()) named else named.filter { channels[it].page == group }.ifEmpty { named }
        return byNumber.takeIf { it in near } ?: near.first()
    }
}

/** One playback line (线路) of a multi-line title: same episodes, different upstream. */
/** One playback line (线路) of a multi-line title: same episodes, different upstream (`vod_play_from`). */
data class HGPlayLine(val id: String, val name: String, val episodes: List<HGEpisode>)

/** External subtitle delivered together with a stream. */
/** External subtitle delivered together with a stream (TVBox `subs`). */
data class HGSubtitle(val name: String, val url: String, val language: String? = null, val format: String? = null)

data class HGCelebrity(val id: String = "", val name: String = "", val avatar: String = "", val role: String = "", val intro: String = "", val pluginId: String? = null)

data class HGActorProfile(val actor: HGCelebrity, val related: List<HGCelebrity>)
data class HGActorWorks(val items: List<HGSeries>, val total: Int)

/** Ordered read-only content block returned by idj1 plugins (`detail().blocks`). */
sealed interface HGDetailBlock {
    val id: String
    data class Text(override val id: String, val text: String, val heading: Boolean = false) : HGDetailBlock
    data class Image(override val id: String, val url: String, val caption: String? = null) : HGDetailBlock
    data class Video(
        override val id: String,
        val url: String,
        val format: String = "mp4",
        val poster: String? = null,
        val headers: Map<String, String> = emptyMap(),
        val caption: String? = null,
    ) : HGDetailBlock
    data class Audio(
        override val id: String,
        val url: String,
        val format: String = "mp3",
        val poster: String? = null,
        val headers: Map<String, String> = emptyMap(),
        val caption: String? = null,
    ) : HGDetailBlock
}

data class HGSeriesDetail(
    var seriesId: String = "",
    var title: String = "",
    var cover: String = "",
    var desc: String = "",
    var author: String = "",
    var actors: List<String> = emptyList(),
    var onlineTime: Long = 0,
    var totalEps: Int = 0,
    var episodes: List<HGEpisode> = emptyList(),
    var relatedSeries: List<HGSeries> = emptyList(),
    var cast: List<HGCelebrity> = emptyList(),
    var tags: List<String> = emptyList(),
    var favoriteCount: Long = 0,
    var episodeLabel: String = "",
    var releaseTime: Long = 0L,
    var rating: Double = 0.0,
    var ratingCount: String = "",
    var hotText: String = "",
    var source: String = "红果短剧",
    /** All playback lines (multi-line sources); empty for single-line sources. [episodes] is always the default line. */
    /** All playback lines (TVBox / multi-line sources); empty for single-line sources. [episodes] is always the default line. */
    var lines: List<HGPlayLine> = emptyList(),
    /** Live channel list: [episodes] are channels (`page` = group name) and there is no timeline to seek. */
    var isLive: Boolean = false,
    /** Optional ordered rich-content blocks (text / image / video) for idj1 plugins. */
    var blocks: List<HGDetailBlock> = emptyList(),
    /** Optional secondary list items returned by `detail({ mode: "list", items })`. */
    var nestedItems: List<HGSeries> = emptyList(),
    /** Pagination state for `detail({ mode: "list", items, hasMore, total, nextCursor })`. */
    var nestedHasMore: Boolean = false,
    var nestedTotal: Int = 0,
    var nestedNextPage: Int = 2,
    var nestedNextCursor: String? = null,
) {
    val isUpcoming: Boolean
        get() = episodes.isEmpty() && (
            releaseTime > System.currentTimeMillis() / 1000L ||
                episodeLabel.contains("预约") ||
                episodeLabel.contains("暂未上线")
        )

    val releaseDateLabel: String?
        get() {
            if (releaseTime > 0L) {
                val cal = java.util.Calendar.getInstance().apply { timeInMillis = releaseTime * 1000L }
                val nowY = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
                val y = cal.get(java.util.Calendar.YEAR)
                val m = cal.get(java.util.Calendar.MONTH) + 1
                val d = cal.get(java.util.Calendar.DAY_OF_MONTH)
                return if (y == nowY) "预计 ${m} 月 ${d} 日上线" else "预计 ${y} 年 ${m} 月 ${d} 日上线"
            }
            val m = Regex("""(20\d{2})-(\d{1,2})-(\d{1,2})""").find(episodeLabel) ?: return null
            return "预计 ${m.groupValues[2].toInt()} 月 ${m.groupValues[3].toInt()} 日上线"
        }
}

data class HGPage(
    val items: List<HGSeries>,
    val hasMore: Boolean,
    val nextOffset: Int? = null,
    val nextCursor: String? = null,
    val sessionId: String? = null,
)

data class HGStreamAudio(
    val codec: String = "", val profile: String = "", val language: String = "",
    val channels: Int = 0, val sampleRate: Int = 0, val bitrate: Int = 0,
)

enum class HGStreamKind { mp4Clear, mp4Cenc, hls }

data class HGStream(
    val streamId: String,
    val quality: String?,
    val url: String,
    val key: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val codec: String = "",
    val size: Int = 0,
    val bitrate: Int = 0,
    val audio: HGStreamAudio? = null,
    val kind: HGStreamKind = HGStreamKind.mp4Clear,
    val backupURL: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val subtitles: List<HGSubtitle> = emptyList(),
    /** MIME hint from the source, used to pick the media source before opening the URL. */
    /** MIME hint from the source (TVBox `format`), used to pick the media source before opening the URL. */
    val format: String? = null,
    /** May lead into the local network. */
    /** May lead into the local network; false for TVBox configs without that permission. */
    val lan: Boolean = true,
    /** Optional pre-resolved/rewritten HLS playlist text (e.g. plugins decrypting out-of-band AES-128 keys). */
    val hlsManifest: String? = null,
) {
    val id: String get() = streamId
}

data class HGResolvedVideo(
    val vid: String,
    val url: String? = null,
    val key: String? = null,
    val duration: Double = 0.0,
    val expiresAt: Long = 0,
    val err: String? = null,
    val streams: List<HGStream> = emptyList(),
    var note: String? = null,
    /** External danmaku (XML / JSON) address, when the source provides one. */
    /** TVBox 弹幕 (XML / JSON) address, when the source provides one. */
    val danmaku: String? = null,
)

enum class HGRankGenre(val label: String) {
    all("全部"), human("真人剧"), comic("漫剧"), ai("AI剧");
    val subs: List<HGRankSub>
        get() = when (this) {
            all -> listOf(HGRankSub.hot, HGRankSub.recommend, HGRankSub.new, HGRankSub.hotSearch, HGRankSub.mustWatch, HGRankSub.followed, HGRankSub.zhenguo, HGRankSub.subscribe)
            human -> listOf(HGRankSub.hot, HGRankSub.recommend, HGRankSub.new, HGRankSub.hotSearch, HGRankSub.mustWatch, HGRankSub.followed)
            comic -> listOf(HGRankSub.hot, HGRankSub.recommend, HGRankSub.new, HGRankSub.hotSearch)
            ai -> listOf(HGRankSub.hot, HGRankSub.recommend, HGRankSub.new, HGRankSub.mustWatch, HGRankSub.followed, HGRankSub.hotSearch)
        }
}

enum class HGRankSub(val label: String) {
    hot("热播"), recommend("推荐"), new("新剧"), hotSearch("热搜"),
    mustWatch("必看"), followed("收藏"), zhenguo("臻果"), subscribe("预约")
}

enum class HGContentFilter(val label: String) { all("全部"), human("真人剧"), comic("漫剧"), ai("AI剧") }

data class HGFilterOption(val id: String, val name: String)
data class HGFilterRow(val type: String, val name: String, val selectType: Int, val items: List<HGFilterOption>)
data class HGPanel(val rows: List<HGFilterRow>)
data class HGWebDetail(
    var title: String = "", var cover: String = "", var intro: String = "", var tags: List<String> = emptyList(),
    var cast: List<HGCelebrity> = emptyList(), var favoriteCount: Long = 0,
    var episodeLabel: String = "", var seriesGroupId: String = "",
    var rating: Double = 0.0, var ratingCount: String = "", var hotText: String = "",
    var totalEps: Int = 0, var onlineTime: Long = 0, var episodes: List<HGEpisode> = emptyList(),
)
