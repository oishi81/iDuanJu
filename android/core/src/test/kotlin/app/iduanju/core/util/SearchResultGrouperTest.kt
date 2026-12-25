package app.iduanju.core.util

import app.iduanju.core.hongguo.HGSeries
import org.junit.Assert.*
import org.junit.Test

class SearchResultGrouperTest {
    @Test
    fun normalizeStripsQualityNoiseAndPreservesSeason() {
        assertEquals(
            SearchResultGrouper.normalizeTitle("庆余年（HD国语）"),
            SearchResultGrouper.normalizeTitle("庆余年 4K"),
        )
        assertEquals(
            SearchResultGrouper.normalizeTitle("庆余年 第二季 [1080P]"),
            SearchResultGrouper.normalizeTitle("庆余年第2季"),
        )
        assertEquals(
            SearchResultGrouper.normalizeTitle("庆余年 S2"),
            SearchResultGrouper.normalizeTitle("庆余年第二季"),
        )
        assertNotEquals(
            SearchResultGrouper.normalizeTitle("庆余年第一季"),
            SearchResultGrouper.normalizeTitle("庆余年第二季"),
        )
    }

    @Test
    fun groupRanksPinnedAndCompletePrimaryAndPreservesOrder() {
        val a = HGSeries(seriesId = "p.srcA:1", title = "庆余年（HD）", cover = "", episodeCount = 30)
        val b = HGSeries(seriesId = "p.srcB:2", title = "庆余年 4K", cover = "https://img.example.com/1.jpg", episodeCount = 46)
        val c = HGSeries(seriesId = "p.srcC:3", title = "庆余年第二季", cover = "https://img.example.com/2.jpg", episodeCount = 36)

        val groups = SearchResultGrouper.group(
            items = listOf(a, b, c),
            sourceOf = { SearchResultGrouper.inferSourceId(it.seriesId) },
            pinnedSourceIds = setOf("plugin:srcB"),
        )
        assertEquals(2, groups.size)
        assertEquals(2, groups[0].sourceCount)
        assertEquals("p.srcB:2", groups[0].primary.seriesId)
        assertEquals(1, groups[1].sourceCount)
        assertEquals("p.srcC:3", groups[1].primary.seriesId)
    }

    @Test
    fun switchSourceMatchTierExcludesUnrelatedResults() {
        assertEquals(0, SearchResultGrouper.switchSourceMatchTier("闪婚总裁（HD）", "闪婚总裁"))
        assertEquals(1, SearchResultGrouper.switchSourceMatchTier("闪婚总裁第二季", "闪婚总裁"))
        assertEquals(2, SearchResultGrouper.switchSourceMatchTier("霸道总裁之爱上我", "霸道总裁爱上我"))
        assertEquals(3, SearchResultGrouper.switchSourceMatchTier("谁教你这么开机娘的", "闪婚总裁"))
        assertEquals(3, SearchResultGrouper.switchSourceMatchTier("龙的盛宴", "飞机奇缘"))
        assertEquals(3, SearchResultGrouper.switchSourceMatchTier("漂亮的恶意", "开机大吉"))
    }

    @Test
    fun partitionRelevantDropsUnrelatedSourceFiller() {
        val real = HGSeries(seriesId = "p.a:1", title = "低智商犯罪", episodeCount = 24)
        val prefix = HGSeries(seriesId = "p.b:2", title = "低智商犯罪 第二季", episodeCount = 12)
        val junk = HGSeries(seriesId = "p.c:3", title = "野佛", episodeCount = 40)
        val translated = HGSeries(seriesId = "p.d:4", title = "Distant Mediocre Bittern")

        val (kept, dropped) = SearchResultGrouper.partitionRelevant(
            listOf(real, junk, prefix, translated),
            "低智商犯罪",
        )
        assertEquals(listOf("p.a:1", "p.b:2"), kept.map { it.seriesId })
        assertEquals(2, dropped)
    }

    @Test
    fun partitionRelevantKeepsEverythingForLatinQueries() {
        val a = HGSeries(seriesId = "p.a:1", title = "低智商犯罪")
        val b = HGSeries(seriesId = "p.a:2", title = "野佛")
        val (kept, dropped) = SearchResultGrouper.partitionRelevant(listOf(a, b), "dizhishangfanzui")
        assertEquals(2, kept.size)
        assertEquals(0, dropped)
    }

    @Test
    fun rankByQueryAndGroupPromotesExactAndMatchingResultsOverFiller() {
        val filler1 = HGSeries(seriesId = "p.a:1", title = "龙的盛宴", episodeCount = 417)
        val filler2 = HGSeries(seriesId = "p.a:2", title = "漂亮的恶意", episodeCount = 72)
        val partial = HGSeries(seriesId = "p.b:3", title = "新版庆余年", episodeCount = 30)
        val prefix = HGSeries(seriesId = "p.b:4", title = "庆余年第二季", episodeCount = 36)
        val exact = HGSeries(seriesId = "p.c:5", title = "庆余年（4K）", episodeCount = 46)
        val actorHit = HGSeries(seriesId = "p.d:6", title = "无关剧名", author = "主演：庆余年", episodeCount = 10)

        val ranked = SearchResultGrouper.rankByQuery(
            listOf(filler1, partial, filler2, actorHit, prefix, exact),
            "庆余年",
        )
        assertEquals(listOf("p.c:5", "p.b:4", "p.b:3", "p.d:6", "p.a:1", "p.a:2"), ranked.map { it.seriesId })

        val groups = SearchResultGrouper.group(
            items = listOf(filler1, partial, prefix, exact),
            query = "庆余年",
        )
        assertEquals(listOf("p.c:5", "p.b:4", "p.b:3", "p.a:1"), groups.map { it.primary.seriesId })
    }
}
