package com.compose.read.source

import kotlinx.serialization.Serializable

@Serializable
data class SourceDiagnostic(
    val sourceUrl: String,
    val sourceName: String,
    val stage: String,
    val elapsedMillis: Long,
    val successful: Boolean,
    val message: String,
) {
    val summary: String get() = "$sourceName · $stage · ${elapsedMillis}ms\n$message"
}
