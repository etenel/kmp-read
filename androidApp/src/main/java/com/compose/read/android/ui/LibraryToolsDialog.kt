package com.compose.read.android.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.compose.read.ui.LibraryToolsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun LibraryToolsDialog(model: LibraryToolsViewModel, onDismiss: () -> Unit) {
    val state by model.uiState.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var backup by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }
    var clearId by remember { mutableStateOf<String?>(null) }
    var restore by remember { mutableStateOf<String?>(null) }
    var url by remember { mutableStateOf("") }; var user by remember { mutableStateOf("") }; var password by remember { mutableStateOf("") }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) scope.launch { try {
            withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(backup) } ?: error("无法写入文件") }
            notice = "备份已保存"
        } catch (e: Exception) { notice = e.message } finally { backup = "" } }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch { try {
            restore = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: error("无法读取文件") }
        } catch (e: Exception) { notice = e.message } }
    }
    LaunchedEffect(Unit) { model.reload() }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("下载、缓存与备份") }, text = {
        Column(Modifier.heightIn(max = 540.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(notice ?: state.message, style = MaterialTheme.typography.bodySmall)
            if (state.queued.isNotEmpty()) TextButton(onClick = { if (state.downloading) model.pause() else model.resume() }) { Text(if (state.downloading) "暂停下载" else "继续下载（${state.queued.size} 本）") }
            state.books.forEach { item ->
                Text(item.title, style = MaterialTheme.typography.titleSmall)
                Text("${item.cached}/${item.chapters} 章 · ${item.characters / 1024} 千字", style = MaterialTheme.typography.bodySmall)
                if (!item.local) Row {
                    TextButton(onClick = { if (item.bookId in state.queued) model.removeQueued(item.bookId) else model.enqueue(item.bookId) }) { Text(if (item.bookId in state.queued) "移出队列" else "下载全书") }
                    TextButton(enabled = item.bookId !in state.queued, onClick = { clearId = item.bookId }) { Text("清理正文") }
                }
            }
            Divider()
            Text("备份包含书籍、正文、书源和阅读记录。单独保存的登录信息和 Cookie 不导出。", style = MaterialTheme.typography.bodySmall)
            Row {
                TextButton(enabled = !state.busy, onClick = { model.export { backup = it; export.launch("kmpRead-backup.json") } }) { Text("导出备份") }
                TextButton(enabled = !state.busy, onClick = { picker.launch(arrayOf("application/json", "text/plain")) }) { Text("合并恢复") }
            }
            Text("WebDAV", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(url, { url = it }, label = { Text("HTTPS 备份文件完整地址") }, singleLine = true)
            OutlinedTextField(user, { user = it }, label = { Text("用户名") }, singleLine = true)
            OutlinedTextField(password, { password = it }, label = { Text("密码") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            TextButton(enabled = !state.busy && url.isNotBlank(), onClick = { model.upload(url, user, password) }) { Text("上传并更新远端备份") }
            TextButton(enabled = !state.busy && url.isNotBlank(), onClick = { model.download(url, user, password) }) { Text("从远端合并恢复") }
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("关闭") } })
    clearId?.let { id -> AlertDialog(onDismissRequest = { clearId = null }, title = { Text("清理已下载正文？") }, text = { Text("再次阅读时需要网络重新加载。目录和进度保留。") },
        confirmButton = { TextButton(onClick = { model.clear(id); clearId = null }) { Text("清理") } }, dismissButton = { TextButton(onClick = { clearId = null }) { Text("取消") } }) }
    restore?.let { json -> AlertDialog(onDismissRequest = { restore = null }, title = { Text("合并恢复备份？") }, text = { Text("添加备份里的书籍和书源。已有书籍与阅读进度保留。") },
        confirmButton = { TextButton(onClick = { model.restore(json); restore = null }) { Text("恢复") } }, dismissButton = { TextButton(onClick = { restore = null }) { Text("取消") } }) }
}
