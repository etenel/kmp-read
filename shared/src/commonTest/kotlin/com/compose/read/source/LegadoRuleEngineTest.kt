package com.compose.read.source

import com.fleeksoft.ksoup.Ksoup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LegadoRuleEngineTest {
    private val engine = LegadoRuleEngine()
    private val books = """
        <section id="catalog">
          <article class="book"><a href="/book/one">第一本 &amp; 续篇</a><span>作者甲</span></article>
          <article class="book"><a href="../two">第二本</a><span>作者乙</span></article>
          <article class="book"><a href="/book/three">第三本</a><span>作者丙</span></article>
        </section>
    """.trimIndent()

    @Test
    fun givenBookList_whenApplyDefaultChain_thenExtractFieldsRelativeToEachRow() {
        val rows = engine.elements(books, "id.catalog@class.book")
        assertEquals(3, rows.size)
        assertEquals("第一本 & 续篇", engine.text(rows[0], "tag.a@text"))
        assertEquals("/book/one", engine.text(rows[0], "tag.a@href"))
        assertEquals("作者乙", engine.text(rows[1], "tag.span@text"))
    }

    @Test
    fun givenAttachedRow_whenExtractingFields_thenKeepsNodeScopeWithoutSerializing() {
        val page = Ksoup.parse("""<main class="outside"><section><h2>书名</h2><a href="/book">阅读</a></section></main>""")
        val row = RuleInput("", root = page.selectFirst("section")!!) { error("Attached node should not be serialized") }

        assertEquals("新名", engine.text(row, "tag.h2@text##^书##新"))
        assertEquals("书名", engine.text(row, "@css:section > h2@text"))
        assertEquals("", engine.text(row, "@css:.outside h2@text"))
        assertEquals("/book", engine.text(engine.elements(row, "tag.a").single(), "href"))
    }

    @Test
    fun givenSecondRow_whenSelectorDependsOnFragmentParent_thenUsesOriginalIsolatedScope() {
        val row = engine.elements(engine.input(books, ""), ".book.1").single()
        assertEquals("第二本", engine.text(row, "@css:article:first-child > a@text"))
        assertEquals("第二本", engine.text(row, "@css:body article a@text"))
    }

    @Test
    fun givenAnchorFragments_whenReadRootAttribute_thenPreservesLinksAndResolvesExplicitAbsoluteAttributes() {
        val rows = engine.elements(books, "@css:.book > a")
        assertEquals("../two", engine.text(rows[1], "href"))
        assertEquals("https://example.org/two", engine.text(rows[1], "abs:href", "https://example.org/list/page"))
    }

    @Test
    fun givenIndexes_whenApplyLegacyAndBracketRules_thenUsesCorrectOrderingAndInclusiveRanges() {
        assertEquals(listOf("第一本 & 续篇", "第三本"), engine.texts(books, "class.book.0:2@tag.a@text"))
        assertEquals(listOf("第三本", "第二本", "第一本 & 续篇"), engine.texts(books, "class.book[-1:0]@tag.a@text"))
        assertEquals(listOf("第二本", "第三本"), engine.texts(books, "class.book[!0]@tag.a@text"))
        assertEquals(listOf("第一本 & 续篇", "第二本", "第三本"), engine.texts(books, "class.book[0:2]@tag.a@text"))
        assertEquals("第二本", engine.text(books, "class.book!0:2@tag.a@text"))
        assertEquals(emptyList(), engine.elements(books, "class.book.20"))
    }

    @Test
    fun givenFallbackAndCombination_whenExtract_thenReturnsFirstNonEmptyOrMergedLists() {
        assertEquals("作者甲", engine.text(books, ".missing@text||class.book.0@tag.span@text"))
        assertEquals("第一本 & 续篇\n作者甲", engine.text(books, "class.book.0@tag.a@text&&class.book.0@tag.span@text"))
        assertEquals(
            listOf("第一本 & 续篇", "作者甲", "第二本", "作者乙", "第三本", "作者丙"),
            engine.texts(books, "tag.a@text%%tag.span@text"),
        )
    }

    @Test
    fun givenCssWithRuleDelimitersInAttribute_whenSelect_thenDoesNotSplitAttributeValue() {
        val html = """<a data-test="a@b&&c||d">目标</a><a>其他</a>"""
        assertEquals("目标", engine.text(html, """@css:a[data-test="a@b&&c||d"]@text"""))
        assertEquals("第一本 & 续篇", engine.text(books, "@CSS:.book:first-child > a@text"))
        assertEquals("作者乙", engine.text(books, "@@class.book.1@tag.span@text"))
    }

    @Test
    fun givenDuplicateLinks_whenReadAttributes_thenDeduplicatesButKeepsDuplicateText() {
        val html = """<a href="/one">相同</a><a href="/one">相同</a><a href="">空链接</a>"""
        assertEquals(listOf("/one"), engine.texts(html, "a@href"))
        assertEquals(listOf("相同", "相同", "空链接"), engine.texts(html, "a@text"))
    }

    @Test
    fun givenNestedText_whenUseOwnTextOrTextNodes_thenSeparatesOnlyDirectText() {
        val html = "<div>开头<b>嵌套</b>结尾</div>"
        assertEquals("开头结尾", engine.text(html, "div@ownText"))
        assertEquals("开头\n结尾", engine.text(html, "div@textNodes"))
        val row = engine.elements(html, "div").single()
        assertEquals("开头结尾", engine.text(row, "ownText"))
        assertEquals("开头\n结尾", engine.text(row, "textNodes"))
    }

    @Test
    fun givenHtmlAndAll_whenExtract_thenHtmlRemovesScriptsWhileAllKeepsOriginalMarkup() {
        val html = "<div>正文<script>广告()</script><style>.ad{}</style><p>下一段</p></div>"
        val cleaned = engine.text(html, "div@html")
        assertTrue(cleaned.startsWith("<div>"))
        assertFalse(cleaned.contains("script"))
        assertFalse(cleaned.contains("style"))
        assertTrue(engine.text(html, "div@all").contains("<script>"))
    }

    @Test
    fun givenSharedPageAndTableRows_whenExtractingSeveralFields_thenKeepsOriginalAndLimitsEachRow() {
        val html = """
            <table><tr><td><a href="/one">第一章 &amp; 序言</a><script>keep()</script></td></tr>
            <tr><td><a href="/two">第二章</a><style>.hint{}</style></td></tr></table>
        """.trimIndent()
        val page = engine.input(html, "https://example.org")
        assertFalse(engine.text(page, "table@html").contains("keep()"))
        assertTrue(engine.text(page, "table@all").contains("keep()"))
        val rows = engine.elements(page, "tr")
        assertEquals(listOf("/one", "/two"), rows.map { engine.text(it, "td a@href") })
        assertEquals("第一章 & 序言", engine.text(rows[0], "td a@text"))
        assertEquals("", engine.text(rows[0], """@css:a[href="/two"]@text"""))
        assertEquals("keep()", engine.text(rows[0], "##<script>(.*?)</script>##$1###"))
        assertFalse(engine.content(rows[0], "html").contains("keep()"))
        val links = engine.elements(page, "td a")
        assertEquals(listOf("第一章 & 序言", "第二章"), links.map { engine.text(it, "text") })
        assertEquals(listOf("/one", "/two"), links.map { engine.text(it, "href") })
    }

    @Test
    fun givenBodyMarkup_whenExtractContent_thenKeepsParagraphsAndDecodedEntitiesWithoutExecutableText() {
        val html = """
            <div id="content">第一行<br>第二行<p>下一段 &amp; &lt;标签&gt;</p>
              <script>广告()</script><style>.ad{}</style><p>末段&nbsp;内容</p>
            </div>
        """.trimIndent()
        val expected = "第一行\n第二行\n下一段 & <标签>\n末段 内容"
        assertEquals(expected, engine.content(html, "id.content@html"))
        assertEquals(expected, engine.content(html, "#content@text"))
        assertEquals("前言\n段落\n结尾", engine.content("前言<p>段落</p>结尾", "text"))
    }

    @Test
    fun givenRegexReplacement_whenExtract_thenSupportsGroupsAndFirstMatchExtraction() {
        val html = "<p>作者：张三，编号12，编号34</p>"
        assertEquals("张三，编号12，编号34", engine.text(html, "p@text##^作者：##"))
        assertEquals("12", engine.text(html, "p@text##编号(\\d+)##$1###"))
        assertEquals("", engine.text(html, "p@text##不存在##x###"))
        assertEquals("合并", engine.text("<p>甲</p><p>乙</p>", "p@text##甲\\n乙##合并"))
    }

    @Test
    fun givenStandaloneRegex_whenExtractingFieldsAndBody_thenMatchesOriginalMarkup() {
        val html = "<h1>星图</h1><p>第一段</p><p>第二段</p>"
        assertEquals("星图", engine.text(html, "##<h1>(.*?)</h1>##$1###"))
        assertEquals(listOf("第一段", "第二段"), engine.texts("第一段\n广告第二段", "##广告"))
        assertEquals("第一段\n第二段", engine.content(html, "##<h1>.*?</h1>"))
        assertEquals("", engine.content(html, "##<h2>(.*?)</h2>##$1###"))
    }

    @Test
    fun givenUnsupportedRules_whenExtract_thenReportsCapabilityInsteadOfReturningMisleadingEmptyData() {
        for (rule in listOf("@js:result", "<js>result</js>", "//div/text()", "@XPath://a", "@get:{name}", "p@text##广告##<js>result</js>")) {
            val error = assertFailsWith<IllegalArgumentException> { engine.text(books, rule) }
            assertTrue(error.message.orEmpty().contains("暂不支持"))
        }
    }

    @Test
    fun givenMalformedHtml_whenExtract_thenUsesHtmlParserRecovery() {
        assertEquals(listOf("一", "二"), engine.texts("<ul><li>一<li>二</ul>", "tag.li@text"))
    }

    @Test
    fun givenTableRows_whenExtractEachRow_thenPreservesTableCellsInHtmlFragments() {
        val rows = engine.elements("<table><tr><td>书名</td><td>作者</td></tr></table>", "tag.tr")
        assertEquals("作者", engine.text(rows.single(), "tag.td.1@text"))
    }
}
