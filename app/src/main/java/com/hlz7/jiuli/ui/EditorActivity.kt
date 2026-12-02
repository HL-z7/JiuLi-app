package com.hlz7.jiuli.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hlz7.jiuli.runtime.EditableDocument
import com.hlz7.jiuli.runtime.RuntimeFiles
import com.hlz7.jiuli.runtime.WorkspaceMirror
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

class EditorModel : ViewModel() {
    var document by mutableStateOf<EditableDocument?>(null)
    var dirty by mutableStateOf(false)
    var saving by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    var lines by mutableIntStateOf(1)
    var characters by mutableIntStateOf(0)
    var draft by mutableStateOf("")
    var compatible by mutableStateOf(false)
    var codeFrameReady by mutableStateOf(false)
    private var started = false
    fun load(files: RuntimeFiles, path: List<String>, shared: Boolean, onOpened: () -> Unit) {
        if (started) return
        started = true
        viewModelScope.launch {
            try {
                val opened = files.read(path, shared)
                draft = opened.text; lines = opened.text.count { it == '\n' } + 1; characters = opened.text.length
                document = opened
                onOpened()
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) { message = failure.message ?: "文件读取失败" }
        }
    }
}

class EditorActivity : ComponentActivity() {
    private val model: EditorModel by viewModels()
    private lateinit var files: RuntimeFiles
    private var path = emptyList<String>()
    private var shared = false
    private var web: WebView? = null
    private lateinit var editorPrefs: EditorPreferences
    private lateinit var appearancePrefs: AppearancePreferences
    private var afterSave: (() -> Unit)? = null
    private val sharedTree get() = WorkspaceMirror(applicationContext).selectedTree()?.toString()

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        path = intent.getStringArrayListExtra("path")?.toList().orEmpty()
        shared = intent.getBooleanExtra("shared", false)
        if (path.isEmpty() || path.size > 64) { finish(); return }
        files = RuntimeFiles(applicationContext)
        editorPrefs = EditorPreferences(applicationContext)
        model.codeFrameReady = false
        val activeFile = RecentFile(path, shared, if (shared) sharedTree.orEmpty() else "")
        model.load(files, path, shared) { editorPrefs.record(activeFile) }
        appearancePrefs = AppearancePreferences(applicationContext)
        setContent {
            val appearance by appearancePrefs.state.collectAsStateWithLifecycle()
            var style by remember { mutableStateOf(editorPrefs.loadStyle()) }
            val editorDark = style.dark ?: (appearance.theme == ThemeMode.DARK ||
                (appearance.theme == ThemeMode.SYSTEM && resources.configuration.uiMode and 0x30 == 0x20))
            var pendingNavigation by remember { mutableStateOf<(() -> Unit)?>(null) }
            var options by remember { mutableStateOf(false) }
            var lineColors by remember { mutableStateOf(false) }
            var history by remember { mutableStateOf(false) }
            var recents by remember { mutableStateOf(emptyList<RecentFile>()) }
            fun applyStyle(next: EditorStyle) {
                style = next
                editorPrefs.saveStyle(next)
            }
            LaunchedEffect(editorDark, style) {
                val palette = JSONArray(style.palette(editorDark)).toString()
                web?.evaluateJavascript("window.JiuLiEditor?.setTheme($editorDark);window.JiuLiEditor?.setLineColors($palette)", null)
            }
            SideEffect {
                androidx.core.view.WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !editorDark
                    isAppearanceLightNavigationBars = !editorDark
                }
            }
            fun navigate(action: () -> Unit) {
                if (model.saving) return
                fun complete() { if (model.dirty) pendingNavigation = action else action() }
                val active = web
                if (active == null || model.compatible) { complete(); return }
                active.evaluateJavascript("window.JiuLiEditor?.getText()") { value ->
                    val text = runCatching { org.json.JSONArray("[$value]").getString(0) }.getOrNull()
                    if (text != null) { model.draft = text; model.dirty = text != model.document?.text }
                    complete()
                }
            }
            BackHandler { navigate(::finish) }
            JiuLiTheme(appearance.copy(theme = if (editorDark) ThemeMode.DARK else ThemeMode.LIGHT, glassEnabled = false, backgroundName = null)) {
                Scaffold(topBar = {
                    TopAppBar(title = {
                        Column {
                            Text((if (model.dirty) "• " else "") + path.last(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${if (shared) "共享目录" else "运行目录"} · ${model.lines} 行 · ${model.characters} 字符",
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }, navigationIcon = { IconButton(onClick = { navigate(::finish) }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "关闭编辑器") } },
                        actions = {
                            IconButton(onClick = { command("save") }, enabled = model.document != null && !model.saving) {
                                if (model.saving) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                                else Icon(Icons.Rounded.Save, "保存文件")
                            }
                            IconButton(onClick = { recents = editorPrefs.recent(sharedTree); history = true }) {
                                Icon(Icons.Rounded.History, "最近打开的文件")
                            }
                            Box {
                                IconButton(onClick = { options = true }) { Icon(Icons.Rounded.MoreVert, "编辑器设置") }
                                DropdownMenu(options, { options = false }) {
                                    DropdownMenuItem(text = { Text(if (editorDark) "浅色模式" else "深色模式") },
                                        leadingIcon = { Icon(if (editorDark) Icons.Rounded.LightMode else Icons.Rounded.DarkMode, null) },
                                        onClick = { applyStyle(style.copy(dark = !editorDark)); options = false })
                                    DropdownMenuItem(text = { Text("跟随应用主题") }, onClick = {
                                        applyStyle(style.copy(dark = null)); options = false
                                    })
                                    DropdownMenuItem(text = { Text("行号颜色") }, leadingIcon = { Icon(Icons.Rounded.Palette, null) },
                                        onClick = { options = false; lineColors = true })
                                }
                            }
                        })
                }) { insets ->
                    Column(Modifier.padding(insets).consumeWindowInsets(insets).imePadding().fillMaxSize()) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = {
                                if (model.compatible) { model.codeFrameReady = false; model.compatible = false }
                                else web?.evaluateJavascript("window.JiuLiEditor?.getText()") { value ->
                                    runCatching { org.json.JSONArray("[$value]").getString(0) }.getOrNull()?.let { model.draft = it }
                                    model.compatible = true
                                }
                            }) { Text(if (model.compatible) "代码模式" else "兼容模式") }
                            IconButton(onClick = { command("undo") }) { Icon(Icons.AutoMirrored.Rounded.Undo, "撤回编辑") }
                            IconButton(onClick = { command("redo") }) { Icon(Icons.AutoMirrored.Rounded.Redo, "重做编辑") }
                            IconButton(onClick = { command("search") }) { Icon(Icons.Rounded.FindReplace, "搜索与替换") }
                            IconButton(onClick = { adjustZoom(-1) }) { Icon(Icons.Rounded.ZoomOut, "缩小代码字号") }
                            IconButton(onClick = { adjustZoom(1) }) { Icon(Icons.Rounded.ZoomIn, "放大代码字号") }
                            IconButton(onClick = { command("format") }) { Icon(Icons.Rounded.AutoFixHigh, "格式化代码") }
                            IconButton(onClick = { command("selectAll") }) { Icon(Icons.Rounded.SelectAll, "全选代码") }
                            IconButton(onClick = { command("copy") }) { Icon(Icons.Rounded.ContentCopy, "复制选中代码") }
                            IconButton(onClick = {
                                val text = getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this@EditorActivity)?.toString().orEmpty()
                                if (text.length <= 120_000) web?.evaluateJavascript("window.JiuLiEditor?.paste(${JSONObject.quote(text)})", null)
                                else model.message = "剪贴板内容过大"
                            }) { Icon(Icons.Rounded.ContentPaste, "粘贴代码") }
                            IconButton(onClick = { openExternal() }, enabled = !model.dirty && !model.saving && model.document != null) {
                                Icon(Icons.Rounded.OpenInNew, "用外部编辑器打开已保存文件")
                            }
                            IconButton(onClick = { reload() }, enabled = !model.dirty && !model.saving) { Icon(Icons.Rounded.Refresh, "重新读取文件") }
                        }
                        model.message?.let { Text(it, Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                        if (model.document == null) Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            if (model.message == null) CircularProgressIndicator()
                        } else Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().background(MaterialTheme.colorScheme.background)) {
                            if (model.compatible) BasicTextField(model.draft, {
                                model.draft = it; model.dirty = it != model.document?.text
                                model.lines = it.count { c -> c == '\n' } + 1; model.characters = it.length
                            }, Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface,
                                    fontFamily = FontFamily.Monospace, fontSize = androidx.compose.ui.unit.TextUnit(appearance.editorFontSize.toFloat(), androidx.compose.ui.unit.TextUnitType.Sp)),
                                cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary))
                            else {
                                AndroidView(factory = { context ->
                                    offlineWeb(context, "editor", editorDark, EditorBridge()).also { web = it }
                                }, onRelease = { it.removeJavascriptInterface("JiuLi"); it.destroy(); if (web === it) web = null },
                                    modifier = Modifier.fillMaxSize())
                                if (!model.codeFrameReady) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
                                    contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(22.dp)) }
                            }
                        }
                    }
                }
                if (lineColors) EditorLineColors(style, editorDark, ::applyStyle) { lineColors = false }
                if (history) EditorRecentPanel(recents, activeFile, open = { selected ->
                    history = false
                    if (selected != activeFile) navigate {
                        if (selected.shared && selected.tree != sharedTree) {
                            model.message = "共享目录授权已更换，请从文件页重新打开"
                        } else {
                            startActivity(Intent(this@EditorActivity, EditorActivity::class.java)
                                .putStringArrayListExtra("path", ArrayList(selected.path)).putExtra("shared", selected.shared))
                            finish()
                        }
                    }
                }, remove = { editorPrefs.remove(it); recents = editorPrefs.recent(sharedTree) }, dismiss = { history = false })
                pendingNavigation?.let { action ->
                    AlertDialog(onDismissRequest = { pendingNavigation = null }, title = { Text("文件还有未保存的修改") },
                    text = { Text("继续前请保存，或放弃这次编辑。") },
                    confirmButton = { TextButton(onClick = { pendingNavigation = null; afterSave = action; command("save") }) { Text("保存并继续") } },
                    dismissButton = { Row {
                        TextButton(onClick = { pendingNavigation = null }) { Text("继续编辑") }
                        TextButton(onClick = { pendingNavigation = null; action() }) { Text("放弃修改") }
                    } })
                }
            }
        }
    }
    private fun adjustZoom(delta: Int) {
        if (model.compatible) appearancePrefs.setEditorFontSize(appearancePrefs.state.value.editorFontSize + delta)
        else web?.evaluateJavascript("window.JiuLiEditor?.setFontSize(window.JiuLiEditor.fontSize()+($delta))", null)
    }
    private fun command(name: String) {
        if (model.compatible) {
            if (name == "save") EditorBridge().save(model.draft)
            else model.message = "兼容模式支持文本编辑与保存；请使用系统文本选择，或切回代码模式使用搜索、格式化和撤回。"
        } else web?.evaluateJavascript("window.JiuLiEditor?.command(${JSONObject.quote(name)})", null)
    }
    private fun reload() = lifecycleScope.launch {
        try {
            val next = files.read(path, shared)
            model.document = next; model.draft = next.text; model.dirty = false
            web?.evaluateJavascript("window.JiuLiEditor?.replaceText(${JSONObject.quote(next.text)})", null)
            model.message = "已重新读取"
        } catch (failure: Exception) { model.message = failure.message }
    }
    private fun openExternal() = lifecycleScope.launch {
        try {
            model.message = openFileExternally(this@EditorActivity, files.entry(path, shared), preferEditor = true)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { model.message = failure.message ?: "没有可用的外部编辑器" }
    }
    private inner class EditorBridge : OfflineBridge {
        @JavascriptInterface override fun initial(): String {
            val appearance = appearancePrefs.state.value
            val style = editorPrefs.loadStyle()
            val dark = style.dark ?: (appearance.theme == ThemeMode.DARK ||
                (appearance.theme == ThemeMode.SYSTEM && resources.configuration.uiMode and 0x30 == 0x20))
            return JSONObject().put("name", path.last()).put("text", model.draft).put("dark", dark)
                .put("lineColors", JSONArray(style.palette(dark)))
                .put("fontSize", appearance.editorFontSize)
                .put("accent", "#%06X".format(appearance.accentArgb and 0xFFFFFF))
                .put("wrap", appearance.editorWrap).put("tabSize", appearance.editorTabSize).toString()
        }
        @JavascriptInterface override fun failure(message: String) = runOnUiThread {
            model.message = "代码视图加载失败，已切换兼容文本模式：${message.take(160)}"
            model.compatible = true
        }
        @JavascriptInterface fun ready(lines: Int, characters: Int) = runOnUiThread {
            model.lines = lines
            model.characters = characters
            val current = web ?: return@runOnUiThread
            current.postVisualStateCallback(0, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) { if (web === current) model.codeFrameReady = true }
            })
        }
        @JavascriptInterface fun zoom(size: Int) = runOnUiThread { appearancePrefs.setEditorFontSize(size) }
        @JavascriptInterface fun changed(text: String, lines: Int, characters: Int) = runOnUiThread {
            if (text.length <= RuntimeFiles.MAX_EDITOR_BYTES) {
                model.draft = text; model.lines = lines; model.characters = characters; model.dirty = text != model.document?.text
            }
        }
        @JavascriptInterface fun message(text: String) = runOnUiThread { model.message = text.take(500) }
        @JavascriptInterface fun copy(text: String) = runOnUiThread {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(path.last(), text.take(120_000)))
        }
        @JavascriptInterface fun saved() = Unit
        @JavascriptInterface fun save(text: String) = runOnUiThread {
            if (model.saving) return@runOnUiThread
            val previous = model.document ?: return@runOnUiThread
            model.draft = text
            model.saving = true
            lifecycleScope.launch {
                try {
                    val next = files.write(path, shared, text, previous.revision)
                    model.document = next; model.dirty = model.draft != next.text; model.message = "已保存"
                    if (!model.dirty) afterSave?.invoke()
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (failure: Exception) { model.message = failure.message ?: "保存失败" }
                finally { model.saving = false; afterSave = null }
            }
        }
    }
    override fun onDestroy() { web?.removeJavascriptInterface("JiuLi"); web?.destroy(); web = null; super.onDestroy() }
}
