package com.compose.read.ui

import com.compose.read.data.BookRepository
import com.compose.read.model.Book
import com.compose.read.model.Chapter

/** 阅读页面的 UI 状态。 */
data class ReaderUiState(
    val book: Book? = null,
    val chapter: Chapter? = null,
    val chapterIndex: Int = 0,
    val chapterCount: Int = 0,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
) {
    val isLoading: Boolean get() = book == null || chapter == null
}

/**
 * 阅读页面状态持有者，负责加载章节与切换上/下一章。
 */
class ReaderViewModel(
    private val repository: BookRepository,
    bookId: String,
    private val onState: (ReaderUiState) -> Unit = {},
) {
    private val chapters = repository.getChapters(bookId)

    private var state: ReaderUiState = ReaderUiState(
        book = repository.getBook(bookId),
        chapterCount = chapters.size,
    )
        set(value) {
            field = value
            onState(value)
        }

    init {
        val startIndex = resolveStartIndex()
        state = buildState(startIndex)
    }

    /** 优先从上次阅读进度恢复章节，否则回到第一章。 */
    private fun resolveStartIndex(): Int {
        val lastId = state.book?.lastReadChapterId ?: return 0
        return chapters.indexOfFirst { it.id == lastId }.coerceAtLeast(0)
    }

    private fun buildState(index: Int): ReaderUiState {
        val safeIndex = index.coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
        return ReaderUiState(
            book = state.book,
            chapter = chapters.getOrNull(safeIndex),
            chapterIndex = safeIndex,
            chapterCount = chapters.size,
            hasPrevious = safeIndex > 0,
            hasNext = safeIndex < chapters.size - 1,
        )
    }

    fun currentState(): ReaderUiState = state

    fun previous() {
        if (state.hasPrevious) state = buildState(state.chapterIndex - 1)
    }

    fun next() {
        if (state.hasNext) state = buildState(state.chapterIndex + 1)
    }

    /** 记录阅读进度到仓库。 */
    fun saveProgress() {
        val bookId = state.book?.id ?: return
        val chapterId = state.chapter?.id ?: return
        state = state.copy(book = repository.saveReadingProgress(bookId, chapterId))
    }
}
