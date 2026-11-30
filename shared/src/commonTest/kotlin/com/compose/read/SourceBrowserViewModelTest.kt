package com.compose.read

import com.compose.read.data.BookRepository
import com.compose.read.model.Book
import com.compose.read.source.BookSourceParser
import com.compose.read.source.ExploreCategory
import com.compose.read.source.LegadoBookSource
import com.compose.read.source.SourceBook
import com.compose.read.ui.SourceBrowserViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SourceBrowserViewModelTest {
    private val source = LegadoBookSource("https://books.test", "测试书源", bookSourceGroup = "奇幻", searchUrl = "/search")
    private companion object {
        val fantasy = ExploreCategory("玄幻", "/category")
        val history = ExploreCategory("历史", "/history")
    }

    @Test
    fun givenDirectSearch_whenReturningToExploreSameSource_thenLoadsCategoryMembership() = runTest {
        val browser = SourceBrowserViewModel(SourceRepository(mutableListOf(source)), this)
        advanceUntilIdle()
        browser.searchFrom(source.bookSourceUrl, "小说")
        advanceUntilIdle()
        browser.backToCategories()
        browser.exploreFrom(source.bookSourceUrl, fantasy)
        advanceUntilIdle()
        assertEquals(fantasy, browser.uiState.value.selectedCategory)
        assertEquals(null, browser.uiState.value.searchQuery)
        assertEquals("分类里的书", browser.uiState.value.books.single().name)
    }

    @Test
    fun givenSearchOnlySource_whenSearchingDirectly_thenShowsResultsWithoutLoadingCategories() = runTest {
        val repo = SourceRepository(mutableListOf(source)).apply { failCategories = true }
        val browser = SourceBrowserViewModel(repo, this)
        advanceUntilIdle()
        browser.searchFrom(source.bookSourceUrl, "  小说  ")
        advanceUntilIdle()
        assertEquals("小说", browser.uiState.value.searchQuery)
        assertEquals(source.bookSourceUrl, browser.uiState.value.selectedSourceUrl)
        assertEquals("第一本", browser.uiState.value.books.single().name)
        assertEquals(null, browser.uiState.value.selectedCategory)
        assertEquals(null, browser.uiState.value.categoryNotice)
    }

    @Test
    fun givenPendingSearch_whenReturningToSources_thenCancelsAndDiscardsLateResults() = runTest {
        val result = CompletableDeferred<List<SourceBook>>()
        val repo = object : BookRepository by FakeBookRepository() {
            override suspend fun getBookSources() = listOf(source)
            override suspend fun searchBooks(sourceUrl: String, key: String, page: Int) = result.await()
        }
        val browser = SourceBrowserViewModel(repo, this)
        advanceUntilIdle()
        browser.searchFrom(source.bookSourceUrl, "小说")
        advanceUntilIdle()
        assertTrue(browser.uiState.value.isLoading)
        browser.backToCategories()
        result.complete(listOf(SourceBook(source.bookSourceUrl, "/late", "迟到的结果")))
        advanceUntilIdle()
        assertFalse(browser.uiState.value.isLoading)
        assertTrue(browser.uiState.value.books.isEmpty())
        assertEquals(null, browser.uiState.value.searchQuery)
    }

    @Test
    fun givenEmptySources_whenImport_thenListsSourcesWithoutOpeningOne() = runTest {
        val repo = SourceRepository()
        val viewModel = SourceBrowserViewModel(repo, this)
        advanceUntilIdle()
        assertEquals(null, viewModel.uiState.value.selectedSourceUrl)

        viewModel.importSources(BookSourceParser.encode(source))
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(listOf(source), state.sources)
        assertEquals(null, state.selectedSourceUrl)
        assertTrue(state.categories.isEmpty())
        assertTrue(repo.explored.isEmpty())
        assertTrue(state.message.orEmpty().contains("已导入 1 个书源"))
        assertFalse(state.isLoading)
    }

    @Test
    fun givenSourceUrl_whenImport_thenDownloadsAndListsImportedSource() = runTest {
        val repo = SourceRepository()
        val viewModel = SourceBrowserViewModel(repo, this)
        advanceUntilIdle()
        viewModel.importSources("  https://sources.test/list.json  ")
        advanceUntilIdle()
        assertEquals("https://sources.test/list.json", repo.downloadedUrl)
        assertEquals("https://downloaded.test", viewModel.uiState.value.sources.single().bookSourceUrl)
        assertTrue(viewModel.uiState.value.message.orEmpty().contains("已导入 1 个书源"))
    }

    @Test
    fun givenUnsupportedExploreRules_whenSearch_thenSearchStillWorks() = runTest {
        val repo = SourceRepository(mutableListOf(source)).apply { failCategories = true }
        val viewModel = SourceBrowserViewModel(repo, this)
        advanceUntilIdle()
        viewModel.selectSource(source.bookSourceUrl)
        advanceUntilIdle()
        assertEquals(source.bookSourceUrl, viewModel.uiState.value.selectedSourceUrl)
        assertTrue(viewModel.uiState.value.categoryNotice.orEmpty().contains("不支持"))

        viewModel.search("小说")
        advanceUntilIdle()

        assertEquals(listOf("第一本"), viewModel.uiState.value.books.map { it.name })
        assertEquals(null, viewModel.uiState.value.message)
        assertFalse(viewModel.uiState.value.isLoading)
    }

    @Test
    fun givenUnsupportedExploreRules_whenImport_thenReportsSuccessWithoutLoadingItsCategories() = runTest {
        val repo = SourceRepository().apply { failCategories = true }
        val viewModel = SourceBrowserViewModel(repo, this)
        advanceUntilIdle()
        viewModel.importSources(BookSourceParser.encode(source))
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.message.orEmpty().contains("已导入 1 个书源"))
        assertEquals(null, viewModel.uiState.value.categoryNotice)
        assertEquals(1, viewModel.uiState.value.sources.size)
        viewModel.selectSource(source.bookSourceUrl)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.categoryNotice.orEmpty().contains("仍可使用搜索"))
    }

    @Test
    fun givenOnlyDisabledSource_whenImportEnabledSource_thenBothRemainVisibleAndSearchable() = runTest {
        val disabled = source.copy(enabled = false)
        val repo = SourceRepository(mutableListOf(disabled))
        val viewModel = SourceBrowserViewModel(repo, this)
        advanceUntilIdle()
        viewModel.selectSource(disabled.bookSourceUrl)
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.categoryNotice.orEmpty().contains("已停用"))

        val enabled = source.copy(bookSourceUrl = "https://enabled.test")
        viewModel.importSources(BookSourceParser.encode(enabled))
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals(listOf(disabled, enabled), state.filteredSources(" 奇幻 "))
        assertEquals(listOf(enabled), state.filteredSources("ENABLED.TEST"))
        assertEquals(disabled.bookSourceUrl, state.selectedSourceUrl)
    }

    @Test
    fun givenInvalidJson_whenImport_thenReturnsErrorForDialogAndKeepsExistingSources() = runTest {
        val viewModel = SourceBrowserViewModel(SourceRepository(mutableListOf(source)), this)
        advanceUntilIdle()
        var message: String? = null
        viewModel.importSources("not json") { message = it }
        advanceUntilIdle()
        assertTrue(message.orEmpty().contains("书源"))
        assertEquals(listOf(source), viewModel.uiState.value.sources)

        viewModel.importSources(BookSourceParser.encode(source.copy(bookSourceUrl = "https://second.test"))) { message = it }
        advanceUntilIdle()
        assertEquals(null, message)
        assertEquals(2, viewModel.uiState.value.sources.size)
    }

    @Test
    fun givenSearchResults_whenNextPageFails_thenKeepsResultsAndCanRetrySamePage() = runTest {
        val repo = SourceRepository(mutableListOf(source))
        val viewModel = SourceBrowserViewModel(repo, this)
        advanceUntilIdle()
        viewModel.selectSource(source.bookSourceUrl)
        advanceUntilIdle()
        viewModel.search("小说")
        advanceUntilIdle()
        repo.failSecondPage = true
        viewModel.loadMore()
        advanceUntilIdle()
        assertEquals(1, viewModel.uiState.value.page)
        assertEquals(1, viewModel.uiState.value.books.size)
        assertTrue(viewModel.uiState.value.canLoadMore)
        assertEquals("分页请求失败", viewModel.uiState.value.message)

        assertTrue(viewModel.uiState.value.canRetryListing)
        repo.failSecondPage = false
        viewModel.retryListing()
        advanceUntilIdle()
        assertEquals(2, viewModel.uiState.value.page)
        assertEquals(listOf("第一本", "第二本"), viewModel.uiState.value.books.map { it.name })
        viewModel.loadMore()
        advanceUntilIdle()
        assertFalse(viewModel.uiState.value.canLoadMore)
    }

    @Test
    fun givenResults_whenSwitchSource_thenResetsPagingAndSearchResults() = runTest {
        val second = source.copy(bookSourceUrl = "https://second.test", bookSourceName = "第二书源")
        val repo = SourceRepository(mutableListOf(source, second))
        val viewModel = SourceBrowserViewModel(repo, this)
        advanceUntilIdle()
        viewModel.selectSource(source.bookSourceUrl)
        advanceUntilIdle()
        viewModel.search("小说")
        advanceUntilIdle()

        viewModel.selectSource(second.bookSourceUrl)
        advanceUntilIdle()

        assertEquals(second.bookSourceUrl, viewModel.uiState.value.selectedSourceUrl)
        assertTrue(viewModel.uiState.value.books.isEmpty())
        assertFalse(viewModel.uiState.value.canLoadMore)
        assertEquals(1, viewModel.uiState.value.page)
    }

    @Test
    fun givenDiscovery_whenBrowsingSeveralCategories_thenFetchesOnlyThoseOpenedAndClearsPreviousResults() = runTest {
        val second = source.copy(bookSourceUrl = "https://second.test")
        val repo = SourceRepository(mutableListOf(source, second))
        val browser = SourceBrowserViewModel(repo, this)
        advanceUntilIdle()
        assertEquals(null, browser.uiState.value.selectedSourceUrl)
        browser.selectSource(source.bookSourceUrl)
        advanceUntilIdle()
        assertEquals(listOf(fantasy, history), browser.uiState.value.categories)
        assertTrue(repo.explored.isEmpty())

        browser.explore(fantasy)
        advanceUntilIdle()
        assertEquals(fantasy, browser.uiState.value.selectedCategory)
        assertEquals(source.bookSourceUrl, browser.uiState.value.books.single().sourceUrl)
        browser.backToCategories()
        assertTrue(browser.uiState.value.books.isEmpty())
        browser.explore(history)
        advanceUntilIdle()
        assertEquals(history, browser.uiState.value.selectedCategory)
        assertEquals(listOf("/category", "/history"), repo.explored)
        browser.selectSource(second.bookSourceUrl)
        advanceUntilIdle()
        assertEquals(null, browser.uiState.value.selectedCategory)
        assertTrue(browser.uiState.value.books.isEmpty())
        browser.explore(history)
        advanceUntilIdle()
        assertEquals(second.bookSourceUrl, browser.uiState.value.books.single().sourceUrl)
        browser.search("别的书")
        advanceUntilIdle()
        assertEquals(null, browser.uiState.value.selectedCategory)
        assertEquals("别的书", browser.uiState.value.searchQuery)
    }

    @Test
    fun givenSlowBookDetails_whenTapRead_thenOpensBeforeMetadataArrives() = runTest {
        val pending = CompletableDeferred<SourceBook>()
        val summary = SourceBook(source.bookSourceUrl, "${source.bookSourceUrl}/1", "第一本")
        val reading = Book("book", "第一本", "作者")
        val repo = object : BookRepository by FakeBookRepository() {
            override suspend fun getOnlineBookDetails(book: SourceBook) = pending.await()
            override suspend fun readOnlineBook(book: SourceBook): Book {
                assertEquals(summary, book)
                return reading
            }
        }
        val browser = SourceBrowserViewModel(repo, this)
        browser.openBookDetails(summary)
        advanceUntilIdle()
        assertEquals(summary, browser.uiState.value.bookDetails)
        var opened: Book? = null
        browser.readSelectedBook { opened = it }
        advanceUntilIdle()
        assertEquals(reading, opened)
        assertFalse(pending.isCompleted)
        pending.complete(summary.copy(latestChapter = "新一章"))
        advanceUntilIdle()
        assertEquals("新一章", browser.uiState.value.bookDetails?.latestChapter)
    }

    private class SourceRepository(
        private val sources: MutableList<LegadoBookSource> = mutableListOf(),
    ) : BookRepository by FakeBookRepository() {
        var downloadedUrl: String? = null
        override suspend fun importBookSourcesFromUrl(url: String): Int {
            downloadedUrl = url
            return importBookSources(BookSourceParser.encode(LegadoBookSource("https://downloaded.test", "网络书源")))
        }
        val explored = mutableListOf<String>()
        override suspend fun exploreBooks(sourceUrl: String, url: String, page: Int): List<SourceBook> {
            explored += url
            return listOf(SourceBook(sourceUrl, "$sourceUrl$url", "分类里的书"))
        }
        var failCategories = false
        var failSecondPage = false

        override suspend fun getBookSources(): List<LegadoBookSource> = sources.toList()

        override suspend fun importBookSources(json: String): Int {
            val imported = BookSourceParser.parse(json)
            sources.addAll(imported)
            return imported.size
        }

        override suspend fun getExploreCategories(sourceUrl: String): List<ExploreCategory> {
            check(!failCategories) { "不支持此发现规则" }
            return listOf(fantasy, history)
        }

        override suspend fun searchBooks(sourceUrl: String, key: String, page: Int): List<SourceBook> {
            check(page != 2 || !failSecondPage) { "分页请求失败" }
            val first = SourceBook(sourceUrl, "$sourceUrl/1", "第一本")
            val second = SourceBook(sourceUrl, "$sourceUrl/2", "第二本")
            return when (page) {
                1 -> listOf(first)
                2 -> listOf(first, second)
                else -> listOf(second)
            }
        }
    }
}
