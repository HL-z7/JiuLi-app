package com.hlz7.jiuli.ui

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.automirrored.rounded.Message
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.hlz7.jiuli.protocol.ProtocolController
import com.hlz7.jiuli.runtime.RuntimeManager
import com.hlz7.jiuli.runtime.RuntimeService
import com.hlz7.jiuli.runtime.InteractiveTerminal
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.graphics.Color
import com.hlz7.jiuli.ui.glass.GlassBottomBar
import com.hlz7.jiuli.ui.glass.GlassNavItem
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.clip
import com.hlz7.jiuli.R
import dev.chrisbanes.haze.hazeSource

val LocalNavigationClearance = staticCompositionLocalOf { 0.dp }

enum class Page(val title: String, val icon: ImageVector) {
    HOME("首页", Icons.Rounded.SpaceDashboard),
    MESSAGE("消息", Icons.AutoMirrored.Rounded.Message),
    AI("助手", Icons.Rounded.AutoAwesome),
    ENV("环境", Icons.Rounded.Terminal),
    FILES("文件", Icons.Rounded.FolderOpen),
    SETTINGS("设置", Icons.Rounded.Tune),
}

data class WorkspaceActions(val choose: () -> Unit, val open: () -> Unit, val sync: () -> Unit, val clear: () -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JiuLiApp(runtime: RuntimeManager, protocols: ProtocolController, appearance: Appearance, onAppearance: (Appearance) -> Unit) {
    var page by rememberSaveable { mutableStateOf(Page.HOME) }
    var showInstall by rememberSaveable { mutableStateOf(false) }
    var managementTab by rememberSaveable { mutableStateOf(ManagementTab.PLUGINS) }
    var showManagement by rememberSaveable { mutableStateOf(false) }
    var clearWorkspace by remember { mutableStateOf(false) }
    var contentFocused by rememberSaveable { mutableStateOf(false) }
    var conversationOpen by rememberSaveable { mutableStateOf(false) }
    val initialRuntime = remember(runtime) { runtime.state.value.copy(logs = emptyList(), logStart = 0) }
    val state by remember(runtime) { runtime.state.map { it.copy(logs = emptyList(), logStart = 0) }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(initialValue = initialRuntime)
    val protocolState by protocols.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val updates = remember(context) { com.hlz7.jiuli.runtime.AppUpdates.get(context) }
    val update by updates.state.collectAsStateWithLifecycle()
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(updates, lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_START) updates.checkOnForeground()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val view = LocalView.current
    val dark = LocalDarkTheme.current
    SideEffect {
        (context as? Activity)?.window?.let { window ->
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(updates, lifecycleOwner, context) {
        lifecycleOwner.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            updates.state.collect { ready ->
                if (ready.pendingInstaller && !ready.busy) updates.claimInstaller()?.let { apk ->
                    openVerifiedInstaller(context, apk, automatic = true)?.let { snackbar.showSnackbar(it) }
                }
            }
        }
    }
    var pendingStart by remember { mutableStateOf<String?>(null) }
    fun requestStart(action: String) {
        val terminal = InteractiveTerminal.get(context).state.value
        if (terminal.running || terminal.closing) pendingStart = action
        else RuntimeService.request(context, action)
    }
    fun notify(text: String) { scope.launch { snackbar.showSnackbar(text) } }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            val previous = runtime.workspaceTreeUri()
            try {
                context.contentResolver.takePersistableUriPermission(uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                scope.launch {
                    try {
                        runtime.setWorkspaceTree(uri)
                        snackbar.showSnackbar("共享文件夹已设置")
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) {
                        if (previous != uri && runtime.workspaceTreeUri() != uri) runCatching {
                            context.contentResolver.releasePersistableUriPermission(uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                        }
                        runtime.reportWorkspaceError(error.message ?: "文件夹授权失败")
                    }
                }
            } catch (error: Exception) { runtime.reportWorkspaceError(error.message ?: "无法保存文件夹授权") }
        }
    }
    val workspaceActions = WorkspaceActions(
        choose = { picker.launch(runtime.workspaceTreeUri()) },
        open = {
            scope.launch {
                try {
                    val uri = runtime.workspaceFolderUri() ?: error("请先选择共享文件夹")
                    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { snackbar.showSnackbar("没有可打开此目录的文件管理器，可在「文件」页浏览") }
            }
        },
        sync = { scope.launch { runtime.syncWorkspace() } },
        clear = { clearWorkspace = true },
    )
    val start = { requestStart(RuntimeService.ACTION_START) }
    val stop = { RuntimeService.request(context, RuntimeService.ACTION_STOP) }
    val restart = { requestStart(RuntimeService.ACTION_RESTART) }
    val prepareInstall = { page = Page.ENV; showInstall = true }
    val openDocs = {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://hlz7.com/"))) }
            .onFailure { notify("无法打开浏览器") }
        Unit
    }
    val pageStates = rememberSaveableStateHolder()
    val duration = motionDuration(340)
    val fadeDuration = motionDuration(200)
    fun navigate(destination: Page) { contentFocused = false; page = destination }
    val detail = page == Page.MESSAGE && conversationOpen
    val navigationSource = dev.chrisbanes.haze.rememberHazeState(blurEnabled = android.os.Build.VERSION.SDK_INT >= 31)
    val glass = LocalGlassEnabled.current
    val backdrop = LocalBackdropEnabled.current
    BackHandler(page != Page.HOME && !detail) { if (contentFocused) contentFocused = false else navigate(Page.HOME) }

    BoxWithConstraints(Modifier.fillMaxSize().background(if (backdrop) Color.Transparent else MaterialTheme.colorScheme.background)) {
        val wide = maxWidth >= 840.dp
        Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
            if (wide && !contentFocused) NavigationRail(containerColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier.width(88.dp).fillMaxHeight(), header = {
                    BrandMark(Modifier.padding(top = 6.dp, bottom = 10.dp))
                }) {
                Page.entries.forEach { item ->
                    NavigationRailItem(selected = page == item, onClick = { navigate(item) },
                        icon = { NavigationGlyph(item, update.unread) }, label = { Text(item.title) },
                        modifier = Modifier.height(58.dp))
                }
            }
            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = if (backdrop) Color.Transparent else MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(snackbar) },
                topBar = {
                    if (!detail && !contentFocused && page in setOf(Page.HOME, Page.SETTINGS)) TopAppBar(
                        title = {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                BrandMark()
                                Text("JiuLi", fontWeight = FontWeight.Bold, fontSize = 20.sp, letterSpacing = (-.5).sp)
                                Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(6.dp)) {
                                    Text("控制台", Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        },
                        actions = {
                            IconButton(onClick = openDocs) { Icon(Icons.AutoMirrored.Rounded.HelpOutline, "打开使用文档", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = if (backdrop) Color.Transparent else MaterialTheme.colorScheme.background),
                    )
                },
                contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            ) { insets ->
                val showNavigation = !wide && !detail && !contentFocused &&
                    WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) == 0
                val clearance = if (showNavigation) 72.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp
                Box(Modifier.padding(insets).consumeWindowInsets(insets).fillMaxSize()) {
                    Box(Modifier.fillMaxSize().hazeSource(navigationSource).then(entranceMotion(page))) {
                        CompositionLocalProvider(LocalNavigationClearance provides clearance) {
                            pageStates.SaveableStateProvider(page.name) {
                                when (page) {
                                    Page.HOME -> HomeScreen(state, protocolState, start, stop, prepareInstall,
                                        { navigate(Page.ENV) }, { navigate(Page.MESSAGE) }, { navigate(Page.FILES) }, restart,
                                        { fastRestart -> RuntimeService.request(context, if (fastRestart) RuntimeService.ACTION_FORCE_RESTART
                                            else RuntimeService.ACTION_FORCE_STOP) },
                                        { managementTab = it; showManagement = true }, runtime)
                                    Page.AI -> AiScreen(protocols) { route ->
                                        when (route) {
                                            "plugins", "database", "versions", "accounts", "plugin_config", "sandbox" -> {
                                                managementTab = when (route) {
                                                    "database" -> ManagementTab.DATABASE; "versions" -> ManagementTab.VERSIONS
                                                    "accounts" -> ManagementTab.ACCOUNTS; "plugin_config" -> ManagementTab.CONFIG
                                                    "sandbox" -> ManagementTab.SANDBOX; else -> ManagementTab.PLUGINS
                                                }; showManagement = true
                                            }
                                            else -> navigate(when (route) {
                                                "home" -> Page.HOME; "messages" -> Page.MESSAGE; "files" -> Page.FILES
                                                "environment" -> Page.ENV; "settings" -> Page.SETTINGS; else -> Page.AI
                                            })
                                        }
                                    }
                                    Page.ENV -> EnvironmentScreen(state, runtime, prepareInstall, start, stop, restart, workspaceActions,
                                        contentFocused) { contentFocused = it }
                                    Page.MESSAGE -> MessagesScreen(protocolState, protocols) { conversationOpen = it }
                                    Page.FILES -> FilesScreen(state, runtime, workspaceActions, contentFocused) { contentFocused = it }
                                    Page.SETTINGS -> SettingsScreen(state, protocolState, appearance, onAppearance, runtime::setHeap,
                                        workspaceActions, { navigate(Page.MESSAGE) }, openDocs)
                                }
                            }
                        }
                    }
                    if (showNavigation) Box(Modifier.align(Alignment.BottomCenter)) {
                        if (appearance.design == ThemeDesign.WARM) WarmNavigation(page, ::navigate, update.unread)
                        else if (glass) CompositionLocalProvider(com.hlz7.jiuli.ui.glass.LocalGlassSource provides navigationSource) {
                            GlassBottomBar(Page.entries.map { GlassNavItem(it.title, it.icon, it == Page.SETTINGS && update.unread) }, page.ordinal, { navigate(Page.entries[it]) })
                        } else NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                            Page.entries.forEach { item -> NavigationBarItem(page == item, { navigate(item) },
                                icon = { NavigationGlyph(item, update.unread) }, label = { Text(item.title) }) }
                        }
                    }
                }
            }
        }
    }
    if (showManagement) ManagementScreen(runtime, protocols, managementTab,
        onAssistant = { showManagement = false; navigate(Page.AI) }) { showManagement = false }
    pendingStart?.let { action ->
        AlertDialog(onDismissRequest = { pendingStart = null }, icon = { Icon(Icons.Rounded.Terminal, null) },
            title = { Text("先结束交互终端？") },
            text = { Text("启动框架前需要结束终端并同步共享文件。正在运行的终端程序也会结束，请先保存其中的工作。") },
            confirmButton = { TextButton(onClick = {
                pendingStart = null
                scope.launch {
                    try {
                        val terminal = InteractiveTerminal.get(context)
                        terminal.stop()
                        withTimeout(90_000) { terminal.state.first { !it.running && !it.closing } }
                        RuntimeService.request(context, action)
                    } catch (_: TimeoutCancellationException) { snackbar.showSnackbar("终端或同步尚未结束，请在环境页查看进度后重试") }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (failure: Exception) { snackbar.showSnackbar(failure.message ?: "结束终端失败") }
                }
            }) { Text("结束终端并启动") } },
            dismissButton = { TextButton(onClick = { pendingStart = null }) { Text("取消") } })
    }
    if (showInstall) InstallSheet(state, workspaceActions.choose, onDismiss = { showInstall = false }, onInstall = {
        showInstall = false
        RuntimeService.request(context, RuntimeService.ACTION_INSTALL)
    })
    if (clearWorkspace) AlertDialog(onDismissRequest = { clearWorkspace = false },
        icon = { Icon(Icons.Rounded.FolderOff, null) }, title = { Text("取消共享文件夹授权？") },
        text = { Text("所选文件夹中的文件会保留。取消后，框架继续使用应用内部数据。") },
        confirmButton = { TextButton(onClick = {
            clearWorkspace = false
            scope.launch {
                try { runtime.setWorkspaceTree(null) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (error: Exception) { runtime.reportWorkspaceError(error.message ?: "取消授权失败") }
            }
        }) { Text("取消授权") } },
        dismissButton = { TextButton(onClick = { clearWorkspace = false }) { Text("保留") } })
}

@Composable
private fun BrandMark(modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.ic_jiuli), "JiuLi", modifier.size(34.dp).clip(RoundedCornerShape(11.dp)))
}
