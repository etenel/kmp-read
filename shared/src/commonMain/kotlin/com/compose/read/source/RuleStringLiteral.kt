package com.compose.read.source

import kotlinx.serialization.json.JsonPrimitive

/** Reads a quoted literal without running scripts or resolving variables. */
internal fun ruleStringLiteral(value: String): String? {
    if (value.length < 2 || value.first() !in listOf('\'', '"')) return null
    val end = runCatching { quotedRuleEnd(value, 0) }.getOrNull() ?: return null
    if (end != value.length) return null
    return buildString {
        var index = 1
        while (index < end - 1) {
            val char = value[index++]
            if (char != '\\') {
                append(char)
                continue
            }
            when (val escape = value[index++]) {
                'n' -> append('\n')
                'r' -> append('\r')
                't' -> append('\t')
                'b' -> append('\b')
                'f' -> append('\u000c')
                '\'', '"', '/', '\\' -> append(escape)
                'x', 'u' -> {
                    val digits = if (escape == 'x') 2 else 4
                    if (index + digits > end - 1) return null
                    append((value.substring(index, index + digits).toIntOrNull(16) ?: return null).toChar())
                    index += digits
                }
                else -> return null
            }
        }
    }
}

internal fun quotedRuleEnd(value: String, start: Int): Int {
    val quote = value[start]
    var index = start + 1
    while (index < value.length) {
        when (value[index++]) {
            quote -> return index
            '\\' -> index++
        }
    }
    throw IllegalArgumentException("书源的引号没有闭合")
}

// Older Legado exports can use JS-style object literals. Normalize data tokens only.
internal fun normalizeLegacySourceJson(value: String): String = buildString {
    var index = 0
    while (index < value.length) {
        val char = value[index]
        when {
            char == '\'' || char == '"' -> {
                val end = quotedRuleEnd(value, index)
                val token = value.substring(index, end)
                append(if (char == '"') token else JsonPrimitive(requireNotNull(ruleStringLiteral(token))).toString())
                index = end
            }
            char == ',' -> {
                val next = value.indexOfNonWhitespace(index + 1)
                if (value.getOrNull(next) !in listOf(']', '}')) append(char)
                index++
            }
            char.isLetter() || char == '_' -> {
                val start = index++
                while (value.getOrNull(index)?.let { it.isLetterOrDigit() || it == '_' } == true) index++
                val token = value.substring(start, index)
                append(if (value.getOrNull(value.indexOfNonWhitespace(index)) == ':') JsonPrimitive(token).toString() else token)
            }
            else -> { append(char); index++ }
        }
    }
}

private fun String.indexOfNonWhitespace(start: Int): Int {
    var index = start
    while (getOrNull(index)?.isWhitespace() == true) index++
    return index
}

