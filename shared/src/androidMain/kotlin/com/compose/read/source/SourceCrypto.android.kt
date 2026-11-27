package com.compose.read.source
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import io.ktor.util.hex
internal actual fun sourceDigest(method: String, arguments: List<String>): String {
    val value = arguments[0].toByteArray()
    val digest = if (method == "HMacHex") {
        val algo = arguments[1]
        Mac.getInstance(algo).apply { init(SecretKeySpec(arguments[2].toByteArray(), algo)) }.doFinal(value)
    } else MessageDigest.getInstance(if (method.startsWith("md5")) "MD5" else arguments.getOrElse(1) { "SHA-256" }).digest(value)
    return hex(digest).let { if (method == "md5Encode16") it.substring(8, 24) else it }
}

internal actual fun sourceCipher(algorithm: String, encrypt: Boolean, key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray {
    val family = algorithm.substringBefore('/').uppercase()
    require(family in setOf("AES", "DES", "DESEDE", "TRIPLEDES")) { "不支持的对称算法：$algorithm" }
    val name = when (family) { "DESEDE", "TRIPLEDES" -> "DESede"; else -> family }
    val cipher = javax.crypto.Cipher.getInstance((name + algorithm.removePrefix(algorithm.substringBefore('/'))).replace("PKCS7Padding", "PKCS5Padding"))
    val secret = SecretKeySpec(key, name)
    val mode = if (encrypt) javax.crypto.Cipher.ENCRYPT_MODE else javax.crypto.Cipher.DECRYPT_MODE
    if (iv.isEmpty()) cipher.init(mode, secret) else cipher.init(mode, secret, javax.crypto.spec.IvParameterSpec(iv))
    return cipher.doFinal(data)
}
