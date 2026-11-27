package com.compose.read.android.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.compose.read.android.LocalShelfAppearance
import com.compose.read.android.R

@Composable
internal fun LaunchScreen(onFinished: () -> Unit) {
    val arrival = remember { Animatable(0f) }
    val fade = remember { Animatable(1f) }
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    val seed = Color(LocalShelfAppearance.current.accent or 0xff000000.toInt())
    val top = lerp(Color(0xff101b1b), seed, if (dark) .34f else .62f)
    val bottom = lerp(Color(0xff0c1516), seed, if (dark) .10f else .26f)
    val ivory = Color(0xfff6ebd8)
    LaunchedEffect(Unit) {
        arrival.animateTo(1f, tween(650, easing = FastOutSlowInEasing))
        fade.animateTo(0f, tween(200))
        onFinished()
    }
    Box(Modifier.fillMaxSize().alpha(fade.value).background(Brush.verticalGradient(listOf(top, bottom)))
        .clearAndSetSemantics { }.pointerInput(Unit) {
            awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
        }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val lift = (1 - arrival.value) * h * .045f
            for (i in 0..6) {
                val y = h * (.83f + i * .017f) + lift
                val curve = Path().apply {
                    moveTo(-.05f * w, y)
                    cubicTo(.25f * w, y - h * .14f, .53f * w, y + h * .09f, 1.05f * w, y - h * (.06f + i * .009f))
                }
                drawPath(curve, ivory.copy(alpha = .11f), style = Stroke(1.dp.toPx()))
            }
        }
        Image(painterResource(R.drawable.moon_window), null,
            Modifier.offset(y = (-20 + 10 * (1 - arrival.value)).dp)
                .size(96.dp).scale(.9f + .1f * arrival.value))
        Text("kmpRead", Modifier.offset(y = (59 + 6 * (1 - arrival.value)).dp).alpha(arrival.value),
            color = ivory, fontFamily = readerHeading, fontSize = 26.sp, letterSpacing = 1.3.sp)
    }
}
