package com.compose.read.source

import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Element
import io.ktor.util.decodeBase64Bytes
import io.ktor.util.encodeBase64
import io.ktor.util.hex
import io.ktor.util.sha1
import kotlinx.serialization.json.*

/** Shared Legado pipeline. No site names, domains or website-specific selectors belong here. */
internal class SourceRuleSession(
    val source: LegadoBookSource,
    private val engine: LegadoRuleEngine,
    val variables: MutableMap<String, String> = mutableMapOf(),
    private val request: (String) -> String = { error("此规则没有网络上下文") },
    private val extension: (String, List<JsonElement>) -> JsonElement = { method, _ -> error("尚未实现书源接口：$method") },
    private val isCancelled: () -> Boolean = { false },
) {
    private var runtime: SourceScriptRuntime? = null
    private var current: RuleInput = engine.input("", source.bookSourceUrl)
    private val nodes = mutableMapOf<Int, Element>()
    private var nextNode = 0
    private var depth = 0
    var sourceSnapshot: Map<String, String>? = null
    var key = ""
    var page = 1
    var book: JsonObject = JsonObject(emptyMap())
    var chapter: JsonObject = JsonObject(emptyMap())
    val currentBaseUrl: String get() = current.baseUrl

    fun discovery(): String {
        val rule = source.exploreUrl.trim()
        val code = if (rule.startsWith("@js:", true)) rule.drop(4) else rule.removePrefix("<js>").removeSuffix("</js>")
        return script(code, input("", source.bookSourceUrl), resolveTemplates = false).sourceString()
    }

    fun close() { runtime?.close(); runtime = null; nodes.clear() }
    fun input(html: String, url: String): RuleInput = engine.input(html, url).withSession(this)

    private fun runtime(): SourceScriptRuntime {
        runtime?.let { return it }
        val created = sourceScriptRuntime(SourceScriptControl(isCancelled = isCancelled)) { method, raw ->
            val args = BookSourceParser.json.parseToJsonElement(raw) as JsonArray
            bridge(method, args).toString()
        }
        runtime = created
        try {
            created.evaluate(sourceBridgeBootstrap)
            created.evaluate(sourceCompatibilityBootstrap)
            created.evaluate("source = ${BookSourceParser.encode(source)}; source.key = source.bookSourceUrl; __setupSource();")
            if (source.jsLib.isNotBlank()) {
                val library = source.jsLib.trim()
                val libraries = runCatching { BookSourceParser.json.parseToJsonElement(library) as? JsonObject }.getOrNull()
                val scripts = libraries?.values?.map { it.sourceString() } ?: listOf(library)
                scripts.forEach { code ->
                    val script = if (code.startsWith("https://") || code.startsWith("http://")) request(code) else code
                    created.evaluate(script)
                }
            }
        } catch (error: Throwable) { close(); throw error }
        return created
    }

    fun script(code: String, input: RuleInput, result: JsonElement = value(input), resolveTemplates: Boolean = true): JsonElement {
        check(++depth <= 32) { "书源规则递归过深" }
        val previous = current
        current = input
        try {
            val rt = runtime()
            val expanded = if (resolveTemplates) interpolate(code, input) else code
            val bindings = buildJsonObject {
                put("result", result); put("baseUrl", input.baseUrl); put("key", key); put("page", page)
                put("book", book); put("chapter", chapter)
            }
            val output = rt.evaluate("__run(${JsonPrimitive(expanded)}, $bindings)")
            val envelope = BookSourceParser.json.parseToJsonElement(output) as JsonObject
            book = envelope["book"] as? JsonObject ?: book
            chapter = envelope["chapter"] as? JsonObject ?: chapter
            return envelope["value"] ?: JsonNull
        } finally { current = previous; depth-- }
    }

    fun evaluate(input: RuleInput, rule: String, list: Boolean = false, content: Boolean = false, forUrl: Boolean = false, stringList: Boolean = false): JsonElement {
        var value = value(input)
        var context = input
        for ((isScript, raw) in split(rule)) {
            if (isScript) {
                value = script(raw, input, value)
            } else {
                var selector = raw
                while (true) {
                    val start = selector.indexOf("@put:", ignoreCase = true)
                    if (start < 0) break
                    val begin = selector.indexOf('{', start)
                    require(begin >= 0) { "@put 缺少变量对象" }
                    val end = balancedEnd(selector, begin, '{', '}')
                    val map = Json { isLenient = true }.parseToJsonElement(normalizeLegacySourceJson(selector.substring(begin, end))) as JsonObject
                    map.forEach { (name, field) -> variables[name] = text(context, field.sourceString()) }
                    selector = selector.removeRange(start, end)
                }
                val hasTemplate = "{{" in selector || "@get:" in selector
                selector = interpolate(selector, context)
                value = when {
                    selector.isBlank() -> value
                    hasTemplate -> JsonPrimitive(LegadoRuleEngine.Replacement.parse(selector).let { it.apply(it.selector) })
                    selector.matches(Regex("\\$[0-9]+")) && context.json is JsonArray ->
                        (context.json as JsonArray).getOrNull(selector.drop(1).toInt()) ?: JsonNull
                    selector.startsWith(":") -> JsonArray(Regex(selector.drop(1)).findAll(context.html).map { match ->
                        JsonArray(match.groupValues.map(::JsonPrimitive))
                    }.toList())
                    selector.startsWith("@xpath:", true) || selector.startsWith("//") -> {
                        SourceXPath.select(context, selector.removePrefix("@xpath:").removePrefix("@XPath:"), list || stringList)
                    }
                    list -> JsonArray(engine.elements(context.withSession(null), selector).map(::value))
                    content -> JsonPrimitive(engine.content(context.withSession(null), selector))
                    else -> JsonArray(engine.texts(context.withSession(null), selector, forUrl).map(::JsonPrimitive))
                }
                if (!list && !stringList && value is JsonArray) value = JsonPrimitive(if (forUrl) value.firstOrNull().sourceString() else value.joinToString("\n") { it.sourceString() })
            }
            context = fromValue(value, input.baseUrl)
        }
        return value
    }

    fun text(input: RuleInput, rule: String, forUrl: Boolean = false): String =
        evaluate(input, rule, forUrl = forUrl).sourceString()

    fun elements(input: RuleInput, rule: String): List<RuleInput> {
        val result = evaluate(input, rule, list = true)
        val entries = if (result is JsonArray) result else listOf(result)
        return entries.filter { it != JsonNull }.map { fromValue(it, input.baseUrl) }
    }

    fun template(rule: String, baseUrl: String, encodeKey: Boolean = true, encoding: SourceEncoding = SourceEncoding.UTF8): String {
        val input = input("", baseUrl)
        if (startsWithScript(rule)) return evaluate(input, rule).sourceString()
        // Substitute each original token once. Inserted search text never becomes executable code.
        val paged = Regex("<([^<>]+)>").replace(rule) {
            val pages = it.groupValues[1].split(','); pages[(page - 1).coerceIn(0, pages.lastIndex)]
        }
        return substitute(paged) { expr -> when {
            expr.trim() == "key" -> if (encodeKey) encodeSourceValue(key, encoding) else key
            expr.trim() == "page" -> page.toString()
            else -> expression(expr, input).sourceString()
        } }
    }

    private fun interpolate(rule: String, input: RuleInput): String {
        val substituted = substitute(rule) { expression(it, input).sourceString() }
        return Regex("@get:\\{([^{}]+)\\}", RegexOption.IGNORE_CASE).replace(substituted) { variables[it.groupValues[1]].orEmpty() }
    }

    private fun expression(expression: String, input: RuleInput): JsonElement {
        val value = expression.trim()
        return when {
            value.startsWith("@@") -> JsonPrimitive(text(input, value.drop(2)))
            value.startsWith("$.") || value.startsWith("$[") || value.startsWith("@json:", true) ->
                JsonPrimitive(engine.text(input.withSession(null), value))
            else -> script(value, input)
        }
    }

    private fun value(input: RuleInput): JsonElement = input.root?.let(::node) ?: input.json ?: JsonPrimitive(input.html)
    private fun node(element: Element): JsonObject {
        val id = ++nextNode
        require(id <= 100_000) { "书源脚本节点过多" }
        nodes[id] = element
        return buildJsonObject { put("__node", id) }
    }
    private fun fromValue(value: JsonElement, url: String): RuleInput {
        val nodeId = (value as? JsonObject)?.get("__node")?.sourceString()?.toIntOrNull()
        val element = nodeId?.let(nodes::get)
        return if (element != null) RuleInput(url, root = element, session = this, readHtml = element::outerHtml)
        else if (value is JsonArray || value is JsonObject) RuleInput(url, jsonValue = value, session = this) { value.toString() }
        else input(value.sourceString(), url)
    }

    private fun bridge(method: String, args: List<JsonElement>): JsonElement {
        fun arg(index: Int = 0) = args.getOrNull(index).sourceString()
        fun bytes(index: Int): ByteArray = (args.getOrNull(index) as? JsonArray)?.map { it.sourceString().toInt().toByte() }?.toByteArray() ?: arg(index).encodeToByteArray()
        fun byteJson(value: ByteArray) = JsonArray(value.map { JsonPrimitive(it.toInt()) })
        return when (method) {
            "textToBytes" -> byteJson((sourceEncoding(arg(1)) ?: SourceEncoding.UTF8).encode(arg()))
            "bytesToText" -> JsonPrimitive(decodeBytes(bytes(0), arg(1)))
            "base64ToBytes" -> byteJson(base64Bytes(arg()))
            "hexToBytes" -> byteJson(arg().chunked(2).map { it.toInt(16).toByte() }.toByteArray())
            "bytesToBase64" -> JsonPrimitive(bytes(0).encodeBase64())
            "cipher" -> byteJson(sourceCipher(arg(), arg(1) == "true", bytes(2), bytes(3), bytes(4)))
            "toNumChapter" -> JsonPrimitive(chapterOrdinal(arg()) ?: 0)
            "get" -> JsonPrimitive(variables[arg()].orEmpty())
            "put" -> JsonPrimitive(arg(1).also { variables[arg()] = it })
            "ajax" -> JsonPrimitive(request(arg()))
            "openccLibrary" -> JsonPrimitive(sourceOpenCcScript)
            "htmlFormat" -> JsonPrimitive(engine.content(arg(), "body@html"))
            "requestUrl" -> {
                val (url, options) = splitUrlOptions(arg())
                val combined = options + (args.getOrNull(1) as? JsonObject).orEmpty()
                JsonPrimitive(if (combined.isEmpty()) url else "$url,${JsonObject(combined)}")
            }
            "getString" -> JsonPrimitive(text(current, arg(), arg(1) == "true"))
            "getStringList" -> evaluate(current, arg(), stringList = true).let { if (it is JsonArray) it else JsonArray(listOf(it)) }
            "getElements" -> JsonArray(elements(current, arg()).map(::value))
            "setContent" -> { current = input(arg(), arg(1).ifBlank { current.baseUrl }); JsonNull }
            "parseHtml" -> node(Ksoup.parse(arg(), arg(1).ifBlank { current.baseUrl }))
            "node" -> {
                val element = nodes[arg().toInt()] ?: error("网页节点已经释放")
                when (arg(1)) {
                    "select" -> JsonArray(element.select(arg(2)).map(::node))
                    "selectFirst" -> element.selectFirst(arg(2))?.let(::node) ?: JsonNull
                    "text" -> if (args.size > 2) node(element.text(arg(2))) else JsonPrimitive(element.text())
                    "ownText" -> JsonPrimitive(element.ownText())
                    "html" -> if (args.size > 2) node(element.html(arg(2))) else JsonPrimitive(element.html())
                    "outerHtml", "toString" -> JsonPrimitive(element.outerHtml())
                    "attr" -> if (args.size > 3) node(element.attr(arg(2), arg(3))) else JsonPrimitive(element.attr(arg(2)))
                    "absUrl" -> JsonPrimitive(element.absUrl(arg(2)))
                    "hasAttr" -> JsonPrimitive(element.hasAttr(arg(2)))
                    "removeAttr" -> node(element.removeAttr(arg(2)))
                    "tagName" -> JsonPrimitive(element.tagName())
                    "id" -> JsonPrimitive(element.id())
                    "className" -> JsonPrimitive(element.className())
                    "hasClass" -> JsonPrimitive(element.hasClass(arg(2)))
                    "addClass" -> node(element.addClass(arg(2)))
                    "removeClass" -> node(element.removeClass(arg(2)))
                    "children" -> JsonArray(element.children().map(::node))
                    "child" -> node(element.child(arg(2).toInt()))
                    "parent" -> element.parent()?.let(::node) ?: JsonNull
                    "parents" -> JsonArray(element.parents().map(::node))
                    "nextElementSibling" -> element.nextElementSibling()?.let(::node) ?: JsonNull
                    "previousElementSibling" -> element.previousElementSibling()?.let(::node) ?: JsonNull
                    "siblingElements" -> JsonArray(element.siblingElements().map(::node))
                    "getElementsByTag" -> JsonArray(element.getElementsByTag(arg(2)).map(::node))
                    "getElementsByClass" -> JsonArray(element.getElementsByClass(arg(2)).map(::node))
                    "getElementById" -> element.getElementById(arg(2))?.let(::node) ?: JsonNull
                    "textNodes" -> JsonArray(element.textNodes().map { buildJsonObject { put("__text", it.text()) } })
                    "clone" -> node(element.clone())
                    "append" -> node(element.append(arg(2)))
                    "prepend" -> node(element.prepend(arg(2)))
                    "before" -> node(element.before(arg(2)))
                    "after" -> node(element.after(arg(2)))
                    "empty" -> node(element.empty())
                    "remove" -> { element.remove(); node(element) }
                    else -> error("未知网页节点方法：${arg(1)}")
                }
            }
            "encodeURI" -> JsonPrimitive(encodeSourceValue(arg(), sourceEncoding(arg(1)) ?: SourceEncoding.UTF8))
            "base64Encode" -> JsonPrimitive(arg().encodeToByteArray().encodeBase64())
            "base64Decode" -> JsonPrimitive(decodeBytes(base64Bytes(arg()), arg(1)))
            "hexDecodeToString" -> JsonPrimitive(arg().chunked(2).map { it.toInt(16).toByte() }.toByteArray().decodeToString())
            "hexEncodeToString" -> JsonPrimitive(hex(arg().encodeToByteArray()))
            "md5Encode", "md5Encode16", "digestHex", "HMacHex" -> JsonPrimitive(sourceDigest(method, args.map { it.sourceString() }))
            "getWebViewUA", "getUserAgent" -> JsonPrimitive("Mozilla/5.0 kmpRead/1.0")
            "log", "toast", "longToast" -> JsonNull
            else -> extension(method, args)
        }
    }

    private fun base64Bytes(value: String): ByteArray = value.filterNot(Char::isWhitespace)
        .replace('-', '+').replace('_', '/').let { (it + "=".repeat((4 - it.length % 4) % 4)).decodeBase64Bytes() }

    private fun decodeBytes(bytes: ByteArray, charset: String): String {
        val encoding = sourceEncoding(charset) ?: SourceEncoding.UTF8
        return if (encoding == SourceEncoding.UTF8) bytes.decodeToString()
        else requireNotNull(decodeLegacySourceText(bytes, encoding)) { "字符无法用 ${encoding.label} 解码" }
    }

    companion object {
        fun endsWithScript(rule: String): Boolean = split(rule).lastOrNull()?.first == true
        fun needsEvaluation(rule: String): Boolean = listOf("@js:", "<js>", "@get:", "@put:", "{{", "@xpath:").any { rule.contains(it, true) } || rule.startsWith("//") || rule.startsWith(":") || rule.matches(Regex("\\$[0-9]+"))
        fun startsWithScript(rule: String): Boolean = rule.trimStart().let { it.startsWith("@js:", true) || it.startsWith("<js>", true) }
        private fun split(rule: String): List<Pair<Boolean, String>> {
            val result = mutableListOf<Pair<Boolean, String>>()
            var start = 0
            val markers = Regex("<js>|@js:", RegexOption.IGNORE_CASE)
            while (start < rule.length) {
                val match = markers.find(rule, start) ?: break
                if (match.range.first > start) result += false to rule.substring(start, match.range.first).trim()
                val begin = match.range.last + 1
                if (match.value.equals("@js:", true)) { result += true to rule.substring(begin); start = rule.length; break }
                val end = rule.indexOf("</js>", begin, ignoreCase = true)
                require(end >= 0) { "脚本缺少 </js>" }
                result += true to rule.substring(begin, end)
                start = end + 5
            }
            if (start < rule.length) result += false to rule.substring(start).trim()
            return result
        }
        private fun substitute(rule: String, replace: (String) -> String): String = buildString {
            var start = 0
            while (start < rule.length) {
                val marker = rule.indexOf("{{", start)
                if (marker < 0) { append(rule.substring(start)); break }
                append(rule.substring(start, marker))
                val end = balancedEnd(rule, marker + 1, '{', '}')
                require(rule.getOrNull(end) == '}') { "规则表达式缺少 }}" }
                append(replace(rule.substring(marker + 2, end - 1)))
                start = end + 1
            }
        }
        private fun balancedEnd(value: String, start: Int, open: Char, close: Char): Int {
            var depth = 0; var quote: Char? = null; var escaped = false
            for (i in start until value.length) {
                val c = value[i]
                if (escaped) { escaped = false; continue }
                if (quote != null) { if (c == '\\') escaped = true else if (c == quote) quote = null; continue }
                if (c == '\'' || c == '"' || c == '`') { quote = c; continue }
                if (c == open) depth++
                if (c == close && --depth == 0) return i + 1
                // Only a closing delimiter decrements the nesting depth.
                if (c != close) continue
            }
            error("规则括号没有闭合")
        }
    }
}
