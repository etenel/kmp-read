@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.compose.read.source
import kotlinx.cinterop.*
import platform.CoreCrypto.*
import io.ktor.util.hex
internal actual fun sourceDigest(method: String, arguments: List<String>): String {
    val bytes = arguments[0].encodeToByteArray().let { if (it.isEmpty()) byteArrayOf(0) else it }
    val count = arguments[0].encodeToByteArray().size
    val algorithm = if (method.startsWith("md5")) "MD5" else arguments.getOrElse(1) { "SHA-256" }.uppercase().replace("-", "").removePrefix("HMAC")
    val size = when (algorithm) { "MD5" -> 16; "SHA1" -> 20; "SHA256" -> 32; "SHA512" -> 64; else -> error("未知摘要算法：$algorithm") }
    val result = UByteArray(size)
    bytes.usePinned { data -> result.usePinned { output ->
        if (method == "HMacHex") {
            val key = arguments[2].encodeToByteArray()
            val algo = when (algorithm) { "MD5" -> kCCHmacAlgMD5; "SHA1" -> kCCHmacAlgSHA1; "SHA512" -> kCCHmacAlgSHA512; else -> kCCHmacAlgSHA256 }
            (if (key.isEmpty()) byteArrayOf(0) else key).usePinned { CCHmac(algo, it.addressOf(0), key.size.convert(), data.addressOf(0), count.convert(), output.addressOf(0)) }
        } else when (algorithm) {
            "MD5" -> CC_MD5(data.addressOf(0), count.convert(), output.addressOf(0))
            "SHA1" -> CC_SHA1(data.addressOf(0), count.convert(), output.addressOf(0))
            "SHA512" -> CC_SHA512(data.addressOf(0), count.convert(), output.addressOf(0))
            else -> CC_SHA256(data.addressOf(0), count.convert(), output.addressOf(0))
        }
    } }
    return hex(result.toByteArray()).let { if (method == "md5Encode16") it.substring(8, 24) else it }
}

internal actual fun sourceCipher(algorithm: String, encrypt: Boolean, key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray = memScoped {
    val parts = algorithm.uppercase().split('/')
    val family = parts.first()
    val cryptoAlgorithm = when (family) {
        "AES" -> { require(key.size in setOf(16, 24, 32)) { "AES 密钥必须为 16、24 或 32 字节" }; kCCAlgorithmAES }
        "DES" -> { require(key.size == 8) { "DES 密钥必须为 8 字节" }; kCCAlgorithmDES }
        "DESEDE", "TRIPLEDES" -> { require(key.size == 24) { "3DES 密钥必须为 24 字节" }; kCCAlgorithm3DES }
        else -> error("不支持的对称算法：$algorithm")
    }
    val blockSize = if (family == "AES") 16 else 8
    val mode = parts.getOrElse(1) { "ECB" }
    require(mode in setOf("CBC", "ECB")) { "不支持的 AES 模式：$mode" }
    require(mode != "CBC" || iv.size == blockSize) { "CBC 的 IV 必须为 $blockSize 字节" }
    val padding = parts.getOrElse(2) { "PKCS5PADDING" }
    require(padding in setOf("PKCS5PADDING", "PKCS7PADDING", "NOPADDING")) { "不支持的填充：$padding" }
    val options = (if (mode == "ECB") kCCOptionECBMode else 0u) or (if (padding != "NOPADDING") kCCOptionPKCS7Padding else 0u)
    val output = ByteArray(data.size + 16)
    val length = alloc<platform.posix.size_tVar>()
    val status = key.usePinned { k -> (if (iv.isEmpty()) byteArrayOf(0) else iv).usePinned { v ->
        (if (data.isEmpty()) byteArrayOf(0) else data).usePinned { d -> output.usePinned { out ->
            CCCrypt(if (encrypt) kCCEncrypt else kCCDecrypt, cryptoAlgorithm, options, k.addressOf(0), key.size.convert(),
                if (mode == "ECB") null else v.addressOf(0), d.addressOf(0), data.size.convert(), out.addressOf(0), output.size.convert(), length.ptr)
        } }
    } }
    check(status == kCCSuccess) { "AES 处理失败（$status），请检查书源密钥、IV 或正文" }
    output.copyOf(length.value.toInt())
}
