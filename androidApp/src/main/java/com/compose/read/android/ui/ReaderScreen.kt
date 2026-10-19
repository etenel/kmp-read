package com.compose.read.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.compose.read.data.BookRepository
import com.compose.read.model.Book
import com.compose.read.ui.ReaderUiState
import com.compose.read.ui.ReaderViewModel

/**
 * 阅读页面：展示章节正文，支持上一章/下一章与返回。
 * @param repository 数据源
 * @param book 要阅读的书
 * @param onBack 返回书架
 */
@Composable
fun ReaderScreen(
    repository: BookRepository,
    book: Book,
    onBack: () -> Unit,
) {
    var state by remember { mutableStateOf<ReaderUiState?>(null) }
    val viewModel = remember(book.id) {
        ReaderViewModel(repository, book.id) { state = it }
    }

    val current = state ?: viewModel.currentState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(current.book?.title ?: "") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Text("‹", fontSize = 32.sp)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                ),
            )
        },
        bottomBar = {
            if (!current.isLoading) {
                ReaderControls(
                    hasPrevious = current.hasPrevious,
                    hasNext = current.hasNext,
                    chapterLabel = "${current.chapterIndex + 1}/${current.chapterCount}",
                    onPrevious = { viewModel.previous() },
                    onNext = { viewModel.next() },
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            when {
                current.isLoading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                else -> ReaderContent(
                    title = current.chapter!!.title,
                    content = current.chapter!!.content,
                )
            }
        }
    }
}

@Composable
private fun ReaderContent(title: String, content: String) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = content,
            style = MaterialTheme.typography.bodyLarge,
            lineHeight = 28.sp,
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
            .padding(horizontal = 16.dp, vertical = 12.dp),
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
