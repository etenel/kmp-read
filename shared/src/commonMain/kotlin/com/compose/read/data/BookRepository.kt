package com.compose.read.data

import com.compose.read.model.Book
import com.compose.read.model.Chapter
import com.compose.read.source.ExploreCategory
import com.compose.read.source.LegadoBookSource
import com.compose.read.source.SourceBook
import com.compose.read.source.SourceEditorDraft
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

    /** 返回按 index 升序的目录；content 为空，正文通过 getChapter 按需读取。 */
    suspend fun getChapters(bookId: String): List<Chapter>

    /** 返回指定章节；在线正文首次读取时抓取并缓存，不存在返回 null。 */
    suspend fun getChapter(chapterId: String): Chapter?

    /**
     * 按各自书源刷新已入书架的在线书目录，保留正文缓存与阅读进度。
     * @return 是否所有目录均刷新成功；失败时保留对应书籍的已有数据。
     */
    suspend fun refresh(): Boolean

    /** 记录阅读进度。 */
    suspend fun saveReadingProgress(bookId: String, chapterId: String)

    /** 新增一本本地书籍（含其章节），用于导入 txt 等本地文件。 */
    suspend fun addLocalBook(book: Book, chapters: List<Chapter>)

    /** 导入 TXT，内容已在书架时返回 false 并保留既有进度。 */
    suspend fun importLocalTxt(content: String, title: String): Boolean

    /** 删除一本书及其章节。 */
    suspend fun deleteBook(bookId: String)

    suspend fun getBookSources(): List<LegadoBookSource>

    suspend fun getBookSourceDefinition(sourceUrl: String): String
    suspend fun saveBookSource(draft: SourceEditorDraft, originalUrl: String?): String
    suspend fun previewBookSource(draft: SourceEditorDraft, searchKey: String?, readFirstChapter: Boolean): String

    /** 导入阅读 3.0 单个书源或书源数组，同地址书源更新规则。 */
    suspend fun importBookSources(json: String): Int

    /** 从 HTTP(S) 地址下载阅读书源 JSON 并原子导入。 */
    suspend fun importBookSourcesFromUrl(url: String): Int

    /** 删除规则，已缓存的书籍和正文仍可阅读。 */
    suspend fun deleteBookSource(sourceUrl: String)
    suspend fun deleteBookSources(sourceUrls: List<String>)

    suspend fun getExploreCategories(sourceUrl: String): List<ExploreCategory>

    suspend fun searchBooks(sourceUrl: String, key: String, page: Int = 1): List<SourceBook>

    suspend fun exploreBooks(sourceUrl: String, url: String, page: Int = 1): List<SourceBook>

    suspend fun getOnlineBookDetails(book: SourceBook): SourceBook
    suspend fun isOnlineBookOnShelf(book: SourceBook): Boolean
    suspend fun readOnlineBook(book: SourceBook): Book
    /** 保存已有的书籍信息，首次阅读或刷新书架时再加载目录。 */
    suspend fun addOnlineBook(book: SourceBook): Book

    /** Verify the new edition and switch the visible shelf entry, retaining both editions' cached text. */
    suspend fun switchBookSource(current: Book, chapter: Chapter?, replacement: SourceBook): Book
}
