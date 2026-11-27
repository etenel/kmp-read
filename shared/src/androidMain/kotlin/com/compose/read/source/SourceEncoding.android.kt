package com.compose.read.source

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

internal actual fun encodeLegacySourceText(text: String, encoding: SourceEncoding): ByteArray? = try {
    val bytes = Charset.forName(encoding.label).newEncoder().encode(CharBuffer.wrap(text))
    ByteArray(bytes.remaining()).also { bytes.get(it) }
} catch (_: CharacterCodingException) {
    null
}

internal actual fun decodeGbSourceText(bytes: ByteArray): String? = try {
    Charset.forName("GB18030").newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: CharacterCodingException) {
    null
}

internal actual fun decodeLegacySourceText(bytes: ByteArray, encoding: SourceEncoding): String? = try {
    val label = if (encoding in setOf(SourceEncoding.GB2312, SourceEncoding.GBK)) "GB18030" else encoding.label
    Charset.forName(label).newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
} catch (_: CharacterCodingException) { null }
