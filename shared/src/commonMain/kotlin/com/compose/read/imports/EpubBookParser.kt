package com.compose.read.imports

import com.compose.read.model.*
import com.compose.read.source.LegadoRuleEngine
import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.parser.Parser
import io.ktor.http.decodeURLPart
import io.ktor.util.hex
import io.ktor.util.sha1

internal expect fun inflateEpub(data: ByteArray, expectedSize: Int): ByteArray
internal data class EpubBook(val book: Book, val chapters: List<Chapter>)

/** Reads the EPUB container, OPF manifest and spine; chapter order never depends on ZIP entry order. */
internal object EpubBookParser {
    fun parse(bytes: ByteArray, fallbackTitle: String): EpubBook {
        require(bytes.size <= 80 * 1024 * 1024) { "EPUB 文件超过 80MB" }
        val zip = EpubArchive(bytes)
        val container = xml(zip.read("META-INF/container.xml").decodeToString())
        val packagePath = requireNotNull(container.getElementsByTag("rootfile").firstOrNull()?.attr("full-path")) { "EPUB 缺少 package 文件" }
        val opf = xml(zip.read(resolvePath("", packagePath)).decodeToString())
        val title = opf.getElementsByTag("dc:title").firstOrNull()?.text()?.ifBlank { fallbackTitle } ?: fallbackTitle
        val author = opf.getElementsByTag("dc:creator").joinToString("、") { it.text() }
        val manifest = opf.getElementsByTag("item").associateBy { it.attr("id") }
        val base = resolvePath("", packagePath).substringBeforeLast('/', "")
        val id = "epub:" + hex(sha1(bytes))
        val engine = LegadoRuleEngine()
        val chapters = opf.getElementsByTag("itemref").filter { it.attr("linear") != "no" }.mapNotNull { item ->
            val entry = manifest[item.attr("idref")] ?: error("EPUB 目录引用缺失")
            if (entry.attr("media-type") !in setOf("application/xhtml+xml", "text/html")) return@mapNotNull null
            val path = resolvePath(base, entry.attr("href"))
            val html = zip.read(path).decodeToString()
            val document = Ksoup.parse(html)
            val name = document.selectFirst("h1,h2,h3,title")?.text()?.takeIf(String::isNotBlank) ?: "章节"
            val content = engine.content(html, "body@html")
            if (content.isBlank()) null else path to (name to content)
        }.mapIndexed { index, (path, text) -> Chapter("$id:$path", id, index, text.first, text.second) }
        require(chapters.isNotEmpty()) { "EPUB 没有可读取的正文，可能为图片书或加密文件" }
        return EpubBook(Book(id, title, author, source = BookSource.LOCAL), chapters)
    }
    private fun xml(text: String) = Ksoup.parse(html = text, baseUri = "", parser = Parser.xmlParser())
    private fun resolvePath(base: String, href: String): String {
        val path = href.substringBefore('#').substringBefore('?').decodeURLPart()
        require(!path.startsWith('/') && ':' !in path && '\\' !in path) { "EPUB 资源路径无效" }
        return normalizePath((if (base.isEmpty()) "" else "$base/") + path)
    }
    private fun normalizePath(path: String): String {
        val parts = mutableListOf<String>()
        for (part in path.split('/')) when (part) { "", "." -> Unit; ".." -> { require(parts.isNotEmpty()); parts.removeAt(parts.lastIndex) }; else -> parts += part }
        return parts.joinToString("/")
    }
}

private class EpubArchive(private val bytes: ByteArray) {
    private data class Entry(val offset: Int, val compressed: Int, val size: Int, val method: Int)
    private val entries = mutableMapOf<String, Entry>()
    init {
        val end = (bytes.size - 22 downTo (bytes.size - 65557).coerceAtLeast(0)).firstOrNull { uint(it) == 0x06054b50 } ?: error("不是有效的 EPUB ZIP 文件")
        val count = ushort(end + 10)
        require(count <= 20_000) { "EPUB 包含过多文件" }
        var offset = uint(end + 16)
        var total = 0L
        repeat(count) {
            require(uint(offset) == 0x02014b50) { "EPUB ZIP 目录损坏" }
            val flags = ushort(offset + 8)
            require(flags and 1 == 0) { "无法读取带密码的 EPUB" }
            val method = ushort(offset + 10)
            val compressed = uint(offset + 20); val size = uint(offset + 24)
            require(size >= 0 && compressed >= 0) { "不支持 ZIP64 EPUB" }
            total += size
            require(total <= 160 * 1024 * 1024 && size <= 20 * 1024 * 1024) { "EPUB 解压内容过大" }
            val nameSize = ushort(offset + 28)
            val name = slice(offset + 46, nameSize).decodeToString()
            entries[name] = Entry(uint(offset + 42), compressed, size, method)
            offset += 46 + nameSize + ushort(offset + 30) + ushort(offset + 32)
        }
    }
    fun read(path: String): ByteArray {
        val entry = entries[path] ?: error("EPUB 缺少文件：$path")
        require(uint(entry.offset) == 0x04034b50) { "EPUB 文件头损坏" }
        val start = entry.offset + 30 + ushort(entry.offset + 26) + ushort(entry.offset + 28)
        val data = slice(start, entry.compressed)
        return when (entry.method) { 0 -> data; 8 -> inflateEpub(data, entry.size); else -> error("不支持的 EPUB 压缩方式") }
            .also { require(it.size == entry.size) { "EPUB 文件解压不完整" } }
    }
    private fun ushort(i: Int): Int = slice(i, 2).let { (it[0].toInt() and 255) or ((it[1].toInt() and 255) shl 8) }
    private fun uint(i: Int): Int = slice(i, 4).let { (it[0].toInt() and 255) or ((it[1].toInt() and 255) shl 8) or ((it[2].toInt() and 255) shl 16) or ((it[3].toInt() and 255) shl 24) }
    private fun slice(start: Int, size: Int): ByteArray { require(start >= 0 && size >= 0 && start.toLong() + size <= bytes.size) { "EPUB 数据越界" }; return bytes.copyOfRange(start, start + size) }
}
