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
    val number = chapterOrdinal(current.title)
    val matches = if (exact.isEmpty() && number != null) chapters.indices.filter {
        chapterOrdinal(chapters[it].title) == number
    } else exact
    val core = current.title.replace(Regex("第[^章节回集]+[章节回集]"), "").normalized()
    val titles = if (matches.isEmpty() && core.isNotEmpty()) chapters.indices.filter {
        chapters[it].title.replace(Regex("第[^章节回集]+[章节回集]"), "").normalized() == core
    } else matches
    return titles.minByOrNull { abs(it - current.index) } ?: current.index.coerceIn(chapters.indices)
}

private val chapterNumber = Regex("^\\s*第\\s*([0-9]+)\\s*[章节回]")
private fun String.normalized(): String = filter(Char::isLetterOrDigit).lowercase()
