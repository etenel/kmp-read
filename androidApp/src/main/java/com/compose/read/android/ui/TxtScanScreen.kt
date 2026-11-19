package com.compose.read.android.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.compose.read.android.TxtDocument
import com.compose.read.android.importTxtDocument
import com.compose.read.android.scanTxtDirectory
import com.compose.read.data.BookRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TxtScanScreen(repository: BookRepository, onBack: () -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf(emptyList<TxtDocument>()) }
    var selected by remember { mutableStateOf(emptySet<TxtDocument>()) }
    var status by remember { mutableStateOf("") }
    var errors by remember { mutableStateOf(emptyList<String>()) }
    var work by remember { mutableStateOf<Job?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) work = scope.launch {
            files = emptyList()
            selected = emptySet()
            errors = emptyList()
            status = "正在扫描…"
            try {
                val result = scanTxtDirectory(resolver, tree)
                files = result.files
                selected = files.toSet()
                errors = result.errors
                status = if (files.isEmpty()) "未找到 TXT 文件" else "找到 ${files.size} 个 TXT 文件"
            } catch (e: CancellationException) { status = "已取消扫描"; throw e }
            catch (e: Exception) { status = e.message ?: "无法读取目录" }
            finally { work = null }
        }
    }
    fun importSelected() {
        val batch = files.filter { it in selected }
        work = scope.launch {
            var added = 0
            var skipped = 0
            var failures = 0
            try {
                for ((index, file) in batch.withIndex()) {
                    status = "正在导入 ${index + 1}/${batch.size}"
                    try {
                        if (importTxtDocument(resolver, repository, file.uri, file.name)) added++ else skipped++
                        selected -= file
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { failures++; errors += "${file.path}：${e.message ?: "导入失败"}" }
                }
                status = "已导入 $added，已跳过 $skipped，失败 $failures"
            } catch (e: CancellationException) { status = "已取消，已导入 $added，已跳过 $skipped"; throw e }
            finally { work = null }
        }
    }

    BackHandler(onBack = onBack)
    Scaffold(topBar = {
        TopAppBar(title = { Text("扫描 TXT") }, navigationIcon = { TextButton(onClick = onBack) { Text("返回") } })
    }) { inset ->
        Column(Modifier.fillMaxSize().padding(inset).padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = { picker.launch(null) }, enabled = work == null) { Text("选择文件夹") }
                if (work != null) TextButton(onClick = { work?.cancel() }) { Text("取消") }
            }
            if (status.isNotEmpty()) Text(status, Modifier.padding(vertical = 8.dp))
            if (files.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = work == null, onClick = {
                        selected = if (selected.size == files.size) emptySet() else files.toSet()
                    }) { Text(if (selected.size == files.size) "全不选" else "全选") }
                    Button(onClick = ::importSelected, enabled = selected.isNotEmpty() && work == null) {
                        Text("导入所选（${selected.size}）")
                    }
                }
            }
            LazyColumn {
                items(errors) { Text(it, color = MaterialTheme.colorScheme.error) }
                items(files, key = { it.uri.toString() }) { file ->
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = work == null) {
                            selected = if (file in selected) selected - file else selected + file
                        }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = file in selected, onCheckedChange = null)
                        Text(file.path, Modifier.padding(start = 12.dp))
                    }
                }
            }
        }
    }
}
