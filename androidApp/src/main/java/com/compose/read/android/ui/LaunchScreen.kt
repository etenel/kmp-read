package com.compose.read.android.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.compose.read.android.DEFAULT_ACCENT
import com.compose.read.android.LocalShelfAppearance
import kotlin.math.PI
import kotlin.math.sin

@Composable
internal fun LaunchScreen(onFinished: () -> Unit) {
    val reveal = remember { Animatable(0f) }
    val fade = remember { Animatable(1f) }
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < 0.5f
    val glow = if (dark && LocalShelfAppearance.current.accent == DEFAULT_ACCENT) colors.tertiary else colors.primary
    LaunchedEffect(Unit) {
        reveal.animateTo(1f, tween(560, easing = FastOutSlowInEasing))
        fade.animateTo(0f, tween(210))
        onFinished()
    }
    Box(Modifier.fillMaxSize().alpha(fade.value).background(colors.background)
        .clearAndSetSemantics { }.pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) awaitPointerEvent().changes.forEach { it.consume() }
            }
        }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val progress = reveal.value
            val unit = (size.minDimension / 310f).coerceAtMost(1.7.dp.toPx())
            val center = Offset(size.width * .5f, size.height * .46f)
            val radius = (30 + 82 * progress) * unit
            drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = if (dark) .19f else .15f), glow.copy(alpha = 0f)), center, radius), radius, center)
            for (ring in 0..2) {
                drawCircle(glow.copy(alpha = (0.14f - ring * .035f) * progress), (39 + ring * 18 + 12 * progress) * unit,
                    center, style = Stroke(unit * .6f))
            }
            translate(center.x, center.y) {
                val spread = .24f + .76f * progress
                val sun = Offset(0f, (-12 - 26 * progress) * unit)
                drawCircle(glow.copy(alpha = progress), 7.5f * unit, sun)
                for (side in listOf(-1f, 1f)) {
                    val x = side * unit * spread
                    val page = Path().apply {
                        moveTo(0f, 24 * unit)
                        cubicTo(15 * x, 7 * unit, 32 * x, 7 * unit, 49 * x, 9 * unit)
                        lineTo(49 * x, -21 * unit)
                        cubicTo(32 * x, -24 * unit, 15 * x, -15 * unit, 0f, 0f)
                        close()
                    }
                    drawPath(page, colors.primaryContainer.copy(alpha = .82f))
                    drawPath(page, glow, style = Stroke(2 * unit, cap = StrokeCap.Round))
                    val lines = Path().apply {
                        moveTo(12 * x, -2 * unit)
                        quadraticBezierTo(28 * x, -12 * unit, 40 * x, -11 * unit)
                        moveTo(12 * x, 7 * unit)
                        quadraticBezierTo(28 * x, -3 * unit, 40 * x, -2 * unit)
                    }
                    drawPath(lines, glow.copy(alpha = .48f * progress), style = Stroke(unit, cap = StrokeCap.Round))
                }
                val turn = sin(PI * progress).toFloat()
                val turningPage = Path().apply {
                    moveTo(0f, 24 * unit)
                    cubicTo(-6 * unit, (7 - 18 * turn) * unit, (-12 + 58 * turn) * unit, (-8 - 17 * turn) * unit,
                        (-35 + 70 * turn) * unit, (-15 - 13 * turn) * unit)
                    quadraticBezierTo(8 * unit, (-27 - 10 * turn) * unit, 0f, 0f)
                    close()
                }
                drawPath(turningPage, glow.copy(alpha = .65f * turn))
            }
        }
        Text("kmpRead", Modifier.align(Alignment.Center).offset(y = 76.dp).alpha(reveal.value),
            color = colors.onBackground, style = MaterialTheme.typography.headlineMedium,
            fontFamily = readerHeading, fontWeight = FontWeight.SemiBold)
    }
}
