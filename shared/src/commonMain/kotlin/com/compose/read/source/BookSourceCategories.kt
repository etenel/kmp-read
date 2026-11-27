package com.compose.read.source

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

internal fun parseExploreCategories(source: LegadoBookSource): List<ExploreCategory> {
    if (!source.enabledExplore || source.exploreUrl.isBlank()) return emptyList()
    val value = source.exploreUrl.trim()
    val categories = if (value.startsWith('[')) {
        val array = try {
            BookSourceParser.json.parseToJsonElement(value)
        } catch (_: IllegalArgumentException) {
            BookSourceParser.json.parseToJsonElement(normalizeLegacySourceJson(value))
        }
        require(array is JsonArray) { "发现分类必须为 JSON 数组" }
        array.map { entry ->
            require(entry is JsonObject) { "发现分类必须为对象" }
            ExploreCategory(entry["title"].sourceString().trim(), entry["url"].sourceString().trim())
        }
    } else {
        rejectSourceScript(value)
        value.split("&&", "\n").filter { it.isNotBlank() }.map { entry ->
            require("::" in entry) { "发现分类格式应为 名称::链接，以 && 或换行分隔" }
            ExploreCategory(entry.substringBefore("::").trim(), entry.substringAfter("::").trim())
        }
    }
    return categories.filter { it.title.isNotBlank() }.distinct().takeIf { list -> list.any { it.url.isNotBlank() } }.orEmpty()
}

// Imported sources may explicitly mark their status in the name or group.
internal val LegadoBookSource.isObsoleteSource: Boolean
    get() = !enabled || listOf(bookSourceName, bookSourceGroup.orEmpty()).any { label ->
        label.contains("废弃") || label.contains("失效")
    }
