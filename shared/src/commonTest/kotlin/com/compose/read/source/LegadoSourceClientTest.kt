package com.compose.read.source

import com.compose.read.network.sourceWireUrl
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LegadoSourceClientTest {
    private val source = LegadoBookSource(
        bookSourceUrl = "https://books.test/",
        bookSourceName = "测试书源",
        header = """{"Referer":"https://books.test/","X-Source":"test"}""",
        searchUrl = "/search?q={{key}}&page={{page}}",
        exploreUrl = "玄幻::/category/fantasy?page={{page}}&&历史::/category/history",
        ruleSearch = BookListRule(
            bookList = ".book", name = "a@text", bookUrl = "a@href",
            author = ".author@text", coverUrl = "img@src",
        ),
        ruleExplore = BookListRule(bookList = ".book", name = "a@text", bookUrl = "a@href"),
        ruleBookInfo = BookInfoRule(name = "h1@text", tocUrl = "#toc@href"),
        ruleToc = TocRule(chapterList = ".chapters a", chapterName = "text", chapterUrl = "href", nextTocUrl = ".next@href"),
        ruleContent = ContentRule(content = "#content@html", nextContentUrl = ".next@href", replaceRegex = "##广告##"),
    )

    @Test
    fun givenCookieRule_whenExplore_thenUsesOnlyMatchingSiteCookie() = runTest {
        val http = HttpClient(MockEngine { request ->
            if (request.url.encodedPath == "/seed") {
                respond("seed", headers = headersOf("Set-Cookie", "_csrfToken=a&b; Path=/; Secure"))
            } else {
                assertEquals("a&b", request.url.parameters["token"])
                respond("""<div class="book"><a href="/book">测试小说</a></div>""")
            }
        }) { install(io.ktor.client.plugins.cookies.HttpCookies) }
        val client = LegadoSourceClient(http)
        client.downloadSources("https://books.test/seed")
        val books = client.explore(source, "/category?token={{cookie.getKey('https://books.test','_csrfToken')}}")
        assertEquals("测试小说", books.single().name)
        assertFailsWith<IllegalArgumentException> {
            client.explore(source, "/category?token={{cookie.getKey('https://other.test','_csrfToken')}}")
        }
    }

    @Test
    fun givenImportedQidianRules_whenExploreAndRead_thenUsesPublicPages() = runTest {
        val qidian = source.copy(
            bookSourceUrl = "https://7xdian.com", bookSourceName = "七点小说",
            ruleExplore = BookListRule("$.data.records||$.data.list", "$.bName", "$.bAuth", "https://m.qidian.com/book/{{$.bid}}/"),
            ruleBookInfo = BookInfoRule(coverUrl = "{{baseUrl.match(/book/)}}"),
            ruleToc = TocRule(chapterList = "<js>wxapp.qidian.com/api/book/categoryV2</js>"),
            ruleContent = ContentRule(content = "<js>main#c-</js>"),
        )
        val category = "https://m.qidian.com/majax/rank/yuepiaolist?gender=male&pageNum={{page}}&_csrfToken={{cookie.getKey('https://qidian.com','_csrfToken')}}"
        val http = HttpClient(MockEngine { request ->
            assertEquals("m.qidian.com", request.url.host)
            respond(when (request.url.encodedPath) {
                "/rank/yuepiao/" -> """<script id="vite-plugin-ssr_pageContext" type="application/json">{"pageContext":{"pageProps":{"pageData":{"records":[{"bid":123,"bName":"样书","bAuth":"作者"}]}}}}</script>"""
                "/book/123/" -> """<head><meta property="og:novel:book_name" content="样书"><meta property="og:description" content="官方简介 &amp; 补充"><meta property="og:novel:category" content="科幻"><meta property="og:novel:latest_chapter_name" content="新一章"></head><body><meta property="og:novel:book_name" content="错误书名">"""
                "/book/123/catalog/" -> """<script id="vite-plugin-ssr_pageContext" type="application/json">{"pageContext":{"pageProps":{"pageData":{"bookId":123,"vs":[{"cs":[{"id":456,"cN":"第一章","sS":1}]}]}}}}</script>"""
                "/chapter/123/456/" -> """<main id="c-455"><p>前一章</p></main><main class='reader' id='c-456'><p>公开试读正文</p></main><aside>不属于正文</aside>"""
                else -> error("Unexpected request ${request.url}")
            })
        })
        val client = LegadoSourceClient(http)
        val summary = client.explore(qidian, category).single()
        val details = client.bookInfo(qidian, summary)
        assertEquals("样书", details.name)
        assertEquals("官方简介 & 补充", details.intro)
        assertEquals("新一章", details.latestChapter)
        assertEquals(listOf("科幻"), details.tags)
        val chapter = client.loadBookWithChapters(qidian, summary).second.single()
        assertEquals("第一章", chapter.title)
        assertEquals("公开试读正文", client.content(qidian, chapter.url))
    }

    @Test
    fun givenWebsite_whenSearchAndRead_thenParsesListTocAndPaginatedContent() = runTest {
        val requested = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            requested.add(request.url.toString())
            assertEquals("test", request.headers["X-Source"])
            val html = when (request.url.encodedPath) {
                "/search" -> {
                    assertEquals("星空 & 远方", request.url.parameters["q"])
                    assertEquals("2", request.url.parameters["page"])
                    """<div class="book"><a href="/book/1">星空</a><b class="author">作者</b><img src="//images.test/cover.jpg"></div>"""
                }
                "/book/1" -> """<h1>星空完整版</h1><a id="toc" href="./1/toc">目录</a>"""
                "/book/1/toc" -> """<div class="chapters"><a href="../chapter/1">第一章</a></div><a class="next" href="?page=2">下一页</a>"""
                    .let { if (request.url.parameters["page"] == "2") """<div class="chapters"><a href="../chapter/1">第一章</a><a href="../chapter/2">第二章</a></div><a class="next" href="toc">第一页</a>""" else it }
                "/book/chapter/1" -> if (request.url.parameters["page"] == "2")
                    """<div id="content">续文</div><a class="next" href="1">上一页</a>"""
                else """<div id="content"><p>第一段&nbsp;文字</p><p>第二段<br>广告第三行</p><script>bad()</script></div><a class="next" href="?page=2">下一页</a>"""
                else -> error("Unexpected URL ${request.url}")
            }
            respond(html, headers = headersOf("Content-Type", "text/html; charset=UTF-8"))
        })
        try {
            val client = LegadoSourceClient(http)
            assertEquals(listOf("玄幻", "历史"), client.exploreCategories(source).map { it.title })
            val book = client.search(source, "星空 & 远方", 2).single()
            assertEquals("https://books.test/book/1", book.bookUrl)
            assertEquals("https://images.test/cover.jpg", book.coverUrl)
            val detail = client.bookInfo(source, book)
            assertEquals("星空完整版", detail.name)
            assertEquals("https://books.test/book/1/toc", detail.tocUrl)
            val chapters = client.chapters(source, detail)
            assertEquals(listOf("第一章", "第二章"), chapters.map { it.title })
            val content = client.content(source, chapters.first().url)
            assertTrue(content.contains("第一段"))
            assertTrue(content.contains("第二段\n第三行"))
            assertTrue(content.endsWith("续文"))
            assertTrue(!content.contains("广告") && !content.contains("bad()"))
            assertEquals(6, requested.size)
        } finally {
            http.close()
        }
    }

    @Test
    fun givenPostSource_whenSearch_thenEncodesFormAndUsesRequestHeaders() = runTest {
        val http = HttpClient(MockEngine { request ->
            assertEquals("POST", request.method.value)
            assertEquals("override", request.headers["X-Source"])
            val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            assertEquals("q=%E4%B8%AD%E6%96%87%20%26&page=3", body)
            respond("<div class='book'><a href='/b'>结果</a></div>", headers = headersOf("Content-Type", "text/html"))
        })
        try {
            val post = source.copy(searchUrl = """/search,{"method":"POST","headers":{"X-Source":"override"},"body":"q={{key}}&page={{page}}"}""")
            assertEquals("结果", LegadoSourceClient(http).search(post, "中文 &", 3).single().name)
        } finally {
            http.close()
        }
    }

    @Test
    fun givenPostDetailWithToc_whenRedirected_thenRetainsPostOptionsForTocRequest() = runTest {
        val paths = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            paths.add(request.url.encodedPath)
            assertEquals("POST", request.method.value)
            assertEquals("book=42", (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString())
            assertEquals("catalog", request.headers["X-Mode"])
            when (request.url.encodedPath) {
                "/start" -> respond("", HttpStatusCode.TemporaryRedirect, headersOf("Location", "/catalog/book"))
                "/catalog/book" -> respond(
                    """<h1>正文书名</h1><div class="chapters"><a href="chapter/1">第一章</a></div>""",
                    headers = headersOf("Content-Type", "text/html; charset=UTF-8"),
                )
                else -> error("Unexpected URL ${request.url}")
            }
        })
        try {
            val postSource = source.copy(ruleBookInfo = BookInfoRule(name = "h1@text"))
            val client = LegadoSourceClient(http)
            val book = SourceBook(
                source.bookSourceUrl,
                """https://books.test/start,{"method":"POST","body":"book=42","headers":{"X-Mode":"catalog"}}""",
                "书名",
            )
            val detail = client.bookInfo(postSource, book)
            assertTrue(detail.tocUrl.orEmpty().startsWith("https://books.test/catalog/book,"))
            assertEquals("https://books.test/catalog/chapter/1", client.chapters(postSource, detail).single().url)
            assertEquals(listOf("/start", "/catalog/book", "/catalog/book"), paths)
        } finally {
            http.close()
        }
    }

    @Test
    fun givenDetailAndDirectoryOnSamePage_whenOpening_thenFetchesFirstPageOnceAndFollowsPagination() = runTest {
        val requests = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            requests.add(request.url.encodedPathAndQuery)
            respond(when (requests.last()) {
                "/book" -> """<h1>长篇</h1><div class="chapters"><a href="/chapter/1">第一章</a></div><a class="next" href="?page=2">继续</a>"""
                "/book?page=2" -> """<div class="chapters"><a href="/chapter/2">第二章</a></div><a class="next" href="/book#catalog">回到目录</a>"""
                else -> error("Unexpected URL ${request.url}")
            })
        })
        try {
            val client = LegadoSourceClient(http)
            val book = SourceBook(source.bookSourceUrl, "https://books.test/book", "旧书名")
            val (detail, chapters) = client.loadBookWithChapters(source, book)
            assertEquals("长篇", detail.name)
            assertEquals(listOf("第一章", "第二章"), chapters.map { it.title })
            assertEquals(listOf("/book", "/book?page=2"), requests)
        } finally {
            http.close()
        }
    }

    @Test
    fun givenRecentDetail_whenOpeningReadingOrRefreshing_thenOnlyOpeningReusesIt() = runTest {
        var requests = 0
        val http = HttpClient(MockEngine {
            requests++
            respond("<h1>长篇</h1><div class='chapters'><a href='/chapter/$requests'>第${requests}章</a></div>")
        })
        try {
            val client = LegadoSourceClient(http)
            val book = SourceBook(source.bookSourceUrl, "https://books.test/book", "旧书名")
            val detail = client.bookInfo(source, book)
            assertEquals("第1章", client.loadBookWithChapters(source, detail).second.single().title)
            assertEquals(1, requests)
            client.bookInfo(source, book)
            assertEquals("第3章", client.loadBookWithChapters(source, detail, reuseRecentDetail = false).second.single().title)
            assertEquals(3, requests)
        } finally {
            http.close()
        }
    }

    @Test
    fun givenPrivateResponse_whenOpeningReading_thenRequestsFreshDirectory() = runTest {
        var requests = 0
        val http = HttpClient(MockEngine {
            requests++
            respond(
                "<h1>长篇</h1><div class='chapters'><a href='/chapter/1'>第一章</a></div>",
                headers = headersOf("Cache-Control", "public, no-store"),
            )
        })
        try {
            val client = LegadoSourceClient(http)
            val book = SourceBook(source.bookSourceUrl, "https://books.test/book", "旧书名")
            val detail = client.bookInfo(source, book)
            assertEquals("第一章", client.loadBookWithChapters(source, detail).second.single().title)
            assertEquals(2, requests)
        } finally {
            http.close()
        }
    }

    @Test
    fun givenDetailAndDirectoryShareUrlButNotMethod_whenOpening_thenMakesSeparateTocRequest() = runTest {
        val requests = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            requests.add(request.method.value)
            respond(if (request.method.value == "GET") {
                """<h1>新书</h1><a id='toc' href='/book,{"method":"POST","body":"section=toc"}'>目录</a>"""
            } else {
                assertEquals("section=toc", (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString())
                """<div class="chapters"><a href="/chapter/1">第一章</a></div>"""
            })
        })
        try {
            val (book, chapters) = LegadoSourceClient(http).loadBookWithChapters(
                source, SourceBook(source.bookSourceUrl, "https://books.test/book", "旧书名"),
            )
            assertEquals("新书", book.name)
            assertEquals("第一章", chapters.single().title)
            assertEquals(listOf("GET", "POST"), requests)
        } finally {
            http.close()
        }
    }

    @Test
    fun givenRuleLikeKeyword_whenJsonPostSearch_thenPreservesKeywordAndEscapesJson() = runTest {
        val key = "<小说>/{{word}} \"quoted\" \\path @js: <js>"
        val http = HttpClient(MockEngine { request ->
            val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val json = BookSourceParser.json.parseToJsonElement(body) as kotlinx.serialization.json.JsonObject
            assertEquals(key, json["q"].sourceString())
            assertEquals("2", json["page"].sourceString())
            respond("<div class='book'><a href='/b'>结果</a></div>", headers = headersOf("Content-Type", "text/html"))
        })
        try {
            val post = source.copy(searchUrl = """/search,{"method":"POST","body":{"q":"{{key}}","page":"{{page}}"}}""")
            assertEquals("结果", LegadoSourceClient(http).search(post, key, 2).single().name)
        } finally {
            http.close()
        }
    }

    @Test
    fun givenLegacyWebsite_whenSearchDiscoverAndRead_thenUsesWireEncodingAndReadsEveryPage() = runTest {
        val requested = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            val path = request.url.encodedPath
            requested.add(path)
            when (path) {
                "/search" -> {
                    assertEquals("https://books.test/search?q=%D6%D0%CE%C4%20%26&page=2", sourceWireUrl(request.url.toString()))
                    respond(
                        page(body = "<div class='book'><a href='/book'>!bec9cae9!</a><b>!c6e6bbc3!</b></div>"),
                        headers = headersOf("Content-Type", "text/html; Charset=\"GBK\""),
                    )
                }
                "/category/fantasy" -> respond(
                    page("<meta http-equiv='Content-Type' content='text/html; charset=gb2312'>",
                        "<div class='book'><a href='/book'>!bec9cae9!</a><b>!c6e6bbc3!</b></div>"),
                    headers = headersOf("Content-Type", "text/html"),
                )
                "/book" -> respond(
                    page("<meta charset='x-gbk'>", "<h1>!bec9cae9!</h1><a id='toc' href='/toc'>toc</a>"),
                )
                "/toc" -> respond(page(body = "<div class='chapters'><a href='/chapter'>!b5dad2bbd5c2!</a></div>"))
                "/chapter" -> respond(
                    page("<meta charset='gb18030'>", "<div id='content'>!d5fdcec495328236!</div><a class='next' href='/continued'>next</a>"),
                )
                "/continued" -> respond(page(body = "<div id='content'>!c4a9d2b3!</div>"))
                else -> error("Unexpected path ${request.url}")
            }
        })
        try {
            val legacy = source.copy(
                searchUrl = """/search?q={{key}}&page={{page}},{"charset":"GBK"}""",
                ruleSearch = source.ruleSearch.copy(kind = "b@text"),
                ruleExplore = BookListRule(),
            )
            val client = LegadoSourceClient(http)
            val book = client.search(legacy, "中文 &", 2).single()
            val category = client.exploreCategories(legacy).first()
            assertEquals("旧书", book.name)
            assertEquals(book, client.explore(legacy, category.url).single())
            assertEquals(listOf("奇幻"), book.tags)
            val detail = client.bookInfo(legacy, book)
            val chapter = client.chapters(legacy, detail).single()
            assertEquals("第一章", chapter.title)
            assertEquals("正文𠀀\n\n末页", client.content(legacy, chapter.url))
            assertEquals(listOf("/search", "/category/fantasy", "/book", "/toc", "/chapter", "/continued"), requested)
        } finally {
            http.close()
        }
    }

    @Test
    fun givenLegacyRequestAndUtf8Response_whenPosting_thenDoesNotApplyRequestEncodingToResponse() = runTest {
        val http = HttpClient(MockEngine { request ->
            assertEquals("POST", request.method.value)
            val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            assertEquals("q=%B7%E7%D1%A9&cat=%C6%E6%BB%C3", body)
            assertEquals("application/x-www-form-urlencoded; charset=GB2312", request.body.contentType.toString())
            respond("<div class='book'><a href='/b'>风雪🏔</a></div>", headers = headersOf("Content-Type", "text/html"))
        })
        try {
            val post = source.copy(
                searchUrl = """/search,{"method":"POST","charset":"gb2312","body":"q={{key}}&cat=奇幻"}""",
            )
            val client = LegadoSourceClient(http)
            assertEquals("风雪🏔", client.search(post, "风雪").single().name)
            val error = assertFailsWith<IllegalArgumentException> { client.search(post, "🏔") }
            assertTrue(error.message.orEmpty().contains("GB2312"))
        } finally {
            http.close()
        }
    }

    @Test
    fun givenConflictingDeclarations_whenDecoding_thenPrioritizesBomAndHttpAndRejectsInvalidDeclaredBytes() {
        assertEquals("正文", decodeSourcePage(page(body = "!d5fdcec4!"), "text/html; charset=GB2312", null).text
            .substringAfter("<body>").substringBefore("</body>"))
        val gbkBeyondGb2312 = page(body = "!e590!")
        assertTrue(decodeSourcePage(gbkBeyondGb2312, "text/html; charset=GB2312", null).text.contains("鍚"))
        val utf = "<html><head><meta charset='GBK'></head><body>风雪🏔</body></html>"
        assertEquals(utf, decodeSourcePage(utf.encodeToByteArray(), "text/html; charset=UTF-8", null, SourceEncoding.GBK).text)
        assertEquals(utf, decodeSourcePage(("\uFEFF" + utf).encodeToByteArray(), "text/html; charset=GBK", null).text)
        assertFailsWith<IllegalArgumentException> { decodeSourcePage(byteArrayOf(0xD6.toByte()), "text/html; charset=GBK", null) }
        assertFailsWith<IllegalArgumentException> { decodeSourcePage(gbkBeyondGb2312, "text/html; charset=UTF-8", null) }
        assertFailsWith<IllegalArgumentException> { decodeSourcePage(gbkBeyondGb2312, "text/html; charset=unknown", null) }
    }

    // Fixture bytes are independent of platform encoders under test.
    private fun page(head: String = "", body: String): ByteArray =
        "<html><head>$head</head><body>$body</body></html>".split('!').flatMapIndexed { index, part ->
            if (index % 2 == 0) part.encodeToByteArray().toList()
            else part.chunked(2).map { it.toInt(16).toByte() }
        }.toByteArray()

    @Test
    fun givenServerFailureOrCancellation_whenFetch_thenDoesNotReturnEmptySuccess() = runTest {
        val failed = HttpClient(MockEngine { respond("failed", HttpStatusCode.ServiceUnavailable) })
        val cancelled = HttpClient(MockEngine { throw CancellationException("cancelled") })
        try {
            assertFailsWith<IllegalStateException> { LegadoSourceClient(failed).search(source, "book") }
            assertFailsWith<CancellationException> { LegadoSourceClient(cancelled).search(source, "book") }
        } finally {
            failed.close()
            cancelled.close()
        }
    }

    @Test
    fun givenUnsupportedWebView_whenSearch_thenReportsItBeforeNetwork() = runTest {
        val http = HttpClient(MockEngine { error("must not request") })
        try {
            val error = assertFailsWith<IllegalArgumentException> {
                LegadoSourceClient(http).search(source.copy(searchUrl = """/search,{"webView":true}"""), "书")
            }
            assertTrue(error.message.orEmpty().contains("WebView"))
        } finally {
            http.close()
        }
    }

    @Test
    fun givenJsonExploreCategories_whenRead_thenKeepsTitlesAndTemplates() {
        val http = HttpClient(MockEngine { error("not needed") })
        try {
            val client = LegadoSourceClient(http)
            assertEquals(
                listOf(ExploreCategory("热门", "/top?page={{page}}")),
                client.exploreCategories(source.copy(exploreUrl = """[{"title":"热门","url":"/top?page={{page}}","style":{"x":1}}]""")),
            )
        } finally {
            http.close()
        }
    }

    @Test
    fun givenCategoryGroupsAndSharedUrls_whenRead_thenKeepsBothLabelsAndSectionHeadings() {
        val http = HttpClient(MockEngine { error("opening the category list should not make a request") })
        try {
            val client = LegadoSourceClient(http)
            val categories = client.exploreCategories(source.copy(exploreUrl = """
                [{"title":"榜单","url":""},{"title":"热门","url":"/top?pg={{page}}"},
                 {"title":"分类"},{"title":"推荐","url":"/top?pg={{page}}"},
                 {"title":"脚本榜","url":"@js: buildUrl()"}]
            """.trimIndent()))
            assertEquals(listOf("榜单", "热门", "分类", "推荐", "脚本榜"), categories.map { it.title })
            assertEquals(categories[1].url, categories[3].url)
            assertTrue(categories[0].url.isEmpty())
            assertTrue(categories[2].url.isEmpty())
        } finally {
            http.close()
        }
    }

    @Test
    fun givenExploreWithoutList_whenBrowsing_thenUsesAllSearchFieldRules() = runTest {
        val http = HttpClient(MockEngine {
            respond("""<div class="book"><a href="/story">风雪</a><b class="author">甲</b><i>山水</i><i>人文</i></div>""")
        })
        try {
            val client = LegadoSourceClient(http)
            val fallback = source.copy(
                ruleSearch = source.ruleSearch.copy(kind = "i@text"),
                ruleExplore = BookListRule(name = "h6@text", author = "h6@text"),
            )
            val book = client.explore(fallback, "/all").single()
            assertEquals("风雪", book.name)
            assertEquals("甲", book.author)
            assertEquals(listOf("山水", "人文"), book.tags)
        } finally { http.close() }
    }

    @Test
    fun givenSearchRedirectMatchingPattern_whenParsing_thenUsesDetailsFromSamePostResponse() = runTest {
        val paths = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            paths.add(request.url.encodedPath)
            assertEquals("POST", request.method.value)
            assertEquals("id=43", (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString())
            if (request.url.encodedPath == "/search") {
                respond("", HttpStatusCode.TemporaryRedirect, headersOf("Location", "/book/43"))
            } else {
                respond("""<h1>唯一命中的书</h1><ul class="chapters"><li><a href="/c/1">第一章</a></li></ul>""")
            }
        })
        try {
            val direct = source.copy(
                searchUrl = """/search,{"method":"POST","body":"id={{key}}"}""",
                bookUrlPattern = """https://books\.test/book/\d+""",
                ruleSearch = BookListRule(),
            )
            val client = LegadoSourceClient(http)
            val book = client.search(direct, "43").single()
            assertEquals("唯一命中的书", book.name)
            assertTrue(book.bookUrl.startsWith("https://books.test/book/43,"))
            assertEquals(book.bookUrl, book.tocUrl)
            assertEquals(listOf("/search", "/book/43"), paths)
            assertEquals("第一章", client.chapters(direct, book).single().title)
        } finally { http.close() }
    }

    @Test
    fun givenEmptyResults_whenDetectingDetails_thenRequiresBookEvidenceAndRespectsPattern() = runTest {
        var html = "<h1>没有找到相关书籍</h1>"
        val http = HttpClient(MockEngine { respond(html) })
        try {
            val client = LegadoSourceClient(http)
            assertTrue(client.search(source, "散文").isEmpty())
            html = """<h1>一本散文集</h1><a id="toc" href="/chapters">目录</a>"""
            val book = client.search(source, "散文").single()
            assertEquals("一本散文集", book.name)
            assertEquals("https://books.test/chapters", book.tocUrl)
            assertTrue(client.search(source.copy(bookUrlPattern = "https://books.test/novel/.+"), "散文").isEmpty())
        } finally { http.close() }
    }

    @Test
    fun givenSpecialCharactersInSearch_whenReplayingDirectPostAsToc_thenSendsLiteralKeywordAgain() = runTest {
        val key = "{{page}}<旅> @js: text"
        val http = HttpClient(MockEngine { request ->
            val body = (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            val data = BookSourceParser.json.parseToJsonElement(body) as kotlinx.serialization.json.JsonObject
            assertEquals(key, data["search"].sourceString())
            respond("""<h1>书名</h1><div class="chapters"><a href="/1">首章</a></div>""")
        })
        try {
            val direct = source.copy(
                searchUrl = """/book,{"method":"POST","body":{"search":"{{key}}"}}""",
                bookUrlPattern = "https://books.test/book",
            )
            val client = LegadoSourceClient(http)
            val book = client.search(direct, key).single()
            assertEquals("首章", client.chapters(direct, book).single().title)
        } finally { http.close() }
    }

    @Test
    fun givenCrossOriginPostRedirect_whenSeeOther_thenUsesGetWithoutOriginalHeadersOrBody() = runTest {
        val http = HttpClient(MockEngine { request ->
            if (request.url.host == "books.test") {
                assertEquals("POST", request.method.value)
                respond("", HttpStatusCode.SeeOther, headersOf("Location", "https://catalog.test/novel"))
            } else {
                assertEquals("GET", request.method.value)
                assertTrue(request.body is OutgoingContent.NoContent)
                assertEquals(null, request.headers["X-Source"])
                assertEquals(null, request.headers["Content-Type"])
                assertEquals(null, request.headers["Authorization"])
                respond("""<h1>书名</h1><div class="chapters"><a href="/1">首章</a></div>""")
            }
        })
        try {
            val direct = source.copy(
                header = """{"Authorization":"source-auth"}""",
                searchUrl = """/search,{"method":"POST","body":"q={{key}}","headers":{"X-Source":"search-only"}}""",
                bookUrlPattern = "https://catalog.test/novel",
            )
            val client = LegadoSourceClient(http)
            val book = client.search(direct, "风").single()
            assertEquals("首章", client.chapters(direct, book).single().title)
            assertTrue(!book.bookUrl.contains("\"body\""))
        } finally { http.close() }
    }

    @Test
    fun givenCrossOrigin307_whenSearching_thenRefusesToForwardPostBody() = runTest {
        var requests = 0
        val http = HttpClient(MockEngine {
            requests++
            respond("", HttpStatusCode.TemporaryRedirect, headersOf("Location", "https://elsewhere.test/data"))
        })
        try {
            val direct = source.copy(searchUrl = """/search,{"method":"POST","body":"q={{key}}"}""")
            val error = assertFailsWith<IllegalStateException> { LegadoSourceClient(http).search(direct, "关键词") }
            assertTrue(error.message.orEmpty().contains("POST"))
            assertEquals(1, requests)
        } finally { http.close() }
    }

    @Test
    fun givenLegacyGetRedirect_whenFollowing_thenPreservesOctetsWithoutForwardingSourceHeaders() = runTest {
        val http = HttpClient(MockEngine { request ->
            val wire = sourceWireUrl(request.url.toString())
            when (request.url.host) {
                "books.test" -> {
                    assertEquals("https://books.test/search?q=%D6%D0", wire)
                    assertEquals("initial-cookie", request.headers["Cookie"])
                    respond("", HttpStatusCode.Found, headersOf("Location", "https://catalog.test/result?q=%D6%D0&literal=%25D6"))
                }
                "catalog.test" -> {
                    assertEquals("https://catalog.test/result?q=%D6%D0&literal=%25D6", wire)
                    assertEquals(null, request.headers["Cookie"])
                    assertEquals(null, request.headers["Authorization"])
                    assertEquals(null, request.headers["X-Source"])
                    respond("<div class='book'><a href='/b'>搜索结果</a></div>")
                }
                else -> error("Unexpected destination")
            }
        }) { followRedirects = false }
        try {
            val legacy = source.copy(
                header = """{"Authorization":"initial-auth","Cookie":"initial-cookie","X-Source":"initial-header"}""",
                searchUrl = """/search?q={{key}},{"charset":"gbk"}""",
            )
            assertEquals("搜索结果", LegadoSourceClient(http).search(legacy, "中").single().name)
        } finally {
            http.close()
        }
    }

    @Test
    fun givenPaginatedChapter_whenNextLinkIsFollowingChapter_thenStopsBeforeRequestingIt() = runTest {
        val paths = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            paths.add(request.url.encodedPath)
            when (request.url.encodedPath) {
                "/novel/1" -> respond("""<div id="content">甲</div><a class="next" href="1b">下页</a>""")
                "/novel/1b" -> respond("""<div id="content">乙</div><a class="next" href="../novel/2#read">下章</a>""")
                else -> error("跨章请求 " + request.url)
            }
        })
        try {
            assertEquals("甲\n\n乙", LegadoSourceClient(http).content(source, "/novel/1", "2"))
            assertEquals(listOf("/novel/1", "/novel/1b"), paths)
        } finally { http.close() }
    }

    @Test
    fun givenRedirectToNextChapter_whenFollowingPagination_thenDoesNotAppendItsBody() = runTest {
        val http = HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/1" -> respond("""<div id="content">甲</div><a class="next" href="/more">下页</a>""")
                "/more" -> respond("", HttpStatusCode.Found, headersOf("Location", "/2"))
                "/2" -> respond("""<div id="content">应当独立缓存的下章</div>""")
                else -> error("Unexpected path")
            }
        })
        try {
            assertEquals("甲", LegadoSourceClient(http).content(source, "/1", "/2"))
        } finally { http.close() }
    }
}
