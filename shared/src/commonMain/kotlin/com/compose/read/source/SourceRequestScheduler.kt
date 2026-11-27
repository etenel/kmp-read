package com.compose.read.source

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlin.time.TimeSource

/** Shared across reader, discovery and refresh: bounded requests and source-defined rate windows. */
internal class SourceRequestPriority private constructor() : kotlin.coroutines.AbstractCoroutineContextElement(Key) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<SourceRequestPriority> { val Background = SourceRequestPriority() }
}

internal class SourceRequestScheduler {
    private val total = Semaphore(6)
    private val background = Semaphore(2)
    private val lock = Mutex()
    private val sources = mutableMapOf<String, Limit>()
    private class Limit {
        val permits = Semaphore(2)
        val background = Semaphore(1)
        val mutex = Mutex()
        var started = TimeSource.Monotonic.markNow()
        var count = 0
    }
    suspend fun <T> request(source: LegadoBookSource, block: suspend () -> T): T {
        val limit = lock.withLock { sources.getOrPut(source.bookSourceUrl) { Limit() } }
        suspend fun execute(): T = limit.permits.withPermit {
            val rule = source.concurrentRate.split('/')
            val window = rule.lastOrNull()?.toLongOrNull()?.coerceIn(0, 300_000) ?: 0
            val count = if (rule.size > 1) rule.first().toIntOrNull()?.coerceIn(1, 100) ?: 1 else 1
            if (window > 0) limit.mutex.withLock {
                val elapsed = limit.started.elapsedNow().inWholeMilliseconds
                if (elapsed >= window) { limit.started = TimeSource.Monotonic.markNow(); limit.count = 0 }
                if (limit.count >= count) {
                    delay((window - elapsed).coerceAtLeast(0)); limit.started = TimeSource.Monotonic.markNow(); limit.count = 0
                }
                limit.count++
            }
            total.withPermit { block() }
        }
        return if (kotlin.coroutines.coroutineContext[SourceRequestPriority] != null) background.withPermit { limit.background.withPermit { execute() } } else execute()
    }
}
