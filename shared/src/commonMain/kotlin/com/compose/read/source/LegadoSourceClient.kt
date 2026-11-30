package com.compose.read.source

import com.compose.read.network.createHttpClient
import com.compose.read.network.sourceTransportUrl
import com.compose.read.network.sourceWireUrl
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.plugins.pluginOrNull
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.timeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import io.ktor.util.decodeBase64Bytes
import io.ktor.util.encodeBase64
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
import io.ktor.http.encodedPath
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** 按书源规则直接访问网站，解析列表、详情、目录与正文。 */
class LegadoSourceClient(
    client: HttpClient = createHttpClient(),
    private val engine: LegadoRuleEngine = LegadoRuleEngine(),
) {
    var stateStore: SourceStateStore = MemorySourceStateStore()
    private val scheduler = SourceRequestScheduler()
    private fun cookies(source: LegadoBookSource) = SourceCookies(source.bookSourceUrl) { stateStore }
    private val cookieInitializationLocks = Array(16) { Mutex() }
    internal var webRenderer: suspend (SourceWebRequest) -> SourceWebResponse = ::renderSourceWebPage
    private val client = client.also {
        require(it.pluginOrNull(HttpCookies) == null) { "书源 HTTP 客户端不能使用共享 Cookie 仓库" }
    }

    private val detailResponses = linkedMapOf<DetailResponseKey, DetailResponse>()
    private val detailResponsesLock = Mutex()
    private val detailBooks = linkedMapOf<DetailResponseKey, Pair<SourceBook, TimeMark>>()

    suspend fun loginForm(source: LegadoBookSource): SourceLoginForm = withSession(source, stage = "登录设置") { session ->
        val raw = if (SourceRuleSession.startsWithScript(source.loginUi)) session.evaluate(session.input("", source.bookSourceUrl), source.loginUi).sourceString() else source.loginUi
        val fields = if (raw.isBlank()) emptyList() else BookSourceParser.json.decodeFromString<List<SourceLoginField>>(normalizeLegacySourceJson(raw))
        SourceLoginForm(source.bookSourceUrl, source.bookSourceName, fields)
    }

    suspend fun login(source: LegadoBookSource, values: Map<String, String>, action: String): String = withSession(source, stage = "登录", interactive = true) { session ->
        stateStore.put("source:${source.bookSourceUrl.length}:${source.bookSourceUrl}:login", BookSourceParser.json.encodeToString(values))
        val rule = source.loginUrl.trim()
        if (rule.startsWith("http://") || rule.startsWith("https://")) {
            val result = loginBrowser(source, rule, source.bookSourceName)
            result.cookies.forEach { (url, value) -> cookies(source).add(url, listOf(value)) }
        } else if (rule.isNotBlank()) {
            session.script(rule.removePrefix("@js:").removePrefix("<js>").removeSuffix("</js>"), session.input("", source.bookSourceUrl), resolveTemplates = false)
            session.script(action.ifBlank { "if (typeof login === 'function') login();" }, session.input("", source.bookSourceUrl))
        } else {
            val result = loginBrowser(source, source.bookSourceUrl, source.bookSourceName)
            result.cookies.forEach { (url, value) -> cookies(source).add(url, listOf(value)) }
        }
        if (source.loginCheckJs.isNotBlank()) session.script(source.loginCheckJs, session.input("", source.bookSourceUrl))
        detailResponsesLock.withLock { detailBooks.clear(); detailResponses.clear() }
        "登录操作已完成，可返回分类页重试"
    }

    private suspend fun renderPage(source: LegadoBookSource, request: SourceWebRequest): SourceWebResponse =
        webRenderer(request.copy(cookieScope = source.bookSourceUrl,
            cookies = if (source.enabledCookieJar) cookies(source).snapshot() else emptyList()))

    private suspend fun loginBrowser(source: LegadoBookSource, url: String, title: String): SourceBrowserResult =
        openSourceLoginBrowser(SourceWebRequest(url, emptyMap(), cookieScope = source.bookSourceUrl,
            cookies = cookies(source).snapshot()), title)

    suspend fun downloadSources(url: String): String {
        val resolved = resolveSourceUrl(url, url)
        val response = requestPage(resolved, "GET", emptyMap(), "", false, SourceEncoding.UTF8)
        check(response.status.value in 200..299) { "书源下载失败：HTTP ${response.status.value}" }
        return decodeSourcePage(response.bytes, response.headers["Content-Type"].orEmpty(), SourceEncoding.UTF8, null).text
    }

    fun exploreCategories(source: LegadoBookSource): List<ExploreCategory> = parseExploreCategories(source)

    suspend fun loadExploreCategories(source: LegadoBookSource): List<ExploreCategory> = withSession(source, stage = "发现分类") { session ->
        if (!SourceRuleSession.startsWithScript(source.exploreUrl)) exploreCategories(source)
        else parseExploreCategories(source.copy(exploreUrl = session.discovery()))
    }

    suspend fun search(source: LegadoBookSource, key: String, page: Int = 1): List<SourceBook> = withSession(source, stage = "搜索") { session ->
        require(source.searchUrl.isNotBlank()) { "此书源没有搜索地址" }
        val document = fetch(source, source.searchUrl, source.bookSourceUrl, key, page, session = session,
            allowErrorBody = SourceRuleSession.startsWithScript(source.ruleSearch.bookList))
        val detailPattern = source.bookUrlPattern.takeIf(String::isNotBlank)?.toRegex()
        if (detailPattern?.matches(document.url) == true) return@withSession listOfNotNull(detailSearchResult(source, document, key, true))
        val items = engine.elements(document.input, source.ruleSearch.bookList)
        session.sourceSnapshot = session.variables.toMap()
        if (items.isEmpty()) {
            return@withSession if (detailPattern != null) emptyList() else listOfNotNull(detailSearchResult(source, document, key, false))
        }
        parseBooks(source, source.ruleSearch, document, items)
    }

    suspend fun explore(source: LegadoBookSource, url: String, page: Int = 1): List<SourceBook> = withSession(source, stage = "发现列表") { session ->
        require(source.enabledExplore) { "此书源已停用发现" }
        require(page >= 1) { "页码必须从 1 开始" }
        val rule = source.ruleExplore.takeIf { it.bookList.isNotBlank() } ?: source.ruleSearch
        require(rule.bookList.isNotBlank()) { "此书源没有发现或搜索列表规则" }
        val document = fetch(source, url, source.bookSourceUrl, page = page, session = session,
            allowErrorBody = SourceRuleSession.startsWithScript(rule.bookList))
        val items = engine.elements(document.input, rule.bookList)
        session.sourceSnapshot = session.variables.toMap()
        if (items.isEmpty()) explainEmptyResponse(document.input)
        parseBooks(source, rule, document, items)
    }

    suspend fun bookInfo(source: LegadoBookSource, book: SourceBook): SourceBook = withSession(source, book, "详情") { session ->
        val cacheKey = DetailResponseKey(source, book.bookUrl)
        val reusable = source.header.isBlank() && !hasCookies(source, splitUrlOptions(book.bookUrl).first)
        if (reusable) detailResponsesLock.withLock { detailBooks[cacheKey]?.takeIf { it.second.elapsedNow() < 300.seconds }?.first }
            ?.let { return@withSession it }
        val page = fetch(source, book.bookUrl, source.bookSourceUrl, session = session)
        bookInfo(source, book, page).also { detail ->
            if (reusable && page.canReuse) detailResponsesLock.withLock {
                if (detailBooks.size >= 32) detailBooks.remove(detailBooks.keys.first())
                detailBooks[cacheKey] = detail to TimeSource.Monotonic.markNow()
            }
            if (detail.tocUrl == page.requestRuleUrl && page.canReuse) rememberDetail(source, book.bookUrl, page)
        }
    }

    internal suspend fun loadBookWithChapters(
        source: LegadoBookSource, book: SourceBook, reuseRecentDetail: Boolean = true,
    ): Pair<SourceBook, List<SourceChapter>> = withSession(source, book, "详情与目录") { session ->
        val knownDirectory = book.tocUrl
        val recent = if (reuseRecentDetail) takeDetail(source, book.bookUrl, knownDirectory)?.let {
            it.copy(input = it.input.withSession(session))
        } else null
        if (knownDirectory != null) return@withSession book to chapters(source, book, recent, session)
        val page = recent ?: fetch(source, book.bookUrl, source.bookSourceUrl, session = session)
        val detail = bookInfo(source, book, page)
        detail to chapters(source, detail, page, session)
    }

    private suspend fun rememberDetail(source: LegadoBookSource, bookUrl: String, page: WebDocument) {
        val html = page.input.html
        if (html.length > MAX_REUSABLE_DETAIL_CHARS || hasCookies(source, page.url)) return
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
        if (hasCookies(source, entry.url)) return null
        // Each operation owns its own DOM; the handoff contains only immutable response text.
        return WebDocument(engine.input(entry.html, entry.url), entry.url, entry.url, entry.encoding)
    }

    private suspend fun hasCookies(source: LegadoBookSource, url: String): Boolean = cookies(source).header(url).isNotBlank()

    private fun bookInfo(source: LegadoBookSource, book: SourceBook, document: WebDocument): SourceBook {
        val rule = source.ruleBookInfo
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
            variable = scope.session?.variables?.toMap().orEmpty(),
        )
    }

    suspend fun chapters(source: LegadoBookSource, book: SourceBook): List<SourceChapter> = withSession(source, book, "目录") { session ->
        chapters(source, book, null, session)
    }

    private suspend fun chapters(
        source: LegadoBookSource, book: SourceBook, detailPage: WebDocument?, session: SourceRuleSession,
    ): List<SourceChapter> {
        val rule = source.ruleToc
        require(rule.chapterList.isNotBlank()) { "此书源没有目录列表规则" }
        if (rule.preUpdateJs.isNotBlank()) session.script(rule.preUpdateJs, session.input("", book.bookUrl))
        val reverse = rule.chapterList.startsWith('-')
        val listRule = rule.chapterList.removePrefix("-")
        val titleRule = rule.chapterName.ifBlank { "text" }
        val urlRule = rule.chapterUrl.ifBlank { "href" }
        val result = linkedMapOf<String, SourceChapter>()
        val pending = ArrayDeque<String>()
        pending.add(session.book["tocUrl"].sourceString().takeIf(String::isNotBlank) ?: book.tocUrl ?: book.bookUrl)
        val visited = mutableSetOf<String>()
        var last: WebDocument? = null
        var pages = 0
        while (pending.isNotEmpty()) {
            val url = pending.removeFirst()
            if (!visited.add(url)) continue
            require(++pages <= MAX_PAGES) { "目录分页超过 $MAX_PAGES 页，请检查 nextTocUrl 规则" }
            // Only reuse the first page if the URL and all request options match.
            val cached = detailPage?.takeIf { last == null && it.requestRuleUrl == url }
            val document = cached ?: fetch(source, url, source.bookSourceUrl, previousPage = last, session = session, allowErrorBody = SourceRuleSession.startsWithScript(listRule))
            last = document
            visited.add(document.url)
            visited.add(document.requestRuleUrl)
            for (item in engine.elements(document.input, listRule)) {
                session.chapter = chapterContext(SourceChapter("", "", baseUrl = document.url, bookUrl = book.bookUrl), result.size)
                val volume = extract(item, rule.isVolume)
                if (ruleFlag(volume)) continue
                val rawTitle = extract(item, titleRule)
                val title = if (rule.formatJs.isBlank()) rawTitle else session.script(rule.formatJs, item, JsonPrimitive(rawTitle)).sourceString()
                session.chapter = JsonObject(session.chapter + ("title" to JsonPrimitive(title)))
                val link = extract(item, urlRule, forUrl = true)
                if (title.isBlank() || link.isBlank() || link.startsWith('#')) continue
                val chapterUrl = resolveRuleUrl(document.url, link)
                if (chapterUrl !in result) {
                    val context = SourceChapter(title, chapterUrl, session.variables.toMap(),
                        isVip = ruleFlag(extract(item, rule.isVip)), isPay = ruleFlag(extract(item, rule.isPay)),
                        updateTime = extract(item, rule.updateTime), baseUrl = document.url, bookUrl = book.bookUrl)
                    session.chapter = chapterContext(context, result.size)
                    result[chapterUrl] = context.copy(variable = session.variables.toMap())
                }
            }
            nextPages(document, rule.nextTocUrl).filterNot { it in visited }.forEach(pending::addLast)
        }
        require(result.isNotEmpty()) { "目录规则没有解析到章节，请检查书源规则" }
        return result.values.toList().let { if (reverse) it.reversed() else it }
    }

    suspend fun content(source: LegadoBookSource, url: String, nextChapterUrl: String? = null, book: SourceBook? = null, chapterVariables: Map<String, String> = emptyMap(), chapterTitle: String = "", chapterIndex: Int = 0, chapterContext: SourceChapter? = null): String = withSession(source, book, "正文") { session ->
        session.variables.putAll(chapterVariables)
        session.chapter = chapterContext(chapterContext?.copy(url = url, title = chapterTitle.ifBlank { chapterContext.title })
            ?: SourceChapter(chapterTitle, url, chapterVariables, baseUrl = url, bookUrl = book?.bookUrl.orEmpty()), chapterIndex)
        val rule = source.ruleContent
        require(rule.content.isNotBlank()) { "此书源没有正文规则" }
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
            val document = fetch(source, next, source.bookSourceUrl, previousPage = last, session = session, allowErrorBody = SourceRuleSession.startsWithScript(rule.content), webScript = rule.webJs, sourceRegex = rule.sourceRegex)
            val finalKey = pageKey(document.requestRuleUrl)
            if (requestedPages > 1 && finalKey == boundary) continue
            if (finalKey != requestKey && !visited.add(finalKey)) continue
            last = document
            val contentInput = document.input
            val text = if (SourceRuleSession.needsEvaluation(rule.replaceRegex))
                session.evaluate(session.input(engine.content(contentInput, rule.content), document.url), rule.replaceRegex, content = true).sourceString()
                else replaceContent(engine.content(contentInput, rule.content), rule.replaceRegex)
            require(text.isNotBlank()) { "正文规则没有解析到内容，请检查书源或网站是否需要登录" }
            paragraphs.add(text.trim())
            nextPages(document, rule.nextContentUrl).forEach(pending::addLast)
        }
        paragraphs.joinToString("\n\n")
    }

    private fun ruleFlag(value: String): Boolean = value.isNotBlank() && value.trim().lowercase() !in setOf("false", "no", "not", "0", "0.0", "null")

    private fun chapterContext(chapter: SourceChapter, index: Int): JsonObject = kotlinx.serialization.json.buildJsonObject {
        put("title", JsonPrimitive(chapter.title)); put("url", JsonPrimitive(chapter.url)); put("index", JsonPrimitive(index))
        put("baseUrl", JsonPrimitive(chapter.baseUrl)); put("bookUrl", JsonPrimitive(chapter.bookUrl))
        put("isVip", JsonPrimitive(chapter.isVip)); put("isPay", JsonPrimitive(chapter.isPay)); put("isVolume", JsonPrimitive(chapter.isVolume))
        put("tag", JsonPrimitive(chapter.updateTime)); put("variable", JsonObject(chapter.variable.mapValues { JsonPrimitive(it.value) }))
    }

    private fun explainEmptyResponse(input: RuleInput) {
        val root = input.json as? JsonObject ?: return
        val message = (root["message"] ?: root["msg"] ?: root["error"]).sourceString()
        if (root["success"].sourceString() == "false" || Regex("失败|错误|登录|验证|forbidden|denied|error|invalid", RegexOption.IGNORE_CASE).containsMatchIn(message)) {
            error("网站接口未返回列表：${message.take(200)}")
        }
    }

    private fun parseBooks(
        source: LegadoBookSource, rule: BookListRule, document: WebDocument, items: List<RuleInput>,
    ): List<SourceBook> {
        require(rule.name.isNotBlank() && rule.bookUrl.isNotBlank()) { "书籍列表需要 name 和 bookUrl 规则" }
        val rootVariables = document.input.session?.variables?.toMap().orEmpty()
        return try { items.mapNotNull { item ->
            item.session?.variables?.apply { clear(); putAll(rootVariables) }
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
                variable = item.session?.variables?.toMap().orEmpty(),
            )
        }.distinctBy { it.bookUrl } } finally {
            document.input.session?.variables?.apply { clear(); putAll(rootVariables) }
        }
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
        session: SourceRuleSession,
        allowErrorBody: Boolean = false,
        webScript: String = "", sourceRegex: String = "",
    ): WebDocument {
        require(source.enabled) { "此书源已停用" }
        require(source.bookSourceType == 0) { "暂只支持文本书源" }
        session.key = key; session.page = page
        val prepared = if (SourceRuleSession.startsWithScript(ruleUrl)) session.template(ruleUrl, baseUrl) else ruleUrl
        val (urlPart, options) = splitUrlOptions(prepared)
        if (urlPart.startsWith("data:", true)) {
            val meta = urlPart.substringBefore(',')
            val payload = urlPart.substringAfter(',')
            val text = if (meta.endsWith(";base64", true)) payload.decodeBase64Bytes().decodeToString() else payload
            return WebDocument(session.input(text, urlPart), urlPart, prepared, SourceEncoding.UTF8)
        }
        val unsupported = options.keys - setOf("method", "body", "headers", "charset", "webView", "type", "retry", "timeout", "followRedirects", "js", "bodyJs", "webJs", "webViewDelayTime", "dnsIp", "resolveIp")
        require(unsupported.isEmpty()) { "暂不支持 URL 参数：${unsupported.joinToString()}" }
        val label = options["charset"].sourceString().trim()
        val charset = label.takeIf(String::isNotEmpty)?.let {
            requireNotNull(sourceEncoding(it)) { "暂不支持 $it 编码的书源请求" }
        } ?: SourceEncoding.UTF8
        val expanded = session.template(resolveCookieTemplates(source, urlPart, baseUrl), baseUrl, encoding = charset)
        val rewritten = options["js"].sourceString().takeIf(String::isNotBlank)?.let {
            session.script(it, session.input("", baseUrl), JsonPrimitive(expanded)).sourceString()
        } ?: expanded
        val url = resolveSourceUrl(baseUrl, rewritten)
        val method = options["method"].sourceString().ifBlank { "GET" }.uppercase()
        require(method in setOf("GET", "POST", "HEAD", "PUT", "PATCH", "DELETE", "OPTIONS")) { "不支持 $method 请求" }
        val requestHeaders = sourceHeaders(if (SourceRuleSession.startsWithScript(source.header)) session.template(source.header, baseUrl) else source.header).toMutableMap()
        if (sameOrigin(source.bookSourceUrl, url)) stateStore.get("source:${source.bookSourceUrl.length}:${source.bookSourceUrl}:loginHeader")?.let {
            requestHeaders.putAll(sourceHeaders(it))
        }
        if (!sameOrigin(source.bookSourceUrl, url)) {
            requestHeaders.keys.removeAll { it.lowercase() in credentialHeaders }
        }
        options["headers"]?.let { requestHeaders.putAll(sourceHeaders(it.sourceString())) }
        val proxy = requestHeaders.entries.firstOrNull { it.key.equals("proxy", true) }?.value.orEmpty()
        requestHeaders.keys.removeAll { it.equals("proxy", true) }
        val route = sourceRoute(proxy, options["dnsIp"].sourceString().ifBlank { options["resolveIp"].sourceString() })
        val body = options["body"].sourceString()
        val isJsonBody = body.trimStart().startsWith('{') || body.trimStart().startsWith('[')
        val requestBody = if (isJsonBody && !body.contains("{{") && !body.contains('<') && !body.contains("@js:", true)) {
            body
        } else if (isJsonBody) {
            // JSON 字符串中的关键词由 JSON 序列化转义，不使用 URL 编码。
            fun replaceJson(element: kotlinx.serialization.json.JsonElement): kotlinx.serialization.json.JsonElement = when (element) {
                is JsonObject -> JsonObject(element.mapValues { replaceJson(it.value) })
                is JsonArray -> JsonArray(element.map(::replaceJson))
                is JsonPrimitive -> if (element.isString) JsonPrimitive(session.template(element.content, baseUrl, false)) else element
            }
            replaceJson(BookSourceParser.json.parseToJsonElement(body)).toString()
        } else {
            encodeLiteralNonAscii(session.template(body, baseUrl, encoding = charset), charset)
        }
        val useWebView = options["webView"].sourceString() in setOf("true", "1")
        if (useWebView && method == "GET" && !route.enabled) {
            val page = renderPage(source, SourceWebRequest(url, requestHeaders, requestBody, method,
                options["webJs"].sourceString().ifBlank { webScript }, options["webViewDelayTime"].sourceString().toLongOrNull() ?: 0,
                sourceRegex = sourceRegex))
            if (source.enabledCookieJar) page.cookies.forEach { (address, cookie) -> cookies(source).add(address, listOf(cookie)) }
            return WebDocument(session.input(page.body, page.url), page.url, prepared, charset)
        }
        val timeout = options["timeout"].sourceString().toLongOrNull()?.coerceIn(1_000, 120_000) ?: 30_000L
        val retries = options["retry"].sourceString().toIntOrNull()?.coerceIn(0, 3) ?: 0
        suspend fun perform(): SourceHttpResponse = scheduler.request(source) {
            requestPage(url, method, requestHeaders, requestBody, isJsonBody, charset, timeout,
                followRedirects = options["followRedirects"].sourceString() != "false", cookieJar = cookies(source).takeIf { source.enabledCookieJar }, route = route)
        }
        var response: SourceHttpResponse? = null
        for (attempt in 0..retries) {
            try {
                response = perform()
                if (method != "GET" || response.status.value !in setOf(408, 429, 500, 502, 503, 504) || attempt == retries) break
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { if (attempt == retries || method != "GET") throw error }
            delay(300L shl attempt)
        }
        val received = checkNotNull(response)

        check(allowErrorBody || received.status.value in 200..299) { "网站请求失败：HTTP ${received.status.value}" }
        val finalUrl = received.url
        val previousEncoding = previousPage?.takeIf { sameOrigin(it.url, finalUrl) }?.encoding
        val responseBytes = received.bytes
        val decoded = if (method == "HEAD" || responseBytes.isEmpty()) DecodedSourcePage("", charset)
            else decodeSourcePage(responseBytes, received.headers["Content-Type"].orEmpty(), charset, previousEncoding)
        if (useWebView) {
            val page = renderPage(source, SourceWebRequest(finalUrl, requestHeaders, script = options["webJs"].sourceString().ifBlank { webScript },
                delayMillis = options["webViewDelayTime"].sourceString().toLongOrNull() ?: 0, html = decoded.text, sourceRegex = sourceRegex))
            if (source.enabledCookieJar) page.cookies.forEach { (address, cookie) -> cookies(source).add(address, listOf(cookie)) }
            return WebDocument(session.input(page.body, page.url), page.url, prepared, decoded.encoding)
        }
        // 详情页也可直接充当目录页。重放时保留 POST/请求头等参数，并以重定向后的地址为准。
        // 若重定向已将请求变为 GET，则目录也使用 GET，避免重新提交原来的 POST。
        val finalOptions = if (options.isEmpty()) options else JsonObject(options.toMutableMap().apply {
            if (received.method == "GET") remove("method") else put("method", JsonPrimitive(received.method))
            if (!sameOrigin(url, finalUrl)) remove("headers")
            if (received.method !in bodyMethods) remove("body")
            else if ("body" in options) {
                // 目录重放时保留已展开的 POST。JSON 转义使用户输入的 {{…}} 或 <…> 保持普通文字。
                val literalBody = if (isJsonBody) requestBody
                    .replace("{{", "\\u007b\\u007b").replace("<", "\\u003c").replace("@", "\\u0040")
                    else requestBody
                put("body", JsonPrimitive(literalBody))
            }
        })
        val requestRuleUrl = if (finalOptions.isEmpty()) finalUrl else "$finalUrl,$finalOptions"
        val cacheDirectives = received.headers.getAll(HttpHeaders.CacheControl).orEmpty()
            .flatMap { it.split(',') }.map { it.substringBefore('=').trim().lowercase() }
        val canReuse = method == "GET" && options.isEmpty() && url == finalUrl &&
            requestHeaders.keys.none { it.lowercase() in credentialHeaders } &&
            received.requestHeaders.keys.none { it.lowercase() in credentialHeaders } &&
            !received.headers.contains(HttpHeaders.SetCookie) && cacheDirectives.none { it in nonReusableCacheDirectives } &&
            received.headers[HttpHeaders.Vary]?.trim() != "*"
        val bodyText = options["bodyJs"].sourceString().takeIf(String::isNotBlank)?.let {
            session.script(it, session.input(decoded.text, finalUrl)).sourceString()
        } ?: decoded.text
        return WebDocument(session.input(bodyText, finalUrl), finalUrl, requestRuleUrl, decoded.encoding, canReuse,
            received.status.value, received.status.description, received.headers.entries().associate { it.key to it.value }, responseBytes)
    }

    private suspend fun <T> withSession(source: LegadoBookSource, book: SourceBook? = null, stage: String = "规则", interactive: Boolean = false, block: suspend (SourceRuleSession) -> T): T {
        val sourceVariablesKey = "source:${source.bookSourceUrl.length}:${source.bookSourceUrl}:ruleVariables"
        val sourceVariables = stateStore.get(sourceVariablesKey)?.let { runCatching { BookSourceParser.json.decodeFromString<Map<String, String>>(it) }.getOrNull() }.orEmpty()
        val values = (sourceVariables + book?.variable.orEmpty()).toMutableMap()
        val operationContext = kotlin.coroutines.coroutineContext.minusKey(kotlin.coroutines.ContinuationInterceptor)
        lateinit var session: SourceRuleSession
        session = SourceRuleSession(source, engine, values, request = { target ->
            kotlinx.coroutines.runBlocking(operationContext) {
                fetch(source, target, source.bookSourceUrl, key = session.key, page = session.page, session = session, allowErrorBody = true).input.html
            }
        }, extension = { method, arguments ->
            if (method == "requests") {
                val urls = (arguments.first() as JsonArray).map { it.sourceString() }
                require(urls.size <= 256) { "一次批量请求不能超过 256 项" }
                val test = arguments.getOrNull(1).sourceString() == "true"
                val timeout = arguments.getOrNull(2).sourceString().toLongOrNull()?.takeIf { it > 0 }
                val variables = session.variables.toMap()
                kotlinx.coroutines.runBlocking(operationContext) { coroutineScope {
                    JsonArray(urls.map { target -> async(Dispatchers.Default) {
                        try {
                            withSession(source, stage = "脚本批量请求") { child ->
                                child.variables.putAll(variables); child.book = session.book; child.chapter = session.chapter
                                val (address, options) = splitUrlOptions(target)
                                val request = if (timeout == null) target else "$address,${JsonObject(options + ("timeout" to JsonPrimitive(timeout)))}"
                                fetch(source, request, session.currentBaseUrl, session.key, session.page, session = child, allowErrorBody = true).asScriptResponse()
                            }
                        } catch (cancelled: CancellationException) { throw cancelled }
                        catch (error: Exception) {
                            if (!test) throw error
                            WebDocument(engine.input(error.message.orEmpty(), target), target, target, SourceEncoding.UTF8, status = -1,
                                statusText = error.message.orEmpty()).asScriptResponse()
                        }
                    } }.awaitAll())
                } }
            } else if (method == "request") {
                kotlinx.coroutines.runBlocking(operationContext) {
                    fetch(source, arguments.first().sourceString(), session.currentBaseUrl, key = session.key, page = session.page,
                        session = session, allowErrorBody = true).asScriptResponse()
                }
            } else if (method == "loginBrowser") {
                check(interactive) { "请先在书源管理中打开登录" }
                kotlinx.coroutines.runBlocking(operationContext) {
                    val result = loginBrowser(source, splitUrlOptions(arguments.first().sourceString()).first, arguments.getOrNull(1).sourceString())
                    result.cookies.forEach { (url, value) -> cookies(source).add(url, listOf(value)) }
                    kotlinx.serialization.json.buildJsonObject { put("url", JsonPrimitive(result.url)); put("body", JsonPrimitive(result.body)) }
                }
            } else sourceExtension(source, method, arguments, operationContext, session)
        }, isCancelled = { operationContext[kotlinx.coroutines.Job]?.isActive == false })
        if (book != null) session.book = BookSourceParser.json.encodeToJsonElement(SourceBook.serializer(), book) as JsonObject
        val started = TimeSource.Monotonic.markNow()
        return try {
            block(session).also { result ->
                operationContext.ensureActive()
                val globals = session.sourceSnapshot ?: values.takeIf { stage == "发现分类" }
                if (globals != null) stateStore.put(sourceVariablesKey, BookSourceParser.json.encodeToString(globals))
                val message = when (result) { is List<*> -> "成功，${result.size} 项"; is String -> "成功，${result.length} 字符"; else -> "成功" }
                saveDiagnostic(SourceDiagnostic(source.bookSourceUrl, source.bookSourceName, stage, started.elapsedNow().inWholeMilliseconds, true, message))
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) {
            operationContext.ensureActive()
            val message = error.message.orEmpty().replace(Regex("https?://[^\\s]+"), "[请求地址]").take(800)
            saveDiagnostic(SourceDiagnostic(source.bookSourceUrl, source.bookSourceName, stage, started.elapsedNow().inWholeMilliseconds, false, message))
            if (error is IllegalArgumentException) throw IllegalArgumentException("${source.bookSourceName} · $stage：$message", error)
            throw IllegalStateException("${source.bookSourceName} · $stage：$message", error)
        } finally { session.close() }
    }

    private val diagnosticLock = kotlinx.coroutines.sync.Mutex()
    private val deviceIdLock = Mutex()

    private suspend fun saveDiagnostic(value: SourceDiagnostic) = diagnosticLock.withLock {
        stateStore.put("diagnostic:${value.sourceUrl}", BookSourceParser.json.encodeToString(value))
        val stages = diagnostics(value.sourceUrl).filterNot { it.stage == value.stage } + value
        stateStore.put("diagnostics:${value.sourceUrl}", BookSourceParser.json.encodeToString(stages.takeLast(12)))
    }

    fun diagnostics(sourceUrl: String): List<SourceDiagnostic> = stateStore.get("diagnostics:$sourceUrl")?.let {
        runCatching { BookSourceParser.json.decodeFromString<List<SourceDiagnostic>>(it) }.getOrNull()
    } ?: listOfNotNull(diagnostic(sourceUrl))

    fun diagnostic(sourceUrl: String): SourceDiagnostic? = stateStore.get("diagnostic:$sourceUrl")?.let {
        runCatching { BookSourceParser.json.decodeFromString<SourceDiagnostic>(it) }.getOrNull()
    }

    private fun sourceExtension(source: LegadoBookSource, method: String, args: List<kotlinx.serialization.json.JsonElement>, operationContext: kotlin.coroutines.CoroutineContext, session: SourceRuleSession): kotlinx.serialization.json.JsonElement {
        return when (method) {
            "androidId" -> JsonPrimitive(platformSourceDeviceId() ?: kotlinx.coroutines.runBlocking(operationContext) {
                deviceIdLock.withLock {
                    stateStore.get("script.deviceId") ?: io.ktor.util.hex(kotlin.random.Random.nextBytes(8)).also { stateStore.put("script.deviceId", it) }
                }
            })
            "webView", "webViewGetSource", "webViewGetOverrideUrl" -> JsonPrimitive(kotlinx.coroutines.runBlocking(operationContext) {
                val url = resolveSourceUrl(session.currentBaseUrl, args.getOrNull(1).sourceString().ifBlank { session.currentBaseUrl })
                val headers = sourceHeaders(if (SourceRuleSession.startsWithScript(source.header)) session.template(source.header, url) else source.header).toMutableMap()
                if (sameOrigin(source.bookSourceUrl, url)) stateStore.get("source:${source.bookSourceUrl.length}:${source.bookSourceUrl}:loginHeader")?.let { headers.putAll(sourceHeaders(it)) }
                else headers.keys.removeAll { it.lowercase() in credentialHeaders }
                val page = renderPage(source, SourceWebRequest(url, headers,
                    script = args.getOrNull(2).sourceString(), html = args.firstOrNull()?.sourceString()?.takeIf(String::isNotBlank),
                    sourceRegex = if (method == "webViewGetSource") args.getOrNull(3).sourceString() else "",
                    overrideUrlRegex = if (method == "webViewGetOverrideUrl") args.getOrNull(3).sourceString() else "",
                    cacheFirst = args.getOrNull(if (method == "webView") 3 else 4).sourceString() == "true",
                    delayMillis = args.getOrNull(5).sourceString().toLongOrNull() ?: 0))
                if (source.enabledCookieJar) page.cookies.forEach { (address, cookie) -> cookies(source).add(address, listOf(cookie)) }
                page.body
            })
            "sleep" -> kotlinx.coroutines.runBlocking(operationContext) {
                delay(args.first().sourceString().toLong().coerceIn(0, 30_000)); kotlinx.serialization.json.JsonNull
            }
            "cookieGet", "getCookie", "removeCookie", "cookieSet" -> kotlinx.coroutines.runBlocking(operationContext) {
                val url = args.firstOrNull().sourceString().ifBlank { source.bookSourceUrl }
                when (method) {
                    "removeCookie" -> { cookies(source).remove(url); kotlinx.serialization.json.JsonNull }
                    "cookieSet" -> { cookies(source).add(url, args.getOrNull(1).sourceString().split(';').filter { '=' in it }.map { it.trim() + "; Path=/" }); kotlinx.serialization.json.JsonNull }
                    else -> JsonPrimitive(cookies(source).header(url, args.getOrNull(1)?.sourceString(), includeHttpOnly = false))
                }
            }
            "md5Encode", "md5Encode16", "digestHex", "HMacHex" -> JsonPrimitive(sourceDigest(method, args.map { it.sourceString() }))
            "loginInfoPut", "loginHeaderPut" -> {
                val key = "source:${source.bookSourceUrl.length}:${source.bookSourceUrl}:" + if (method == "loginInfoPut") "login" else "loginHeader"
                stateStore.put(key, args.firstOrNull()?.takeUnless { it == kotlinx.serialization.json.JsonNull }?.sourceString())
                kotlinx.serialization.json.JsonNull
            }
            "loginHeader" -> stateStore.get("source:${source.bookSourceUrl.length}:${source.bookSourceUrl}:loginHeader")?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull
            "cacheGet", "loginInfo" -> stateStore.get("source:${source.bookSourceUrl.length}:${source.bookSourceUrl}:" +
                if (method == "loginInfo") "login" else args.firstOrNull().sourceString())?.let(::JsonPrimitive) ?: kotlinx.serialization.json.JsonNull
            "cachePut" -> (args.getOrNull(1) ?: kotlinx.serialization.json.JsonNull).also {
                stateStore.put("source:${source.bookSourceUrl.length}:${source.bookSourceUrl}:" + args.first().sourceString(), it.sourceString())
            }
            "cacheDelete" -> { stateStore.put("source:${source.bookSourceUrl.length}:${source.bookSourceUrl}:" + args.first().sourceString(), null); kotlinx.serialization.json.JsonNull }
            else -> error("书源 ${source.bookSourceName} 使用了未实现的接口：$method")
        }
    }

    private suspend fun resolveCookieTemplates(source: LegadoBookSource, template: String, baseUrl: String): String {
        val matches = cookieTemplate.findAll(template).toList()
        if (matches.isEmpty()) return template
        val queryStart = template.indexOf('?')
        val request = Url(resolveSourceUrl(baseUrl, cookieTemplate.replace(template, "cookie-template")))
        // Validate every reference before opening a page or reading any cookie values.
        for (match in matches) {
            val index = match.range.first
            val parameter = template.substring(0, index).substringAfterLast('&').substringAfterLast('?')
            require(queryStart in 0 until index && '#' !in template.substring(0, index) && '=' in parameter) {
                "Cookie 模板只能用于 URL 的查询参数值"
            }
            val siteAddress = match.groupValues[2]
            require(siteAddress.startsWith("https://", true)) { "Cookie 模板需要 HTTPS 网站地址" }
            val site = Url(siteAddress)
            require(request.protocol.name == "https" && site.user == null && request.user == null && request.port == site.port &&
                (request.host.equals(site.host, true) || request.host.endsWith(".${site.host}", true))) {
                "Cookie 模板只能读取当前网站的 Cookie"
            }
        }
        val names = matches.map { it.groupValues[4] }.distinct()
        suspend fun missing(): List<String> = names.filter { cookies(source).header(request.toString(), it, includeHttpOnly = false).isBlank() }
        if (missing().isNotEmpty() && source.enabledCookieJar) {
            val origin = URLBuilder().takeFrom(request).apply { encodedPath = "/"; parameters.clear(); fragment = "" }.buildString()
            cookieInitializationLocks[(origin.hashCode() and Int.MAX_VALUE) % cookieInitializationLocks.size].withLock {
                if (missing().isNotEmpty()) {
                    val headers = emptyMap<String, String>()
                    val page = try { renderPage(source, SourceWebRequest(origin, headers, delayMillis = 250, waitForCookies = names)) }
                    catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        throw IllegalStateException("网站 Cookie 初始化超时，请先在该站搜索或完成网页登录后重试", timeout)
                    }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { throw IllegalStateException("网站 Cookie 初始化失败，请先在该站搜索或完成网页登录后重试", error) }
                    page.cookies.forEach { (address, value) -> cookies(source).add(address, listOf(value)) }
                }
            }
        }
        val absent = missing()
        check(absent.isEmpty()) { "网站尚未提供 Cookie（${absent.joinToString()}），请先在该站搜索或完成网页登录后重试" }
        return buildString {
            var end = 0
            for (match in matches) {
                val value = cookies(source).header(request.toString(), match.groupValues[4], includeHttpOnly = false)
                append(template, end, match.range.first).append(encodeSourceValue(value, SourceEncoding.UTF8))
                end = match.range.last + 1
            }
            append(template, end, template.length)
        }
    }

    private suspend fun requestPage(
        url: String, method: String, requestHeaders: Map<String, String>, body: String, jsonBody: Boolean,
        charset: SourceEncoding, timeoutMillis: Long = 30_000, followRedirects: Boolean = true, cookieJar: SourceCookies? = null,
        route: SourceRoute = SourceRoute(),
    ): SourceHttpResponse {
        var target = url
        var currentMethod = method
        var forwardedHeaders = requestHeaders
        repeat(11) {
            val outgoing = forwardedHeaders.toMutableMap()
            if (cookieJar != null && outgoing.keys.none { it.equals("Cookie", true) }) {
                cookieJar.header(target).takeIf(String::isNotEmpty)?.let { outgoing["Cookie"] = it }
            }
            if (outgoing.keys.none { it.equals("User-Agent", true) }) outgoing["User-Agent"] = "Mozilla/5.0 kmpRead/1.0"
            if (currentMethod in bodyMethods && outgoing.keys.none { it.equals("Content-Type", true) }) {
                outgoing["Content-Type"] = if (jsonBody) "application/json; charset=UTF-8" else "application/x-www-form-urlencoded; charset=${charset.label}"
            }
            val activeRoute = if (Url(sourceTransportUrl(url)).host.equals(Url(sourceTransportUrl(target)).host, true)) route else route.copy(addresses = emptyList())
            val response = if (activeRoute.enabled) {
                routedSourceRequest(target, currentMethod, outgoing,
                    if (currentMethod in bodyMethods) body.encodeToByteArray() else ByteArray(0), activeRoute, timeoutMillis)
            } else {
                val received = client.request(sourceTransportUrl(target)) {
                    expectSuccess = false
                    if (client.pluginOrNull(io.ktor.client.plugins.HttpTimeout) != null) timeout { requestTimeoutMillis = timeoutMillis }
                    this.method = HttpMethod.parse(currentMethod)
                    headers { outgoing.forEach { (name, value) -> append(name, value) } }
                    if (currentMethod in bodyMethods) setBody(body)
                }
                SourceHttpResponse(sourceWireUrl(received.call.request.url.toString()), received.call.request.method.value,
                    received.call.request.headers.entries().associate { it.key to it.value.joinToString(", ") },
                    received.status, received.headers, received.body())
            }
            cookieJar?.add(response.url, response.headers.getAll(HttpHeaders.SetCookie).orEmpty())
            val status = response.status.value
            if (status !in redirectStatuses || !followRedirects) return response
            val location = response.headers["Location"] ?: error("网站重定向未提供目标地址")
            val from = response.url
            target = resolveSourceUrl(from, location)
            check(!from.startsWith("https:", true) || target.startsWith("https:", true)) { "网站重定向到不安全的 HTTP 地址" }
            val sameOrigin = sameOrigin(from, target)
            if (currentMethod in bodyMethods && (status == 307 || status == 308)) {
                check(sameOrigin) { "无法向其他站点转发书源 $currentMethod 请求" }
            } else if (currentMethod == "POST" || (status == 303 && currentMethod != "HEAD")) {
                currentMethod = "GET"
                forwardedHeaders = forwardedHeaders.filterKeys { !it.equals("Content-Type", true) && !it.equals("Content-Length", true) }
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
        val resolved = if (url.startsWith("data:")) url else resolveSourceUrl(base, url)
        return if (options.isEmpty()) resolved else "$resolved,$options"
    }

    // 多章可能 POST 到同一地址，以 body 区分章节；Referer 等请求头不改变章节边界。
    private data class PageKey(val url: String, val method: String, val body: String)

    private fun pageKey(ruleUrl: String): PageKey {
        val (url, options) = splitUrlOptions(ruleUrl)
        val method = options["method"].sourceString().ifBlank { "GET" }.uppercase()
        return PageKey(if (url.startsWith("data:")) url else resolveSourceUrl(url, url), method, if (method in bodyMethods) options["body"].sourceString() else "")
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
        val status: Int = 200, val statusText: String = "OK", val headers: Map<String, List<String>> = emptyMap(), val bytes: ByteArray? = null,
    ) {
        fun asScriptResponse() = kotlinx.serialization.json.buildJsonObject {
            put("url", JsonPrimitive(url)); put("body", JsonPrimitive(input.html)); put("code", JsonPrimitive(status))
            put("message", JsonPrimitive(statusText)); put("bytes", JsonPrimitive((bytes ?: input.html.encodeToByteArray()).encodeBase64()))
            put("headers", JsonObject(headers.mapValues { (_, values) -> JsonArray(values.map(::JsonPrimitive)) }))
        }
    }

    private data class DetailResponseKey(val source: LegadoBookSource, val bookUrl: String, val definition: String = BookSourceParser.encode(source))
    private data class DetailResponse(val html: String, val url: String, val encoding: SourceEncoding, val savedAt: TimeMark)

    private companion object {
        val cookieTemplate = Regex(
            """\{\{\s*cookie\.getKey\(\s*(['"])([^'"\s]+)\1\s*,\s*(['"])([A-Za-z0-9_.-]+)\3\s*\)\s*\}\}""",
        )
        val credentialHeaders = setOf("authorization", "proxy-authorization", "cookie")
        val redirectStatuses = setOf(301, 302, 303, 307, 308)
        val bodyMethods = setOf("POST", "PUT", "PATCH", "DELETE")
        val nonReusableCacheDirectives = setOf("no-store", "no-cache", "private", "max-age")
        val DETAIL_MAX_AGE = 45.seconds
        const val MAX_RECENT_DETAILS = 4
        const val MAX_REUSABLE_DETAIL_CHARS = 512 * 1024
        const val MAX_PAGES = 100
    }
}
