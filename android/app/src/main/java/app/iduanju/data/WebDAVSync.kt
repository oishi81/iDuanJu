package app.iduanju.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import app.iduanju.IdjApp
import app.iduanju.core.sync.SyncV2BlobCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.security.KeyStore
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * WebDAV multi-device sync (1:1 parity with iOS `WebDAVSync.swift`).
 *
 * Syncs `sync.idjbackup` (cross-platform iOS <-> Android smart-merge snapshot) containing watch progress,
 * favorites, installed plugins + scripts/storage, subscriptions, Legado sources,
 * favorites, installed plugins + scripts/storage, subscriptions, MacCMS sites, TVBox configs, Legado sources,
 * novels & manga. Credentials stay in private prefs (password encrypted via Android Keystore) and are never exported.
 */
class WebDAVSync(private val ctx: Context) {
    private val sp = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val baseStore = SyncBaseStore(java.io.File(ctx.filesDir, SyncBaseStore.FILE_NAME))
    private var lastAutoAt = 0L

    var serverURL by mutableStateOf(sp.getString(KEY_URL, "") ?: "")
    var username by mutableStateOf(sp.getString(KEY_USER, "") ?: "")
    var password by mutableStateOf(loadPassword())
    var remoteFolder by mutableStateOf(sp.getString(KEY_FOLDER, "iDuanJu") ?: "iDuanJu")
    var autoSync by mutableStateOf(sp.getBoolean(KEY_AUTO, false))
    var lastSyncAt by mutableLongStateOf(sp.getLong(KEY_LAST_AT, 0L))
        private set
    var lastStatus by mutableStateOf(sp.getString(KEY_LAST_STATUS, null))
        private set
    var busy by mutableStateOf<String?>(null)
        private set
    /** 最近一次从云端合并下来的进度，电视端同步页据此「接着看」（§4 第 13 条）。 */
    var lastPulled by mutableStateOf<List<app.iduanju.data.WatchProgress>>(emptyList())
        private set

    val isConfigured: Boolean
        get() = serverURL.trim().isNotEmpty() && username.trim().isNotEmpty() && password.isNotEmpty()

    val statusBadge: String?
        get() {
            if (!isConfigured) return null
            busy?.let { return it }
            if (lastSyncAt > 0L) {
                val rel = relativeTime(lastSyncAt)
                return if (autoSync) "自动 · $rel" else rel
            }
            return if (autoSync) "已开启自动" else "已配置"
        }

    private data class Config(val url: String, val user: String, val password: String, val folder: String, val auto: Boolean) {
        val complete get() = url.isNotBlank() && user.isNotBlank() && password.isNotEmpty()
        fun target(): Target {
            if (!complete) throw SyncException("请先填写 WebDAV 服务器地址、账号和应用密码")
            return buildTarget(url, folder, user, password)
        }
    }

    private var savedConfig = Config(serverURL, username, password, remoteFolder, autoSync)

    fun saveConfig(
        url: String = serverURL,
        user: String = username,
        secret: String = password,
        folder: String = remoteFolder,
        automatic: Boolean = autoSync,
    ) {
        val next = Config(url.trim(), user.trim(), secret, cleanFolder(folder), automatic)
        val edit = sp.edit()
            .putString(KEY_URL, next.url)
            .putString(KEY_USER, next.user)
            .putString(KEY_FOLDER, next.folder)
            .putBoolean(KEY_AUTO, next.auto)
        writePassword(edit, next.password)
        edit.apply()
        savedConfig = next
        Snapshot.withMutableSnapshot {
            serverURL = next.url
            username = next.user
            password = next.password
            remoteFolder = next.folder
            autoSync = next.auto
        }
    }

    fun clearConfig() {
        serverURL = ""
        username = ""
        password = ""
        remoteFolder = "iDuanJu"
        autoSync = false
        lastSyncAt = 0L
        lastStatus = null
        savedConfig = Config("", "", "", "iDuanJu", false)
        lastAutoAt = 0L
        lastPulled = emptyList()
        sp.edit().clear().apply()
        baseStore.clear()
    }

    class SyncException(message: String) : Exception(message)

    /** WebDAV 响应：状态码、正文、ETag 头；解构只取前两项，与旧的 Pair 返回值兼容。 */
    internal class DavResponse(val code: Int, val body: ByteArray, val etag: String?) {
        operator fun component1(): Int = code
        operator fun component2(): ByteArray = body
    }

    data class Target(
        val baseUrl: HttpUrl,
        val folderSegments: List<String>,
        val folder: String,
        val folderUrl: HttpUrl,
        val fileUrl: HttpUrl,
        val authHeader: String,
        val username: String,
    )

