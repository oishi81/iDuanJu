package app.iduanju.ui.player

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import app.iduanju.IdjApp
import app.iduanju.core.hongguo.*
import app.iduanju.core.plugin.PluginVideo
import app.iduanju.ui.components.DS
import app.iduanju.ui.components.GlassStyle
import app.iduanju.ui.components.GlassStylePref
import app.iduanju.ui.components.glassPill
import app.iduanju.ui.components.pressClick
import app.iduanju.ui.theme.IdjColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Persisted reactive danmaku settings (stored in SharedPreferences("idj") under `stv.danmaku.*`). */
object DanmakuPrefs {
    private const val PREF_NAME = "idj"
    private const val KEY_AREA_LEVEL = "stv.danmaku.areaLevel"
    private const val KEY_OPACITY = "stv.danmaku.opacity"
    private const val KEY_FONT_SCALE = "stv.danmaku.fontScale"
    private const val KEY_SPEED_LEVEL = "stv.danmaku.speedLevel"
    private const val KEY_SPEED_KEY = "stv.danmaku.speedKey"
    private const val KEY_AVOID_SUBTITLE = "stv.danmaku.avoidSubtitle"
    private const val KEY_BLOCK_COLOR = "stv.danmaku.blockColor"
    private const val KEY_MERGE_DUPLICATES = "stv.danmaku.mergeDuplicates"
    private const val KEY_LIKES_PRIORITY = "stv.danmaku.likesPriority"
    private const val KEY_BLOCK_WORDS = "stv.danmaku.blockWords"

    const val DEFAULT_AREA_LEVEL = 1
    const val DEFAULT_OPACITY = 0.85f
    const val DEFAULT_FONT_SCALE = 1.0f
    const val DEFAULT_SPEED_LEVEL = 3
    const val DEFAULT_AVOID_SUBTITLE = true
    const val DEFAULT_BLOCK_COLOR = false
    const val DEFAULT_MERGE_DUPLICATES = true
    const val DEFAULT_LIKES_PRIORITY = true
    const val BASE_FONT_SP = 16f
    const val MIN_FONT_SCALE = 0.60f
    const val MAX_FONT_SCALE = 2.50f

    val AREA_STEPS = listOf("1/4", "1/3", "半屏", "3/4", "全屏")
    val AREA_LABELS = listOf("1/4屏", "1/3屏", "半屏", "3/4屏", "全屏")
    val AREA_FRACTIONS = listOf(0.25f, 0.34f, 0.50f, 0.75f, 1.0f)

    val FONT_PRESETS: List<Pair<String, Float>> = listOf(
        "小" to 0.80f,
        "标准" to 1.00f,
        "大" to 1.30f,
        "特大" to 1.65f,
        "超大" to 2.00f,
        "巨幕" to 2.50f,
    )
    val TV_FONT_PRESETS: List<Pair<String, Float>> = listOf(
        "较小 · 13sp" to 0.80f,
        "标准 · 16sp" to 1.00f,
        "偏大 · 21sp" to 1.30f,
        "大号 · 26sp" to 1.65f,
        "超大 · 32sp" to 2.00f,
        "客厅大屏 · 36sp" to 2.25f,
        "巨幕 · 40sp" to 2.50f,
    )

    val SPEED_KEYS = listOf("ultraSlow", "verySlow", "slow", "medium", "fast", "veryFast", "turbo")
    val SPEED_LABELS = listOf("超慢", "极慢", "较慢", "适中", "较快", "极快", "飞速")
    val SPEED_DURATIONS = listOf(16.0, 12.5, 10.5, 8.5, 6.5, 5.0, 3.8)
    val SPEED_DURATION_LABELS = listOf("16s", "12.5s", "10.5s", "8.5s", "6.5s", "5s", "3.8s")

