package com.compose.read

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.compose.read.data.OfflineFirstBookRepository
import com.compose.read.db.ReaderDatabase
import com.compose.read.imports.TxtBookParser
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TxtImportTest {
    @Test
    fun givenLegacyBook_whenImportSameNameAndAnotherEdition_thenOnlyNewContentIsAdded() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            ReaderDatabase.Schema.create(driver)
            val repo = OfflineFirstBookRepository(driver)
            val old = TxtBookParser().parse("第一章\n旧版本", "同名")
            repo.addLocalBook(old.book, old.chapters)
            repo.saveReadingProgress(old.book.id, old.chapters.single().id)
            assertFalse(repo.importLocalTxt("\uFEFF第一章\r\n旧版本", "同名"))
            assertTrue(repo.importLocalTxt("第一章\n新版本", "同名"))
            assertFalse(repo.importLocalTxt("第一章\r\n新版本", "副本"))
            val books = repo.getBooks()
            assertEquals(2, books.size)
            assertEquals(old.chapters.single().id, books.single { it.id == old.book.id }.lastReadChapterId)
            val newBook = books.single { it.id != old.book.id }
            val chapter = repo.getChapters(newBook.id).single()
            assertEquals("新版本", repo.getChapter(chapter.id)?.content)
            repo.saveReadingProgress(newBook.id, chapter.id)
            assertFalse(repo.importLocalTxt("第一章\n新版本", "同名"))
            assertEquals(newBook.id + ":0", repo.getBooks().single { it.id == newBook.id }.lastReadChapterId)
        } finally { driver.close() }
    }

    @Test
    fun givenImportedTxt_whenReadingDirectory_thenFetchesBodyOnlyForChosenChapter() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            ReaderDatabase.Schema.create(driver)
            val repo = OfflineFirstBookRepository(driver)
            assertTrue(repo.importLocalTxt("第一章 开头\n第一章的正文\n第二章 续篇\n第二章的正文", "本地连载"))
            val book = repo.getBooks().single()
            val directory = repo.getChapters(book.id)
            assertEquals(listOf("第一章 开头", "第二章 续篇"), directory.map { it.title })
            assertTrue(directory.all { it.content.isEmpty() })
            assertEquals("第二章的正文", repo.getChapter(directory.last().id)?.content)
            repo.saveReadingProgress(book.id, directory.last().id)
            assertEquals(directory.last().id, repo.getBooks().single().lastReadChapterId)
        } finally {
            driver.close()
        }
    }
}
