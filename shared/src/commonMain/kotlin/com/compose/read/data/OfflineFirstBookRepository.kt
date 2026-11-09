package com.compose.read.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.db.SqlDriver
import com.compose.read.db.ReaderDatabase
import com.compose.read.model.Book
import com.compose.read.model.BookSource
import com.compose.read.model.Chapter
import com.compose.read.network.BookApi
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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

    override suspend fun refresh(): Boolean {
        // 先刷新书籍列表，失败时保留本地缓存并上报失败。
        val booksFetched = runCatching { api.fetchBooks() }
            .onSuccess { books -> upsertBooks(books) }
            .isSuccess

        // 只对远端书拉取章节，本地书没有远端章节接口。
        // 并发拉取每本书的章节，缩短整体等待时间；任一本失败不影响其余。
        // 全部拉取完成后再统一写入，避免并发写库造成锁竞争。
        val onlineBookIds = getBooks()
            .filter { it.source == BookSource.ONLINE }
            .map { it.id }
        val chapterBatches = coroutineScope {
            onlineBookIds.map { bookId ->
                async {
                    runCatching { api.fetchChapters(bookId) }
                        .getOrNull()
                }
            }.awaitAll()
        }
        upsertChapters(chapterBatches.filterNotNull().flatten())
        return booksFetched
    }

    override suspend fun saveReadingProgress(bookId: String, chapterId: String) {
        queries.updateLastReadChapter(chapterId, bookId)
    }

    override suspend fun addLocalBook(book: Book, chapters: List<Chapter>) {
        queries.transaction {
            queries.insertLocalBook(
                id = book.id,
                title = book.title,
                author = book.author,
                cover_url = book.coverUrl,
                description = book.description,
                last_read_chapter_id = book.lastReadChapterId,
            )
            chapters.forEach { chapter ->
                queries.insertChapter(
                    id = chapter.id,
                    book_id = chapter.bookId,
                    index = chapter.index.toLong(),
                    title = chapter.title,
                    content = chapter.content,
                )
            }
        }
    }

    override suspend fun deleteBook(bookId: String) {
        queries.transaction {
            queries.deleteChaptersByBook(bookId)
            queries.deleteBookById(bookId)
        }
    }

    private fun upsertBooks(dtos: List<com.compose.read.network.BookDto>) {
        queries.transaction {
            dtos.forEach { dto ->
                // INSERT OR REPLACE 会重置 last_read_chapter_id，需先读取原值以保留阅读进度。
                val existing = queries.selectBookById(dto.id).executeAsOneOrNull()
                queries.insertBook(
                    id = dto.id,
                    title = dto.title,
                    author = dto.author,
                    cover_url = dto.coverUrl,
                    description = dto.description,
                    last_read_chapter_id = existing?.last_read_chapter_id,
                    source = "ONLINE",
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
