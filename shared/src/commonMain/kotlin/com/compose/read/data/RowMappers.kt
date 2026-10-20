package com.compose.read.data

import com.compose.read.db.Book as BookRow
import com.compose.read.db.Chapter as ChapterRow
import com.compose.read.model.Book
import com.compose.read.model.Chapter

/** 数据库行 -> 领域模型。 */
internal fun BookRow.toModel(): Book = Book(
    id = id,
    title = title,
    author = author,
    coverUrl = cover_url,
    description = description,
    lastReadChapterId = last_read_chapter_id,
)

internal fun ChapterRow.toModel(): Chapter = Chapter(
    id = id,
    bookId = book_id,
    index = index,
    title = title,
    content = content,
)
