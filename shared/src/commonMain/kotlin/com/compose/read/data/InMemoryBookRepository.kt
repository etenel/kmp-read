package com.compose.read.data

import com.compose.read.model.Book
import com.compose.read.model.Chapter

/**
 * 内存版 [BookRepository]，使用内置示例数据。
 * 目前仅用于 UI 演示；后续可替换为 Ktor + SQLDelight 实现的真实数据层。
 */
class InMemoryBookRepository(
    private val books: List<Book> = sampleBooks,
    private val chaptersByBook: Map<String, List<Chapter>> = sampleChapters(),
) : BookRepository {

    private val progress = mutableMapOf<String, String>()

    override fun getBooks(): List<Book> = books

    override fun getBook(bookId: String): Book? =
        books.firstOrNull { it.id == bookId }

    override fun getChapters(bookId: String): List<Chapter> =
        chaptersByBook[bookId].orEmpty()

    override fun getChapter(chapterId: String): Chapter? =
        chaptersByBook.values.flatten().firstOrNull { it.id == chapterId }

    override fun saveReadingProgress(bookId: String, chapterId: String): Book? {
        val book = getBook(bookId) ?: return null
        progress[bookId] = chapterId
        return book.copy(lastReadChapterId = chapterId)
    }

    companion object {
        val sampleBooks: List<Book> = listOf(
            Book(
                id = "book-1",
                title = "Kotlin 实战",
                author = "JetBrains",
                description = "一本介绍 Kotlin 语言与生态的入门书。",
                lastReadChapterId = "book-1:0",
            ),
            Book(
                id = "book-2",
                title = "Kotlin Multiplatform 开发",
                author = "KMP Team",
                description = "讲解 KMP 跨平台开发的工程实践。",
                lastReadChapterId = "book-2:1",
            ),
            Book(
                id = "book-3",
                title = "Compose 指南",
                author = "AndroidX",
                description = "Jetpack Compose 声明式 UI 开发指南。",
                lastReadChapterId = null,
            ),
        )

        fun sampleChapters(): Map<String, List<Chapter>> =
            sampleBooks.associate { book ->
                book.id to (0 until 5).map { index ->
                    Chapter(
                        id = "${book.id}:$index",
                        bookId = book.id,
                        index = index,
                        title = "第 ${index + 1} 章",
                        content = buildString {
                            append("这是《${book.title}》的${if (index == 0) "开篇" else "第 ${index + 1} 篇"}。\n\n")
                            repeat(6) {
                                append("跨平台开发让我们用一套代码同时覆盖 Android 与 iOS，显著降低维护成本。")
                                append("通过 expect/actual 机制，我们可以在公共代码中定义抽象，再为每个平台提供各自的实现。\n\n")
                            }
                        },
                    )
                }
            }
    }
}