    suspend fun testConnection(): String {
        if (busy != null) return "同步进行中"
        val target = saveAndMakeTarget()
        busy = "测试中…"
        return try {
            val code = withContext(Dispatchers.IO) { probeAndEnsureFolder(target) }
            val msg = if (code == 201) "连接成功，已自动创建目录 /${target.folder}/" else "WebDAV 连接正常"
            recordStatus(msg, stampDate = false)
            msg
        } finally {
            busy = null
        }
    }

    /** 双向同步：v2 清单 + 内容寻址 blob 增量传输，配置仍按基线三方合并（见 [SyncV2Flow]）。 */
    suspend fun syncNow(): String {
        if (busy != null) return "同步进行中"
        return syncTarget(saveAndMakeTarget())
    }

    private suspend fun syncTarget(target: Target): String {
        busy = "同步中…"
        return try {
            withContext(Dispatchers.IO) { probeAndEnsureFolder(target) }

            val outcome = withContext(Dispatchers.IO) { v2Flow(target).syncNow() }
            val mergedRemote = outcome.hasMergedRemote
            val booksCount = outcome.books
            if (mergedRemote) lastPulled = outcome.pulled

            val ia = IdjApp.instance
            val booksNow = if (booksCount > 0) booksCount else runCatching {
                app.iduanju.core.novel.NovelCache(java.io.File(ctx.filesDir, "novel-cache-v2")).books().size +
                    if (java.io.File(ctx.filesDir, "novel-local.txt").exists()) 1 else 0
            }.getOrDefault(0)
            val mfCount = ia.musicFreeStore.plugins.size
            val bookPart = if (booksNow > 0) " · 小说 $booksNow" else ""
            val mfPart = if (mfCount > 0) " · 音源 $mfCount" else ""
            val msg = (if (mergedRemote) "双向合并完成" else "首次上传完成") +
                " · 插件 ${ia.plugins.plugins.size} · 进度 ${ia.library.history.size} · 收藏 ${ia.library.favorites.size}$bookPart$mfPart"
            recordStatus(msg, stampDate = true)
            msg
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            recordFailure(e)
            throw e
        } finally {
            busy = null
        }
    }

    suspend fun pushOnly(): String {
        if (busy != null) return "同步进行中"
        val target = saveAndMakeTarget()
        busy = "上传中…"
        return try {
            withContext(Dispatchers.IO) { probeAndEnsureFolder(target) }
            val size = withContext(Dispatchers.IO) { v2Flow(target).pushOnly() }
            val kb = maxOf(1, size / 1024)
            val msg = "已上传到云端（$kb KB）"
            recordStatus(msg, stampDate = true)
            msg
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            recordFailure(e)
            throw e
        } finally {
            busy = null
        }
    }

    suspend fun pullOnly(): String {
        if (busy != null) return "同步进行中"
        val target = saveAndMakeTarget()
        busy = "拉取中…"
        return try {
            val summary = withContext(Dispatchers.IO) { v2Flow(target).pullOnly() }
            lastPulled = summary.pulled
            val msg = "云端拉取成功 · ${summary.toastText}"
            recordStatus(msg, stampDate = true)
            msg
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            recordFailure(e)
            throw e
        } finally {
            busy = null
        }
    }

    suspend fun autoSyncIfNeeded(minIntervalMs: Long = AUTO_SYNC_THROTTLE_MS) {
        val config = savedConfig
        if (!config.auto || !config.complete || busy != null) return
        if (System.currentTimeMillis() - lastAutoAt < minIntervalMs) return
        val target = try {
            config.target()
        } catch (e: SyncException) {
            recordFailure(e)
            return
        }
        try {
            syncTarget(target)
            // 成功后再生效节流：失败（如后台断网）时下一次生命周期事件立刻重试，不用等满 90 秒。
            lastAutoAt = System.currentTimeMillis()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // syncTarget already recorded the error; lifecycle sync is best-effort.
        }
    }

    /** 失败也落到 `lastStatus`：UI 只显示「操作失败」，这里保留异常类型与信息便于排查。 */
    private fun recordFailure(error: Exception) {
        val detail = error.message?.takeIf { it.isNotBlank() } ?: error.javaClass.simpleName
        recordStatus("同步失败：$detail", stampDate = false)
    }

    private fun recordStatus(msg: String, stampDate: Boolean) {
        lastStatus = msg
        val ed = sp.edit().putString(KEY_LAST_STATUS, msg)
        if (stampDate) {
            val now = System.currentTimeMillis()
            lastSyncAt = now
            ed.putLong(KEY_LAST_AT, now)
        }
        ed.apply()
    }

    private fun saveAndMakeTarget(): Target {
        val target = Config(serverURL, username, password, remoteFolder, autoSync).target()
        saveConfig()
        return target
    }

