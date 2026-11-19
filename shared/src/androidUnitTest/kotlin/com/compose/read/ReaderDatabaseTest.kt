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
            source = "ONLINE",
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

        queries.insertBook("book-1", "Kotlin 实战", "JetBrains", null, "", null, "ONLINE")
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

        queries.insertBook("book-1", "Kotlin 实战", "JetBrains", null, "", null, "ONLINE")
        queries.updateLastReadChapter("book-1:1", "book-1")

        val book = queries.selectBookById("book-1").executeAsOneOrNull()
        assertEquals("book-1:1", book?.last_read_chapter_id)
    }

    @Test
    fun givenVersionOneDatabase_whenMigrate_thenKeepsLocalBooksAndProgress() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        try {
            driver.execute(null, """
                CREATE TABLE book (
                    id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, author TEXT NOT NULL,
                    cover_url TEXT, description TEXT NOT NULL DEFAULT '', last_read_chapter_id TEXT,
                    source TEXT NOT NULL DEFAULT 'ONLINE'
                )
            """.trimIndent(), 0)
            driver.execute(null, """
                CREATE TABLE chapter (
                    id TEXT NOT NULL PRIMARY KEY, book_id TEXT NOT NULL, `index` INTEGER NOT NULL,
                    title TEXT NOT NULL, content TEXT NOT NULL
                )
            """.trimIndent(), 0)
            driver.execute(null, "INSERT INTO book VALUES ('local', '本地书', '作者', NULL, '', 'chapter', 'LOCAL')", 0)
            driver.execute(null, "INSERT INTO chapter VALUES ('chapter', 'local', 0, '第一章', '离线正文')", 0)

            ReaderDatabase.Schema.migrate(driver, 1, ReaderDatabase.Schema.version)

            val queries = ReaderDatabase(driver).readerQueries
            val book = queries.selectBookById("local").executeAsOne()
            assertEquals("LOCAL", book.source)
            assertEquals("chapter", book.last_read_chapter_id)
            assertNull(book.source_url)
            assertEquals("[]", book.tags_json)
            assertEquals("离线正文", queries.selectChapterById("chapter").executeAsOne().content)
            queries.insertBookSource("https://example.test", "测试书源", "{}")
            assertEquals(1, queries.selectBookSources().executeAsList().size)
        } finally {
            driver.close()
        }
    }
}
