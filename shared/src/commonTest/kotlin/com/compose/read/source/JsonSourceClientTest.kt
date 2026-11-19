package com.compose.read.source

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class JsonSourceClientTest {
    @Test
    fun givenExportStyleBookSource_whenApiListsLeadToHtml_thenSearchDiscoverAndRead() = runTest {
        val source = LegadoBookSource(
            bookSourceUrl = "https://books.test",
            bookSourceName = "JSON 找书 · HTML 阅读",
            header = """<js>
                (()=>{ var agent = "Reader Test"; var headers = {"User-Agent": agent};
                    return JSON.stringify(headers); })()
                </js>""".trimIndent(),
            searchUrl = "/api/search?keyword={{key}}",
            exploreUrl = "历史::/api/classify?id=1",
            ruleSearch = BookListRule(
                bookList = "$..list[*]", bookUrl = "/b/{$.wapBookId}.html",
                name = "$.bookName##免费阅读", author = "$.authorName", kind = "$.tags[*]",
            ),
            ruleBookInfo = BookInfoRule(name = ".face-info-title@text", tocUrl = "class.sumchapter@tag.a@href"),
            ruleToc = TocRule(chapterList = "class.catalog_ls@li", chapterName = "tag.a@text", chapterUrl = "tag.a@href"),
            ruleContent = ContentRule(content = ".con@html"),
        )
        val requests = mutableListOf<String>()
        val http = HttpClient(MockEngine { req ->
            val path = req.url.encodedPath
            assertEquals("Reader Test", req.headers["User-Agent"])
            requests.add(path)
            val text = when (path) {
                "/api/search", "/api/classify" -> {
                    if (path.endsWith("search")) assertEquals("藏书", req.url.parameters["keyword"])
                    """{"data":{"catalog":{"list":[{"wapBookId":7,"bookName":"藏书免费阅读","authorName":"作者","tags":["历史","馆藏"]}]}}}"""
                }
                "/b/7.html" -> """<h1 class="face-info-title">藏书</h1><div class="sumchapter"><a href="/c/7.html">目录</a></div>"""
                "/c/7.html" -> """<ul class="catalog_ls"><li><a href="/r/7/1.html">第一章</a></li></ul>"""
                "/r/7/1.html" -> """<main class="con"><p>第一段。</p><p>第二段。</p></main>"""
                else -> error("Unknown path $path")
            }
            // Some APIs send JSON under a text/html header.
            respond(text, headers = headersOf("Content-Type", "text/html; charset=UTF-8"))
        })
        try {
            val client = LegadoSourceClient(http)
            val book = client.search(source, "藏书").single()
            assertEquals("藏书", book.name)
            assertEquals("作者", book.author)
            assertEquals(listOf("历史", "馆藏"), book.tags)
            val category = client.exploreCategories(source).single()
            assertEquals(book, client.explore(source, category.url).single())
            val (detail, chapters) = client.loadBookWithChapters(source, book)
            assertEquals("https://books.test/c/7.html", detail.tocUrl)
            assertEquals("第一章", chapters.single().title)
            assertEquals("第一段。\n第二段。", client.content(source, chapters.single().url))
            assertEquals(listOf("/api/search", "/api/classify", "/b/7.html", "/c/7.html", "/r/7/1.html"), requests)
        } finally {
            http.close()
        }
        assertFailsWith<IllegalArgumentException> { sourceHeaders(source.header.replace("return JSON.stringify", "fetch('/other'); return JSON.stringify")) }
    }

    @Test
    fun givenJsonForEveryPage_whenOpeningBook_thenReadsRelativeObjectsAndStopsBeforeNextChapter() = runTest {
        val source = LegadoBookSource(
            bookSourceUrl = "https://books.test",
            bookSourceName = "JSON 小说",
            searchUrl = "/search?q={{key}}",
            ruleSearch = BookListRule(bookList = "result", name = "title", bookUrl = "/story/{$.id}"),
            ruleBookInfo = BookInfoRule(init = "$.data.detail", name = "title", tocUrl = "url"),
            ruleToc = TocRule(chapterList = "$.data.chapters", chapterName = "name", chapterUrl = "/chapter/{$.id}"),
            ruleContent = ContentRule(content = "$..paragraphs", nextContentUrl = "$.data.next"),
        )
        val urls = mutableListOf<String>()
        val http = HttpClient(MockEngine { req ->
            val path = req.url.encodedPathAndQuery
            urls.add(path)
            val payload = when (req.url.encodedPath) {
                "/search" -> """{"result":[{"title":"小说","id":"7"}]}"""
                "/story/7" -> """{"data":{"detail":{"title":"小说·完整版","url":"/toc/7"}}}"""
                "/toc/7" -> """{"data":{"chapters":[{"id":1,"name":"第一章"},{"id":2,"name":"第二章"}]}}"""
                "/chapter/1" -> if (req.url.parameters["page"] == "2") {
                    """{"data":{"paragraphs":["本章续文。"],"next":"/chapter/2"}}"""
                } else {
                    """{"data":{"paragraphs":["正文一。","<p>正文二。</p>"],"next":"?page=2"}}"""
                }
                else -> error("Unexpected request: $path")
            }
            respond(payload, headers = headersOf("Content-Type", "application/json"))
        })
        try {
            val client = LegadoSourceClient(http)
            val item = client.search(source, "小说").single()
            val (book, chapters) = client.loadBookWithChapters(source, item)
            assertEquals("小说·完整版", book.name)
            assertEquals(listOf("第一章", "第二章"), chapters.map { it.title })
            assertEquals("正文一。\n正文二。\n\n本章续文。", client.content(source, chapters[0].url, chapters[1].url))
            assertEquals(listOf("/search?q=%E5%B0%8F%E8%AF%B4", "/story/7", "/toc/7", "/chapter/1", "/chapter/1?page=2"), urls)
        } finally {
            http.close()
        }
    }
}
