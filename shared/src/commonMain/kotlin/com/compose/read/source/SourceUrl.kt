package com.compose.read.source

import io.ktor.http.URLBuilder
import io.ktor.http.encodedPath
import io.ktor.http.takeFrom
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** HTTP URL resolution shared by discovery, detail, TOC and content pages. */
internal fun resolveSourceUrl(baseUrl: String, reference: String): String {
    val value = reference.trim()
    require(value.isNotBlank()) { "网页链接为空" }
    val absolute = when {
        value.startsWith("http://", true) || value.startsWith("https://", true) -> value
        Regex("^[A-Za-z][A-Za-z0-9+.-]*:").containsMatchIn(value) ->
            throw IllegalArgumentException("不支持的链接协议：${value.substringBefore(':')}")
        else -> {
            val base = URLBuilder().takeFrom(baseUrl)
            require(base.protocol.name in setOf("http", "https")) { "书源需要提供 HTTP(S) 网站地址" }
            val origin = baseUrl.substringBefore("//") + "//" + baseUrl.substringAfter("//").substringBefore('/').substringBefore('?').substringBefore('#')
            val basePath = base.encodedPath.ifEmpty { "/" }
            when {
                value.startsWith("//") -> "${base.protocol.name}:$value"
                value.startsWith('#') -> baseUrl.substringBefore('#') + value
                value.startsWith('?') -> origin + basePath + value
                value.startsWith('/') -> origin + value
                else -> origin + basePath.substringBeforeLast('/') + "/" + value
            }
        }
    }
    val url = URLBuilder().takeFrom(absolute)
    require(url.protocol.name in setOf("http", "https") && url.host.isNotBlank()) { "无效网页链接：$absolute" }
    val authorityStart = absolute.indexOf("://") + 3
    val authorityEnd = absolute.indexOfFirstFrom(authorityStart) { it == '/' || it == '?' || it == '#' }
    val pathStart = if (authorityEnd < 0) absolute.length else authorityEnd
    val prefix = absolute.take(pathStart)
    val pathAndQuery = absolute.drop(pathStart)
    val path = pathAndQuery.substringBefore('?').substringBefore('#')
    val suffix = pathAndQuery.drop(path.length).substringBefore('#')
    val segments = mutableListOf<String>()
    path.removePrefix("/").split('/').forEach { segment ->
        when (segment) {
            ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
            "." -> Unit
            else -> segments.add(segment)
        }
    }
    var normalized = "/" + segments.joinToString("/")
    if (path.endsWith("/.") || path.endsWith("/..")) normalized += "/"
    return prefix.substringBefore('#') + normalized + suffix
}

private inline fun String.indexOfFirstFrom(start: Int, predicate: (Char) -> Boolean): Int {
    for (index in start until length) if (predicate(this[index])) return index
    return -1
}

private val templateVariable = Regex(
    """\{\{\s*(key|page(?:\s*[+-]\s*\d{1,10})?|java\.encodeURI\(\s*key\s*,\s*(['"])([A-Za-z0-9_-]+)\2\s*\))\s*\}\}""",
)

internal fun expandSourceTemplate(
    value: String, key: String, page: Int, encodeKey: Boolean = true, encoding: SourceEncoding = SourceEncoding.UTF8,
): String {
    require(page >= 1) { "页码必须从 1 开始" }
    rejectSourceScript(value)
    require(!templateVariable.replace(value, "").contains("{{")) {
        "暂不支持 URL 中的 JavaScript 表达式；支持关键词、页码偏移和同站点 Cookie 模板"
    }
    // 仅解析书源模板。关键词可能包含 <>、{{}} 等普通文本，插入后不能再次当成规则执行。
    val selectedPage = Regex("<([^<>]+)>").replace(value) { match ->
        val options = match.groupValues[1].split(',')
        options[(page - 1).coerceAtMost(options.lastIndex)].trim()
    }
    return templateVariable.replace(selectedPage) { match ->
        val expression = match.groupValues[1]
        when {
            expression.startsWith("page") -> {
                val offset = expression.drop(4).filterNot(Char::isWhitespace).ifEmpty { "0" }.toLong()
                val result = page.toLong() + offset
                require(result in 0L..Int.MAX_VALUE.toLong()) { "分页偏移超出可用范围" }
                result.toString()
            }
            expression == "key" -> if (encodeKey) encodeSourceValue(key, encoding) else key
            else -> {
                val label = match.groupValues[3]
                val specified = requireNotNull(sourceEncoding(label)) { "暂不支持 $label 编码的书源请求" }
                encodeSourceValue(key, specified)
            }
        }
    }
}

