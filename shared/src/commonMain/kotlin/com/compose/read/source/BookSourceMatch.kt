package com.compose.read.source

import com.compose.read.model.Book
import com.compose.read.model.Chapter
import kotlin.math.abs

internal fun Book.matches(candidate: SourceBook): Boolean {
    fun normalizeAuthor(value: String): String = value.trim().removePrefix("作者：").removePrefix("作者:").normalized()
    val candidateAuthor = normalizeAuthor(candidate.author)
    val author = normalizeAuthor(this.author)
    val normalizedTitle = title.normalized()
    return normalizedTitle.isNotEmpty() && normalizedTitle == candidate.name.normalized() &&
        (author.isEmpty() || candidateAuthor.isEmpty() || author == candidateAuthor)
}

internal fun matchingChapter(current: Chapter?, chapters: List<SourceChapter>): Int {
    if (current == null) return 0
    val title = current.title.normalized()
    val exact = chapters.indices.filter { chapters[it].title.normalized() == title }
    val number = chapterNumber.find(current.title)?.groupValues?.get(1)?.toLongOrNull()
    val matches = if (exact.isEmpty() && number != null) chapters.indices.filter {
        chapterNumber.find(chapters[it].title)?.groupValues?.get(1)?.toLongOrNull() == number
    } else exact
    return matches.minByOrNull { abs(it - current.index) } ?: current.index.coerceIn(chapters.indices)
}

private val chapterNumber = Regex("^\\s*第\\s*([0-9]+)\\s*[章节回]")
private fun String.normalized(): String = filter(Char::isLetterOrDigit).lowercase()
