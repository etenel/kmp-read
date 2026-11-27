package com.compose.read.android

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import com.compose.read.data.BookRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

internal data class TxtDocument(val uri: Uri, val name: String, val path: String)
internal data class TxtScan(val files: List<TxtDocument>, val errors: List<String>)

internal suspend fun scanTxtDirectory(resolver: ContentResolver, tree: Uri): TxtScan = withContext(Dispatchers.IO) {
    val files = mutableListOf<TxtDocument>()
    val errors = mutableListOf<String>()
    val visited = mutableSetOf<String>()
    val pending = ArrayDeque<Pair<String, String>>()
    pending.add(DocumentsContract.getTreeDocumentId(tree) to "")
    val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
    while (pending.isNotEmpty()) {
        ensureActive()
        val (directory, prefix) = pending.removeLast()
        if (!visited.add(directory)) continue
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, directory)
        try {
            val cursor = resolver.query(children, columns, null, null, null) ?: error("无法读取目录")
            cursor.use {
                while (it.moveToNext()) {
                    ensureActive()
                    val id = it.getString(0) ?: continue
                    val name = it.getString(1) ?: continue
                    val path = if (prefix.isEmpty()) name else "$prefix/$name"
                    if (it.getString(2) == Document.MIME_TYPE_DIR) {
                        pending.add(id to path)
                    } else if (name.endsWith(".txt", ignoreCase = true)) {
                        files += TxtDocument(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, path)
                    }
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { errors += "${prefix.ifEmpty { "所选目录" }}：${e.message ?: "读取失败"}" }
    }
    TxtScan(files.distinctBy { it.uri }.sortedBy { it.path }, errors)
}

internal suspend fun importTxtDocument(
    resolver: ContentResolver, repository: BookRepository, uri: Uri, knownName: String? = null,
): Boolean = withContext(Dispatchers.IO) {
    val name = knownName ?: resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "本地书籍"
    require(name.endsWith(".txt", true) || name.endsWith(".epub", true) || resolver.getType(uri) == "text/plain") { "请选择 TXT 或 EPUB 文件" }
    val context = currentCoroutineContext()
    val data = resolver.openInputStream(uri)?.use { input ->
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            context.ensureActive()
            val n = input.read(buffer)
            if (n < 0) break
            require(output.size() + n <= 80 * 1024 * 1024) { "文件超过 80MB" }
            output.write(buffer, 0, n)
        }
        output.toByteArray()
    } ?: error("无法打开文件")
    if (name.endsWith(".epub", true)) repository.importLocalEpub(data, name.substringBeforeLast('.'))
    else repository.importLocalTxt(decodeTxt(data), name.substringBeforeLast('.').ifBlank { name })
}

internal fun decodeTxt(data: ByteArray): String {
    fun decode(charset: Charset, skip: Int = 0) =
        charset.newDecoder().decode(ByteBuffer.wrap(data, skip, data.size - skip)).toString()
    fun starts(vararg bytes: Int) = data.size >= bytes.size && bytes.indices.all { (data[it].toInt() and 255) == bytes[it] }
    try {
        return when {
            starts(0xEF, 0xBB, 0xBF) -> decode(Charsets.UTF_8, 3)
            starts(0xFF, 0xFE) -> decode(Charsets.UTF_16LE, 2)
            starts(0xFE, 0xFF) -> decode(Charsets.UTF_16BE, 2)
            else -> try { decode(Charsets.UTF_8) } catch (_: CharacterCodingException) { decode(Charset.forName("GB18030")) }
        }
    } catch (e: CharacterCodingException) {
        throw IllegalArgumentException("无法识别文本编码", e)
    }
}
