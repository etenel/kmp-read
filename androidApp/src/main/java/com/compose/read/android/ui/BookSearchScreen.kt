package com.compose.read.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.compose.read.model.Book
import com.compose.read.source.SourceBook
import com.compose.read.ui.BookSearchViewModel
import com.compose.read.ui.SourceBrowserViewModel

@Composable
internal fun BookSearchScreen(
    searchModel: BookSearchViewModel,
    browser: SourceBrowserViewModel,
    onBack: () -> Unit,
    onOpenBook: (Book) -> Unit,
) {
    val state by searchModel.uiState.collectAsState()
    val details by browser.uiState.collectAsState()
    var input by rememberSaveable { mutableStateOf(state.query) }
    var submitted by rememberSaveable { mutableStateOf(state.query) }
    val list = key(state.query) { rememberLazyListState() }
    val focus = LocalFocusManager.current

    LaunchedEffect(searchModel) {
        if (searchModel.uiState.value.query.isEmpty() && submitted.isNotBlank()) searchModel.search(submitted)
    }
    fun submit() {
        if (input.isBlank()) return
        focus.clearFocus()
        submitted = input.trim()
        searchModel.search(submitted)
    }

    val book = details.bookDetails
    if (book != null) {
        BackHandler { browser.closeBookDetails() }
        DiscoveryDetailsPage(book, details.sources.firstOrNull { it.bookSourceUrl == book.sourceUrl }?.bookSourceName,
            details, browser, onOpenBook)
        return
    }
    val colors = MaterialTheme.colorScheme
    Scaffold(topBar = { DiscoveryTopBar("搜索书籍", onBack) }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 680.dp).fillMaxSize().padding(horizontal = 20.dp)) {
                OutlinedTextField(
                    value = input, onValueChange = { input = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    shape = RoundedCornerShape(20.dp),
                    placeholder = { Text("书名或作者") },
                    trailingIcon = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Divider(Modifier.width(1.dp).height(16.dp), color = colors.outlineVariant)
                            IconButton(onClick = ::submit, enabled = input.isNotBlank(),
                                colors = IconButtonDefaults.iconButtonColors(contentColor = colors.primary)) {
                                Icon(Icons.Filled.Search, contentDescription = "搜索", modifier = Modifier.size(20.dp))
                            }
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedContainerColor = colors.surfaceVariant, focusedContainerColor = colors.surface,
                        unfocusedBorderColor = colors.outlineVariant, focusedBorderColor = colors.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                )
                if (state.searching || state.groups.isNotEmpty()) {
                    state.status?.let { message ->
                        Text(message, Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant)
                    }
                    if (state.searching) {
                        if (state.total > 0) LinearProgressIndicator(progress = state.checked.toFloat() / state.total,
                            modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
                if (state.groups.isEmpty() && !state.searching) {
                    Column(Modifier.fillMaxWidth().weight(1f).padding(bottom = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        SourceBotany(0, Modifier.size(88.dp))
                        Text(state.status ?: "从已导入的书源中查找书籍", Modifier.padding(top = 12.dp),
                            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                            textAlign = TextAlign.Center)
                    }
                } else {
                    LazyColumn(state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
                        state.groups.forEach { group ->
                            item(key = "source:${group.sourceUrl}") {
                                Row(Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(group.sourceName, Modifier.weight(1f).semantics { heading() },
                                        color = colors.tertiary, style = MaterialTheme.typography.titleSmall)
                                    Text("${group.books.size} 本", color = colors.onSurfaceVariant,
                                        style = MaterialTheme.typography.labelMedium)
                                }
                            }
                            items(group.books, key = { "${group.sourceUrl.length}:${group.sourceUrl}${it.bookUrl}" }) { result ->
                                SearchResultRow(result) { browser.openBookDetails(result) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultRow(book: SourceBook, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(onClickLabel = "查看书籍详情", onClick = onClick)
        .padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        IllustratedBookCover(book.name, book.coverUrl, Modifier.size(62.dp, 84.dp).clearAndSetSemantics {}, compactTitle = true)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(book.name, style = MaterialTheme.typography.titleMedium, fontFamily = readerHeading,
                fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val byline = (listOf(book.author) + book.tags).filter(String::isNotBlank).joinToString(" · ")
            if (byline.isNotEmpty()) Text(byline, color = colors.tertiary, style = MaterialTheme.typography.bodySmall,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (book.intro.isNotBlank()) Text(book.intro, color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
    Divider(color = colors.outlineVariant)
}
