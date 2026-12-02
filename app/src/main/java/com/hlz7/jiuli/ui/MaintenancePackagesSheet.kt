package com.hlz7.jiuli.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.hlz7.jiuli.runtime.FrameworkUpdateProxy
import com.hlz7.jiuli.runtime.MaintenancePackage
import com.hlz7.jiuli.runtime.RuntimeManager
import kotlinx.coroutines.CancellationException

@Composable
internal fun FrameworkProxyDialog(proxy: FrameworkUpdateProxy, saved: () -> Unit, dismiss: () -> Unit) {
    var enabled by remember { mutableStateOf(proxy.enabled) }
    var url by remember { mutableStateOf(proxy.custom) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = dismiss, icon = { Icon(Icons.Rounded.Speed, null) },
        title = { Text("框架更新代理") }, text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("加速框架 Git 下载", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Switch(enabled, { enabled = it; error = null },
                        modifier = Modifier.semantics { contentDescription = "加速框架 Git 下载" })
                }
                OutlinedTextField(url, { url = it; error = null }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text("HTTPS 代理地址") }, placeholder = { Text(proxy.default, maxLines = 1) },
                    supportingText = { Text("留空沿用 App 更新代理。代理须支持 Git clone / fetch。") })
                Text("只用于官方框架仓库的更新。代理失败或提交不一致时会尝试直连。", style = MaterialTheme.typography.bodySmall)
                error?.let { ErrorNotice(it) }
            }
        }, confirmButton = { TextButton({
            try { proxy.save(enabled, url); saved(); dismiss() }
            catch (failure: Exception) { error = failure.message ?: "代理地址无效" }
        }) { Text("保存") } }, dismissButton = { TextButton(dismiss) { Text("取消") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MaintenancePackagesSheet(runtime: RuntimeManager, idle: Boolean, install: (List<String>) -> Unit, dismiss: () -> Unit) {
    val default = remember { MaintenancePackage.entries.filter { it.selectedByDefault }.associateWith { "" } }
    var selected by remember { mutableStateOf(default) }
    var versions by remember { mutableStateOf<MaintenancePackage?>(null) }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().heightIn(max = 680.dp).padding(start = 18.dp, end = 18.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)) {
            SectionHeading("安装基础依赖", "勾选需要的软件包，可为单个软件包指定版本。")
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                items(MaintenancePackage.entries, key = { it.name }) { pkg ->
                    val checked = pkg in selected
                    fun toggle() { selected = if (checked) selected - pkg else selected + (pkg to "") }
                    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, border = surfaceOutline(),
                        color = if (checked) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked, { toggle() }, modifier = Modifier.semantics { contentDescription = "选择 ${pkg.label}" })
                            Column(Modifier.weight(1f).clickable { toggle() }.padding(vertical = 7.dp)) {
                                Text(pkg.label, style = MaterialTheme.typography.titleSmall)
                                Text(pkg.npm?.let { "npm 软件源 · $it" } ?: pkg.apt.joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (pkg.npm != null || pkg.apt.size == 1) TextButton(onClick = { versions = pkg }, enabled = idle,
                                modifier = Modifier.semantics { contentDescription = "${pkg.label} 选择版本" }) {
                                Text(selected[pkg].orEmpty().ifEmpty { "选版本" }, maxLines = 1)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("已选 ${selected.size} 项", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                TextButton({ selected = default }) { Text("恢复默认") }
            }
            Button(onClick = { install(selected.map { (pkg, version) -> "${pkg.name}=$version" }) },
                enabled = idle && selected.isNotEmpty(), modifier = Modifier.fillMaxWidth()) { Text("安装所选依赖") }
        }
    }
    versions?.let { item ->
        PackageVersionsDialog(runtime, item, selected[item].orEmpty(), choose = { selected = selected + (item to it); versions = null },
            dismiss = { versions = null })
    }
}

@Composable
private fun PackageVersionsDialog(runtime: RuntimeManager, item: MaintenancePackage, current: String,
                                  choose: (String) -> Unit, dismiss: () -> Unit) {
    var refresh by remember { mutableIntStateOf(0) }
    var data by remember { mutableStateOf<List<String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(item, refresh) {
        data = null
        error = null
        try { data = runtime.maintenanceVersions(item, refresh > 0) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message ?: "暂时无法读取可用版本" }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text("${item.label} 版本") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (item.npm != null) Text("安装时会检查所选版本是否兼容当前 Node.js。", style = MaterialTheme.typography.bodySmall)
            val versions = data
            if (versions == null && error == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { ErrorNotice(it) }
            if (versions?.isEmpty() == true) Text("软件源缓存中暂无可选版本，可刷新后再试。")
            if (versions != null || error != null) OutlinedButton(onClick = { refresh++ }) { Text("刷新版本列表") }
            LazyColumn(Modifier.heightIn(max = 290.dp)) {
                items(versions.orEmpty(), key = { it }) { version ->
                    Row(Modifier.fillMaxWidth().clickable { choose(version) }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(current == version, { choose(version) })
                        Text(version, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }, confirmButton = { TextButton({ choose("") }, enabled = data != null || error != null) { Text("使用默认版本") } },
        dismissButton = { TextButton(dismiss) { Text("关闭") } })
}
