package com.compose.read.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.compose.read.data.BookRepository
import com.compose.read.model.Book
import com.compose.read.ui.ReaderViewModel

/**
 * 阅读页正文背景色：夜间模式与浅色纸面配色。
 */
object ReaderColors {
    val NightBg = Color(0xFF1A1A1A)
    val PaperBg = Color(0xFFFFFBF5)
}

/**
 * 阅读页面：展示章节正文，支持上一章/下一章、章节目录与阅读设置（字号/夜间模式）。
 * [darkMode] 状态提升至调用方，便于与系统栏图标颜色联动。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    repository: BookRepository,
    book: Book,
    darkMode: Boolean,
    onDarkModeChange: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val viewModel = remember(book.id) {
        ReaderViewModel(repository, book, scope)
    }
    val state by viewModel.uiState.collectAsState()

    var showCatalog by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var fontSize by rememberSaveable { mutableFloatStateOf(16f) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(state.book?.title ?: "") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Text("‹", fontSize = 32.sp)
                    }
                },
                actions = {
                    IconButton(onClick = { showCatalog = true }) { Text("目", fontSize = 18.sp) }
                    IconButton(onClick = { showSettings = true }) { Text("设", fontSize = 18.sp) }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                ),
            )
        },
        bottomBar = {
            if (!state.isLoading) {
                // bottomBar slot 不自动应用窗口 insets，需手动避开导航栏；
                // navigationBarsPadding 已含手势条/三键导航栏高度，底部无需再加内边距。
                Surface(
                    modifier = Modifier.navigationBarsPadding(),
                    color = if (darkMode) ReaderColors.NightBg else MaterialTheme.colorScheme.surface,
                ) {
                    ReaderControls(
                        hasPrevious = state.hasPrevious,
                        hasNext = state.hasNext,
                        chapterLabel = "${state.chapterIndex + 1}/${state.chapterCount}",
                        onPrevious = { viewModel.previous() },
                        onNext = { viewModel.next() },
                    )
                }
            }
        },
    ) { innerPadding ->
        // 底部内边距由 bottomBar 高度决定，正文贴到操作栏上沿即可；
        // 再叠加 padding 底部值会与 bottomBar 高度重复，产生空白。
        val bottomPad = if (state.isLoading) innerPadding.calculateBottomPadding() else 0.dp
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = innerPadding.calculateTopPadding(), bottom = bottomPad),
        ) {
            when {
                state.isLoading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> ReaderContent(
                    title = state.chapter!!.title,
                    content = state.chapter!!.content,
                    fontSize = fontSize,
                    darkMode = darkMode,
                )
            }
        }
    }

    if (showCatalog) {
        ReaderCatalog(
            state = state,
            onDismiss = { showCatalog = false },
            onSelect = { index ->
                viewModel.jumpToChapter(index)
                showCatalog = false
            },
        )
    }

    if (showSettings) {
        ReaderSettings(
            fontSize = fontSize,
            darkMode = darkMode,
            onFontSizeChange = { fontSize = it },
            onDarkModeChange = onDarkModeChange,
            onDismiss = { showSettings = false },
        )
    }
}

@Composable
private fun ReaderContent(
    title: String,
    content: String,
    fontSize: Float,
    darkMode: Boolean,
) {
    val bg = if (darkMode) ReaderColors.NightBg else ReaderColors.PaperBg
    val textColor = if (darkMode) Color(0xFFD8D8D8) else Color(0xFF222222)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(bg)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = textColor,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = content,
            style = MaterialTheme.typography.bodyLarge,
            fontSize = fontSize.sp,
            lineHeight = (fontSize * 1.7).sp,
            color = textColor,
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ReaderControls(
    hasPrevious: Boolean,
    hasNext: Boolean,
    chapterLabel: String,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            // 上下对称 8dp：底部不留额外内边距，避免与导航栏 inset 叠加后操作栏过高。
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(onClick = onPrevious, enabled = hasPrevious) {
            Text("上一章")
        }
        Text(
            text = chapterLabel,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onNext, enabled = hasNext) {
            Text("下一章")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderCatalog(
    state: com.compose.read.ui.ReaderUiState,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Text(
            text = "目录",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        LazyColumn(modifier = Modifier.fillMaxWidth().height(400.dp)) {
            itemsIndexed(state.chapters) { index, chapter ->
                val isCurrent = index == state.chapterIndex
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(index) }
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                ) {
                    Text(
                        text = chapter.title,
                        style = MaterialTheme.typography.bodyLarge,
                        color = if (isCurrent) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderSettings(
    fontSize: Float,
    darkMode: Boolean,
    onFontSizeChange: (Float) -> Unit,
    onDarkModeChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text("阅读设置", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(16.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("字号", modifier = Modifier.weight(1f))
                TextButton(onClick = { onFontSizeChange((fontSize - 1).coerceAtLeast(12f)) }) {
                    Text("A-")
                }
                Text("${fontSize.toInt()}sp", modifier = Modifier.width(48.dp))
                TextButton(onClick = { onFontSizeChange((fontSize + 1).coerceAtMost(28f)) }) {
                    Text("A+")
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("夜间模式", modifier = Modifier.weight(1f))
                Switch(checked = darkMode, onCheckedChange = onDarkModeChange)
            }
        }
    }
}
