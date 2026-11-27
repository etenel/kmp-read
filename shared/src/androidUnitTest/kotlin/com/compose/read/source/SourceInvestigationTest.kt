package com.compose.read.source

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import kotlin.test.Test

/** Explicit live diagnosis; each stage is independent so an empty discovery does not hide working search. */
class SourceInvestigationTest {
    @Test fun givenOriginalSources_whenCheckingColdAndWarmSessions_thenReportsIndependentStages() = runBlocking {
        val file = System.getenv("KMPREAD_SOURCE_INVESTIGATION") ?: return@runBlocking
        val selected = BookSourceParser.parse(File(file).readText()).filter { it.bookSourceName.contains("七点") || it.bookSourceName.contains("三七") }
        val reports = mutableListOf<JsonObject>()
        for (source in selected) {
            val client = LegadoSourceClient()
            val stages = mutableListOf<JsonObject>()
            suspend fun <T> stage(name: String, block: suspend () -> T): T? {
                val result = runCatching { withTimeout(40_000) { block() } }
                stages += buildJsonObject {
                    put("stage", name); put("success", result.isSuccess)
                    result.fold(onSuccess = { value ->
                        put("count", when(value) { is List<*> -> value.size; is String -> value.length; else -> 1 })
                    }, onFailure = { put("error", it.message.orEmpty()) })
                }
                println("${source.bookSourceName}: ${stages.last()}")
                return result.getOrNull()
            }
            val categories = stage("categories") { client.loadExploreCategories(source) }.orEmpty()
            val category = categories.firstOrNull { it.url.isNotBlank() }
            if (category != null) stage("coldDiscovery") { client.explore(source, category.url) }
            val books = stage("search") { client.search(source, "三国") }.orEmpty()
            if (category != null) stage("afterSearchDiscovery") { client.explore(source, category.url) }
            val book = books.firstOrNull()
            if (book != null) {
                val details = stage("details") { client.bookInfo(source, book) } ?: book
                val chapters = stage("toc") { client.chapters(source, details) }.orEmpty()
                chapters.firstOrNull()?.let { chapter ->
                    stage("firstChapter") { client.content(source, chapter.url, chapters.getOrNull(1)?.url, details, chapter.variable,
                        chapterIndex = 0, chapterContext = chapter) }
                }
            }
            reports += buildJsonObject { put("source", source.bookSourceUrl); put("name", source.bookSourceName); put("stages", JsonArray(stages)) }
        }
        File(System.getenv("KMPREAD_INVESTIGATION_REPORT") ?: "/tmp/kmpread-source-investigation/app-report.json").writeText(JsonArray(reports).toString())
    }
}
