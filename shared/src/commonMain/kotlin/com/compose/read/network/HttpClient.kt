package com.compose.read.network

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.http.Url
import io.ktor.utils.io.charsets.MalformedInputException

/** 网页客户端；书源直接提供网站地址，不依赖固定书城接口。 */
fun createHttpClient(): HttpClient = platformSourceHttpClient()

internal expect fun platformSourceHttpClient(): HttpClient

internal fun HttpClientConfig<*>.configureSourceHttpClient() {
    expectSuccess = true
    // The source client resolves redirects itself so legacy percent escapes are
    // preserved, and source credentials are removed at an origin boundary.
    followRedirects = false
    install(HttpTimeout) {
        requestTimeoutMillis = 30_000
        connectTimeoutMillis = 15_000
        socketTimeoutMillis = 30_000
    }
    install(HttpCookies)
}

private const val legacyUrlMarker = "#kmpread-legacy-bytes"

/** Ktor on Darwin validates percent escapes as UTF-8 before handing them to Foundation. */
internal fun sourceTransportUrl(url: String): String = try {
    Url(url)
    url
} catch (_: MalformedInputException) {
    url.replace("%", "%25") + legacyUrlMarker
}

internal fun sourceWireUrl(url: String): String =
    if (url.endsWith(legacyUrlMarker)) url.removeSuffix(legacyUrlMarker).replace("%25", "%") else url
