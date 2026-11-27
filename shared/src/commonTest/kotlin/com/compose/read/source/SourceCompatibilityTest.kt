package com.compose.read.source

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class SourceCompatibilityTest {
    private fun evaluate(script: String): String {
        val session = SourceRuleSession(LegadoBookSource("https://generic.test", "通用桥接"), LegadoRuleEngine())
        return try { session.script(script, session.input("", "https://generic.test")).sourceString() }
        finally { session.close() }
    }

    @Test fun givenModernJavascript_whenEvaluating_thenSupportsSharedSourceSyntax() {
        assertEquals("7:9:12", evaluate("""
            const {number=7}={}; const data={value:9};
            [number, data?.value ?? 0, [1,2,3].map(x=>x*2).reduce((a,b)=>a+b)].join(':');
        """))
    }

    @Test fun givenLegacyCryptoHelpers_whenUsingLegadoArgumentOrder_thenMatchesKnownVectors() {
        assertEquals("f7bc83f430538424b13298e6aa6fb143ef4d59a14946175997479dbc2d1a3cd8", evaluate(
            "java.HMacHex('The quick brown fox jumps over the lazy dog','HmacSHA256','key')"))
        assertEquals("85e813540f0ab405", evaluate("""
            java.createSymmetricCrypto('DES/ECB/NoPadding', java.hexDecodeToByteArray('133457799bbcdff1'))
                .encryptHex(java.hexDecodeToByteArray('0123456789abcdef'));
        """))
        assertEquals("正文:章节", evaluate("""
            var aes=java.aesEncodeToBase64String('正文','1234567890123456','AES/CBC/PKCS5Padding','abcdefghijklmnop');
            var des=java.desEncodeToBase64String('章节','12345678','DES/CBC/PKCS5Padding','abcdefgh');
            java.aesBase64DecodeToString(aes,'1234567890123456','AES/CBC/PKCS5Padding','abcdefghijklmnop')+':' +
            java.desBase64DecodeToString(des,'12345678','DES/CBC/PKCS5Padding','abcdefgh');
        """))
    }

    @Test fun givenCharsetAndJavaCollections_whenBridged_thenRetainsValues() {
        assertEquals("章节:2:甲:乙", evaluate("""
            var bytes='章节'.getBytes('GBK');
            var text=new Packages.java.lang.String(bytes,'GBK');
            var list=new Packages.java.util.ArrayList();list.add('甲');list.add('乙');
            var map=new Packages.java.util.HashMap();map.put('name',list.get(1));
            [String(text),list.size(),list.get(0),map.get('name')].join(':');
        """))
        assertEquals("测试", evaluate("java.base64Decode('5rWL6K+V'.replace(/\\+/g,'-').replace(/\\//g,'_'))"))
    }

    @Test fun givenUtcOffset_whenFormatting_thenDoesNotDependOnDeviceTimezone() {
        assertEquals("1970/01/01 08:00:00.123", evaluate("java.timeFormatUTC(123,'yyyy/MM/dd HH:mm:ss.SSS',8)"))
    }

    @Test fun givenTraditionalChinese_whenConverting_thenLoadsSharedDictionary() {
        assertEquals("阅读小说:閱讀小說", evaluate("java.t2s('閱讀小說')+':'+java.s2t('阅读小说')"))
    }

    @Test fun givenMutableDom_whenUsingJsoupFacade_thenUsesCommonTree() {
        assertEquals("new:/book/2:正文:2", evaluate("""
            var doc=org.jsoup.Jsoup.parse('<main><a href="/book/1">旧名</a><b>移除</b></main>','https://generic.test');
            var link=doc.selectFirst('a');link.text('正文').attr('href','/book/2').addClass('new');
            doc.selectFirst('b').remove();doc.selectFirst('main').append('<i>新增</i>');
            [link.className(),link.attr('href'),link.textNodes().get(0).text(),link.parent().children().size()].join(':');
        """))
    }

    @Test fun givenBatchRequests_whenParsingResponses_thenExposesStatusHeadersAndFinalUrl() = runTest {
        val client = LegadoSourceClient(HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/one" -> respond("甲", headers = headersOf("X-Book", "book7"))
                "/two" -> respond("乙", HttpStatusCode.NotFound)
                else -> error("Unexpected URL ${request.url}")
            }
        }))
        val source = LegadoBookSource("https://generic.test", "批量", exploreUrl = """@js:
            var rows=java.ajaxAll(['/one','/two']);
            JSON.stringify([{title:rows.get(0).body()+rows.get(1).code()+rows.get(0).header('x-book'),
                url:rows.get(0).raw().request().url()}]);
        """.trimIndent())
        val category = client.loadExploreCategories(source).single()
        assertEquals("甲404book7", category.title)
        assertEquals("https://generic.test/one", category.url)
    }

    @Test fun givenGetWithoutRedirects_whenReadingResponse_thenPreservesLocationAndCookiePairs() = runTest {
        val client = LegadoSourceClient(HttpClient(MockEngine { request ->
            assertEquals("/redirect", request.url.encodedPath)
            assertEquals("first=1; second=2", request.headers["Cookie"])
            respond("", HttpStatusCode.Found, headersOf("Location", "/book/7"))
        }) { followRedirects = false })
        val source = LegadoBookSource("https://generic.test", "响应", exploreUrl = """@js:
            cookie.setCookie(baseUrl,'first=1; second=2');
            var response=java.get('/redirect',{});
            [{title:String(response.statusCode()),url:response.header('location')}];
        """.trimIndent())
        val category = client.loadExploreCategories(source).single()
        assertEquals("302", category.title)
        assertEquals("/book/7", category.url)
    }

    @Test fun givenContentWebJs_whenRendering_thenPreservesFinalUrlAndCookies() = runTest {
        var rendered = 0
        val client = LegadoSourceClient(HttpClient(MockEngine { error("Must render once without an extra HTTP fetch") }))
        client.webRenderer = { request ->
            rendered++
            assertEquals("document.body.innerHTML", request.script)
            SourceWebResponse("<p>本章正文</p>", "https://generic.test/final", listOf("https://generic.test" to "sid=7; Path=/"))
        }
        val source = LegadoBookSource("https://generic.test", "动态正文",
            ruleContent = ContentRule(content = "p@text", webJs = "document.body.innerHTML"))
        assertEquals("本章正文", client.content(source, """https://generic.test/chapter,{"webView":true}"""))
        assertEquals(1, rendered)
        val cookieSource = source.copy(exploreUrl = "@js:[{title:cookie.getKey(baseUrl,'sid'),url:'/book'}]")
        assertEquals("7", client.loadExploreCategories(cookieSource).single().title)
    }
}
