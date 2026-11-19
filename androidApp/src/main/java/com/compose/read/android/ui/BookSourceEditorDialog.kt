package com.compose.read.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.compose.read.source.BookSourceEditor
import com.compose.read.source.SourceEditorDraft
import com.compose.read.ui.SourceBrowserViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BookSourceEditorDialog(
    definition: String, originalUrl: String?, viewModel: SourceBrowserViewModel, onDismiss: () -> Unit,
) {
    val groups = BookSourceEditor.groups
    val sections = groups.map { it.title } + listOf("完整 JSON", "试运行")
    var section by rememberSaveable { mutableStateOf(sections.first()) }
    var draft by rememberSaveable(stateSaver = Saver<SourceEditorDraft, String>(
        save = { it.definition() }, restore = { BookSourceEditor.fromJson(it) },
    )) { mutableStateOf(BookSourceEditor.fromJson(definition)) }
    var raw by rememberSaveable { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf("") }
    var searchKey by rememberSaveable { mutableStateOf("") }
    var readFirst by rememberSaveable { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    fun applyRaw(): Boolean {
        if (section != "完整 JSON") return true
        return try {
            draft = BookSourceEditor.fromJson(raw)
            true
        } catch (e: IllegalArgumentException) {
            message = e.message ?: "JSON 格式有误"
            false
        }
    }
    fun preview(keyword: String?) {
        busy = true
        message = ""
        focus.clearFocus()
        viewModel.previewDraft(draft, keyword, readFirst) { message = it; busy = false }
    }

    Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(Modifier.fillMaxSize().imePadding(), topBar = {
            TopAppBar(
                title = { Text(if (originalUrl == null) "新建书源" else "编辑书源") },
                navigationIcon = { TextButton(enabled = !busy, onClick = onDismiss) { Text("取消") } },
                actions = {
                    TextButton(enabled = !busy, onClick = {
                        if (applyRaw()) {
                            busy = true
                            focus.clearFocus()
                            viewModel.saveSourceDraft(draft, originalUrl) { error ->
                                busy = false
                                if (error == null) onDismiss() else message = error
                            }
                        }
                    }) { Text(if (originalUrl != null && draft.value("bookSourceUrl") != originalUrl) "另存为新书源" else "保存") }
                },
            )
        }) { insets ->
            Column(Modifier.fillMaxSize().padding(insets).padding(horizontal = 16.dp)) {
                Box {
                    OutlinedButton(enabled = !busy, onClick = { menu = true }) { Text("编辑分组 · $section ▾") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        sections.forEach { next ->
                            DropdownMenuItem(text = { Text(next) }, onClick = {
                                menu = false
                                if (next != section && applyRaw()) {
                                    if (next == "完整 JSON") raw = draft.formattedJson()
                                    section = next
                                    message = ""
                                    focus.clearFocus()
                                }
                            })
                        }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                key(section) {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (message.isNotBlank()) SelectionContainer { Text(message, style = MaterialTheme.typography.bodyMedium) }
                        val group = groups.firstOrNull { it.title == section }
                        when {
                            group != null -> {
                                Text(group.help, style = MaterialTheme.typography.bodySmall)
                                if (originalUrl != null && section == "基本") Text("修改网站地址会另存为新书源。", style = MaterialTheme.typography.bodySmall)
                                group.fields.forEach { field ->
                                    OutlinedTextField(
                                        value = draft.value(field.path),
                                        onValueChange = { draft = draft.updating(field.path, it); message = "" },
                                        modifier = Modifier.fillMaxWidth(), label = { Text(field.label) },
                                        placeholder = { Text(field.example) }, maxLines = 5,
                                    )
                                }
                            }
                            section == "完整 JSON" -> {
                                Text("可在此修改书源的所有字段。", style = MaterialTheme.typography.bodySmall)
                                OutlinedTextField(
                                    value = raw, onValueChange = { raw = it; message = "" },
                                    modifier = Modifier.fillMaxWidth(), minLines = 10,
                                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    label = { Text("书源 JSON") },
                                )
                            }
                            else -> {
                                Text("用当前规则访问网站。发现默认测试第一个分类，试读会继续加载第一本书的目录与首章。")
                                OutlinedButton(enabled = !busy, onClick = { message = draft.checkRules() }) { Text("检查必填规则") }
                                OutlinedTextField(
                                    value = searchKey, onValueChange = { searchKey = it }, singleLine = true,
                                    label = { Text("试搜关键词") }, modifier = Modifier.fillMaxWidth(),
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = readFirst, enabled = !busy, onCheckedChange = { readFirst = it })
                                    Text("同时试读首章")
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Button(enabled = !busy && searchKey.isNotBlank(), onClick = { preview(searchKey) }) { Text("测试搜索") }
                                    OutlinedButton(enabled = !busy, onClick = { preview(null) }) { Text("测试发现") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
