package com.compose.read.source
import kotlinx.coroutines.flow.update

/** Backed by the repository database in the app; memory-only clients are useful for isolated tests. */
interface SourceStateStore {
    fun get(key: String): String?
    fun put(key: String, value: String?)
}

internal class MemorySourceStateStore : SourceStateStore {
    private val values = kotlinx.coroutines.flow.MutableStateFlow<Map<String, String>>(emptyMap())
    override fun get(key: String): String? = values.value[key]
    override fun put(key: String, value: String?) { values.update { if (value == null) it - key else it + (key to value) } }
}
