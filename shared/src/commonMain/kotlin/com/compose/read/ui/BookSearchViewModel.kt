package com.compose.read.ui

import com.compose.read.data.BookRepository
import com.compose.read.source.LegadoBookSource
import com.compose.read.source.SourceBook
import com.compose.read.source.isObsoleteSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapMerge
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal fun List<LegadoBookSource>.searchableSources() =
    filter { !it.isObsoleteSource && it.searchUrl.isNotBlank() }

// Start the next source as soon as one finishes. Leave request capacity for opening a result.
@OptIn(ExperimentalCoroutinesApi::class)
internal fun BookRepository.searchAcrossSources(
    sources: List<LegadoBookSource>,
    query: String,
    timeoutMillis: Long,
): Flow<Pair<LegadoBookSource, List<SourceBook>?>> = sources.asFlow().flatMapMerge(concurrency = 4) { source ->
    flow {
        val books = try {
            withTimeoutOrNull(timeoutMillis) { searchBooks(source.bookSourceUrl, query) }
        } catch (_: CancellationException) {
            // A source can time out internally while the overall search is still active.
            currentCoroutineContext().ensureActive()
            null
        } catch (_: Exception) {
            null
        }
        emit(source to books)
    }
}

data class BookSearchGroup(val sourceUrl: String, val sourceName: String, val books: List<SourceBook>)

data class BookSearchState(
    val query: String = "",
    val groups: List<BookSearchGroup> = emptyList(),
    val searching: Boolean = false,
    val checked: Int = 0,
    val total: Int = 0,
    val failed: Int = 0,
    val error: String? = null,
) {
    val status: String? get() = when {
        error != null -> error
        query.isEmpty() -> null
        searching -> "正在搜索书源（$checked/$total）"
        total == 0 -> "没有可搜索的书源，请在「发现」中导入或启用书源"
        failed == total -> "所有书源搜索失败，请重试"
        groups.isEmpty() && failed == 0 -> "没有找到相关书籍"
        groups.isEmpty() -> "没有找到相关书籍，$failed 个书源搜索失败"
        failed > 0 -> "$failed 个书源搜索失败"
        else -> null
    }
}

class BookSearchViewModel(private val repository: BookRepository, private val scope: CoroutineScope) {
    private val state = MutableStateFlow(BookSearchState())
    val uiState = state.asStateFlow()
    private var searchJob: Job? = null

    fun search(input: String) {
        val query = input.trim()
        if (query.isEmpty()) return
        searchJob?.cancel()
        state.value = BookSearchState(query = query, searching = true)
        searchJob = scope.launch {
            try {
                val sources = repository.getBookSources().searchableSources()
                currentCoroutineContext().ensureActive()
                state.update { it.copy(total = sources.size) }
                repository.searchAcrossSources(sources, query, timeoutMillis = 30_000).collect { (source, books) ->
                    val group = books?.takeIf { it.isNotEmpty() }?.let {
                        BookSearchGroup(source.bookSourceUrl, source.bookSourceName, it.distinctBy(SourceBook::bookUrl))
                    }
                    state.update {
                        it.copy(checked = it.checked + 1, failed = it.failed + (if (books == null) 1 else 0),
                            groups = if (group == null) it.groups else it.groups + group)
                    }
                }
                state.update { it.copy(searching = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.update { it.copy(searching = false, error = e.message ?: "无法搜索书源") }
            }
        }
    }

    fun close() {
        searchJob?.cancel()
        state.value = BookSearchState()
    }
}
