package com.compose.read.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import platform.Foundation.NSURL

internal actual fun platformSourceHttpClient(): HttpClient = HttpClient(Darwin) {
    configureSourceHttpClient()
    engine {
        configureRequest {
            val url = URL?.absoluteString ?: return@configureRequest
            val wireUrl = sourceWireUrl(url)
            if (wireUrl != url) setURL(NSURL(string = wireUrl))
        }
    }
}
