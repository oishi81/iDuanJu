package app.iduanju.core.tvbox

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TVBoxMultiLiveTest {
    @Test
    fun parsesXiuguoPingtaiMultiLiveWithRelativeAddresses() {
        val raw = """
            {
              "pingtai": [
                {"address": "jsonkawayi.txt", "xinimg": "http://cdn.example/kawayi.jpg", "Number": "89", "title": "卡哇伊"},
                {"address": "jsonkawayi.txt", "xinimg": "http://cdn.example/dup.jpg", "Number": "12", "title": "重复项"},
                {"address": "https://other.example/sub/list.txt", "xinimg": "img/logo.png", "Number": 0, "title": "外部源"},
                {"address": "", "title": "空地址"}
              ]
            }
        """.trimIndent()
        assertFalse(LiveParser.looksLikeList(raw))
        val parsed = TVBoxConfig.parse(raw, "http://api.hclyz.com:81/mf/json.txt")
        assertTrue(parsed is ParsedConfig.Config)
        val cfg = (parsed as ParsedConfig.Config).config
        assertTrue(cfg.sites.isEmpty())
        assertEquals(2, cfg.lives.size)
        assertEquals("卡哇伊 (89)", cfg.lives[0].name)
        assertEquals("http://api.hclyz.com:81/mf/jsonkawayi.txt", cfg.lives[0].url)
        assertEquals("http://cdn.example/kawayi.jpg", cfg.lives[0].logo)
        assertEquals("外部源", cfg.lives[1].name)
        assertEquals("https://other.example/sub/list.txt", cfg.lives[1].url)
        assertEquals("http://api.hclyz.com:81/mf/img/logo.png", cfg.lives[1].logo)
    }

    @Test
    fun emptyPingtaiThrowsReadableError() {
        assertThrows(LenientJson.Malformed::class.java) {
            TVBoxConfig.parse("""{"pingtai": []}""", "http://api.hclyz.com:81/mf/json.txt")
        }
    }

    @Test
    fun parsesXiuguoZhuboAsLiveChannels() {
        val raw = """
            {
              "zhubo": [
                {"address": "http://live.example/cx_1.flv?k=1", "img": "https://img.example/1.jpg", "title": "熙熙儿"},
                {"address": "http://live.example/a.flv#http://live.example/b.flv", "img": "https://img.example/2.jpg", "title": "双线主播", "group": "热门", "ua": "CustomUA"},
                {"address": "not-a-url", "title": "无效"}
              ]
            }
        """.trimIndent()
        assertFalse(LiveParser.looksLikeList(raw))
        val parsed = TVBoxConfig.parse(raw, "http://api.hclyz.com:81/mf/jsonkawayi.txt")
        assertTrue(parsed is ParsedConfig.Live)
        val list = LiveParser.parse(raw)
        assertEquals(2, list.groups.size)
        assertEquals("默认分组", list.groups[0].name)
        val ch1 = list.groups[0].channels.single()
        assertEquals("熙熙儿", ch1.name)
        assertEquals(listOf("http://live.example/cx_1.flv?k=1"), ch1.urls)
        assertEquals("https://img.example/1.jpg", ch1.logo)

        assertEquals("热门", list.groups[1].name)
        val ch2 = list.groups[1].channels.single()
        assertEquals("双线主播", ch2.name)
        assertEquals(listOf("http://live.example/a.flv", "http://live.example/b.flv"), ch2.urls)
        assertEquals("CustomUA", ch2.headers["User-Agent"])
    }

    @Test
    fun resolvesBareRelativeUrlsInLivesAndDepots() {
        val cfg = (TVBoxConfig.parse(
            """{"lives":[{"name":"相对","url":"live/cctv.txt"},{"name":"根路径","url":"/root.m3u"}]}""",
            "https://tv.example/dir/cfg.json",
        ) as ParsedConfig.Config).config
        assertEquals("https://tv.example/dir/live/cctv.txt", cfg.lives[0].url)
        assertEquals("https://tv.example/root.m3u", cfg.lives[1].url)

        val depot = TVBoxConfig.parse(
            """{"urls":[{"name":"子仓","url":"sub/a.json"}]}""",
            "https://tv.example/dir/depot.json",
        ) as ParsedConfig.Depot
        assertEquals("https://tv.example/dir/sub/a.json", depot.entries.single().url)
    }
}
