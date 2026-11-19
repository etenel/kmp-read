package com.compose.read.android.ui

import android.app.Activity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker

/** WindowManager reports hinge bounds in window coordinates. This frame fills the edge-to-edge window. */
@Composable
internal fun FoldAwareFrame(
    onShelf: () -> Unit,
    onDiscovery: () -> Unit,
    content: @Composable () -> Unit,
) {
    val activity = LocalContext.current as Activity
    val layouts = remember(activity) { WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity) }
    val layout by layouts.collectAsState(initial = null)
    val hinge = layout?.displayFeatures?.filterIsInstance<FoldingFeature>()?.firstOrNull {
        it.isSeparating || it.occlusionType == FoldingFeature.OcclusionType.FULL
    }
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val vertical = hinge?.orientation == FoldingFeature.Orientation.VERTICAL
        val horizontal = hinge?.orientation == FoldingFeature.Orientation.HORIZONTAL
        val width = maxWidth
        val height = maxHeight
        val railWidth = when {
            vertical -> with(density) { hinge!!.bounds.left.toDp() }.coerceIn(0.dp, width)
            !horizontal && width >= 840.dp -> 216.dp
            else -> 0.dp
        }
        val start = if (vertical) with(density) { hinge!!.bounds.right.toDp() }.coerceIn(0.dp, width) else railWidth
        val topEnd = if (horizontal) with(density) { hinge!!.bounds.top.toDp() }.coerceIn(0.dp, height) else height
        val bottomStart = if (horizontal) with(density) { hinge!!.bounds.bottom.toDp() }.coerceIn(0.dp, height) else height
        // Keep screen state and ongoing requests mounted as the device changes posture.
        Box(Modifier.absoluteOffset(x = start).size(width - start, topEnd)) { content() }
        if (railWidth > 0.dp || bottomStart < height) {
            val rail = if (horizontal) Modifier.absoluteOffset(y = bottomStart).size(width, height - bottomStart)
                       else Modifier.size(railWidth, height)
            Surface(modifier = rail, color = MaterialTheme.colorScheme.surfaceVariant) {
                Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("阅读", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    TextButton(onClick = onShelf) { Text("我的书架") }
                    TextButton(onClick = onDiscovery) { Text("发现书籍") }
                }
            }
        }
    }
}
