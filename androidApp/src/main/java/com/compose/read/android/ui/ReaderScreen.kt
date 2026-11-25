package com.compose.read.android.ui

import android.content.Context
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.compose.read.data.BookRepository
import com.compose.read.model.Book
import com.compose.read.model.BookSource
import com.compose.read.model.Chapter
import com.compose.read.ui.ReaderViewModel
import com.compose.read.ui.SourceSwitchViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    repository: BookRepository,
    book: Book,
    progressScope: CoroutineScope,
    darkMode: Boolean,
    onDarkModeChange: (Boolean) -> Unit,
    onBack: () -> Unit,
    onSourceSwitched: (Book) -> Unit,
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("reader_layout", Context.MODE_PRIVATE) }
    val scope = rememberCoroutineScope()
    val viewModel = remember(book.id, repository) { ReaderViewModel(repository, book, scope, progressScope) }
    val state by viewModel.uiState.collectAsState()
    var showCatalog by rememberSaveable { mutableStateOf(false) }
    var showSourceSwitch by remember { mutableStateOf(false) }
    var settingsOpen by remember { mutableStateOf(false) }
    var controlsVisible by remember(book.id) { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var settings by remember { mutableStateOf(prefs.getString("settings", null) ?: "{}") }
    val settingValues = remember(settings) { runCatching { JSONObject(settings) }.getOrDefault(JSONObject()) }
    val actualDark = when (settingValues.optString("appearance")) {
        "light" -> false
        "dark" -> true
        else -> darkMode
    }
    LaunchedEffect(actualDark) { onDarkModeChange(actualDark) }
    val palette = settingValues.optJSONObject(if (actualDark) "dark" else "light")
    val paper = readerColor(palette?.optString("background"), if (actualDark) 0xff202b24 else 0xfff8f4e9)
    val ink = readerColor(palette?.optString("ink"), if (actualDark) 0xfff2e8d5 else 0xff25322c)
    val controlsInk = if (paper.luminance() < .26) Color(0xfff2e8d5) else Color(0xff25322c)
    val positionKey = "position_" + book.id
    val fontScale = LocalDensity.current.fontScale
    var targetChapter by rememberSaveable(book.id) { mutableStateOf("") }
    var targetAnchor by rememberSaveable(book.id) { mutableIntStateOf(0) }
    fun jump(index: Int, anchor: Int) {
        val chapter = state.chapters.getOrNull(index) ?: return
        if (state.isLoading || index == state.chapterIndex) return
        targetChapter = chapter.id
        targetAnchor = anchor
        viewModel.jumpToChapter(index)
    }
    fun closeSettings() { web?.evaluateJavascript("window.reader?.closeSettings()", null) }
    BackHandler(settingsOpen) { closeSettings() }

    Scaffold(
        containerColor = paper,
        contentColor = ink,
    ) { inner ->
        Box(Modifier.fillMaxSize().padding(inner)) {
            val chapter = state.chapter
            when {
                state.isLoading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                state.errorMessage != null -> Column(Modifier.align(Alignment.Center).padding(24.dp)) {
                    Text(state.errorMessage!!)
                    TextButton(onClick = viewModel::retry) { Text("重试") }
                }
                chapter == null -> Text("暂无章节", Modifier.align(Alignment.Center))
                else -> key(book.id) {
                    val initialAnchor = remember(chapter.id) {
                        when (chapter.id) {
                            targetChapter -> targetAnchor
                            prefs.getString(positionKey + ".chapter", null) -> prefs.getInt(positionKey + ".anchor", 0)
                            else -> 0
                        }
                    }
                    val document = remember(chapter.id, chapter.title, chapter.content, state.chapterIndex, state.chapterCount) {
                        chapterDocument(chapter, state.chapterIndex, state.chapterCount)
                            .put("anchor", initialAnchor).toString()
                    }
                    val environment = remember(darkMode, fontScale, settings) {
                        JSONObject().put("dark", darkMode).put("scale", fontScale.toDouble()).put("settings", settingValues).toString()
                    }
                    ReaderPage(document, environment, controlsVisible, onWeb = { web = it; if (it == null) settingsOpen = false }) { message ->
                        val current = viewModel.currentState()
                        val currentId = current.chapter?.id ?: return@ReaderPage
                        if (current.isLoading || current.errorMessage != null ||
                            message.optString("chapter") != currentId) return@ReaderPage
                        when (message.optString("type")) {
                            "chapter" -> jump(current.chapterIndex + message.optInt("direction"), if (message.optBoolean("fromEnd")) -1 else 0)
                            "prepare" -> {
                                val direction = message.optInt("direction")
                                val request = message.optInt("request")
                                val page = web ?: return@ReaderPage
                                viewModel.prepareAdjacent(currentId, direction) { loaded, error ->
                                    if (page !== web) return@prepareAdjacent
                                    val reply = JSONObject().put("request", request)
                                        .put("error", error ?: JSONObject.NULL)
                                        .put("document", loaded?.let {
                                            chapterDocument(it, current.chapterIndex + direction, current.chapterCount)
                                        } ?: JSONObject.NULL)
                                    page.evaluateJavascript("window.reader.setAdjacent($reply)", null)
                                }
                            }
                            "visible" -> viewModel.showPreparedChapter(currentId, message.optString("to"))
                            "position" -> {
                                val offset = message.optInt("anchor").coerceAtLeast(0)
                                prefs.edit().putString(positionKey + ".chapter", currentId).putInt(positionKey + ".anchor", offset).apply()
                                if (targetChapter == currentId) targetAnchor = offset
                            }
                            "save" -> message.optJSONObject("settings")?.let {
                                settings = it.toString()
                                prefs.edit().putString("settings", settings).apply()
                            }
                            "settings" -> settingsOpen = message.optBoolean("open")
                            "controls" -> controlsVisible = message.optBoolean("visible")
                        }
                    }
                }
            }
            if (controlsVisible || state.errorMessage != null || (!state.isLoading && chapter == null)) {
                TopAppBar(
                    modifier = Modifier.align(Alignment.TopCenter).height(52.dp),
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    title = { Text(book.title, fontFamily = readerHeading, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { TextButton(enabled = !settingsOpen, onClick = onBack) { Text("返回", color = controlsInk) } },
                    actions = {
                        TextButton(enabled = !settingsOpen && state.chapters.isNotEmpty(), onClick = { showCatalog = true }) { Text("目录", color = controlsInk) }
                        if (book.source == BookSource.ONLINE) {
                            TextButton(enabled = !settingsOpen && !state.isLoading, onClick = { showSourceSwitch = true }) { Text("换源", color = controlsInk) }
                        }
                        TextButton(enabled = !settingsOpen && web != null, onClick = { web?.evaluateJavascript("window.reader?.openSettings()", null) }) { Text("排版", color = controlsInk) }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = paper, titleContentColor = controlsInk),
                )
            }
        }
    }
    if (showCatalog) ReaderCatalog(state, { showCatalog = false }) { index ->
        jump(index, 0)
        showCatalog = false
    }
    if (showSourceSwitch) SourceSwitchDialog(repository, book, state.chapter, onDismiss = { showSourceSwitch = false }) {
        showSourceSwitch = false
        onSourceSwitched(it)
    }
}

@Composable
private fun SourceSwitchDialog(repository: BookRepository, book: Book, chapter: Chapter?, onDismiss: () -> Unit, onSwitch: (Book) -> Unit) {
    val scope = rememberCoroutineScope()
    val model = remember(repository, book.id) { SourceSwitchViewModel(repository, book, scope) }
    val state by model.uiState.collectAsState()
    LaunchedEffect(model) { model.findSources() }
    DisposableEffect(model) { onDispose { model.close() } }
    AlertDialog(
        onDismissRequest = { if (!state.switching) onDismiss() },
        title = { Text("更换书源") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.currentSourceName.isNotBlank()) Text("当前书源：${state.currentSourceName}")
                if (state.isSearching || state.switching) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(if (state.switching) "正在加载所选书源" else "正在查找同一本书（${state.checked}/${state.total}）")
                }
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (state.matches.isEmpty() && !state.isSearching && state.error == null) Text("没有找到可切换的书源")
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(state.matches, key = { it.book.sourceUrl }) { match ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(match.sourceName)
                                Text(listOf(match.book.name, match.book.author).filter(String::isNotBlank).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            TextButton(enabled = !state.switching, onClick = { model.select(match, chapter, onSwitch) }) { Text("切换") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = !state.switching, onClick = onDismiss) { Text("关闭") } },
        dismissButton = {
            if (!state.isSearching && !state.switching) TextButton(onClick = model::findSources) { Text("重新查找") }
        },
    )
}

private fun chapterDocument(chapter: Chapter, index: Int, total: Int): JSONObject =
    JSONObject().put("id", chapter.id).put("title", chapter.title).put("text", chapter.content)
        .put("index", index).put("total", total).put("previous", index > 0).put("next", index + 1 < total)

private fun readerColor(value: String?, fallback: Long): Color =
    value?.let { runCatching { Color(android.graphics.Color.parseColor(it)) }.getOrNull() } ?: Color(fallback)

private class ReaderMessages(val dispatch: (String) -> Unit) {
    @JavascriptInterface fun event(message: String) = dispatch(message)
}

@Suppress("SetJavaScriptEnabled")
@Composable
private fun ReaderPage(
    document: String,
    environment: String,
    controlsVisible: Boolean,
    onWeb: (WebView?) -> Unit,
    onEvent: (JSONObject) -> Unit,
) {
    val context = LocalContext.current
    val action by rememberUpdatedState(onEvent)
    val reportWeb by rememberUpdatedState(onWeb)
    var ready by remember { mutableStateOf(false) }
    val browser = remember(context) {
        WebView(context).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            settings.textZoom = 100
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.blockNetworkLoads = true
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun onPageFinished(view: WebView, url: String) { ready = true }
            }
            addJavascriptInterface(ReaderMessages { raw ->
                post { runCatching { JSONObject(raw) }.getOrNull()?.let { action(it) } }
            }, "ReaderNative")
            loadUrl("file:///android_asset/index.html")
        }
    }
    DisposableEffect(browser) {
        reportWeb(browser)
        onDispose {
            reportWeb(null)
            browser.removeJavascriptInterface("ReaderNative")
            browser.destroy()
        }
    }
    LaunchedEffect(ready, browser, environment) {
        if (ready) browser.evaluateJavascript("window.reader.setEnvironment($environment)", null)
    }
    LaunchedEffect(ready, browser, document) {
        if (ready) browser.evaluateJavascript("window.reader.setChapter($document)", null)
    }
    LaunchedEffect(ready, browser, controlsVisible) {
        if (ready) browser.evaluateJavascript("window.reader.setControls($controlsVisible)", null)
    }
    AndroidView(factory = { browser }, modifier = Modifier.fillMaxSize())
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReaderCatalog(
    state: com.compose.read.ui.ReaderUiState,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val list = rememberLazyListState(initialFirstVisibleItemIndex = state.chapterIndex.coerceIn(0, (state.chapters.size - 1).coerceAtLeast(0)))
    val scope = rememberCoroutineScope()
    var jumpJob by remember { mutableStateOf<Job?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Text(
            text = "目录",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        Box(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
            LazyColumn(modifier = Modifier.fillMaxWidth().height(400.dp).padding(end = 36.dp), state = list) {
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
            if (state.chapters.size > 1) {
                val last = state.chapters.lastIndex
                val visibleIndex = list.firstVisibleItemIndex.coerceAtMost(last)
                val track = MaterialTheme.colorScheme.outlineVariant
                val thumb = MaterialTheme.colorScheme.primary
                fun seek(index: Int) {
                    jumpJob?.cancel()
                    jumpJob = scope.launch { list.scrollToItem(index.coerceIn(0, last)) }
                }
                Canvas(Modifier.align(Alignment.CenterEnd).width(36.dp).fillMaxHeight()
                    .semantics {
                        contentDescription = "目录滚动条"
                        progressBarRangeInfo = ProgressBarRangeInfo(visibleIndex.toFloat(), 0f..last.toFloat())
                        setProgress { seek(it.roundToInt()); true }
                    }.pointerInput(last) {
                        val inset = 16.dp.toPx()
                        awaitEachGesture {
                            var pointer = awaitFirstDown(pass = PointerEventPass.Initial)
                            do {
                                val fraction = ((pointer.position.y - inset) / (size.height - 2 * inset).coerceAtLeast(1f)).coerceIn(0f, 1f)
                                seek((fraction * last).roundToInt())
                                pointer.consume()
                                if (!pointer.pressed) break
                                pointer = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == pointer.id } ?: break
                            } while (true)
                        }
                    }) {
                    val x = size.width / 2f
                    val inset = 16.dp.toPx()
                    val y = inset + (size.height - inset * 2) * visibleIndex / last
                    drawLine(track, Offset(x, inset), Offset(x, size.height - inset), 3.dp.toPx(), StrokeCap.Round)
                    drawLine(thumb, Offset(x, y - 9.dp.toPx()), Offset(x, y + 9.dp.toPx()), 6.dp.toPx(), StrokeCap.Round)
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
