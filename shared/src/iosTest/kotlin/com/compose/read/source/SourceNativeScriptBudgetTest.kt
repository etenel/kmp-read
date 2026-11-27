package com.compose.read.source

import kotlin.test.*

class SourceNativeScriptBudgetTest {
    @Test fun givenExpensiveRegex_whenBudgetExpires_thenInterruptsAndRecovers() {
        val runtime = sourceScriptRuntime(SourceScriptControl(timeoutMillis = 80)) { _, _ -> "null" }
        val started = kotlin.time.TimeSource.Monotonic.markNow()
        try {
            assertFailsWith<IllegalStateException> { runtime.evaluate("/(a+)+$/.test('a'.repeat(40)+'!')") }
            assertTrue(started.elapsedNow().inWholeMilliseconds < 3_000)
            assertEquals("7", runtime.evaluate("3+4"))
        } finally { runtime.close() }
    }
    @Test fun givenOversizedAllocation_whenEvaluating_thenReportsFailureWithoutCrashing() {
        val runtime = sourceScriptRuntime { _, _ -> "null" }
        try {
            assertFailsWith<IllegalStateException> { runtime.evaluate("new ArrayBuffer(128*1024*1024)") }
            assertEquals("ok", runtime.evaluate("'ok'"))
        } finally { runtime.close() }
    }
}
