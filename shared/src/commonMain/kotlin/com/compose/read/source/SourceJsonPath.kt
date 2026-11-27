package com.compose.read.source

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The data-only JSONPath operations used by text sources. */
internal object SourceJsonPath {
    fun query(root: JsonElement, path: String): List<JsonElement> = compile(path)(root)

    fun compile(path: String): (JsonElement) -> List<JsonElement> {
        val steps = Parser(path.trim()).parse()
        return { root -> query(root, steps) }
    }

    private fun query(root: JsonElement, steps: List<Step>): List<JsonElement> {
        var current = listOf(root)
        var budget = MAX_VISITED_NODES
        for ((descendants, selectors) in steps) {
            current = buildList {
                fun select(node: JsonElement) {
                    require(--budget >= 0) { "JSONPath 匹配范围过大，请缩小规则范围" }
                    for (selector in selectors) {
                        selector.addMatches(node, this)
                        require(size <= MAX_MATCHES) { "JSONPath 匹配结果过多，请缩小规则范围" }
                    }
                }
                for (node in current) {
                    if (!descendants) {
                        select(node)
                        continue
                    }
                    val pending = ArrayDeque<JsonElement>()
                    pending.addLast(node)
                    while (pending.isNotEmpty()) {
                        val next = pending.removeLast()
                        select(next)
                        children(next).asReversed().forEach(pending::addLast)
                    }
                }
            }
        }
        return current
    }

    private fun children(node: JsonElement): List<JsonElement> = when (node) {
        is JsonArray -> node
        is JsonObject -> node.values.toList()
        else -> emptyList()
    }

    private data class Step(val descendants: Boolean, val selectors: List<Selector>)

    private sealed interface Selector {
        fun addMatches(node: JsonElement, results: MutableList<JsonElement>)

        class Filter(private val predicate: (JsonElement) -> Boolean) : Selector {
            override fun addMatches(node: JsonElement, results: MutableList<JsonElement>) {
                children(node).filterTo(results, predicate)
            }
        }

        data object Wildcard : Selector {
            override fun addMatches(node: JsonElement, results: MutableList<JsonElement>) {
                results.addAll(children(node))
            }
        }

        data class Name(val key: String) : Selector {
            override fun addMatches(node: JsonElement, results: MutableList<JsonElement>) {
                if (node is JsonObject) node[key]?.let(results::add)
            }
        }

        data class Index(val value: Int) : Selector {
            override fun addMatches(node: JsonElement, results: MutableList<JsonElement>) {
                if (node is JsonArray) node.getOrNull(if (value < 0) node.size + value else value)?.let(results::add)
            }
        }

        data class Slice(val start: Int?, val end: Int?, val step: Int) : Selector {
            override fun addMatches(node: JsonElement, results: MutableList<JsonElement>) {
                if (node !is JsonArray || node.isEmpty() || step == 0) return
                val length = node.size.toLong()
                fun relative(value: Int): Long = if (value < 0) length + value else value.toLong()
                if (step > 0) {
                    var i = (start?.let(::relative) ?: 0L).coerceIn(0, length)
                    val limit = (end?.let(::relative) ?: length).coerceIn(0, length)
                    while (i < limit) {
                        results.add(node[i.toInt()])
                        i += step
                    }
                } else {
                    var i = (start?.let(::relative) ?: length - 1).coerceIn(-1, length - 1)
                    val limit = (end?.let(::relative) ?: -1L).coerceIn(-1, length - 1)
                    while (i > limit) {
                        results.add(node[i.toInt()])
                        i += step
                    }
                }
            }
        }
    }

    private class Parser(val path: String) {
        var index = 0

        fun parse(): List<Step> {
            require(path.isNotEmpty() && path.length <= 4096) { "JSONPath 为空或过长" }
            val explicitRoot = consume('$')
            if (explicitRoot && index == path.length) return emptyList()
            val steps = mutableListOf<Step>()
            while (index < path.length) {
                val dot = consume('.')
                val descendants = dot && consume('.')
                val next = peek()
                val selectors = when {
                    next == '[' -> bracket()
                    dot || (steps.isEmpty() && !explicitRoot) -> listOf(if (consume('*')) Selector.Wildcard else name())
                    else -> invalid()
                }
                steps.add(Step(descendants, selectors))
                require(steps.size <= 64) { "JSONPath 层数过多" }
            }
            return steps
        }

