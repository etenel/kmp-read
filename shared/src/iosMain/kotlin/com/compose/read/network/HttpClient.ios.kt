package com.compose.read.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import platform.Foundation.NSURL
import platform.Foundation.setHTTPShouldHandleCookies

internal actual fun platformSourceHttpClient(): HttpClient = HttpClient(Darwin) {
    configureSourceHttpClient()
    engine {
        configureRequest {
            // All cookies belong to the source jar, never Foundation's process-wide store.
            setHTTPShouldHandleCookies(false)
            val url = URL?.absoluteString ?: return@configureRequest
            val wireUrl = sourceWireUrl(url)
            if (wireUrl != url) setURL(NSURL(string = wireUrl))
        }
    }
}
