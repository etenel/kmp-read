package com.compose.read.imports

import com.compose.read.model.Book
import com.compose.read.model.BookSource
import com.compose.read.model.Chapter

/**
 * 解析本地 txt 文本为 [Book] + [Chapter] 列表。
 *
 * 按常见章节标记（如“第一章”、“第 1 章”、“Chapter 1”、“序章”、“楔子”、“尾声”等）
 * 切分文本；若未识别到任何章节标记，则将整本书作为单章处理。
 */
class TxtBookParser {

    /**
     * @param content 文件原始文本
     * @param fileName 文件名（不含扩展名），用作书名与本地书 id
     */
    fun parse(content: String, fileName: String): ParsedBook = parse(content, fileName, "local:$fileName")

    internal fun parse(content: String, fileName: String, bookId: String): ParsedBook {
        val normalized = content.replace("\r\n", "\n").replace('\r', '\n')

        val boundaries = findChapterBoundaries(normalized)
        val chapters = if (boundaries.isEmpty()) {
            listOf(Chapter(id = "$bookId:0", bookId = bookId, index = 0, title = fileName, content = normalized.trim()))
        } else {
            val prefix = normalized.substring(0, boundaries.first().start).trim()
            val introduction = if (prefix.isEmpty()) emptyList() else listOf(
                Chapter(id = "$bookId:0", bookId = bookId, index = 0, title = "序言", content = prefix)
            )
            introduction + boundaries.mapIndexed { boundaryIndex, boundary ->
                val index = boundaryIndex + introduction.size
                val end = if (boundaryIndex + 1 < boundaries.size) boundaries[boundaryIndex + 1].start else normalized.length
                val title = boundary.title
                val titleEnd = normalized.indexOf('\n', boundary.start)
                val bodyStart = if (titleEnd < 0) end else (titleEnd + 1).coerceAtMost(end)
                val body = normalized.substring(bodyStart, end).trim()
                Chapter(
                    id = "$bookId:$index",
                    bookId = bookId,
                    index = index,
                    title = title,
                    content = body,
                )
            }
        }

        val book = Book(
            id = bookId,
            title = fileName,
            author = "本地书籍",
            source = BookSource.LOCAL,
        )
        return ParsedBook(book, chapters)
    }

    /** 章节标题 + 正文起始位置。 */
    private class Boundary(val title: String, val start: Int)

    private fun findChapterBoundaries(text: String): List<Boundary> {
        val result = mutableListOf<Boundary>()
        var searchFrom = 0
        while (true) {
            val found = findNextChapterTitle(text, searchFrom) ?: break
            result += found
            // 标题行通常独占一行，继续从标题行之后搜索。
            val newline = text.indexOf('\n', found.start)
            searchFrom = if (newline == -1) text.length else newline + 1
        }
        return result
    }

    /** 从 [from] 起查找下一个章节标题；找不到返回 null。 */
    private fun findNextChapterTitle(text: String, from: Int): Boundary? {
        // 章节标题优先匹配“独占一行”的形式，避免正文中误匹配。
        var index = from
        while (index <= text.length) {
            val lineEnd = text.indexOf('\n', index).let { if (it == -1) text.length else it }
            val line = text.substring(index, lineEnd).trim()
            if (line.isNotEmpty() && line.length <= 60 && isChapterTitle(line)) {
                return Boundary(line, index)
            }
            if (lineEnd >= text.length) break
            index = lineEnd + 1
        }
        return null
    }

    /** 判断一行是否为章节标题。 */
    internal fun isChapterTitle(line: String): Boolean {
        val trimmed = line.trim()
        if (markers.any { trimmed == it || trimmed.startsWith("$it ") || trimmed.startsWith("$it　") }) {
            return true
        }
        return chineseChapter.containsMatchIn(trimmed) || englishChapter.containsMatchIn(trimmed)
    }

    private companion object {
        val markers = listOf("序章", "序言", "楔子", "引子", "前言", "尾声", "后记", "番外")
        // “第一章风起” is a common heading, but “第一章的正文” is a reference.
        val chineseChapter = Regex("^第\\s*[0-9零一二三四五六七八九十百千两]+\\s*[章节回卷部篇]\\s*(?![\\s的])")
        val englishChapter = Regex("^chapter\\s+[0-9ivxlcdm]+\\b", RegexOption.IGNORE_CASE)
    }
}

/** 解析结果：一本书及其章节。 */
data class ParsedBook(
    val book: Book,
    val chapters: List<Chapter>,
)
