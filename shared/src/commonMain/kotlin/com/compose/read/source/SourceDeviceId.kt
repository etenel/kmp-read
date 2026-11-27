package com.compose.read.source

/** Android uses its app-scoped ID. Other platforms persist an equivalent opaque installation ID. */
internal expect fun platformSourceDeviceId(): String?
