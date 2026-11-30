package com.compose.read.android

import android.app.Activity
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.luminance
import com.compose.read.android.ui.FoldAwareFrame
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.compose.read.data.BookRepository
import com.compose.read.data.OfflineFirstBookRepository
import com.compose.read.db.createDatabaseDriver
import com.compose.read.db.initDatabase
import com.compose.read.model.Book
import android.widget.Toast
import kotlinx.coroutines.CancellationException
import com.compose.read.android.ui.TxtScanScreen
import com.compose.read.android.ui.DiscoveryScreen
import com.compose.read.android.ui.LaunchScreen
import com.compose.read.ui.SourceBrowserViewModel
import androidx.activity.compose.BackHandler
import com.compose.read.android.ui.BookSearchScreen
import com.compose.read.ui.BookSearchViewModel
import com.compose.read.android.ui.BookshelfScreen
import com.compose.read.android.ui.ReaderScreen
import com.compose.read.ui.BookshelfViewModel
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 沉浸式状态栏：内容延伸到状态栏与导航栏后面；图标颜色在 MyApplicationTheme 中
        // 随深浅色运行时切换动态设置。
        enableEdgeToEdge()
        // 底部有 ReaderControls 操作栏，取消系统导航栏对比度遮罩，让内容颜色延伸到底部。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }
        // 初始化数据库驱动所需的应用上下文。
        initDatabase(applicationContext)
        com.compose.read.source.initSourceBrowser(this)
        setContent {
            MyApplicationTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    var launching by rememberSaveable { mutableStateOf(savedInstanceState == null) }
                    Box(Modifier.fillMaxSize()) {
                        ReadApp(launching = launching)
                        if (launching) LaunchScreen { launching = false }
                    }
                }
            }
        }
    }
}

/**
 * 应用入口：管理书架 <-> 阅读页的简单状态导航。
 */
@Composable
fun ReadApp(launching: Boolean = false) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val repository: BookRepository = remember {
        OfflineFirstBookRepository(driver = createDatabaseDriver())
    }
    var showDiscovery by rememberSaveable { mutableStateOf(false) }
    var showSearch by rememberSaveable { mutableStateOf(false) }
    val searchModel = remember(repository, scope) { BookSearchViewModel(repository, scope) }
    val discoveryState = rememberSaveableStateHolder()
    val libraryTools = remember { com.compose.read.ui.LibraryToolsViewModel(repository, scope) }
    var showLibraryTools by remember { mutableStateOf(false) }
    if (showLibraryTools) com.compose.read.android.ui.LibraryToolsDialog(libraryTools) { showLibraryTools = false }
    val bookshelfViewModel = remember(repository, scope) { BookshelfViewModel(repository, scope) }
    val sourceViewModel = remember { SourceBrowserViewModel(repository, scope) }
    val shelf by bookshelfViewModel.uiState.collectAsState()
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    var justOpened by remember { mutableStateOf<Book?>(null) }
    val appearance = LocalShelfAppearance.current
    fun open(book: Book) {
        appearance.markOpened(book.id)
        justOpened = book
        openId = book.id
    }
    val currentBook = justOpened?.takeIf { it.id == openId } ?: shelf.books.firstOrNull { it.id == openId }
    val appDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    var readerDark by remember(openId, appDark) { mutableStateOf(appDark) }
    val lightSystemBars = !launching && (if (currentBook == null) !appDark else !readerDark)
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = lightSystemBars
                isAppearanceLightNavigationBars = lightSystemBars
            }
        }
    }

    // 通过系统文件选择器挑选本地 txt 书籍并导入。
    var showTxtScan by rememberSaveable { mutableStateOf(false) }
    val addLocalBookLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val message = try {
                    if (importTxtDocument(context.contentResolver, repository, uri)) "已导入书架" else "书架中已有此文件"
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { e.message ?: "无法导入文件" }
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    fun closeSearch() {
        if (showSearch) {
            showSearch = false
            sourceViewModel.closeBookDetails()
            searchModel.close()
            discoveryState.removeState("search")
        }
    }
    BackHandler(enabled = currentBook != null || showDiscovery || showSearch) {
        if (currentBook != null) openId = null else if (showSearch) closeSearch() else showDiscovery = false
    }
    FoldAwareFrame(
        onShelf = { closeSearch(); openId = null; showTxtScan = false; showDiscovery = false },
        onDiscovery = { closeSearch(); openId = null; showTxtScan = false; showDiscovery = true },
    ) {
        if (showTxtScan) {
            TxtScanScreen(repository = repository, onBack = { showTxtScan = false })
        } else if (currentBook == null && showSearch) {
            discoveryState.SaveableStateProvider("search") {
                BookSearchScreen(searchModel, sourceViewModel, ::closeSearch, ::open)
            }
        } else if (currentBook == null && showDiscovery) {
            discoveryState.SaveableStateProvider("discovery") {
                DiscoveryScreen(
                    viewModel = sourceViewModel,
                    onBack = { showDiscovery = false },
                    onOpenBook = { if (showDiscovery) open(it) },
                )
            }
        } else if (currentBook == null) {
            BookshelfScreen(
                onSearch = { sourceViewModel.closeBookDetails(); showSearch = true },
                onLibraryTools = { showLibraryTools = true },
                viewModel = bookshelfViewModel,
                onBookClick = ::open,
                onDiscovery = { showDiscovery = true },
                onAddLocalBook = { addLocalBookLauncher.launch(arrayOf("text/plain", "application/epub+zip", "application/octet-stream")) },
                onScanLocalBooks = { showTxtScan = true },
            )
        } else key(currentBook.id) {
            ReaderScreen(
                repository = repository,
                book = currentBook,
                progressScope = scope,
                darkMode = appDark,
                onSystemBarsDarkChange = { readerDark = it },
                onBack = { openId = null },
                onSourceSwitched = ::open,
            )
        }
    }
}