    private val sp by lazy { IdjApp.instance.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE) }

    private fun parseBlockWords(raw: String?): List<String> =
        raw.orEmpty().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.distinct().toList()

    private fun loadSavedSpeedLevel(): Int {
        val savedKey = sp.getString(KEY_SPEED_KEY, null)
        if (!savedKey.isNullOrEmpty()) {
            val idx = SPEED_KEYS.indexOf(savedKey)
            if (idx >= 0) return idx
        }
        if (sp.contains(KEY_SPEED_LEVEL)) {
            // Migrate legacy 5-step index (0..4: 极慢..极快) into 7-step index (1..5) so saved user speeds never shift.
            return (sp.getInt(KEY_SPEED_LEVEL, 2).coerceIn(0, 4) + 1).coerceIn(0, SPEED_LABELS.lastIndex)
        }
        return DEFAULT_SPEED_LEVEL
    }

    private val areaLevelState by lazy {
        mutableIntStateOf(sp.getInt(KEY_AREA_LEVEL, DEFAULT_AREA_LEVEL).coerceIn(0, 4))
    }
    private val opacityState by lazy {
        mutableFloatStateOf(sp.getFloat(KEY_OPACITY, DEFAULT_OPACITY).coerceIn(0.20f, 1.0f))
    }
    private val fontScaleState by lazy {
        mutableFloatStateOf(sp.getFloat(KEY_FONT_SCALE, DEFAULT_FONT_SCALE).coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE))
    }
    private val speedLevelState by lazy {
        mutableIntStateOf(loadSavedSpeedLevel())
    }
    private val avoidSubtitleState by lazy {
        mutableStateOf(sp.getBoolean(KEY_AVOID_SUBTITLE, DEFAULT_AVOID_SUBTITLE))
    }
    private val blockColorState by lazy {
        mutableStateOf(sp.getBoolean(KEY_BLOCK_COLOR, DEFAULT_BLOCK_COLOR))
    }
    private val mergeDuplicatesState by lazy {
        mutableStateOf(sp.getBoolean(KEY_MERGE_DUPLICATES, DEFAULT_MERGE_DUPLICATES))
    }
    private val likesPriorityState by lazy {
        mutableStateOf(sp.getBoolean(KEY_LIKES_PRIORITY, DEFAULT_LIKES_PRIORITY))
    }
    private val blockWordsState by lazy {
        mutableStateOf(parseBlockWords(sp.getString(KEY_BLOCK_WORDS, null)))
    }

    var areaLevel: Int
        get() = areaLevelState.intValue
        set(value) {
            val v = value.coerceIn(0, 4)
            if (areaLevelState.intValue != v) {
                areaLevelState.intValue = v
                sp.edit().putInt(KEY_AREA_LEVEL, v).apply()
            }
        }

    var opacity: Float
        get() = opacityState.floatValue
        set(value) {
            val v = value.coerceIn(0.20f, 1.0f)
            if (opacityState.floatValue != v) {
                opacityState.floatValue = v
                sp.edit().putFloat(KEY_OPACITY, v).apply()
            }
        }

    var fontScale: Float
        get() = fontScaleState.floatValue
        set(value) {
            val v = value.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
            if (fontScaleState.floatValue != v) {
                fontScaleState.floatValue = v
                sp.edit().putFloat(KEY_FONT_SCALE, v).apply()
            }
        }

    var speedLevel: Int
        get() = speedLevelState.intValue
        set(value) {
            val v = value.coerceIn(0, SPEED_LABELS.lastIndex)
            if (speedLevelState.intValue != v) {
                speedLevelState.intValue = v
                sp.edit()
                    .putString(KEY_SPEED_KEY, SPEED_KEYS[v])
                    .putInt(KEY_SPEED_LEVEL, (v - 1).coerceIn(0, 4))
                    .apply()
            }
        }

    var avoidSubtitle: Boolean
        get() = avoidSubtitleState.value
        set(value) {
            if (avoidSubtitleState.value != value) {
                avoidSubtitleState.value = value
                sp.edit().putBoolean(KEY_AVOID_SUBTITLE, value).apply()
            }
        }

    var blockColor: Boolean
        get() = blockColorState.value
        set(value) {
            if (blockColorState.value != value) {
                blockColorState.value = value
                sp.edit().putBoolean(KEY_BLOCK_COLOR, value).apply()
            }
        }

    var mergeDuplicates: Boolean
        get() = mergeDuplicatesState.value
        set(value) {
            if (mergeDuplicatesState.value != value) {
                mergeDuplicatesState.value = value
                sp.edit().putBoolean(KEY_MERGE_DUPLICATES, value).apply()
            }
        }

    var likesPriority: Boolean
        get() = likesPriorityState.value
        set(value) {
            if (likesPriorityState.value != value) {
                likesPriorityState.value = value
                sp.edit().putBoolean(KEY_LIKES_PRIORITY, value).apply()
            }
        }

    var blockWords: List<String>
        get() = blockWordsState.value
        set(value) {
            val normalized = value.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            if (blockWordsState.value != normalized) {
                blockWordsState.value = normalized
                sp.edit().putString(KEY_BLOCK_WORDS, normalized.joinToString("\n")).apply()
            }
        }

    val areaFraction: Float get() = AREA_FRACTIONS[areaLevel.coerceIn(0, 4)]
    val areaLabel: String get() = AREA_LABELS[areaLevel.coerceIn(0, 4)]
    val durationSec: Double get() = SPEED_DURATIONS[speedLevel.coerceIn(0, SPEED_DURATIONS.lastIndex)]
    val speedLabel: String get() = SPEED_LABELS[speedLevel.coerceIn(0, SPEED_LABELS.lastIndex)]
    val speedDurationLabel: String get() = SPEED_DURATION_LABELS[speedLevel.coerceIn(0, SPEED_DURATION_LABELS.lastIndex)]
    val fontSp: Float get() = BASE_FONT_SP * fontScale.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
    val fontPercent: Int get() = (fontScale.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE) * 100f).roundToInt()

    fun summary(): String = "$areaLabel · ${fontSp.roundToInt()}sp · $speedLabel"

    fun addBlockWord(word: String): Boolean {
        val trimmed = word.trim()
        if (trimmed.isEmpty()) return false
        if (blockWords.any { it.equals(trimmed, ignoreCase = true) }) return false
        blockWords = blockWords + trimmed
        return true
    }

    fun removeBlockWord(word: String) {
        blockWords = blockWords.filterNot { it == word }
    }

    fun resetDefaults() {
        areaLevelState.intValue = DEFAULT_AREA_LEVEL
        opacityState.floatValue = DEFAULT_OPACITY
        fontScaleState.floatValue = DEFAULT_FONT_SCALE
        speedLevelState.intValue = DEFAULT_SPEED_LEVEL
        avoidSubtitleState.value = DEFAULT_AVOID_SUBTITLE
        blockColorState.value = DEFAULT_BLOCK_COLOR
        mergeDuplicatesState.value = DEFAULT_MERGE_DUPLICATES
        likesPriorityState.value = DEFAULT_LIKES_PRIORITY
        blockWordsState.value = emptyList()
        sp.edit()
            .putInt(KEY_AREA_LEVEL, DEFAULT_AREA_LEVEL)
            .putFloat(KEY_OPACITY, DEFAULT_OPACITY)
            .putFloat(KEY_FONT_SCALE, DEFAULT_FONT_SCALE)
            .putString(KEY_SPEED_KEY, SPEED_KEYS[DEFAULT_SPEED_LEVEL])
            .putInt(KEY_SPEED_LEVEL, (DEFAULT_SPEED_LEVEL - 1).coerceIn(0, 4))
            .putBoolean(KEY_AVOID_SUBTITLE, DEFAULT_AVOID_SUBTITLE)
            .putBoolean(KEY_BLOCK_COLOR, DEFAULT_BLOCK_COLOR)
            .putBoolean(KEY_MERGE_DUPLICATES, DEFAULT_MERGE_DUPLICATES)
            .putBoolean(KEY_LIKES_PRIORITY, DEFAULT_LIKES_PRIORITY)
            .remove(KEY_BLOCK_WORDS)
            .apply()
    }

    val client by lazy {
        HGDanmakuClient {
            val a = sp.getString("stv.danmaku.did", null)
            val b = sp.getString("stv.danmaku.iid", null)
            if (a?.length == 19 && b?.length == 19) a to b
            else (HGCommentSign.newDeviceId() to HGCommentSign.newDeviceId()).also {
                sp.edit().putString("stv.danmaku.did", it.first).putString("stv.danmaku.iid", it.second).apply()
            }
        }
    }
}

/**
 * Shared in-memory danmaku cache & prefetch hub across official 红果, idj1 plugins, and external URLs.
 * Lets [PlayerSession.prefetch] warm episode i+1 comments ahead of gapless transitions.
 */
internal object DanmakuCache {
    private const val MAX_ENTRIES = 64
    private const val OK_TTL_MS = 5 * 60_000L
    private const val ERR_TTL_MS = 15_000L

    private class Entry(val result: HGDanmakuResult, val atMs: Long = System.currentTimeMillis()) {
        fun fresh(): Boolean = System.currentTimeMillis() - atMs < (if (result.error.isEmpty()) OK_TTL_MS else ERR_TTL_MS)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = object : LinkedHashMap<String, Entry>(MAX_ENTRIES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > MAX_ENTRIES
    }
    private val inflight = ConcurrentHashMap<String, Deferred<HGDanmakuResult>>()

    private fun key(seriesId: String, vid: String, externalUrl: String?): String =
        "$seriesId|$vid|${externalUrl.orEmpty()}"

    private fun isSupported(seriesId: String, vid: String, externalUrl: String?): Boolean =
        vid.isNotEmpty() && (externalUrl != null || seriesId.all { it.isDigit() } || PluginVideo.isPlugin(seriesId))

