package com.compose.read

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.compose.read.data.OfflineFirstBookRepository
import com.compose.read.db.ReaderDatabase
import com.compose.read.source.BookSourceParser
import com.compose.read.source.LegadoBookSource
import com.compose.read.source.LegadoSourceClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class BookSourceDefinitionTest {
    @Test
    fun givenOldDefinition_whenReimportExtendedSource_thenStoredObjectExactlyMatchesEachImport() = runTest {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        val client = HttpClient(MockEngine { error("No request expected") })
        try {
            ReaderDatabase.Schema.create(driver)
            val queries = ReaderDatabase(driver).readerQueries
            val url = "https://reader.test"
            val previous = LegadoBookSource(url, "旧书源")
            // 旧版本存储的是可执行模型重新序列化后的定义。
            queries.insertBookSource(url, previous.bookSourceName, BookSourceParser.encode(previous))
            val repository = OfflineFirstBookRepository(
                driver, LegadoSourceClient(client), StandardTestDispatcher(testScheduler),
            )
            fun storedDefinition() = Json.parseToJsonElement(queries.selectBookSource(url).executeAsOne().definition)
            assertEquals(previous, repository.getBookSources().single())

            val definition = """
                {
                    "bookSourceUrl": "https://reader.test",
                    "bookSourceName": "完整书源",
                    "enabled": true,
                    "header": {"X-Test": "value"},
                    "ruleSearch": "{\"name\":\"a@text\",\"futureOption\":true}",
                    "ruleToc": {"futureOption": null},
                    "loginUrl": "/login",
                    "ruleCustom": "not an object",
                    "extra": [false, 1, null, {"key":"value"}]
                }
            """.trimIndent()
            val replacement = """{"bookSourceUrl":"https://reader.test","bookSourceName":"简化书源","extra":0}"""
            assertEquals(1, repository.importBookSources("[$definition,$replacement]"))
            assertEquals(Json.parseToJsonElement(definition), storedDefinition())
            assertEquals("a@text", repository.getBookSources().single().ruleSearch.name)

            assertEquals(1, repository.importBookSources(replacement))
            assertEquals(Json.parseToJsonElement(replacement), storedDefinition())
            assertEquals("简化书源", repository.getBookSources().single().bookSourceName)
        } finally {
            client.close()
            driver.close()
        }
    }
}
