package com.compose.read.android

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlin.math.*

private data class WheelColor(val hue: Float, val saturation: Float, val brightness: Float) {
    val rgb: Int get() = android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, brightness)) and 0xffffff

    companion object {
        fun fromRgb(rgb: Int): WheelColor {
            val hsv = FloatArray(3)
            android.graphics.Color.colorToHSV(rgb or 0xff000000.toInt(), hsv)
            return WheelColor(hsv[0], hsv[1], hsv[2])
        }
    }
}

private val spectrum = listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)

@Composable
internal fun ThemeColorWheel(rgb: Int, onColor: (Int) -> Unit) {
    var selection by remember { mutableStateOf(WheelColor.fromRgb(rgb)) }
    // Retain hue at the center and hue/saturation at black, where RGB alone loses them.
    LaunchedEffect(rgb) {
        if (selection.rgb != rgb) selection = WheelColor.fromRgb(rgb)
    }
    val notify by rememberUpdatedState(onColor)
    fun select(next: WheelColor) {
        selection = next
        notify(next.rgb)
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
        Canvas(Modifier.size(184.dp).semantics {
            contentDescription = "圆形取色板"
            stateDescription = "#%06X".format(rgb)
            customActions = listOf(
                CustomAccessibilityAction("增加色相") { select(selection.copy(hue = (selection.hue + 15f) % 360f)); true },
                CustomAccessibilityAction("减少色相") { select(selection.copy(hue = (selection.hue + 345f) % 360f)); true },
                CustomAccessibilityAction("增加饱和度") { select(selection.copy(saturation = (selection.saturation + .1f).coerceAtMost(1f))); true },
                CustomAccessibilityAction("减少饱和度") { select(selection.copy(saturation = (selection.saturation - .1f).coerceAtLeast(0f))); true }
            )
        }.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val radius = min(size.width, size.height) / 2f - 10.dp.toPx()
                val center = Offset(size.width / 2f, size.height / 2f)
                fun pick(position: Offset) {
                    val delta = position - center
                    val distance = delta.getDistance()
                    val angle = (atan2(delta.y, delta.x) * 180f / PI.toFloat() + 360f) % 360f
                    select(selection.copy(hue = if (distance < 1f) selection.hue else angle,
                        saturation = (distance / radius).coerceIn(0f, 1f)))
                }
                if ((down.position - center).getDistance() > radius + 10.dp.toPx()) return@awaitEachGesture
                down.consume()
                pick(down.position)
                do {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    change.consume()
                    pick(change.position)
                } while (change.pressed)
            }
        }) {
            val radius = size.minDimension / 2f - 10.dp.toPx()
            drawCircle(Brush.sweepGradient(spectrum, center), radius)
            drawCircle(Brush.radialGradient(listOf(Color.White, Color.White.copy(alpha = 0f)), center, radius), radius)
            drawCircle(Color.Black.copy(alpha = 1f - selection.brightness), radius)
            val angle = selection.hue * PI.toFloat() / 180f
            val cursor = center + Offset(cos(angle), sin(angle)) * (radius * selection.saturation)
            drawCircle(Color.Black.copy(alpha = .6f), 9.dp.toPx(), cursor)
            drawCircle(Color(selection.rgb or 0xff000000.toInt()), 8.dp.toPx(), cursor)
            drawCircle(Color.White, 7.dp.toPx(), cursor, style = Stroke(2.5.dp.toPx()))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("明度")
            Slider(value = selection.brightness, onValueChange = { select(selection.copy(brightness = it)) },
                modifier = Modifier.weight(1f).semantics { contentDescription = "明度" })
            Text("%d%%".format((selection.brightness * 100).roundToInt()))
        }
    }
}
