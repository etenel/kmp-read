package com.compose.read.source

import com.compose.read.network.createHttpClient
import com.compose.read.network.sourceTransportUrl
import com.compose.read.network.sourceWireUrl
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.headers
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.takeFrom
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** 按书源规则直接访问网站，解析列表、详情、目录与正文。 */
class LegadoSourceClient(
    private val client: HttpClient = createHttpClient(),
    private val engine: LegadoRuleEngine = LegadoRuleEngine(),
) {
    private val detailResponses = linkedMapOf<DetailResponseKey, DetailResponse>()
    private val detailResponsesLock = Mutex()

    suspend fun downloadSources(url: String): String {
        val resolved = resolveSourceUrl(url, url)
        val response = requestPage(resolved, "GET", emptyMap(), "", false, SourceEncoding.UTF8)
        check(response.status.value in 200..299) { "书源下载失败：HTTP ${response.status.value}" }
        return response.bodyAsText()
    }

    fun exploreCategories(source: LegadoBookSource): List<ExploreCategory> = parseExploreCategories(source)

    suspend fun search(source: LegadoBookSource, key: String, page: Int = 1): List<SourceBook> {
        require(source.searchUrl.isNotBlank()) { "此书源没有搜索地址" }
        val document = fetch(source, source.searchUrl, source.bookSourceUrl, key, page)
        val detailPattern = source.bookUrlPattern.takeIf(String::isNotBlank)?.toRegex()
        if (detailPattern?.matches(document.url) == true) {
            return listOfNotNull(detailSearchResult(source, document, key, matchedUrl = true))
        }
        val rule = source.ruleSearch
        val items = engine.elements(document.input, rule.bookList)
        if (items.isEmpty()) {
            if (detailPattern != null) return emptyList()
            return listOfNotNull(detailSearchResult(source, document, key, matchedUrl = false))
        }
        return parseBooks(source, rule, document, items)
    }

    suspend fun explore(source: LegadoBookSource, url: String, page: Int = 1): List<SourceBook> {
        require(source.enabledExplore) { "此书源已停用发现" }
        val rule = source.ruleExplore.takeIf { it.bookList.isNotBlank() } ?: source.ruleSearch
        require(rule.bookList.isNotBlank()) { "此书源没有发现或搜索列表规则" }
        val publicUrl = QidianPublicPages.listingUrl(source, url)
        if (publicUrl != null && page > 1) return emptyList()
        val document = fetch(source, publicUrl ?: url, source.bookSourceUrl, page = page).let {
            if (publicUrl == null) it else it.copy(input = engine.input(QidianPublicPages.listingPayload(it.input), it.url))
        }
        return parseBooks(source, rule, document, engine.elements(document.input, rule.bookList))
    }

    suspend fun bookInfo(source: LegadoBookSource, book: SourceBook): SourceBook {
        val page = fetch(source, book.bookUrl, source.bookSourceUrl)
        return bookInfo(source, book, page).also { detail ->
            if (detail.tocUrl == page.requestRuleUrl && page.canReuse) rememberDetail(source, book.bookUrl, page)
        }
    }

    internal suspend fun loadBookWithChapters(
        source: LegadoBookSource, book: SourceBook, reuseRecentDetail: Boolean = true,
    ): Pair<SourceBook, List<SourceChapter>> {
        val knownDirectory = book.tocUrl ?: qidianCatalogId(source, book.bookUrl)?.let(QidianPublicPages::catalogUrl)
        val recent = if (reuseRecentDetail) takeDetail(source, book.bookUrl, knownDirectory) else null
        if (knownDirectory != null) {
            val entry = book.copy(tocUrl = knownDirectory)
            return entry to chapters(source, entry, recent)
        }
        val detailPage = recent ?: fetch(source, book.bookUrl, source.bookSourceUrl)
        val detail = bookInfo(source, book, detailPage)
        return detail to chapters(source, detail, detailPage)
    }

    private suspend fun rememberDetail(source: LegadoBookSource, bookUrl: String, page: WebDocument) {
        val html = page.input.html
        if (html.length > MAX_REUSABLE_DETAIL_CHARS || hasCookies(page.url)) return
        val key = DetailResponseKey(source, bookUrl)
        detailResponsesLock.withLock {
            detailResponses.values.removeAll { it.savedAt.elapsedNow() >= DETAIL_MAX_AGE }
            detailResponses.remove(key)
            if (detailResponses.size >= MAX_RECENT_DETAILS) detailResponses.remove(detailResponses.keys.first())
            detailResponses[key] = DetailResponse(html, page.url, page.encoding, TimeSource.Monotonic.markNow())
        }
    }

    private suspend fun takeDetail(source: LegadoBookSource, bookUrl: String, tocUrl: String?): WebDocument? {
        val key = DetailResponseKey(source, bookUrl)
        val entry = detailResponsesLock.withLock {
            val cached = detailResponses[key] ?: return@withLock null
            if (cached.savedAt.elapsedNow() >= DETAIL_MAX_AGE) {
                detailResponses.remove(key)
                return@withLock null
            }
            if (tocUrl != null && tocUrl != cached.url) return@withLock null
            detailResponses.remove(key)
        } ?: return null
        if (hasCookies(entry.url)) return null
        // Each operation owns its own DOM; the handoff contains only immutable response text.
        return WebDocument(engine.input(entry.html, entry.url), entry.url, entry.url, entry.encoding)
    }

    private suspend fun hasCookies(url: String): Boolean = client.pluginOrNull(HttpCookies)
        ?.get(Url(url))?.isNotEmpty() == true

    private fun bookInfo(source: LegadoBookSource, book: SourceBook, document: WebDocument): SourceBook {
        val rule = source.ruleBookInfo
        if ("baseUrl.match" in rule.coverUrl) {
            QidianPublicPages.bookId(source, document.url)?.let { return QidianPublicPages.details(book, document.input, it) }
        }
        val scope = detailScope(document, rule) ?: error("书籍详情预处理规则没有匹配内容")
        return parseDetails(book, rule, document, scope)
    }

    private fun detailScope(document: WebDocument, rule: BookInfoRule): RuleInput? =
        if (rule.init.isBlank()) document.input else engine.elements(document.input, rule.init).firstOrNull()

    private fun detailSearchResult(
        source: LegadoBookSource, document: WebDocument, key: String, matchedUrl: Boolean,
    ): SourceBook? {
        val rule = source.ruleBookInfo
        val scope = detailScope(document, rule) ?: return null
        val name = extract(scope, rule.name).takeIf(String::isNotBlank) ?: return null
        val book = SourceBook(source.bookSourceUrl, document.requestRuleUrl, name)
        val details = parseDetails(book, rule, document, scope, knownName = name)
        // 搜索提示页也可能包含 h1。由已命中的详情选择器、元数据或内嵌目录确认。
        val identified = matchedUrl || rule.init.isNotBlank() || name.equals(key.trim(), ignoreCase = true) ||
            details.author.isNotBlank() || details.tags.isNotEmpty() || !details.coverUrl.isNullOrBlank() ||
            details.intro.isNotBlank() || details.tocUrl != document.requestRuleUrl
        if (identified) return details
        val chapterList = source.ruleToc.chapterList.removePrefix("-")
        return details.takeIf {
            chapterList.isNotBlank() && engine.elements(document.input, chapterList).isNotEmpty()
        }
    }

    private fun parseDetails(
        book: SourceBook, rule: BookInfoRule, document: WebDocument, scope: RuleInput, knownName: String? = null,
    ): SourceBook {
        fun field(value: String): String = extract(scope, value)
        val cover = extract(scope, rule.coverUrl, forUrl = true)
        val toc = extract(scope, rule.tocUrl, forUrl = true)
        return book.copy(
            name = knownName ?: field(rule.name).ifBlank { book.name },
            author = field(rule.author).ifBlank { book.author },
            coverUrl = if (cover.isBlank()) book.coverUrl else resolveSourceUrl(document.url, cover),
            intro = field(rule.intro).ifBlank { book.intro },
            tocUrl = if (toc.isBlank()) book.tocUrl ?: document.requestRuleUrl else resolveRuleUrl(document.url, toc),
            tags = (book.tags + extractBookTags(engine, scope, rule.kind)).distinct(),
            latestChapter = field(rule.lastChapter).ifBlank { book.latestChapter },
        )
    }

    private fun qidianCatalogId(source: LegadoBookSource, bookUrl: String): String? =
        if ("wxapp.qidian.com/api/book/categoryV2" in source.ruleToc.chapterList) QidianPublicPages.bookId(source, bookUrl)
        else null

    suspend fun chapters(source: LegadoBookSource, book: SourceBook): List<SourceChapter> = chapters(source, book, null)

    private suspend fun chapters(
        source: LegadoBookSource, book: SourceBook, detailPage: WebDocument?,
    ): List<SourceChapter> {
        val rule = source.ruleToc
        qidianCatalogId(source, book.bookUrl)?.let { id ->
            val catalog = fetch(source, QidianPublicPages.catalogUrl(id), source.bookSourceUrl)
            return QidianPublicPages.chapters(catalog.input, id)
        }
        require(rule.chapterList.isNotBlank()) { "此书源没有目录列表规则" }
        require(rule.preUpdateJs.isBlank() && rule.formatJs.isBlank()) { "此目录规则需要 JavaScript，暂不支持" }
        val reverse = rule.chapterList.startsWith('-')
        val listRule = rule.chapterList.removePrefix("-")
        val titleRule = rule.chapterName.ifBlank { "text" }
        val urlRule = rule.chapterUrl.ifBlank { "href" }
        val result = linkedMapOf<String, SourceChapter>()
        val pending = ArrayDeque<String>()
        pending.add(book.tocUrl ?: book.bookUrl)
        val visited = mutableSetOf<String>()
        var last: WebDocument? = null
        var pages = 0
        while (pending.isNotEmpty()) {
            val url = pending.removeFirst()
            if (!visited.add(url)) continue
            require(++pages <= MAX_PAGES) { "目录分页超过 $MAX_PAGES 页，请检查 nextTocUrl 规则" }
            // Only reuse the first page if the URL and all request options match.
            val cached = detailPage?.takeIf { last == null && it.requestRuleUrl == url }
            val document = cached ?: fetch(source, url, source.bookSourceUrl, previousPage = last)
            last = document
            visited.add(document.url)
            visited.add(document.requestRuleUrl)
            for (item in engine.elements(document.input, listRule)) {
                val volume = extract(item, rule.isVolume)
                if (volume.isNotBlank() && volume != "false" && volume != "0") continue
                val title = extract(item, titleRule)
                val link = extract(item, urlRule, forUrl = true)
                if (title.isBlank() || link.isBlank() || link.startsWith('#')) continue
                val chapterUrl = resolveRuleUrl(document.url, link)
                if (chapterUrl !in result) result[chapterUrl] = SourceChapter(title, chapterUrl)
            }
            nextPages(document, rule.nextTocUrl).filterNot { it in visited }.forEach(pending::addLast)
        }
        require(result.isNotEmpty()) { "目录规则没有解析到章节，请检查书源规则" }
        return result.values.toList().let { if (reverse) it.reversed() else it }
    }

    suspend fun content(source: LegadoBookSource, url: String, nextChapterUrl: String? = null): String {
        val rule = source.ruleContent
        if (rule.content.contains("main#c-")) {
            QidianPublicPages.chapterId(source, url)?.let { id ->
                val document = fetch(source, url, source.bookSourceUrl)
                val fragment = QidianPublicPages.chapterFragment(document.input, id)
                val body = if (fragment.isBlank()) "" else engine.content(fragment, "main#c-$id@html", document.url)
                check(body.isNotBlank()) { "原站未提供此章节的公开正文，可能需要登录或解锁" }
                return body
            }
        }
        require(rule.content.isNotBlank()) { "此书源没有正文规则" }
        require(rule.webJs.isBlank() && rule.sourceRegex.isBlank()) { "此正文规则需要 WebView，暂不支持" }
        val firstUrl = resolveRuleUrl(source.bookSourceUrl, url)
        val boundary = nextChapterUrl?.takeIf(String::isNotBlank)?.let {
            pageKey(resolveRuleUrl(splitUrlOptions(firstUrl).first, it))
        }
        val pending = ArrayDeque<String>()
        pending.add(firstUrl)
        val visited = mutableSetOf<PageKey>()
        val paragraphs = mutableListOf<String>()
        var requestedPages = 0
        var last: WebDocument? = null
        while (pending.isNotEmpty()) {
            val next = pending.removeFirst()
            val requestKey = pageKey(next)
            if (!visited.add(requestKey) || (requestedPages > 0 && requestKey == boundary)) continue
            require(++requestedPages <= MAX_PAGES) { "正文分页超过 $MAX_PAGES 页，请检查 nextContentUrl 规则" }
            val document = fetch(source, next, source.bookSourceUrl, previousPage = last)
            val finalKey = pageKey(document.requestRuleUrl)
            if (requestedPages > 1 && finalKey == boundary) continue
            if (finalKey != requestKey && !visited.add(finalKey)) continue
            last = document
            val text = replaceContent(engine.content(document.input, rule.content), rule.replaceRegex)
            require(text.isNotBlank()) { "正文规则没有解析到内容，请检查书源或网站是否需要登录" }
            paragraphs.add(text.trim())
            nextPages(document, rule.nextContentUrl).forEach(pending::addLast)
        }
        return paragraphs.joinToString("\n\n")
    }

    private fun parseBooks(
        source: LegadoBookSource, rule: BookListRule, document: WebDocument, items: List<RuleInput>,
    ): List<SourceBook> {
        require(rule.name.isNotBlank() && rule.bookUrl.isNotBlank()) { "书籍列表需要 name 和 bookUrl 规则" }
        return items.mapNotNull { item ->
            val name = extract(item, rule.name)
            val link = extract(item, rule.bookUrl, forUrl = true)
            if (name.isBlank() || link.isBlank()) return@mapNotNull null
            val cover = extract(item, rule.coverUrl, forUrl = true)
            SourceBook(
                sourceUrl = source.bookSourceUrl,
                bookUrl = resolveRuleUrl(document.url, link),
                name = name,
                author = extract(item, rule.author),
                coverUrl = cover.takeIf { it.isNotBlank() }?.let { resolveSourceUrl(document.url, it) },
                intro = extract(item, rule.intro),
                tags = extractBookTags(engine, item, rule.kind),
                latestChapter = extract(item, rule.lastChapter),
            )
        }.distinctBy { it.bookUrl }
    }

    private fun extract(input: RuleInput, rule: String, forUrl: Boolean = false): String =
        if (rule.isBlank()) "" else engine.text(input, rule, forUrl).trim()

    private fun nextPages(document: WebDocument, rule: String): List<String> =
        if (rule.isBlank()) emptyList() else engine.texts(document.input, rule, forUrl = true)
            .filter { it.isNotBlank() && !it.startsWith('#') }
            .map { resolveRuleUrl(document.url, it) }.distinct()

    private suspend fun fetch(
        source: LegadoBookSource,
        ruleUrl: String,
        baseUrl: String,
        key: String = "",
        page: Int = 1,
        previousPage: WebDocument? = null,
    ): WebDocument {
        require(source.enabled) { "此书源已停用" }
        require(source.bookSourceType == 0) { "暂只支持文本书源" }
        val (urlPart, options) = splitUrlOptions(ruleUrl)
        val unsupported = options.keys - setOf("method", "body", "headers", "charset", "webView", "type")
        require(unsupported.isEmpty()) { "暂不支持 URL 参数：${unsupported.joinToString()}" }
        require(options["webView"].sourceString() !in setOf("true", "1")) { "此书源需要 WebView，暂不支持" }
        val label = options["charset"].sourceString().trim()
        val charset = label.takeIf(String::isNotEmpty)?.let {
            requireNotNull(sourceEncoding(it)) { "暂不支持 $it 编码的书源请求" }
        } ?: SourceEncoding.UTF8
        val expanded = expandSourceTemplate(resolveCookieTemplates(urlPart, baseUrl), key, page, encoding = charset)
        val url = resolveSourceUrl(baseUrl, expanded)
        val method = options["method"].sourceString().ifBlank { "GET" }.uppercase()
        require(method == "GET" || method == "POST") { "暂不支持 $method 请求" }
        val requestHeaders = sourceHeaders(source.header).toMutableMap()
        if (!sameOrigin(source.bookSourceUrl, url)) {
            requestHeaders.keys.removeAll { it.lowercase() in credentialHeaders }
        }
        options["headers"]?.let { requestHeaders.putAll(sourceHeaders(it.sourceString())) }
        val body = options["body"].sourceString()
        val isJsonBody = body.trimStart().startsWith('{') || body.trimStart().startsWith('[')
        val requestBody = if (isJsonBody && !body.contains("{{") && !body.contains('<') && !body.contains("@js:", true)) {
            body
        } else if (isJsonBody) {
            // JSON 字符串中的关键词由 JSON 序列化转义，不使用 URL 编码。
            fun replaceJson(element: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement = when (element) {
                is JsonObject -> JsonObject(element.mapValues { replaceJson(it.value) })
                is JsonArray -> JsonArray(element.map(::replaceJson))
                is JsonPrimitive -> if (element.isString) JsonPrimitive(expandSourceTemplate(element.content, key, page, false)) else element
            }
            replaceJson(BookSourceParser.json.parseToJsonElement(body)).toString()
        } else {
            encodeLiteralNonAscii(expandSourceTemplate(body, key, page, encoding = charset), charset)
        }
        val response = requestPage(url, method, requestHeaders, requestBody, isJsonBody, charset)
        check(response.status.value in 200..299) { "网站请求失败：HTTP ${response.status.value}" }
        val finalRequest = response.call.request
        val finalUrl = sourceWireUrl(finalRequest.url.toString())
        val previousEncoding = previousPage?.takeIf { sameOrigin(it.url, finalUrl) }?.encoding
        val decoded = decodeSourcePage(response.body<ByteArray>(), response.headers["Content-Type"].orEmpty(), charset, previousEncoding)
        // 详情页也可直接充当目录页。重放时保留 POST/请求头等参数，并以重定向后的地址为准。
        // 若重定向已将请求变为 GET，则目录也使用 GET，避免重新提交原来的 POST。
        val finalOptions = if (options.isEmpty()) options else JsonObject(options.toMutableMap().apply {
            if (finalRequest.method == HttpMethod.Get) remove("method") else put("method", JsonPrimitive(finalRequest.method.value))
            if (!sameOrigin(url, finalUrl)) remove("headers")
            if (finalRequest.method != HttpMethod.Post) remove("body")
            else if ("body" in options) {
                // 目录重放时保留已展开的 POST。JSON 转义使用户输入的 {{…}} 或 <…> 保持普通文字。
                val literalBody = if (isJsonBody) requestBody
                    .replace("{{", "\\u007b\\u007b").replace("<", "\\u003c").replace("@", "\\u0040")
                    else requestBody
                put("body", JsonPrimitive(literalBody))
            }
        })
        val requestRuleUrl = if (finalOptions.isEmpty()) finalUrl else "$finalUrl,$finalOptions"
        val cacheDirectives = response.headers.getAll(HttpHeaders.CacheControl).orEmpty()
            .flatMap { it.split(',') }.map { it.substringBefore('=').trim().lowercase() }
        val canReuse = method == "GET" && options.isEmpty() && url == finalUrl &&
            requestHeaders.keys.none { it.lowercase() in credentialHeaders } &&
            credentialHeaders.none { finalRequest.headers.contains(it) } &&
            !response.headers.contains(HttpHeaders.SetCookie) && cacheDirectives.none { it in nonReusableCacheDirectives } &&
            response.headers[HttpHeaders.Vary]?.trim() != "*"
        return WebDocument(engine.input(decoded.text, finalUrl), finalUrl, requestRuleUrl, decoded.encoding, canReuse)
    }

    private suspend fun resolveCookieTemplates(template: String, baseUrl: String): String {
        if (!cookieTemplate.containsMatchIn(template)) return template
        val queryStart = template.indexOf('?')
        val request = Url(resolveSourceUrl(baseUrl, cookieTemplate.replace(template, "cookie-template")))
        val jar = client.pluginOrNull(HttpCookies)
        return buildString {
            var end = 0
            for (match in cookieTemplate.findAll(template)) {
                val index = match.range.first
                val parameter = template.substring(0, index).substringAfterLast('&').substringAfterLast('?')
                require(queryStart in 0 until index && '#' !in template.substring(0, index) && '=' in parameter) {
                    "Cookie 模板只能用于 URL 的查询参数值"
                }
                val siteAddress = match.groupValues[2]
                require(siteAddress.startsWith("https://", true)) { "Cookie 模板需要 HTTPS 网站地址" }
                val site = Url(siteAddress)
                require(request.protocol.name == "https" && site.protocol.name == "https" &&
                    site.user == null && request.user == null && request.port == site.port &&
                    (request.host.equals(site.host, true) || request.host.endsWith(".${site.host}", true))) {
                    "Cookie 模板只能读取当前网站的 Cookie"
                }
                val name = match.groupValues[4]
                val value = jar?.get(site)?.firstOrNull { it.name == name && it.httpOnly.not() }?.let { candidate ->
                    jar.get(request).firstOrNull { it == candidate }?.value
                }.orEmpty()
                append(template, end, index).append(encodeSourceValue(value, SourceEncoding.UTF8))
                end = match.range.last + 1
            }
            append(template, end, template.length)
        }
    }

    private suspend fun requestPage(
        url: String, method: String, requestHeaders: Map<String, String>, body: String, jsonBody: Boolean,
        charset: SourceEncoding,
    ): HttpResponse {
        var target = url
        var currentMethod = HttpMethod.parse(method)
        var forwardedHeaders = requestHeaders
        repeat(11) {
            val response = client.request(sourceTransportUrl(target)) {
                expectSuccess = false
                this.method = currentMethod
                headers {
                    forwardedHeaders.forEach { (name, value) -> append(name, value) }
                    if (forwardedHeaders.keys.none { it.equals("User-Agent", true) }) append("User-Agent", "Mozilla/5.0 kmpRead/1.0")
                    if (currentMethod == HttpMethod.Post && forwardedHeaders.keys.none { it.equals("Content-Type", true) }) {
                        append("Content-Type", if (jsonBody) "application/json; charset=UTF-8"
                            else "application/x-www-form-urlencoded; charset=${charset.label}")
                    }
                }
                if (currentMethod == HttpMethod.Post) setBody(body)
            }
            val status = response.status.value
            if (status !in redirectStatuses) return response
            val location = response.headers["Location"] ?: error("网站重定向未提供目标地址")
            val from = sourceWireUrl(response.call.request.url.toString())
            target = resolveSourceUrl(from, location)
            check(!from.startsWith("https:", true) || target.startsWith("https:", true)) { "网站重定向到不安全的 HTTP 地址" }
            val sameOrigin = sameOrigin(from, target)
            if (currentMethod == HttpMethod.Post && (status == 307 || status == 308)) {
                check(sameOrigin) { "无法向其他站点转发书源 POST 请求" }
            } else if (currentMethod == HttpMethod.Post) {
                currentMethod = HttpMethod.Get
                forwardedHeaders = forwardedHeaders.filterKeys {
                    !it.equals("Content-Type", true) && !it.equals("Content-Length", true)
                }
            }
            if (!sameOrigin) forwardedHeaders = emptyMap()
        }
        error("网站重定向次数过多")
    }

    private fun sameOrigin(first: String, second: String): Boolean {
        val a = runCatching { URLBuilder().takeFrom(first) }.getOrNull() ?: return false
        val b = URLBuilder().takeFrom(second)
        return a.protocol == b.protocol && a.host.equals(b.host, true) &&
            (a.port.takeIf { it != 0 } ?: a.protocol.defaultPort) ==
            (b.port.takeIf { it != 0 } ?: b.protocol.defaultPort)
    }

    private fun resolveRuleUrl(base: String, value: String): String {
        val (url, options) = splitUrlOptions(value)
        val resolved = resolveSourceUrl(base, url)
        return if (options.isEmpty()) resolved else "$resolved,$options"
    }

    // 多章可能 POST 到同一地址，以 body 区分章节；Referer 等请求头不改变章节边界。
    private data class PageKey(val url: String, val method: String, val body: String)

    private fun pageKey(ruleUrl: String): PageKey {
        val (url, options) = splitUrlOptions(ruleUrl)
        val method = options["method"].sourceString().ifBlank { "GET" }.uppercase()
        return PageKey(resolveSourceUrl(url, url), method, if (method == "POST") options["body"].sourceString() else "")
    }

    private fun replaceContent(content: String, rule: String): String {
        if (rule.isBlank()) return content
        rejectSourceScript(rule)
        val parts = rule.removePrefix("##").split("##")
        val regex = Regex(parts[0])
        val replacement = parts.getOrElse(1) { "" }
        val input = if (parts.size > 2) regex.find(content)?.value.orEmpty() else content
        return regex.replace(input, replacement)
    }

    private data class WebDocument(
        val input: RuleInput, val url: String, val requestRuleUrl: String, val encoding: SourceEncoding,
        val canReuse: Boolean = false,
    )

    private data class DetailResponseKey(val source: LegadoBookSource, val bookUrl: String)
    private data class DetailResponse(val html: String, val url: String, val encoding: SourceEncoding, val savedAt: TimeMark)

    private companion object {
        val cookieTemplate = Regex(
            """\{\{\s*cookie\.getKey\(\s*(['"])([^'"\s]+)\1\s*,\s*(['"])([A-Za-z0-9_.-]+)\3\s*\)\s*\}\}""",
        )
        val credentialHeaders = setOf("authorization", "proxy-authorization", "cookie")
        val redirectStatuses = setOf(301, 302, 303, 307, 308)
        val nonReusableCacheDirectives = setOf("no-store", "no-cache", "private", "max-age")
        val DETAIL_MAX_AGE = 45.seconds
        const val MAX_RECENT_DETAILS = 4
        const val MAX_REUSABLE_DETAIL_CHARS = 512 * 1024
        const val MAX_PAGES = 100
    }
}
