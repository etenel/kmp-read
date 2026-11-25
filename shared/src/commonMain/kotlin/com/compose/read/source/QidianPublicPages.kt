package com.compose.read.source

import com.fleeksoft.ksoup.Ksoup
import io.ktor.http.Url
import io.ktor.http.encodedPath
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** The imported 七点小说 rules point to retired endpoints. Read their official public pages. */
internal object QidianPublicPages {
    private const val ORIGIN = "https://m.qidian.com"
    private const val PAGE_DATA_ID = "vite-plugin-ssr_pageContext"
    private val jsonScriptType = Regex("""\s+type\s*=\s*(["'])application/json\1(?=\s|>)""", RegexOption.IGNORE_CASE)
    private val pageDataScript = Regex("""<script(?=\s)[^>]*\s+id\s*=\s*(["'])$PAGE_DATA_ID\1(?=\s|>)[^>]*>""", RegexOption.IGNORE_CASE)
    private val mainTag = Regex("""<main(?=\s|>)[^>]*>""", RegexOption.IGNORE_CASE)
    private val bookPath = Regex("/book/([0-9]+)/?")
    private val chapterPath = Regex("/chapter/([0-9]+)/([0-9]+)/?")
    private val rankPaths = listOf("yuepiao", "hotsales", "readindex", "newfans", "rec", "update", "sign", "newbook", "newauthor")
        .associate { "/majax/rank/${it}list" to "/rank/$it/" }
    private val recommendPaths = mapOf(
        "/webcommon/recommend/sanjianglist" to "/sanjiang/",
        "/majax/recommend/strongreclist" to "/strongrec/",
        "/majax/recommend/hotfreelist" to "/hotfree/",
        "/majax/recommend/freenewlist" to "/freenew/",
        "/majax/recommend/newbooklist" to "/newbook/",
        "/majax/recommend/bestselllist" to "/bestsell/",
    )

    private fun officialPath(source: LegadoBookSource, url: String): String? {
        if (source.bookSourceUrl.trimEnd('/') != "https://7xdian.com") return null
        val parsed = runCatching { Url(url) }.getOrNull() ?: return null
        return parsed.encodedPath.takeIf {
            parsed.protocol.name == "https" && parsed.host == "m.qidian.com" && parsed.port == 443 && parsed.user == null
        }
    }

    fun listingUrl(source: LegadoBookSource, ruleUrl: String): String? {
        val template = splitUrlOptions(ruleUrl).first
        if (!template.contains("cookie.getKey") || !source.ruleExplore.bookUrl.contains("{{$.bid}}")) return null
        val path = officialPath(source, template.substringBefore('?'))?.trimEnd('/')?.lowercase() ?: return null
        return (rankPaths[path] ?: recommendPaths[path])?.let { ORIGIN + it }
    }

    private fun pageData(input: RuleInput): JsonObject? {
        val html = input.html
        val tag = pageDataScript.findAll(html).lastOrNull { jsonScriptType.containsMatchIn(it.value) } ?: return null
        val start = tag.range.last + 1
        val end = html.indexOf("</script>", start, ignoreCase = true)
        if (end < 0) return null
        val root = BookSourceParser.json.parseToJsonElement(html.substring(start, end)) as? JsonObject
        return root?.objectAt("pageContext")?.objectAt("pageProps")?.objectAt("pageData")
    }

    private fun JsonObject.objectAt(key: String): JsonObject? = get(key) as? JsonObject

    private fun JsonObject.textAt(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull

    fun listingPayload(input: RuleInput): String {
        val data = checkNotNull(pageData(input)) { "七点小说的公开榜单暂时不可用，请重试" }
        return JsonObject(mapOf("data" to data)).toString()
    }

    fun bookId(source: LegadoBookSource, url: String): String? =
        officialPath(source, splitUrlOptions(url).first)?.let(bookPath::matchEntire)?.groupValues?.get(1)

    fun details(book: SourceBook, input: RuleInput, id: String): SourceBook {
        // The official detail page can embed megabytes of chapter markup after the metadata.
        val html = input.html
        val headEnd = html.indexOf("</head>", ignoreCase = true)
        val document = Ksoup.parse(if (headEnd >= 0) html.substring(0, headEnd + 7) else html.take(32_768), input.baseUrl)
        fun meta(key: String): String = document.selectFirst("meta[property='$key']")?.attr("content").orEmpty().trim()
        val name = meta("og:novel:book_name").ifBlank { meta("og:title") }
        check(name.isNotBlank()) { "没有找到七点小说的书籍详情" }
        return book.copy(
            name = name,
            author = meta("og:novel:author").ifBlank { book.author },
            intro = meta("og:description").ifBlank { book.intro },
            coverUrl = meta("og:image").takeIf(String::isNotBlank)?.let { resolveSourceUrl(ORIGIN, it) } ?: book.coverUrl,
            tocUrl = catalogUrl(id),
            tags = (listOf(meta("og:novel:category"), meta("og:novel:status")).filter(String::isNotBlank) + book.tags).distinct(),
            latestChapter = meta("og:novel:latest_chapter_name").ifBlank { book.latestChapter },
        )
    }

    fun catalogUrl(id: String) = "$ORIGIN/book/$id/catalog/"

    fun chapters(input: RuleInput, id: String): List<SourceChapter> {
        val data = checkNotNull(pageData(input)) { "没有找到七点小说的公开目录" }
        check(data.textAt("bookId") == id) { "七点小说的公开目录格式已变化" }
        val volumes = data["vs"] as? JsonArray ?: error("没有找到七点小说的公开目录")
        val chapters = volumes.flatMap { volume ->
            ((volume as? JsonObject)?.get("cs") as? JsonArray).orEmpty().mapNotNull { entry ->
                val chapter = entry as? JsonObject ?: return@mapNotNull null
                val name = chapter.textAt("cN")?.trim().orEmpty()
                val chapterId = chapter.textAt("id").orEmpty()
                if (name.isBlank() || chapterId.isEmpty() || !chapterId.all { it in '0'..'9' }) null
                else SourceChapter(name, "$ORIGIN/chapter/$id/$chapterId/")
            }
        }.distinctBy { it.url }
        check(chapters.isNotEmpty()) { "没有找到七点小说的公开目录" }
        return chapters
    }

    fun chapterFragment(input: RuleInput, id: String): String {
        val html = input.html
        val chapterId = Regex("""\s+id\s*=\s*(["'])c-$id\1(?=\s|>)""", RegexOption.IGNORE_CASE)
        val tag = mainTag.findAll(html).firstOrNull { chapterId.containsMatchIn(it.value) } ?: return ""
        val end = html.indexOf("</main>", tag.range.last + 1, ignoreCase = true)
        return if (end < 0) "" else html.substring(tag.range.first, end + 7)
    }

    fun chapterId(source: LegadoBookSource, url: String): String? =
        officialPath(source, splitUrlOptions(url).first)?.let(chapterPath::matchEntire)?.groupValues?.get(2)
}
