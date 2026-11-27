package com.compose.read.source

import android.provider.Settings
import com.compose.read.db.appContext

internal actual fun platformSourceDeviceId(): String? = appContext?.let { context ->
    Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)?.takeIf(String::isNotBlank)
}
