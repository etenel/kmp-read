package com.compose.read

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.compose.read.data.OfflineFirstBookRepository
import com.compose.read.db.ReaderDatabase
import com.compose.read.source.LegadoSourceClient
import com.compose.read.source.SourceBook
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class BookSourceRepositoryTest {
    private val sourceJson = """
        {
          "bookSourceUrl": "https://books.test", "bookSourceName": "测试书源",
          "ruleBookInfo": {"name":"h1@text", "tocUrl":"#toc@href"},
          "ruleToc": {"chapterList":".chapters a", "chapterName":"text", "chapterUrl":"href"},
          "ruleContent": {"content":"#content@text", "nextContentUrl":".next@href"}
        }
    """.trimIndent()

    @Test
    fun givenChapterMetadata_whenRepositoryReopens_thenPreservesScriptContextAndDeletesItWithBook() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        ReaderDatabase.Schema.create(driver)
        val http = HttpClient(MockEngine { request -> respond(when (request.url.encodedPath) {
            "/book" -> "<h1>测试小说</h1><a id='toc' href='/toc'>目录</a>"
            "/toc" -> """{"chapters":[{"title":"第一章","url":"/1","vip":true,"paid":true,"time":"今天"}]}"""
            else -> "正文"
        }) })
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val first = OfflineFirstBookRepository(driver, LegadoSourceClient(http), dispatcher)
            first.importBookSources("""{
                "bookSourceUrl":"https://books.test","bookSourceName":"上下文",
                "ruleBookInfo":{"name":"h1@text","tocUrl":"#toc@href"},
                "ruleToc":{"chapterList":"$.chapters","chapterName":"title","chapterUrl":"url","isVip":"vip","isPay":"paid","updateTime":"time"},
                "ruleContent":{"content":"@js:chapter.isVip() + ':' + chapter.isPay() + ':' + chapter.getTag()"}
            }""")
            val book = first.addOnlineBook(SourceBook("https://books.test", "https://books.test/book", "测试小说"))
            val id = first.getChapters(book.id).single().id
            val second = OfflineFirstBookRepository(driver, LegadoSourceClient(http), dispatcher)
            assertEquals("true:true:今天", second.getChapter(id)?.content)
            assertTrue(second.exportBackup().contains("chapter.context:"))
            second.deleteBook(book.id)
            assertNull(ReaderDatabase(driver).readerQueries.selectReaderState("chapter.context:$id").executeAsOneOrNull())
        } finally { http.close(); driver.close() }
    }

    @Test
    fun givenAlternativeEdition_whenSwitching_thenValidatesBodyAndKeepsOneShelfEntry() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        var broken = true
        val client = HttpClient(MockEngine { request ->
            val alternate = request.url.host == "alternate.test"
            respond(
                when (request.url.encodedPath) {
                    "/book" -> "<h1>测试小说</h1><a id='toc' href='/toc'>目录</a>"
                    "/toc" -> "<div class='chapters'>" + (if (alternate) "<a href='/0'>序章</a>" else "") +
                        "<a href='/1'>第一章</a><a href='/2'>第二章</a></div>"
                    "/2" -> if (alternate && broken) "<aside>正文不可用</aside>"
                        else "<div id='content'>${if (alternate) "新书源" else "原书源"}的正文</div>"
                    else -> error("Unexpected page ${request.url}")
                },
                headers = headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8"),
            )
        })
        try {
            ReaderDatabase.Schema.create(driver)
            val repository = OfflineFirstBookRepository(driver, LegadoSourceClient(client), StandardTestDispatcher(testScheduler))
            repository.importBookSources(sourceJson)
            repository.importBookSources(sourceJson.replace("books.test", "alternate.test"))
            val book = repository.addOnlineBook(SourceBook("https://books.test", "https://books.test/book", "测试小说"))
            val chapter = repository.getChapters(book.id)[1]
            repository.saveReadingProgress(book.id, chapter.id)
            assertEquals("原书源的正文", repository.getChapter(chapter.id)?.content)
            val match = SourceBook("https://alternate.test", "https://alternate.test/book", "测试小说")
            assertFailsWith<IllegalArgumentException> { repository.switchBookSource(book, chapter, match) }
            assertEquals(book.id, repository.getBooks().single().id)

            broken = false
            val switched = repository.switchBookSource(book, chapter, match)
            assertEquals(switched.id, repository.getBooks().single().id)
            val target = repository.getChapter(requireNotNull(switched.lastReadChapterId))
            assertEquals("第二章", target?.title)
            assertEquals(2, target?.index)
            assertEquals("新书源的正文", target?.content)
            assertEquals("原书源的正文", repository.getChapter(chapter.id)?.content)
        } finally {
            client.close()
            driver.close()
        }
    }

    @Test
    fun givenImportedSource_whenCreateRepositoryAgain_thenDefinitionPersists() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val client = HttpClient(MockEngine { error("No requests expected") })
        try {
            ReaderDatabase.Schema.create(driver)
            val dispatcher = StandardTestDispatcher(testScheduler)
            val first = OfflineFirstBookRepository(driver, LegadoSourceClient(client), dispatcher)
            assertEquals(1, first.importBookSources(sourceJson))
            val second = OfflineFirstBookRepository(driver, LegadoSourceClient(client), dispatcher)
            assertEquals("测试书源", second.getBookSources().single().bookSourceName)
            assertTrue(second.refresh())
        } finally {
            client.close()
            driver.close()
        }
    }

    @Test
    fun givenSourceUrl_whenImportThenDownloadMalformedJson_thenKeepsPreviouslyImportedSource() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        var malformed = false
        val client = HttpClient(MockEngine { request ->
            assertEquals("https://config.test/sources.json", request.url.toString())
            respond(
                if (malformed) "not json" else sourceJson,
                headers = headersOf(HttpHeaders.ContentType, "application/json; charset=utf-8"),
            )
        })
        try {
            ReaderDatabase.Schema.create(driver)
            val repository = OfflineFirstBookRepository(driver, LegadoSourceClient(client), StandardTestDispatcher(testScheduler))
            assertEquals(1, repository.importBookSourcesFromUrl("https://config.test/sources.json"))
            assertEquals("测试书源", repository.getBookSources().single().bookSourceName)
            malformed = true
            assertFailsWith<IllegalArgumentException> {
                repository.importBookSourcesFromUrl("https://config.test/sources.json")
            }
            assertEquals(1, repository.getBookSources().size)
        } finally {
            client.close()
            driver.close()
        }
    }

    @Test
    fun givenTagsFromSearchAndDetails_whenReopenShelfOffline_thenMergedTagsSurvive() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        var online = true
        val http = HttpClient(MockEngine { request ->
            check(online)
            val html = when (request.url.encodedPath) {
                "/search" -> "<article><a href='/book'>某书</a><b>Science Fiction，冒险</b></article>"
                "/book" -> "<i>冒险</i><i>连载</i><a class='chapter' href='/chapter'>第一章</a>"
                else -> error("Unexpected URL: ${request.url}")
            }
            respond(html, headers = headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8"))
        })
        try {
            ReaderDatabase.Schema.create(driver)
            val dispatcher = StandardTestDispatcher(testScheduler)
            val client = LegadoSourceClient(http)
            val repository = OfflineFirstBookRepository(driver, client, dispatcher)
            repository.importBookSources("""
                {
                    "bookSourceUrl":"https://books.test", "bookSourceName":"标签书源", "searchUrl":"/search?q={{key}}",
                    "ruleSearch":{"bookList":"article", "name":"a@text", "bookUrl":"a@href", "kind":"b@text"},
                    "ruleBookInfo":{"kind":"i@text"},
                    "ruleToc":{"chapterList":".chapter", "chapterName":"text", "chapterUrl":"href"}
                }
            """.trimIndent())
            val result = repository.searchBooks("https://books.test", "某书").single()
            assertEquals(listOf("Science Fiction", "冒险"), result.tags)
            repository.addOnlineBook(repository.getOnlineBookDetails(result))
            online = false
            val restored = OfflineFirstBookRepository(driver, client, dispatcher)
            assertEquals(listOf("Science Fiction", "冒险", "连载"), restored.getBooks().single().tags)
        } finally {
            http.close()
            driver.close()
        }
    }

    @Test
    fun givenListingSummary_whenAddedToShelf_thenDefersDirectoryRequestsUntilReading() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val requests = mutableListOf<String>()
        val http = HttpClient(MockEngine { request ->
            requests += request.url.encodedPath
            respond(when (request.url.encodedPath) {
                "/book" -> "<h1>某书</h1><a id='toc' href='/toc'>目录</a>"
                "/toc" -> "<div class='chapters'><a href='/1'>第一章</a></div>"
                else -> error("Unexpected request ${request.url}")
            })
        })
        try {
            ReaderDatabase.Schema.create(driver)
            val repository = OfflineFirstBookRepository(driver, LegadoSourceClient(http), StandardTestDispatcher(testScheduler))
            repository.importBookSources(sourceJson)
            val summary = SourceBook("https://books.test", "https://books.test/book", "某书", latestChapter = "新一章")
            val book = repository.addOnlineBook(summary)
            assertTrue(requests.isEmpty())
            assertEquals("新一章", repository.getBooks().single().latestChapterTitle)
            assertEquals("第一章", repository.getChapters(book.id).single().title)
            assertEquals(listOf("/book", "/toc"), requests)
            assertEquals("第一章", repository.getChapters(book.id).single().title)
            assertEquals(2, requests.size)
        } finally {
            http.close()
            driver.close()
        }
    }

    @Test
    fun givenReadFromDiscovery_whenAddedLater_thenOnlyAppearsOnShelfAfterAddAndKeepsProgress() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        var detailRequests = 0
        val http = HttpClient(MockEngine { request ->
            check(request.url.encodedPath == "/book")
            detailRequests++
            respond("<h1>某书</h1><a class='chapter' href='/chapter'>第一章</a>")
        })
        try {
            ReaderDatabase.Schema.create(driver)
            val repository = OfflineFirstBookRepository(driver, LegadoSourceClient(http), StandardTestDispatcher(testScheduler))
            repository.importBookSources("""{
                "bookSourceUrl":"https://books.test", "bookSourceName":"测试书源",
                "ruleBookInfo":{"name":"h1@text"},
                "ruleToc":{"chapterList":".chapter","chapterName":"text","chapterUrl":"href"}
            }""")
            val summary = SourceBook("https://books.test", "https://books.test/book", "某书")
            val details = repository.getOnlineBookDetails(summary)
            assertTrue(repository.getBooks().isEmpty())
            val opened = repository.readOnlineBook(details)
            assertEquals(1, detailRequests)
            val chapter = repository.getChapters(opened.id).single()
            repository.saveReadingProgress(opened.id, chapter.id)
            assertFalse(repository.isOnlineBookOnShelf(summary))
            assertTrue(repository.getBooks().isEmpty())
            val added = repository.addOnlineBook(details)
            assertTrue(repository.isOnlineBookOnShelf(summary))
            assertEquals(chapter.id, repository.getBooks().single().lastReadChapterId)
            assertEquals(opened.id, added.id)
            assertEquals(1, detailRequests)
        } finally {
            http.close()
            driver.close()
        }
    }

    @Test
    fun givenCachedChapter_whenOfflineAndDirectoryReordered_thenBodyAndProgressArePreserved() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        var offline = false
        var reversed = false
        var bodyRequests = 0
        val client = HttpClient(MockEngine { request ->
            check(!offline) { "offline" }
            val html = when (request.url.encodedPath) {
                "/book" -> "<h1>测试小说</h1><a id='toc' href='/toc'>目录</a>"
                "/toc" -> {
                    val links = listOf("<a href='/1'>第一章</a>", "<a href='/2'>第二章</a>")
                    "<div class='chapters'>${(if (reversed) links.reversed() else links).joinToString("")}</div>"
                }
                "/1", "/2" -> {
                    bodyRequests++
                    "<div id='content'>可离线阅读的正文</div><a class='next' href='/2'>下一页</a>"
                }
                else -> error("Unexpected URL: ${request.url}")
            }
            respond(html, headers = headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8"))
        })
        try {
            ReaderDatabase.Schema.create(driver)
            val repository = OfflineFirstBookRepository(driver, LegadoSourceClient(client), StandardTestDispatcher(testScheduler))
            repository.importBookSources(sourceJson)
            val book = repository.addOnlineBook(SourceBook("https://books.test", "https://books.test/book", "测试小说"))
            val firstChapter = repository.getChapters(book.id).first()
            assertEquals("", firstChapter.content)
            assertEquals("可离线阅读的正文", repository.getChapter(firstChapter.id)?.content)
            repository.saveReadingProgress(book.id, firstChapter.id)
            assertEquals(1, bodyRequests)

            reversed = true
            assertTrue(repository.refresh())
            assertEquals(firstChapter.id, repository.getChapters(book.id)[1].id)
            assertEquals(firstChapter.id, repository.getBooks().single().lastReadChapterId)
            offline = true
            assertEquals("可离线阅读的正文", repository.getChapter(firstChapter.id)?.content)
            assertEquals(1, bodyRequests)
            assertFalse(repository.refresh())
            assertEquals(2, repository.getChapters(book.id).size)
            repository.deleteBookSource("https://books.test")
            assertEquals("可离线阅读的正文", repository.getChapter(firstChapter.id)?.content)
            assertEquals(1, repository.getBooks().size)
        } finally {
            client.close()
            driver.close()
        }
    }

    @Test
    fun givenCancelledRefresh_whenNetworkCancels_thenCancellationIsNotReportedAsOrdinaryFailure() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val client = HttpClient(MockEngine { throw CancellationException("cancelled") })
        try {
            ReaderDatabase.Schema.create(driver)
            ReaderDatabase(driver).readerQueries.insertOnlineBook(
                "book", "小说", "作者", null, "", null,
                "https://books.test", "https://books.test/book", "https://books.test/toc", "[]",
            )
            val repository = OfflineFirstBookRepository(driver, LegadoSourceClient(client), StandardTestDispatcher(testScheduler))
            repository.importBookSources(sourceJson)
            assertFailsWith<CancellationException> { repository.refresh() }
        } finally {
            client.close()
            driver.close()
        }
    }

    @Test
    fun givenCachedAndLastReadChapters_whenDirectoryShrinks_thenRetainsThemAfterCurrentDirectory() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        var visibleChapters = listOf(1, 2, 3, 4)
        var offline = false
        var bodyRequests = 0
        val client = HttpClient(MockEngine { request ->
            check(!offline) { "offline" }
            val html = when (request.url.encodedPath) {
                "/book" -> "<h1>测试小说</h1><a id='toc' href='/toc'>目录</a>"
                "/toc" -> "<div class='chapters'>" + visibleChapters.joinToString("") {
                    "<a href='/$it'>第${it}章</a>"
                } + "</div>"
                "/1" -> {
                    bodyRequests++
                    "<div id='content'>保留的离线正文</div>"
                }
                else -> error("Unexpected URL: ${request.url}")
            }
            respond(html, headers = headersOf(HttpHeaders.ContentType, "text/html; charset=utf-8"))
        })
        try {
            ReaderDatabase.Schema.create(driver)
            val repository = OfflineFirstBookRepository(driver, LegadoSourceClient(client), StandardTestDispatcher(testScheduler))
            repository.importBookSources(sourceJson)
            val book = repository.addOnlineBook(SourceBook("https://books.test", "https://books.test/book", "测试小说"))
            val original = repository.getChapters(book.id)
            val unread = repository.getBooks().single()
            assertEquals("尚未阅读", unread.readingProgress)
            assertEquals("第4章", unread.latestChapterTitle)
            repository.getChapter(original[0].id)
            repository.saveReadingProgress(book.id, original[1].id)
            val reading = repository.getBooks().single()
            assertEquals("第2章", reading.readingChapterTitle)
            assertEquals("读到第 2/4 章", reading.readingProgress)

            visibleChapters = listOf(3)
            assertTrue(repository.refresh())
            val refreshed = repository.getChapters(book.id)
            assertEquals(listOf(original[2].id, original[0].id, original[1].id), refreshed.map { it.id })
            assertEquals(listOf(0, 1, 2), refreshed.map { it.index })
            val shelfBook = repository.getBooks().single()
            assertEquals(original[1].id, shelfBook.lastReadChapterId)
            assertEquals("第2章", shelfBook.readingChapterTitle)
            assertEquals("第3章", shelfBook.latestChapterTitle)
            assertNull(repository.getChapter(original[3].id))

            offline = true
            assertEquals("保留的离线正文", repository.getChapter(original[0].id)?.content)
            assertEquals(1, bodyRequests)
        } finally {
            client.close()
            driver.close()
        }
    }

    @Test
    fun givenBodyDownloadInFlight_whenDeleteBook_thenResponseDoesNotRecreateDeletedChapter() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val started = CompletableDeferred<Unit>()
        val responseReady = CompletableDeferred<Unit>()
        val client = HttpClient(MockEngine {
            started.complete(Unit)
            responseReady.await()
            respond("<div id='content'>迟到的正文</div>", headers = headersOf(HttpHeaders.ContentType, "text/html"))
        })
        try {
            ReaderDatabase.Schema.create(driver)
            val queries = ReaderDatabase(driver).readerQueries
            queries.insertOnlineBook("book", "小说", "作者", null, "", null, "https://books.test", "https://books.test/book", "https://books.test/toc", "[]")
            queries.insertOnlineChapter("chapter", "book", 0, "第一章", "", "https://books.test/1")
            val repository = OfflineFirstBookRepository(driver, LegadoSourceClient(client), StandardTestDispatcher(testScheduler))
            repository.importBookSources(sourceJson)
            val pending = async { repository.getChapter("chapter") }
            started.await()
            repository.deleteBook("book")
            responseReady.complete(Unit)

            assertNull(pending.await())
            assertTrue(repository.getBooks().isEmpty())
            assertTrue(repository.getChapters("book").isEmpty())
        } finally {
            client.close()
            driver.close()
        }
    }

    @Test
    fun givenDirectoryRefreshInFlight_whenDeleteBook_thenResponseDoesNotRestoreDirectory() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val started = CompletableDeferred<Unit>()
        val responseReady = CompletableDeferred<Unit>()
        val client = HttpClient(MockEngine {
            started.complete(Unit)
            responseReady.await()
            respond("<div class='chapters'><a href='/1'>第一章</a></div>", headers = headersOf(HttpHeaders.ContentType, "text/html"))
        })
        try {
            ReaderDatabase.Schema.create(driver)
            ReaderDatabase(driver).readerQueries.insertOnlineBook(
                "book", "小说", "作者", null, "", null,
                "https://books.test", "https://books.test/book", "https://books.test/toc", "[]",
            )
            val repository = OfflineFirstBookRepository(driver, LegadoSourceClient(client), StandardTestDispatcher(testScheduler))
            repository.importBookSources(sourceJson)
            val pending = async { repository.refresh() }
            started.await()
            repository.deleteBook("book")
            responseReady.complete(Unit)

            assertTrue(pending.await())
            assertTrue(repository.getBooks().isEmpty())
            assertTrue(repository.getChapters("book").isEmpty())
        } finally {
            client.close()
            driver.close()
        }
    }

    @Test
    fun givenInvalidImport_whenOneSourceIsMalformed_thenExistingSourcesStayUnchanged() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val client = HttpClient(MockEngine { error("No requests expected") })
        try {
            ReaderDatabase.Schema.create(driver)
            val repository = OfflineFirstBookRepository(driver, LegadoSourceClient(client), StandardTestDispatcher(testScheduler))
            repository.importBookSources(sourceJson)
            assertFailsWith<IllegalArgumentException> {
                repository.importBookSources("[$sourceJson, {\"bookSourceName\":\"坏书源\"}]")
            }
            assertEquals(1, repository.getBookSources().size)
        } finally {
            client.close()
            driver.close()
        }
    }
}
