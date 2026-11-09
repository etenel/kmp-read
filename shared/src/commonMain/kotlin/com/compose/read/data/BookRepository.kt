package com.compose.read.data

import com.compose.read.model.Book
import com.compose.read.model.Chapter
import kotlinx.coroutines.flow.Flow

/**
 * 书籍数据源抽象。UI 层只依赖该接口。
 * 基于协程与 Flow，便于接入网络 + 数据库的真实实现。
 */
interface BookRepository {

    /** 观察书架上的书籍，数据库变化时自动发出新列表。 */
    fun observeBooks(): Flow<List<Book>>

    /** 同步获取当前书架上的书籍（来自本地缓存）。 */
    suspend fun getBooks(): List<Book>

    /** 返回指定书籍的全部章节，按 index 升序。 */
    suspend fun getChapters(bookId: String): List<Chapter>

    /** 返回指定章节，不存在返回 null。 */
    suspend fun getChapter(chapterId: String): Chapter?

    /**
     * 从远端刷新数据并写入本地缓存。
     * @return 书籍列表是否刷新成功；章节级失败被容忍，不视为整体失败。
     */
    suspend fun refresh(): Boolean

    /** 记录阅读进度。 */
    suspend fun saveReadingProgress(bookId: String, chapterId: String)

    /** 新增一本本地书籍（含其章节），用于导入 txt 等本地文件。 */
    suspend fun addLocalBook(book: Book, chapters: List<Chapter>)

    /** 删除一本书及其章节。 */
    suspend fun deleteBook(bookId: String)
}
