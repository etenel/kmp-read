package com.compose.read

import com.compose.read.data.BookRepository
import com.compose.read.model.Book
import com.compose.read.model.Chapter
import com.compose.read.source.LegadoBookSource
import com.compose.read.source.SourceBook
import com.compose.read.ui.SourceSwitchViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SourceSwitchViewModelTest {
    @Test
    fun givenMatchingBook_whenSearchFinishes_thenWaitsForExplicitSelection() = runTest {
        val current = Book("a", "书籍", "作者名", sourceUrl = "https://a.test")
        val alternative = SourceBook("https://b.test", "https://b.test/book", "《书籍》", "作者：作者名")
        var switches = 0
        val repository = object : BookRepository by FakeBookRepository() {
            override suspend fun getBookSources() = listOf(
                LegadoBookSource("https://a.test", "当前书源", searchUrl = "/search"),
                LegadoBookSource("https://b.test", "候选书源", searchUrl = "/search"),
                LegadoBookSource("https://c.test", "废弃书源", searchUrl = "/search"),
            )
            override suspend fun searchBooks(sourceUrl: String, key: String, page: Int): List<SourceBook> {
                assertEquals(alternative.sourceUrl, sourceUrl)
                return listOf(alternative.copy(author = "同名书作者"), alternative)
            }
            override suspend fun switchBookSource(current: Book, chapter: Chapter?, replacement: SourceBook): Book {
                switches++
                return current.copy(sourceUrl = replacement.sourceUrl)
            }
        }
        val model = SourceSwitchViewModel(repository, current, this)
        model.findSources()
        advanceUntilIdle()
        assertEquals(0, switches)
        assertEquals(1, model.uiState.value.total)
        val match = model.uiState.value.matches.single()
        assertEquals(alternative, match.book)
        var saved: Book? = null
        model.select(match, null) { saved = it }
        advanceUntilIdle()
        assertEquals(1, switches)
        assertEquals(alternative.sourceUrl, saved?.sourceUrl)
    }

    @Test
    fun givenSlowFirstSource_whenLaterMatchesArrive_thenCanPreviewAndSwitchImmediately() = runTest {
        val current = Book("id", "书籍", "作者", sourceUrl = "current")
        val sources = (1..9).map { LegadoBookSource("https://s$it.test", "书源$it", searchUrl = "/search") }
        var slowCancelled = false
        val repository = object : BookRepository by FakeBookRepository() {
            override suspend fun getBookSources() = sources
            override suspend fun searchBooks(sourceUrl: String, key: String, page: Int): List<SourceBook> {
                if (sourceUrl == sources.first().bookSourceUrl) {
                    try { awaitCancellation() } finally { slowCancelled = true }
                }
                return listOf(SourceBook(sourceUrl, "$sourceUrl/book", current.title, current.author))
            }
            override suspend fun previewSourceSwitch(current: Book, chapter: Chapter?, replacement: SourceBook) = "目录可用"
            override suspend fun switchBookSource(current: Book, chapter: Chapter?, replacement: SourceBook) =
                current.copy(sourceUrl = replacement.sourceUrl)
        }
        val model = SourceSwitchViewModel(repository, current, this)
        model.findSources()
        runCurrent()
        val partial = model.uiState.value
        assertTrue(partial.isSearching)
        assertEquals(8, partial.checked)
        val match = partial.matches.single { it.book.sourceUrl == sources.last().bookSourceUrl }
        var preview: String? = null
        model.preview(match, null) { preview = it }
        runCurrent()
        assertEquals("目录可用", preview)
        var opened: Book? = null
        model.select(match, null) { opened = it }
        runCurrent()
        assertEquals(match.book.sourceUrl, opened?.sourceUrl)
        assertTrue(slowCancelled)
    }

    @Test
    fun givenSwitchInProgress_whenFirstAttemptFails_thenKeepFindingSourcesUntilAnotherSucceeds() = runTest {
        val book = Book("id", "书籍", "作者", sourceUrl = "current")
        val duringSwitch = CompletableDeferred<Unit>()
        val afterFailure = CompletableDeferred<Unit>()
        val finishFirstSwitch = CompletableDeferred<Unit>()
        var lastSearchCancelled = false
        val repository = object : BookRepository by FakeBookRepository() {
            override suspend fun getBookSources() = listOf("first", "second", "third", "pending").map {
                LegadoBookSource(it, it, searchUrl = "/search")
            }
            override suspend fun searchBooks(sourceUrl: String, key: String, page: Int): List<SourceBook> {
                when (sourceUrl) {
                    "second" -> duringSwitch.await()
                    "third" -> afterFailure.await()
                    "pending" -> try { awaitCancellation() } finally { lastSearchCancelled = true }
                }
                return listOf(SourceBook(sourceUrl, "/book", book.title, book.author))
            }
            override suspend fun switchBookSource(current: Book, chapter: Chapter?, replacement: SourceBook): Book {
                if (replacement.sourceUrl == "first") {
                    finishFirstSwitch.await()
                    error("目录不可用")
                }
                return current.copy(sourceUrl = replacement.sourceUrl)
            }
        }
        val model = SourceSwitchViewModel(repository, book, this)
        var opened: Book? = null
        model.findSources()
        runCurrent()
        model.select(model.uiState.value.matches.single(), null) { opened = it }
        duringSwitch.complete(Unit)
        runCurrent()
        assertTrue(model.uiState.value.switching)
        assertTrue(model.uiState.value.isSearching)
        assertEquals(listOf("first", "second"), model.uiState.value.matches.map { it.sourceName })

        finishFirstSwitch.complete(Unit)
        runCurrent()
        assertEquals("目录不可用", model.uiState.value.error)
        assertFalse(model.uiState.value.switching)
        assertEquals(null, opened)
        afterFailure.complete(Unit)
        runCurrent()
        val retry = model.uiState.value.matches.single { it.sourceName == "third" }
        assertTrue(model.uiState.value.isSearching)
        assertFalse(lastSearchCancelled)

        model.select(retry, null) { opened = it }
        runCurrent()
        assertEquals("third", opened?.sourceUrl)
        assertFalse(model.uiState.value.isSearching)
        assertTrue(lastSearchCancelled)
    }
}
