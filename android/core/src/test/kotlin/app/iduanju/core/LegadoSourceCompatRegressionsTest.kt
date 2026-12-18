package app.iduanju.core

import app.iduanju.core.novel.NovelChapter
import app.iduanju.core.novel.NovelScript
import app.iduanju.core.novel.NovelSource
import app.iduanju.core.novel.NovelSources
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Regressions found while testing 书海阁 / 魔丸小说 / 菠萝猫 on Android. */
class LegadoSourceCompatRegressionsTest {
    @After fun cleanup() { NovelSources.fixture = null; NovelSources.fixturePage = null }

    @Test fun bareAttributeNameRulesReadAttributes() {
        val s = NovelSource(JSONObject().put("bookSourceUrl", "https://attr.test"))
        val html = """<div class="book-card" onclick="window.open('?action=go&t=abc&s=xyz')"><h3>标题</h3></div>"""
        val node = NovelSources.nodes(NovelSources.document(html), ".book-card", s, s.id).single()
        val onclick = NovelSources.ruleValue(node, "onclick\n@js:String(result)", s, s.id)
        assertEquals("window.open('?action=go&t=abc&s=xyz')", onclick)
        // A bare tag selector still selects elements (no matching attribute on the element).
        assertEquals("标题", NovelSources.ruleValue(node, "h3@text", s, s.id))
    }

    @Test fun javaAjaxReturnsErrorBodyInsteadOfThrowing() {
        val s = NovelSource(JSONObject().put("bookSourceUrl", "https://ajax.test"))
        NovelSources.fixturePage = { u -> NovelSources.PageResponse("""{"code":403,"msg":"capped"}""", u, emptyMap(), 403) }
        val out = NovelSources.ruleValue("", """@js:var r=java.ajax('https://ajax.test/api/chapter');JSON.parse(r).code""", s, s.id)
        assertEquals("403", out)
    }

    @Test fun explicitCookieHeaderIsMergedWithCookieJar() {
        assertEquals(
            "novel_browser_device=dev; novel_front_proof=pf; novel_browser_token=tok",
            NovelSources.mergeCookieHeaders("novel_browser_device=dev; novel_front_proof=pf", "novel_browser_token=tok")
        )
        assertEquals("a=override; b=2", NovelSources.mergeCookieHeaders("a=1; b=2", "a=override"))
        assertEquals("x=1", NovelSources.mergeCookieHeaders("x=1", null))
    }

    @Test fun jsOnlyContentRuleDoesNotPrefetchChapterUrl() {
        val s = NovelSources.import("""{
            "bookSourceUrl":"https://jsonly.test","bookSourceName":"JS正文",
            "ruleContent":{"content":"@js:'body:'+String(baseUrl).split('/').pop()"}
        }""").single()
        var fetched = false
        NovelSources.fixturePage = { u -> fetched = true; NovelSources.PageResponse("", u) }
        val body = NovelSources.content(s, NovelChapter("第一章", "https://jsonly.test/chapter/9"))
        assertEquals("body:9", body)
        assertTrue("chapter.url must not be fetched for a JS-only content rule", !fetched)
        NovelScript.storage.clear()
    }
}
