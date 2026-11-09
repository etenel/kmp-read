package com.compose.read

import com.compose.read.data.BookRepository
import com.compose.read.model.Book
import com.compose.read.model.Chapter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 测试用内存仓库，便于驱动 ViewModel 测试，避免依赖真实数据库/网络。
 */
class FakeBookRepository(
    initialBooks: List<Book> = sampleBooks(),
) : BookRepository {

    private val books = MutableStateFlow(initialBooks)
    private val chapters: Map<String, List<Chapter>> = initialBooks.associate { book ->
        book.id to (0 until 3).map { index ->
            Chapter(
                id = "${book.id}:$index",
                bookId = book.id,
                index = index,
                title = "第 ${index + 1} 章",
                content = "内容",
            )
        }
    }

    override fun observeBooks(): Flow<List<Book>> = books

    override suspend fun getBooks(): List<Book> = books.value

    override suspend fun getChapters(bookId: String): List<Chapter> =
        chapters[bookId].orEmpty()

    override suspend fun getChapter(chapterId: String): Chapter? =
        chapters.values.flatten().firstOrNull { it.id == chapterId }

    override suspend fun refresh(): Boolean {
        // 测试仓库无远端操作，直接复用现有数据。
        return true
    }

    override suspend fun saveReadingProgress(bookId: String, chapterId: String) {
        val updated = books.value.map { book ->
            if (book.id == bookId) book.copy(lastReadChapterId = chapterId) else book
        }
        books.value = updated
    }

    override suspend fun addLocalBook(book: Book, chapters: List<Chapter>) {
        books.value = books.value + book
    }

    override suspend fun deleteBook(bookId: String) {
        books.value = books.value.filterNot { it.id == bookId }
    }

    companion object {
        fun sampleBooks(): List<Book> = listOf(
            Book(id = "book-1", title = "Kotlin 实战", author = "JetBrains", lastReadChapterId = "book-1:1"),
            Book(id = "book-2", title = "Compose 指南", author = "AndroidX"),
        )
    }
}
