package com.compose.read.android.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    onSearch: () -> Unit,
    onScanLocalBooks: () -> Unit,
    onLibraryTools: () -> Unit = {},
) {
    val state by viewModel.uiState.collectAsState()
    val appearance = LocalShelfAppearance.current
    val recent = state.books.firstOrNull { it.id == appearance.recentBookId }
        ?: state.books.firstOrNull { it.lastReadChapterId != null }
    var menu by remember { mutableStateOf(false) }
    var theme by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var pendingDeleteId by rememberSaveable { mutableStateOf<String?>(null) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("书架", style = MaterialTheme.typography.headlineLarge, fontFamily = readerHeading,
                    fontWeight = FontWeight.Bold) },
                actions = {
                    if (editing) {
                        TextButton(onClick = { editing = false }) { Text("完成") }
                    } else {
                        IconButton(onClick = onSearch) {
                            Icon(Icons.Filled.Search, contentDescription = "搜索",
                                modifier = Modifier.offset(x = 9.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurface)
                        }
                        ShelfAction("发现", onClick = onDiscovery)
                        Box {
                            ShelfAction("管理", Alignment.CenterStart) { menu = true }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(text = { Text("添加本地书") }, onClick = { menu = false; onAddLocalBook() })
                                DropdownMenuItem(text = { Text("扫描文件夹") }, onClick = { menu = false; onScanLocalBooks() })
                                DropdownMenuItem(text = { Text("下载、缓存与备份") }, onClick = { menu = false; onLibraryTools() })
                                DropdownMenuItem(text = { Text("主题与外观") }, onClick = { menu = false; theme = true })
                                DropdownMenuItem(text = { Text("删除书籍") }, enabled = state.books.isNotEmpty(),
                                    onClick = { menu = false; editing = true })
                                DropdownMenuItem(text = { Text("刷新目录") }, enabled = !state.isLoading,
                                    onClick = { menu = false; viewModel.refresh() })
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        val pullState = rememberPullRefreshState(state.isLoading, viewModel::refresh)
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding).pullRefresh(pullState)) {
            val columns = when {
                !appearance.grid -> GridCells.Fixed(1)
                maxWidth < 540.dp -> GridCells.Fixed(2)
                else -> GridCells.Adaptive(150.dp)
            }
            LazyVerticalGrid(
                modifier = Modifier.fillMaxSize(),
                columns = columns,
                contentPadding = PaddingValues(start = 20.dp, top = 10.dp, end = 20.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(if (appearance.grid) 20.dp else 14.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp),
            ) {
                state.errorMessage?.let { message ->
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = viewModel::refresh) { Text("重试") }
                        }
                    }
                }
                if (recent != null && !editing) item(span = { GridItemSpan(maxLineSpan) }) {
                    ContinueReading(recent) { onBookClick(recent) }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(if (editing) "选择要删除的书籍" else "全部书籍", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                            fontFamily = readerHeading, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            LayoutButton(grid = true, selected = appearance.grid) { appearance.changeLayout(true) }
                            LayoutButton(grid = false, selected = !appearance.grid) { appearance.changeLayout(false) }
                        }
                    }
                }
                items(state.books, key = { it.id }) { book ->
                    val click = Modifier.fillMaxWidth().clickable(
                        onClickLabel = if (editing) "删除《${book.title}》" else null,
                    ) {
                        if (editing) pendingDeleteId = book.id else onBookClick(book)
                    }
                    if (appearance.grid) {
                        Column(click, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            IllustratedBookCover(book.title, book.coverUrl, Modifier.fillMaxWidth().aspectRatio(.82f))
                            Spacer(Modifier.height(3.dp))
                            BookTitle(book)
                            if (editing) DeleteBookLabel() else BookActivity(book, compact = true)
                        }
                    } else {
                        Column {
                            Row(click.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                IllustratedBookCover(book.title, book.coverUrl, Modifier.size(64.dp, 89.dp))
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    BookTitle(book)
                                    BookByline(book)
                                    BookActivity(book, compact = false)
                                    if (book.description.isNotBlank()) Text(book.description, style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                if (editing) DeleteBookLabel()
                            }
                            Divider(Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                }
            }
            if (state.books.isEmpty() && !state.isLoading) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("还没有藏书", style = MaterialTheme.typography.titleLarge, fontFamily = readerHeading)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = onDiscovery) { Text("去发现找书") }
                    TextButton(onClick = onAddLocalBook) { Text("导入本地书籍") }
                    TextButton(onClick = onScanLocalBooks) { Text("扫描文件夹") }
                }
            }
            PullRefreshIndicator(state.isLoading, pullState, Modifier.align(Alignment.TopCenter),
                backgroundColor = MaterialTheme.colorScheme.surface, contentColor = MaterialTheme.colorScheme.primary)
        }
    }
    if (theme) ShelfThemeDialog { theme = false }
    state.books.firstOrNull { it.id == pendingDeleteId }?.let { book ->
        AlertDialog(
            onDismissRequest = { pendingDeleteId = null },
            title = { Text("删除《${book.title}》？") },
            text = { Text("书架上的阅读进度和离线内容会一起移除。导入时的原始 TXT 文件不受影响。") },
            confirmButton = {
                TextButton(onClick = { pendingDeleteId = null; viewModel.deleteBook(book.id) }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { pendingDeleteId = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun ShelfAction(label: String, alignment: Alignment = Alignment.Center, onClick: () -> Unit) {
    Box(Modifier.clip(RoundedCornerShape(12.dp))
        .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
        .sizeIn(minWidth = 48.dp, minHeight = 48.dp).padding(horizontal = 4.dp),
        contentAlignment = alignment) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun DeleteBookLabel() {
    Text("删除", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelLarge)
}

@Composable
private fun ContinueReading(book: Book, onOpen: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val progress = if (book.chapterCount > 0) ((book.readingChapterIndex + 1f) / book.chapterCount).coerceIn(0f, 1f) else 0f
    Surface(shape = RoundedCornerShape(14.dp), color = colors.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IllustratedBookCover(book.title, book.coverUrl, Modifier.size(76.dp, 108.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(book.title, style = MaterialTheme.typography.titleLarge, fontFamily = readerHeading,
                    fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                book.latestChapterTitle?.let {
                    Text("最新 · $it", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(colors.outlineVariant)) {
                            Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(colors.primary))
                        }
                        Text(book.readingProgress, style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                    Button(onClick = onOpen, shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)) {
                        Text("继续阅读", maxLines = 1, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun LayoutButton(grid: Boolean, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val label = if (grid) "网格视图" else "列表视图"
    Surface(onClick = onClick, shape = RoundedCornerShape(10.dp), color = if (selected) colors.primary else colors.surface,
        border = if (selected) null else androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant),
        modifier = Modifier.size(44.dp).semantics { contentDescription = label; this.selected = selected }) {
        Box(contentAlignment = Alignment.Center) {
            val ink = if (selected) colors.onPrimary else colors.onSurface
            Canvas(Modifier.size(18.dp)) {
                val unit = size.width / 18f
                if (grid) {
                    for (x in listOf(2f, 10f)) for (y in listOf(2f, 10f)) {
                        drawRoundRect(ink, Offset(x * unit, y * unit), Size(5 * unit, 5 * unit),
                            CornerRadius(unit), style = Stroke(1.25f * unit))
                    }
                } else {
                    for (y in listOf(4f, 9f, 14f)) {
                        drawCircle(ink, unit, Offset(2 * unit, y * unit))
                        drawLine(ink, Offset(6 * unit, y * unit), Offset(16 * unit, y * unit), 1.4f * unit, StrokeCap.Round)
                    }
                }
            }
        }
    }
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
    Text(book.title, style = MaterialTheme.typography.titleMedium, fontFamily = readerHeading,
        fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun BookByline(book: Book) {
    val author = book.author.ifBlank { if (book.source == BookSource.LOCAL) "本地 TXT" else "" }
    if (author.isNotBlank()) Text(author, style = MaterialTheme.typography.bodySmall, maxLines = 1,
        color = MaterialTheme.colorScheme.onSurfaceVariant, overflow = TextOverflow.Ellipsis)
    if (book.tags.isNotEmpty()) Text(book.tags.joinToString(" · "), style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
}
