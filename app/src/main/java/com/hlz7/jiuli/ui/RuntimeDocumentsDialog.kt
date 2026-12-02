package com.hlz7.jiuli.ui

import android.app.Activity
import android.content.Intent
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderShared
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hlz7.jiuli.runtime.RuntimeDocumentsAccess

@Composable
internal fun RuntimeDocumentsDialog(dismiss: () -> Unit) {
    val context = LocalContext.current
    val access = remember(context) { RuntimeDocumentsAccess(context.applicationContext) }
    var root by remember { mutableStateOf(access.rootDocument) }
    var error by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri?.authority == access.authority) {
            try {
                val type = context.contentResolver.getType(uri) ?: "application/octet-stream"
                val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                val canEdit = (result.data?.flags ?: 0) and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0
                val chooser = if (canEdit) {
                    val name = DocumentsContract.getDocumentId(uri).substringAfterLast('/')
                    val edit = Intent(Intent.ACTION_EDIT).setDataAndType(uri, if (isTextFile(name)) "text/plain" else type)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                    Intent.createChooser(edit, "打开 JiuLi 文件").putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(view))
                } else Intent.createChooser(view, "打开 JiuLi 文件")
                context.startActivity(chooser)
            } catch (_: Exception) { error = "没有可打开此文件的应用" }
        }
    }
    AlertDialog(onDismissRequest = dismiss, icon = { Icon(Icons.Rounded.FolderShared, null) }, title = { Text("系统文件访问") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("在系统文件选择器显示 JiuLi", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Switch(root != null, { enabled ->
                        try { access.setEnabled(enabled); error = null }
                        catch (failure: Exception) { error = failure.message ?: "设置保存失败" }
                        root = access.rootDocument
                    }, modifier = Modifier.semantics { contentDescription = "启用 JiuLi 系统文件入口" })
                }
                Text("在支持系统文件选择器的文件管理器中选「JiuLi」，即可直接查看和编辑框架运行文件，无需设置共享目录。")
                Text("框架运行时也可保存普通文件。如果原文件已变化，外部修改会另存为冲突副本。关闭入口会让旧链接失效。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                error?.let { ErrorNotice(it) }
            }
        }, confirmButton = {
            TextButton(onClick = {
                if (root == null) return@TextButton
                try {
                    picker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                        .putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                            DocumentsContract.buildRootUri(access.authority, RuntimeDocumentsAccess.ROOT)))
                } catch (_: Exception) { error = "系统文件选择器不可用" }
            }, enabled = root != null) { Text("在系统选择器查看") }
        }, dismissButton = { TextButton(dismiss) { Text("完成") } })
}
