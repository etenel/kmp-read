package com.compose.read

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.compose.read.db.ReaderDatabase
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 验证 SQLDelight schema 与生成查询在真实 SQLite（JVM 内存库）上可用。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ReaderDatabaseTest {

    private fun createDatabase(): ReaderDatabase {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        ReaderDatabase.Schema.create(driver)
        return ReaderDatabase(driver)
    }

    @Test
    fun givenEmptyDatabase_whenInsertBook_thenCanSelectIt() = runTest {
        val database = createDatabase()

        database.readerQueries.insertBook(
            id = "book-1",
            title = "Kotlin 实战",
            author = "JetBrains",
            cover_url = null,
            description = "简介",
            last_read_chapter_id = null,
        )

        val book = database.readerQueries.selectBookById("book-1").executeAsOneOrNull()
        assertNotNull(book)
        assertEquals("Kotlin 实战", book?.title)
        assertEquals("JetBrains", book?.author)
    }

    @Test
    fun givenBookWithChapters_whenSelectChapters_thenReturnedInOrder() = runTest {
        val database = createDatabase()
        val queries = database.readerQueries

        queries.insertBook("book-1", "Kotlin 实战", "JetBrains", null, "", null)
        queries.insertChapter("book-1:0", "book-1", 0L, "第 1 章", "开头")
        queries.insertChapter("book-1:1", "book-1", 1L, "第 2 章", "后续")

        val chapters = queries.selectAllChaptersByBook("book-1").executeAsList()

        assertEquals(2, chapters.size)
        assertEquals("第 1 章", chapters[0].title)
        assertEquals("第 2 章", chapters[1].title)
    }

    @Test
    fun givenNoChapters_whenSelectChapter_thenReturnsNull() = runTest {
        val database = createDatabase()

        val chapter = database.readerQueries.selectChapterById("missing").executeAsOneOrNull()

        assertNull(chapter)
    }

    @Test
    fun givenBook_whenUpdateLastReadChapter_thenPersisted() = runTest {
        val database = createDatabase()
        val queries = database.readerQueries

        queries.insertBook("book-1", "Kotlin 实战", "JetBrains", null, "", null)
        queries.updateLastReadChapter("book-1:1", "book-1")

        val book = queries.selectBookById("book-1").executeAsOneOrNull()
        assertEquals("book-1:1", book?.last_read_chapter_id)
    }
}
