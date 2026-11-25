package com.compose.read.source

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

/** 阅读 3.0 JSON 字段。当前支持文本网站；不执行书源 JavaScript。 */
@Serializable
data class LegadoBookSource(
    val bookSourceUrl: String,
    val bookSourceName: String,
    val bookSourceGroup: String? = null,
    val bookSourceType: Int = 0,
    val enabled: Boolean = true,
    val enabledExplore: Boolean = true,
    val header: String = "",
    val searchUrl: String = "",
    val exploreUrl: String = "",
    val ruleSearch: BookListRule = BookListRule(),
    val ruleExplore: BookListRule = BookListRule(),
    val ruleBookInfo: BookInfoRule = BookInfoRule(),
    val ruleToc: TocRule = TocRule(),
    val ruleContent: ContentRule = ContentRule(),
    val bookUrlPattern: String = "",
)

@Serializable
data class BookListRule(
    val bookList: String = "",
    val name: String = "",
    val author: String = "",
    val bookUrl: String = "",
    val coverUrl: String = "",
    val intro: String = "",
    val kind: String = "",
    val lastChapter: String = "",
)

@Serializable
data class BookInfoRule(
    val init: String = "",
    val name: String = "",
    val author: String = "",
    val coverUrl: String = "",
    val intro: String = "",
    val tocUrl: String = "",
    val kind: String = "",
    val lastChapter: String = "",
)

@Serializable
data class TocRule(
    val chapterList: String = "",
    val chapterName: String = "",
    val chapterUrl: String = "",
    val nextTocUrl: String = "",
    val isVolume: String = "",
    val preUpdateJs: String = "",
    val formatJs: String = "",
)

@Serializable
data class ContentRule(
    val content: String = "",
    val nextContentUrl: String = "",
    val replaceRegex: String = "",
    val webJs: String = "",
    val sourceRegex: String = "",
)

data class SourceBook(
    val sourceUrl: String,
    val bookUrl: String,
    val name: String,
    val author: String = "",
    val coverUrl: String? = null,
    val intro: String = "",
    val tocUrl: String? = null,
    val tags: List<String> = emptyList(),
    val latestChapter: String = "",
)

data class SourceChapter(val title: String, val url: String)

@Serializable
data class ExploreCategory(val title: String, val url: String)

internal data class ImportedBookSource(val source: LegadoBookSource, val definition: JsonObject)

object BookSourceParser {
    internal val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
    }

    /** 同时接受单个书源和阅读导出的书源数组，整批验证后才返回。 */
    fun parse(json: String): List<LegadoBookSource> = parseEntries(json).map { it.source }

    /** 只规范化用于执行的字段，持久化时保留用户导入的原始对象。 */
    internal fun parseEntries(json: String): List<ImportedBookSource> {
        val root = try {
            this.json.parseToJsonElement(json.removePrefix("\uFEFF").trim())
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("书源 JSON 格式错误：${error.message}", error)
        }
        val entries = when (root) {
            is JsonObject -> listOf(root)
            is JsonArray -> root.toList()
            else -> throw IllegalArgumentException("书源必须是 JSON 对象或数组")
        }
        require(entries.isNotEmpty()) { "书源列表为空" }
        return entries.mapIndexed { index, entry ->
            try {
                require(entry is JsonObject) { "书源必须是对象" }
                val source = this.json.decodeFromJsonElement<LegadoBookSource>(normalize(entry))
                require(source.bookSourceName.isNotBlank()) { "缺少 bookSourceName" }
                require(source.bookSourceUrl.isNotBlank()) { "缺少 bookSourceUrl" }
                require(source.bookSourceType == 0) { "暂只支持文本书源（bookSourceType=0）" }
                ImportedBookSource(source, entry)
            } catch (error: IllegalArgumentException) {
                throw IllegalArgumentException("第 ${index + 1} 个书源无效：${error.message}", error)
            }
        }.distinctBy { it.source.bookSourceUrl }
    }

    fun encode(source: LegadoBookSource): String = json.encodeToString(source)

    private val ruleSections = setOf("ruleSearch", "ruleExplore", "ruleBookInfo", "ruleToc", "ruleContent")

    private fun normalize(source: JsonObject): JsonObject = JsonObject(source.mapValues { (key, value) ->
        when {
            key in ruleSections && value is JsonPrimitive && value != JsonNull && value.isString ->
                if (value.content.isBlank()) JsonObject(emptyMap()) else json.parseToJsonElement(value.content)
            key in setOf("header", "exploreUrl") && (value is JsonObject || value is JsonArray) ->
                JsonPrimitive(value.toString())
            else -> value
        }
    })
}
