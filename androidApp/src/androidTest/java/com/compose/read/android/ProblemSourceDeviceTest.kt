package com.compose.read.android

import android.os.Bundle
import androidx.test.platform.app.InstrumentationRegistry
import com.compose.read.db.initDatabase
import com.compose.read.source.BookSourceParser
import com.compose.read.source.LegadoSourceClient
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.*

/** Opt-in live checks; ordinary device tests remain independent of website availability. */
class ProblemSourceDeviceTest {
    @Test fun givenSevenPointOriginalRules_whenOpeningWithoutPriorSearch_thenReadsFreeChapter() = runBlocking {
        if (InstrumentationRegistry.getArguments().getString("liveSources") != "true") return@runBlocking
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        initDatabase(instrumentation.targetContext)
        val sources = BookSourceParser.parse(instrumentation.context.assets.open("problem-sources.json").bufferedReader().use { it.readText() })
        val source = sources.single { it.bookSourceName == "七点小说" }
        val client = LegadoSourceClient()
        withTimeout(120_000) {
            val category = client.loadExploreCategories(source).first { it.url.isNotBlank() }
            val books = client.explore(source, category.url)
            assertTrue(books.isNotEmpty(), "Cold discovery returned no books")
            val details = client.bookInfo(source, books.first())
            assertTrue(details.intro.contains("简介"))
            val chapters = client.chapters(source, details)
            val index = chapters.indexOfFirst { !it.isVip }
            assertTrue(index >= 0, "No publicly accessible chapter to test")
            val chapter = chapters[index]
            val body = client.content(source, chapter.url, chapters.getOrNull(index + 1)?.url, details, chapter.variable,
                chapterIndex = index, chapterContext = chapter)
            assertTrue(body.length > 20)
            assertFalse(body.contains("<p>"))
            instrumentation.sendStatus(0, Bundle().apply { putString("stream",
                "\nSOURCE_INVESTIGATION sevenPoint: books=${books.size}, chapters=${chapters.size}, freeCharacters=${body.length}, vip=${chapter.isVip}\n") })
        }
    }

    @Test fun givenSanqiOriginalRules_whenFetchingCurrentSite_thenConfirmsEmptyWebsiteResponse() = runBlocking {
        if (InstrumentationRegistry.getArguments().getString("liveSources") != "true") return@runBlocking
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val sources = BookSourceParser.parse(instrumentation.context.assets.open("problem-sources.json").bufferedReader().use { it.readText() })
        val source = sources.single { it.bookSourceName.contains("三七") }
        val client = LegadoSourceClient()
        val category = client.loadExploreCategories(source).first { it.url.isNotBlank() }
        withTimeout(60_000) {
            assertTrue(client.explore(source, category.url).isEmpty())
            assertTrue(client.search(source, "三国").isEmpty())
            instrumentation.sendStatus(0, Bundle().apply { putString("stream", "\nSOURCE_INVESTIGATION sanqi: discovery=0, search=0\n") })
        }
    }
}
