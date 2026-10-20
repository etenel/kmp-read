package com.compose.read.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.db.SqlDriver
import com.compose.read.db.ReaderDatabase
import com.compose.read.model.Book
import com.compose.read.model.Chapter
import com.compose.read.network.BookApi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 基于 Ktor（远端）+ SQLDelight（本地缓存）的离线优先仓库。
 * - 读操作直接读本地数据库，通过 Flow 响应式推送更新。
 * - [refresh] 从远端拉取并写入数据库，失败时静默降级，保留缓存数据。
 */
class OfflineFirstBookRepository(
    private val api: BookApi,
    driver: SqlDriver,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : BookRepository {

    private val database = ReaderDatabase(driver)
    private val queries = database.readerQueries

    override fun observeBooks(): Flow<List<Book>> =
        queries.selectAllBooks()
            .asFlow()
            .mapToList(ioDispatcher)
            .map { rows -> rows.map { it.toModel() } }

    override suspend fun getBooks(): List<Book> =
        queries.selectAllBooks().executeAsList().map { it.toModel() }

    override suspend fun getChapters(bookId: String): List<Chapter> =
        queries.selectAllChaptersByBook(bookId).executeAsList().map { it.toModel() }

    override suspend fun getChapter(chapterId: String): Chapter? =
        queries.selectChapterById(chapterId).executeAsOneOrNull()?.toModel()

    override suspend fun refresh() {
        // 先刷新书籍列表，失败时保留本地缓存。
        runCatching { api.fetchBooks() }
            .onSuccess { books -> upsertBooks(books) }

        // 依次刷新每本书的章节。
        val books = getBooks()
        books.forEach { book ->
            runCatching { api.fetchChapters(book.id) }
                .onSuccess { chapters -> upsertChapters(chapters) }
        }
    }

    override suspend fun saveReadingProgress(bookId: String, chapterId: String) {
        queries.updateLastReadChapter(chapterId, bookId)
    }

    private fun upsertBooks(dtos: List<com.compose.read.network.BookDto>) {
        queries.transaction {
            dtos.forEach { dto ->
                val existing = queries.selectBookById(dto.id).executeAsOneOrNull()
                queries.insertBook(
                    id = dto.id,
                    title = dto.title,
                    author = dto.author,
                    cover_url = dto.coverUrl,
                    description = dto.description,
                    last_read_chapter_id = existing?.last_read_chapter_id,
                )
            }
        }
    }

    private fun upsertChapters(dtos: List<com.compose.read.network.ChapterDto>) {
        queries.transaction {
            dtos.forEach { dto ->
                queries.insertChapter(
                    id = dto.id,
                    book_id = dto.bookId,
                    index = dto.index.toLong(),
                    title = dto.title,
                    content = dto.content,
                )
            }
        }
    }
}
