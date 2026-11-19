package com.compose.read

import com.compose.read.data.BookRepository
import com.compose.read.model.Book
import com.compose.read.model.Chapter
import com.compose.read.source.LegadoBookSource
import com.compose.read.source.SourceBook
import com.compose.read.ui.SourceSwitchViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
