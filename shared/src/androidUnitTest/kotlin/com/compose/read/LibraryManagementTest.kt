package com.compose.read

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.compose.read.data.*
import com.compose.read.db.ReaderDatabase
import com.compose.read.model.*
import com.compose.read.source.LegadoSourceClient
import com.compose.read.ui.ReaderViewModel
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.flow.first
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*

class LibraryManagementTest {
    private fun repository(): Pair<OfflineFirstBookRepository, ReaderDatabase> {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        ReaderDatabase.Schema.create(driver)
        return OfflineFirstBookRepository(driver, LegadoSourceClient(HttpClient(MockEngine { error("No network expected") })), Dispatchers.Unconfined) to ReaderDatabase(driver)
    }

    @Test fun givenOpenCatalog_whenChapterIsCachedOrCleared_thenStatusFollowsStoredContent() = runTest {
        val (repo, db) = repository()
        val queries = db.readerQueries
        queries.insertOnlineBook("web", "样书", "作者", null, "", null, null, null, null, "[]")
        queries.insertOnlineChapter("one", "web", 0, "第一章", "已保存的正文", null)
        queries.insertOnlineChapter("two", "web", 1, "第二章", "", null)
        val local = Book("local", "本地书", "", source = BookSource.LOCAL)
        repo.addLocalBook(local, listOf(
            Chapter("local-intro", local.id, 0, "卷首", ""),
            Chapter("local-one", local.id, 1, "第一章", "本地正文"),
        ))
        val reader = ReaderViewModel(repo, repo.getBooks().first { it.id == "web" }, this)
        reader.setCatalogOpen(true)
        advanceUntilIdle()
        assertEquals(setOf("one"), reader.currentState().cachedChapterIds)
        queries.updateChapterContent("新缓存的正文", "two")
        advanceUntilIdle()
        assertEquals(setOf("one", "two"), reader.currentState().cachedChapterIds)
        repo.clearBookCache("web")
        advanceUntilIdle()
        assertEquals(emptySet(), reader.currentState().cachedChapterIds)
        assertEquals(setOf("local-intro", "local-one"), repo.observeCachedChapterIds(local.id).first())
        reader.setCatalogOpen(false)
    }

    @Test fun givenLibrary_whenBackingUpAndRestoring_thenRetainsReadingDataAndExcludesCredentials() = runTest {
        val (repo, db) = repository()
        val book = Book("local", "样书", "作者", source = BookSource.LOCAL)
        repo.addLocalBook(book, listOf(Chapter("c1", "local", 0, "首章", "正文"), Chapter("c2", "local", 1, "末章", "后文")))
        repo.saveReadingProgress("local", "c1")
        repo.saveReaderValue("reader.position:local", """{"chapterId":"c1","offset":2}""")
        repo.saveReaderValue("reader.tools:local", """{"bookmarks":[{"id":"c1","offset":2}]}""")
        db.readerQueries.putReaderState("http.cookies", "private-cookie")
        db.readerQueries.putReaderState("source:login", "private-password")
        repo.importBookSources("""{"bookSourceUrl":"source","bookSourceName":"书源","custom":{"preserved":true}}""")
        val backup = repo.exportBackup()
        assertFalse(backup.contains("private-cookie")); assertFalse(backup.contains("private-password"))
        val (restored, _) = repository()
        assertEquals(1, restored.restoreBackup(backup))
        assertEquals("c1", restored.getBooks().single().lastReadChapterId)
        assertEquals("正文", restored.getChapter("c1")!!.content)
        assertContains(restored.getBookSourceDefinition("source"), "preserved")
        assertContains(restored.readerValue("reader.tools:local")!!, "bookmarks")
        restored.saveReadingProgress("local", "c2")
        assertEquals(0, restored.restoreBackup(backup))
        assertEquals("c2", restored.getBooks().single().lastReadChapterId)
        restored.clearBookCache("local")
        assertEquals("正文", restored.getChapter("c1")!!.content)
    }

    @Test fun givenInvalidBackupRelationships_whenRestoring_thenWritesNothing() = runTest {
        val (repo, _) = repository()
        val invalid = """{"format":"kmpRead","version":1,"books":[{"book":{"id":"book","title":"x","author":"y"},"chapters":[{"id":"c","bookId":"another","index":0,"title":"c","content":"body"}]}],"sources":[],"settings":{}}"""
        assertFailsWith<IllegalArgumentException> { repo.restoreBackup(invalid) }
        assertTrue(repo.getBooks().isEmpty())
    }

    @Test fun givenEpubWithDifferentZipAndSpineOrder_whenImporting_thenUsesSpineAndDeduplicates() = runTest {
        val (repo, _) = repository()
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            val files = linkedMapOf(
                "mimetype" to "application/epub+zip",
                "META-INF/container.xml" to """<container><rootfiles><rootfile full-path="OPS/book.opf"/></rootfiles></container>""",
                "OPS/book.opf" to """<package xmlns:dc="http://purl.org/dc/elements/1.1/"><metadata><dc:title>测试 EPUB</dc:title><dc:creator>作者</dc:creator></metadata><manifest><item id="second" href="2.xhtml" media-type="application/xhtml+xml"/><item id="first" href="1.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="first"/><itemref idref="second"/></spine></package>""",
                "OPS/2.xhtml" to "<html><body><h1>第二章</h1><p>后文</p></body></html>",
                "OPS/1.xhtml" to "<html><body><h1>第一章</h1><p>开篇</p><script>alert('bad')</script></body></html>",
            )
            files.forEach { (name, text) -> zip.putNextEntry(ZipEntry(name)); zip.write(text.toByteArray()); zip.closeEntry() }
        }
        assertTrue(repo.importLocalEpub(output.toByteArray(), "fallback"))
        val book = repo.getBooks().single()
        assertEquals("测试 EPUB", book.title)
        val chapters = repo.getChapters(book.id)
        assertEquals(listOf("第一章", "第二章"), chapters.map { it.title })
        assertContains(repo.getChapter(chapters.first().id)!!.content, "开篇")
        assertFalse(repo.getChapter(chapters.first().id)!!.content.contains("alert"))
        repo.saveReadingProgress(book.id, chapters.last().id)
        assertFalse(repo.importLocalEpub(output.toByteArray(), "new name"))
        assertEquals(chapters.last().id, repo.getBooks().single().lastReadChapterId)
    }
}
