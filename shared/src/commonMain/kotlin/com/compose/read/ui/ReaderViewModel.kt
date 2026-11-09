package com.compose.read.ui

import com.compose.read.data.BookRepository
import com.compose.read.model.Book
import com.compose.read.model.Chapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 阅读页面的 UI 状态。 */
data class ReaderUiState(
    val book: Book? = null,
    val chapter: Chapter? = null,
    val chapterIndex: Int = 0,
    val chapterCount: Int = 0,
    val chapters: List<Chapter> = emptyList(),
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    val isLoading: Boolean = true,
)

/**
 * 阅读页面状态持有者，负责加载章节与切换上/下一章。
 */
class ReaderViewModel(
    private val repository: BookRepository,
    private val book: Book,
    private val scope: CoroutineScope,
) {
    private val _uiState = MutableStateFlow(ReaderUiState(book = book, isLoading = true))
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    private val chapters = mutableListOf<Chapter>()
    private var currentIndex = 0

    init {
        scope.launch {
            val loaded = repository.getChapters(book.id)
            chapters.addAll(loaded)
            // 优先从上次阅读进度恢复章节，否则回到第一章。
            val startIndex = chapters.indexOfFirst { it.id == book.lastReadChapterId }
                .let { if (it < 0) 0 else it }
            _uiState.value = buildState(startIndex)
        }
    }

    private fun buildState(index: Int): ReaderUiState {
        val safeIndex = index.coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
        currentIndex = safeIndex
        return ReaderUiState(
            book = book,
            chapter = chapters.getOrNull(safeIndex),
            chapterIndex = safeIndex,
            chapterCount = chapters.size,
            chapters = chapters,
            hasPrevious = safeIndex > 0,
            hasNext = safeIndex < chapters.size - 1,
            isLoading = false,
        )
    }

    fun currentState(): ReaderUiState = _uiState.value

    fun previous() {
        if (currentState().hasPrevious) jumpToChapter(currentIndex - 1)
    }

    fun next() {
        if (currentState().hasNext) jumpToChapter(currentIndex + 1)
    }

    /** 跳转到指定章节（供目录/上下章使用）并持久化阅读进度。 */
    fun jumpToChapter(index: Int) {
        if (index == currentIndex) return
        val newState = buildState(index)
        _uiState.value = newState
        saveProgress()
    }

    /** 记录阅读进度到仓库。 */
    fun saveProgress() {
        val chapterId = currentState().chapter?.id ?: return
        scope.launch { repository.saveReadingProgress(book.id, chapterId) }
    }
}
