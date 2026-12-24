package app.iduanju.data

import android.content.Context
import app.iduanju.music.MusicPlayMode
import app.iduanju.music.MusicTrack
import org.json.JSONArray
import org.json.JSONObject

/**
 * 音乐播放会话：当前曲目 + 队列 + 进度 + 播放模式。
 *
 * 两个用途：
 * 1. 本机持久化（独立 prefs 文件 `idj_music_session`，不在 `BACKUP_PREFS` 里）→ 重启后音乐页仍有播放控制栏、点播放接着上次进度播；
 * 2. 跨端续播：随归档走 `portable.music.playback`，按 [updatedAtMs] 取较新的一份（LWW）。
 *
 * 队列按便携曲目格式整体带一段（当前曲目附近，最多 [MAX_QUEUE_TRACKS] 首），三端（Android / 桌面 / iOS）
 * 都能不依赖本机曲库直接还原，格式与桌面端 `desktop/rust/src/sync/music.rs` 的 `playback` 一致。
 * 播放模式用跨端统一字符串（`loopAll` / `loopOne` / `shuffle`，与 iOS `MusicPlayMode` rawValue 一致；
 * 桌面端 `loop` / `single` / `shuffle` 在 [modeFromPortable] 里兼容）。
 */
internal data class MusicPlaybackSession(
    val track: MusicTrack,
    val queue: List<MusicTrack>,
    val index: Int,
    val positionSec: Double,
    val playMode: MusicPlayMode,
    val updatedAtMs: Long,
)

internal class MusicPlaybackSessionStore(private val ctx: Context) {
    private val sp get() = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): MusicPlaybackSession? = runCatching {
        val raw = sp.getString(KEY_SESSION, null) ?: return null
        decode(JSONObject(raw))
    }.getOrNull()

    fun save(session: MusicPlaybackSession?) {
        val ed = sp.edit()
        if (session == null) ed.remove(KEY_SESSION) else ed.putString(KEY_SESSION, encode(session).toString())
        ed.apply()
    }

    companion object {
        /** 不进 [AppBackup.BACKUP_PREFS]：只在 portable.music.playback 里有权威副本，避免原生段与 portable 段两份互相打架。 */
        const val PREFS_NAME = "idj_music_session"
        private const val KEY_SESSION = "session"

        /** 队列只保留当前曲目附近的一段，避免整张千首歌单塞进归档（与桌面端 `MAX_PLAYBACK_QUEUE` 一致）。 */
        const val MAX_QUEUE_TRACKS = 60

        private const val FIELD_TRACK = "track"
        private const val FIELD_QUEUE = "queue"
        private const val FIELD_INDEX = "index"
        private const val FIELD_POSITION_MS = "positionMs"
        private const val FIELD_PLAY_MODE = "playMode"
        private const val FIELD_UPDATED_AT = "updatedAtMs"

        fun modeToPortable(mode: MusicPlayMode): String = when (mode) {
            MusicPlayMode.LOOP_ALL -> "loopAll"
            MusicPlayMode.LOOP_ONE -> "loopOne"
            MusicPlayMode.SHUFFLE -> "shuffle"
        }

        fun modeFromPortable(raw: String): MusicPlayMode = when (raw.trim().lowercase()) {
            "loopall", "loop_all", "loop" -> MusicPlayMode.LOOP_ALL
            "loopone", "loop_one", "single" -> MusicPlayMode.LOOP_ONE
            "shuffle" -> MusicPlayMode.SHUFFLE
            else -> MusicPlayMode.LOOP_ALL
        }

        fun encode(session: MusicPlaybackSession): JSONObject = JSONObject()
            .put(FIELD_TRACK, AppBackup.toPortableTrackJson(session.track))
            .put(FIELD_QUEUE, JSONArray(session.queue.take(MAX_QUEUE_TRACKS).map { AppBackup.toPortableTrackJson(it) }))
            .put(FIELD_INDEX, session.index)
            .put(FIELD_POSITION_MS, (session.positionSec.coerceAtLeast(0.0) * 1000.0).toLong())
            .put(FIELD_PLAY_MODE, modeToPortable(session.playMode))
            .put(FIELD_UPDATED_AT, session.updatedAtMs)

        fun decode(obj: JSONObject?): MusicPlaybackSession? {
            val o = obj ?: return null
            val trackObj = o.optJSONObject(FIELD_TRACK) ?: return null
            val track = runCatching { AppBackup.fromPortableTrackJson(trackObj) }.getOrNull() ?: return null
            if (track.id.isBlank()) return null
            val queue = ArrayList<MusicTrack>()
            o.optJSONArray(FIELD_QUEUE)?.let { arr ->
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    runCatching { AppBackup.fromPortableTrackJson(item) }.getOrNull()
                        ?.takeIf { it.id.isNotBlank() }
                        ?.let { queue += it }
                }
            }
            val positionSec = (o.optLong(FIELD_POSITION_MS, 0L) / 1000.0).coerceAtLeast(0.0)
            return MusicPlaybackSession(
                track = track,
                queue = queue.take(MAX_QUEUE_TRACKS),
                index = o.optInt(FIELD_INDEX, 0).coerceAtLeast(0),
                positionSec = positionSec,
                playMode = modeFromPortable(o.optString(FIELD_PLAY_MODE, "")),
                updatedAtMs = o.optLong(FIELD_UPDATED_AT, 0L),
            )
        }

        /** 跨端合并：时间戳新的那份赢；时间戳相同保留本机。 */
        fun merge(local: MusicPlaybackSession?, incoming: MusicPlaybackSession?): MusicPlaybackSession? = when {
            local == null -> incoming
            incoming == null -> local
            incoming.updatedAtMs > local.updatedAtMs -> incoming
            else -> local
        }
    }
}
