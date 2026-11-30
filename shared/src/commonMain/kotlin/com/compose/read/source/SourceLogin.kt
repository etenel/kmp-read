package com.compose.read.source

import kotlinx.serialization.Serializable

@Serializable data class SourceLoginField(val name: String, val type: String = "text", val action: String = "")
data class SourceLoginForm(val sourceUrl: String, val sourceName: String, val fields: List<SourceLoginField>)
internal data class SourceBrowserResult(val url: String, val body: String, val cookies: List<Pair<String, String>>)
internal expect suspend fun openSourceLoginBrowser(request: SourceWebRequest, title: String): SourceBrowserResult
