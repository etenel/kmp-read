package com.compose.read.source

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.test.*

class GeneralSourceRulesTest {
    @Test fun givenMixedRules_whenExecuting_thenPassesValuesBetweenStages() {
        val engine = LegadoRuleEngine()
        val session = SourceRuleSession(LegadoBookSource("https://books.test", "任意书源", jsLib = "function decorate(v){ return v + '！'; }"), engine)
        try {
            val input = session.input("<h1>书名</h1><a href='/chapter'>标题</a>", "https://books.test/book")
            assertEquals("书名！", engine.text(input, "h1@text<js>decorate(result)</js>"))
            assertEquals("书名", engine.text(input, "h1@text@put:{name:'h1@text'}"))
            assertEquals("书名/下一页", engine.text(input, "@get:{name}/{{'下一页'}}"))
            assertEquals("<h1>书名</h1>", engine.elements(input, "<js>org.jsoup.Jsoup.parse(result).select('h1')</js>").single().html)
            assertEquals("书名", engine.text(input, "@XPath://h1/text()"))
        } finally { session.close() }
    }

    @Test fun givenUnrelatedDomainsWithSameRules_whenDiscovering_thenExecutesOriginalScriptAndFollowsJson() = runTest {
        withContext(Dispatchers.Default) {
            for (domain in listOf("alpha.test", "other.invalid")) {
                val source = LegadoBookSource("https://$domain", "通用脚本源", exploreUrl = """@js:
                    var doc=org.jsoup.Jsoup.parse(java.ajax(source.key));
                    var links=doc.select('.tags a');
                    JSON.stringify(links.map(function(a){return {title:a.text(),url:a.attr('href')};}));
                """, ruleExplore = BookListRule(
                    bookList = """<js>JSON.parse(java.ajax(source.key+'/api?page='+page)).books</js>""",
                    name = "name@put:{saved:'name'}", bookUrl = """/book/{{java.getString('id')}}""",
                    intro = """@js:java.get('saved') + '简介'""",
                ))
                val http = HttpClient(MockEngine { request ->
                    assertEquals(domain, request.url.host)
                    when (request.url.encodedPath) {
                        "/" -> respond("<div class='tags'><a href='/placeholder'>历史</a></div>")
                        "/placeholder" -> respond("not found", HttpStatusCode.NotFound)
                        "/api" -> respond("""{"books":[{"id":7,"name":"小说"}]}""")
                        else -> error("Unexpected ${request.url}")
                    }
                })
                try {
                    val client = LegadoSourceClient(http)
                    val category = client.loadExploreCategories(source).single()
                    assertEquals("历史", category.title)
                    val result = client.explore(source, category.url).single()
                    assertEquals("https://$domain/book/7", result.bookUrl)
                    assertEquals("小说简介", result.intro)
                    assertEquals("小说", result.variable["saved"])
                    assertEquals(listOf("发现分类", "发现列表"), client.diagnostics(source.bookSourceUrl).map { it.stage })
                } finally { http.close() }
            }
        }
    }
}
