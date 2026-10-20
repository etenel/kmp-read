package com.compose.read.network

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.get
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.json.Json

/**
 * 书籍远端 API。使用 Ktor + kotlinx-serialization 拉取数据。
 *
 * @param baseUrl 远端服务地址，可用 BuildConfig 或配置注入。
 */
class BookApi(
    private val client: HttpClient = createHttpClient(),
    private val baseUrl: String = DEFAULT_BASE_URL,
) {
    suspend fun fetchBooks(): List<BookDto> =
        client.get("$baseUrl/books").body<BookListResponse>().books

    suspend fun fetchChapters(bookId: String): List<ChapterDto> =
        client.get("$baseUrl/books/$bookId/chapters").body<ChapterListResponse>().chapters

    companion object {
        const val DEFAULT_BASE_URL = "https://example.com/api"
    }
}

/** 构造带 JSON 内容协商的 Ktor 客户端（引擎由平台依赖提供）。 */
fun createHttpClient(): HttpClient = HttpClient {
    install(ContentNegotiation) {
        json(
            Json {
                ignoreUnknownKeys = true
                isLenient = true
            },
        )
    }
}
