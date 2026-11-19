package com.compose.read.source

import kotlin.test.Test
import kotlin.test.assertEquals

class BookTagsTest {
    private val engine = LegadoRuleEngine()

    @Test
    fun givenMultipleTagElements_whenReadKinds_thenKeepOrderAndMultiwordNames() {
        val html = """<div><b class="tag">Science Fiction，历史</b><b class="tag">都市｜历史、Sci-Fi/Fantasy</b></div>"""
        assertEquals(
            listOf("Science Fiction", "历史", "都市", "Sci-Fi/Fantasy"),
            extractBookTags(engine, engine.input(html, "https://books.test"), ".tag@text"),
        )
    }

    @Test
    fun givenUnsupportedOptionalKind_whenReadingStaticBook_thenTagsAreEmpty() {
        assertEquals(emptyList(), extractBookTags(engine, engine.input("<div>小说</div>", "https://books.test"), "@js:result"))
    }
}
