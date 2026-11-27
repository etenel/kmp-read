package com.compose.read.source

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

/** 阅读 3.0 JSON 字段。文本书源由共享规则流水线和平台 JavaScript 运行时执行。 */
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
    val jsLib: String = "",
    val enabledCookieJar: Boolean = true,
    val concurrentRate: String = "",
    val loginUrl: String = "",
    val loginUi: String = "",
    val loginCheckJs: String = "",
    val variableComment: String = "",
) {
    @kotlinx.serialization.Transient internal var originalDefinition: String = ""
}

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
    val isVip: String = "",
    val isPay: String = "",
    val updateTime: String = "",
)

@Serializable
data class ContentRule(
    val content: String = "",
    val nextContentUrl: String = "",
    val replaceRegex: String = "",
    val webJs: String = "",
    val sourceRegex: String = "",
)

@Serializable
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
    val variable: Map<String, String> = emptyMap(),
)

@Serializable
data class SourceChapter(
    val title: String,
    val url: String,
    val variable: Map<String, String> = emptyMap(),
    val isVip: Boolean = false,
    val isPay: Boolean = false,
    val isVolume: Boolean = false,
    val updateTime: String = "",
    val baseUrl: String = "",
    val bookUrl: String = "",
)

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
            parseSourceJson(json.trim().removePrefix("\uFEFF").trim())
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
                ImportedBookSource(source.also { it.originalDefinition = entry.toString() }, entry)
            } catch (error: IllegalArgumentException) {
                throw IllegalArgumentException("第 ${index + 1} 个书源无效：${error.message}", error)
            }
        }.distinctBy { it.source.bookSourceUrl }
    }

    private fun parseSourceJson(text: String) = try {
        json.parseToJsonElement(text)
    } catch (_: IllegalArgumentException) {
        json.parseToJsonElement(normalizeLegacySourceJson(text))
    }

    fun encode(source: LegadoBookSource): String {
        val original = runCatching { json.parseToJsonElement(source.originalDefinition) as JsonObject }.getOrNull().orEmpty()
        val executable = json.parseToJsonElement(json.encodeToString(source)) as JsonObject
        return JsonObject(original + executable).toString()
    }

    private val ruleSections = setOf("ruleSearch", "ruleExplore", "ruleBookInfo", "ruleToc", "ruleContent")

    private fun normalize(source: JsonObject): JsonObject = JsonObject(source.mapValues { (key, value) ->
        when {
            key in ruleSections && value is JsonPrimitive && value != JsonNull && value.isString ->
                if (value.content.isBlank()) JsonObject(emptyMap()) else parseSourceJson(value.content)
            key in setOf("header", "exploreUrl", "loginUi", "jsLib") && (value is JsonObject || value is JsonArray) ->
                JsonPrimitive(value.toString())
            else -> value
        }
    })
}