    fun peek(seriesId: String, vid: String, externalUrl: String?): HGDanmakuResult? {
        if (!isSupported(seriesId, vid, externalUrl)) return null
        val k = key(seriesId, vid, externalUrl)
        synchronized(cache) {
            cache[k]?.takeIf { it.fresh() }?.let { return it.result }
        }
        if (externalUrl == null && !PluginVideo.isPlugin(seriesId)) {
            return DanmakuPrefs.client.peekCached(seriesId, vid)
        }
        return null
    }

    fun prefetch(seriesId: String, vid: String, externalUrl: String?, externalLan: Boolean) {
        if (!isSupported(seriesId, vid, externalUrl)) return
        if (peek(seriesId, vid, externalUrl) != null) return
        val k = key(seriesId, vid, externalUrl)
        if (inflight[k]?.isActive == true) return
        val job = scope.async {
            val r = fetchBlocking(seriesId, vid, externalUrl, externalLan, onPartial = null)
            store(k, r)
            r
        }
        if (inflight.putIfAbsent(k, job) != null) {
            job.cancel()
        } else {
            job.invokeOnCompletion { inflight.remove(k, job) }
        }
    }

    suspend fun fetchProgressive(
        seriesId: String,
        vid: String,
        externalUrl: String?,
        externalLan: Boolean,
        onPartial: (HGDanmakuResult) -> Unit,
    ): HGDanmakuResult {
        peek(seriesId, vid, externalUrl)?.let { return it }
        val k = key(seriesId, vid, externalUrl)
        inflight[k]?.takeIf { it.isActive }?.let { pending ->
            return pending.await()
        }
        return withContext(Dispatchers.IO) {
            val r = fetchBlocking(seriesId, vid, externalUrl, externalLan, onPartial)
            store(k, r)
            r
        }
    }

    private fun store(k: String, r: HGDanmakuResult) {
        synchronized(cache) { cache[k] = Entry(r) }
    }

    private fun fetchBlocking(
        seriesId: String,
        vid: String,
        externalUrl: String?,
        externalLan: Boolean,
        onPartial: ((HGDanmakuResult) -> Unit)?,
    ): HGDanmakuResult = when {
        externalUrl != null -> ExternalDanmaku.fetch(externalUrl, externalLan)
        PluginVideo.isPlugin(seriesId) -> PluginDanmaku.fetch(seriesId, vid)
        else -> DanmakuPrefs.client.fetch(seriesId, vid, onPartial = onPartial)
    }
}

private data class DanmakuPreviewSample(
    val text: String,
    val color: Color,
    val phaseOffset: Double,
)

private val PREVIEW_SAMPLES = listOf(
    DanmakuPreviewSample("前方高能！名场面来了", Color.White, 0.14),
    DanmakuPreviewSample("这段演技太绝了", Color.White, 0.34),
    DanmakuPreviewSample("彩色弹幕效果预览", Color(0xFFFFC857), 0.52),
    DanmakuPreviewSample("节奏好紧凑根本停不下来", Color.White, 0.70),
    DanmakuPreviewSample("字号与透明度实时预览", Color.White, 0.86),
)

private data class DanmakuSpriteKey(
    val text: String,
    val badge: String,
    val bold: Boolean,
    val colorArgb: Int,
)

private class DanmakuSprite(
    val bitmap: ImageBitmap,
    val widthPx: Int,
    val heightPx: Int,
)

/**
 * Bounded LRU bitmap sprite cache for high-FPS Android danmaku.
 * Rasterizes each unique comment (stroke + fill + optional ×N badge) ONCE on Android's native Canvas so every
 * 60/90/120 Hz draw pass emits a single GPU `drawImage` per visible comment with zero per-frame shaping or shadow shaders.
 * Thread-safe so upcoming comments can be pre-warmed on [Dispatchers.Default] off the UI draw hot path.
 */
private class DanmakuSpriteCache(
    private val fontPx: Float,
    private val badgeGapPx: Float,
    private val maxEntries: Int = 180,
) {
    private val cache = object : LinkedHashMap<DanmakuSpriteKey, DanmakuSprite>(maxEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<DanmakuSpriteKey, DanmakuSprite>?): Boolean =
            size > maxEntries
    }

    private class SpritePainter(fontPx: Float, private val badgeGapPx: Float) {
        private val strokeWidthPx = (fontPx * 0.14f).coerceIn(2.2f, 5.5f)
        private val padPx = ceil(strokeWidthPx + 2f).toInt()
        private val normalTypeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        private val boldTypeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)

        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            strokeWidth = strokeWidthPx
            color = android.graphics.Color.argb(215, 0, 0, 0)
            textSize = fontPx
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            textSize = fontPx
        }
        private val badgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            strokeWidth = (strokeWidthPx * 0.85f).coerceAtLeast(2.0f)
            color = android.graphics.Color.argb(215, 0, 0, 0)
            textSize = fontPx * 0.8f
            typeface = boldTypeface
        }
        private val badgeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            textSize = fontPx * 0.8f
            typeface = boldTypeface
            color = android.graphics.Color.rgb(0xFF, 0xB3, 0x47)
        }

        fun render(text: String, badge: String, bold: Boolean, colorArgb: Int): DanmakuSprite {
            val tf = if (bold) boldTypeface else normalTypeface
            strokePaint.typeface = tf
            fillPaint.typeface = tf
            fillPaint.color = colorArgb

            val fm = fillPaint.fontMetrics
            val textW = fillPaint.measureText(text)
            val badgeW = if (badge.isNotEmpty()) badgeFillPaint.measureText(badge) else 0f
            val extraBadgeW = if (badge.isNotEmpty()) badgeGapPx + badgeW else 0f
            val contentH = fm.descent - fm.ascent

            val bmpW = ceil(textW + extraBadgeW).toInt().coerceAtLeast(1) + padPx * 2
            val bmpH = ceil(contentH).toInt().coerceAtLeast(1) + padPx * 2
            val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bmp)
            val baselineY = padPx - fm.ascent

            canvas.drawText(text, padPx.toFloat(), baselineY, strokePaint)
            canvas.drawText(text, padPx.toFloat(), baselineY, fillPaint)
            if (badge.isNotEmpty()) {
                val bx = padPx + textW + badgeGapPx
                val bfm = badgeFillPaint.fontMetrics
                val badgeBaseline = (bmpH - (bfm.descent - bfm.ascent)) * 0.5f - bfm.ascent
                canvas.drawText(badge, bx, badgeBaseline, badgeStrokePaint)
                canvas.drawText(badge, bx, badgeBaseline, badgeFillPaint)
            }
            return DanmakuSprite(bmp.asImageBitmap(), bmpW, bmpH)
        }
    }

    private val drawPainter = SpritePainter(fontPx, badgeGapPx)
    private val prewarmPainter = SpritePainter(fontPx, badgeGapPx)
    private val prewarmLock = Any()

    fun getCached(text: String, badge: String, bold: Boolean, colorArgb: Int): DanmakuSprite? {
        val key = DanmakuSpriteKey(text, badge, bold, colorArgb)
        return synchronized(cache) { cache[key] }
    }

    fun getOrRender(text: String, badge: String, bold: Boolean, colorArgb: Int): DanmakuSprite {
        val key = DanmakuSpriteKey(text, badge, bold, colorArgb)
        synchronized(cache) { cache[key] }?.let { return it }
        val sprite = drawPainter.render(text, badge, bold, colorArgb)
        synchronized(cache) { cache[key] = sprite }
        return sprite
    }

    fun prewarm(text: String, badge: String, bold: Boolean, colorArgb: Int) {
        val key = DanmakuSpriteKey(text, badge, bold, colorArgb)
        synchronized(cache) { if (cache.containsKey(key)) return }
        val sprite = synchronized(prewarmLock) { prewarmPainter.render(text, badge, bold, colorArgb) }
        synchronized(cache) { cache.putIfAbsent(key, sprite) }
    }

    fun clear() {
        synchronized(cache) { cache.clear() }
    }
}

