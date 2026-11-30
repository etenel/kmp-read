package com.compose.read

import com.compose.read.data.BookRepository
import com.compose.read.data.OfflineFirstBookRepository
import com.compose.read.db.createDatabaseDriver
import com.compose.read.model.Book
import com.compose.read.model.Chapter
import com.compose.read.source.ExploreCategory
import com.compose.read.source.SourceBook
import com.compose.read.source.SourceEditorDraft
import com.compose.read.ui.BookSearchState
import com.compose.read.ui.BookSearchViewModel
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
import io.ktor.util.decodeBase64Bytes

/** 将共享层的协程和状态转换成 Swift 可直接使用的回调。 */
class IosBookStore(private val repository: BookRepository) {
    constructor() : this(OfflineFirstBookRepository(driver = createDatabaseDriver()))

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var refreshJob: Job? = null
    private var readerScope: CoroutineScope? = null
    private var reader: ReaderViewModel? = null
    private var sourceSwitch: SourceSwitchViewModel? = null
    private var switchObserver: Job? = null
    private val libraryTools = com.compose.read.ui.LibraryToolsViewModel(repository, scope)
    var onLibraryStateChanged: ((com.compose.read.ui.LibraryToolsState) -> Unit)? = null
    private val bookSearch = BookSearchViewModel(repository, scope)
    var onBookSearchChanged: ((BookSearchState) -> Unit)? = null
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
        scope.launch { libraryTools.uiState.collect { onLibraryStateChanged?.invoke(it) } }
        scope.launch { repository.observeBooks().collect { onBooksChanged?.invoke(it) } }
        scope.launch { bookSearch.uiState.collect { onBookSearchChanged?.invoke(it) } }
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

    fun deleteBook(bookId: String) {
        scope.launch {
            try {
                repository.deleteBook(bookId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onBooksError?.invoke(e.message ?: "删除书籍失败，请重试")
            }
        }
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

    fun saveReaderPosition(chapterId: String, offset: Int) { reader?.recordPosition(chapterId, offset) }
    fun setReaderCatalogOpen(open: Boolean) { reader?.setCatalogOpen(open) }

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

    fun reloadLibraryTools() { libraryTools.reload() }
    fun downloadBook(bookId: String) { libraryTools.enqueue(bookId) }
    fun pauseDownloads() { libraryTools.pause() }
    fun resumeDownloads() { libraryTools.resume() }
    fun removeDownload(bookId: String) { libraryTools.removeQueued(bookId) }
    fun clearCache(bookId: String) { libraryTools.clear(bookId) }
    fun exportBackup(onResult: (String) -> Unit) { libraryTools.export(onResult) }
    fun restoreBackup(json: String) { libraryTools.restore(json) }
    fun uploadBackup(url: String, user: String, password: String) { libraryTools.upload(url, user, password) }
    fun downloadBackup(url: String, user: String, password: String) { libraryTools.download(url, user, password) }
    fun importEpub(base64: String, fileName: String, completion: (Boolean, String?) -> Unit) {
        scope.launch {
            try { completion(repository.importLocalEpub(base64.decodeBase64Bytes(), fileName), null) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { completion(false, e.message ?: "EPUB 导入失败") }
        }
    }
    fun readerValue(key: String, complete: (String?) -> Unit) { scope.launch { complete(repository.readerValue(key)) } }
    fun saveReaderValue(key: String, value: String) { scope.launch { repository.saveReaderValue(key, value) } }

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

    fun searchImportedBooks(query: String) { bookSearch.search(query) }
    fun closeBookSearch() {
        bookSearch.close()
        sourceBrowser.closeBookDetails()
    }

    fun retryListing() { sourceBrowser.retryListing() }
    fun previewSourceImport(input: String, onResult: (com.compose.read.source.SourceImportPreview?, String?) -> Unit) {
        sourceBrowser.previewImport(input, onResult)
    }
    fun importSourceSelection(preview: com.compose.read.source.SourceImportPreview, indices: List<Int>, replaceExisting: Boolean, onFinished: (String?) -> Unit) {
        sourceBrowser.importSelection(preview, indices, replaceExisting, onFinished)
    }
    private var sourceCheck: Job? = null
    private var loginJob: Job? = null
    fun cancelSourceCheck() { sourceCheck?.cancel(); sourceCheck = null }
    fun sourceLoginForm(url: String, complete: (com.compose.read.source.SourceLoginForm?, String?) -> Unit) { sourceBrowser.loginForm(url, complete) }
    fun loginSource(url: String, values: Map<String, String>, action: String, complete: (String) -> Unit) { loginJob = sourceBrowser.login(url, values, action, complete) }
    fun cancelSourceLogin() { loginJob?.cancel(); loginJob = null }
    fun sourceDiagnostics(onResult: (String) -> Unit) { sourceBrowser.diagnostics(onResult) }
    fun checkSources(urls: List<String>, onResult: (String) -> Unit) { sourceCheck?.cancel(); sourceCheck = sourceBrowser.checkSources(urls, onResult) }

    fun importSources(json: String, onFinished: (String?) -> Unit) { sourceBrowser.importSources(json, onFinished) }
    fun loadSourceDraft(url: String, onLoaded: (SourceEditorDraft) -> Unit) =
        sourceBrowser.loadSourceDraft(url, onLoaded)

    fun saveSourceDraft(draft: SourceEditorDraft, originalUrl: String?, onFinished: (String?) -> Unit) =
        sourceBrowser.saveSourceDraft(draft, originalUrl, onFinished)

    fun previewDraft(draft: SourceEditorDraft, searchKey: String?, readFirstChapter: Boolean, onResult: (String) -> Unit) =
        sourceBrowser.previewDraft(draft, searchKey, readFirstChapter, onResult)

    fun prepareCategoryOptions(url: String) { sourceBrowser.prepareCategoryOptions(url) }
    fun selectSource(url: String) { sourceBrowser.selectSource(url) }
    fun deleteSelectedSource() { sourceBrowser.deleteSelectedSource() }
    fun deleteSources(urls: List<String>) { sourceBrowser.deleteSources(urls) }
    fun searchBooksFrom(url: String, key: String) { sourceBrowser.searchFrom(url, key) }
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

    fun previewSourceSwitch(match: SourceMatch, chapter: Chapter?, complete: (String?) -> Unit) { sourceSwitch?.preview(match, chapter, complete) }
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
