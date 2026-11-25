package com.compose.read.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.db.SqlDriver
import com.compose.read.imports.TxtBookParser
import io.ktor.util.hex
import io.ktor.util.sha1
import com.compose.read.db.ReaderDatabase
import com.compose.read.model.Book
import com.compose.read.model.BookSource
import com.compose.read.model.Chapter
import com.compose.read.source.BookSourceParser
import com.compose.read.source.ExploreCategory
import com.compose.read.source.LegadoBookSource
import com.compose.read.source.LegadoSourceClient
import com.compose.read.source.SourceBook
import com.compose.read.source.SourceEditorDraft
import com.compose.read.source.SourceChapter
import com.compose.read.source.matches
import com.compose.read.source.matchingChapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 阅读 3.0 书源驱动的离线优先仓库：目录和正文分别缓存，不再依赖固定书城接口。 */
class OfflineFirstBookRepository(
    driver: SqlDriver,
    private val sourceClient: LegadoSourceClient = LegadoSourceClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : BookRepository {
    private val queries = ReaderDatabase(driver).readerQueries

    override fun observeBooks(): Flow<List<Book>> =
        queries.selectShelfBooks().asFlow().mapToList(ioDispatcher)
            .map { rows -> rows.map { it.toModel() } }
            .distinctUntilChanged()

    override suspend fun getBooks(): List<Book> = withContext(ioDispatcher) {
        queries.selectShelfBooks().executeAsList().map { it.toModel() }
    }

    override suspend fun getChapters(bookId: String): List<Chapter> = withContext(ioDispatcher) {
        val cached = localDirectory(bookId)
        if (cached.isNotEmpty()) return@withContext cached
        val book = queries.selectBookById(bookId).executeAsOneOrNull()?.toModel() ?: return@withContext cached
        val entry = book.toSourceBook() ?: return@withContext cached
        val (details, chapters) = sourceClient.loadBookWithChapters(requireSource(entry.sourceUrl), entry)
        queries.transactionWithResult {
            val current = queries.selectBookById(bookId).executeAsOneOrNull()
                ?: return@transactionWithResult emptyList()
            if (queries.countChaptersForBook(bookId).executeAsOne() == 0L) {
                writeOnlineBook(details, chapters, addToShelf = current.is_on_shelf == 1L)
            }
            localDirectory(bookId)
        }
    }

    private fun localDirectory(bookId: String): List<Chapter> =
        queries.selectChapterDirectory(bookId) { id, owner, index, title, url ->
            Chapter(id = id, bookId = owner, index = index.toInt(), title = title, content = "", url = url)
        }.executeAsList()

    private fun Book.toSourceBook(): SourceBook? {
        if (source != BookSource.ONLINE || sourceUrl == null || bookUrl == null) return null
        return SourceBook(sourceUrl, bookUrl, title, author, coverUrl, description, tocUrl, tags, latestChapterTitle.orEmpty())
    }

    override suspend fun getChapter(chapterId: String): Chapter? = withContext(ioDispatcher) {
        val chapter = queries.selectChapterById(chapterId).executeAsOneOrNull()?.toModel()
            ?: return@withContext null
        if (chapter.content.isNotBlank() || chapter.url == null) return@withContext chapter
        val book = queries.selectBookById(chapter.bookId).executeAsOneOrNull()?.toModel()
            ?: return@withContext null
        val source = requireSource(requireNotNull(book.sourceUrl) { "此书没有关联书源，请重新添加" })
        val nextChapterUrl = queries.selectNextChapterUrl(chapter.bookId, chapter.index.toLong()).executeAsOneOrNull()?.url
        val content = sourceClient.content(source, chapter.url, nextChapterUrl)
        check(content.isNotBlank()) { "正文解析为空，请检查书源正文规则" }
        // 只更新仍存在的章节，避免网络返回时重新创建已删除的书籍内容。
        queries.updateChapterContent(content, chapter.id)
        queries.selectChapterById(chapter.id).executeAsOneOrNull()?.toModel()
    }

    override suspend fun getBookSources(): List<LegadoBookSource> = withContext(ioDispatcher) {
        queries.selectBookSources().executeAsList().map { BookSourceParser.parse(it.definition).single() }
    }

    override suspend fun getBookSourceDefinition(sourceUrl: String): String = withContext(ioDispatcher) {
        queries.selectBookSource(sourceUrl).executeAsOneOrNull()?.definition ?: error("书源已移除")
    }

    override suspend fun saveBookSource(draft: SourceEditorDraft, originalUrl: String?): String = withContext(ioDispatcher) {
        val source = draft.source()
        val url = source.bookSourceUrl
        queries.transaction {
            if (url != originalUrl) {
                require(queries.selectBookSource(url).executeAsOneOrNull() == null) { "此网址已有书源，请从发现页选择它并编辑" }
            } else {
                check(queries.selectBookSource(url).executeAsOneOrNull() != null) { "书源已移除，请重新创建" }
            }
            queries.insertBookSource(url, source.bookSourceName, draft.definition())
        }
        url
    }

    override suspend fun previewBookSource(draft: SourceEditorDraft, searchKey: String?, readFirstChapter: Boolean): String =
        withContext(ioDispatcher) {
            val source = draft.source()
            val books = if (searchKey == null) {
                val category = sourceClient.exploreCategories(source).firstOrNull { it.url.isNotBlank() }
                    ?: error("请先填写并启用发现分类")
                sourceClient.explore(source, category.url)
            } else {
                require(searchKey.isNotBlank()) { "请填写试搜关键词" }
                sourceClient.search(source, searchKey.trim())
            }
            if (books.isEmpty()) return@withContext "找到 0 本书，可核对网址、关键词和列表规则。"
            buildString {
                appendLine("找到 ${books.size} 本书")
                append(books.take(5).joinToString("\n") { book ->
                    if (book.author.isBlank()) book.name else "${book.name} · ${book.author}"
                })
                if (readFirstChapter) {
                    val (detail, chapters) = sourceClient.loadBookWithChapters(source, books.first())
                    val first = chapters.first()
                    val content = sourceClient.content(source, first.url, chapters.getOrNull(1)?.url)
                    append("\n\n《${detail.name}》共 ${chapters.size} 章\n${first.title}\n")
                    append(content.take(400))
                }
            }
        }

    override suspend fun importBookSources(json: String): Int = withContext(ioDispatcher) {
        val entries = BookSourceParser.parseEntries(json)
        queries.transaction {
            entries.forEach { (source, definition) ->
                queries.insertBookSource(source.bookSourceUrl, source.bookSourceName, definition.toString())
            }
        }
        entries.size
    }

    override suspend fun deleteBookSource(sourceUrl: String) = withContext(ioDispatcher) {
        queries.deleteBookSource(sourceUrl)
    }

    override suspend fun deleteBookSources(sourceUrls: List<String>) = withContext(ioDispatcher) {
        queries.transaction { sourceUrls.distinct().forEach(queries::deleteBookSource) }
    }

    override suspend fun importBookSourcesFromUrl(url: String): Int = withContext(ioDispatcher) {
        importBookSources(sourceClient.downloadSources(url))
    }

    override suspend fun getExploreCategories(sourceUrl: String): List<ExploreCategory> = withContext(ioDispatcher) {
        sourceClient.exploreCategories(requireSource(sourceUrl))
    }

    override suspend fun searchBooks(sourceUrl: String, key: String, page: Int): List<SourceBook> = withContext(ioDispatcher) {
        require(key.isNotBlank()) { "请输入搜索关键词" }
        sourceClient.search(requireSource(sourceUrl), key.trim(), page)
    }

    override suspend fun exploreBooks(sourceUrl: String, url: String, page: Int): List<SourceBook> = withContext(ioDispatcher) {
        sourceClient.explore(requireSource(sourceUrl), url, page)
    }

    override suspend fun getOnlineBookDetails(book: SourceBook): SourceBook = withContext(ioDispatcher) {
        sourceClient.bookInfo(requireSource(book.sourceUrl), book)
    }

    override suspend fun isOnlineBookOnShelf(book: SourceBook): Boolean = withContext(ioDispatcher) {
        queries.selectBookById(onlineBookId(book.sourceUrl, book.bookUrl)).executeAsOneOrNull()?.is_on_shelf == 1L
    }

    override suspend fun addOnlineBook(book: SourceBook): Book = saveOnlineBook(book, addToShelf = true)

    override suspend fun readOnlineBook(book: SourceBook): Book = saveOnlineBook(book, addToShelf = false)

    private suspend fun saveOnlineBook(book: SourceBook, addToShelf: Boolean): Book = withContext(ioDispatcher) {
        val id = onlineBookId(book.sourceUrl, book.bookUrl)
        queries.transactionWithResult {
            val existing = queries.selectBookById(id).executeAsOneOrNull()
            if (existing == null) {
                requireSource(book.sourceUrl)
                writeOnlineMetadata(book, addToShelf)
            } else if (addToShelf && existing.is_on_shelf != 1L) {
                queries.showShelfEdition(id)
            }
            queries.selectBookById(id).executeAsOne().toModel()
        }
    }

    override suspend fun switchBookSource(current: Book, chapter: Chapter?, replacement: SourceBook): Book = withContext(ioDispatcher) {
        require(current.source == BookSource.ONLINE && replacement.sourceUrl != current.sourceUrl && current.matches(replacement)) {
            "请选择这本书的其他书源"
        }
        val originalOnShelf = queries.selectBookById(current.id).executeAsOneOrNull()?.is_on_shelf
        check(originalOnShelf != null) { "当前书籍已被移除，请重新打开" }
        val source = requireSource(replacement.sourceUrl)
        val (details, directory) = sourceClient.loadBookWithChapters(source, replacement)
        check(current.matches(details)) { "新书源返回的书名或作者不匹配" }
        val chapters = directory.distinctBy { it.url }
        check(chapters.isNotEmpty()) { "新书源没有可用目录" }
        val index = matchingChapter(chapter, chapters)
        val url = chapters[index].url
        val id = onlineBookId(details.sourceUrl, details.bookUrl)
        val targetId = chapterId(id, url)
        val cached = queries.selectChapterById(targetId).executeAsOneOrNull()?.content.orEmpty()
        val content = cached.ifBlank { sourceClient.content(source, url, chapters.getOrNull(index + 1)?.url) }
        check(content.isNotBlank()) { "新书源的正文为空，请选择其他书源" }
        queries.transactionWithResult {
            check(queries.selectBookById(current.id).executeAsOneOrNull()?.is_on_shelf == originalOnShelf) { "当前书籍已经换源，请重新打开" }
            requireSource(replacement.sourceUrl)
            val saved = writeOnlineBook(details, chapters, addToShelf = originalOnShelf == 1L)
            queries.updateChapterContent(content, targetId)
            queries.updateLastReadChapter(targetId, id)
            queries.hideShelfEdition(current.id)
            saved.copy(lastReadChapterId = targetId)
        }
    }

    private fun writeOnlineBook(details: SourceBook, chapters: List<SourceChapter>, addToShelf: Boolean = true): Book {
        check(chapters.isNotEmpty()) { "目录解析为空，请检查书源目录规则" }
        val id = writeOnlineMetadata(details, addToShelf)
        replaceDirectory(id, chapters)
        return queries.selectBookById(id).executeAsOne().toModel()
    }

    private fun writeOnlineMetadata(details: SourceBook, addToShelf: Boolean): String {
        val id = onlineBookId(details.sourceUrl, details.bookUrl)
        val previous = queries.selectBookById(id).executeAsOneOrNull()
        queries.insertOnlineBook(
            id, details.name, details.author, details.coverUrl, details.intro,
            previous?.last_read_chapter_id, details.sourceUrl, details.bookUrl, details.tocUrl,
            Json.encodeToString(details.tags),
        )
        if (!addToShelf && previous?.is_on_shelf != 1L) queries.hideShelfEdition(id)
        queries.updateLatestChapter(details.latestChapter.takeIf(String::isNotBlank) ?: previous?.latest_chapter_title, id)
        return id
    }

    override suspend fun refresh(): Boolean = withContext(ioDispatcher) {
        var success = true
        queries.selectAllBooks().executeAsList().map { it.toModel() }.filter { it.source == BookSource.ONLINE }.forEach { book ->
            try {
                val entry = requireNotNull(book.toSourceBook()) { "此书没有关联书源或网站地址，请重新添加" }
                val source = requireSource(entry.sourceUrl)
                val (details, chapters) = sourceClient.loadBookWithChapters(source, entry, reuseRecentDetail = false)
                check(chapters.isNotEmpty()) { "目录解析为空，请检查书源目录规则" }
                queries.transaction {
                    if (queries.selectBookById(book.id).executeAsOneOrNull()?.is_on_shelf == 1L) {
                        if (entry.tocUrl == null) writeOnlineMetadata(details, addToShelf = true)
                        replaceDirectory(book.id, chapters)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                success = false
            }
        }
        success
    }

    override suspend fun saveReadingProgress(bookId: String, chapterId: String) = withContext(ioDispatcher) {
        val chapter = queries.selectChapterById(chapterId).executeAsOneOrNull()
        if (chapter?.book_id == bookId) queries.updateLastReadChapter(chapterId, bookId)
    }

    override suspend fun importLocalTxt(content: String, title: String): Boolean = withContext(ioDispatcher) {
        val normalized = content.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r', '\n')
        require(normalized.isNotBlank() && '\u0000' !in normalized) { "文件为空或不是可读取的文本" }
        val id = "txt:" + hex(sha1(normalized.encodeToByteArray()))
        val parsed = TxtBookParser().parse(normalized, title, id)
        queries.transactionWithResult {
            if (queries.selectBookById(id).executeAsOneOrNull() != null) return@transactionWithResult false
            // 旧版本用文件名作 ID。只在章节内容一致时复用旧记录，保留其阅读进度。
            val legacyId = "local:$title"
            if (queries.selectBookById(legacyId).executeAsOneOrNull()?.source == "LOCAL") {
                val existing = queries.selectAllChaptersByBook(legacyId).executeAsList()
                if (existing.size == parsed.chapters.size && existing.indices.all { i ->
                        existing[i].title == parsed.chapters[i].title && existing[i].content == parsed.chapters[i].content
                    }) return@transactionWithResult false
            }
            writeLocalBook(parsed.book, parsed.chapters)
            true
        }
    }

    override suspend fun addLocalBook(book: Book, chapters: List<Chapter>) = withContext(ioDispatcher) {
        queries.transaction { writeLocalBook(book, chapters) }
    }

    private fun writeLocalBook(book: Book, chapters: List<Chapter>) {
        queries.insertLocalBook(book.id, book.title, book.author, book.coverUrl, book.description, book.lastReadChapterId)
        queries.deleteChaptersByBook(book.id)
        chapters.forEach { chapter ->
            queries.insertChapter(chapter.id, book.id, chapter.index.toLong(), chapter.title, chapter.content)
        }
    }

    override suspend fun deleteBook(bookId: String) = withContext(ioDispatcher) {
        queries.transaction {
            queries.deleteChaptersByBook(bookId)
            queries.deleteBookById(bookId)
        }
    }

    private fun requireSource(sourceUrl: String): LegadoBookSource {
        val definition = queries.selectBookSource(sourceUrl).executeAsOneOrNull()?.definition
            ?: error("书源已删除，请重新导入对应书源")
        return BookSourceParser.parse(definition).single().also {
            check(it.enabled) { "此书源已停用，请启用书源后重试" }
        }
    }

    /** URL 组成稳定 ID；新增或重排章节不会改变已缓存正文与阅读进度的关联。 */
    private fun replaceDirectory(bookId: String, chapters: List<SourceChapter>) {
        val cached = queries.selectAllChaptersByBook(bookId).executeAsList().associateBy { it.id }
        val unique = chapters.distinctBy { it.url }
        val refreshedIds = unique.map { chapterId(bookId, it.url) }.toSet()
        val lastReadId = queries.selectBookById(bookId).executeAsOneOrNull()?.last_read_chapter_id
        // 网站可能暂时返回不完整目录。缺失但已下载或正在阅读的章节继续保留，避免丢失离线内容。
        val retained = cached.values.filter {
            it.id !in refreshedIds && (it.content.isNotBlank() || it.id == lastReadId)
        }.sortedBy { it.index }
        queries.deleteChaptersByBook(bookId)
        unique.forEachIndexed { index, chapter ->
            val id = chapterId(bookId, chapter.url)
            queries.insertOnlineChapter(id, bookId, index.toLong(), chapter.title, cached[id]?.content.orEmpty(), chapter.url)
        }
        retained.forEachIndexed { index, chapter ->
            queries.insertOnlineChapter(
                chapter.id, bookId, (unique.size + index).toLong(), chapter.title, chapter.content, chapter.url,
            )
        }
        queries.updateLatestChapter(unique.lastOrNull()?.title, bookId)
    }

    private fun onlineBookId(sourceUrl: String, bookUrl: String): String =
        "online:${sourceUrl.length}:$sourceUrl:${bookUrl.length}:$bookUrl"

    private fun chapterId(bookId: String, url: String): String = "$bookId:chapter:${url.length}:$url"
}