private data class DanmakuPreparedLayout(
    val placed: List<DanmakuLayout.Placed> = emptyList(),
    val colorArgb: IntArray = IntArray(0),
)

private data class CarryOverComment(
    val placed: DanmakuLayout.Placed,
    val colorArgb: Int,
)

private fun buildDanmakuLayout(
    raw: List<HGDanmaku>,
    blockWords: List<String>,
    mergeDuplicates: Boolean,
    rows: Int,
    widthDp: Float,
    fontSp: Float,
    duration: Double,
    likesPriority: Boolean,
    timeOffset: Double = 0.0,
    initialLaneTails: Array<DanmakuStageContinuity.LaneTail?>? = null,
): DanmakuPreparedLayout {
    if (raw.isEmpty() || widthDp <= 0f) return DanmakuPreparedLayout()
    val filtered = if (blockWords.isEmpty()) raw else raw.filter { item ->
        val display = DanmakuText.display(item.text)
        blockWords.none { kw ->
            item.text.contains(kw, ignoreCase = true) || display.contains(kw, ignoreCase = true)
        }
    }
    val prepared = if (mergeDuplicates) DanmakuMerger.merge(filtered) else filtered
    val placed = DanmakuLayout.layout(
        items = prepared,
        rows0 = rows,
        screen = widthDp,
        font = fontSp,
        duration = duration,
        likesPriority = likesPriority,
        timeOffset = timeOffset,
        initialLaneTails = initialLaneTails,
    )
    val colors = IntArray(placed.size) { idx ->
        runCatching { android.graphics.Color.parseColor(placed[idx].item.color) }
            .getOrDefault(android.graphics.Color.WHITE)
    }
    return DanmakuPreparedLayout(placed, colors)
}

/**
 * Scrolling bullet-comment layer synced to a continuous virtual stage clock (iOS DanmakuOverlay).
 * Never unmounts across seamless episode transitions: ep N in-flight comments glide off naturally while
 * ep N+1 comments enter on non-overlapping lanes starting at the monotonically advanced stage offset.
 * Never intercepts touches.
 */
