package com.compose.read.data

import com.compose.read.db.Book as BookRow
import com.compose.read.db.Chapter as ChapterRow
import com.compose.read.db.SelectShelfBooks
import com.compose.read.model.Book
import com.compose.read.model.BookSource
import com.compose.read.model.Chapter
import kotlinx.serialization.json.Json

/** 数据库行 -> 领域模型。 */
internal fun BookRow.toModel(): Book = Book(
    id = id,
    title = title,
    author = author,
    coverUrl = cover_url,
    description = description,
    lastReadChapterId = last_read_chapter_id,
    source = source.toBookSource(),
    sourceUrl = source_url,
    bookUrl = book_url,
    tocUrl = toc_url,
    tags = Json.decodeFromString(tags_json),
    latestChapterTitle = latest_chapter_title,
)

internal fun SelectShelfBooks.toModel(): Book = BookRow(
    id, title, author, cover_url, description, last_read_chapter_id, source,
    source_url, book_url, toc_url, tags_json, latest_chapter_title, is_on_shelf,
).toModel().copy(
    latestChapterTitle = shelf_latest_title.takeIf(String::isNotBlank),
    readingChapterTitle = reading_title,
    readingChapterIndex = reading_index?.toInt() ?: -1,
    chapterCount = chapter_count.toInt(),
)

/** 数据库中的来源字符串 -> [BookSource]，未知值按 ONLINE 兜底。 */
private fun String.toBookSource(): BookSource = when (this) {
    "LOCAL" -> BookSource.LOCAL
    else -> BookSource.ONLINE
}

internal fun ChapterRow.toModel(): Chapter = Chapter(
    id = id,
    bookId = book_id,
    // SQLDelight 将 INTEGER 列生成为 Long，需显式转成 Int。
    index = this.index.toInt(),
    title = title,
    content = content,
    url = url,
)
