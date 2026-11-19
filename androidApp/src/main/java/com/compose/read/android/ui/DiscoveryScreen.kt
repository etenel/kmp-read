package com.compose.read.android.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.compose.read.model.Book
import com.compose.read.source.BookSourceEditor
import com.compose.read.source.LegadoBookSource
import com.compose.read.source.SourceBook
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
    var showPicker by rememberSaveable { mutableStateOf(false) }
    var editorDefinition by rememberSaveable { mutableStateOf<String?>(null) }
    var editorOriginalUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var removeUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var showCleanup by rememberSaveable { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    val source = state.sources.firstOrNull { it.bookSourceUrl == state.selectedSourceUrl }
    val editable = state.sources.firstOrNull { it.bookSourceUrl == expandedUrl } ?: source
    val results = state.selectedCategory
    val sourceList = rememberLazyListState()
    fun back() {
        when {
            showPicker && results != null -> showPicker = false
            results != null -> viewModel.backToCategories()
            else -> onBack()
        }
    }
    BackHandler(enabled = results != null, onBack = ::back)

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("发现") },
            navigationIcon = { TextButton(onClick = ::back) { Text("返回") } },
            actions = {
                TextButton(enabled = !state.isLoading, onClick = { showImport = true }) { Text("导入书源") }
                Box {
                    TextButton(enabled = !state.isLoading, onClick = { showMenu = true }) { Text("管理") }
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
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.isLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (results == null || showPicker) {
                LazyColumn(
                    Modifier.weight(if (results == null) 1f else .46f),
                    state = sourceList,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (results == null) state.message?.let { message -> item { Text(message) } }
                    if (state.sources.isEmpty() && !state.isLoading) item { Text("还没有书源，导入后即可按分类找书。") }
                    items(state.sources, key = { it.bookSourceUrl }) { item ->
                        val expanded = expandedUrl == item.bookSourceUrl
                        Card(Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth().clickable {
                                expandedUrl = if (expanded) null else item.bookSourceUrl
                            }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Text(item.bookSourceName, style = MaterialTheme.typography.titleMedium)
                                    if (!item.enabled) Text("已停用", style = MaterialTheme.typography.labelMedium)
                                    else item.bookSourceGroup?.takeIf(String::isNotBlank)?.let {
                                        Text(it, style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                                Text(if (expanded) "收起" else "展开", color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelMedium)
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
                                            selected = source?.bookSourceUrl == item.bookSourceUrl && results == category,
                                            onClick = {
                                                showPicker = false
                                                viewModel.exploreFrom(item.bookSourceUrl, category)
                                            },
                                            enabled = !state.isLoading,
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
            if (results != null) {
                androidx.compose.material3.Divider()
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(listOfNotNull(source?.bookSourceName, results.title).joinToString(" · "),
                        Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TextButton(onClick = { showPicker = !showPicker }) {
                        Text(if (showPicker) "收起书源" else "切换书源或分类")
                    }
                }
                key(state.selectedSourceUrl, results) {
                    LazyColumn(Modifier.weight(if (showPicker) .54f else 1f), contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        state.message?.let { message -> item { Text(message, style = MaterialTheme.typography.bodySmall) } }
                        items(state.books, key = { it.bookUrl }) { book ->
                            DiscoveryBook(book, enabled = !state.isLoading) { viewModel.addBook(book, onOpenBook) }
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

@Composable
private fun DiscoveryBook(book: SourceBook, enabled: Boolean, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(enabled = enabled, onClickLabel = "加入书架并阅读", onClick = onClick)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(book.name, style = MaterialTheme.typography.titleMedium)
            if (book.author.isNotBlank()) Text(book.author, style = MaterialTheme.typography.bodySmall)
            if (book.tags.isNotEmpty()) {
                Text(book.tags.joinToString(" · "), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (book.intro.isNotBlank()) {
                Text(book.intro, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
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
