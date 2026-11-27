package com.compose.read

import com.compose.read.data.BookRepository
import com.compose.read.model.Chapter
import com.compose.read.ui.BookshelfViewModel
import com.compose.read.ui.ReaderViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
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
        val viewModel = BookshelfViewModel(repository(), backgroundScope)
        runCurrent()

        val state = viewModel.currentState()
        assertFalse(state.isLoading)
        assertEquals(2, state.books.size)
        assertEquals("Kotlin 实战", state.books.first().title)
    }

    @Test
    fun givenTwoBooks_whenDeletingOne_thenOnlyThatBookLeavesTheShelf() = runTest {
        val viewModel = BookshelfViewModel(repository(), backgroundScope)
        runCurrent()
        val (removed, kept) = viewModel.currentState().books

        viewModel.deleteBook(removed.id)
        runCurrent()

        assertEquals(listOf(kept), viewModel.currentState().books)
        assertEquals(null, viewModel.currentState().errorMessage)
    }

    @Test
    fun givenRefreshingBookshelf_whenCacheEmitsAndRefreshTapped_thenKeepsLoadingAndRunsOnce() = runTest {
        val completion = CompletableDeferred<Boolean>()
        var refreshCount = 0
        val repo = object : BookRepository by FakeBookRepository() {
            override suspend fun refresh(): Boolean {
                refreshCount++
                return completion.await()
            }
        }
        val viewModel = BookshelfViewModel(repo, backgroundScope)
        runCurrent()
        assertTrue(viewModel.currentState().isLoading)
        assertEquals(2, viewModel.currentState().books.size)
        viewModel.refresh()
        runCurrent()
        assertEquals(1, refreshCount)

        completion.complete(true)
        runCurrent()
        assertFalse(viewModel.currentState().isLoading)
    }

    @Test
    fun givenCancelledBookshelfRefresh_whenCancelled_thenNoNetworkFailureMessage() = runTest {
        val repo = object : BookRepository by FakeBookRepository() {
            override suspend fun refresh(): Boolean = throw CancellationException("cancelled")
        }
        val viewModel = BookshelfViewModel(repo, backgroundScope)
        runCurrent()
        assertEquals(null, viewModel.currentState().errorMessage)
        assertFalse(viewModel.currentState().isLoading)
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

    @Test
    fun givenUncachedNeighbor_whenPreparingAndThenCrossingBoundary_thenOnlyVisibleChapterSavesProgress() = runTest {
        val base = FakeBookRepository()
        val response = CompletableDeferred<Chapter?>()
        val repo = object : BookRepository by base {
            override suspend fun getChapters(bookId: String): List<Chapter> =
                base.getChapters(bookId).map { it.copy(content = "") }
            override suspend fun getChapter(chapterId: String): Chapter? =
                if (chapterId == "book-2:1") response.await() else base.getChapter(chapterId)
        }
        val book = FakeBookRepository.sampleBooks()[1]
        val reader = ReaderViewModel(repo, book, this)
        runCurrent()
        var ready: Chapter? = null
        reader.prepareAdjacent("book-2:0", 1) { chapter, _ -> ready = chapter }
        runCurrent()
        assertFalse(reader.showPreparedChapter("book-2:0", "book-2:1"))
        response.complete(base.getChapter("book-2:1")?.copy(content = "第二章正文"))
        runCurrent()
        assertEquals("第二章正文", ready?.content)
        assertEquals("book-2:0", base.getBooks()[1].lastReadChapterId)
        assertTrue(reader.showPreparedChapter("book-2:0", "book-2:1"))
        runCurrent()
        assertEquals("第二章正文", reader.currentState().chapter?.content)
        assertFalse(reader.currentState().isLoading)
        assertEquals("book-2:1", base.getBooks()[1].lastReadChapterId)
        assertTrue(reader.showPreparedChapter("book-2:1", "book-2:0"))
        runCurrent()
        assertEquals("book-2:0", base.getBooks()[1].lastReadChapterId)
    }

    @Test
    fun givenAdjacentRequestFails_whenPreparing_thenCurrentChapterStaysReadable() = runTest {
        val base = FakeBookRepository()
        val repo = object : BookRepository by base {
            override suspend fun getChapters(bookId: String): List<Chapter> =
                base.getChapters(bookId).map { it.copy(content = "") }
            override suspend fun getChapter(chapterId: String): Chapter? =
                if (chapterId == "book-2:1") error("网站暂时不可用") else base.getChapter(chapterId)
        }
        val reader = ReaderViewModel(repo, FakeBookRepository.sampleBooks()[1], this)
        runCurrent()
        var failure: String? = null
        reader.prepareAdjacent("book-2:0", 1) { _, error -> failure = error }
        runCurrent()
        assertEquals("网站暂时不可用", failure)
        assertEquals("book-2:0", reader.currentState().chapter?.id)
        assertEquals(null, reader.currentState().errorMessage)
        assertFalse(reader.currentState().isLoading)
    }

    @Test
    fun givenUncachedChapter_whenOpenReader_thenLoadsBodyFromRepository() = runTest {
        val base = FakeBookRepository()
        val repo = object : BookRepository by base {
            override suspend fun getChapters(bookId: String): List<Chapter> =
                base.getChapters(bookId).map { it.copy(content = "") }
            override suspend fun getChapter(chapterId: String): Chapter? =
                base.getChapter(chapterId)?.copy(content = "下载的正文")
        }
        val viewModel = ReaderViewModel(repo, FakeBookRepository.sampleBooks()[1], this)
        advanceUntilIdle()

        assertEquals("下载的正文", viewModel.currentState().chapter?.content)
        assertFalse(viewModel.currentState().isLoading)
    }

    @Test
    fun givenFailedBodyRequest_whenRetry_thenShowsBodyAndSavesProgress() = runTest {
        val base = FakeBookRepository()
        var fail = true
        val repo = object : BookRepository by base {
            override suspend fun getChapter(chapterId: String): Chapter? {
                if (fail) error("网站暂时不可用")
                return base.getChapter(chapterId)
            }
        }
        val viewModel = ReaderViewModel(repo, FakeBookRepository.sampleBooks()[1], this)
        advanceUntilIdle()
        assertEquals("网站暂时不可用", viewModel.currentState().errorMessage)
        assertFalse(viewModel.currentState().isLoading)
        assertEquals(null, base.getBooks()[1].lastReadChapterId)

        fail = false
        viewModel.retry()
        advanceUntilIdle()

        assertEquals(null, viewModel.currentState().errorMessage)
        assertEquals("内容", viewModel.currentState().chapter?.content)
        assertEquals("book-2:0", base.getBooks()[1].lastReadChapterId)
    }

    @Test
    fun givenSlowPreviousRequest_whenJumpAgain_thenLateResultDoesNotOverwriteSelection() = runTest {
        val base = FakeBookRepository()
        val repo = object : BookRepository by base {
            override suspend fun getChapter(chapterId: String): Chapter? {
                if (chapterId == "book-2:1") withContext(NonCancellable) { delay(100) }
                return base.getChapter(chapterId)
            }
        }
        val viewModel = ReaderViewModel(repo, FakeBookRepository.sampleBooks()[1], this)
        advanceUntilIdle()
        viewModel.jumpToChapter(1)
        runCurrent()
        viewModel.jumpToChapter(2)
        advanceUntilIdle()

        assertEquals("book-2:2", viewModel.currentState().chapter?.id)
        assertEquals("book-2:2", base.getBooks()[1].lastReadChapterId)
        assertFalse(viewModel.currentState().isLoading)
    }
}