        private fun name(): Selector {
            val start = index
            while (peek()?.let { it == '_' || it == '$' || it == '-' || it.isLetterOrDigit() } == true) index++
            if (index == start) invalid()
            return Selector.Name(path.substring(start, index))
        }

        private fun bracket(): List<Selector> {
            index++ // '['
            val selectors = mutableListOf<Selector>()
            do {
                spaces()
                val result = when (val char = peek()) {
                    '"', '\'' -> Selector.Name(quoted(char))
                    '*' -> { index++; Selector.Wildcard }
                    '?' -> filter()
                    else -> arraySelector()
                }
                selectors.add(result)
                spaces()
            } while (consume(','))
            if (!consume(']')) invalid()
            return selectors
        }

        private fun filter(): Selector {
            index++
            if (!consume('(')) invalid()
            val start = index
            var depth = 1
            var quote: Char? = null
            var escaped = false
            while (index < path.length) {
                val c = path[index++]
                if (escaped) { escaped = false; continue }
                if (quote != null) { if (c == '\\') escaped = true else if (c == quote) quote = null; continue }
                if (c == '\'' || c == '"' || c == '/') { quote = c; continue }
                if (c == '(') depth++
                if (c == ')' && --depth == 0) return Selector.Filter(SourceJsonFilter.compile(path.substring(start, index - 1)))
            }
            invalid()
        }

        private fun quoted(quote: Char): String {
            index++
            val start = index
            val value = StringBuilder()
            while (index < path.length) {
                val char = path[index++]
                if (char == quote) return value.toString()
                if (char == '\\') {
                    val escape = peek() ?: invalid()
                    index++
                    value.append(when (escape) {
                        '\\', '/', '"', '\'' -> escape
                        'b' -> '\b'
                        'f' -> '\u000c'
                        'n' -> '\n'
                        'r' -> '\r'
                        't' -> '\t'
                        'u' -> {
                            if (index + 4 > path.length) invalid()
                            val hex = path.substring(index, index + 4).toIntOrNull(16) ?: invalid()
                            index += 4
                            hex.toChar()
                        }
                        else -> invalid()
                    })
                } else {
                    if (char.code < 32) invalid()
                    value.append(char)
                }
            }
            invalid(start)
        }

        private fun arraySelector(): Selector {
            val start = number()
            spaces()
            if (!consume(':')) return Selector.Index(start ?: invalid())
            spaces()
            val end = number()
            spaces()
            val step = if (consume(':')) { spaces(); number() ?: 1 } else 1
            return Selector.Slice(start, end, step)
        }

        private fun number(): Int? {
            val start = index
            if (consume('-') && peek()?.isDigit() != true) invalid()
            while (peek()?.let { it in '0'..'9' } == true) index++
            return if (index == start) null else path.substring(start, index).toIntOrNull() ?: invalid()
        }

        private fun peek(): Char? = path.getOrNull(index)
        private fun consume(char: Char): Boolean {
            if (peek() != char) return false
            index++
            return true
        }
        private fun spaces() { while (peek()?.isWhitespace() == true) index++ }
        private fun invalid(at: Int = index): Nothing =
            throw IllegalArgumentException("无效的 JSONPath（第 " + (at + 1) + " 个字符）：$path")
    }

    private const val MAX_VISITED_NODES = 500_000
    private const val MAX_MATCHES = 100_000
}

internal fun flattenJsonSelection(values: List<JsonElement>): List<JsonElement> =
    values.flatMap { if (it is JsonArray) it else listOf(it) }

internal fun JsonElement.sourceJsonText(): String = when (this) {
    JsonNull -> ""
    is JsonPrimitive -> content
    else -> toString()
}
