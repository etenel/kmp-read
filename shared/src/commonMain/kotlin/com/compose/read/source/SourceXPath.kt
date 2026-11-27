package com.compose.read.source

import kotlinx.serialization.json.*

/** XPath extraction is delegated to the platform XPath implementation, not a site recipe. */
internal object SourceXPath {
    fun select(input: RuleInput, path: String, list: Boolean): JsonElement =
        JsonArray(sourceXPath(input.html, path).map(::JsonPrimitive)).let { result ->
            if (list) result else JsonPrimitive(result.joinToString("\n") { it.sourceString() })
        }
}
internal expect fun sourceXPath(html: String, path: String): List<String>
