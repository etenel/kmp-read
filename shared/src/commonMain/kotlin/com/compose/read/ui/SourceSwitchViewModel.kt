package com.compose.read.ui

import com.compose.read.data.BookRepository
import com.compose.read.model.Book
import com.compose.read.model.Chapter
import com.compose.read.source.SourceBook
import com.compose.read.source.matches
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SourceMatch(val sourceName: String, val book: SourceBook)

data class SourceSwitchState(
    val currentSourceName: String = "",
    val matches: List<SourceMatch> = emptyList(),
    val isSearching: Boolean = false,
    val switching: Boolean = false,
    val checked: Int = 0,
    val total: Int = 0,
    val error: String? = null,
)

class SourceSwitchViewModel(
    private val repository: BookRepository,
    private val book: Book,
    private val scope: CoroutineScope,
) {
    private val state = MutableStateFlow(SourceSwitchState())
    val uiState = state.asStateFlow()
    private var search: Job? = null
    private var switch: Job? = null

    fun findSources() {
        if (switch?.isActive == true) return
        search?.cancel()
        state.value = SourceSwitchState(isSearching = true)
        search = scope.launch {
            try {
                val all = repository.getBookSources()
                currentCoroutineContext().ensureActive()
                val sources = all.searchableSources().filter { it.bookSourceUrl != book.sourceUrl }
                state.update { it.copy(currentSourceName = all.firstOrNull { it.bookSourceUrl == book.sourceUrl }?.bookSourceName
                    ?: book.sourceUrl.orEmpty(), total = sources.size) }
                repository.searchAcrossSources(sources, book.title, timeoutMillis = 6_000).collect { (source, candidates) ->
                    val match = candidates?.firstOrNull { book.matches(it) }
                    state.update {
                        it.copy(checked = it.checked + 1,
                            matches = if (match == null) it.matches else it.matches + SourceMatch(source.bookSourceName, match))
                    }
                }
                state.update { it.copy(isSearching = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.update { it.copy(isSearching = false, error = e.message ?: "无法查找其他书源") }
            }
        }
    }

    fun preview(match: SourceMatch, chapter: Chapter?, complete: (String?) -> Unit) {
        if (state.value.switching) return
        state.update { it.copy(switching = true, error = null) }
        switch = scope.launch {
            try { complete(repository.previewSourceSwitch(book, chapter, match.book)) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { state.update { it.copy(error = e.message ?: "目录验证失败") }; complete(null) }
            finally { state.update { it.copy(switching = false) } }
        }
    }

    fun select(match: SourceMatch, chapter: Chapter?, onSwitched: (Book) -> Unit) {
        if (switch?.isActive == true || match !in state.value.matches) return
        state.update { it.copy(switching = true, error = null) }
        switch = scope.launch {
            try {
                val replacement = repository.switchBookSource(book, chapter, match.book)
                search?.cancel()
                state.update { it.copy(isSearching = false) }
                onSwitched(replacement)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.update { it.copy(error = e.message ?: "换源失败，请重试") }
            } finally {
                state.update { it.copy(switching = false) }
            }
        }
    }

    fun close() { search?.cancel(); switch?.cancel() }
}
