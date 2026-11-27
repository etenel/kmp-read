package com.compose.read.ui

import com.compose.read.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

data class LibraryToolsState(
    val books: List<CacheSummary> = emptyList(), val queued: List<String> = emptyList(),
    val downloading: Boolean = false, val message: String = "", val busy: Boolean = false,
)

class LibraryToolsViewModel(private val repository: BookRepository, private val scope: CoroutineScope) {
    private val state = MutableStateFlow(LibraryToolsState())
    val uiState = state.asStateFlow()
    private var worker: Job? = null
    private val initialized = scope.launch {
        val queue = repository.readerValue("reader.downloadQueue")?.let { runCatching { Json.decodeFromString<List<String>>(it) }.getOrNull() }.orEmpty()
        state.update { it.copy(queued = queue, books = repository.cacheSummary()) }
    }
    fun reload() { scope.launch { state.update { it.copy(books = repository.cacheSummary()) } } }
    fun enqueue(id: String) {
        scope.launch {
            initialized.join()
            if (id !in state.value.queued) state.update { it.copy(queued = it.queued + id) }
            saveQueue(); resume()
        }
    }
    private suspend fun saveQueue() { repository.saveReaderValue("reader.downloadQueue", Json.encodeToString(state.value.queued)) }
    fun pause() { worker?.cancel(); worker = null; state.update { it.copy(downloading = false, message = "已暂停，已下载章节会保留") } }
    fun resume() {
        if (worker?.isActive == true) return
        val nextWorker = scope.launch(start = CoroutineStart.LAZY) {
            initialized.join()
            if (state.value.queued.isEmpty()) return@launch
            state.update { it.copy(downloading = true) }
            try {
                while (state.value.queued.isNotEmpty()) {
                    val id = state.value.queued.first()
                    val name = state.value.books.firstOrNull { it.bookId == id }?.title.orEmpty()
                    var failures = 0
                    repository.downloadBook(id) { progress ->
                        failures = progress.failed
                        state.update { it.copy(message = "$name：${progress.completed}/${progress.total} 章，失败 ${progress.failed} 章") }
                    }
                    check(failures == 0) { "$name 有 $failures 章下载失败，点击继续下载可重试；已缓存章节会跳过" }
                    state.update { it.copy(queued = it.queued - id) }; saveQueue()
                    state.update { it.copy(books = repository.cacheSummary()) }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { state.update { it.copy(message = e.message ?: "下载失败，可继续重试") } }
            finally {
                if (worker === currentCoroutineContext()[Job]) state.update { it.copy(downloading = false) }
            }
        }
        worker = nextWorker
        nextWorker.start()
    }
    fun clear(id: String) = action {
        check(id !in state.value.queued) { "请先暂停并移除该书的下载任务" }
        repository.clearBookCache(id); state.update { it.copy(books = repository.cacheSummary(), message = "已清理在线正文，目录和进度保留") }
    }
    fun removeQueued(id: String) { pause(); state.update { it.copy(queued = it.queued - id) }; scope.launch { saveQueue() } }
    fun export(onResult: (String) -> Unit) = action { onResult(repository.exportBackup()) }
    fun restore(json: String) = action {
        val count = repository.restoreBackup(json)
        state.update { it.copy(books = repository.cacheSummary(), message = "已恢复 $count 本书；已有书籍保留本地进度") }
    }
    fun upload(url: String, user: String, password: String) = action {
        WebDavBackup.upload(url, user, password, repository.exportBackup()); state.update { it.copy(message = "已上传备份") }
    }
    fun download(url: String, user: String, password: String) = action {
        val count = repository.restoreBackup(WebDavBackup.download(url, user, password))
        state.update { it.copy(books = repository.cacheSummary(), message = "已从 WebDAV 恢复 $count 本书") }
    }
    private fun action(block: suspend () -> Unit): Job = scope.launch {
        if (state.value.busy) return@launch
        state.update { it.copy(busy = true, message = "正在处理…") }
        try { block() } catch (e: CancellationException) { throw e }
        catch (e: Exception) { state.update { it.copy(message = e.message ?: "操作失败") } }
        finally { state.update { it.copy(busy = false) } }
    }
}
