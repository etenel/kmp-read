package com.compose.read.source

internal data class SourceWebRequest(
    val url: String, val headers: Map<String, String>, val body: String = "", val method: String = "GET",
    val script: String = "", val delayMillis: Long = 0, val html: String? = null,
    val sourceRegex: String = "", val overrideUrlRegex: String = "", val cacheFirst: Boolean = false,
    val cookieScope: String = "", val cookies: List<Pair<String, String>> = emptyList(),
    val waitForCookies: List<String> = emptyList(),
)
internal data class SourceWebResponse(val body: String, val url: String, val cookies: List<Pair<String, String>> = emptyList())
internal expect suspend fun renderSourceWebPage(request: SourceWebRequest): SourceWebResponse