    /** 基线按「服务器 + 远程目录 + 账号」区分，不含密码。 */
    private fun v2Flow(t: Target): SyncV2Flow {
        val target = "${t.folderUrl}|${t.username}"
        val merges = SyncMergeSession(ctx, baseStore, target)
        val cache = SyncV2BlobCache(java.io.File(ctx.cacheDir, BLOB_CACHE_DIR))
        return SyncV2Flow(WebDavSyncV2Transport(t), merges, cache)
    }

    // ── Password storage (Android Keystore AES-GCM, fallback Base64) ────────────────────────────────────

    /** API 23 以下没有 KeyGenParameterSpec，返回 null 让调用方走明文 Base64 回落（KEY_PASS_FALLBACK）。 */
    private fun getOrCreateKey(): SecretKey? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return null
        return runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (ks.getKey(KEYSTORE_ALIAS, null) as? SecretKey) ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder(KEYSTORE_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .build(),
                )
                generateKey()
            }
        }.getOrNull()
    }

    private fun writePassword(edit: SharedPreferences.Editor, raw: String) {
        edit.remove(KEY_PASS_ENC).remove(KEY_PASS_IV).remove(KEY_PASS_FALLBACK)
        if (raw.isEmpty()) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            edit.putString(KEY_PASS_FALLBACK, Base64.encodeToString(raw.toByteArray(Charsets.UTF_8), Base64.NO_WRAP))
            return
        }
        val key = getOrCreateKey() ?: throw SyncException("无法安全保存 WebDAV 密码，请检查系统密钥库")
        val enc = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            val ct = cipher.doFinal(raw.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(ct, Base64.NO_WRAP) to Base64.encodeToString(cipher.iv, Base64.NO_WRAP)
        } catch (_: Exception) {
            throw SyncException("无法安全保存 WebDAV 密码，请检查系统密钥库")
        }
        edit.putString(KEY_PASS_ENC, enc.first).putString(KEY_PASS_IV, enc.second)
    }

    private fun loadPassword(): String {
        val enc = sp.getString(KEY_PASS_ENC, null)
        val iv = sp.getString(KEY_PASS_IV, null)
        if (enc != null || iv != null) {
            if (enc == null || iv == null) return ""
            val key = getOrCreateKey()
            if (key != null) {
                runCatching {
                    val c = Cipher.getInstance("AES/GCM/NoPadding")
                    c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, Base64.decode(iv, Base64.DEFAULT)))
                    return String(c.doFinal(Base64.decode(enc, Base64.DEFAULT)), Charsets.UTF_8)
                }
            }
            return "" // Never resurrect a legacy credential if encrypted storage exists.
        }
        val fb = sp.getString(KEY_PASS_FALLBACK, null) ?: return ""
        return runCatching { String(Base64.decode(fb, Base64.DEFAULT), Charsets.UTF_8) }.getOrDefault("")
    }

    companion object {
        const val SYNC_FILE_NAME = "sync.idjbackup"
        /** 启动自动同步的节流窗口：挡住启动后立刻切后台的重复同步。 */
        const val AUTO_SYNC_THROTTLE_MS = 90_000L
        /** 切后台（ON_STOP）自动同步的节流窗口：只挡住连点切换，让「改完设置立刻退出」也能上传。 */
        const val EXIT_SYNC_THROTTLE_MS = 5_000L
        private const val PREFS_NAME = "webdav"
        private const val KEY_URL = "stv.webdav.url"
        private const val KEY_USER = "stv.webdav.user"
        private const val KEY_FOLDER = "stv.webdav.folder"
        private const val KEY_AUTO = "stv.webdav.auto"
        private const val KEY_LAST_AT = "stv.webdav.lastAt"
        private const val KEY_LAST_STATUS = "stv.webdav.lastStatus"
        private const val KEY_PASS_ENC = "stv.webdav.passEnc"
        private const val KEY_PASS_IV = "stv.webdav.passIv"
        private const val KEY_PASS_FALLBACK = "stv.webdav.passFb"
        private const val KEYSTORE_ALIAS = "iduanju_webdav_aes"
        private const val BLOB_CACHE_DIR = "sync2/blobs"

        private val http = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

        fun cleanFolder(raw: String): String {
            val parts = raw.trim().trim('/').split('/').map { it.trim() }.filter { it.isNotEmpty() && it != "." && it != ".." }
            return if (parts.isEmpty()) "iDuanJu" else parts.joinToString("/")
        }

        fun buildTarget(serverURL: String, folder: String, username: String, password: String): Target {
            var normalized = serverURL.trim()
            if (!normalized.endsWith("/")) normalized += "/"
            val base = normalized.toHttpUrlOrNull()
            if (base == null || (base.scheme != "https" && base.scheme != "http") || base.host.isEmpty() ||
                base.encodedUsername.isNotEmpty() || base.encodedPassword.isNotEmpty() ||
                base.query != null || base.fragment != null
            ) {
                throw SyncException("WebDAV 地址格式无效（需以 http:// 或 https:// 开头）")
            }
            val cleaned = cleanFolder(folder)
            val segs = cleaned.split('/')
            val folderBuilder = base.newBuilder()
            for (seg in segs) folderBuilder.addPathSegment(seg)
            folderBuilder.addPathSegment("") // trailing slash for collection URL
            val folderUrl = folderBuilder.build()

            val fileBuilder = base.newBuilder()
            for (seg in segs) fileBuilder.addPathSegment(seg)
            fileBuilder.addPathSegment(SYNC_FILE_NAME)
            val fileUrl = fileBuilder.build()

            val token = Base64.encodeToString("${username.trim()}:$password".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            return Target(base, segs, cleaned, folderUrl, fileUrl, "Basic $token", username.trim())
        }

        private fun relativeTime(ms: Long): String {
            val diffSec = ((System.currentTimeMillis() - ms) / 1000L).coerceAtLeast(0L)
            return when {
                diffSec < 60 -> "刚刚"
                diffSec < 3600 -> "${diffSec / 60} 分钟前"
                diffSec < 86400 -> "${diffSec / 3600} 小时前"
                else -> "${diffSec / 86400} 天前"
            }
        }

        /** Executes a WebDAV HTTP request allowing redirects only within the original origin. */
        internal fun executeSameHost(
            url: HttpUrl,
            method: String,
            auth: String,
            bodyBytes: ByteArray? = null,
            headers: Map<String, String> = emptyMap(),
        ): DavResponse {
            var currentUrl = url
            val mediaType = "application/octet-stream".toMediaType()
            for (hop in 0..5) {
                val rb = Request.Builder()
                    .url(currentUrl)
                    .header("User-Agent", "iDuanJu-WebDAV/1.6")
                rb.header("Authorization", auth)
                headers.forEach { (k, v) -> rb.header(k, v) }
                val body = when {
                    bodyBytes != null -> bodyBytes.toRequestBody(mediaType)
                    method == "PUT" || method == "POST" || method == "MKCOL" -> ByteArray(0).toRequestBody(null)
                    else -> null
                }
                rb.method(method, body)
                http.newCall(rb.build()).execute().use { resp ->
                    val code = resp.code
                    val loc = resp.header("Location")
                    if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                        if (hop == 5) throw SyncException("WebDAV 重定向次数过多")
                        val next = loc?.let(currentUrl::resolve) ?: throw SyncException("WebDAV 跳转地址无效")
                        if (next.scheme != url.scheme || next.host != url.host || next.port != url.port ||
                            next.encodedUsername.isNotEmpty() || next.encodedPassword.isNotEmpty() ||
                            (code == 303 && method != "GET" && method != "HEAD")
                        ) throw SyncException("已阻止不安全的 WebDAV 跳转")
                        currentUrl = next
                    } else {
                        return DavResponse(code, resp.body?.bytes() ?: ByteArray(0), resp.header("ETag"))
                    }
                }
            }
            throw SyncException("WebDAV 重定向次数过多")
        }

        private fun probeAndEnsureFolder(t: Target): Int {
            val (code, _) = executeSameHost(t.folderUrl, "PROPFIND", t.authHeader, headers = mapOf("Depth" to "0"))
            if (code == 401 || code == 403) throw SyncException("WebDAV 鉴权失败（$code），请检查账号与应用专用密码")
            if (code in 200..299) return code

            var cur = t.baseUrl
            var lastCode = code
            for (seg in t.folderSegments) {
                cur = cur.newBuilder().addPathSegment(seg).addPathSegment("").build()
                val (mkCode, _) = executeSameHost(cur, "MKCOL", t.authHeader)
                lastCode = mkCode
                if (mkCode == 401 || mkCode == 403) throw SyncException("WebDAV 鉴权失败（$mkCode），请检查账号与应用专用密码")
                if (mkCode !in 200..299 && mkCode != 405) {
                    throw SyncException("WebDAV 创建目录失败（HTTP $mkCode）")
                }
            }
            return lastCode
        }

        internal fun getFile(t: Target): RemoteSnapshot? {
            val resp = executeSameHost(t.fileUrl, "GET", t.authHeader)
            val code = resp.code
            if (code == 401 || code == 403) throw SyncException("WebDAV 鉴权失败（$code），请检查账号与应用专用密码")
            if (code == 404) return null
            if (code !in 200..299) throw SyncException("读取云端同步文件失败（HTTP $code）")
            // 弱 ETag（W/ 开头）不能用于 If-Match
            return RemoteSnapshot(resp.body, resp.etag?.takeUnless { it.startsWith("W/") })
        }

    }
}
