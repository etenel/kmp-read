package com.compose.read.source

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SourceUrlTest {
    @Test
    fun givenLegacyCharsetTemplates_whenExpanding_thenPreservesEncodedBytesAndKeepsOtherScriptsDisabled() {
        assertEquals("/s?q=%95%32%82%36", expandSourceTemplate("/s?q={{key}}", "𠀀", 1, encoding = SourceEncoding.GB18030))
        assertEquals("/s?q=%B7%E7%D1%A9", expandSourceTemplate("/s?q={{java.encodeURI(key,'gb2312')}}", "风雪", 1))
        assertEquals("/s?q=%B7%E7%D1%A9", expandSourceTemplate("/s?q={{ java.encodeURI( key, \"GBK\" ) }}", "风雪", 1))
        assertFailsWith<IllegalArgumentException> { expandSourceTemplate("/s?q={{java.encodeURI(getKey(),'gbk')}}", "风雪", 1) }
    }
    @Test
    fun givenRelativeLinks_whenResolve_thenPreservesQueriesAndNormalizesPaths() {
        assertEquals("https://site.test/a/chapter?q=1", resolveSourceUrl("https://site.test/a/b/toc", "../chapter?q=1#top"))
        assertEquals("https://site.test/a/b/toc?page=2", resolveSourceUrl("https://site.test/a/b/toc?page=1", "?page=2"))
        assertEquals("https://cdn.test/c.jpg", resolveSourceUrl("https://site.test/a", "//cdn.test/c.jpg"))
        assertEquals("https://site.test/x", resolveSourceUrl("https://site.test/a/b", "../../../../x"))
        assertEquals("https://site.test/?redirect=/abc/../x", resolveSourceUrl("https://site.test", "https://site.test?redirect=/abc/../x#top"))
        assertEquals("https://site.test/a?url=/abc", resolveSourceUrl("https://site.test/a?url=/abc", "#anchor"))
        assertFailsWith<IllegalArgumentException> { resolveSourceUrl("https://site.test", "javascript:alert(1)") }
    }

    @Test
    fun givenKeyAndPageTemplate_whenExpand_thenEncodesKeyAndRejectsScripts() {
        assertEquals("/s?q=%E4%B8%AD%20%26&p=2", expandSourceTemplate("/s?q={{key}}&p={{page}}", "中 &", 2))
        assertEquals("/list_2.html", expandSourceTemplate("/list<,_{{page}}>.html", "", 2))
        assertEquals("/s?p=0", expandSourceTemplate("/s?p={{page-1}}", "", 1))
        assertFailsWith<IllegalArgumentException> { expandSourceTemplate("/s?p={{page-2}}", "", 1) }
        assertFailsWith<IllegalArgumentException> { expandSourceTemplate("@js:java.ajax(url)", "", 1) }
    }

    @Test
    fun givenRuleLikeKeyword_whenExpand_thenKeepsItAsLiteralData() {
        val key = "<小说>/{{word}} @js: <js>"
        assertEquals(key, expandSourceTemplate("{{key}}", key, 1, encodeKey = false))
        assertEquals("第二页:$key", expandSourceTemplate("<首页,第二页>:{{key}}", key, 2, encodeKey = false))
        assertEquals("%3C%E5%B0%8F%E8%AF%B4%3E%2F%7B%7Bword%7D%7D%20%40js%3A%20%3Cjs%3E", expandSourceTemplate("{{key}}", key, 1))
        assertFailsWith<IllegalArgumentException> {
            expandSourceTemplate("{{key}}/{{word}}", "正常关键词", 1, encodeKey = false)
        }
    }
}
