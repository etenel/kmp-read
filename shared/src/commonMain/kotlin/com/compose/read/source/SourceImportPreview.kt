package com.compose.read.source

import kotlinx.serialization.json.*

data class SourceImportItem(
    val index: Int,
    val name: String,
    val url: String,
    val definition: String,
    val status: String,
    val valid: Boolean,
    val existing: Boolean = false,
)

data class SourceImportPreview(val items: List<SourceImportItem>) {
    val validCount: Int get() = items.count { it.valid }
    val updateCount: Int get() = items.count { it.valid && it.existing }
    val invalidCount: Int get() = items.count { !it.valid }
    fun selectedJson(indices: List<Int>, replaceExisting: Boolean): String = JsonArray(items
        .filter { it.valid && it.index in indices && (replaceExisting || !it.existing) }
        .map { BookSourceParser.json.parseToJsonElement(it.definition) }).toString()
}

internal fun previewSourceImport(text: String, existing: Map<String, String>): SourceImportPreview {
    val stripped = text.trim().removePrefix("\uFEFF")
    val root = runCatching { BookSourceParser.json.parseToJsonElement(stripped) }
        .getOrElse { BookSourceParser.json.parseToJsonElement(normalizeLegacySourceJson(stripped)) }
    val entries = when (root) { is JsonArray -> root.toList(); is JsonObject -> listOf(root); else -> error("书源必须是 JSON 对象或数组") }
    require(entries.isNotEmpty()) { "书源列表为空" }
    val rows = entries.mapIndexed { index, entry ->
        val raw = entry.toString()
        val parsed = runCatching { BookSourceParser.parse(raw).single() }
        val source = parsed.getOrNull()
        val name = source?.bookSourceName ?: (entry as? JsonObject)?.get("bookSourceName").sourceString().ifBlank { "第 ${index + 1} 项" }
        val url = source?.bookSourceUrl.orEmpty()
        val old = existing[url]
        SourceImportItem(index, name, url, raw,
            parsed.exceptionOrNull()?.message ?: if (old == null) "新增" else if (BookSourceParser.json.parseToJsonElement(old) == entry) "已存在，内容相同" else "更新已有书源",
            source != null, old != null)
    }
    val last = rows.filter { it.valid }.associate { it.url to it.index }
    return SourceImportPreview(rows.map { row ->
        if (row.valid && last[row.url] != row.index) row.copy(status = "同批重复，采用后面的定义", valid = false) else row
    })
}
