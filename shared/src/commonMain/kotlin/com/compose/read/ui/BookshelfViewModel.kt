package com.compose.read.ui

import com.compose.read.data.BookRepository
import com.compose.read.model.Book

/** 书架页面的 UI 状态。 */
data class BookshelfUiState(
    val books: List<Book> = emptyList(),
    val isLoading: Boolean = false,
)

/**
 * 书架页面状态持有者。订阅 [onState] 即可获得最新状态。
 * 该实现不依赖协程/Flow，便于在 commonMain 中直接复用。
 */
class BookshelfViewModel(
    private val repository: BookRepository,
    private val onState: (BookshelfUiState) -> Unit = {},
) {
    private var state = BookshelfUiState(isLoading = true)
        set(value) {
            field = value
            onState(value)
        }

    init {
        state = BookshelfUiState(books = repository.getBooks(), isLoading = false)
    }

    fun currentState(): BookshelfUiState = state
}
