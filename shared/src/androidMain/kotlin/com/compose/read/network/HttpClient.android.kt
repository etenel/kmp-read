package com.compose.read.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp

internal actual fun platformSourceHttpClient(): HttpClient = HttpClient(OkHttp) {
    configureSourceHttpClient()
}
