package com.compose.read.android.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.compose.read.source.SourceLoginForm
import com.compose.read.ui.SourceBrowserViewModel
import kotlinx.coroutines.Job

@Composable
fun SourceLoginDialog(form: SourceLoginForm, model: SourceBrowserViewModel, onDismiss: () -> Unit) {
    var values by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var status by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<Job?>(null) }
    fun submit(action: String) {
        status = "正在处理…"
        pending = model.login(form.sourceUrl, values, action) { status = it; pending = null }
    }
    DisposableEffect(Unit) { onDispose { pending?.cancel() } }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(form.sourceName) }, text = {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("登录与书源设置", style = MaterialTheme.typography.titleSmall)
            form.fields.forEach { field ->
                if (field.type == "button") TextButton(enabled = pending == null, onClick = { submit(field.action) }) { Text(field.name) }
                else OutlinedTextField(values[field.name].orEmpty(), { values = values + (field.name to it) }, label = { Text(field.name) },
                    enabled = pending == null, visualTransformation = if (field.type == "password") PasswordVisualTransformation() else VisualTransformation.None)
            }
            if (pending != null) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
        }
    }, confirmButton = { TextButton(enabled = pending == null, onClick = { submit("") }) { Text(if (form.fields.isEmpty()) "打开网页登录" else "保存并登录") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } })
}
