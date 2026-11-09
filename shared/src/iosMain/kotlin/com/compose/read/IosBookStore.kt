package com.compose.read

import com.compose.read.data.BookRepository
import com.compose.read.data.OfflineFirstBookRepository
import com.compose.read.db.createDatabaseDriver
import com.compose.read.imports.TxtBookParser
import com.compose.read.model.Book
import com.compose.read.model.Chapter
import com.compose.read.network.BookApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 面向 iOS 的阅读器状态封装。
 *
 * Android 端直接使用 Compose ViewModel（CoroutineScope + StateFlow），但 Swift 中
 * 手动收集 Flow、构造 CoroutineScope 较为繁琐。本类把协程调度与 Flow 收集都收敛到
 * Kotlin 侧，通过回调闭包向 Swift 推送书架/章节数据，供 SwiftUI 驱动 UI。
 *
 * 使用方式（Swift）：
 *   let store = IosBookStore()
 *   store.onBooksChanged = { books in ... }
 *   store.onChaptersLoaded = { bookId, chapters in ... }
 *   store.refreshBooks()
 */
class IosBookStore(
    private val repository: BookRepository,
) {
    // 无参便捷构造：Swift 中直接 IosBookStore() 即可。
    // 注意：Kotlin/Native 不会为默认参数生成 ObjC 重载，因此必须显式提供无参构造。
    constructor() : this(
        OfflineFirstBookRepository(
            api = BookApi(),
            driver = createDatabaseDriver(),
        ),
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // ---- 书架回调 ----

    /** 书籍列表变化（初始加载 + 数据库变更）。 */
    var onBooksChanged: ((List<Book>) -> Unit)? = null

    /** 加载/刷新失败时回调错误信息。 */
    var onBooksError: ((String) -> Unit)? = null

    /** 是否处于加载中。 */
    var onLoadingChanged: ((Boolean) -> Unit)? = null

    // ---- 阅读回调 ----

    /** 指定书籍的章节已加载完成。 */
    var onChaptersLoaded: ((String, List<Chapter>) -> Unit)? = null

    /** 指定章节内容已加载完成（未找到时返回 null）。 */
    var onChapterLoaded: ((String, Chapter?) -> Unit)? = null

    init {
        scope.launch {
            repository.observeBooks().collect { books ->
                onBooksChanged?.invoke(books)
            }
        }
        // 启动时从远端刷新一次；失败时通过 onBooksError 提示，本地缓存仍可用。
        refreshBooks()
    }

    /** 释放协程作用域，避免泄漏。 */
    fun close() {
        scope.cancel()
    }

    /** 从远端刷新书籍与章节；成功返回 true，失败返回 false。 */
    fun refreshBooks() {
        onLoadingChanged?.invoke(true)
        scope.launch {
            val success = runCatching { repository.refresh() }.getOrDefault(false)
            onLoadingChanged?.invoke(false)
            if (!success) {
                onBooksError?.invoke("刷新失败，请检查网络后重试")
            }
        }
    }

    /** 加载指定书籍的章节列表。 */
    fun loadChapters(bookId: String) {
        scope.launch {
            val chapters = repository.getChapters(bookId)
            onChaptersLoaded?.invoke(bookId, chapters)
        }
    }

    /** 加载指定章节的正文。 */
    fun loadChapter(bookId: String, chapterId: String) {
        scope.launch {
            val chapter = repository.getChapter(chapterId)
            onChapterLoaded?.invoke(bookId, chapter)
        }
    }

    /** 保存阅读进度。 */
    fun saveProgress(bookId: String, chapterId: String) {
        scope.launch {
            repository.saveReadingProgress(bookId, chapterId)
        }
    }

    /** 导入本地 txt 书籍：解析内容并写入数据库（source = LOCAL）。 */
    fun importTxt(content: String, fileName: String) {
        scope.launch {
            val parsed = TxtBookParser().parse(content, fileName)
            repository.addLocalBook(parsed.book, parsed.chapters)
        }
    }
}
