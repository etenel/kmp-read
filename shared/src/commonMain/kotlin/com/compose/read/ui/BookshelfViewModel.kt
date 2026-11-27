package com.compose.read.ui

import com.compose.read.data.BookRepository
import com.compose.read.model.Book
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 书架页面的 UI 状态。 */
data class BookshelfUiState(
    val books: List<Book> = emptyList(),
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
)

/**
 * 书架页面状态持有者。
 * 初始化时按书源刷新已入架书籍的目录，失败时保留离线书架。
 */
class BookshelfViewModel(
    private val repository: BookRepository,
    private val scope: CoroutineScope,
) {
    private val _uiState = MutableStateFlow(BookshelfUiState(isLoading = true))
    val uiState: StateFlow<BookshelfUiState> = _uiState.asStateFlow()
    private var refreshJob: Job? = null

    init {
        // 观察本地数据库，变更时自动推送新列表。
        scope.launch {
            repository.observeBooks().collect { books ->
                _uiState.value = _uiState.value.copy(books = books)
            }
        }
        // 无在线书籍时 refresh 不会发起任何网络请求。
        refresh()
    }

    /** 手动触发刷新，供重试/下拉使用；失败时更新 [errorMessage]。 */
    fun refresh() {
        if (refreshJob?.isActive == true) return
        _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
        refreshJob = scope.launch {
            try {
                val success = repository.refresh()
                _uiState.value = _uiState.value.copy(
                    errorMessage = if (success) null else "部分目录刷新失败，请检查网络和书源",
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = error.message ?: "目录刷新失败，请重试")
            } finally {
                _uiState.value = _uiState.value.copy(isLoading = false)
            }
        }
    }

    fun deleteBook(bookId: String) {
        scope.launch {
            _uiState.value = _uiState.value.copy(errorMessage = null)
            try {
                repository.deleteBook(bookId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                _uiState.value = _uiState.value.copy(errorMessage = error.message ?: "删除书籍失败，请重试")
            }
        }
    }

    fun currentState(): BookshelfUiState = _uiState.value
}
