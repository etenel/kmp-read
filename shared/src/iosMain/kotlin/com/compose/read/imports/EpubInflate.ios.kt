@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.compose.read.imports
import kotlinx.cinterop.*
import platform.zlib.*
internal actual fun inflateEpub(data: ByteArray, expectedSize: Int): ByteArray = memScoped {
    val stream = alloc<z_stream>()
    stream.zalloc = null; stream.zfree = null; stream.opaque = null
    check(inflateInit2_(stream.ptr, -15, zlibVersion()?.toKString(), sizeOf<z_stream>().toInt()) == Z_OK)
    try {
        val output = ByteArray(expectedSize.coerceAtLeast(1))
        (if (data.isEmpty()) byteArrayOf(0) else data).usePinned { input -> output.usePinned { target ->
            stream.next_in = input.addressOf(0).reinterpret(); stream.avail_in = data.size.toUInt()
            stream.next_out = target.addressOf(0).reinterpret(); stream.avail_out = output.size.toUInt()
            check(inflate(stream.ptr, Z_FINISH) == Z_STREAM_END && stream.total_out.toInt() == expectedSize) { "EPUB 压缩数据损坏" }
        } }
        output.copyOf(expectedSize)
    } finally { inflateEnd(stream.ptr) }
}
