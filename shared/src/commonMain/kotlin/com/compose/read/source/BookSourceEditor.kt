package com.compose.read.source

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

data class SourceRuleField(val path: String, val label: String, val example: String)
data class SourceRuleGroup(val title: String, val help: String, val fields: List<SourceRuleField>)

/** 表单按路径修改用户实际编辑的字段，保留原书源的扩展字段和字符串形式的规则组。 */
class SourceEditorDraft internal constructor(private val root: JsonObject) {
    fun value(path: String): String {
        val parent = path.substringBeforeLast('.', "")
        val entry = if (parent.isEmpty()) root[path] else groupObject(root[parent])[path.substringAfterLast('.')]
        return entry.sourceString()
    }

    fun updating(path: String, value: String): SourceEditorDraft {
        if (value == value(path)) return this
        val updated = root.toMutableMap()
        val parent = path.substringBeforeLast('.', "")
        if (parent.isEmpty()) {
            updated[path] = JsonPrimitive(value)
        } else {
            val previous = root[parent]
            val group = JsonObject(groupObject(previous) + (path.substringAfterLast('.') to JsonPrimitive(value)))
            updated[parent] = if (previous is JsonPrimitive && previous.isString) JsonPrimitive(group.toString()) else group
        }
        return SourceEditorDraft(JsonObject(updated))
    }

    private fun groupObject(entry: JsonElement?): JsonObject =
        (if (entry is JsonPrimitive && entry.isString && entry.content.isNotBlank()) {
            BookSourceParser.json.parseToJsonElement(entry.content)
        } else entry) as? JsonObject ?: JsonObject(emptyMap())

    fun definition(): String = root.toString()
    fun formattedJson(): String = pretty.encodeToString(JsonObject.serializer(), root)

    internal fun source(): LegadoBookSource {
        require(value("bookSourceName").isNotBlank()) { "请填写书源名称" }
        require(value("bookSourceUrl").isNotBlank()) { "请填写网站地址" }
        return BookSourceParser.parse(definition()).single()
    }

    /** 静态检查与访问目标网站的试运行分开，这样也能保存编写中的书源。 */
    fun checkRules(): String = try {
        val source = source()
        require(source.searchUrl.isNotBlank() || source.exploreUrl.isNotBlank()) { "请填写搜索网址或发现分类" }
        if (source.bookUrlPattern.isNotBlank()) Regex(source.bookUrlPattern)
        val search = source.ruleSearch
        if (source.searchUrl.isNotBlank() && search.bookList.isBlank()) {
            require(source.ruleBookInfo.name.isNotBlank()) { "搜索需要书籍列表规则，直达详情页时可改填详情书名规则" }
        }
        fun checkList(name: String, rule: BookListRule) {
            require(rule.bookList.isNotBlank() && rule.name.isNotBlank() && rule.bookUrl.isNotBlank()) {
                "${name}需要填写书籍列表、书名和详情链接"
            }
        }
        if (search.bookList.isNotBlank()) checkList("搜索列表", search)
        if (source.enabledExplore && source.exploreUrl.isNotBlank()) {
            checkList("发现列表", source.ruleExplore.takeIf { it.bookList.isNotBlank() } ?: search)
        }
        require(source.ruleToc.chapterList.isNotBlank()) { "请填写目录里的章节列表规则" }
        require(source.ruleContent.content.isNotBlank()) { "请填写正文里的章节内容规则" }
        "找书与阅读所需字段齐全，可试运行查看网站实际返回的内容。"
    } catch (e: Exception) { e.message ?: "书源字段有误" }

    private companion object { val pretty = Json { prettyPrint = true } }
}

object BookSourceEditor {
    fun empty(): SourceEditorDraft = SourceEditorDraft(JsonObject(emptyMap()))

