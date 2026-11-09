package com.compose.read.data

import com.compose.read.db.Book as BookRow
import com.compose.read.db.Chapter as ChapterRow
import com.compose.read.model.Book
import com.compose.read.model.BookSource
import com.compose.read.model.Chapter

/** 数据库行 -> 领域模型。 */
internal fun BookRow.toModel(): Book = Book(
    id = id,
    title = title,
    author = author,
    coverUrl = cover_url,
    description = description,
    lastReadChapterId = last_read_chapter_id,
    source = source.toBookSource(),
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
)