@Composable
fun DanmakuOverlay(
    player: Player,
    seriesId: String,
    vid: String,
    laneTop: Dp,
    bottomLimit: Dp,
    previewActive: Boolean = false,
    /** Comments address delivered by the stream itself; wins over the official 红果 comments. */
    /** Comments address delivered by the stream itself (TVBox); wins over the official 红果 comments. */
    externalUrl: String? = null,
    externalLan: Boolean = true,
    playing: Boolean = true,
    transitionSeq: Int = 0,
    lastTransitionSeamless: Boolean = false,
    previousEpisodeDurationSec: Double = 0.0,
    onStatus: (String) -> Unit,
) {
    val areaFraction = DanmakuPrefs.areaFraction
    val opacity = DanmakuPrefs.opacity
    val fontSp = DanmakuPrefs.fontSp
    val duration = DanmakuPrefs.durationSec
    val avoidSubtitle = DanmakuPrefs.avoidSubtitle
    val blockColor = DanmakuPrefs.blockColor
    val mergeDuplicates = DanmakuPrefs.mergeDuplicates
    val likesPriority = DanmakuPrefs.likesPriority
    val blockWords = DanmakuPrefs.blockWords

    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current

    // Keyed by seriesId (NEVER by vid) so in-flight comments & stage timeline survive seamless ep transitions.
    var raw by remember(seriesId) { mutableStateOf<List<HGDanmaku>>(emptyList()) }
    var stageOffset by remember(seriesId) { mutableDoubleStateOf(0.0) }
    var layoutStageOffset by remember(seriesId) { mutableDoubleStateOf(0.0) }
    var carryOver by remember(seriesId) { mutableStateOf<List<CarryOverComment>>(emptyList()) }
    var carryLaneTails by remember(seriesId) { mutableStateOf<Array<DanmakuStageContinuity.LaneTail?>?>(null) }
    var appliedTransitionSeq by remember(seriesId) { mutableIntStateOf(transitionSeq) }
    val latestStageOffset by rememberUpdatedState(stageOffset)
    val latestSeamless by rememberUpdatedState(lastTransitionSeamless)

    val clockState = remember(player, seriesId) { mutableDoubleStateOf(player.currentPosition / 1000.0) }
    var exoPlaying by remember(player) { mutableStateOf(player.isPlaying) }
    var resumeEpoch by remember { mutableIntStateOf(0) }
    var discontinuitySeq by remember(player) { mutableIntStateOf(0) }
    DisposableEffect(player) {
        val l = object : androidx.media3.common.Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) { exoPlaying = isPlaying }
            override fun onPositionDiscontinuity(
                oldPosition: androidx.media3.common.Player.PositionInfo,
                newPosition: androidx.media3.common.Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                    carryOver = emptyList()
                    carryLaneTails = null
                    clockState.doubleValue = latestStageOffset + (player.currentPosition / 1000.0).coerceAtLeast(0.0)
                    discontinuitySeq++
                }
            }
        }
        player.addListener(l)
        onDispose { player.removeListener(l) }
    }
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, ev ->
            if (ev == androidx.lifecycle.Lifecycle.Event.ON_RESUME) resumeEpoch++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    val currentDuration by rememberUpdatedState(duration)
    val previewPhaseState = remember { mutableDoubleStateOf(0.0) }
    LaunchedEffect(previewActive) {
        if (!previewActive) return@LaunchedEffect
        var lastNs = 0L
        while (isActive) {
            withFrameNanos { frameNs ->
                val dtSec = if (lastNs == 0L) 0.0 else (frameNs - lastNs).coerceIn(0L, 100_000_000L) / 1_000_000_000.0
                lastNs = frameNs
                previewPhaseState.doubleValue = (previewPhaseState.doubleValue + dtSec / currentDuration) % 1.0
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wPx = with(density) { maxWidth.toPx() }
        val fontPx = with(density) { fontSp.sp.toPx() }
        val badgeGapPx = with(density) { 4.dp.toPx() }
        val laneH = fontSp * 1.55f
        val availableH = (maxHeight - laneTop).value.coerceAtLeast(0f)
        val subtitleGuard = if (avoidSubtitle) maxOf(maxHeight.value * 0.18f, 72f) else 0f
        val baseBottom = minOf(bottomLimit.value, maxHeight.value * 0.08f)
        val bottomReserve = if (avoidSubtitle) maxOf(subtitleGuard, baseBottom) else baseBottom
        val usableH = (availableH - bottomReserve).coerceAtLeast(laneH)
        val maxRows = (usableH / laneH).toInt().coerceIn(1, 40)
        val targetH = (availableH * areaFraction).coerceAtMost(usableH).coerceAtLeast(laneH)
        val rows = (targetH / laneH).toInt().coerceIn(1, maxRows)

        val layoutData by produceState(
            initialValue = if (raw.size <= 250) {
                buildDanmakuLayout(raw, blockWords, mergeDuplicates, rows, maxWidth.value, fontSp, duration, likesPriority, layoutStageOffset, carryLaneTails)
            } else {
                DanmakuPreparedLayout()
            },
            raw, blockWords, mergeDuplicates, maxWidth, rows, fontSp, duration, likesPriority, layoutStageOffset, carryLaneTails,
        ) {
            value = if (raw.size <= 250) {
                buildDanmakuLayout(raw, blockWords, mergeDuplicates, rows, maxWidth.value, fontSp, duration, likesPriority, layoutStageOffset, carryLaneTails)
            } else {
                withContext(Dispatchers.Default) {
                    buildDanmakuLayout(raw, blockWords, mergeDuplicates, rows, maxWidth.value, fontSp, duration, likesPriority, layoutStageOffset, carryLaneTails)
                }
            }
        }
        val placed = layoutData.placed
        val colorArgb = layoutData.colorArgb

        // Handle episode transitions cleanly: seamless auto-advance carries in-flight comments & lane tails; manual switches reset to t=0.
        LaunchedEffect(transitionSeq) {
            if (transitionSeq == appliedTransitionSeq) return@LaunchedEffect
            appliedTransitionSeq = transitionSeq
            if (lastTransitionSeamless) {
                val curT = clockState.doubleValue
                val combinedPlaced = ArrayList<DanmakuLayout.Placed>(carryOver.size + placed.size)
                val colorLookup = HashMap<DanmakuLayout.Placed, Int>(carryOver.size + placed.size)
                for (c in carryOver) {
                    if (curT - c.placed.stageTime in 0.0..<duration) {
                        combinedPlaced.add(c.placed)
                        colorLookup[c.placed] = c.colorArgb
                    }
                }
                for (idx in placed.indices) {
                    val p = placed[idx]
                    if (curT - p.stageTime in 0.0..<duration) {
                        combinedPlaced.add(p)
                        colorLookup[p] = colorArgb[idx]
                    }
                }
                val (activePlaced, tails) = DanmakuStageContinuity.captureActiveCarryOver(
                    placed = combinedPlaced,
                    stageTime = curT,
                    duration = duration,
                    rows0 = rows,
                    screen = maxWidth.value,
                )
                val nextOffset = DanmakuStageContinuity.nextStageOffset(stageOffset, previousEpisodeDurationSec, curT)
                carryOver = activePlaced.map { p -> CarryOverComment(p, colorLookup[p] ?: android.graphics.Color.WHITE) }
                carryLaneTails = tails
                stageOffset = nextOffset
                val rawPos = (player.currentPosition / 1000.0).coerceAtLeast(0.0)
                clockState.doubleValue = maxOf(curT, nextOffset + rawPos)
            } else {
                carryOver = emptyList()
                carryLaneTails = null
                stageOffset = 0.0
                layoutStageOffset = 0.0
                clockState.doubleValue = (player.currentPosition / 1000.0).coerceAtLeast(0.0)
                discontinuitySeq++
            }
        }

        // Load or immediately apply prefetched danmaku for the active episode (delivering page 1 right away).
        LaunchedEffect(seriesId, vid, externalUrl, transitionSeq) {
            if (vid.isEmpty() || (externalUrl == null && !seriesId.all { it.isDigit() } && !PluginVideo.isPlugin(seriesId))) {
                raw = emptyList()
                return@LaunchedEffect
            }
            val cached = DanmakuCache.peek(seriesId, vid, externalUrl)
            if (cached != null) {
                layoutStageOffset = stageOffset
                raw = cached.items
                onStatus(if (cached.items.isEmpty()) cached.notice else cached.notice.ifEmpty { "本集 ${cached.items.size} 条" })
                return@LaunchedEffect
            }
            raw = emptyList()
            onStatus("弹幕加载中…")
            val mainScope = this
            val r = DanmakuCache.fetchProgressive(seriesId, vid, externalUrl, externalLan) { partial ->
                if (mainScope.isActive) {
                    mainScope.launch {
                        layoutStageOffset = stageOffset
                        raw = partial.items
                        onStatus("本集已载入 ${partial.items.size} 条…")
                    }
                }
            }
            layoutStageOffset = stageOffset
            raw = r.items
            onStatus(if (r.items.isEmpty()) r.notice else r.notice.ifEmpty { "本集 ${r.items.size} 条" })
        }

        // Smooth VSync-interpolated virtual stage clock anchored to ExoPlayer position so 90/120Hz displays never micro-stutter.
        // Completely idle (0 Hz) when paused or when both current & carry-over comments are empty.
        val hasComments = raw.isNotEmpty() || carryOver.isNotEmpty()
        val moving = (playing || exoPlaying) && hasComments
        LaunchedEffect(player, moving, resumeEpoch) {
            var est = maxOf(clockState.doubleValue, latestStageOffset + (player.currentPosition / 1000.0).coerceAtLeast(0.0))
            if (!latestSeamless && carryOver.isEmpty()) {
                est = latestStageOffset + (player.currentPosition / 1000.0).coerceAtLeast(0.0)
            }
            var lastRawStage = est
            var lastRawPos = (player.currentPosition / 1000.0).coerceAtLeast(0.0)
            var lastFrameNs = 0L
            var lastSeenDiscontinuity = discontinuitySeq
            clockState.doubleValue = est
            if (!moving) return@LaunchedEffect
            while (isActive) {
                withFrameNanos { frameNs ->
                    val rawPos = (player.currentPosition / 1000.0).coerceAtLeast(0.0)
                    val offsetNow = latestStageOffset
                    val rawStage = offsetNow + rawPos
                    val isPlayingNow = player.isPlaying && player.playbackState == Player.STATE_READY
                    if (lastSeenDiscontinuity != discontinuitySeq) {
                        lastSeenDiscontinuity = discontinuitySeq
                        est = rawStage
                        lastRawStage = rawStage
                        lastRawPos = rawPos
                        lastFrameNs = frameNs
                    } else if (!isPlayingNow) {
                        // During brief gapless handoff frames, never snap backwards below active carry-over time.
                        est = if (carryOver.isNotEmpty() && rawStage < est - 1.0) est else rawStage
                        lastRawStage = rawStage
                        lastRawPos = rawPos
                        lastFrameNs = frameNs
                    } else {
                        val dt = if (lastFrameNs == 0L) 0.0 else ((frameNs - lastFrameNs).coerceIn(0L, 100_000_000L)) / 1_000_000_000.0
                        lastFrameNs = frameNs
                        val rate = player.playbackParameters.speed.toDouble().coerceAtLeast(0.1)
                        est += dt * rate
                        // If ExoPlayer auto-transitioned (rawPos wrapped back to ~0) 1 frame before Compose updated stageOffset,
                        // keep advancing monotonically via VSync dt until stageOffset catches up.
                        val wrappedBeforeOffset = rawPos + 1.5 < lastRawPos && rawStage < est - 1.0
                        if (!wrappedBeforeOffset) {
                            if (abs(rawStage - lastRawStage) > 0.001) {
                                val drift = abs(rawStage - est)
                                est = if (drift > 0.35) rawStage else est + (rawStage - est) * 0.22
                                lastRawStage = rawStage
                            } else if (est > rawStage + 0.35) {
                                est = rawStage + 0.35
                            }
                        }
                        lastRawPos = rawPos
                    }
                    clockState.doubleValue = est
                    // Drop expired carry-over comments once they have glided completely off the left edge.
                    if (carryOver.isNotEmpty() && carryOver.all { est - it.placed.stageTime >= currentDuration }) {
                        carryOver = emptyList()
                    }
                }
            }
        }

        // Keep spriteCache alive across episode switches (only recreates if font size / density changes).
        val spriteCache = remember(fontPx, badgeGapPx) { DanmakuSpriteCache(fontPx, badgeGapPx) }
        DisposableEffect(spriteCache) { onDispose { spriteCache.clear() } }

        // Background sprite pre-warmer: rasterizes upcoming 2.5s of comments off the UI draw hot path.
        LaunchedEffect(placed, spriteCache, blockColor, moving) {
            if (placed.isEmpty() || !moving) return@LaunchedEffect
            while (isActive) {
                val tNow = clockState.doubleValue
                withContext(Dispatchers.Default) {
                    var lo = 0
                    var hi = placed.size
                    while (lo < hi) {
                        val m = (lo + hi) ushr 1
                        if (placed[m].stageTime < tNow - 0.5) lo = m + 1 else hi = m
                    }
                    var warmed = 0
                    var idx = lo
                    while (idx < placed.size && warmed < 24) {
                        val p = placed[idx]
                        if (p.stageTime > tNow + 2.5) break
                        val merged = p.item.count > 1
                        val argb = if (blockColor) android.graphics.Color.WHITE else colorArgb[idx]
                        spriteCache.prewarm(
                            text = p.text,
                            badge = if (merged) p.badge else "",
                            bold = merged || p.item.likes >= 50,
                            colorArgb = argb,
                        )
                        warmed++
                        idx++
                    }
                }
                delay(450L)
            }
        }

        val areaLabel = DanmakuPrefs.AREA_LABELS[DanmakuPrefs.areaLevel.coerceIn(0, 4)]
        val guideText = "弹幕显示区域 · $areaLabel"
        val guideStyle = remember { TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium) }
        val guideLayout = remember(guideText, previewActive) {
            if (previewActive) measurer.measure(guideText, guideStyle) else null
        }
        val dashEffect = remember(density) {
            with(density) { PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()), 0f) }
        }

        // Keep Canvas mounted continuously across episode switches so spriteCache and in-flight comments never tear down.
        Canvas(Modifier.fillMaxSize()) {
            val activeCarry = carryOver
            if (placed.isEmpty() && activeCarry.isEmpty() && !previewActive) return@Canvas
            val t = clockState.doubleValue
            val laneTopPx = laneTop.toPx()
            val laneHPx = laneH.dp.toPx()
            var syncRasters = 0
            val maxSyncRasters = 4

            if (previewActive) {
                val areaHeightPx = rows * laneHPx
                drawRect(
                    color = Color.White.copy(alpha = 0.06f),
                    topLeft = Offset(0f, laneTopPx),
                    size = Size(size.width, areaHeightPx),
                )
            }

            fun drawPlacedItem(p: DanmakuLayout.Placed, argb: Int) {
                val elapsed = t - p.stageTime
                if (elapsed < 0.0 || elapsed >= duration || p.lane >= rows) return
                val merged = p.item.count > 1
                val badge = if (merged) p.badge else ""
                val bold = merged || p.item.likes >= 50
                val cachedSprite = spriteCache.getCached(p.text, badge, bold, argb)
                val sprite = if (cachedSprite != null) {
                    cachedSprite
                } else if (syncRasters < maxSyncRasters) {
                    syncRasters++
                    spriteCache.getOrRender(p.text, badge, bold, argb)
                } else {
                    return
                }
                val travelW = maxOf(p.width.dp.toPx(), sprite.widthPx.toFloat())
                val x = wPx - (elapsed / duration).toFloat() * (wPx + travelW)
                val y = laneTopPx + laneHPx / 2f + p.lane * laneHPx
                drawImage(
                    image = sprite.bitmap,
                    topLeft = Offset(x, y - sprite.heightPx / 2f),
                    alpha = opacity,
                )
            }

            // 1. Draw in-flight comments carried over from the previous episode until they glide off screen.
            for (c in activeCarry) {
                val argb = if (blockColor) android.graphics.Color.WHITE else c.colorArgb
                drawPlacedItem(c.placed, argb)
            }

            // 2. Draw current episode comments on the continuous virtual stage clock.
            var lo = 0
            var hi = placed.size
            while (lo < hi) {
                val m = (lo + hi) ushr 1
                if (placed[m].stageTime < t - duration) lo = m + 1 else hi = m
            }
            var i = lo
            while (i < placed.size) {
                val idx = i
                val p = placed[idx]
                if (p.stageTime > t) break
                i++
                val argb = if (blockColor) android.graphics.Color.WHITE else colorArgb[idx]
                drawPlacedItem(p, argb)
            }

            if (previewActive) {
                val previewPhase = previewPhaseState.doubleValue
                val previewLanes = intArrayOf(
                    0,
                    (rows / 4).coerceIn(0, rows - 1),
                    (rows / 2).coerceIn(0, rows - 1),
                    ((3 * rows) / 4).coerceIn(0, rows - 1),
                    (rows - 1).coerceAtLeast(0),
                )
                PREVIEW_SAMPLES.forEachIndexed { idx, sample ->
                    val argb = if (blockColor) android.graphics.Color.WHITE else sample.color.toArgb()
                    val sprite = spriteCache.getOrRender(sample.text, "", bold = false, colorArgb = argb)
                    val progress = ((previewPhase + sample.phaseOffset) % 1.0).toFloat()
                    val x = wPx - progress * (wPx + sprite.widthPx)
                    val y = laneTopPx + laneHPx / 2f + previewLanes[idx] * laneHPx
                    drawImage(
                        image = sprite.bitmap,
                        topLeft = Offset(x, y - sprite.heightPx / 2f),
                        alpha = opacity,
                    )
                }

                val areaBottomPx = laneTopPx + rows * laneHPx
                drawLine(
                    color = Color.White.copy(alpha = 0.45f),
                    start = Offset(0f, areaBottomPx),
                    end = Offset(size.width, areaBottomPx),
                    strokeWidth = 1.2.dp.toPx(),
                    pathEffect = dashEffect,
                )
                guideLayout?.let { label ->
                    val padH = 10.dp.toPx()
                    val padV = 4.dp.toPx()
                    val pillW = label.size.width + padH * 2f
                    val pillH = label.size.height + padV * 2f
                    val pillX = (size.width - pillW) / 2f
                    val maxPillY = (size.height - pillH - 4.dp.toPx()).coerceAtLeast(laneTopPx + 2.dp.toPx())
                    val pillY = (areaBottomPx - pillH / 2f).coerceIn(laneTopPx + 2.dp.toPx(), maxPillY)
                    val radius = CornerRadius(pillH / 2f, pillH / 2f)
                    drawRoundRect(
                        color = Color(0xFF14161B).copy(alpha = 0.78f),
                        topLeft = Offset(pillX, pillY),
                        size = Size(pillW, pillH),
                        cornerRadius = radius,
                    )
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.35f),
                        topLeft = Offset(pillX, pillY),
                        size = Size(pillW, pillH),
                        cornerRadius = radius,
                        style = Stroke(width = 0.8.dp.toPx()),
                    )
                    drawText(
                        label,
                        color = Color.White.copy(alpha = 0.92f),
                        topLeft = Offset(pillX + padH, pillY + padV),
                    )
                }
            }
        }
    }
}

