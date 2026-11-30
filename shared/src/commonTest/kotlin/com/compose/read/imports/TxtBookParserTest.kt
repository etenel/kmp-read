package com.compose.read.imports

import com.compose.read.model.BookSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TxtBookParserTest {

    private val parser = TxtBookParser()

    @Test
    fun givenOpeningTextBeforeHeading_whenParse_thenPreservesItAsIntroduction() {
        val parsed = parser.parse("开场正文。\n\n第一章 起点\n后续正文。", "样书")
        assertEquals(listOf("序言", "第一章 起点"), parsed.chapters.map { it.title })
        assertEquals(listOf("开场正文。", "后续正文。"), parsed.chapters.map { it.content })
        assertEquals(listOf(0, 1), parsed.chapters.map { it.index })
        assertEquals(listOf("local:样书:0", "local:样书:1"), parsed.chapters.map { it.id })
    }

    @Test
    fun givenOnlyWhitespaceBeforeHeading_whenParse_thenDoesNotCreateEmptyIntroduction() {
        val parsed = parser.parse("  \n\n第一章 起点\n正文。", "样书")
        assertEquals(1, parsed.chapters.size)
        assertEquals("正文。", parsed.chapters.single().content)
    }

    @Test
    fun givenMarkedText_whenParse_thenSplitsIntoChapters() {
        val content = """
            第一章 起
            这是第一章的内容。
            第二章 承
            这是第二章的内容。
            第三章 转
            这是第三章的内容。
        """.trimIndent()

        val parsed = parser.parse(content, "三国演义")

        assertEquals("local:三国演义", parsed.book.id)
        assertEquals(BookSource.LOCAL, parsed.book.source)
        assertEquals(3, parsed.chapters.size)
        assertEquals("第一章 起", parsed.chapters[0].title)
        assertEquals("这是第一章的内容。", parsed.chapters[0].content)
        assertEquals(1, parsed.chapters[1].index)
    }

    @Test
    fun givenTextWithoutMarkers_whenParse_thenSingleChapter() {
        val content = "没有章节标记的一段长文本。"

        val parsed = parser.parse(content, "随笔")

        assertEquals(1, parsed.chapters.size)
        assertEquals("随笔", parsed.chapters[0].title)
        assertEquals(content, parsed.chapters[0].content)
    }

    @Test
    fun givenEnglishChapterMarkers_whenParse_thenSplits() {
        val content = "Chapter 1 Intro\nbody one\nChapter 2 More\nbody two"

        val parsed = parser.parse(content, "novel")

        assertEquals(2, parsed.chapters.size)
        assertEquals("Chapter 1 Intro", parsed.chapters[0].title)
        assertTrue(parsed.chapters[1].content.contains("body two"))
    }

    @Test
    fun givenMixedText_whenIsChapterTitle_thenDetectsMarkers() {
        assertTrue(parser.isChapterTitle("第一章 风起"))
        assertTrue(parser.isChapterTitle("第 12 章"))
        assertTrue(parser.isChapterTitle("楔子"))
        assertTrue(parser.isChapterTitle("Chapter 5"))
        assertTrue(parser.isChapterTitle("第十二章风起"))
        assertTrue(parser.isChapterTitle("Chapter IV: Into the woods"))
        assertFalse(parser.isChapterTitle("这是正文内容，提到第一章的说法"))
        assertFalse(parser.isChapterTitle("第一章的说法"))
        assertFalse(parser.isChapterTitle("第一章 的说法"))
        assertFalse(parser.isChapterTitle("Chapter lives long"))
    }
}
