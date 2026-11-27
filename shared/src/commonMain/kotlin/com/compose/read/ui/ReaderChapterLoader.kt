package com.compose.read.ui

import com.compose.read.data.BookRepository
import com.compose.read.model.Chapter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Kept on the reader's UI scope. Foreground and background share a single load per chapter. */
internal class ReaderChapterLoader(
    private val repository: BookRepository,
    private val scope: CoroutineScope,
) {
    private var window: Set<String> = emptySet()
    private var prefetchJob: Job? = null
    private val cached = mutableMapOf<String, Chapter>()
    private val pending = mutableMapOf<String, Deferred<Result<Chapter>>>()

    fun focus(directory: List<Chapter>, index: Int) {
        prefetchJob?.cancel()
        val ahead = following(directory, index).map { it.id }
        window = ahead.toSet() + listOfNotNull(directory.getOrNull(index - 1)?.id, directory.getOrNull(index)?.id)
        (pending.keys - window).forEach { pending.remove(it)?.cancel() }
        cached.keys.retainAll(window)
    }

    fun cached(id: String): Chapter? = cached[id]

    suspend fun load(entry: Chapter, background: Boolean = false): Chapter {
        if (entry.id !in window) throw CancellationException("Chapter no longer in the reader window")
        cached[entry.id]?.let { return it }
        if (entry.content.isNotEmpty()) {
            if (entry.id in window) cached[entry.id] = entry
            return entry
        }
        val request = pending.getOrPut(entry.id) {
            scope.async(context = if (background) com.compose.read.source.SourceRequestPriority.Background else kotlin.coroutines.EmptyCoroutineContext, start = CoroutineStart.LAZY) {
                try {
                    val chapter = repository.getChapter(entry.id)
                        ?.takeIf { it.id == entry.id && it.bookId == entry.bookId }
                        ?: error("章节不存在，请返回书架刷新目录")
                    currentCoroutineContext().ensureActive()
                    if (entry.id in window) cached[entry.id] = chapter
                    Result.success(chapter)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Result.failure(error)
                } finally {
                    if (pending[entry.id] === currentCoroutineContext()[Job]) pending.remove(entry.id)
                }
            }
        }
        return request.await().getOrThrow()
    }

    fun preloadAhead(directory: List<Chapter>, index: Int) {
        prefetchJob?.cancel()
        val next = following(directory, index)
        if (next.isEmpty()) return
        prefetchJob = scope.launch {
            for (chapter in next) {
                try {
                    load(chapter, background = true)
                } catch (cancelled: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    // A single repository request can also cancel independently.
                } catch (_: Exception) {
                    // Let a later explicit open retry this chapter; keep preparing the rest.
                }
            }
        }
    }

    private fun following(directory: List<Chapter>, index: Int): List<Chapter> =
        (1..PREFETCH_COUNT).mapNotNull { directory.getOrNull(index + it) }

    private companion object { const val PREFETCH_COUNT = 3 }
}
