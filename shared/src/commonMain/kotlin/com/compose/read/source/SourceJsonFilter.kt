package com.compose.read.source

import kotlinx.serialization.json.*

/** Predicate parser shared across platforms; JSONPath filters never depend on host Java reflection. */
internal object SourceJsonFilter {
    fun compile(expression: String): (JsonElement) -> Boolean {
        require(expression.length <= 4096) { "JSONPath 过滤表达式过长" }
        val value = unwrap(expression.trim())
        split(value, "||")?.let { val predicates = it.map(::compile); return { node -> predicates.any { it(node) } } }
        split(value, "&&")?.let { val predicates = it.map(::compile); return { node -> predicates.all { it(node) } } }
        if (value.startsWith('!') && !value.startsWith("!=")) { val inner = compile(value.drop(1)); return { !inner(it) } }
        for (operator in listOf("==", "!=", ">=", "<=", "=~", ">", "<", " in ", " nin ")) {
            val pair = split(value, operator) ?: continue
            require(pair.size == 2) { "无效 JSONPath 比较表达式" }
            val left = operand(pair[0])
            if (operator == "=~") {
                val pattern = pair[1].trim(); val end = pattern.lastIndexOf('/')
                require(pattern.startsWith('/') && end > 0) { "正则过滤应使用 /表达式/" }
                val regex = Regex(pattern.substring(1, end), if ('i' in pattern.substring(end + 1)) setOf(RegexOption.IGNORE_CASE) else emptySet())
                return { node -> regex.matches(left(node).sourceString()) }
            }
            val right = operand(pair[1])
            return { node ->
                val a = left(node); val b = right(node)
                val numbers = (a as? JsonPrimitive)?.doubleOrNull?.let { x -> (b as? JsonPrimitive)?.doubleOrNull?.let { y -> x.compareTo(y) } }
                when (operator.trim()) {
                    "==" -> if (numbers != null) numbers == 0 else a == b
                    "!=" -> if (numbers != null) numbers != 0 else a != b
                    ">" -> (numbers ?: a.sourceString().compareTo(b.sourceString())) > 0
                    "<" -> (numbers ?: a.sourceString().compareTo(b.sourceString())) < 0
                    ">=" -> (numbers ?: a.sourceString().compareTo(b.sourceString())) >= 0
                    "<=" -> (numbers ?: a.sourceString().compareTo(b.sourceString())) <= 0
                    "in" -> b is JsonArray && a in b
                    "nin" -> b is JsonArray && a !in b
                    else -> false
                }
            }
        }
        require(value.startsWith('@')) { "无效 JSONPath 过滤条件：$value" }
        val read = operand(value)
        return { node -> read(node) != JsonNull }
    }

    private fun operand(raw: String): (JsonElement) -> JsonElement {
        val value = raw.trim()
        if (value == "@") return { it }
        if (value.startsWith('@')) {
            val query = SourceJsonPath.compile("$" + value.drop(1))
            return { query(it).firstOrNull() ?: JsonNull }
        }
        val literal = ruleStringLiteral(value)?.let(::JsonPrimitive)
            ?: BookSourceParser.json.parseToJsonElement(normalizeLegacySourceJson(value))
        return { literal }
    }

    private fun unwrap(value: String): String {
        if (!value.startsWith('(') || !value.endsWith(')')) return value
        var depth = 0
        for (i in value.indices) {
            if (value[i] == '(') depth++
            if (value[i] == ')' && --depth == 0) return if (i == value.lastIndex) unwrap(value.substring(1, i).trim()) else value
        }
        return value
    }

    private fun split(value: String, token: String): List<String>? {
        var quote: Char? = null; var escaped = false; var depth = 0; var start = 0; var i = 0
        val parts = mutableListOf<String>()
        while (i < value.length) {
            val c = value[i]
            if (escaped) escaped = false
            else if (quote != null) { if (c == '\\') escaped = true else if (c == quote) quote = null }
            else if (c == '\'' || c == '"' || c == '/') quote = c
            else if (c == '(' || c == '[') depth++
            else if (c == ')' || c == ']') depth--
            else if (depth == 0 && value.startsWith(token, i)) {
                parts += value.substring(start, i); i += token.length; start = i; continue
            }
            i++
        }
        if (parts.isEmpty()) return null
        parts += value.substring(start)
        return parts
    }
}
