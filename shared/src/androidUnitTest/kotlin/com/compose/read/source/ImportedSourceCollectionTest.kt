package com.compose.read.source

import java.io.File
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Opt in with KMPREAD_SOURCE_COLLECTION; normal tests never require a live website. */
class ImportedSourceCollectionTest {
    @Test fun givenImportedCollection_whenCheckingOriginalRecipes_thenReportsEachStage() = runBlocking {
        val path = System.getenv("KMPREAD_SOURCE_COLLECTION") ?: return@runBlocking
        val preview = previewSourceImport(File(path).readText(), emptyMap())
        val filter = System.getenv("KMPREAD_SOURCE_FILTER") ?: "中华典藏|三七小说|七猫小说|七点小说"
        val selected = preview.items.filter { it.valid && Regex(filter).containsMatchIn(it.name) }.take(8)
        val results = mutableListOf<JsonObject>()
        for (item in selected) {
            val source = BookSourceParser.parse(item.definition).single()
            val client = LegadoSourceClient()
            var stage = "分类"
            var categoryCount = 0; var bookCount = 0; var chapterCount = 0; var characters = 0
            val started = System.nanoTime()
            val result = runCatching {
                withTimeout(50_000) {
                    val categories = client.loadExploreCategories(source)
                    categoryCount = categories.size
                    stage = "发现列表"
                    val first = categories.firstOrNull { it.url.isNotBlank() }
                    val books = if (first != null) client.explore(source, first.url) else client.search(source, "三国")
                    bookCount = books.size
                    check(books.isNotEmpty()) { "没有书籍，后续阶段未验证" }
                    stage = "详情"
                    val detail = client.bookInfo(source, books.first())
                    stage = "目录"
                    val chapters = client.chapters(source, detail)
                    chapterCount = chapters.size
                    stage = "正文"
                    characters = client.content(source, chapters.first().url, chapters.getOrNull(1)?.url, detail, chapters.first().variable,
                        chapterIndex = 0, chapterContext = chapters.first()).length
                }
            }
            results += buildJsonObject {
                put("name", source.bookSourceName); put("source", source.bookSourceUrl); put("stage", stage)
                put("categories", categoryCount); put("books", bookCount); put("chapters", chapterCount); put("characters", characters)
                put("elapsedMs", (System.nanoTime() - started) / 1_000_000)
                put("success", result.isSuccess); put("error", result.exceptionOrNull()?.message.orEmpty())
            }
            println(results.last())
        }
        File(System.getenv("KMPREAD_SOURCE_REPORT") ?: "/tmp/kmpread-source-validation.json").writeText(buildJsonObject {
            put("items", preview.items.size); put("valid", preview.validCount); put("skipped", preview.invalidCount); put("checks", JsonArray(results))
        }.toString())
        assertTrue(preview.validCount > 0)
        selected.forEach { assertEquals(BookSourceParser.json.parseToJsonElement(it.definition), BookSourceParser.parseEntries(it.definition).single().definition) }
    }
}
