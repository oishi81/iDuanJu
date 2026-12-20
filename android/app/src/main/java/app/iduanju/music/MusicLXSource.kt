package app.iduanju.music

import android.content.Context
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.whl.quickjs.android.QuickJSLoader
import com.whl.quickjs.wrapper.JSCallFunction
import com.whl.quickjs.wrapper.JSObject
import com.whl.quickjs.wrapper.QuickJSContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.net.URLEncoder
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

// ── LX Music (洛雪音乐) Custom Source Models ─────────────────────────────

data class LXDeclaredPlatform(
    val name: String,
    val type: String = "music",
    val actions: List<String> = listOf("musicUrl"),
    val qualitys: List<String> = listOf("128k", "320k"),
)

data class LXMusicSourceConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val description: String = "",
    val version: String = "1.0.0",
    val author: String = "",
    val homepage: String = "",
    val sourceURL: String? = null,
    val script: String,
    val enabled: Boolean = true,
    val sources: Map<String, LXDeclaredPlatform> = emptyMap(),
    val addedAt: Long = System.currentTimeMillis(),
) {
    val platformBadges: List<String>
        get() {
            val map = listOf("wy" to "网易云", "tx" to "QQ", "kg" to "酷狗", "kw" to "酷我", "mg" to "咪咕", "qs" to "汽水", "local" to "本地")
            val out = mutableListOf<String>()
            for ((k, label) in map) if (sources.containsKey(k)) out += label
            for (k in sources.keys.sorted()) if (map.none { it.first == k }) {
                out += sources[k]?.name?.takeIf { it.isNotBlank() } ?: k
            }
            return out
        }

    val qualitySummary: String
        get() {
            val order = listOf("master", "hires", "flac24bit", "flac", "320k", "128k")
            val all = sources.values.flatMap { it.qualitys }.map { it.lowercase(Locale.ROOT) }.toSet()
            val sorted = order.filter { it in all }
            return if (sorted.isEmpty()) "标准" else sorted.joinToString(" / ")
        }

    fun supports(lxKey: String, action: String): Boolean {
        val p = sources[lxKey] ?: return false
        return p.actions.isEmpty() || action in p.actions
    }
}

data class LXScriptHeaderMeta(
    val name: String,
    val description: String,
    val version: String,
    val author: String,
    val homepage: String,
) {
    companion object {
        fun parse(script: String, fallbackName: String = "洛雪自定义音源"): LXScriptHeaderMeta {
            fun extract(tag: String): String {
                val re = Regex("@$tag\\s+([^\\r\\n*]+)", RegexOption.IGNORE_CASE)
                return re.find(script)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            }
            val n = extract("name")
            return LXScriptHeaderMeta(
                name = n.ifBlank { fallbackName },
                description = extract("description"),
                version = extract("version"),
                author = extract("author"),
                homepage = extract("homepage"),
            )
        }
    }
}

// ── Store (Local-only, zero server) ──────────────────────────────────────

class LXMusicSourceStore(context: Context) {
    private val appContext = context.applicationContext
    private val sp = appContext.getSharedPreferences("idj_music_lx", Context.MODE_PRIVATE)
    private val file = File(appContext.filesDir, "music_lx_sources.json")
    private val gson = Gson()

    var sources by mutableStateOf<List<LXMusicSourceConfig>>(loadFromDisk())
        private set

    var preferLXSource by mutableStateOf(sp.getBoolean("prefer_lx", false))
        private set

    private fun loadFromDisk(): List<LXMusicSourceConfig> = runCatching {
        if (!file.isFile) return emptyList()
        val type = object : TypeToken<List<LXMusicSourceConfig>>() {}.type
        gson.fromJson<List<LXMusicSourceConfig>>(file.readText(), type) ?: emptyList()
    }.getOrDefault(emptyList())

    private fun persist(list: List<LXMusicSourceConfig>) {
        val json = gson.toJson(list)
        runCatching { file.writeText(json) }
    }

    fun setPrefer(on: Boolean) {
        preferLXSource = on
        sp.edit().putBoolean("prefer_lx", on).apply()
    }

    fun reloadFromDisk() {
        preferLXSource = sp.getBoolean("prefer_lx", false)
        sources = loadFromDisk()
    }

    fun mergeFromSync(incoming: List<LXMusicSourceConfig>, prefer: Boolean?) {
        if (prefer != null) setPrefer(prefer)
        if (incoming.isEmpty()) return
        val next = sources.toMutableList()
        var changed = false
        for (item in incoming) {
            if (item.script.isBlank()) continue
            val idx = next.indexOfFirst {
                it.id == item.id ||
                    (!item.sourceURL.isNullOrBlank() && it.sourceURL == item.sourceURL) ||
                    (it.name == item.name && it.author == item.author)
            }
            if (idx >= 0) {
                if (item.addedAt >= next[idx].addedAt) {
                    next[idx] = item
                    changed = true
                }
            } else {
                next.add(item)
                changed = true
            }
        }
        if (changed) {
            sources = next
            persist(next)
        }
    }

    fun snapshotForResolver(): Pair<List<LXMusicSourceConfig>, Boolean> =
        sources.filter { it.enabled } to preferLXSource

    suspend fun importScript(
        raw: String,
        sourceURL: String? = null,
        fallbackName: String? = null,
    ): LXMusicSourceConfig {
        val trimmed = raw.trimStart('\uFEFF').trim()
        require(trimmed.isNotEmpty()) { "脚本内容为空" }
        require(trimmed.length <= 4 * 1024 * 1024) { "脚本体积超过 4 MB 限制" }
        val meta = LXScriptHeaderMeta.parse(trimmed, fallbackName ?: "洛雪自定义音源")
        val probed = LXMusicRuntime.probe(trimmed, meta)
        val existing = sources.firstOrNull { cfg ->
            (!sourceURL.isNullOrBlank() && cfg.sourceURL == sourceURL) ||
                (cfg.name == meta.name && cfg.author == meta.author)
        }
        val cfg = LXMusicSourceConfig(
            id = existing?.id ?: UUID.randomUUID().toString(),
            name = meta.name,
            description = meta.description,
            version = meta.version.ifBlank { "1.0.0" },
            author = meta.author,
            homepage = meta.homepage,
            sourceURL = sourceURL,
            script = trimmed,
            enabled = existing?.enabled ?: true,
            sources = probed,
            addedAt = existing?.addedAt ?: System.currentTimeMillis(),
        )
        val next = sources.toMutableList()
        val idx = next.indexOfFirst { it.id == cfg.id }
        if (idx >= 0) next[idx] = cfg else next.add(0, cfg)
        sources = next
        withContext(Dispatchers.IO) { persist(next) }
        return cfg
    }

