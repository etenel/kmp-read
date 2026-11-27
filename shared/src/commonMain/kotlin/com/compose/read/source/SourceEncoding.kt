package com.compose.read.source

import com.fleeksoft.ksoup.Ksoup
import kotlin.text.CharacterCodingException

internal enum class SourceEncoding(val label: String) {
    UTF8("UTF-8"), LATIN1("ISO-8859-1"), WINDOWS1252("windows-1252"), BIG5("Big5"), SHIFTJIS("Shift_JIS"), UTF16LE("UTF-16LE"), UTF16BE("UTF-16BE"), GB2312("GB2312"), GBK("GBK"), GB18030("GB18030"),
}

internal fun sourceEncoding(label: String): SourceEncoding? = when (label.trim().lowercase()) {
    "utf-8", "utf8" -> SourceEncoding.UTF8
    "iso-8859-1", "latin1", "latin-1", "us-ascii", "ascii" -> SourceEncoding.LATIN1
    "windows-1252", "cp1252" -> SourceEncoding.WINDOWS1252
    "big5", "big-5", "big5-hkscs" -> SourceEncoding.BIG5
    "shift_jis", "shift-jis", "sjis" -> SourceEncoding.SHIFTJIS
    "utf-16le", "utf-16" -> SourceEncoding.UTF16LE
    "utf-16be" -> SourceEncoding.UTF16BE
    "gb2312", "gb_2312", "gb_2312-80", "csgb2312", "csiso58gb231280", "iso-ir-58", "euc-cn" -> SourceEncoding.GB2312
    "gbk", "x-gbk", "cp936", "ms936", "windows-936", "chinese" -> SourceEncoding.GBK
    "gb18030", "gb-18030" -> SourceEncoding.GB18030
    else -> null
}

internal fun SourceEncoding.encode(text: String): ByteArray =
    if (this == SourceEncoding.UTF8) text.encodeToByteArray(throwOnInvalidSequence = true)
    else requireNotNull(encodeLegacySourceText(text, this)) { "字符无法用 $label 编码" }

internal expect fun encodeLegacySourceText(text: String, encoding: SourceEncoding): ByteArray?
internal expect fun decodeGbSourceText(bytes: ByteArray): String?
internal expect fun decodeLegacySourceText(bytes: ByteArray, encoding: SourceEncoding): String?

private val charsetParameter = Regex("""(?:^|;)\s*charset\s*=\s*["']?([^\s;"']+)""", RegexOption.IGNORE_CASE)
private val htmlOpening = Regex("""<\s*(?:!doctype\s+html|html\b|head\b|body\b|meta\b|title\b|div\b|p\b|a\b)""", RegexOption.IGNORE_CASE)

internal fun declaredSourceCharset(contentType: String): String? =
    charsetParameter.find(contentType)?.groupValues?.get(1)

internal data class DecodedSourcePage(val text: String, val encoding: SourceEncoding)

internal fun decodeSourcePage(
    bytes: ByteArray,
    contentType: String,
    requestEncoding: SourceEncoding?,
    previousEncoding: SourceEncoding? = null,
): DecodedSourcePage {
    fun utf8(start: Int = 0) = try {
        bytes.decodeToString(startIndex = start, throwOnInvalidSequence = true)
    } catch (_: CharacterCodingException) {
        null
    }
    fun decode(label: String): DecodedSourcePage {
        val encoding = requireNotNull(sourceEncoding(label)) { "网页声明了暂不支持的编码：$label" }
        // Web pages labeled GB2312 or GBK often use characters beyond those older tables.
        val text = if (encoding == SourceEncoding.UTF8) utf8() else decodeLegacySourceText(bytes, encoding)
        return DecodedSourcePage(requireNotNull(text) { "网页内容与声明的 $label 编码不符" }, encoding)
    }
    if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
        return DecodedSourcePage(requireNotNull(utf8(start = 3)) { "网页内容与 UTF-8 字节标记不符" }, SourceEncoding.UTF8)
    }
    declaredSourceCharset(contentType)?.let { return decode(it) }

    // HTML tags and encoding labels are ASCII in all supported encodings. Read only
    // the start of the response, before attempting to decode the Chinese text.
    val prefix = buildString(minOf(bytes.size, 4096)) {
        for (index in 0 until minOf(bytes.size, 4096)) {
            val b = bytes[index].toInt()
            append(if (b >= 0) b.toChar() else '\uFFFD')
        }
    }
    if (prefix.contains("meta", ignoreCase = true)) {
        val meta = Ksoup.parse(prefix).head().select("meta").firstNotNullOfOrNull { tag ->
            tag.attr("charset").trim().takeIf(String::isNotEmpty) ?: if (tag.attr("http-equiv").equals("Content-Type", true)) {
                declaredSourceCharset(tag.attr("content"))
            } else null
        }
        if (meta != null) return decode(meta)
    }
    if (previousEncoding != null && previousEncoding != SourceEncoding.UTF8 && '\u0000' !in prefix) {
        decodeLegacySourceText(bytes, previousEncoding)?.let { return DecodedSourcePage(it, previousEncoding) }
    }
    utf8()?.let { if ('\u0000' !in it) return DecodedSourcePage(it, SourceEncoding.UTF8) }
    if ('\u0000' !in prefix && (requestEncoding?.let { it != SourceEncoding.UTF8 } == true || htmlOpening.containsMatchIn(prefix))) {
        decodeGbSourceText(bytes)?.let { return DecodedSourcePage(it, SourceEncoding.GB18030) }
    }
    error("无法识别网页编码，或网页包含无效字符")
}
