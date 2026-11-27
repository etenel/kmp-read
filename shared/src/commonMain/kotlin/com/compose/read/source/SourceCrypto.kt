package com.compose.read.source
internal expect fun sourceDigest(method: String, arguments: List<String>): String
internal expect fun sourceCipher(algorithm: String, encrypt: Boolean, key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray
