package com.compose.read.android.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.compose.read.model.Book
import com.compose.read.source.BookSourceEditor
import com.compose.read.source.LegadoBookSource
import com.compose.read.source.SourceBook
import com.compose.read.ui.SourceBrowserUiState
import com.compose.read.ui.SourceBrowserViewModel
import com.compose.read.ui.SourceImportDefaults
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DiscoveryScreen(viewModel: SourceBrowserViewModel, onBack: () -> Unit, onOpenBook: (Book) -> Unit) {
    val state by viewModel.uiState.collectAsState()
    var showImport by rememberSaveable { mutableStateOf(false) }
    var expandedUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var editorDefinition by rememberSaveable { mutableStateOf<String?>(null) }
    var editorOriginalUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var removeUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var showCleanup by rememberSaveable { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    val source = state.sources.firstOrNull { it.bookSourceUrl == state.selectedSourceUrl }
    val editable = state.sources.firstOrNull { it.bookSourceUrl == expandedUrl } ?: source
    val results = state.selectedCategory
    val sourceList = rememberLazyListState()
    key(state.selectedSourceUrl, results) {
        val categoryList = rememberLazyListState()
        val book = state.bookDetails
        if (book != null) {
            BackHandler { viewModel.closeBookDetails() }
            DiscoveryDetailsPage(book, source?.bookSourceName, state, viewModel, onOpenBook)
        } else if (results != null) {
            BackHandler { viewModel.backToCategories() }
            Scaffold(topBar = { DiscoveryTopBar(results.title, viewModel::backToCategories) }) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    if (state.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    LazyColumn(
                        state = categoryList, modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        source?.let { item { Text(it.bookSourceName, style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.tertiary) } }
                        state.message?.let { message -> item { Text(message, style = MaterialTheme.typography.bodyMedium) } }
                        items(state.books, key = { it.bookUrl }) { item ->
                            DiscoveryBook(item) { viewModel.openBookDetails(item) }
                        }
                        if (state.canRetryListing) item {
                            TextButton(onClick = viewModel::retryListing, enabled = !state.isLoading) { Text("重试") }
                        } else if (state.canLoadMore) item {
                            TextButton(onClick = viewModel::loadMore, enabled = !state.isLoading) { Text("加载下一页") }
                        }
                    }
                }
            }
        }
    }
    if (state.bookDetails != null || results != null) return

    Scaffold(topBar = {
        CenterAlignedTopAppBar(
            title = { Text("发现", style = MaterialTheme.typography.headlineSmall, fontFamily = readerHeading,
                fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = onBack, modifier = Modifier.semantics { contentDescription = "返回" }) {
                Text("←", style = MaterialTheme.typography.headlineSmall)
            } },
            actions = {
                TextButton(enabled = !state.isLoading, onClick = { showImport = true }) {
                    Text("导入书源", color = if (state.isLoading) LocalContentColor.current else MaterialTheme.colorScheme.onSurface)
                }
                Box {
                    IconButton(enabled = !state.isLoading, onClick = { showMenu = true },
                        modifier = Modifier.semantics { contentDescription = "管理" }) {
                        Text("···", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    }
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        DropdownMenuItem(text = { Text("新建书源") }, onClick = {
                            showMenu = false
                            editorOriginalUrl = null
                            editorDefinition = BookSourceEditor.empty().definition()
                        })
                        DropdownMenuItem(text = { Text("删除废弃书源") }, onClick = {
                            showMenu = false
                            showCleanup = true
                        })
                        if (editable != null) {
                            DropdownMenuItem(text = { Text("编辑当前书源") }, onClick = {
                                showMenu = false
                                viewModel.loadSourceDraft(editable.bookSourceUrl) {
                                    editorOriginalUrl = editable.bookSourceUrl
                                    editorDefinition = it.definition()
                                }
                            })
                            DropdownMenuItem(text = { Text("移除当前书源") }, onClick = {
                                showMenu = false
                                removeUrl = editable.bookSourceUrl
                            })
                        }
                    }
                }
            },
        )
    }) { padding ->
        val colors = MaterialTheme.colorScheme
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(
                modifier = Modifier.fillMaxSize(), state = sourceList,
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                state.message?.let { message -> item { Text(message) } }
                if (state.sources.isEmpty() && !state.isLoading) item { Text("还没有书源，导入后即可按分类找书。") }
                items(state.sources, key = { it.bookSourceUrl }) { item ->
                    val expanded = expandedUrl == item.bookSourceUrl
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = colors.surface,
                        border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant)) {
                        Column {
                            Row(Modifier.fillMaxWidth().background(if (expanded) colors.secondaryContainer else colors.surfaceVariant)
                                .semantics { stateDescription = if (expanded) "已展开" else "已收起" }.clickable {
                                expandedUrl = if (expanded) null else item.bookSourceUrl
                            }.heightIn(min = 56.dp).padding(start = 5.dp, end = 14.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                val art = if (expanded) 0 else 1
                                Box(Modifier.size(47.dp, 54.dp)) { SourceBotany(art, Modifier.fillMaxSize()) }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(item.bookSourceName, style = MaterialTheme.typography.titleMedium,
                                        fontFamily = readerHeading, fontWeight = FontWeight.Bold)
                                    if (!item.enabled) Text("已停用", style = MaterialTheme.typography.labelMedium)
                                    else item.bookSourceGroup?.takeIf(String::isNotBlank)?.let {
                                        Text(it, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                                Text(if (expanded) "⌃" else "⌄", style = MaterialTheme.typography.titleLarge)
                            }
                            if (expanded) {
                                val options = remember(item) { state.categoryOptions(item) }
                                options.notice?.let {
                                    Text(it, Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                                        style = MaterialTheme.typography.bodySmall)
                                }
                                FlowRow(Modifier.padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    options.categories.forEach { category ->
                                        if (category.url.isBlank()) Text(category.title, Modifier.fillMaxWidth().padding(top = 8.dp),
                                            style = MaterialTheme.typography.labelLarge)
                                        else FilterChip(
                                            selected = false,
                                            onClick = {
                                                viewModel.exploreFrom(item.bookSourceUrl, category)
                                            },
                                            enabled = !state.isLoading,
                                            shape = CircleShape,
                                            colors = FilterChipDefaults.filterChipColors(
                                                selectedContainerColor = colors.primary,
                                                selectedLabelColor = colors.onPrimary,
                                            ),
                                            label = { Text(category.title) },
                                        )
                                    }
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                        }
                    }
                }
            }
        }
    }
    editorDefinition?.let { definition ->
        BookSourceEditorDialog(definition, editorOriginalUrl, viewModel) { editorDefinition = null }
    }
    if (showImport) SourceImportDialog(viewModel, onDismiss = { showImport = false })
    removeUrl?.let { url ->
        AlertDialog(
            onDismissRequest = { removeUrl = null }, title = { Text("移除当前书源？") },
            text = { Text("已缓存的章节仍可阅读。") },
            confirmButton = { TextButton(onClick = {
                removeUrl = null
                viewModel.deleteSources(listOf(url))
            }) { Text("移除") } },
            dismissButton = { TextButton(onClick = { removeUrl = null }) { Text("取消") } },
        )
    }
    if (showCleanup) ObsoleteSourceDialog(state.obsoleteSources, onDismiss = { showCleanup = false }) { urls ->
        showCleanup = false
        viewModel.deleteSources(urls)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DiscoveryTopBar(title: String, onBack: () -> Unit) {
    CenterAlignedTopAppBar(
        title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis,
            fontFamily = readerHeading, fontWeight = FontWeight.Bold) },
        navigationIcon = {
            IconButton(onClick = onBack, modifier = Modifier.semantics { contentDescription = "返回" }) {
                Text("←", style = MaterialTheme.typography.headlineSmall)
            }
        },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscoveryDetailsPage(
    book: SourceBook, sourceName: String?, state: SourceBrowserUiState,
    viewModel: SourceBrowserViewModel, onOpenBook: (Book) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Scaffold(
        topBar = { DiscoveryTopBar("书籍详情", viewModel::closeBookDetails) },
        bottomBar = {
            Surface(color = colors.surface, tonalElevation = 2.dp) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = viewModel::addSelectedBook, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        enabled = !state.isHandlingBookAction && !state.bookOnShelf) {
                        Text(if (state.bookOnShelf) "已在书架" else "加入书架")
                    }
                    Button(onClick = { viewModel.readSelectedBook(onOpenBook) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        enabled = !state.isHandlingBookAction) { Text("阅读") }
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.isHandlingBookAction) LinearProgressIndicator(Modifier.fillMaxWidth())
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)) {
                Surface(color = colors.surfaceVariant, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        IllustratedBookCover(book.name, book.coverUrl, Modifier.width(92.dp).height(126.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            sourceName?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = colors.tertiary) }
                            Text(book.name, style = MaterialTheme.typography.headlineSmall, fontFamily = readerHeading, fontWeight = FontWeight.Bold)
                            if (book.author.isNotBlank()) Text(book.author, color = colors.onSurfaceVariant)
                        }
                    }
                }
                if (book.tags.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    book.tags.forEach { tag ->
                        Surface(shape = CircleShape, color = colors.secondaryContainer) {
                            Text(tag, Modifier.padding(horizontal = 11.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                if (book.latestChapter.isNotBlank()) Text("最新章节 · ${book.latestChapter}", color = colors.tertiary,
                    style = MaterialTheme.typography.bodyMedium)
                Divider(color = colors.outlineVariant)
                Text("简介", style = MaterialTheme.typography.titleMedium, fontFamily = readerHeading, fontWeight = FontWeight.Bold)
                Text(book.intro.ifBlank { if (state.isLoadingDetails) "正在读取书籍信息…" else "暂无简介" },
                    style = MaterialTheme.typography.bodyLarge, color = colors.onSurfaceVariant)
                state.detailMessage?.let { Text(it, color = colors.tertiary, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

@Composable
private fun ObsoleteSourceDialog(sources: List<LegadoBookSource>, onDismiss: () -> Unit, onDelete: (List<String>) -> Unit) {
    var selected by remember { mutableStateOf(emptySet<String>()) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("删除废弃书源") },
        text = {
            Column {
                if (sources.isEmpty()) Text("没有已停用或标记失效的书源。")
                else {
                    Text("请选择要删除的书源。已缓存的章节仍可阅读。")
                    TextButton(onClick = {
                        selected = if (selected.size == sources.size) emptySet() else sources.map { it.bookSourceUrl }.toSet()
                    }) { Text(if (selected.size == sources.size) "取消全选" else "全选") }
                    LazyColumn(Modifier.heightIn(max = 340.dp)) {
                        items(sources, key = { it.bookSourceUrl }) { source ->
                            val url = source.bookSourceUrl
                            val checked = url in selected
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable {
                                selected = if (checked) selected - url else selected + url
                            }, verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp))
                                Text(source.bookSourceName, Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = selected.isNotEmpty(), onClick = { onDelete(selected.toList()) }) {
            Text("删除所选（${selected.size}）")
        } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscoveryBook(book: SourceBook, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column {
        Row(Modifier.fillMaxWidth().clickable(onClickLabel = "查看书籍详情", onClick = onClick)
            .padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            IllustratedBookCover(book.name, book.coverUrl, Modifier.size(84.dp, 109.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(book.name, style = MaterialTheme.typography.titleMedium, fontFamily = readerHeading,
                    fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (book.author.isNotBlank()) Text(book.author, style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (book.intro.isNotBlank()) Text(book.intro, style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (book.tags.isNotEmpty()) FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    book.tags.forEach { tag ->
                        Surface(shape = CircleShape, color = colors.surfaceVariant) {
                            Text(tag, Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelSmall, color = colors.tertiary)
                        }
                    }
                }
            }
        }
        Divider(Modifier.padding(top = 4.dp), color = colors.outlineVariant)
    }
}

@Composable
private fun SourceImportDialog(viewModel: SourceBrowserViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit(input: String) {
        working = true
        error = null
        viewModel.importSources(input) { failure ->
            working = false
            if (failure == null) {
                onDismiss()
            } else error = failure
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            working = true
            try {
                val json = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                        ?: error("无法读取书源文件")
                }
                submit(json)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                working = false
                error = failure.message ?: "无法读取书源文件"
            }
        }
    }
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() }, title = { Text("导入书源") },
        text = {
            Column {
                OutlinedTextField(
                    value = input, onValueChange = { input = it; error = null }, modifier = Modifier.fillMaxWidth(),
                    label = { Text("书源网址或 JSON") }, maxLines = 3, enabled = !working,
                    keyboardOptions = KeyboardOptions(autoCorrect = false, keyboardType = KeyboardType.Uri),
                    trailingIcon = if (input.isNotEmpty()) {
                        { TextButton(enabled = !working, onClick = { input = ""; error = null }) { Text("清空") } }
                    } else null,
                )
                TextButton(enabled = !working, onClick = {
                    filePicker.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                }) { Text("从文件导入") }
                if (input.isBlank()) TextButton(enabled = !working, onClick = { input = SourceImportDefaults.url }) {
                    Text("填入推荐地址")
                }
                if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, maxLines = 5, overflow = TextOverflow.Ellipsis) }
            }
        },
        confirmButton = { TextButton(enabled = input.isNotBlank() && !working, onClick = { submit(input) }) { Text("导入") } },
        dismissButton = { TextButton(enabled = !working, onClick = onDismiss) { Text("取消") } },
    )
}
