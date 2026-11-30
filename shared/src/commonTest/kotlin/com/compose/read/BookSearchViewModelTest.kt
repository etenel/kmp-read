package com.compose.read

import com.compose.read.data.BookRepository
import com.compose.read.source.LegadoBookSource
import com.compose.read.source.SourceBook
import com.compose.read.ui.BookSearchViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class BookSearchViewModelTest {
    @Test
    fun givenMixedSources_whenSearching_thenPublishesEarlyAndKeepsEditionsSeparate() = runTest {
        val repository = object : BookRepository by FakeBookRepository() {
            override suspend fun getBookSources() = listOf("slow", "first", "broken", "second", "disabled", "browse").map {
                LegadoBookSource(it, it, enabled = it != "disabled", searchUrl = if (it == "browse") "" else "/search")
            }
            override suspend fun searchBooks(sourceUrl: String, key: String, page: Int): List<SourceBook> {
                assertEquals("书", key)
                when (sourceUrl) {
                    "slow" -> awaitCancellation()
                    "broken" -> error("连接失败")
                    "disabled", "browse" -> fail("无需搜索此书源")
                }
                val book = SourceBook(sourceUrl, "/book", key)
                return listOf(book, book)
            }
        }
        val model = BookSearchViewModel(repository, this)
        model.search(" 书 ")
        runCurrent()
        val partial = model.uiState.value
        assertTrue(partial.searching)
        assertEquals(3, partial.checked)
        assertEquals(4, partial.total)
        assertEquals(setOf("first", "second"), partial.groups.map { it.books.single().sourceUrl }.toSet())
        advanceUntilIdle()
        val finished = model.uiState.value
        assertFalse(finished.searching)
        assertEquals(4, finished.checked)
        assertEquals(2, finished.failed)
        assertEquals(partial.groups, finished.groups)
    }

    @Test
    fun givenActiveQuery_whenReplacedOrClosed_thenCancelsOutstandingSources() = runTest {
        val cancelled = mutableListOf<String>()
        val repository = object : BookRepository by FakeBookRepository() {
            override suspend fun getBookSources() = listOf("fast", "slow").map { LegadoBookSource(it, it, searchUrl = "/search") }
            override suspend fun searchBooks(sourceUrl: String, key: String, page: Int): List<SourceBook> {
                if (sourceUrl == "slow") {
                    try { awaitCancellation() } finally { cancelled += key }
                }
                return listOf(SourceBook(sourceUrl, "/book", key))
            }
        }
        val model = BookSearchViewModel(repository, this)
        model.search("旧词")
        runCurrent()
        model.search("新词")
        runCurrent()
        assertEquals(listOf("旧词"), cancelled)
        assertEquals("新词", model.uiState.value.groups.single().books.single().name)
        model.close()
        runCurrent()
        assertEquals(listOf("旧词", "新词"), cancelled)
        assertTrue(model.uiState.value.groups.isEmpty())
        assertFalse(model.uiState.value.searching)
    }
}
