package com.compose.read.source

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class BookSourceParserTest {
    @Test
    fun givenLegadoExport_whenImport_thenAcceptsNullOptionalFieldsAndUnknownMetadata() {
        val json = """[{"bookSourceUrl":"https://example.org","bookSourceName":"书源","bookSourceType":0,"header":null,"enabled":true,"exploreUrl":null,"customButton":true,"ruleSearch":{"bookList":".book","name":"a@text","bookUrl":"a@href"},"ruleBookInfo":null,"ruleContent":{"content":"#content@html"}}]"""
        val source = BookSourceParser.parse(json).single()
        assertEquals("", source.header)
        assertEquals("", source.exploreUrl)
        assertEquals(".book", source.ruleSearch.bookList)
        assertEquals(source, BookSourceParser.parse(BookSourceParser.encode(source)).single())
    }

    @Test
    fun givenObjectAndSerializedRules_whenImport_thenNormalizesExportVariations() {
        val source = BookSourceParser.parse("""{"bookSourceUrl":"https://example.org","bookSourceName":"书源","header":{"User-Agent":"Reader"},"ruleToc":"{\"chapterList\":\"a\"}","exploreUrl":[{"title":"新书","url":"/new"}]}""").single()
        assertEquals("a", source.ruleToc.chapterList)
        assertEquals("Reader", sourceHeaders(source.header)["User-Agent"])
        assertTrue(source.exploreUrl.startsWith('['))
    }

    @Test
    fun givenLenientLegadoExport_whenImport_thenPreservesUnknownFieldsAndParsesSerializedRules() {
        val input = """[{bookSourceUrl:'https://books.test',bookSourceName:'书源',
            ruleSearch:"{name:'a@text',}", extra:{futureFlag:true},}]"""
        val entry = BookSourceParser.parseEntries(input).single()
        assertEquals("a@text", entry.source.ruleSearch.name)
        assertEquals("""{"futureFlag":true}""", entry.definition["extra"].toString())
    }

    @Test
    fun givenMalformedEntry_whenImport_thenReportsPositionAndRejectsWholeBatch() {
        val error = assertFailsWith<IllegalArgumentException> {
            BookSourceParser.parse("""[{"bookSourceUrl":"https://ok.test","bookSourceName":"正常"},{"bookSourceUrl":"https://bad.test","bookSourceName":""}]""")
        }
        assertTrue(error.message.orEmpty().contains("第 2 个"))
        assertFailsWith<IllegalArgumentException> { BookSourceParser.parse("[]") }
    }
}
