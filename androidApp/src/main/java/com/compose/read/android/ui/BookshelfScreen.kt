package com.compose.read.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.ExperimentalMaterialApi
import androidx.compose.material.pullrefresh.PullRefreshIndicator
import androidx.compose.material.pullrefresh.pullRefresh
import androidx.compose.material.pullrefresh.rememberPullRefreshState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.compose.read.android.LocalShelfAppearance
import com.compose.read.android.ShelfThemeDialog
import com.compose.read.model.Book
import com.compose.read.model.BookSource
import com.compose.read.ui.BookshelfViewModel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterialApi::class)
@Composable
fun BookshelfScreen(
    viewModel: BookshelfViewModel,
    onBookClick: (Book) -> Unit,
    onAddLocalBook: () -> Unit,
    onDiscovery: () -> Unit,
    onScanLocalBooks: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val appearance = LocalShelfAppearance.current
    var menu by remember { mutableStateOf(false) }
    var theme by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("书架", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold) }, actions = {
                TextButton(onClick = onDiscovery) { Text("发现") }
                Box {
                    TextButton(onClick = { menu = true }) { Text("管理") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("添加本地书") }, onClick = { menu = false; onAddLocalBook() })
                        DropdownMenuItem(text = { Text("扫描文件夹") }, onClick = { menu = false; onScanLocalBooks() })
                        DropdownMenuItem(text = { Text("主题与外观") }, onClick = { menu = false; theme = true })
                        DropdownMenuItem(text = { Text("刷新目录") }, enabled = !state.isLoading,
                            onClick = { menu = false; viewModel.refresh() })
                    }
                }
            })
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 20.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("全部书籍 · " + state.books.size, Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = appearance::toggleLayout) { Text(if (appearance.grid) "列表视图" else "网格视图") }
            }
            Divider(color = MaterialTheme.colorScheme.outlineVariant)
            state.errorMessage?.let { message ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = viewModel::refresh) { Text("重试") }
                }
            }
            val pullState = rememberPullRefreshState(state.isLoading, viewModel::refresh)
            Box(Modifier.fillMaxSize().pullRefresh(pullState)) {
                LazyVerticalGrid(
                    modifier = Modifier.fillMaxSize(),
                    columns = if (appearance.grid) GridCells.Adaptive(96.dp) else GridCells.Fixed(1),
                    contentPadding = PaddingValues(vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(if (appearance.grid) 22.dp else 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(state.books, key = { it.id }) { book ->
                        val click = Modifier.fillMaxWidth().clickable { onBookClick(book) }
                        if (appearance.grid) {
                            Column(click) {
                                BookCover(book, Modifier.fillMaxWidth().aspectRatio(.72f))
                                Spacer(Modifier.height(7.dp))
                                BookTitle(book)
                                BookByline(book)
                                BookActivity(book, compact = true)
                            }
                        } else {
                            Row(click, horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                BookCover(book, Modifier.size(62.dp, 86.dp))
                                Column {
                                    BookTitle(book)
                                    BookByline(book)
                                    BookActivity(book, compact = false)
                                    if (book.description.isNotBlank()) Text(book.description, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                if (state.books.isEmpty() && !state.isLoading) {
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("还没有藏书", style = MaterialTheme.typography.titleLarge)
                        Spacer(Modifier.height(16.dp))
                        Button(onClick = onDiscovery) { Text("去发现找书") }
                        TextButton(onClick = onAddLocalBook) { Text("导入本地书籍") }
                        TextButton(onClick = onScanLocalBooks) { Text("扫描文件夹") }
                    }
                }
                PullRefreshIndicator(state.isLoading, pullState, Modifier.align(Alignment.TopCenter),
                    backgroundColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.primary)
            }
        }
    }
    if (theme) ShelfThemeDialog { theme = false }
}

@Composable
private fun BookActivity(book: Book, compact: Boolean) {
    val progress = if (compact || book.readingChapterTitle.isNullOrBlank()) book.readingProgress
        else "${book.readingProgress} · ${book.readingChapterTitle}"
    Text(progress, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
    Text("最新 · ${book.latestChapterTitle ?: "暂无章节"}", style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = if (compact) 2 else 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun BookTitle(book: Book) {
    Text(book.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
        maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun BookByline(book: Book) {
    val author = book.author.ifBlank { if (book.source == BookSource.LOCAL) "本地 TXT" else "" }
    if (author.isNotBlank()) Text(author, style = MaterialTheme.typography.bodySmall, maxLines = 1,
        color = MaterialTheme.colorScheme.onSurfaceVariant, overflow = TextOverflow.Ellipsis)
    if (book.tags.isNotEmpty()) Text(book.tags.joinToString(" · "), style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

private val clothColors = listOf(Color(0xff425d69), Color(0xff6b4f50), Color(0xff697455), Color(0xff5a596f), Color(0xff876c48))

@Composable
private fun BookCover(book: Book, modifier: Modifier) {
    val cloth = clothColors[Math.floorMod(book.title.hashCode(), clothColors.size)]
    Box(modifier.clip(RoundedCornerShape(3.dp, 6.dp, 6.dp, 3.dp)).background(cloth)) {
        Text(book.title, Modifier.align(Alignment.CenterStart).padding(start = 11.dp, end = 7.dp),
            color = Color.White, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (!book.coverUrl.isNullOrBlank()) AsyncImage(model = book.coverUrl, contentDescription = null,
            modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Spacer(Modifier.fillMaxHeight().width(4.dp).background(Color.Black.copy(alpha = .14f)))
    }
}
