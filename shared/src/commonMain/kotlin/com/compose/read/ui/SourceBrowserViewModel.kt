package com.compose.read.ui

import com.compose.read.data.BookRepository
import com.compose.read.model.Book
import com.compose.read.source.BookSourceEditor
import com.compose.read.source.SourceRuleSession
import com.compose.read.source.ExploreCategory
import com.compose.read.source.LegadoBookSource
import com.compose.read.source.SourceBook
import com.compose.read.source.SourceEditorDraft
import com.compose.read.source.isObsoleteSource
import com.compose.read.source.parseExploreCategories
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class SourceBrowserUiState(
    val sources: List<LegadoBookSource> = emptyList(),
    val selectedSourceUrl: String? = null,
    val categories: List<ExploreCategory> = emptyList(),
    val selectedCategory: ExploreCategory? = null,
    val categoryNotice: String? = null,
    val searchQuery: String? = null,
    val canRetryListing: Boolean = false,
    val books: List<SourceBook> = emptyList(),
    val isLoading: Boolean = false,
    val message: String? = null,
    val page: Int = 1,
    val canLoadMore: Boolean = false,
    val bookDetails: SourceBook? = null,
    val bookOnShelf: Boolean = false,
    val isLoadingDetails: Boolean = false,
    val isHandlingBookAction: Boolean = false,
    val detailMessage: String? = null,
    val remoteCategoryOptions: Map<LegadoBookSource, SourceCategoryOptions> = emptyMap(),
) {
    val obsoleteSources: List<LegadoBookSource> get() = sources.filter { it.isObsoleteSource }

    fun categoryOptions(source: LegadoBookSource): SourceCategoryOptions {
        if (!source.enabled) return SourceCategoryOptions(notice = "此书源已停用")
        if (SourceRuleSession.startsWithScript(source.exploreUrl)) {
            return remoteCategoryOptions[source] ?: SourceCategoryOptions(isLoading = true)
        }
        return try {
            val options = parseExploreCategories(source)
            SourceCategoryOptions(options, if (options.isEmpty()) "此书源没有发现分类" else null)
        } catch (e: Exception) {
            SourceCategoryOptions(notice = "发现分类不可用：${e.message ?: "规则解析失败"}")
        }
    }

    fun filteredSources(query: String): List<LegadoBookSource> {
        val term = query.trim()
        return sources.filter {
            it.bookSourceName.contains(term, ignoreCase = true) ||
                it.bookSourceUrl.contains(term, ignoreCase = true) ||
                it.bookSourceGroup.orEmpty().contains(term, ignoreCase = true)
        }
    }
}

data class SourceCategoryOptions(
    val categories: List<ExploreCategory> = emptyList(),
    val notice: String? = null,
    val isLoading: Boolean = false,
    val canRetry: Boolean = false,
)