/** Interactive Liquid Glass danmaku settings sheet rendered over live video + danmaku preview. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DanmakuSettingsSheet(
    pc: IdjColors,
    onDismiss: () -> Unit,
    onReset: (() -> Unit)? = null,
) {
    val haptic = LocalHapticFeedback.current
    val keyboard = LocalSoftwareKeyboardController.current
    val liquid = GlassStylePref.style == GlassStyle.LIQUID

    val areaLevel = DanmakuPrefs.areaLevel
    val opacity = DanmakuPrefs.opacity
    val fontScale = DanmakuPrefs.fontScale
    val speedLevel = DanmakuPrefs.speedLevel
    val avoidSubtitle = DanmakuPrefs.avoidSubtitle
    val blockColor = DanmakuPrefs.blockColor
    val mergeDuplicates = DanmakuPrefs.mergeDuplicates
    val likesPriority = DanmakuPrefs.likesPriority
    val blockWords = DanmakuPrefs.blockWords

    var wordDraft by remember { mutableStateOf("") }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "弹幕设置",
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        Box(
            Modifier
                .then(
                    if (liquid) Modifier.glassPill(RoundedCornerShape(50), selected = false, dark = true, accent = pc.accent)
                    else Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.08f))
                        .border(0.8.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50)),
                )
                .pressClick(0.94f, label = "重置弹幕设置") {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    DanmakuPrefs.resetDefaults()
                    wordDraft = ""
                    onReset?.invoke()
                }
                .padding(horizontal = 12.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("重置", color = Color.White.copy(alpha = 0.88f), fontSize = 12.sp, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.width(8.dp))
        Box(
            Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.10f))
                .pressClick(0.92f, label = "关闭", onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Close, contentDescription = "关闭", tint = Color.White.copy(alpha = 0.78f), modifier = Modifier.size(16.dp))
        }
    }

    Spacer(Modifier.height(14.dp))

    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        DanmakuFilterChip("防挡字幕", avoidSubtitle, pc) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            DanmakuPrefs.avoidSubtitle = !avoidSubtitle
        }
        DanmakuFilterChip("合并重复", mergeDuplicates, pc) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            DanmakuPrefs.mergeDuplicates = !mergeDuplicates
        }
        DanmakuFilterChip("高赞优先", likesPriority, pc) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            DanmakuPrefs.likesPriority = !likesPriority
        }
        DanmakuFilterChip("屏蔽彩色", blockColor, pc) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            DanmakuPrefs.blockColor = !blockColor
        }
    }

    Spacer(Modifier.height(16.dp))

    DanmakuSliderHeader("显示区域", DanmakuPrefs.areaLabel, pc.accent)
    Spacer(Modifier.height(8.dp))
    DanmakuStepBar(
        labels = DanmakuPrefs.AREA_STEPS,
        selected = areaLevel,
        pc = pc,
        onSelect = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            DanmakuPrefs.areaLevel = it
        },
    )

    Spacer(Modifier.height(14.dp))

    DanmakuSliderHeader("不透明度", "${(opacity * 100f).roundToInt()}%", pc.accent)
    Spacer(Modifier.height(6.dp))
    DanmakuContinuousSlider(
        value = opacity,
        valueRange = 0.20f..1.0f,
        accent = pc.accent,
        onValueChange = { DanmakuPrefs.opacity = it },
    )

    Spacer(Modifier.height(12.dp))

    DanmakuSliderHeader("弹幕字号", "${(fontScale * 100f).roundToInt()}% · ${DanmakuPrefs.fontSp.roundToInt()}sp", pc.accent)
    Spacer(Modifier.height(6.dp))
    DanmakuContinuousSlider(
        value = fontScale,
        valueRange = DanmakuPrefs.MIN_FONT_SCALE..DanmakuPrefs.MAX_FONT_SCALE,
        accent = pc.accent,
        onValueChange = { DanmakuPrefs.fontScale = it },
    )
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        DanmakuPrefs.FONT_PRESETS.forEach { (label, presetScale) ->
            val on = abs(fontScale - presetScale) < 0.05f
            Box(
                Modifier
                    .weight(1f)
                    .height(30.dp)
                    .then(
                        if (liquid) Modifier.glassPill(RoundedCornerShape(9.dp), selected = on, dark = true, accent = pc.accent)
                        else Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (on) pc.accentSoft else Color.White.copy(alpha = 0.08f))
                            .border(0.8.dp, if (on) pc.accent.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.10f), RoundedCornerShape(9.dp)),
                    )
                    .pressClick(0.95f, label = label) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        DanmakuPrefs.fontScale = presetScale
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label,
                    color = if (on) pc.accent else Color.White.copy(alpha = 0.84f),
                    fontSize = 11.5.sp,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }

    Spacer(Modifier.height(12.dp))

    DanmakuSliderHeader("弹幕速度", "${DanmakuPrefs.speedLabel} · ${DanmakuPrefs.speedDurationLabel}", pc.accent)
    Spacer(Modifier.height(8.dp))
    DanmakuStepBar(
        labels = DanmakuPrefs.SPEED_LABELS,
        selected = speedLevel,
        pc = pc,
        onSelect = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            DanmakuPrefs.speedLevel = it
        },
    )

    Spacer(Modifier.height(16.dp))

    DanmakuSliderHeader(
        "弹幕屏蔽词",
        if (blockWords.isEmpty()) "未添加" else "${blockWords.size} 个",
        if (blockWords.isEmpty()) Color.White.copy(alpha = 0.45f) else pc.accent,
    )
    Spacer(Modifier.height(8.dp))

    fun submitWord() {
        if (DanmakuPrefs.addBlockWord(wordDraft)) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            wordDraft = ""
            keyboard?.hide()
        }
    }

    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .weight(1f)
                .height(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Color.White.copy(alpha = 0.08f))
                .border(0.8.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (wordDraft.isEmpty()) {
                Text(
                    "输入屏蔽关键词…",
                    color = Color.White.copy(alpha = 0.40f),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = wordDraft,
                onValueChange = { wordDraft = it },
                singleLine = true,
                textStyle = TextStyle(color = Color.White, fontSize = 13.sp),
                cursorBrush = SolidColor(pc.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submitWord() }),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        val canAdd = wordDraft.trim().isNotEmpty()
        Box(
            Modifier
                .height(38.dp)
                .then(
                    if (liquid) Modifier.glassPill(RoundedCornerShape(12.dp), selected = canAdd, dark = true, accent = pc.accent)
                    else Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (canAdd) pc.accentSoft else Color.White.copy(alpha = 0.06f))
                        .border(0.8.dp, if (canAdd) pc.accent.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.10f), RoundedCornerShape(12.dp)),
                )
                .pressClick(0.95f, enabled = canAdd, label = "添加屏蔽词") { submitWord() }
                .padding(horizontal = 14.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "添加",
                color = if (canAdd) pc.accent else Color.White.copy(alpha = 0.35f),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }

    if (blockWords.isEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text(
            "添加后将自动过滤包含该词的弹幕（不区分大小写）",
            color = Color.White.copy(alpha = 0.42f),
            fontSize = 11.sp,
        )
    } else {
        Spacer(Modifier.height(10.dp))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            blockWords.forEach { word ->
                Row(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color.White.copy(alpha = 0.10f))
                        .border(0.8.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(50))
                        .clickable {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            DanmakuPrefs.removeBlockWord(word)
                        }
                        .padding(start = 11.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Text(
                        word,
                        color = Color.White.copy(alpha = 0.90f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 180.dp),
                    )
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = "移除 $word",
                        tint = Color.White.copy(alpha = 0.58f),
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DanmakuSliderHeader(title: String, valueText: String, valueColor: Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            color = Color.White.copy(alpha = 0.72f),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        Text(
            valueText,
            color = valueColor,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun DanmakuStepBar(
    labels: List<String>,
    selected: Int,
    pc: IdjColors,
    onSelect: (Int) -> Unit,
) {
    val liquid = GlassStylePref.style == GlassStyle.LIQUID
    val rows = remember(labels) {
        if (labels.size <= 5) listOf(labels.indices.toList())
        else {
            val split = (labels.size + 1) / 2
            listOf((0 until split).toList(), (split until labels.size).toList())
        }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        rows.forEach { rowIndices ->
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rowIndices.forEach { idx ->
                    val title = labels[idx]
                    val on = idx == selected
                    Box(
                        Modifier
                            .weight(1f)
                            .height(34.dp)
                            .then(
                                if (liquid) Modifier.glassPill(RoundedCornerShape(10.dp), selected = on, dark = true, accent = pc.accent)
                                else Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (on) pc.accentSoft else Color.White.copy(alpha = 0.08f))
                                    .border(0.8.dp, if (on) pc.accent.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.10f), RoundedCornerShape(10.dp)),
                            )
                            .pressClick(0.95f, label = title) { if (!on) onSelect(idx) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            title,
                            color = if (on) pc.accent else Color.White.copy(alpha = 0.84f),
                            fontSize = 12.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DanmakuContinuousSlider(
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    accent: Color,
    onValueChange: (Float) -> Unit,
) {
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.001f)
    var dragging by remember { mutableStateOf(false) }
    val currentOnChange by rememberUpdatedState(onValueChange)
    val frac = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val trackH by animateDpAsState(if (dragging) 8.dp else 5.dp, DS.press(), label = "dmTrack")
    val knobSize by animateDpAsState(if (dragging) 20.dp else 15.dp, DS.press(), label = "dmKnob")

    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(28.dp)
            .pointerInput(valueRange) {
                detectTapGestures { offset ->
                    val f = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    currentOnChange(valueRange.start + f * span)
                }
            }
            .pointerInput(valueRange) {
                detectHorizontalDragGestures(
                    onDragStart = { offset ->
                        dragging = true
                        val f = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        currentOnChange(valueRange.start + f * span)
                    },
                    onDragEnd = { dragging = false },
                    onDragCancel = { dragging = false },
                ) { change, _ ->
                    change.consume()
                    val f = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    currentOnChange(valueRange.start + f * span)
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val w = maxWidth
        Box(Modifier.fillMaxWidth().height(trackH).clip(RoundedCornerShape(50)).background(Color.White.copy(alpha = 0.18f)))
        Box(Modifier.width(w * frac).height(trackH).clip(RoundedCornerShape(50)).background(accent))
        if (dragging) {
            Box(
                Modifier
                    .offset(x = (w * frac) - knobSize)
                    .size(knobSize * 2)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.22f)),
            )
        }
        Box(
            Modifier
                .offset(x = (w * frac) - knobSize / 2)
                .size(knobSize)
                .shadow(3.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

@Composable
private fun DanmakuFilterChip(label: String, selected: Boolean, pc: IdjColors, onClick: () -> Unit) {
    val liquid = GlassStylePref.style == GlassStyle.LIQUID
    Row(
        Modifier
            .then(
                if (liquid) Modifier.glassPill(RoundedCornerShape(50), selected = selected, dark = true, accent = pc.accent)
                else Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) pc.accentSoft else Color.White.copy(alpha = 0.08f))
                    .border(0.8.dp, if (selected) pc.accent.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.12f), RoundedCornerShape(50)),
            )
            .pressClick(0.95f, label = label, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (selected) {
            Icon(
                Icons.Filled.Check,
                contentDescription = null,
                tint = pc.accent,
                modifier = Modifier.size(14.dp),
            )
        }
        Text(
            label,
            color = if (selected) pc.accent else Color.White.copy(alpha = 0.84f),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}
