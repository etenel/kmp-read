package com.compose.read.source

import org.mozilla.javascript.BaseFunction
import org.mozilla.javascript.Context
import org.mozilla.javascript.ContextFactory
import org.mozilla.javascript.Scriptable
import org.mozilla.javascript.ScriptableObject

internal actual fun sourceScriptRuntime(control: SourceScriptControl, bridge: (String, String) -> String): SourceScriptRuntime = RhinoSourceRuntime(control, bridge)

private class RhinoSourceRuntime(private val control: SourceScriptControl, private val bridge: (String, String) -> String) : SourceScriptRuntime {
    private var deadline = 0L
    private var closed = false
    private var depth = 0
    private val factory = object : ContextFactory() {
        override fun makeContext(): Context = super.makeContext().apply {
            optimizationLevel = -1 // The Android runtime cannot load Rhino's generated JVM bytecode.
            languageVersion = Context.VERSION_ES6
            instructionObserverThreshold = 10_000
            setClassShutter { false }
        }
        override fun observeInstructionCount(context: Context, count: Int) {
            check(System.nanoTime() < deadline && !Thread.currentThread().isInterrupted && !control.isCancelled()) { "书源脚本执行超时或已取消" }
        }
    }
    private val scope: ScriptableObject = factory.call { context ->
        context.initSafeStandardObjects().apply {
            put("__native", this, object : BaseFunction() {
                override fun call(cx: Context, scope: Scriptable, self: Scriptable, args: Array<out Any>): Any {
                    val started = System.nanoTime()
                    return try { bridge(Context.toString(args.getOrNull(0)), Context.toString(args.getOrNull(1))) }
                    finally { deadline += System.nanoTime() - started }
                }
            })
        }
    }

    @Synchronized override fun evaluate(script: String): String {
        check(!closed) { "书源执行已结束" }
        check(!control.isCancelled()) { "书源执行已取消" }
        if (depth++ == 0) deadline = System.nanoTime() + control.timeoutMillis * 1_000_000L
        return try { factory.call { Context.toString(it.evaluateString(scope, script, "book-source", 1, null)) } }
        finally { depth-- }
    }
    @Synchronized override fun close() { closed = true }
}
