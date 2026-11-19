package com.compose.read.source

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFStringConvertEncodingToNSStringEncoding
import platform.CoreFoundation.kCFStringEncodingEUC_CN
import platform.CoreFoundation.kCFStringEncodingGB_18030_2000
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.posix.memcpy

@OptIn(ExperimentalForeignApi::class)
internal actual fun encodeLegacySourceText(text: String, encoding: SourceEncoding): ByteArray? {
    val legacy = when (encoding) {
        SourceEncoding.GB2312 -> kCFStringEncodingEUC_CN
        SourceEncoding.GBK, SourceEncoding.GB18030 -> kCFStringEncodingGB_18030_2000
        SourceEncoding.UTF8 -> error("UTF-8 does not use the legacy codec")
    }
    @Suppress("CAST_NEVER_SUCCEEDS")
    val data = (text as NSString).dataUsingEncoding(
        CFStringConvertEncodingToNSStringEncoding(legacy.convert()), allowLossyConversion = false,
    ) ?: return null
    val result = ByteArray(data.length.toInt()).also { result ->
        if (result.isNotEmpty()) result.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
    }
    // The simulator's Foundation doesn't provide a working GBK encoder. GBK
    // uses the GB18030 two-byte table but cannot send four-byte code points.
    if (encoding == SourceEncoding.GBK) {
        var index = 0
        while (index < result.size) {
            if (result[index].toInt() >= 0) {
                index++
            } else {
                val tail = result.getOrNull(index + 1)?.toInt()?.and(0xff) ?: return null
                if (tail in 0x30..0x39) return null
                index += 2
            }
        }
    }
    return result
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal actual fun decodeGbSourceText(bytes: ByteArray): String? {
    if (bytes.isEmpty()) return ""
    return bytes.usePinned {
        val data = NSData.create(bytes = it.addressOf(0), length = bytes.size.convert())
        val encoding = CFStringConvertEncodingToNSStringEncoding(kCFStringEncodingGB_18030_2000.convert())
        @Suppress("CAST_NEVER_SUCCEEDS")
        (NSString.create(data = data, encoding = encoding) as? String)?.takeUnless { text -> '\uFFFD' in text }
    }
}
