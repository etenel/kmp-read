package com.compose.read.android

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.compose.read.data.BookRepository
import com.compose.read.data.OfflineFirstBookRepository
import com.compose.read.db.createDatabaseDriver
import com.compose.read.db.initDatabase
import com.compose.read.imports.TxtBookParser
import com.compose.read.model.Book
import com.compose.read.network.BookApi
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
        setContent {
            MyApplicationTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ReadApp()
                }
            }
        }
    }
}

/**
 * 应用入口：管理书架 <-> 阅读页的简单状态导航。
 */
@Composable
fun ReadApp() {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val repository: BookRepository = remember {
        OfflineFirstBookRepository(api = BookApi(), driver = createDatabaseDriver())
    }
    var selectedBook by remember { mutableStateOf<Book?>(null) }
    // 阅读页夜间模式状态提升至此，与系统栏图标颜色联动。
    var readerDarkMode by rememberSaveable { mutableStateOf(false) }

    // 阅读页开启夜间模式时，状态栏/导航栏图标切换为浅色，保证在深色背景上可读；
    // ReadApp 是 MyApplicationTheme 的子组合，本 SideEffect 晚于主题中的基础设置执行。
    val inReader = selectedBook != null
    val lightSystemBars = !inReader || !readerDarkMode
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
    val addLocalBookLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                importLocalBook(context, repository, uri)
            }
        }
    }

    val currentBook = selectedBook
    if (currentBook == null) {
        BookshelfScreen(
            viewModel = remember { BookshelfViewModel(repository, scope) },
            onBookClick = { selectedBook = it },
            onAddLocalBook = { addLocalBookLauncher.launch(arrayOf("text/plain")) },
        )
    } else {
        ReaderScreen(
            repository = repository,
            book = currentBook,
            darkMode = readerDarkMode,
            onDarkModeChange = { readerDarkMode = it },
            onBack = { selectedBook = null },
        )
    }
}

/**
 * 读取 [uri] 对应的 txt 文件，解析并写入本地书籍。
 */
private suspend fun importLocalBook(context: Context, repository: BookRepository, uri: Uri) {
    val content = context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
        ?: return
    val fileName = queryDisplayName(context, uri)
    val parsed = TxtBookParser().parse(content, fileName)
    repository.addLocalBook(parsed.book, parsed.chapters)
}

/**
 * 从 [uri] 解析显示文件名；失败时回退到路径最后一段。
 */
private fun queryDisplayName(context: Context, uri: Uri): String {
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "本地书籍"
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0) name = cursor.getString(index)
        }
    }
    // 去掉扩展名，作为书名与本地书 id。
    return name.substringBeforeLast('.').ifBlank { name }
}
