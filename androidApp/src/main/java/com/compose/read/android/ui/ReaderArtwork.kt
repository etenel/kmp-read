package com.compose.read.android.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Typeface
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage

internal val LocalReaderArtwork = staticCompositionLocalOf<ReaderArtwork?> { null }

internal class ReaderArtwork(context: Context) {
    private val assets = context.applicationContext.assets
    val covers by lazy { read("cover-atlas.jpg") }
    val plants by lazy { read("source-botany.png") }
    val song by lazy {
        runCatching { FontFamily(Typeface.createFromAsset(assets, "fonts/reader-song.otf")) }.getOrDefault(FontFamily.Serif)
    }

    private fun read(name: String) = runCatching {
        assets.open("art/$name").use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
    }.getOrNull()
}

internal val readerHeading: FontFamily
    @Composable get() = LocalReaderArtwork.current?.song ?: FontFamily.Serif

@Composable
internal fun IllustratedBookCover(title: String, coverUrl: String?, modifier: Modifier, compactTitle: Boolean = false) {
    val atlas = LocalReaderArtwork.current?.covers
    val variant = (title.hashCode() ushr 5) and 3
    val painter = remember(atlas, variant) {
        atlas?.let {
            val width = it.width / 2
            val height = it.height / 2
            BitmapPainter(it, IntOffset(variant % 2 * width + 2, variant / 2 * height + 2), IntSize(width - 4, height - 4))
        }
    }
    Box(modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xff3e5146))) {
        painter?.let {
            Image(it, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .24f)))
        Text(title, Modifier.align(Alignment.TopCenter)
            .padding(horizontal = if (compactTitle) 4.dp else 8.dp, vertical = if (compactTitle) 6.dp else 10.dp),
            color = Color(0xfffff1dc), textAlign = TextAlign.Center, fontFamily = readerHeading,
            fontWeight = FontWeight.SemiBold,
            style = if (compactTitle) MaterialTheme.typography.labelMedium else MaterialTheme.typography.titleMedium,
            maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (!coverUrl.isNullOrBlank()) {
            AsyncImage(model = coverUrl, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
    }
}

@Composable
internal fun SourceBotany(index: Int, modifier: Modifier = Modifier) {
    val atlas = LocalReaderArtwork.current?.plants ?: return
    val painter = remember(atlas, index) {
        val width = atlas.width / 2
        BitmapPainter(atlas, IntOffset(index % 2 * width, 0), IntSize(width, atlas.height))
    }
    Image(painter, contentDescription = null, modifier = modifier, contentScale = ContentScale.Fit)
}