    suspend fun importFromUrl(urlString: String): LXMusicSourceConfig {
        val clean = urlString.trim()
        val uri = runCatching { URI(clean) }.getOrNull()
        val scheme = uri?.scheme?.lowercase(Locale.ROOT).orEmpty()
        require(scheme == "http" || scheme == "https") { "请输入合法的 http/https 音源脚本链接（.js）" }
        require(!LXMusicRuntime.isBlockedHost(uri?.host.orEmpty())) { "拒绝访问本机或内网地址" }
        val body = withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url(clean)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36")
                .build()
            LXMusicRuntime.httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("下载失败（HTTP ${resp.code}）")
                resp.body?.string().orEmpty()
            }
        }
        val fallback = clean.substringAfterLast('/').substringBefore('?').substringBeforeLast('.').ifBlank { "洛雪自定义音源" }
        return importScript(body, sourceURL = clean, fallbackName = fallback)
    }

    suspend fun refresh(cfg: LXMusicSourceConfig): LXMusicSourceConfig {
        return if (!cfg.sourceURL.isNullOrBlank()) importFromUrl(cfg.sourceURL)
        else importScript(cfg.script, sourceURL = null, fallbackName = cfg.name)
    }

    fun setEnabled(id: String, on: Boolean) {
        val next = sources.map { if (it.id == id) it.copy(enabled = on) else it }
        sources = next
        persist(next)
    }

    fun promote(id: String) {
        val idx = sources.indexOfFirst { it.id == id }
        if (idx <= 0) return
        val next = sources.toMutableList()
        val item = next.removeAt(idx)
        next.add(0, item)
        sources = next
        persist(next)
    }

    fun remove(id: String) {
        val next = sources.filterNot { it.id == id }
        sources = next
        persist(next)
    }
}

// ── QuickJS Runtime (LX Music v2 Spec) ───────────────────────────────────

object LXMusicRuntime {
    @Volatile private var qjsLoaded = false

    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun lxSourceKey(kind: MusicSourceKind): String? = when (kind) {
        MusicSourceKind.NETEASE -> "wy"
        MusicSourceKind.QQ -> "tx"
        MusicSourceKind.KUGOU -> "kg"
        MusicSourceKind.QISHUI -> "qs"
        else -> null
    }

