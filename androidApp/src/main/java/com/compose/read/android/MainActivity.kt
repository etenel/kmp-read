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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.compose.read.data.InMemoryBookRepository
import com.compose.read.model.Book
import com.compose.read.android.ui.BookshelfScreen
import com.compose.read.android.ui.ReaderScreen
import com.compose.read.ui.BookshelfViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
    val repository = remember { InMemoryBookRepository() }
    var selectedBook by remember { mutableStateOf<Book?>(null) }

    val currentBook = selectedBook
    if (currentBook == null) {
        BookshelfScreen(
            viewModel = remember { BookshelfViewModel(repository) },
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

@Preview
@Composable
fun DefaultPreview() {
    MyApplicationTheme {
        BookshelfScreen(
            viewModel = BookshelfViewModel(InMemoryBookRepository()),
            onBookClick = {},
        )
    }
}
