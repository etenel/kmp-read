package com.compose.read.network

import com.compose.read.model.Book
import com.compose.read.model.Chapter
import kotlinx.serialization.Serializable

/** 远端书籍 DTO，对应 API 返回的 JSON。 */
@Serializable
data class BookDto(
    val id: String,
    val title: String,
    val author: String,
    val coverUrl: String? = null,
    val description: String = "",
) {
    fun toModel(): Book = Book(
        id = id,
        title = title,
        author = author,
        coverUrl = coverUrl,
        description = description,
    )
}

/** 远端章节 DTO。 */
@Serializable
data class ChapterDto(
    val id: String,
    val bookId: String,
    val index: Int,
    val title: String,
    val content: String,
) {
    fun toModel(): Chapter = Chapter(
        id = id,
        bookId = bookId,
        index = index,
        title = title,
        content = content,
    )
}

/** 书籍列表接口响应。 */
@Serializable
data class BookListResponse(
    val books: List<BookDto> = emptyList(),
)

/** 章节列表接口响应。 */
@Serializable
data class ChapterListResponse(
    val chapters: List<ChapterDto> = emptyList(),
)
