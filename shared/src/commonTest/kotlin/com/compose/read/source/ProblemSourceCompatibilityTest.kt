package com.compose.read.source

import com.compose.read.source.fixtures.ProblemSources
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.*
import io.ktor.http.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class ProblemSourceCompatibilityTest {
    @Test fun givenSupplementaryCharactersAcrossHtmlBuffer_whenParsingPage_thenPreservesTextAndAttributes() {
        val engine = LegadoRuleEngine()
        val text = "甲".repeat(32760) + "🌙𠀀章节".repeat(20)
        val html = "<p>$text</p><a title='📚书名' href='/book'>最后一本</a>"
        assertEquals(text, engine.text(html, "p@text"))
        assertEquals("📚书名", engine.text(html, "a@title"))
        assertEquals("最后一本", engine.text(html, "a@text"))
    }

    @Test fun givenOriginalMultiClassRules_whenPageContainsExpectedNodes_thenParsesBooks() = runTest {
        val source = BookSourceParser.parse(ProblemSources.sanqi).single()
        val client = LegadoSourceClient(HttpClient(MockEngine { respond("""
            <div class="bookbox fl"><div class="bookname"><a>测试小说(第一卷)</a></div>
            <div class="bookimg"><a href="/book/7"><img data-original="/cover.jpg"></a></div>
            <div class="bookilnk"><span>作者甲</span><span>奇幻</span></div>
            <div class="bookintro">简介</div><div class="bookupdate"><a>新章节</a></div></div>
        """) }))
        val book = client.explore(source, client.exploreCategories(source).first { it.url.isNotBlank() }.url).single()
        assertEquals("测试小说", book.name)
        assertEquals("作者甲", book.author)
        assertEquals("https://www.37yq.com/book/7", book.bookUrl)
    }

    @Test fun givenNestedInlineCss_whenParsingOriginalDetailRule_thenExtractsDescription() = runTest {
        val source = BookSourceParser.parse(ProblemSources.sevenPoint).single()
        val client = LegadoSourceClient(HttpClient(MockEngine { respond("""
            <header class="detail__header"><h2>测试小说</h2><a class="detail__header-detail__author-link">作者甲</a></header>
            <p class="detail__summary__content">这是简介</p>
        """) }))
        assertEquals("简介：这是简介", LegadoRuleEngine().text("<p class='summary'>这是简介</p>", "简介：{{@@@css:p.summary@text}}"))
        val result = client.bookInfo(source, SourceBook(source.bookSourceUrl, "https://m.qidian.com/book/123/", "原书名"))
        assertEquals("🏷 简介：这是简介", result.intro)
        assertEquals("测试小说", result.name)
        assertEquals("作者甲", result.author)
    }

    @Test fun givenOriginalTocAndContentRules_whenReadingFreeChapter_thenKeepsChapterContext() = runTest {
        val source = BookSourceParser.parse(ProblemSources.sevenPoint).single()
        val client = LegadoSourceClient(HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/book/categoryV2" -> respond("""{"data":{"vs":[{"cs":[
                    {"id":101,"cN":"第一章","sS":1,"uT":"今天","cnt":100},
                    {"id":102,"cN":"第二章","sS":0,"uT":"昨天","cnt":200}]}]}}""")
                "/chapter/123/101/" -> respond("<main id='c-101'><p>第一段</p><p>第二段</p></main>")
                else -> respond("<html>目录入口</html>")
            }
        }))
        val book = SourceBook(source.bookSourceUrl, "https://m.qidian.com/book/123/", "测试小说")
        val chapters = client.chapters(source, book)
        assertEquals(2, chapters.size)
        assertFalse(chapters[0].isVip)
        assertTrue(chapters[1].isVip)
        assertEquals("今天  100字", chapters[0].updateTime)
        assertTrue(Regex("deviceId=[0-9a-f]{16}").containsMatchIn(chapters[1].url))
        assertEquals("第一段\n第二段", client.content(source, chapters[0].url, book = book, chapterContext = chapters[0]))
    }

    @Test fun givenChapterFlags_whenParsingAndReopening_thenHandlesFalseValuesAndMetadata() = runTest {
        val source = LegadoBookSource("https://books.test", "章节上下文",
            ruleToc = TocRule(chapterList = "$.chapters", chapterName = "title", chapterUrl = "url", isVip = "vip", isPay = "paid", updateTime = "time"),
            ruleContent = ContentRule(content = "@js:[chapter.isVip(),chapter.isPay(),chapter.isVolume(),chapter.getTag(),chapter.getTitle(),chapter.getIndex()].join('|')"))
        val client = LegadoSourceClient(HttpClient(MockEngine { request -> if (request.url.encodedPath == "/toc") respond("""{"chapters":[
            {"title":"章一","url":"/one","vip":"TRUE","paid":"1","time":"昨天"},
            {"title":"章二","url":"/two","vip":"NO","paid":"0.0","time":"今天"}]}""") else respond("正文") }))
        val book = SourceBook(source.bookSourceUrl, "/book", "小说", tocUrl = "/toc")
        val chapters = client.chapters(source, book)
        assertEquals("true|true|false|昨天|章一|0", client.content(source, chapters[0].url, chapterContext = chapters[0]))
        assertEquals("false|false|false|今天|章二|1", client.content(source, chapters[1].url, chapterIndex = 1, chapterContext = chapters[1]))
    }

    @Test fun givenCookieTemplateWithoutSession_whenOpeningCategory_thenInitializesTargetOriginOnce() = runTest {
        val source = LegadoBookSource("https://source-id.test", "Cookie 书源",
            ruleExplore = BookListRule(bookList="$.books", name="name", bookUrl="url"))
        val client = LegadoSourceClient(HttpClient(MockEngine { request ->
            assertEquals("a&b", request.url.parameters["token"])
            assertEquals("csrf=a&b", request.headers["Cookie"])
            respond("""{"books":[{"name":"会话已建立","url":"/book"}]}""")
        }))
        var rendered = 0
        client.webRenderer = { request ->
            rendered++
            assertEquals("https://m.books.test/", request.url)
            assertEquals(listOf("csrf"), request.waitForCookies)
            SourceWebResponse("<html>普通首页</html>", request.url, listOf(request.url to "csrf=a&b; Path=/; Secure"))
        }
        val url = "https://m.books.test/list?token={{cookie.getKey('https://books.test','csrf')}}"
        coroutineScope {
            listOf(async { client.explore(source, url) }, async { client.explore(source, url) }).awaitAll()
                .forEach { assertEquals("会话已建立", it.single().name) }
        }
        assertEquals("会话已建立", client.explore(source, url).single().name)
        assertEquals(1, rendered)
    }

    @Test fun givenMissingOrForeignCookie_whenOpeningCategory_thenExplainsInsteadOfSendingEmptyToken() = runTest {
        val source = LegadoBookSource("https://books.test", "Cookie", ruleExplore=BookListRule(bookList="a",name="text",bookUrl="href"))
        val client = LegadoSourceClient(HttpClient(MockEngine { error("Must not send an incomplete cookie request") }))
        var renders = 0
        client.webRenderer = { renders++; SourceWebResponse("", it.url) }
        assertFailsWith<IllegalArgumentException> { client.explore(source, "/list?t={{cookie.getKey('https://foreign.test','csrf')}}") }
        assertEquals(0, renders)
        val error = assertFailsWith<IllegalStateException> { client.explore(source, "/list?t={{cookie.getKey('https://books.test','csrf')}}") }
        assertContains(error.message.orEmpty(), "请先在该站搜索")
        assertEquals(1, renders)
    }

    @Test fun givenInstallationIdentifier_whenRecreatingClient_thenRemainsStable() = runTest {
        val store = MemorySourceStateStore()
        val source = LegadoBookSource("https://books.test", "标识", exploreUrl="@js:[{title:java.androidId(),url:'/book'}]")
        suspend fun identifier() = LegadoSourceClient(HttpClient(MockEngine { error("Not a network operation") })).also { it.stateStore=store }
            .loadExploreCategories(source).single().title
        val first = identifier()
        assertTrue(first.matches(Regex("[0-9a-f]{16}")))
        assertEquals(first, identifier())
    }

    @Test fun givenCookieInitializationTimeout_whenOpeningCategory_thenReportsFailureAndPreservesCancellation() = runTest {
        val source = LegadoBookSource("https://books.test", "会话超时", ruleExplore = BookListRule(bookList="a", name="text", bookUrl="href"))
        val client = LegadoSourceClient(HttpClient(MockEngine { error("Missing cookie must not reach the API") }))
        val url = "/list?token={{cookie.getKey('https://books.test','csrf')}}"
        client.webRenderer = { withTimeout(1) { delay(100); SourceWebResponse("", it.url) } }
        val error = assertFailsWith<IllegalStateException> { client.explore(source, url) }
        assertContains(error.message.orEmpty(), "初始化超时")
        client.webRenderer = { delay(100); SourceWebResponse("", it.url) }
        assertFailsWith<TimeoutCancellationException> { withTimeout(1) { client.explore(source, url) } }
    }
}
