package com.compose.read

import com.compose.read.data.BookRepository
import com.compose.read.ui.BookshelfViewModel
import com.compose.read.ui.ReaderViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelTest {

    private fun repository(): BookRepository = FakeBookRepository()

    @Test
    fun givenRepository_whenCreateBookshelfViewModel_thenStateContainsAllBooks() = runTest {
        val viewModel = BookshelfViewModel(repository(), this)
        advanceUntilIdle()

        val state = viewModel.currentState()
        assertFalse(state.isLoading)
        assertEquals(2, state.books.size)
        assertEquals("Kotlin 实战", state.books.first().title)
    }

    @Test
    fun givenBookWithProgress_whenCreateReaderViewModel_thenOpensLastReadChapter() = runTest {
        val book = FakeBookRepository.sampleBooks().first()
        val viewModel = ReaderViewModel(repository(), book, this)
        advanceUntilIdle()

        val state = viewModel.currentState()
        assertEquals("book-1:1", state.chapter?.id)
        assertTrue(state.hasPrevious)
        assertTrue(state.hasNext)
    }

    @Test
    fun givenReaderAtFirstChapter_whenPrevious_thenStateUnchanged() = runTest {
        val book = FakeBookRepository.sampleBooks()[1] // book-2 无进度，从第一章开始
        val viewModel = ReaderViewModel(repository(), book, this)
        advanceUntilIdle()
        val beforeId = viewModel.currentState().chapter?.id

        viewModel.previous()

        assertEquals(beforeId, viewModel.currentState().chapter?.id)
        assertFalse(viewModel.currentState().hasPrevious)
    }

    @Test
    fun givenReaderAtFirstChapter_whenNext_thenMovesToSecondChapter() = runTest {
        val book = FakeBookRepository.sampleBooks()[1]
        val viewModel = ReaderViewModel(repository(), book, this)
        advanceUntilIdle()

        viewModel.next()

        val state = viewModel.currentState()
        assertEquals("book-2:1", state.chapter?.id)
        assertTrue(state.hasPrevious)
    }

    @Test
    fun givenReaderAtLastChapter_whenNext_thenStateUnchanged() = runTest {
        val book = FakeBookRepository.sampleBooks()[1]
        val viewModel = ReaderViewModel(repository(), book, this)
        advanceUntilIdle()

        while (viewModel.currentState().hasNext) {
            viewModel.next()
        }
        val lastChapterId = viewModel.currentState().chapter?.id

        viewModel.next()

        assertEquals(lastChapterId, viewModel.currentState().chapter?.id)
        assertFalse(viewModel.currentState().hasNext)
    }

    @Test
    fun givenReader_whenNavigateNext_thenProgressIsSaved() = runTest {
        val repo = repository()
        val book = FakeBookRepository.sampleBooks()[1] // 无初始进度
        val viewModel = ReaderViewModel(repo, book, this)
        advanceUntilIdle()

        viewModel.next()
        advanceUntilIdle() // 让异步的进度保存协程执行完毕

        // 切到第二章后，仓库应已把进度写入该书。
        val updated = repo.getBooks().first { it.id == book.id }
        assertEquals("book-2:1", updated.lastReadChapterId)
    }
}
