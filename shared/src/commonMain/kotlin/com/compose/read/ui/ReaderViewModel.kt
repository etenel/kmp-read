package com.compose.read.ui

import com.compose.read.data.BookRepository
import com.compose.read.model.Book
import com.compose.read.model.Chapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 阅读页面状态；目录无需预先下载所有正文。 */
data class ReaderUiState(
    val book: Book? = null,
    val chapter: Chapter? = null,
    val chapterIndex: Int = 0,
    val chapterCount: Int = 0,
    val chapters: List<Chapter> = emptyList(),
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    val isLoading: Boolean = true,
    val errorMessage: String? = null,
    val anchor: Int = -1,
    val cachedChapterIds: Set<String>? = null,
)

class ReaderViewModel(
    private val repository: BookRepository,
    private val book: Book,
    private val scope: CoroutineScope,
    private val progressScope: CoroutineScope = scope,
) {
    private val _uiState = MutableStateFlow(ReaderUiState(book = book))
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()
    private var chapters: List<Chapter> = emptyList()
    private var currentIndex = 0
    private var loadJob: Job? = null
    private var catalogJob: Job? = null
    private var requestVersion = 0
    private var loadedChapter: Chapter? = null
    private val bodies = ReaderChapterLoader(repository, scope)
    private val progressLock = Mutex()
    private var positionJob: Job? = null
    private var position: com.compose.read.data.ReadingPosition? = null

    init {
        loadDirectory()
    }

    private fun loadDirectory() {
        val version = ++requestVersion
        loadJob?.cancel()
        _uiState.value = _uiState.value.copy(isLoading = true, errorMessage = null)
        loadJob = scope.launch {
            try {
                position = repository.readerValue("reader.position:${book.id}")?.let {
                    runCatching { kotlinx.serialization.json.Json.decodeFromString<com.compose.read.data.ReadingPosition>(it) }.getOrNull()
                }
                val loaded = repository.getChapters(book.id)
                if (version != requestVersion) return@launch
                chapters = loaded
                currentIndex = chapters.indexOfFirst { it.id == book.lastReadChapterId }.coerceAtLeast(0)
                if (chapters.isEmpty()) {
                    _uiState.value = buildState(isLoading = false, error = "暂无章节，请返回书架刷新目录")
                } else {
                    bodies.focus(chapters, currentIndex)
                    _uiState.value = buildState(isLoading = true)
                    loadCurrentChapter(version)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (version == requestVersion) {
                    _uiState.value = buildState(isLoading = false, error = error.message ?: "目录加载失败，请重试")
                }
            }
        }
    }

    private suspend fun loadCurrentChapter(version: Int) {
        val entry = chapters.getOrNull(currentIndex) ?: return
        val chapter = bodies.load(entry)
        if (version == requestVersion) showChapter(chapter)
    }

    private fun showChapter(chapter: Chapter) {
        loadedChapter = chapter
        _uiState.value = buildState(isLoading = false)
        bodies.preloadAhead(chapters, currentIndex)
        recordProgress(chapter.id)
    }

    private fun buildState(isLoading: Boolean, error: String? = null): ReaderUiState = ReaderUiState(
        book = book,
        chapter = loadedChapter ?: chapters.getOrNull(currentIndex),
        chapterIndex = currentIndex,
        chapterCount = chapters.size,
        chapters = chapters,
        hasPrevious = currentIndex > 0,
        hasNext = currentIndex < chapters.size - 1,
        isLoading = isLoading,
        errorMessage = error,
        anchor = position?.takeIf { it.chapterId == loadedChapter?.id }?.offset ?: -1,
        cachedChapterIds = _uiState.value.cachedChapterIds,
    )

    fun setCatalogOpen(open: Boolean) {
        if (!open) {
            catalogJob?.cancel()
            catalogJob = null
            _uiState.update { it.copy(cachedChapterIds = null) }
        } else if (catalogJob?.isActive != true) {
            catalogJob = scope.launch {
                repository.observeCachedChapterIds(book.id)
                    .catch { _uiState.update { it.copy(cachedChapterIds = null) } }
                    .collect { ids -> _uiState.update { it.copy(cachedChapterIds = ids) } }
            }
        }
    }

    fun currentState(): ReaderUiState = _uiState.value

    fun previous() {
        if (currentState().hasPrevious) jumpToChapter(currentIndex - 1)
    }

    fun next() {
        if (currentState().hasNext) jumpToChapter(currentIndex + 1)
    }

    fun jumpToChapter(index: Int) {
        if (chapters.isEmpty()) return
        val target = index.coerceIn(chapters.indices)
        if (target == currentIndex && currentState().errorMessage == null) return
        currentIndex = target
        loadSelectedChapter()
    }

    /** A scrolling reader may ask for the neighbor sooner than the background queue. */
    fun prepareAdjacent(fromId: String, direction: Int, complete: (Chapter?, String?) -> Unit) {
        val index = currentIndex + direction
        if ((direction != -1 && direction != 1) || currentState().chapter?.id != fromId ||
            currentState().isLoading || currentState().errorMessage != null || index !in chapters.indices) return
        val entry = chapters[index]
        bodies.cached(entry.id)?.let { complete(it, null); return }
        val version = requestVersion
        scope.launch {
            try {
                val chapter = bodies.load(entry)
                if (version == requestVersion && index in currentIndex - 1..currentIndex + 1) complete(chapter, null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (version == requestVersion && index in currentIndex - 1..currentIndex + 1) {
                    complete(null, error.message ?: "正文加载失败")
                }
            }
        }
    }

    fun showPreparedChapter(fromId: String, toId: String): Boolean {
        if (currentState().chapter?.id != fromId || currentState().isLoading || currentState().errorMessage != null) return false
        val index = listOf(currentIndex - 1, currentIndex + 1).firstOrNull {
            chapters.getOrNull(it)?.id == toId
        } ?: return false
        val chapter = bodies.cached(toId) ?: return false
        currentIndex = index
        bodies.focus(chapters, index)
        showChapter(chapter)
        return true
    }

    fun retry() {
        if (chapters.isEmpty()) loadDirectory() else loadSelectedChapter()
    }

    private fun loadSelectedChapter() {
        val version = ++requestVersion
        loadJob?.cancel()
        bodies.focus(chapters, currentIndex)
        val entry = chapters.getOrNull(currentIndex) ?: return
        loadedChapter = null
        bodies.cached(entry.id)?.let { showChapter(it); return }
        _uiState.value = buildState(isLoading = true)
        loadJob = scope.launch {
            try {
                loadCurrentChapter(version)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (version == requestVersion) {
                    _uiState.value = buildState(isLoading = false, error = error.message ?: "正文加载失败，请重试")
                }
            }
        }
    }

    fun recordPosition(chapterId: String, offset: Int) {
        if (currentState().chapter?.id != chapterId || currentState().isLoading) return
        val saved = com.compose.read.data.ReadingPosition(chapterId, offset.coerceAtLeast(0))
        position = saved
        positionJob?.cancel()
        positionJob = progressScope.launch {
            kotlinx.coroutines.delay(180)
            if (currentState().chapter?.id != chapterId) return@launch
            progressLock.withLock {
                repository.saveReadingProgress(book.id, chapterId)
                repository.saveReaderValue("reader.position:${book.id}", kotlinx.serialization.json.Json.encodeToString(com.compose.read.data.ReadingPosition.serializer(), saved))
            }
        }
    }

    fun saveProgress() {
        val state = currentState()
        if (state.isLoading || state.errorMessage != null) return
        val chapterId = state.chapter?.id ?: return
        recordProgress(chapterId)
    }

    private fun recordProgress(chapterId: String) {
        progressScope.launch {
            progressLock.withLock {
                try {
                    repository.saveReadingProgress(book.id, chapterId)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // A failed bookmark write must not replace a readable chapter.
                }
            }
        }
    }
}
