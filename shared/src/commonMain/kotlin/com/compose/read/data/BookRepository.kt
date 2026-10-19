package com.compose.read.data

import com.compose.read.model.Book
import com.compose.read.model.Chapter

/**
 * 书籍数据源抽象。UI 层只依赖该接口，便于后续替换为网络 + 数据库实现。
 */
interface BookRepository {

    /** 返回书架上的所有书籍。 */
    fun getBooks(): List<Book>

    /** 根据 id 查找书籍，不存在返回 null。 */
    fun getBook(bookId: String): Book?

    /** 返回指定书籍的全部章节，按 index 升序。 */
    fun getChapters(bookId: String): List<Chapter>

    /** 返回指定章节，不存在返回 null。 */
    fun getChapter(chapterId: String): Chapter?

    /** 记录阅读进度并返回最新的 [Book]。 */
    fun saveReadingProgress(bookId: String, chapterId: String): Book?
}