    fun lxSourceKey(track: MusicTrack): String? {
        track.lxPlatform?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }?.let { return it }
        lxSourceKey(track.source)?.let { return it }
        val hint = listOfNotNull(track.pluginId, track.sourceDisplayLabel).joinToString(" ").lowercase(Locale.ROOT)
        return when {
            "netease" in hint || "网易" in hint -> "wy"
            "qq" in hint || "tx" in hint -> "tx"
            "kugou" in hint || "酷狗" in hint -> "kg"
            "kuwo" in hint || "酷我" in hint -> "kw"
            "migu" in hint || "咪咕" in hint -> "mg"
            "qishui" in hint || "汽水" in hint -> "qs"
            else -> null
        }
    }

    fun qualityCandidates(quality: MusicAudioQuality, declared: List<String>): List<String> {
        // 「实用优先」：很多洛雪脚本（如宇宙音源）拿不到 hires/flac24bit/master 档位，会逐个
        // 超时（上游 404 或返回低码率被 validate 拒）；6 档串行尝试能超 20s 沙箱预算 → 整曲解析失败。
        // 先把 flac / 320k / 128k 排前面，拿到可播链接就返回。
        val base = when (quality) {
            MusicAudioQuality.HIRES ->
                listOf("flac", "320k", "128k", "hires", "flac24bit", "master", "atmos", "192k")
            MusicAudioQuality.LOSSLESS -> listOf("flac", "320k", "128k", "hires", "flac24bit")
            MusicAudioQuality.EXHIGH -> listOf("320k", "128k", "flac")
            MusicAudioQuality.STANDARD -> listOf("128k", "320k", "flac")
        }
        if (declared.isEmpty()) return base
        val set = declared.map { it.lowercase(Locale.ROOT) }.toSet()
        val filtered = base.filter { it in set }
        return filtered.ifEmpty {
            declared.sortedBy { d -> base.indexOf(d.lowercase(Locale.ROOT)).let { if (it < 0) 99 else it } }.take(3)
        }
    }

    fun qualityDisplayBadge(lxQuality: String, sourceName: String): String {
        val q = when (lxQuality.lowercase(Locale.ROOT)) {
            "master" -> "臻品母带"
            "hires", "flac24bit" -> "Hi-Res 24bit"
            "spatial", "atmos", "atmos_plus" -> "空间音频"
            "flac" -> "FLAC 无损"
            "320k" -> "HQ 320k"
            "192k" -> "192k"
            else -> "128k"
        }
        return "$q · $sourceName"
    }

    fun isBlockedHost(host: String): Boolean {
        val h = host.trim().lowercase(Locale.ROOT)
        if (h.isEmpty() || h == "localhost" || h == "0.0.0.0" || h == "::1" || h.endsWith(".local")) return true
        if (h.startsWith("127.") || h.startsWith("10.") || h.startsWith("169.254.") || h.startsWith("192.168.")) return true
        if (h.startsWith("172.")) {
            val parts = h.split('.')
            val second = parts.getOrNull(1)?.toIntOrNull()
            if (second != null && second in 16..31) return true
        }
        return false
    }

    suspend fun probe(script: String, meta: LXScriptHeaderMeta): Map<String, LXDeclaredPlatform> =
        withContext(Dispatchers.IO) {
            val raw = runJS(script, meta, "globalThis.__lxGetInited()", timeoutSec = 10)
            val obj = raw as? JSONObject ?: error("脚本未返回有效的初始化结果")
            val hasHandler = obj.optBoolean("hasHandler", false)
            val inited = obj.optJSONObject("inited")
            val sourcesObj = inited?.optJSONObject("sources")
            require(hasHandler && sourcesObj != null && sourcesObj.length() > 0) {
                "未检测到标准洛雪音源协议（需调用 lx.on(EVENT_NAMES.request, ...) 与 lx.send(EVENT_NAMES.inited, { sources })）"
            }
            val parsed = LinkedHashMap<String, LXDeclaredPlatform>()
            val keys = sourcesObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val info = sourcesObj.optJSONObject(k) ?: continue
                val actions = mutableListOf<String>()
                info.optJSONArray("actions")?.let { arr -> for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(actions::add) }
                val qualitys = mutableListOf<String>()
                info.optJSONArray("qualitys")?.let { arr -> for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(qualitys::add) }
                parsed[k.lowercase(Locale.ROOT)] = LXDeclaredPlatform(
                    name = info.optString("name", k).ifBlank { k },
                    type = info.optString("type", "music"),
                    actions = actions.ifEmpty { listOf("musicUrl") },
                    qualitys = qualitys.ifEmpty { listOf("128k", "320k") },
                )
            }
            require(parsed.isNotEmpty()) { "脚本声明的音源列表为空" }
            parsed
        }

    suspend fun resolveFromSource(
        cfg: LXMusicSourceConfig,
        track: MusicTrack,
        preferredQuality: MusicAudioQuality,
        requireEnabled: Boolean = true,
        budgetMs: Long = 15_000,
    ): MusicProviderHub.ResolvedAudio? = withContext(Dispatchers.IO) {
        val lxKey = lxSourceKey(track) ?: return@withContext null
        if (requireEnabled && !cfg.enabled) return@withContext null
        if (!cfg.supports(lxKey, "musicUrl")) return@withContext null
        val declaredQ = cfg.sources[lxKey]?.qualitys.orEmpty()
        val tiers = qualityCandidates(preferredQuality, declaredQ)
        if (tiers.isEmpty()) return@withContext null
        val meta = LXScriptHeaderMeta(cfg.name, cfg.description, cfg.version, cfg.author, cfg.homepage)
        val batch = org.json.JSONArray()
        for (q in tiers) {
            batch.put(JSONObject().put("quality", q).put("payload", JSONObject(buildPayload(lxKey, "musicUrl", track, q))))
        }
        // 预算：首档 flac 通常 1~3s 就能拿到链接；档位试完由 JS 侧按 deadline 收尾。
        // 10s 对安妮这类「通用网关失败再回退酷我」的脚本不够（实测 8~15s）→ 放宽到 15s。
        // 整段超时按 budgetMs + 8s 兜底，上限 30s。
        val jsDeadlineMs = budgetMs.coerceIn(4_000L, 15_000L)
        val hardTimeoutSec = ((budgetMs + 8_000L) / 1000L).coerceIn(8L, 30L)
        val res = runCatching {
            runJS(cfg.script, meta, "globalThis.__lxDispatchFirst($batch, $jsDeadlineMs)", timeoutSec = hardTimeoutSec)
        }.getOrNull()
        if (res is JSONObject) {
            val q = res.optString("quality")
            val rawResult = res.opt("result")
            if (q.isNotBlank() && rawResult != null) {
                parseMusicUrlResult(rawResult, track, q, cfg.name)?.let { return@withContext it }
            }
        }
        null
    }

    /// 快速探测音频直链是否真的可播：只请求 0~0 字节（Range），不整段下载。
    /// 判据：HTTP 2xx 且 Content-Type 不是 HTML / JSON 错误页（网易云外链对翻唱会 200 返回 404 页面）。
    /// 桌面端同名逻辑见 rust/src/state/music.rs::lx_url_playable；安卓此前没有，死链会直接交给
    /// ExoPlayer 干等到超时才报错（表现就是「等很久然后说源不可用」）。
    private val probeClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(9, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun isPlayable(url: String, headers: Map<String, String>): Boolean {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        val host = runCatching { URI(url).host ?: "" }.getOrDefault("")
        if (isBlockedHost(host)) return false
        val req = Request.Builder().url(url)
            .header("Range", "bytes=0-0")
            .header("Accept", "*/*")
        headers.forEach { (k, v) -> runCatching { req.header(k, v) } }
        val resp = runCatching { probeClient.newCall(req.build()).execute() }.getOrNull() ?: return false
        resp.use { r ->
            if (!r.isSuccessful) return false
            val ct = (r.header("Content-Type") ?: "").lowercase(Locale.ROOT)
            if (ct.contains("text/html") || ct.contains("application/json")) return false
            val body = runCatching { r.peekBody(1).bytes() }.getOrDefault(ByteArray(0))
            return body.isNotEmpty()
        }
    }

    suspend fun resolveAudio(
        track: MusicTrack,
        preferredQuality: MusicAudioQuality,
        sources: List<LXMusicSourceConfig>,
        excludingUrl: String = "",
        totalBudgetMs: Long = 35_000,
    ): MusicProviderHub.ResolvedAudio? = withContext(Dispatchers.IO) {
        if (sources.isEmpty()) return@withContext null
        val deadline = System.currentTimeMillis() + totalBudgetMs
        for (cfg in sources) {
            val remaining = deadline - System.currentTimeMillis()
            if (remaining < 5_000) break
            val resolved = resolveFromSource(
                cfg, track, preferredQuality,
                requireEnabled = true,
                budgetMs = minOf(remaining, 15_000L),
            ) ?: continue
            if (excludingUrl.isNotBlank() && resolved.url == excludingUrl) continue
            // 探一字节确认真能出音频，探不通就换下一个音源（否则会把死链交给播放器干等）
            if (!isPlayable(resolved.url, resolved.headers)) {
                android.util.Log.w("LXMusic", "音源「${cfg.name}」返回的直链不可播，继续下一个：${resolved.url.take(90)}")
                continue
            }
            return@withContext resolved
        }
        null
    }

    suspend fun resolveLyrics(
        track: MusicTrack,
        sources: List<LXMusicSourceConfig>,
    ): List<MusicLyricLine> = withContext(Dispatchers.IO) {
        val lxKey = lxSourceKey(track) ?: return@withContext emptyList()
        if (sources.isEmpty()) return@withContext emptyList()
        for (cfg in sources) {
            if (!cfg.enabled || !cfg.supports(lxKey, "lyric")) continue
            val meta = LXScriptHeaderMeta(cfg.name, cfg.description, cfg.version, cfg.author, cfg.homepage)
            val payload = buildPayload(lxKey, "lyric", track, "128k")
            val res = runCatching { runJS(cfg.script, meta, "globalThis.__lxDispatch($payload)", timeoutSec = 12) }.getOrNull()
            when (res) {
                is JSONObject -> {
                    val main = res.optString("lyric").ifBlank { res.optString("lxlyric") }
                    val trans = res.optString("tlyric").takeIf { it.isNotBlank() }
                    val roma = res.optString("rlyric").takeIf { it.isNotBlank() }
                    if (main.isNotBlank()) {
                        val parsed = MusicLyricsParser.parse(main, trans, roma)
                        if (parsed.isNotEmpty()) return@withContext parsed
                    }
                }
                is String -> if (res.isNotBlank()) {
                    val parsed = MusicLyricsParser.parse(res)
                    if (parsed.isNotEmpty()) return@withContext parsed
                }
            }
        }
        emptyList()
    }

    private fun buildPayload(lxKey: String, action: String, track: MusicTrack, quality: String): String {
        val hash = track.extraMeta?.get("hash")?.takeIf { it.isNotBlank() }
            ?: track.extraMeta?.get("strMediaMid")?.takeIf { it.isNotBlank() }
            ?: track.sourceTrackId
        val metaObj = JSONObject()
            .put("songId", track.sourceTrackId)
            .put("albumName", track.album)
            .put("picUrl", track.coverURL)
        val musicInfo = JSONObject()
            .put("id", track.sourceTrackId)
            .put("songmid", track.sourceTrackId)
            .put("name", track.title)
            .put("singer", track.artist)
            .put("albumName", track.album)
            .put("interval", track.formattedDuration)
            .put("source", lxKey)
            .put("img", track.coverURL)
        if (lxKey == "tx") {
            musicInfo.put("strMediaMid", hash)
            metaObj.put("strMediaMid", hash)
        } else if (lxKey == "kg") {
            musicInfo.put("hash", hash)
            metaObj.put("hash", hash)
            track.albumId?.let {
                musicInfo.put("albumId", it)
                metaObj.put("albumId", it)
            }
        }
        musicInfo.put("meta", metaObj)
        return JSONObject()
            .put("source", lxKey)
            .put("action", action)
            .put("info", JSONObject().put("type", quality).put("musicInfo", musicInfo))
            .toString()
    }

    private fun parseMusicUrlResult(
        raw: Any,
        track: MusicTrack,
        lxQuality: String,
        sourceName: String,
    ): MusicProviderHub.ResolvedAudio? {
        var urlStr: String? = null
        val headers = LinkedHashMap<String, String>()
        when (raw) {
            is String -> urlStr = raw.trim()
            is JSONObject -> {
                urlStr = raw.optString("url").ifBlank { raw.optString("musicUrl").ifBlank { raw.optString("data") } }.trim()
                raw.optJSONObject("headers")?.let { h ->
                    val keys = h.keys()
                    while (keys.hasNext()) { val k = keys.next(); headers[k] = h.optString(k) }
                }
            }
        }
        val u = urlStr?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return null
        val host = runCatching { URI(u).host }.getOrNull().orEmpty()
        if (isBlockedHost(host)) return null
        return MusicProviderHub.ResolvedAudio(
            url = u,
            headers = headers,
            actualSource = track.source,
            qualityLabel = qualityDisplayBadge(lxQuality, sourceName),
            entitlement = MusicEntitlement.FULL,
            isCached = false,
        )
    }

    private fun prelude(meta: LXScriptHeaderMeta, rawScript: String): String {
        val infoJson = JSONObject()
            .put("name", meta.name)
            .put("description", meta.description)
            .put("version", meta.version)
            .put("author", meta.author)
            .put("homepage", meta.homepage)
            .put("rawScript", rawScript)
            .toString()
        return """
        (function(g) {
          const EVENT_NAMES = { request: 'request', inited: 'inited', updateAlert: 'updateAlert' };
          let _requestHandler = null;
          let _initedData = null;
          let _updateAlert = null;
          let _dispatching = false;
          function lxCall(name, args) {
            const raw = g.__lxHost(name, JSON.stringify(args || {}));
            if (typeof raw === 'string' && raw.startsWith('__ERR__')) throw new Error(raw.slice(7));
            return raw ? JSON.parse(raw) : null;
          }
          function bytesFromAny(obj) {
            if (obj instanceof Uint8Array) return obj;
            if (ArrayBuffer.isView(obj)) return new Uint8Array(obj.buffer, obj.byteOffset, obj.byteLength);
            if (obj instanceof ArrayBuffer) return new Uint8Array(obj);
            if (Array.isArray(obj)) return new Uint8Array(obj);
            return new Uint8Array(0);
          }
          function toBase64(data) {
            if (typeof data === 'string') return lxCall('b64.enc', { text: data, enc: 'utf8' });
            const u8 = bytesFromAny(data);
            let bin = '';
            for (let i = 0; i < u8.length; i++) bin += String.fromCharCode(u8[i]);
            return lxCall('b64.enc', { text: bin, enc: 'latin1' });
          }
          function fromBase64(b64) {
            const bin = lxCall('b64.dec', { b64: String(b64 || ''), enc: 'latin1' });
            const out = new Uint8Array(bin.length);
            for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i) & 0xff;
            out.toString = (fmt) => lxBufToString(out, fmt);
            return out;
          }
          function lxBufFrom(data, encoding) {
            if (data instanceof Uint8Array || Array.isArray(data)) {
              const c = new Uint8Array(data);
              c.toString = (fmt) => lxBufToString(c, fmt);
              return c;
            }
            const enc = String(encoding || 'utf8').toLowerCase();
            const b64 = lxCall('b64.enc', { text: String(data || ''), enc: enc === 'utf-8' ? 'utf8' : enc });
            return fromBase64(b64);
          }
          function lxBufToString(buf, format) {
            const enc = String(format || 'utf8').toLowerCase();
            const b64 = toBase64(buf);
            if (enc === 'base64') return b64;
            return lxCall('b64.dec', { b64: b64, enc: enc === 'utf-8' ? 'utf8' : enc });
          }
          if (typeof g.Buffer === 'undefined') {
            g.Buffer = {
              from: (d, e) => lxBufFrom(d, e),
              alloc: (size, fill) => {
                const out = new Uint8Array(Number(size) || 0);
                if (fill !== undefined) out.fill(typeof fill === 'number' ? fill : 0);
                out.toString = (fmt) => lxBufToString(out, fmt);
                return out;
              },
              byteLength: (d, e) => lxBufFrom(d, e).length,
              isBuffer: (x) => x instanceof Uint8Array,
              concat: (list) => {
                const total = list.reduce((a, b) => a + b.length, 0);
                const out = new Uint8Array(total);
                let off = 0;
                for (const b of list) { out.set(b, off); off += b.length; }
                out.toString = (fmt) => lxBufToString(out, fmt);
                return out;
              },
            };
          }
          if (typeof g.window === 'undefined') g.window = g;
          if (typeof g.self === 'undefined') g.self = g;
          if (typeof g.global === 'undefined') g.global = g;
          if (typeof g.navigator === 'undefined') g.navigator = { userAgent: 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/126.0 Mobile Safari/537.36', language: 'zh-CN', languages: ['zh-CN', 'zh'], platform: 'Linux', vendor: 'Google Inc.' };
          if (typeof g.location === 'undefined') g.location = { href: 'https://localhost/', origin: 'https://localhost', protocol: 'https:', host: 'localhost', hostname: 'localhost', port: '', pathname: '/', search: '', hash: '' };
          if (typeof g.screen === 'undefined') g.screen = { width: 390, height: 844, availWidth: 390, availHeight: 844, colorDepth: 24, pixelDepth: 24 };
          if (typeof g.performance === 'undefined') g.performance = { now: () => Date.now(), timing: { navigationStart: Date.now() } };
          if (typeof g.addEventListener === 'undefined') { g.addEventListener = () => {}; g.removeEventListener = () => {}; g.dispatchEvent = () => true; }
          if (typeof g.localStorage === 'undefined') {
            const _ls = Object.create(null);
            g.localStorage = { getItem: (k) => (k in _ls ? _ls[k] : null), setItem: (k, v) => { _ls[String(k)] = String(v); }, removeItem: (k) => { delete _ls[String(k)]; }, clear: () => { for (const k in _ls) delete _ls[k]; }, key: (i) => Object.keys(_ls)[i] || null, get length() { return Object.keys(_ls).length; } };
          }
          if (typeof g.sessionStorage === 'undefined') g.sessionStorage = g.localStorage;
          const _scriptInfo = $infoJson;
          const _rawScript = _scriptInfo.rawScript || '';
          if (typeof g.document === 'undefined') {
            const _mkEl = (tag) => {
              const el = {
                tagName: String(tag || 'DIV').toUpperCase(), nodeName: String(tag || 'DIV').toUpperCase(), nodeType: 1,
                style: {}, children: [], childNodes: [], attributes: Object.create(null), innerHTML: '', innerText: '', textContent: '', text: '', value: '', href: '', src: '',
                setAttribute(k, v) { this.attributes[k] = String(v); this[k] = String(v); },
                getAttribute(k) { return k in this.attributes ? this.attributes[k] : null; },
                removeAttribute(k) { delete this.attributes[k]; },
                appendChild(c) { this.children.push(c); this.childNodes.push(c); return c; },
                removeChild(c) { return c; },
                insertBefore(c) { this.children.push(c); return c; },
                addEventListener() {}, removeEventListener() {},
                querySelector() { return null; }, querySelectorAll() { return []; },
                getElementsByTagName() { return []; }, getElementsByClassName() { return []; },
                getContext() { return { fillText(){}, measureText(){ return { width: 0 }; }, fillRect(){}, getImageData(){ return { data: new Uint8ClampedArray(16) }; } }; },
                toDataURL() { return 'data:image/png;base64,'; },
              };
              return el;
            };
            const _head = _mkEl('head'), _body = _mkEl('body'), _html = _mkEl('html');
            const _scriptEl = _mkEl('script');
            _scriptEl.innerText = _rawScript;
            _scriptEl.textContent = _rawScript;
            _scriptEl.innerHTML = _rawScript;
            _scriptEl.text = _rawScript;
            g.document = {
              nodeType: 9, readyState: 'complete', cookie: '', title: '', referrer: '', domain: 'localhost',
              location: g.location, defaultView: g, head: _head, body: _body, documentElement: _html,
              currentScript: _scriptEl, scripts: [_scriptEl],
              createElement: _mkEl, createElementNS: (_, t) => _mkEl(t),
              createTextNode: (t) => ({ nodeType: 3, nodeValue: String(t || '') }),
              createDocumentFragment: () => _mkEl('fragment'),
              getElementById: () => null,
              getElementsByTagName: (t) => String(t || '').toLowerCase() === 'script' ? [_scriptEl] : [],
              getElementsByClassName: () => [],
              querySelector: (s) => String(s || '').toLowerCase() === 'script' ? _scriptEl : null,
              querySelectorAll: (s) => String(s || '').toLowerCase() === 'script' ? [_scriptEl] : [],
              addEventListener: () => {}, removeEventListener: () => {},
            };
          }
          if (typeof g.URLSearchParams === 'undefined') {
            g.URLSearchParams = function URLSearchParams(init) {
              this._p = [];
              if (typeof init === 'string') {
                const s = init.startsWith('?') ? init.slice(1) : init;
                if (s) for (const part of s.split('&')) {
                  const idx = part.indexOf('=');
                  const k = decodeURIComponent((idx >= 0 ? part.slice(0, idx) : part).replace(/\+/g, ' '));
                  const v = decodeURIComponent((idx >= 0 ? part.slice(idx + 1) : '').replace(/\+/g, ' '));
                  this._p.push([k, v]);
                }
              } else if (init && typeof init === 'object') {
                for (const k of Object.keys(init)) this._p.push([k, String(init[k])]);
              }
            };
            g.URLSearchParams.prototype.append = function(k, v) { this._p.push([String(k), String(v)]); };
            g.URLSearchParams.prototype.set = function(k, v) { this.delete(k); this._p.push([String(k), String(v)]); };
            g.URLSearchParams.prototype.get = function(k) { const f = this._p.find((x) => x[0] === String(k)); return f ? f[1] : null; };
            g.URLSearchParams.prototype.has = function(k) { return this._p.some((x) => x[0] === String(k)); };
            g.URLSearchParams.prototype.delete = function(k) { this._p = this._p.filter((x) => x[0] !== String(k)); };
            g.URLSearchParams.prototype.forEach = function(cb) { this._p.forEach(([k, v]) => cb(v, k, this)); };
            g.URLSearchParams.prototype.toString = function() { return this._p.map(([k, v]) => encodeURIComponent(k) + '=' + encodeURIComponent(v)).join('&'); };
          }
          if (typeof g.URL === 'undefined') {
            g.URL = function URL(input) {
              const str = String(input || '');
              const m = /^([a-zA-Z][a-zA-Z0-9+.-]*:)\/\/([^\/?#]*)([^?#]*)(\?[^#]*)?(#.*)?$/.exec(str);
              this.href = str;
              this.protocol = m ? m[1] : 'https:';
              this.host = m ? m[2] : '';
              const hp = this.host.split(':');
              this.hostname = hp[0] || '';
              this.port = hp[1] || '';
              this.origin = this.protocol + '//' + this.host;
              this.pathname = m && m[3] ? m[3] : '/';
              this.search = m && m[4] ? m[4] : '';
              this.hash = m && m[5] ? m[5] : '';
              this.searchParams = new g.URLSearchParams(this.search);
            };
            g.URL.prototype.toString = function() {
              const q = this.searchParams.toString();
              return this.origin + this.pathname + (q ? '?' + q : '') + this.hash;
            };
          }
          if (typeof g.process === 'undefined') g.process = { env: {}, versions: {}, platform: 'linux', nextTick: (fn) => Promise.resolve().then(fn) };
          if (typeof g.TextEncoder === 'undefined') {
            g.TextEncoder = function TextEncoder() {};
            g.TextEncoder.prototype.encode = (s) => lxBufFrom(String(s || ''), 'utf8');
          }
          if (typeof g.TextDecoder === 'undefined') {
            g.TextDecoder = function TextDecoder(enc) { this.encoding = enc || 'utf-8'; };
            g.TextDecoder.prototype.decode = (b) => lxBufToString(b, this.encoding);
          }
          if (typeof g.crypto === 'undefined') {
            g.crypto = {
              getRandomValues: (arr) => {
                const rnd = fromBase64(lxCall('crypto.randomBytes', { size: arr.byteLength || arr.length || 16 }));
                const u8 = new Uint8Array(arr.buffer, arr.byteOffset, arr.byteLength);
                u8.set(rnd.subarray(0, u8.length));
                return arr;
              },
            };
          }
          if (typeof g.atob === 'undefined') g.atob = (s) => lxCall('b64.dec', { b64: String(s || ''), enc: 'latin1' });
          if (typeof g.btoa === 'undefined') g.btoa = (s) => lxCall('b64.enc', { text: String(s || ''), enc: 'latin1' });
          if (typeof g.setTimeout === 'undefined') {
            let tid = 1, ran = 0; const live = new Set();
            g.setTimeout = (fn, ms) => {
              const id = tid++;
              const delay = Number(ms) || 0;
              if (delay >= 1000 || ran >= 64) return id;
              live.add(id);
              Promise.resolve().then(() => {
                if (live.delete(id) && typeof fn === 'function') { ran++; fn(); }
              });
              return id;
            };
            g.clearTimeout = (id) => { live.delete(id); };
          }
          if (typeof g.setInterval === 'undefined') {
            let iid = 10000;
            g.setInterval = () => iid++;
            g.clearInterval = () => {};
          }
          if (typeof g.console === 'undefined') {
            const _noop = () => {};
            g.console = { log: _noop, warn: _noop, error: _noop, info: _noop, debug: _noop, table: _noop, trace: _noop, group: _noop, groupEnd: _noop, groupCollapsed: _noop, time: _noop, timeEnd: _noop, count: _noop, dir: _noop, assert: _noop, clear: _noop };
          }
          if (typeof g.fetch === 'undefined') {
            g.fetch = (url, init) => {
              init = init || {};
              const resp = lxCall('http', {
                url: String(url || ''),
                method: String(init.method || 'GET').toUpperCase(),
                headers: init.headers || {},
                body: init.body !== undefined ? init.body : null,
                timeout: 15000,
              });
              if (resp && resp.error) return Promise.reject(new Error(resp.error));
              const raw = resp ? (resp.body || '') : '';
              return Promise.resolve({
                ok: resp.statusCode >= 200 && resp.statusCode < 300,
                status: resp.statusCode || 0,
                headers: resp.headers || {},
                text: () => Promise.resolve(raw),
                json: () => Promise.resolve(JSON.parse(raw)),
              });
            };
          }
          const lx = {
            EVENT_NAMES,
            version: '2.0.0',
            env: 'mobile',
            currentScriptInfo: _scriptInfo,
            on(eventName, handler) {
              if (eventName === EVENT_NAMES.request && typeof handler === 'function') _requestHandler = handler;
            },
            send(eventName, data) {
              if (eventName === EVENT_NAMES.inited) _initedData = data || {};
              else if (eventName === EVENT_NAMES.updateAlert) _updateAlert = data || null;
              return Promise.resolve();
            },
            request(url, options, callback) {
              if (typeof options === 'function') { callback = options; options = {}; }
              options = options || {};
              if (_initedData && !_dispatching) {
                if (typeof callback === 'function') callback(new Error('init background probe skipped'), null, null);
                return () => {};
              }
              try {
                const resp = lxCall('http', {
                  url: String(url || ''),
                  method: String(options.method || 'GET').toUpperCase(),
                  headers: options.headers || {},
                  body: options.body !== undefined ? options.body : null,
                  form: options.form !== undefined ? options.form : null,
                  formData: options.formData !== undefined ? options.formData : null,
                  timeout: typeof options.timeout === 'number' ? options.timeout : 15000,
                });
                if (resp && resp.error) {
                  if (typeof callback === 'function') callback(new Error(resp.error), null, null);
                } else {
                  let body = resp ? resp.body : '';
                  const t = typeof body === 'string' ? body.trim() : '';
                  if (t && (t[0] === '{' || t[0] === '[')) { try { body = JSON.parse(t); } catch (_) {} }
                  const respObj = {
                    statusCode: resp ? resp.statusCode : 0,
                    statusMessage: resp ? (resp.statusMessage || '') : '',
                    headers: resp ? (resp.headers || {}) : {},
                    body: body,
                    raw: resp ? (resp.body || '') : '',
                  };
                  if (typeof callback === 'function') callback(null, respObj, body);
                }
              } catch (e) {
                if (typeof callback === 'function') callback(e, null, null);
              }
              return () => {};
            },
            utils: {
              buffer: {
                from: (d, e) => lxBufFrom(d, e),
                bufToString: (b, f) => lxBufToString(b, f),
              },
              crypto: {
                md5: (s) => lxCall('crypto.md5', { text: String(s || '') }),
                randomBytes: (n) => fromBase64(lxCall('crypto.randomBytes', { size: Number(n) || 16 })),
                aesEncrypt: (buf, mode, key, iv) => fromBase64(lxCall('crypto.aes', {
                  op: 'encrypt', mode: String(mode || 'aes-128-ecb'), data: toBase64(buf),
                  key: toBase64(typeof key === 'string' ? lxBufFrom(key, 'utf8') : key),
                  iv: iv ? toBase64(typeof iv === 'string' ? lxBufFrom(iv, 'utf8') : iv) : '',
                })),
                aesDecrypt: (buf, mode, key, iv) => fromBase64(lxCall('crypto.aes', {
                  op: 'decrypt', mode: String(mode || 'aes-128-ecb'), data: toBase64(buf),
                  key: toBase64(typeof key === 'string' ? lxBufFrom(key, 'utf8') : key),
                  iv: iv ? toBase64(typeof iv === 'string' ? lxBufFrom(iv, 'utf8') : iv) : '',
                })),
                rsaEncrypt: (buf, key) => fromBase64(lxCall('crypto.rsa', { data: toBase64(buf), key: String(key || '') })),
              },
              zlib: {
                inflate: (buf) => Promise.resolve(fromBase64(lxCall('zlib.inflate', { data: toBase64(buf) }))),
                deflate: (buf) => Promise.resolve(fromBase64(lxCall('zlib.deflate', { data: toBase64(buf) }))),
                inflateSync: (buf) => fromBase64(lxCall('zlib.inflate', { data: toBase64(buf) })),
                deflateSync: (buf) => fromBase64(lxCall('zlib.deflate', { data: toBase64(buf) })),
              },
            },
          };
          g.lx = lx;
          g.globalThis = g;
          g.__lxGetInited = () => ({ inited: _initedData, hasHandler: typeof _requestHandler === 'function', updateAlert: _updateAlert });
          g.__lxDispatch = async (payload) => {
            if (typeof _requestHandler !== 'function') throw new Error('LX source missing request handler');
            _dispatching = true;
            try { return await _requestHandler(payload); } finally { _dispatching = false; }
          };
          g.__lxDispatchFirst = async (items, budgetMs) => {
            if (typeof _requestHandler !== 'function') throw new Error('LX source missing request handler');
            _dispatching = true;
            const deadline = Date.now() + (Number(budgetMs) || 18000);
            let lastErr = '';
            g.__lxLastErr = '';
            try {
              const list = items || [];
              for (let i = 0; i < list.length; i++) {
                const item = list[i];
                if (i > 0 && Date.now() > deadline) { lastErr = lastErr || '所有音质档位超时'; break; }
                try {
                  const res = await _requestHandler(item.payload);
                  const s = typeof res === 'string' ? res.trim()
                    : (res && typeof res === 'object' ? String(res.url || res.musicUrl || res.data || '').trim() : '');
                  if (s.startsWith('http://') || s.startsWith('https://')) {
                    return { quality: item.quality, result: res };
                  }
                  lastErr = '音质 ' + item.quality + ' 未返回可用地址';
                } catch (e) {
                  lastErr = String(e && e.message ? e.message : (e && e.stack ? e.stack : e));
                }
              }
              g.__lxLastErr = lastErr || '所有音质档位均失败';
              return null;
            } finally {
              _dispatching = false;
            }
          };
          g.__lxRun = (fn) => {
            g.__lxState = 'pending';
            g.__lxOut = '';
            Promise.resolve().then(fn).then(
              (v) => { g.__lxState = 'ok'; g.__lxOut = JSON.stringify(v === undefined ? null : v); },
              (e) => { g.__lxState = 'err'; g.__lxOut = String(e && e.message ? e.message : e); }
            );
          };
        })(globalThis);
        """.trimIndent()
    }

    private fun handleHost(name: String, argsJson: String, counter: IntArray): String {
        return try {
            val a = runCatching { JSONObject(argsJson) }.getOrDefault(JSONObject())
            when (name) {
                "b64.enc" -> {
                    val bytes = decodeText(a.optString("text"), a.optString("enc", "utf8"))
                    JSONObject.quote(Base64.encodeToString(bytes, Base64.NO_WRAP))
                }
                "b64.dec" -> {
                    val bytes = Base64.decode(a.optString("b64"), Base64.DEFAULT)
                    JSONObject.quote(encodeBytes(bytes, a.optString("enc", "utf8")))
                }
                "crypto.md5" -> {
                    val digest = MessageDigest.getInstance("MD5").digest(a.optString("text").toByteArray(Charsets.UTF_8))
                    JSONObject.quote(digest.joinToString("") { "%02x".format(it) })
                }
                "crypto.randomBytes" -> {
                    val size = a.optInt("size", 16).coerceIn(1, 4096)
                    val buf = ByteArray(size)
                    SecureRandom().nextBytes(buf)
                    JSONObject.quote(Base64.encodeToString(buf, Base64.NO_WRAP))
                }
                "crypto.aes" -> {
                    val enc = a.optString("op", "encrypt") != "decrypt"
                    val rawMode = a.optString("mode", "aes-128-ecb").lowercase(Locale.ROOT)
                    val xform = when {
                        "ecb" in rawMode -> "AES/ECB/PKCS5Padding"
                        "ctr" in rawMode -> "AES/CTR/NoPadding"
                        else -> "AES/CBC/PKCS5Padding"
                    }
                    val data = Base64.decode(a.optString("data"), Base64.DEFAULT)
                    val key = Base64.decode(a.optString("key"), Base64.DEFAULT)
                    val ivStr = a.optString("iv")
                    val cipher = Cipher.getInstance(xform)
                    val spec = SecretKeySpec(key, "AES")
                    if ("ecb" in rawMode) cipher.init(if (enc) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, spec)
                    else cipher.init(if (enc) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE, spec, IvParameterSpec(Base64.decode(ivStr, Base64.DEFAULT)))
                    JSONObject.quote(Base64.encodeToString(cipher.doFinal(data), Base64.NO_WRAP))
                }
                "crypto.rsa" -> {
                    val data = Base64.decode(a.optString("data"), Base64.DEFAULT)
                    val pem = a.optString("key").lines().filterNot { it.startsWith("-----") }.joinToString("")
                    val keyBytes = Base64.decode(pem, Base64.DEFAULT)
                    val pub = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(keyBytes))
                    val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
                    cipher.init(Cipher.ENCRYPT_MODE, pub)
                    JSONObject.quote(Base64.encodeToString(cipher.doFinal(data), Base64.NO_WRAP))
                }
                "zlib.deflate" -> {
                    val input = Base64.decode(a.optString("data"), Base64.DEFAULT)
                    val deflater = Deflater()
                    deflater.setInput(input); deflater.finish()
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(1024)
                    while (!deflater.finished()) { val n = deflater.deflate(buf); if (n > 0) out.write(buf, 0, n) else break }
                    deflater.end()
                    JSONObject.quote(Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                }
                "zlib.inflate" -> {
                    val input = Base64.decode(a.optString("data"), Base64.DEFAULT)
                    val inflater = Inflater()
                    inflater.setInput(input)
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(1024)
                    while (!inflater.finished()) { val n = inflater.inflate(buf); if (n > 0) out.write(buf, 0, n) else break }
                    inflater.end()
                    JSONObject.quote(Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                }
                "http" -> {
                    counter[0]++
                    if (counter[0] > 32) JSONObject().put("error", "单次解析请求次数超限").toString()
                    else performHttp(a).toString()
                }
                else -> "__ERR__Unsupported LX host capability: $name"
            }
        } catch (e: Throwable) {
            "__ERR__${e.message ?: e.toString()}"
        }
    }

    private fun decodeText(text: String, enc: String): ByteArray = when (enc.lowercase(Locale.ROOT)) {
        "hex" -> text.chunked(2).mapNotNull { it.toIntOrNull(16)?.toByte() }.toByteArray()
        "base64" -> Base64.decode(text, Base64.DEFAULT)
        "latin1", "binary" -> text.toByteArray(Charsets.ISO_8859_1)
        else -> text.toByteArray(Charsets.UTF_8)
    }

    private fun encodeBytes(bytes: ByteArray, enc: String): String = when (enc.lowercase(Locale.ROOT)) {
        "hex" -> bytes.joinToString("") { "%02x".format(it) }
        "base64" -> Base64.encodeToString(bytes, Base64.NO_WRAP)
        "latin1", "binary" -> String(bytes, Charsets.ISO_8859_1)
        else -> String(bytes, Charsets.UTF_8)
    }

    private fun performHttp(a: JSONObject): JSONObject {
        val url = a.optString("url").trim()
        val uri = runCatching { URI(url) }.getOrNull()
        val scheme = uri?.scheme?.lowercase(Locale.ROOT).orEmpty()
        if (scheme != "http" && scheme != "https") return JSONObject().put("error", "无效请求地址")
        if (isBlockedHost(uri?.host.orEmpty())) return JSONObject().put("error", "禁止访问本机或内网地址")

        val method = a.optString("method", "GET").uppercase(Locale.ROOT)
        val builder = Request.Builder().url(url)
        var hasUA = false
        var hasCT = false
        a.optJSONObject("headers")?.let { hdrs ->
            val keys = hdrs.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = hdrs.optString(k)
                if (k.equals("User-Agent", true)) hasUA = true
                if (k.equals("Content-Type", true)) hasCT = true
                builder.header(k, v)
            }
        }
        if (!hasUA) builder.header("User-Agent", "lx-music-request/2.0.0")

        val reqBody = when {
            !a.isNull("body") -> {
                val raw = a.opt("body")
                val str = if (raw is String) raw else raw.toString()
                val ct = if (hasCT) null else (if (raw is JSONObject || raw is JSONArray) "application/json; charset=utf-8" else "text/plain; charset=utf-8")
                str.toRequestBody(ct?.toMediaTypeOrNull())
            }
            a.optJSONObject("form") != null || a.optJSONObject("formData") != null -> {
                val form = a.optJSONObject("form") ?: a.optJSONObject("formData")!!
                val pairs = mutableListOf<String>()
                val keys = form.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    pairs += "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(form.optString(k), "UTF-8")}"
                }
                pairs.joinToString("&").toRequestBody("application/x-www-form-urlencoded; charset=utf-8".toMediaTypeOrNull())
            }
            method in setOf("POST", "PUT", "PATCH") -> ByteArray(0).toRequestBody(null)
            else -> null
        }
        builder.method(method, reqBody)

        val timeoutMs = a.optLong("timeout", 15000L).coerceIn(3000L, 20000L)
        val client = if (timeoutMs == 15000L) httpClient else httpClient.newBuilder()
            .connectTimeout(timeoutMs.coerceAtMost(10000L), TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs + 2000L, TimeUnit.MILLISECONDS)
            .build()
        return try {
            client.newCall(builder.build()).execute().use { resp ->
                if (isBlockedHost(resp.request.url.host)) {
                    return JSONObject().put("error", "重定向到受限地址")
                }
                val headersObj = JSONObject()
                resp.headers.names().forEach { name -> headersObj.put(name.lowercase(Locale.ROOT), resp.headers[name] ?: "") }
                JSONObject()
                    .put("statusCode", resp.code)
                    .put("statusMessage", resp.message)
                    .put("headers", headersObj)
                    .put("body", resp.body?.string().orEmpty())
            }
        } catch (e: Throwable) {
            JSONObject().put("error", e.message ?: "网络请求失败")
        }
    }

    private fun runJS(script: String, meta: LXScriptHeaderMeta, invokeExpr: String, timeoutSec: Long): Any? {
        val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "lx-music-qjs").apply { isDaemon = true } }
        val fut = exec.submit(Callable<Any?> {
            synchronized(LXMusicRuntime::class.java) {
                if (!qjsLoaded) { QuickJSLoader.init(); qjsLoaded = true }
            }
            val ctx = QuickJSContext.create()
            try {
                ctx.setMemoryLimit(64 * 1024 * 1024)
                ctx.setMaxStackSize(2 * 1024 * 1024)
                val counter = intArrayOf(0)
                ctx.globalObject.setProperty("__lxHost", JSCallFunction { args ->
                    handleHost(args.getOrNull(0)?.toString().orEmpty(), args.getOrNull(1)?.toString() ?: "{}", counter)
                })
                releaseIfObject(ctx.evaluate(prelude(meta, script), "lx-prelude.js"))
                releaseIfObject(ctx.evaluate(script, "lx-source.js"))
                releaseIfObject(ctx.evaluate("globalThis.__lxRun(() => ($invokeExpr))", "lx-invoke.js"))
                val state = evalString(ctx, "globalThis.__lxState")
                val out = evalString(ctx, "globalThis.__lxOut")
                when (state) {
                    "ok" -> if (out.isBlank() || out == "null") null else JSONTokener(out).nextValue()
                    "err" -> error(out.ifBlank { "洛雪音源执行失败" })
                    else -> error("洛雪音源异步调用未完成")
                }
            } finally {
                runCatching { ctx.destroy() }
            }
        })
        return try {
            fut.get(timeoutSec, TimeUnit.SECONDS)
        } finally {
            fut.cancel(true)
            exec.shutdownNow()
        }
    }

    private fun releaseIfObject(v: Any?) {
        if (v is JSObject) runCatching { v.release() }
    }

    private fun evalString(ctx: QuickJSContext, code: String): String {
        val r = ctx.evaluate(code, "lx-read.js")
        return if (r is JSObject) { val s = r.toString(); runCatching { r.release() }; s } else r?.toString().orEmpty()
    }
}
