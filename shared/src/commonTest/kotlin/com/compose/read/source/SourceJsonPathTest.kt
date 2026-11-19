package com.compose.read.source

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SourceJsonPathTest {
    private val engine = LegadoRuleEngine()

    @Test
    fun givenJsonCatalog_whenQueryingNodes_thenSupportsRecursiveListsSlicesAndQuotedMembers() {
        val json = """
            {"outer":{"list":[{"name":"甲","id":1},{"name":"乙","id":2},{"name":"丙","id":3}]},
             "second":{"list":[{"name":"丁","id":4}]}, "title&&more":{"long.name":"类型"}}
        """.trimIndent()
        val books = engine.elements(engine.input(json, "https://books.test"), "$..list[*]")
        assertEquals(listOf("甲", "乙", "丙", "丁"), books.map { engine.text(it, "name") })
        assertEquals(listOf("丙", "乙", "甲"), engine.texts(json, "@json:$.outer.list[::-1].name"))
        assertEquals(listOf("甲", "丙"), engine.texts(json, "$.outer.list[:3:2].name"))
        assertEquals(listOf("丙", "甲"), engine.texts(json, "$.outer.list[-1,0].name"))
        assertEquals(listOf("乙", "丙"), engine.texts(json, "$.outer.list[1:].name"))
        assertEquals(listOf("甲", "乙", "丙"), engine.texts(json, "$.outer.list.[*].name"))
        assertEquals("类型", engine.text(json, "$['title&&more']['long.name']"))
        assertEquals("丙", engine.text(json, "$.missing||$.outer.list[-1].name"))
        assertEquals(listOf("甲", "乙"), engine.texts(json, "$.outer.list[0,1]['name']&&$.blank"))
    }

    @Test
    fun givenJsonTemplates_whenResolvingUrls_thenEncodesOnlyInterpolatedComponents() {
        val data = engine.input("""{"id":"甲/b&admin=1","url":"/ready?a=1&b=2","missing":null,"label":"冒险","tags":["短篇","原创"]}""", "https://books.test")
        assertEquals("/book/%E7%94%B2%2Fb%26admin%3D1?fixed=true", engine.text(data, "/book/{$.id}?fixed=true", forUrl = true))
        assertEquals("/ready?a=1&b=2", engine.text(data, "{{$.url}}", forUrl = true))
        assertEquals("/ready?a=1&b=2", engine.text(data, "/book/{$.missing}||$.url", forUrl = true))
        assertEquals(listOf("冒险", "短篇", "原创"), engine.texts(data, "@json:{$.label}&&{$.tags[*]}"))
        assertFailsWith<IllegalArgumentException> { engine.text(data, "/x/{{java.evaluate(key)}}", forUrl = true) }
    }

    @Test
    fun givenJsonBody_whenReading_thenPreservesPlainTextAndSanitizesHtmlParagraphs() {
        val response = """{"data":{"paragraphs":["第一段 <数学>","<p>第二段&amp;注释</p><script>ignore()</script>","第三段\n接行"]}}"""
        assertEquals("第一段 <数学>\n第二段&注释\n第三段\n接行", engine.content(response, "$.data.paragraphs"))
        assertEquals(listOf("第一段 <数学>", "<p>第二段&amp;注释</p><script>ignore()</script>", "第三段\n接行"),
            engine.texts(response, "$.data.paragraphs"))
        assertEquals("", engine.content(response, "$.data"))
        assertTrue(assertFailsWith<IllegalArgumentException> { engine.text("<p>not JSON</p>", "@json:$.name") }
            .message.orEmpty().contains("JSON 响应"))
        assertTrue(assertFailsWith<IllegalArgumentException> { engine.text(response, "$.data.paragraphs[?(@)]") }
            .message.orEmpty().contains("过滤"))
    }
}
