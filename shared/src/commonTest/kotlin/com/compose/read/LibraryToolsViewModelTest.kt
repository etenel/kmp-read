package com.compose.read

import com.compose.read.data.BookRepository
import com.compose.read.data.DownloadProgress
import com.compose.read.ui.LibraryToolsViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryToolsViewModelTest {
    @Test
    fun givenPausedDownload_whenImmediatelyResuming_thenOldJobDoesNotClearRunningState() = runTest {
        val saved = mutableMapOf<String, String>()
        val finish = CompletableDeferred<Unit>()
        var starts = 0
        val repository = object : BookRepository by FakeBookRepository() {
            override suspend fun readerValue(key: String) = saved[key]
            override suspend fun saveReaderValue(key: String, value: String) { saved[key] = value }
            override suspend fun downloadBook(bookId: String, onProgress: (DownloadProgress) -> Unit) {
                starts++
                finish.await()
                onProgress(DownloadProgress(2, 2, 0))
            }
        }
        val model = LibraryToolsViewModel(repository, backgroundScope)
        // Enqueue while the persisted queue is still loading.
        model.enqueue("book-1")
        runCurrent()
        assertTrue(model.uiState.value.downloading)
        model.pause()
        model.resume()
        runCurrent()
        assertEquals(2, starts)
        assertTrue(model.uiState.value.downloading)
        assertEquals(listOf("book-1"), model.uiState.value.queued)
        finish.complete(Unit)
        runCurrent()
        assertFalse(model.uiState.value.downloading)
        assertTrue(model.uiState.value.queued.isEmpty())
        assertEquals("[]", saved["reader.downloadQueue"])
    }

    @Test
    fun givenPartialFailure_whenResuming_thenKeepsBookQueuedUntilAllChaptersSucceed() = runTest {
        var attempts = 0
        val repository = object : BookRepository by FakeBookRepository() {
            override suspend fun downloadBook(bookId: String, onProgress: (DownloadProgress) -> Unit) {
                attempts++
                onProgress(if (attempts == 1) DownloadProgress(1, 2, 1) else DownloadProgress(2, 2, 0))
            }
        }
        val model = LibraryToolsViewModel(repository, backgroundScope)
        model.enqueue("book-1")
        runCurrent()
        assertEquals(listOf("book-1"), model.uiState.value.queued)
        assertFalse(model.uiState.value.downloading)
        assertTrue(model.uiState.value.message.contains("下载失败"))
        model.resume()
        runCurrent()
        assertTrue(model.uiState.value.queued.isEmpty())
        assertFalse(model.uiState.value.downloading)
    }
}
