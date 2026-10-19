package com.compose.read

import com.compose.read.data.InMemoryBookRepository
import com.compose.read.ui.BookshelfViewModel
import com.compose.read.ui.ReaderViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ViewModelTest {

    private val repository = InMemoryBookRepository()

    @Test
    fun givenRepository_whenCreateBookshelfViewModel_thenStateContainsAllBooks() {
        val viewModel = BookshelfViewModel(repository)

        val state = viewModel.currentState()

        assertFalse(state.isLoading)
        assertEquals(3, state.books.size)
        assertNotNull(state.books.first().title)
    }

    @Test
    fun givenBookWithProgress_whenCreateReaderViewModel_thenOpensLastReadChapter() {
        val viewModel = ReaderViewModel(repository, "book-1")

        val state = viewModel.currentState()

        assertEquals("book-1:0", state.chapter?.id)
        assertFalse(state.hasPrevious)
        assertTrue(state.hasNext)
    }

    @Test
    fun givenReaderAtFirstChapter_whenPrevious_thenStateUnchanged() {
        val viewModel = ReaderViewModel(repository, "book-1")
        val before = viewModel.currentState()

        viewModel.previous()

        assertEquals(before.chapter?.id, viewModel.currentState().chapter?.id)
    }

    @Test
    fun givenReaderAtFirstChapter_whenNext_thenMovesToSecondChapter() {
        val viewModel = ReaderViewModel(repository, "book-1")

        viewModel.next()

        val state = viewModel.currentState()
        assertEquals("book-1:1", state.chapter?.id)
        assertTrue(state.hasPrevious)
    }

    @Test
    fun givenReaderAtLastChapter_whenNext_thenStateUnchanged() {
        val viewModel = ReaderViewModel(repository, "book-1")
        while (viewModel.currentState().hasNext) {
            viewModel.next()
        }
        val lastChapterId = viewModel.currentState().chapter?.id

        viewModel.next()

        assertEquals(lastChapterId, viewModel.currentState().chapter?.id)
        assertFalse(viewModel.currentState().hasNext)
    }
}