    @Throws(IllegalArgumentException::class)
    fun fromJson(definition: String): SourceEditorDraft {
        val element = try { BookSourceParser.json.parseToJsonElement(definition.trim().removePrefix("\uFEFF")) }
        catch (e: IllegalArgumentException) { throw IllegalArgumentException("JSON 格式有误：${e.message}", e) }
        require(element is JsonObject) { "完整 JSON 应为单个书源对象" }
        for (section in listOf("ruleSearch", "ruleExplore", "ruleBookInfo", "ruleToc", "ruleContent")) {
            val field = element[section]
            if (field is JsonPrimitive && field.isString && field.content.isNotBlank()) {
                require(runCatching { BookSourceParser.json.parseToJsonElement(field.content) }.getOrNull() is JsonObject) {
                    "$section 应为规则对象或含对象的 JSON 字符串"
                }
            }
        }
        return SourceEditorDraft(element)
    }

    private fun fields(group: String, vararg fields: Triple<String, String, String>) =
        fields.map { (key, name, example) -> SourceRuleField(if (group.isEmpty()) key else "$group.$key", name, example) }

    private fun listFields(group: String) = fields(group,
        Triple("bookList", "书籍列表", ".book-card"),
        Triple("name", "书名", "a.title@text"),
        Triple("bookUrl", "详情链接", "a.title@href"),
        Triple("author", "作者", ".author@text"),
        Triple("kind", "标签", ".tag@text"),
        Triple("coverUrl", "封面图片", "img@src"),
        Triple("intro", "简介", ".summary@text"),
    )

    val groups = listOf(
        SourceRuleGroup("基本", "填写网站首页。请根据网站返回的 HTML 标签或 JSON 字段编写规则。", fields("",
            Triple("bookSourceName", "书源名称", "我的小说站"),
            Triple("bookSourceUrl", "网站地址", "https://books.example.org"),
            Triple("bookSourceGroup", "书源分组", "小说"),
            Triple("header", "请求头", """{"Referer":"https://books.example.org/"}"""),
        )),
        SourceRuleGroup("搜索", "把搜索网址里的关键词换成 {{key}}，页码换成 {{page}}。HTML 可用 a.title@text 取书名。JSON 可用 $.data.books[*] 取列表、$.title 取书名、/book/{$.id} 拼出详情链接。", fields("",
            Triple("searchUrl", "搜索网址", "/search?q={{key}}&page={{page}}"),
            Triple("bookUrlPattern", "直达详情页的网址正则", """https://books\.example\.org/book/\d+"""),
        ) + listFields("ruleSearch")),
        SourceRuleGroup("发现", "每行填写一个分类，名称和网址用 :: 隔开。列表结构与搜索页相同时，可将这组列表规则留空。", fields("",
            Triple("exploreUrl", "发现分类", "新书::/new?page={{page}}\n热门::/popular?page={{page}}"),
        ) + listFields("ruleExplore")),
        SourceRuleGroup("详情", "从书籍详情页补充资料；如果章节目录就在详情页，可留空目录链接。", fields("ruleBookInfo",
            Triple("init", "详情信息范围", "#book-info"),
            Triple("name", "书名", "h1@text"),
            Triple("author", "作者", ".author@text"),
            Triple("kind", "标签", ".tag@text"),
            Triple("intro", "简介", ".summary@text"),
            Triple("coverUrl", "封面图片", "img.cover@src"),
            Triple("tocUrl", "目录链接", "a.catalog@href"),
        )),
        SourceRuleGroup("目录", "先选中每一章的链接。名称和网址留空时，分别取该节点的文字和 href。目录倒序可在列表规则前加 -。", fields("ruleToc",
            Triple("chapterList", "章节列表", "#chapters a"),
            Triple("chapterName", "章节名称", "text"),
            Triple("chapterUrl", "章节链接", "href"),
            Triple("nextTocUrl", "下一页目录", "a.next@href"),
            Triple("isVolume", "分卷标记", "data-volume"),
        )),
        SourceRuleGroup("正文", "填写正文所在的 HTML 元素或 JSON 字段。章节有多页时可填写同章下一页链接。", fields("ruleContent",
            Triple("content", "章节内容", "#content@html"),
            Triple("nextContentUrl", "同章下一页", "a.next-page@href"),
            Triple("replaceRegex", "正文清理", "##请收藏本站.*"),
        )),
    )
}
