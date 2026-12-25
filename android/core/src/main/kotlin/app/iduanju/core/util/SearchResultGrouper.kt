package app.iduanju.core.util

import app.iduanju.core.hongguo.HGSeries
import java.text.Normalizer

/**
 * Pure client-side title normalizer & multi-source search grouper.
 * Shared across Android search results and JVM unit tests (matches iOS/Desktop behavior).
 */
object SearchResultGrouper {
    data class Group(
        val key: String,
        val items: List<HGSeries>,
    ) {
        val primary: HGSeries get() = items.first()
        val sourceCount: Int get() = items.size
    }

    private val bracketNoiseRe = Regex("""[\(\[\{【（]([^)\]}】）]{1,18})[\)\]\}】）]""")
    private val innerNoiseRe = Regex(
        """^(?:hd|bd|4k|8k|1080p|720p|480p|tc|ts|cam|web[- ]?dl|bluray|dvd|uhd|hdr|dolby|国语|粤语|英语|日语|韩语|原声|双语|中字|中英双字|中英字幕|繁中|简中|高清|超清|蓝光|标清|全集|完结|已完结|全\d+集|更新至?\d+集|第\d+集|未删减|删减版|完整版|抢先版|修复版|导演剪辑版|剧场版|纯享版|解说|[\s·/／\-_|,，]+)+$""",
        RegexOption.IGNORE_CASE,
    )
    private val trailingNoiseRe = Regex(
        """(?:[\s\-_/·]+(?:hd|bd|4k|1080p|720p|tc|ts|国语|粤语|双语|中字|高清|超清|蓝光|全集|完结|未删减|抢先版|完整版|更新至?\d+集|全\d+集))+$""",
        RegexOption.IGNORE_CASE,
    )
    private val seasonZhRe = Regex("""第([一二三四五六七八九十百\d]+)([季部])""")
    private val seasonEnRe = Regex("""(?:^|[\s\-_])(?:season\s*|s)0?(\d{1,2})(?=$|[\s\-_])""", RegexOption.IGNORE_CASE)
    private val nonAlnumRe = Regex("""[^\p{L}\p{N}]+""")

    private fun parseSeasonNumber(raw: String): Int? {
        raw.toIntOrNull()?.let { return it }
        val digits = mapOf(
            '零' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3,
            '四' to 4, '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9,
        )
        if (raw == "十") return 10
        if ('十' in raw) {
            val parts = raw.split('十')
            val tens = if (parts[0].isEmpty()) 1 else (digits[parts[0][0]] ?: 1)
            val ones = if (parts.size > 1 && parts[1].isNotEmpty()) (digits[parts[1][0]] ?: 0) else 0
            return tens * 10 + ones
        }
        return raw.firstOrNull()?.let { digits[it] }
    }

    fun normalizeTitle(raw: String): String {
        val base = raw.trim()
        if (base.isEmpty()) return ""
        var s = Normalizer.normalize(base, Normalizer.Form.NFKC).lowercase()

        s = bracketNoiseRe.replace(s) { m ->
            val inner = m.groupValues[1].trim()
            if (inner.isNotEmpty() && innerNoiseRe.matches(inner)) " " else m.value
        }

        s = trailingNoiseRe.replace(s, "")

        s = seasonZhRe.replace(s) { m ->
            val n = parseSeasonNumber(m.groupValues[1])
            val unit = m.groupValues[2]
            if (n != null) "第${n}${unit}" else m.value
        }

        s = seasonEnRe.replace(s) { m ->
            val n = m.groupValues[1].toIntOrNull()
            if (n != null && n > 0) "第${n}季" else m.value
        }

        val cleaned = nonAlnumRe.replace(s, "")
        return cleaned.ifEmpty { base.lowercase() }
    }

    private fun bigramDice(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        if (a.length < 2 || b.length < 2) return 0.0
        val countsA = HashMap<String, Int>()
        for (i in 0 until a.length - 1) {
            val bg = a.substring(i, i + 2)
            countsA[bg] = (countsA[bg] ?: 0) + 1
        }
        var overlap = 0
        for (i in 0 until b.length - 1) {
            val bg = b.substring(i, i + 2)
            val rem = countsA[bg] ?: 0
            if (rem > 0) {
                overlap++
                countsA[bg] = rem - 1
            }
        }
        return (2.0 * overlap) / ((a.length - 1) + (b.length - 1))
    }

    /**
     * Title match tier for 换源 (switch-source):
     * 0 = exact normalized title match, 1 = containment match,
     * 2 = strong bigram similarity (>= 0.55), 3 = unrelated (excluded).
     */
    fun switchSourceMatchTier(candidateTitle: String, targetTitle: String): Int {
        val targetNorm = normalizeTitle(targetTitle)
        val candNorm = normalizeTitle(candidateTitle)
        if (targetNorm.isEmpty() || candNorm.isEmpty()) return 3
        if (candNorm == targetNorm) return 0
        if (minOf(candNorm.length, targetNorm.length) >= 2 &&
            (candNorm.contains(targetNorm) || targetNorm.contains(candNorm))
        ) return 1
        if (minOf(candNorm.length, targetNorm.length) >= 3 &&
            bigramDice(candNorm, targetNorm) >= 0.55
        ) return 2
        return 3
    }

