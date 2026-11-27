package com.compose.read.source

/** One isolated source operation; callbacks expose only the explicitly supported reader API. */
internal interface SourceScriptRuntime {
    fun evaluate(script: String): String
    fun close()
}

internal class SourceScriptControl(val timeoutMillis: Int = 10_000, val isCancelled: () -> Boolean = { false }) {
    init { require(timeoutMillis in 1..120_000) }
}

internal expect fun sourceScriptRuntime(control: SourceScriptControl = SourceScriptControl(), bridge: (String, String) -> String): SourceScriptRuntime