/** 两端共用书源导入、搜索和发现状态；同一时间只发起一个用户操作。 */
class SourceBrowserViewModel(
    private val repository: BookRepository,
    private val scope: CoroutineScope,
) {
    private val state = MutableStateFlow(SourceBrowserUiState())
    val uiState = state.asStateFlow()
    private var failedPage: Int? = null

    init {
        reload()
        scope.launch {
            repository.observeBookSources().collect { sources ->
                val current = state.value
                state.value = current.copy(sources = sources,
                    remoteCategoryOptions = current.remoteCategoryOptions.filterKeys { it in sources })
            }
        }
    }

    fun reload() = perform {
        state.value = state.value.copy(sources = repository.getBookSources())
    }

    fun importSources(json: String, onFinished: (String?) -> Unit = {}) {
        if (state.value.isLoading) { onFinished("书源正在加载，请稍后导入"); return }
        perform {
            try {
                val input = json.trim()
                val count = if (input.startsWith("https://", true) || input.startsWith("http://", true)) {
                    repository.importBookSourcesFromUrl(input)
                } else repository.importBookSources(input)
                state.value = state.value.copy(sources = repository.getBookSources(), message = "已导入 $count 个书源")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                onFinished(if (error is HttpRequestTimeoutException) "下载超时，请重试或从本地文件导入。" else error.message ?: "导入失败，请重试")
                return@perform
            }
            onFinished(null)
        }
    }

    fun previewImport(input: String, onResult: (com.compose.read.source.SourceImportPreview?, String?) -> Unit) {
        scope.launch {
            try { onResult(repository.previewSourceImport(input), null) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { onResult(null, e.message ?: "预检失败") }
        }
    }

    fun importSelection(preview: com.compose.read.source.SourceImportPreview, indices: List<Int>, replaceExisting: Boolean, onFinished: (String?) -> Unit) {
        scope.launch {
            try {
                val count = repository.importSelectedSources(preview, indices, replaceExisting)
                state.value = state.value.copy(sources = repository.getBookSources(), message = "已导入 $count 个书源")
                onFinished(null)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { onFinished(e.message ?: "导入失败") }
        }
    }

    fun checkSources(urls: List<String>, onResult: (String) -> Unit): Job = scope.launch {
        try { onResult(repository.checkBookSources(urls).joinToString("\n\n") { it.summary }) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { onResult(e.message ?: "检查失败") }
    }

    fun loginForm(url: String, complete: (com.compose.read.source.SourceLoginForm?, String?) -> Unit) { scope.launch {
        try { complete(repository.sourceLoginForm(url), null) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { complete(null, e.message) }
    } }
    fun login(url: String, values: Map<String, String>, action: String, complete: (String) -> Unit): Job = scope.launch {
        try { complete(repository.loginSource(url, values, action)); prepareCategoryOptions(url) }
        catch (e: CancellationException) { complete("已取消登录") }
        catch (e: Exception) { complete(e.message ?: "登录失败") }
    }

    fun diagnostics(onResult: (String) -> Unit) { scope.launch {
        onResult(repository.sourceDiagnostics().joinToString("\n\n") { it.summary }.ifBlank { "暂无运行记录" })
    } }

    fun loadSourceDraft(url: String, onLoaded: (SourceEditorDraft) -> Unit) = perform {
        onLoaded(BookSourceEditor.fromJson(repository.getBookSourceDefinition(url)))
    }

    fun saveSourceDraft(draft: SourceEditorDraft, originalUrl: String?, onFinished: (String?) -> Unit) {
        if (state.value.isLoading) { onFinished("书源正在加载，请稍后保存"); return }
        perform {
            try {
                repository.saveBookSource(draft, originalUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                onFinished(e.message ?: "保存失败")
                return@perform
            }
            state.value = state.value.copy(sources = repository.getBookSources())
            if (state.value.selectedSourceUrl == originalUrl && originalUrl != null) select(originalUrl)
            onFinished(null)
        }
    }

    fun previewDraft(draft: SourceEditorDraft, searchKey: String?, readFirstChapter: Boolean, onResult: (String) -> Unit) {
        scope.launch {
            val result = try {
                repository.previewBookSource(draft, searchKey, readFirstChapter)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message ?: "网站试运行失败"
            }
            onResult(result)
        }
    }

    fun prepareCategoryOptions(url: String) {
        val source = state.value.sources.firstOrNull { it.bookSourceUrl == url } ?: return
        if (!SourceRuleSession.startsWithScript(source.exploreUrl)) return
        val previous = state.value.remoteCategoryOptions[source]
        if (previous != null && !previous.canRetry) return
        setCategoryOptions(source, SourceCategoryOptions(isLoading = true))
        scope.launch {
            val options = try {
                SourceCategoryOptions(repository.getExploreCategories(url))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                SourceCategoryOptions(notice = "发现分类不可用：${error.message ?: "读取失败"}", canRetry = true)
            }
            if (source in state.value.sources) setCategoryOptions(source, options)
        }
    }

    private fun setCategoryOptions(source: LegadoBookSource, options: SourceCategoryOptions) {
        val current = state.value
        state.value = current.copy(remoteCategoryOptions =
            current.remoteCategoryOptions.filterKeys { it in current.sources } + (source to options))
    }

    fun selectSource(url: String) = perform { select(url) }

    fun deleteSelectedSource() = perform {
        val url = state.value.selectedSourceUrl ?: return@perform
        delete(listOf(url))
    }

    fun deleteSources(urls: List<String>) = perform { delete(urls) }

    private suspend fun delete(urls: List<String>) {
        if (urls.isEmpty()) return
        if (urls.size == 1) repository.deleteBookSource(urls.single()) else repository.deleteBookSources(urls)
        state.value = state.value.copy(sources = repository.getBookSources())
        if (state.value.selectedSourceUrl in urls) select(null)
        state.value = state.value.copy(message = "已删除 ${urls.distinct().size} 个书源")
    }

    private suspend fun select(url: String?) {
        failedPage = null
        state.value = state.value.copy(
            selectedSourceUrl = url, selectedCategory = null, categoryNotice = null, searchQuery = null,
            categories = emptyList(), books = emptyList(), canRetryListing = false,
            page = 1, canLoadMore = false,
        )
        if (url != null) {
            if (state.value.sources.firstOrNull { it.bookSourceUrl == url }?.enabled == false) {
                state.value = state.value.copy(categoryNotice = "此书源已停用，可在管理菜单中编辑。")
                return
            }
            try {
                val source = state.value.sources.firstOrNull { it.bookSourceUrl == url }
                val cached = state.value.remoteCategoryOptions[source]?.categories.orEmpty()
                val categories = cached.ifEmpty { repository.getExploreCategories(url) }
                state.value = state.value.copy(categories = categories)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val canSearch = state.value.sources.any { it.bookSourceUrl == url && it.searchUrl.isNotBlank() }
                val reason = error.message ?: "规则解析失败"
                state.value = state.value.copy(categoryNotice = "发现分类不可用：$reason" + if (canSearch) "。仍可使用搜索。" else "")
            }
        }
    }

    fun search(key: String) {
        if (key.isBlank()) return
        performListing {
            state.value = state.value.copy(selectedCategory = null, searchQuery = key.trim())
            loadPage(1)
        }
    }

    fun searchFrom(url: String, key: String) {
        if (key.isBlank()) return
        performListing {
            val source = state.value.sources.firstOrNull { it.bookSourceUrl == url }
            require(source != null && source.enabled && source.searchUrl.isNotBlank()) { "此书源无法搜索" }
            // Searching must not wait for (or require) discovery categories.
            failedPage = null
            state.value = state.value.copy(selectedSourceUrl = url, selectedCategory = null,
                categories = emptyList(), categoryNotice = null, searchQuery = key.trim())
            loadPage(1)
        }
    }

    fun explore(category: ExploreCategory) = performListing {
        openCategory(category)
    }

    fun exploreFrom(url: String, category: ExploreCategory) = performListing {
        if (url != state.value.selectedSourceUrl || category !in state.value.categories) select(url)
        openCategory(category)
    }

    private suspend fun openCategory(category: ExploreCategory) {
        require(category.url.isNotBlank() && category in state.value.categories) { "此分类不属于当前书源" }
        state.value = state.value.copy(selectedCategory = category, searchQuery = null)
        loadPage(1)
    }

    fun backToCategories() {
        closeBookDetails()
        if (listingJob?.isActive == true) {
            operationGeneration++
            listingJob?.cancel()
            state.value = state.value.copy(isLoading = false)
        }
        listingJob = null
        failedPage = null
        state.value = state.value.copy(
            selectedCategory = null, searchQuery = null, books = emptyList(), message = null,
            page = 1, canLoadMore = false, canRetryListing = false,
        )
    }

    fun loadMore() = performListing {
        if (state.value.canLoadMore) loadPage(state.value.page + 1)
    }

    fun retryListing() = performListing { failedPage?.let { loadPage(it) } }

    private var listingJob: Job? = null

    private fun performListing(action: suspend () -> Unit) {
        if (state.value.isLoading) return
        listingJob = launchOperation(action)
    }

    private var detailJob: Job? = null
    private var detailActionJob: Job? = null
    private var detailGeneration = 0

    fun openBookDetails(book: SourceBook) {
        closeBookDetails()
        val generation = detailGeneration
        state.value = state.value.copy(bookDetails = book, isLoadingDetails = true)
        detailJob = scope.launch {
            try {
                val onShelf = repository.isOnlineBookOnShelf(book)
                if (generation != detailGeneration) return@launch
                if (onShelf) state.value = state.value.copy(bookOnShelf = true)
                val details = repository.getOnlineBookDetails(book)
                if (generation == detailGeneration) state.value = state.value.copy(bookDetails = details)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The listing already has a usable summary. Action errors are shown separately.
            } finally {
                if (generation == detailGeneration) state.value = state.value.copy(isLoadingDetails = false)
            }
        }
    }

    fun closeBookDetails() {
        detailGeneration++
        detailJob?.cancel()
        detailActionJob?.cancel()
        detailJob = null
        detailActionJob = null
        state.value = state.value.copy(
            bookDetails = null, bookOnShelf = false, isLoadingDetails = false,
            isHandlingBookAction = false, detailMessage = null,
        )
    }

    fun addSelectedBook() = withBookDetails(repository::addOnlineBook) {
        state.value = state.value.copy(bookOnShelf = true, detailMessage = "已加入书架")
    }

    fun readSelectedBook(onOpened: (Book) -> Unit) = withBookDetails(repository::readOnlineBook, onOpened)

    private fun withBookDetails(action: suspend (SourceBook) -> Book, onSuccess: (Book) -> Unit) {
        val book = state.value.bookDetails ?: return
        if (state.value.isHandlingBookAction) return
        state.value = state.value.copy(isHandlingBookAction = true, detailMessage = null)
        val generation = detailGeneration
        detailActionJob = scope.launch {
            try {
                val savedBook = action(book)
                if (generation == detailGeneration) onSuccess(savedBook)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == detailGeneration) {
                    state.value = state.value.copy(detailMessage = e.message ?: "操作失败，请重试")
                }
            } finally {
                if (generation == detailGeneration) state.value = state.value.copy(isHandlingBookAction = false)
            }
        }
    }

    private suspend fun loadPage(page: Int) {
        val source = state.value.selectedSourceUrl ?: error("请先导入并选择书源")
        failedPage = null
        state.value = state.value.copy(canRetryListing = false)
        if (page == 1) state.value = state.value.copy(books = emptyList(), page = 1, canLoadMore = false)
        val categoryUrl = state.value.selectedCategory?.url
        val key = state.value.searchQuery
        val results = try {
            when {
                key != null -> repository.searchBooks(source, key, page)
                categoryUrl != null -> repository.exploreBooks(source, categoryUrl, page)
                else -> return
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failedPage = page
            state.value = state.value.copy(canRetryListing = true, message = e.message ?: "书籍列表加载失败")
            return
        }
        val old = if (page == 1) emptyList() else state.value.books
        val merged = (old + results).distinctBy { it.bookUrl }
        state.value = state.value.copy(
            books = merged, page = page, canLoadMore = merged.size > old.size,
            message = if (merged.isEmpty()) "没有找到书籍，请更换关键词或分类" else null,
        )
    }

    private var operationGeneration = 0

    private fun perform(action: suspend () -> Unit) {
        if (!state.value.isLoading) launchOperation(action)
    }

    private fun launchOperation(action: suspend () -> Unit): Job {
        val generation = ++operationGeneration
        state.value = state.value.copy(isLoading = true, message = null)
        return scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.value = state.value.copy(message = e.message ?: "操作失败，请重试")
            } finally {
                if (generation == operationGeneration) state.value = state.value.copy(isLoading = false)
            }
        }
    }
}
