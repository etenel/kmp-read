package com.compose.read

import com.compose.read.data.BookRepository
import com.compose.read.data.OfflineFirstBookRepository
import com.compose.read.db.createDatabaseDriver
import com.compose.read.model.Book
import com.compose.read.model.Chapter
import com.compose.read.source.ExploreCategory
import com.compose.read.source.SourceBook
import com.compose.read.source.SourceEditorDraft
import com.compose.read.ui.ReaderUiState
import com.compose.read.ui.ReaderViewModel
import com.compose.read.ui.SourceBrowserUiState
import com.compose.read.ui.SourceBrowserViewModel
import com.compose.read.ui.SourceMatch
import com.compose.read.ui.SourceSwitchState
import com.compose.read.ui.SourceSwitchViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** 将共享层的协程和状态转换成 Swift 可直接使用的回调。 */
class IosBookStore(private val repository: BookRepository) {
    constructor() : this(OfflineFirstBookRepository(driver = createDatabaseDriver()))

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var refreshJob: Job? = null
    private var readerScope: CoroutineScope? = null
    private var reader: ReaderViewModel? = null
    private var sourceSwitch: SourceSwitchViewModel? = null
    private var switchObserver: Job? = null
    private val sourceBrowser = SourceBrowserViewModel(repository, scope)
    var onBooksChanged: ((List<Book>) -> Unit)? = null
    var onBooksError: ((String) -> Unit)? = null
    var onLoadingChanged: ((Boolean) -> Unit)? = null
    var onReaderStateChanged: ((ReaderUiState) -> Unit)? = null
    var onSourceStateChanged: ((SourceBrowserUiState) -> Unit)? = null
    var onBookOpened: ((Book) -> Unit)? = null

    /** Swift 安装回调后调用，确保首次状态不丢失。 */
    fun start() {
        if (started) return
        started = true
        scope.launch { repository.observeBooks().collect { onBooksChanged?.invoke(it) } }
        scope.launch { sourceBrowser.uiState.collect { onSourceStateChanged?.invoke(it) } }
        refreshBooks()
    }
    private var started = false

    fun close() { scope.cancel() }

    fun refreshBooks(onFinished: (() -> Unit)? = null) {
        refreshJob?.takeIf { it.isActive }?.let { active ->
            if (onFinished != null) active.invokeOnCompletion { onFinished() }
            return
        }
        onLoadingChanged?.invoke(true)
        refreshJob = scope.launch {
            try {
                if (!repository.refresh()) onBooksError?.invoke("部分目录刷新失败，已保留本地缓存")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onBooksError?.invoke(e.message ?: "刷新失败")
            } finally {
                onLoadingChanged?.invoke(false)
            }
        }
        if (onFinished != null) refreshJob?.invokeOnCompletion { onFinished() }
    }

    fun openReader(book: Book): ReaderUiState {
        closeReader()
        val sessionScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
        val model = ReaderViewModel(repository, book, sessionScope, progressScope = scope)
        readerScope = sessionScope
        reader = model
        sessionScope.launch { model.uiState.collect { onReaderStateChanged?.invoke(it) } }
        return model.currentState()
    }

    fun closeReader() {
        readerScope?.cancel()
        readerScope = null
        reader = null
    }

    fun jumpReaderChapter(index: Int): ReaderUiState? =
        reader?.let { it.jumpToChapter(index); it.currentState() }

    fun retryReaderChapter(): ReaderUiState? =
        reader?.let { it.retry(); it.currentState() }

    fun prepareReaderAdjacent(fromId: String, direction: Int, complete: (Chapter?, String?) -> Unit) {
        reader?.prepareAdjacent(fromId, direction, complete)
    }

    fun showReaderPreparedChapter(fromId: String, toId: String): ReaderUiState? =
        reader?.takeIf { it.showPreparedChapter(fromId, toId) }?.currentState()

    fun importTxt(content: String, fileName: String) {
        importTxtFile(content, fileName) { _, error -> if (error != null) onBooksError?.invoke(error) }
    }

    fun importTxtFile(content: String, fileName: String, completion: (Boolean, String?) -> Unit) {
        scope.launch {
            try {
                completion(repository.importLocalTxt(content, fileName), null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                completion(false, e.message ?: "导入失败")
            }
        }
    }

    fun retryListing() { sourceBrowser.retryListing() }
    fun importSources(json: String, onFinished: (String?) -> Unit) { sourceBrowser.importSources(json, onFinished) }
    fun loadSourceDraft(url: String, onLoaded: (SourceEditorDraft) -> Unit) =
        sourceBrowser.loadSourceDraft(url, onLoaded)

    fun saveSourceDraft(draft: SourceEditorDraft, originalUrl: String?, onFinished: (String?) -> Unit) =
        sourceBrowser.saveSourceDraft(draft, originalUrl, onFinished)

    fun previewDraft(draft: SourceEditorDraft, searchKey: String?, readFirstChapter: Boolean, onResult: (String) -> Unit) =
        sourceBrowser.previewDraft(draft, searchKey, readFirstChapter, onResult)

    fun selectSource(url: String) { sourceBrowser.selectSource(url) }
    fun deleteSelectedSource() { sourceBrowser.deleteSelectedSource() }
    fun deleteSources(urls: List<String>) { sourceBrowser.deleteSources(urls) }
    fun searchBooks(key: String) { sourceBrowser.search(key) }
    fun exploreBooks(category: ExploreCategory) { sourceBrowser.explore(category) }
    fun exploreFrom(url: String, category: ExploreCategory) { sourceBrowser.exploreFrom(url, category) }
    fun backToCategories() { sourceBrowser.backToCategories() }
    fun loadMoreBooks() { sourceBrowser.loadMore() }
    fun openBookDetails(book: SourceBook) { sourceBrowser.openBookDetails(book) }
    fun closeBookDetails() { sourceBrowser.closeBookDetails() }
    fun addSelectedBook() { sourceBrowser.addSelectedBook() }
    fun readSelectedBook() { sourceBrowser.readSelectedBook { onBookOpened?.invoke(it) } }

    fun findSourceMatches(book: Book, onChange: (SourceSwitchState) -> Unit) {
        closeSourceSwitch()
        val session = SourceSwitchViewModel(repository, book, scope)
        sourceSwitch = session
        switchObserver = scope.launch { session.uiState.collect(onChange) }
        session.findSources()
    }

    fun retrySourceMatches() { sourceSwitch?.findSources() }

    fun switchToSource(match: SourceMatch, chapter: Chapter?, onSwitched: (Book) -> Unit) {
        sourceSwitch?.select(match, chapter, onSwitched)
    }

    fun closeSourceSwitch() {
        switchObserver?.cancel()
        sourceSwitch?.close()
        switchObserver = null
        sourceSwitch = null
    }
}
