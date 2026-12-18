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

    @Test fun getLoginHeaderMapIsNullWhenUnsetAndObjectWhenSet() {
        // 书旗 GetUrl 用 `source.getLoginHeaderMap() == null` 判断是否需要 Token()；
        // 未登录时必须返回 null，否则 Token() 永不执行 → 后续接口 401。
        val s = NovelSource(JSONObject().put("bookSourceUrl", "https://hl.test"))
        NovelSources.fixturePage = { u -> NovelSources.PageResponse("", u) }
        assertEquals("true", NovelSources.ruleValue("", "@js:String(source.getLoginHeaderMap()===null)", s, s.id))
        NovelSources.ruleValue("", "@js:source.putLoginHeader(JSON.stringify({authorization:'Bearer t'}));1", s, s.id)
        assertEquals("Bearer t", NovelSources.ruleValue("", "@js:String(source.getLoginHeaderMap().get('authorization'))", s, s.id))
        NovelScript.storage.clear()
    }

    @Test fun cookiesToStringJoinsPairsSoShuqiTokenRegexMatches() {
        // 变种 App 的 cookies() 是 Java Map（toString 形如 k=v,k2=v2），书旗 Token() 依赖它解析 shuqi_token。
        val s = NovelSource(JSONObject().put("bookSourceUrl", "https://ck.test"))
        NovelSources.fixturePage = { u ->
            NovelSources.PageResponse("", u, mapOf("set-cookie" to "csrfToken=c1\nshuqi_token=tok123\nshuqi_user_id=8000000"), 200)
        }
        val tok = NovelSources.ruleValue(
            "",
            "@js:String(java.get('https://t.shuqi.com',{}).cookies().toString().match(/shuqi_token=([^,]*)/)[1])",
            s, s.id
        )
        assertEquals("tok123", tok)
        NovelScript.storage.clear()
    }

    @Test fun shuqiTokenFlowSetsBearerLoginHeader() {
        // 书旗 GetUrl → Token() → java.get(t.shuqi.com).cookies() 取 shuqi_token → putLoginHeader("Bearer ...")
        val jsLib = """
        function Token() {
          var token = java.get('https://t.shuqi.com',{}).cookies().toString().match(/shuqi_token=([^,]*)/)[1];
          source.putLoginHeader(JSON.stringify({authorization:'Bearer '+token}));
          return token;
        }
        function sortedStr(str) {
          var obj = {}; String(str).split('&').forEach(function(it){ var a = it.split('='); obj[a[0]] = a[1]; });
          var ks = Object.keys(obj).sort();
          if (/platform=0/.test(str)) return ks.map(function(k){ return k + '=' + obj[k]; }).join('&');
          return ks.map(function(k){ return obj[k]; }).join('');
        }
        function GetUrl(path, params) {
          var t = ~~(Date.now()/1e3);
          var p = 'sqSv=1.0&user_id=8000000&timestamp=' + t + '&platform=0&' + params;
          var sign = java.md5Encode(sortedStr(p) + '&skey=eefc4798f28ea41622487ad80ef7e81c');
          var body = p + '&key=sq_h5_gateway&sign=' + sign;
          if (source.getLoginHeaderMap() == null) { this.Token(); }
          return 'https://ocean.shuqireader.com' + path + ',' + JSON.stringify({body: body, method: 'POST'});
        }
        """.trimIndent()
        val s = NovelSources.import(JSONObject().put("bookSourceUrl", "https://ocean.shuqireader.com#1")
            .put("bookSourceName", "书旗测试").put("jsLib", jsLib).toString()).single()
        NovelSources.fixturePage = { u ->
            if (u.startsWith("https://t.shuqi.com"))
                NovelSources.PageResponse("<html></html>", u, mapOf("set-cookie" to "csrfToken=c1\nshuqi_token=eyJfake.token.sig\nshuqi_user_id=8000000"), 200)
            else NovelSources.PageResponse("{}", u)
        }
        val out = NovelSources.ruleValue("", "@js:GetUrl('/webapi/bcspub/openapi/book/info','bookId=7106468')", s, s.id)
        assertTrue(out.startsWith("https://ocean.shuqireader.com/webapi/bcspub/openapi/book/info,{"))
        assertTrue(out.contains("bookId=7106468"))
        assertEquals("""{"authorization":"Bearer eyJfake.token.sig"}""", NovelScript.getSourceKey(s.id, "loginHeader"))
        NovelScript.storage.clear()
    }

    @Test fun loginCheckJsRefreshRetriesOnceWithNewHeader() {
        val s = NovelSources.import("""{
            "bookSourceUrl":"https://sq.test","bookSourceName":"书旗模拟",
            "loginCheckJs":"if (JSON.parse(result.body()).message == 'Api Gateway Auth ERROR') { source.putLoginHeader(JSON.stringify({authorization:'Bearer newtok'})); } else { result; }"
        }""").single()
        var calls = 0
        NovelSources.fixturePage = { u ->
            calls++
            if (calls == 1) NovelSources.PageResponse("""{"message":"Api Gateway Auth ERROR","status":"10003"}""", u, emptyMap(), 401)
            else NovelSources.PageResponse("""{"message":"success","data":{"ok":1}}""", u, emptyMap(), 200)
        }
        val r = NovelSources.page("https://sq.test/api/book/info", s)
        assertEquals(2, calls)
        assertEquals(200, r.status)
        assertTrue(r.text.contains("success"))
        NovelScript.storage.clear()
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
