package com.compose.read

import com.compose.read.data.BookRepository
import com.compose.read.model.Book
import com.compose.read.model.Chapter
import com.compose.read.ui.ReaderViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ReaderPrefetchTest {
    @Test
    fun givenSavedPosition_whenOpenAndTurn_thenPreloadsExactlyThreeAndExtendsWindow() = runTest {
        val repo = Fixture(lastReadIndex = 3)
        val reader = ReaderViewModel(repo, repo.book, this)
        runCurrent()

        assertEquals(listOf(3, 4, 5, 6), repo.loads)
        assertEquals(listOf(3), repo.progress)
        assertEquals(3, reader.currentState().chapterIndex)

        reader.next()
        assertEquals("正文4", reader.currentState().chapter?.content)
        assertFalse(reader.currentState().isLoading)
        runCurrent()
        assertEquals(listOf(3, 4, 5, 6, 7), repo.loads)
        assertEquals(listOf(3, 4), repo.progress)
    }

    @Test
    fun givenNeighborStillDownloading_whenTurn_thenSharesRequestAndExtendsWindow() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repo = Fixture { if (it == 1) gate.await() }
        val reader = ReaderViewModel(repo, repo.book, this)
        runCurrent()
        assertEquals(listOf(0, 1), repo.loads)

        reader.next()
        runCurrent()
        assertTrue(reader.currentState().isLoading)
        assertEquals(1, repo.loads.count { it == 1 })

        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf(0, 1, 2, 3, 4), repo.loads)
        assertEquals(listOf(0, 1), repo.progress)
        assertEquals("正文1", reader.currentState().chapter?.content)
    }

    @Test
    fun givenActivePreload_whenJumpFar_thenCancelsObsoleteWorkAndStopsAtEnd() = runTest {
        val gate = CompletableDeferred<Unit>()
        var cancelled = false
        val repo = Fixture {
            if (it == 1) try {
                gate.await()
            } catch (error: CancellationException) {
                cancelled = true
                throw error
            }
        }
        val reader = ReaderViewModel(repo, repo.book, this)
        runCurrent()
        reader.jumpToChapter(7)
        runCurrent()

        assertTrue(cancelled)
        assertEquals(listOf(0, 1, 7, 8), repo.loads)
        assertEquals(listOf(0, 7), repo.progress)
        assertEquals("正文7", reader.currentState().chapter?.content)
    }

    @Test
    fun givenFailedBackgroundLoad_whenReadingThenOpeningIt_thenRetriesWithoutChangingOtherChapters() = runTest {
        var failOnce = true
        val repo = Fixture {
            if (it == 1 && failOnce) {
                failOnce = false
                error("预加载失败")
            }
        }
        val reader = ReaderViewModel(repo, repo.book, this)
        runCurrent()
        assertEquals(listOf(0, 1, 2, 3), repo.loads)
        assertEquals(null, reader.currentState().errorMessage)
        assertEquals(listOf(0), repo.progress)

        reader.next()
        runCurrent()
        assertEquals(listOf(0, 1, 2, 3, 1, 4), repo.loads)
        assertEquals("正文1", reader.currentState().chapter?.content)
        assertEquals(listOf(0, 1), repo.progress)
    }

    private class Fixture(
        lastReadIndex: Int? = null,
        private val onLoad: suspend (Int) -> Unit = {},
    ) : BookRepository by FakeBookRepository() {
        val book = Book(id = "long-book", title = "长篇", author = "", lastReadChapterId = lastReadIndex?.toString())
        val loads = mutableListOf<Int>()
        val progress = mutableListOf<Int>()
        private val directory = List(9) { index ->
            Chapter(index.toString(), book.id, index, "第${index}章", "")
        }

        override suspend fun getChapters(bookId: String): List<Chapter> = directory

        override suspend fun getChapter(chapterId: String): Chapter? {
            val index = chapterId.toInt()
            loads.add(index)
            onLoad(index)
            return directory.getOrNull(index)?.copy(content = "正文$index")
        }

        override suspend fun saveReadingProgress(bookId: String, chapterId: String) {
            progress.add(chapterId.toInt())
        }
    }
}
