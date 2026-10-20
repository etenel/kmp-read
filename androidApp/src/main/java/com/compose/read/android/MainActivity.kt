package com.compose.read.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.compose.read.data.BookRepository
import com.compose.read.data.OfflineFirstBookRepository
import com.compose.read.db.createDatabaseDriver
import com.compose.read.db.initDatabase
import com.compose.read.model.Book
import com.compose.read.network.BookApi
import com.compose.read.android.ui.BookshelfScreen
import com.compose.read.android.ui.ReaderScreen
import com.compose.read.ui.BookshelfViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
    val repository: BookRepository = remember {
        OfflineFirstBookRepository(api = BookApi(), driver = createDatabaseDriver())
    }
    var selectedBook by remember { mutableStateOf<Book?>(null) }

    val currentBook = selectedBook
    if (currentBook == null) {
        BookshelfScreen(
            viewModel = remember { BookshelfViewModel(repository, scope) },
            onBookClick = { selectedBook = it },
        )
    } else {
        ReaderScreen(
            repository = repository,
            book = currentBook,
            onBack = { selectedBook = null },
        )
    }
}
