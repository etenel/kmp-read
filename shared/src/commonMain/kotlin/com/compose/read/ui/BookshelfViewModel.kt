package com.compose.read.ui

import com.compose.read.data.BookRepository
import com.compose.read.model.Book
import kotlinx.coroutines.CoroutineScope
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
 * 订阅 [uiState] 即可获得最新状态；初始化时触发远端刷新，失败时通过 [errorMessage] 提示。
 */
class BookshelfViewModel(
    private val repository: BookRepository,
    private val scope: CoroutineScope,
) {
    private val _uiState = MutableStateFlow(BookshelfUiState(isLoading = true))
    val uiState: StateFlow<BookshelfUiState> = _uiState.asStateFlow()

    init {
        // 观察本地数据库，变更时自动推送新列表。
        scope.launch {
            repository.observeBooks().collect { books ->
                _uiState.value = _uiState.value.copy(books = books, isLoading = false)
            }
        }
        // 启动时从远端刷新。
        refresh()
    }

    /** 手动触发刷新，供重试/下拉使用；失败时更新 [errorMessage]。 */
    fun refresh() {
        _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
        scope.launch {
            val success = runCatching { repository.refresh() }.getOrDefault(false)
            _uiState.value = _uiState.value.copy(
                isLoading = false,
                errorMessage = if (success) null else "刷新失败，请检查网络后重试",
            )
        }
    }

    fun currentState(): BookshelfUiState = _uiState.value
}
