package com.compose.read.source

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SourceScriptRuntimeTest {
    @Test fun givenScriptSessions_whenEvaluating_thenKeepsVariablesAndIsolatesSources() {
        val first = sourceScriptRuntime { name, args -> "$name:$args" }
        val second = sourceScriptRuntime { _, _ -> "" }
        try {
            assertEquals("12", first.evaluate("var count = 4; count * 3"))
            assertEquals("5", first.evaluate("++count"))
            assertEquals("undefined", second.evaluate("typeof count"))
            assertEquals("ajax:[1]", first.evaluate("__native('ajax', JSON.stringify([1]))"))
            assertFailsWith<Exception> { first.evaluate("throw new Error('bad rule')") }
        } finally { first.close(); second.close() }
    }
}

class SourceScriptBudgetTest {
    @kotlin.test.Test fun givenNonTerminatingScript_whenRunning_thenWatchdogStopsIt() {
        val runtime = sourceScriptRuntime(SourceScriptControl(timeoutMillis = 80)) { _, _ -> "null" }
        val started = kotlin.time.TimeSource.Monotonic.markNow()
        try {
            kotlin.test.assertFailsWith<IllegalStateException> { runtime.evaluate("while (true) {}") }
            kotlin.test.assertTrue(started.elapsedNow().inWholeMilliseconds < 3_000)
            assertEquals("42", runtime.evaluate("6 * 7"))
        }
        finally { runtime.close() }
    }

    @Test fun givenCancelledOperation_whenScriptStarts_thenDoesNotExecute() {
        val runtime = sourceScriptRuntime(SourceScriptControl(isCancelled = { true })) { _, _ -> error("Must not invoke bridge") }
        try { assertFailsWith<IllegalStateException> { runtime.evaluate("while(true) {}") } }
        finally { runtime.close() }
    }
}