internal fun rejectSourceScript(value: String) {
    require(!value.contains("@js:", true) && !value.contains("<js>", true)) {
        "此书源需要 JavaScript，当前网页解析暂不支持"
    }
}

private val nonAscii = Regex("[^\\x00-\\x7F]+")

internal fun encodeSourceValue(value: String, encoding: SourceEncoding): String {
    val digits = "0123456789ABCDEF"
    fun StringBuilder.appendByte(code: Int) {
        append('%').append(digits[code ushr 4]).append(digits[code and 15])
    }
    return buildString {
        var from = 0
        fun appendAscii(end: Int) {
            for (index in from until end) {
                val char = value[index]
                if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-._~") append(char)
                else appendByte(char.code)
            }
        }
        for (span in nonAscii.findAll(value)) {
            appendAscii(span.range.first)
            for (byte in encoding.encode(span.value)) appendByte(byte.toInt() and 255)
            from = span.range.last + 1
        }
        appendAscii(value.length)
    }
}

// Preserve existing % escapes, ASCII separators, and '+' from the source template.
internal fun encodeLiteralNonAscii(value: String, encoding: SourceEncoding): String =
    nonAscii.replace(value) { encodeSourceValue(it.value, encoding) }

// Some older exports wrap a literal User-Agent in an IIFE. Read only that
// declaration shape; nothing in the header is evaluated or executed.
// Android's regex engine requires closing braces to be escaped as well.
private val staticUserAgentWrapper = Regex(
    """\s*<js>\s*\(\s*\(\s*\)\s*=>\s*\{\s*(?:var|let|const)\s+([A-Za-z_][A-Za-z0-9_]*)\s*=""" +
        """\s*("(?:[^"\\]|\\.)*")\s*;\s*(?:var|let|const)\s+([A-Za-z_][A-Za-z0-9_]*)\s*=""" +
        """\s*\{\s*"User-Agent"\s*:\s*\1\s*\}\s*;\s*return\s+JSON\.stringify\(\s*\3\s*\)\s*;?""" +
        """\s*\}\s*\)\s*\(\s*\)\s*;?\s*</js>\s*""",
)

internal fun sourceHeaders(value: String): Map<String, String> {
    if (value.isBlank()) return emptyMap()
    staticUserAgentWrapper.matchEntire(value)?.let { match ->
        val userAgent = BookSourceParser.json.parseToJsonElement(match.groupValues[2]).sourceString()
        require(userAgent.isNotBlank() && '\r' !in userAgent && '\n' !in userAgent) { "User-Agent 请求头无效" }
        return mapOf("User-Agent" to userAgent)
    }
    rejectSourceScript(value)
    val headers = BookSourceParser.json.parseToJsonElement(value)
    require(headers is JsonObject) { "书源 header 必须为 JSON 对象字符串" }
    return headers.mapValues { (_, item) ->
        require(item is JsonPrimitive && item.contentOrNull != null) { "请求头的值必须为字符串" }
        item.content
    }
}

internal fun JsonElement?.sourceString(): String = when (this) {
    null -> ""
    is JsonPrimitive -> contentOrNull.orEmpty()
    else -> toString()
}

internal fun splitUrlOptions(value: String): Pair<String, JsonObject> {
    val marker = Regex(",\\s*(?=\\{)").find(value) ?: return value to JsonObject(emptyMap())
    val options = BookSourceParser.json.parseToJsonElement(value.substring(marker.range.last + 1))
    require(options is JsonObject) { "URL 请求参数必须是 JSON 对象" }
    return value.take(marker.range.first).trim() to options
}
