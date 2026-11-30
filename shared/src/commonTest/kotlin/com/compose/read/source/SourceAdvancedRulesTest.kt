package com.compose.read.source

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class SourceAdvancedRulesTest {
    @Test fun givenJavaCryptoFacade_whenEncryptAndDecode_thenWorksAcrossPlatforms() {
        val session = SourceRuleSession(LegadoBookSource("https://generic.test", "加密规则"), LegadoRuleEngine())
        try {
            val result = session.script("""
                var imports = new JavaImporter(Packages.java.lang, Packages.java.util, Packages.javax.crypto, Packages.javax.crypto.spec);
                with(imports) {
                    var key = SecretKeySpec('1234567890123456'.getBytes(), 'AES');
                    var iv = IvParameterSpec('abcdefghijklmnop'.getBytes());
                    var cipher = Cipher.getInstance('AES/CBC/PKCS5Padding');
                    cipher.init(1, key, iv);
                    var data = cipher.doFinal('章节正文'.getBytes());
                    cipher.init(2, key, iv);
                    String(cipher.doFinal(data));
                }
            """.trimIndent(), session.input("", "https://generic.test"))
            assertEquals("章节正文", result.sourceString())
        } finally { session.close() }
    }

    @Test fun givenJsonFiltersAndChineseChapterNumbers_whenParsing_thenSelectsAndMatches() {
        val engine = LegadoRuleEngine()
        assertEquals(listOf("甲", "乙"), engine.texts(engine.input("""{"books":[{"name":"甲","vip":false,"words":12},{"name":"乙","vip":false,"words":20},{"name":"丙","vip":true,"words":30}]}""", ""), "$.books[?(@.vip == false && @.words >= 12)].name"))
        assertEquals(1032L, chapterOrdinal("第一千零三十二章 风起"))
        assertEquals(12005L, chapterOrdinal("第 一万二千零五 回"))
    }

    @Test fun givenCookies_whenClientRestarts_thenRetainsScopeAndHonorsDeletion() = runTest {
        val state = MemorySourceStateStore()
        val first = SourceCookies("https://books.test") { state }
        first.add("https://books.test/a/b", listOf("session=abc; Path=/a; Secure; HttpOnly", "other=x; Path=/"))
        val second = SourceCookies("https://books.test") { state }
        assertEquals("abc", second.header("https://books.test/a/c", "session"))
        assertEquals("abc", second.header("books.test/a/c", "session"))
        assertEquals("x", second.header("books.test", "other"))
        assertEquals("", second.header("https://books.test/else", "session"))
        assertEquals("", second.header("https://sub.books.test/a/c", "session"))
        assertEquals("", second.header("http://books.test/a/c", "session"))
        assertEquals("", second.header("https://books.test/a/c", "session", includeHttpOnly = false))
        second.add("https://books.test/a/b", listOf("session=; Path=/a; Max-Age=0"))
        assertEquals("", second.header("https://books.test/a/c", "session"))
    }

    @Test fun givenMixedImport_whenPreviewing_thenKeepsUnknownFieldsAndLastDuplicate() {
        val preview = previewSourceImport("""[
            {"bookSourceUrl":"one","bookSourceName":"旧"},
            {"bookSourceUrl":"broken"},
            {"bookSourceUrl":"one","bookSourceName":"新","unknown":{"preserved":true}},
            {"bookSourceUrl":"two","bookSourceName":"已有"}
        ]""", mapOf("two" to """{"bookSourceUrl":"two","bookSourceName":"本地"}"""))
        assertEquals(2, preview.validCount)
        assertEquals(2, preview.invalidCount)
        assertEquals(1, preview.updateCount)
        val selected = preview.selectedJson(listOf(0, 1, 2, 3), false)
        assertEquals("新", BookSourceParser.parse(selected).single().bookSourceName)
        assertContains(selected, "preserved")
    }

    @Test fun givenChapterVariables_whenReadingLater_thenUsesEachChapterSnapshot() = runTest {
        val source = LegadoBookSource("https://generic.test", "变量",
            ruleToc = TocRule(chapterList = "$.chapters", chapterName = "name", chapterUrl = "id@put:{cid:id}<js>'data:;base64,' + java.base64Encode(result)</js>"),
            ruleContent = ContentRule(content = "@js:java.get('bid') + ':' + java.get('cid')"))
        val client = LegadoSourceClient(HttpClient(MockEngine { respond("""{"chapters":[{"id":"1","name":"一"},{"id":"2","name":"二"}]}""") }))
        val book = SourceBook(source.bookSourceUrl, "/book", "书", tocUrl = "/toc", variable = mapOf("bid" to "book7"))
        val chapters = client.chapters(source, book)
        assertEquals("book7:1", client.content(source, chapters[0].url, book = book, chapterVariables = chapters[0].variable))
        assertEquals("book7:2", client.content(source, chapters[1].url, book = book, chapterVariables = chapters[1].variable))
    }
    @Test fun givenWebViewOptions_whenLoading_thenRendersUsingTheSameSourceRules() = runTest {
        val client = LegadoSourceClient(HttpClient(MockEngine { error("Plain HTTP must not replace the requested web renderer") }))
        client.webRenderer = { request ->
            assertEquals("https://generic.test/search", request.url)
            assertEquals("document.body.innerHTML", request.script)
            assertEquals(120L, request.delayMillis)
            SourceWebResponse("<div class='book'><a href='/book/7'>动态小说</a></div>", request.url)
        }
        val source = LegadoBookSource("https://generic.test", "动态网页", searchUrl = """/search,{"webView":true,"webJs":"document.body.innerHTML","webViewDelayTime":120}""",
            ruleSearch = BookListRule(bookList = ".book", name = "a@text", bookUrl = "a@href"))
        assertEquals("动态小说", client.search(source, "小说").single().name)
    }

    @Test fun givenLoginScript_whenSubmitting_thenUsesStoredFormAndHeaders() = runTest {
        val source = LegadoBookSource("https://generic.test", "登录源",
            loginUi = """[{"name":"Token","type":"password"}]""",
            loginUrl = "function login(){source.putLoginHeader(JSON.stringify({'Authorization':source.getLoginInfoMap().get('Token')}));}",
            searchUrl = "/search", ruleSearch = BookListRule(bookList = "$.books", name = "name", bookUrl = "url"))
        val client = LegadoSourceClient(HttpClient(MockEngine { request ->
            assertEquals("test-token", request.headers["Authorization"])
            respond("""{"books":[{"name":"已登录","url":"/book"}]}""")
        }))
        assertEquals("Token", client.loginForm(source).fields.single().name)
        client.login(source, mapOf("Token" to "test-token"), "")
        assertEquals("已登录", client.search(source, "书").single().name)
    }

}
