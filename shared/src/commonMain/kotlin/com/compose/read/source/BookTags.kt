package com.compose.read.source

import kotlinx.coroutines.CancellationException

private val tagSeparators = Regex("[\\r\\n,，、;；|｜]+")

// 空格和斜杠也是题材名的一部分（如 Science Fiction、Sci-Fi/Fantasy）。
internal fun normalizeBookTags(values: List<String>): List<String> =
    values.flatMap { it.split(tagSeparators) }
        .map(String::trim)
        .filter(String::isNotEmpty)
        .distinct()

internal fun extractBookTags(engine: LegadoRuleEngine, input: RuleInput, rule: String): List<String> {
    if (rule.isBlank()) return emptyList()
    return try {
        normalizeBookTags(engine.texts(input, rule))
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        // 可选的分类规则失效时，书名、目录和正文仍可使用。
        emptyList()
    }
}
