package com.compose.read.android

import com.compose.read.source.BookListRule
import com.compose.read.source.LegadoBookSource
import com.compose.read.source.LegadoSourceClient
import com.compose.read.source.SourceBook
import com.compose.read.source.TocRule
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class BookSourceRequestTest {
    @Test
    fun givenOrdinaryBookSource_whenRefreshingDirectory_thenLoadsChapterLinks() = runBlocking {
        val source = LegadoBookSource(
            bookSourceUrl = "https://books.test",
            bookSourceName = "网页书源",
            ruleToc = TocRule(chapterList = "#catalog a", chapterName = "text", chapterUrl = "href"),
        )
        val http = HttpClient(MockEngine { request ->
            assertEquals("/catalog", request.url.encodedPath)
            respond(
                """<div id="catalog"><a href="/chapter/1">第一章</a></div>""",
                headers = headersOf("Content-Type", "text/html; charset=utf-8"),
            )
        })
        try {
            val book = SourceBook(source.bookSourceUrl, "https://books.test/catalog", "小说")
            val chapter = LegadoSourceClient(http).chapters(source, book).single()
            assertEquals("第一章", chapter.title)
            assertEquals("https://books.test/chapter/1", chapter.url)
        } finally {
            http.close()
        }
    }

    @Test
    fun givenWrappedUserAgent_whenSearching_thenSendsTheHeaderAndParsesJsonLinks() = runBlocking {
        val source = LegadoBookSource(
            bookSourceUrl = "https://books.test",
            bookSourceName = "JSON 书源",
            header = """<js>(()=>{ const ua = "Reader Test"; const headers = {"User-Agent": ua}; return JSON.stringify(headers); })()</js>""",
            searchUrl = "/search?keyword={{key}}",
            ruleSearch = BookListRule(bookList = "$.books[*]", name = "$.name", bookUrl = "/book/{\$.id}"),
        )
        val http = HttpClient(MockEngine { request ->
            assertEquals("Reader Test", request.headers["User-Agent"])
            assertEquals("小说", request.url.parameters["keyword"])
            respond(
                """{"books":[{"name":"小说","id":7}]}""",
                headers = headersOf("Content-Type", "application/json; charset=utf-8"),
            )
        })
        try {
            val book = LegadoSourceClient(http).search(source, "小说").single()
            assertEquals("小说", book.name)
            assertEquals("https://books.test/book/7", book.bookUrl)
        } finally {
            http.close()
        }
    }
}
