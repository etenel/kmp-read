package com.compose.read.android

import android.content.SharedPreferences
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlin.math.min

internal enum class ColorMode(val title: String) { SYSTEM("跟随系统"), LIGHT("浅色"), DARK("深色") }

@Stable
internal class ShelfAppearance(private val preferences: SharedPreferences) {
    var mode by mutableStateOf(ColorMode.entries.find { it.name == preferences.getString("mode", "") } ?: ColorMode.SYSTEM)
        private set
    var accent by mutableIntStateOf(preferences.getInt("accent", 0x28748D))
        private set
    var grid by mutableStateOf(preferences.getBoolean("grid", true))
        private set

    fun changeMode(value: ColorMode) {
        mode = value
        preferences.edit().putString("mode", value.name).apply()
    }

    fun changeAccent(rgb: Int) {
        accent = rgb
        preferences.edit().putInt("accent", rgb).apply()
    }

    fun toggleLayout() {
        grid = !grid
        preferences.edit().putBoolean("grid", grid).apply()
    }
}
internal val LocalShelfAppearance = staticCompositionLocalOf<ShelfAppearance> { error("Missing shelf settings") }

private fun colorFromRgb(rgb: Int) = Color(rgb or 0xff000000.toInt())

private fun contrast(a: Color, b: Color): Float {
    val l1 = a.luminance()
    val l2 = b.luminance()
    return (max(l1, l2) + 0.05f) / (min(l1, l2) + 0.05f)
}

@Composable
fun MyApplicationTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val settings = remember { ShelfAppearance(context.getSharedPreferences("library_appearance", 0)) }
    val dark = when (settings.mode) {
        ColorMode.SYSTEM -> isSystemInDarkTheme()
        ColorMode.LIGHT -> false
        ColorMode.DARK -> true
    }
    val scheme = remember(dark, settings.accent) {
        val paper = if (dark) Color(0xff15191b) else Color(0xfffafaf8)
        val ink = if (dark) Color(0xffeef1ef) else Color(0xff202729)
        val seed = colorFromRgb(settings.accent)
        var accent = seed
        while (contrast(accent, paper) < 4.6f) accent = lerp(accent, ink, 0.14f)
        val onAccent = if (contrast(accent, Color.White) > contrast(accent, Color.Black)) Color.White else Color.Black
        val base = if (dark) darkColorScheme() else lightColorScheme()
        val muted = lerp(paper, accent, if (dark) .22f else .10f)
        base.copy(
            primary = accent, onPrimary = onAccent, secondary = accent, onSecondary = onAccent,
            primaryContainer = muted, onPrimaryContainer = ink, secondaryContainer = muted, onSecondaryContainer = ink,
            tertiary = accent, background = paper, onBackground = ink, surface = paper, onSurface = ink,
            surfaceVariant = lerp(paper, ink, .07f), onSurfaceVariant = lerp(ink, paper, .24f),
            outline = lerp(ink, paper, .46f), outlineVariant = lerp(paper, ink, .16f),
        )
    }
    CompositionLocalProvider(LocalShelfAppearance provides settings) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ShelfThemeDialog(onClose: () -> Unit) {
    val settings = LocalShelfAppearance.current
    var hex by remember(settings.accent) { mutableStateOf("%06X".format(settings.accent)) }
    val custom = hex.removePrefix("#").takeIf { it.matches(Regex("[0-9a-fA-F]{6}")) }?.toInt(16)
    AlertDialog(
        onDismissRequest = onClose, title = { Text("主题与外观") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("外观")
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    ColorMode.entries.forEach {
                        FilterChip(selected = it == settings.mode, onClick = { settings.changeMode(it) }, label = { Text(it.title) })
                    }
                }
                Text("主题色")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("海青" to 0x28748D, "松绿" to 0x427864, "陶红" to 0xAD5541, "藤紫" to 0x78618E).forEach { (name, rgb) ->
                        Surface(
                            onClick = { settings.changeAccent(rgb) },
                            modifier = Modifier.size(44.dp).semantics { contentDescription = name },
                            color = colorFromRgb(rgb), shape = CircleShape,
                            border = if (settings.accent == rgb) BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface) else null,
                        ) {}
                    }
                }
                OutlinedTextField(value = hex, onValueChange = { hex = it.take(7) }, singleLine = true,
                    label = { Text("自定义色值（如 #28748D）") }, isError = custom == null)
            }
        },
        confirmButton = { TextButton(enabled = custom != null, onClick = { custom?.let(settings::changeAccent); onClose() }) { Text("完成") } },
    )
}
