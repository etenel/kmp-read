package com.compose.read.imports
internal actual fun inflateEpub(data: ByteArray, expectedSize: Int): ByteArray {
    val inflater = java.util.zip.Inflater(true)
    try {
        inflater.setInput(data)
        val output = ByteArray(expectedSize)
        var offset = 0
        while (!inflater.finished() && offset < output.size) {
            val count = inflater.inflate(output, offset, output.size - offset)
            check(count > 0) { "EPUB 压缩数据损坏" }; offset += count
        }
        check(inflater.finished() && offset == expectedSize) { "EPUB 解压长度错误" }
        return output
    } finally { inflater.end() }
}
