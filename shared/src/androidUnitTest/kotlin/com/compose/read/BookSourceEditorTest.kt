package com.compose.read

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.compose.read.data.OfflineFirstBookRepository
import com.compose.read.db.ReaderDatabase
import com.compose.read.source.BookSourceEditor
import com.compose.read.source.LegadoSourceClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BookSourceEditorTest {
    @Test
    fun givenExtendedDefinition_whenEditingNestedRule_thenPreservesOriginalShapeAndUnknownFields() {
        val before = """{"bookSourceName":"旧","bookSourceUrl":"https://reader.test","header":{},"ruleSearch":"{\"name\":\"h3@text\",\"extra\":[false,null]}","ruleContent":{"extra":42}}"""
        val draft = BookSourceEditor.fromJson(before).updating("ruleSearch.name", "h1@text")
        assertEquals("h1@text", draft.value("ruleSearch.name"))
        val stored = Json.parseToJsonElement(draft.definition()).jsonObject
        val original = Json.parseToJsonElement(before).jsonObject
        assertEquals(original - "ruleSearch", stored - "ruleSearch")
        assertEquals(Json.parseToJsonElement("""{"name":"h1@text","extra":[false,null]}"""),
            Json.parseToJsonElement(stored.getValue("ruleSearch").jsonPrimitive.content))
        assertEquals(stored, Json.parseToJsonElement(BookSourceEditor.fromJson(draft.formattedJson()).definition()))
        assertFailsWith<IllegalArgumentException> { BookSourceEditor.fromJson("[]") }
        assertFailsWith<IllegalArgumentException> { BookSourceEditor.fromJson("""{"ruleSearch":"xx"}""") }
    }

    @Test
    fun givenCustomForm_whenPreviewSearchAndExploreThenSaveEditAndRead_thenUsesLocalRulesWithoutOverwritingOtherSources() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val http = HttpClient(MockEngine { request ->
            val html = when (request.url.encodedPath) {
                "/search" -> {
                    assertEquals("星", request.url.parameters["q"])
                    """<article class="book-card"><a class="title" href="/book">星图</a><b class="author">青禾</b></article>"""
                }
                "/popular" -> """<article class="book-card"><a class="title" href="/book">热门星图</a></article>"""
                "/book" -> """<h1>星图正文</h1><div id="chapters"><a href="/chapter">第一章</a></div>"""
                "/chapter" -> """<div id="content"><p>第一段</p><p>第二段</p></div>"""
                else -> error("意外的网址 ${request.url}")
            }
            respond(html)
        })
        try {
            ReaderDatabase.Schema.create(driver)
            val repo = OfflineFirstBookRepository(driver, LegadoSourceClient(http), StandardTestDispatcher(testScheduler))
            var draft = BookSourceEditor.empty()
            val values = mapOf(
                "bookSourceName" to "自定义书源", "bookSourceUrl" to "https://reader.test",
                "searchUrl" to "/search?q={{key}}", "exploreUrl" to "热门::/popular",
                "ruleSearch.bookList" to ".book-card", "ruleSearch.name" to "a.title@text",
                "ruleSearch.author" to ".author@text", "ruleSearch.bookUrl" to "a.title@href",
                "ruleBookInfo.name" to "h1@text", "ruleToc.chapterList" to "#chapters a",
                "ruleContent.content" to "#content@html",
            )
            values.forEach { (path, value) -> draft = draft.updating(path, value) }
            assertContains(draft.checkRules(), "字段齐全")
            assertContains(draft.updating("ruleContent.content", "").checkRules(), "章节内容")
            assertContains(repo.previewBookSource(draft, "星", true), "星图 · 青禾\n\n《星图正文》共 1 章\n第一章\n第一段\n第二段")
            assertContains(repo.previewBookSource(draft, null, false), "热门星图")
            assertTrue(repo.getBookSources().isEmpty())
            assertTrue(repo.getBooks().isEmpty())

            val url = repo.saveBookSource(draft, null)
            assertFailsWith<IllegalArgumentException> { repo.saveBookSource(draft, null) }
            val edited = BookSourceEditor.fromJson(repo.getBookSourceDefinition(url)).updating("bookSourceName", "新名字")
            repo.saveBookSource(edited, url)
            assertEquals("新名字", repo.getBookSources().single().bookSourceName)
            repo.saveBookSource(edited.updating("bookSourceUrl", "https://another.test"), url)
            assertEquals(2, repo.getBookSources().size)
            val saved = repo.addOnlineBook(repo.searchBooks(url, "星").single())
            assertEquals("第一段\n第二段", repo.getChapter(repo.getChapters(saved.id).single().id)?.content)
        } finally { http.close(); driver.close() }
    }
}
