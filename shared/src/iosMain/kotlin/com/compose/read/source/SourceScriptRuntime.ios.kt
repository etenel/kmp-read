@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.compose.read.source

import com.compose.read.quickjs.*
import kotlinx.cinterop.*
import platform.Foundation.NSRecursiveLock
import platform.posix.strdup
import platform.posix.size_tVar

internal actual fun sourceScriptRuntime(control: SourceScriptControl, bridge: (String, String) -> String): SourceScriptRuntime = QuickJsSourceRuntime(control, bridge)

private class ScriptCallbacks(val control: SourceScriptControl, val bridge: (String, String) -> String)

/** Bundled interpreter with public interrupt/memory APIs; no WebKit private symbols or JIT. */
private class QuickJsSourceRuntime(private val control: SourceScriptControl, bridge: (String, String) -> String) : SourceScriptRuntime {
    private val lock = NSRecursiveLock()
    private val reference = StableRef.create(ScriptCallbacks(control, bridge))
    private val runtime = reader_js_new(
        staticCFunction { opaque, method, args, output ->
            try {
                val callback = opaque!!.asStableRef<ScriptCallbacks>().get()
                output!!.pointed.value = strdup(callback.bridge(method!!.toKString(), args!!.toKString()))
                0
            } catch (error: Throwable) {
                output?.pointed?.value = strdup(error.message ?: "书源脚本接口调用失败")
                1
            }
        },
        staticCFunction { opaque -> if (opaque!!.asStableRef<ScriptCallbacks>().get().control.isCancelled()) 1 else 0 },
        reference.asCPointer(),
    ) ?: run { reference.dispose(); error("无法创建书源脚本引擎") }
    private var closed = false

    override fun evaluate(script: String): String {
        lock.lock()
        try {
            check(!closed) { "书源执行已结束" }
            check(!control.isCancelled()) { "书源执行已取消" }
            return memScoped {
                val output = alloc<CPointerVar<ByteVar>>()
                val size = alloc<size_tVar>()
                val bytes = script.encodeToByteArray()
                val failed = reader_js_eval(runtime, script, bytes.size.toULong(), control.timeoutMillis, output.ptr, size.ptr)
                try {
                    val text = output.value?.readBytes(size.value.toInt())?.decodeToString() ?: "书源内存不足"
                    check(failed == 0) { text }
                    text
                } finally { reader_js_free_string(output.value) }
            }
        } finally { lock.unlock() }
    }

    override fun close() {
        lock.lock()
        try { if (!closed) { closed = true; reader_js_free(runtime); reference.dispose() } }
        finally { lock.unlock() }
    }
}