    /**
     * Relevance tier for search results against the user's query (lower is more relevant).
     */
    fun searchRelevanceTier(item: HGSeries, query: String): Int {
        val qRaw = query.trim().lowercase()
        val qNorm = normalizeTitle(query)
        if (qRaw.isEmpty() && qNorm.isEmpty()) return 0
        val candNorm = normalizeTitle(item.title)
        if (qNorm.isNotEmpty() && candNorm == qNorm) return 0
        if (qNorm.isNotEmpty() && candNorm.startsWith(qNorm)) return 1
        if (qNorm.isNotEmpty() &&
            (candNorm.contains(qNorm) || (candNorm.length >= 2 && qNorm.contains(candNorm)))
        ) return 2
        if (qRaw.isNotEmpty() && (
                item.author?.lowercase()?.contains(qRaw) == true ||
                    item.subtitle?.lowercase()?.contains(qRaw) == true ||
                    item.tags.any { it.lowercase().contains(qRaw) }
                )
        ) return 3
        if (qNorm.length >= 2 && candNorm.length >= 2 && bigramDice(candNorm, qNorm) >= 0.40) return 4
        return 5
    }

    fun rankByQuery(items: List<HGSeries>, query: String): List<HGSeries> {
        if (query.isBlank() || items.size <= 1) return items
        return items.withIndex()
            .sortedWith(compareBy<IndexedValue<HGSeries>> { searchRelevanceTier(it.value, query) }.thenBy { it.index })
            .map { it.value }
    }

    private val cjkRe = Regex("""[\u3400-\u9FFF\uF900-\uFAFF\u3040-\u30FF\uAC00-\uD7AF]""")

    /**
     * query 是否含中日韩字符。纯拉丁/拼音查询（"kuangbiao"、"squid"）可能搜的是译名或拼音，
     * 此时不能按标题字面相关性过滤，否则会把源里的中文标题全误杀。
     */
    fun queryNeedsRelevanceFilter(query: String): Boolean = cjkRe.containsMatchIn(query)

    /**
     * 丢掉完全不相关（tier 5）的结果 —— 有些采集站/插件关键词没命中时仍返回整页最新/推荐，
     * 以前只排序不过滤，垃圾条目会平铺在结果里（表现为「搜 A 出来一堆毫不相干的剧」）。
     * 返回 (保留项, 被隐藏条数)。空 query / 拉丁 query / 空列表一律原样返回。
     */
    fun partitionRelevant(items: List<HGSeries>, query: String): Pair<List<HGSeries>, Int> {
        val q = query.trim()
        if (q.isEmpty() || items.isEmpty() || !queryNeedsRelevanceFilter(q)) return items to 0
        val kept = items.filter { searchRelevanceTier(it, q) <= 4 }
        return kept to (items.size - kept.size)
    }

    fun group(
        items: List<HGSeries>,
        sourceOf: (HGSeries) -> String = { inferSourceId(it.seriesId) },
        pinnedSourceIds: Set<String> = emptySet(),
        query: String = "",
    ): List<Group> {
        val order = ArrayList<String>()
        val buckets = LinkedHashMap<String, MutableList<HGSeries>>()
        val seenIds = HashMap<String, MutableSet<String>>()

        for (item in items) {
            val key = normalizeTitle(item.title)
            val list = buckets.getOrPut(key) {
                order += key
                seenIds[key] = HashSet()
                ArrayList()
            }
            if (seenIds[key]!!.add(item.seriesId)) {
                list += item
            }
        }

        val groups = order.mapNotNull { key ->
            val list = buckets[key] ?: return@mapNotNull null
            if (list.isEmpty()) return@mapNotNull null
            val ranked = list.withIndex().sortedWith(
                compareByDescending<IndexedValue<HGSeries>> { sourceOf(it.value) in pinnedSourceIds }
                    .thenByDescending { it.value.cover.isNotEmpty() }
                    .thenByDescending { it.value.episodeCount }
                    .thenBy { it.index },
            ).map { it.value }
            Group(key = key, items = ranked)
        }
        if (query.isBlank() || groups.size <= 1) return groups
        return groups.withIndex()
            .sortedWith(
                compareBy<IndexedValue<Group>> { g -> g.value.items.minOf { searchRelevanceTier(it, query) } }
                    .thenBy { it.index },
            )
            .map { it.value }
    }

    fun inferSourceId(seriesId: String): String = when {
        seriesId.startsWith("p.") -> "plugin:" + seriesId.removePrefix("p.").substringBefore(':')
        seriesId.startsWith("cms.") -> "cms:" + seriesId.removePrefix("cms.").substringBefore(':')
        seriesId.contains(":") -> seriesId.substringBefore(':')
        else -> ""
    }
}
