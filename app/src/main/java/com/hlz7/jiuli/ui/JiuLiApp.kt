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
import com.hlz7.jiuli.protocol.ProtocolController
import com.hlz7.jiuli.runtime.RuntimeManager
import com.hlz7.jiuli.runtime.RuntimeService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.Color
import com.hlz7.jiuli.ui.glass.GlassBottomBar
import com.hlz7.jiuli.ui.glass.GlassNavItem

enum class Page(val title: String, val icon: ImageVector) {
    HOME("首页", Icons.Rounded.SpaceDashboard),
    MESSAGE("消息", Icons.AutoMirrored.Rounded.Message),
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
    var showManagement by rememberSaveable { mutableStateOf(false) }
    var clearWorkspace by remember { mutableStateOf(false) }
    var conversationOpen by rememberSaveable { mutableStateOf(false) }
    val state by runtime.state.collectAsStateWithLifecycle()
    val protocolState by protocols.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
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
    val start = { RuntimeService.request(context, RuntimeService.ACTION_START) }
    val stop = { RuntimeService.request(context, RuntimeService.ACTION_STOP) }
    val restart = { RuntimeService.request(context, RuntimeService.ACTION_RESTART) }
    val prepareInstall = { page = Page.ENV; showInstall = true }
    val openDocs = {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://hlz7.com/"))) }
            .onFailure { notify("无法打开浏览器") }
        Unit
    }
    val pageStates = rememberSaveableStateHolder()
    val duration = motionDuration(340)
    val fadeDuration = motionDuration(200)
    val detail = page == Page.MESSAGE && conversationOpen
    val glass = LocalGlassEnabled.current
    val backdrop = LocalBackdropEnabled.current
    BackHandler(page != Page.HOME && !detail) { page = Page.HOME }

    BoxWithConstraints(Modifier.fillMaxSize().background(if (backdrop) Color.Transparent else MaterialTheme.colorScheme.background)) {
        val wide = maxWidth >= 840.dp
        Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
            if (wide) NavigationRail(containerColor = MaterialTheme.colorScheme.surface,
                modifier = Modifier.width(88.dp).fillMaxHeight(), header = {
                    BrandMark(Modifier.padding(top = 6.dp, bottom = 10.dp))
                }) {
                Page.entries.forEach { item ->
                    NavigationRailItem(selected = page == item, onClick = { page = item },
                        icon = { Icon(item.icon, item.title, Modifier.size(22.dp)) }, label = { Text(item.title) },
                        modifier = Modifier.height(58.dp))
                }
            }
            Scaffold(
                modifier = Modifier.weight(1f),
                containerColor = if (backdrop) Color.Transparent else MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(snackbar) },
                topBar = {
                    if (!detail || wide) TopAppBar(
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
                bottomBar = {
                    if (!wide) AnimatedVisibility(visible = !detail,
                        enter = expandVertically(tween(fadeDuration)) + fadeIn(tween(fadeDuration)),
                        exit = shrinkVertically(tween(fadeDuration)) + fadeOut(tween(fadeDuration))) {
                        if (glass) GlassBottomBar(Page.entries.map { GlassNavItem(it.title, it.icon) }, page.ordinal, { page = Page.entries[it] })
                        else Surface(shadowElevation = 5.dp) {
                            NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                                Page.entries.forEach { item ->
                                    val selected = page == item
                                    val scale by animateFloatAsState(if (selected) 1.08f else 1f, tween(duration), label = "navigation-icon")
                                    NavigationBarItem(selected = selected, onClick = { page = item },
                                        icon = { Icon(item.icon, null, Modifier.size(23.dp).scale(scale)) },
                                        label = { Text(item.title, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                            selectedTextColor = MaterialTheme.colorScheme.primary,
                                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                            unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                            unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                        ))
                                }
                            }
                        }
                    }
                },
            ) { insets ->
                Box(Modifier.padding(insets).consumeWindowInsets(insets).fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    AnimatedContent(page, modifier = Modifier.widthIn(max = 1200.dp).fillMaxSize(),
                        transitionSpec = {
                            val direction = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                            ((fadeIn(tween(fadeDuration, delayMillis = fadeDuration / 4)) +
                                slideInHorizontally(tween(duration, easing = FastOutSlowInEasing)) { direction * it / 10 }) togetherWith
                                (fadeOut(tween(fadeDuration / 2)) +
                                    slideOutHorizontally(tween(duration)) { -direction * it / 14 }))
                                .using(SizeTransform(clip = false))
                        }, label = "page-transition") { destination ->
                        pageStates.SaveableStateProvider(destination.name) {
                            when (destination) {
                                Page.HOME -> HomeScreen(state, protocolState, start, stop, prepareInstall,
                                    { page = Page.ENV }, { page = Page.MESSAGE }, { page = Page.FILES }, restart,
                                    { showManagement = true })
                                Page.ENV -> EnvironmentScreen(state, runtime, prepareInstall, start, stop, restart, workspaceActions)
                                Page.MESSAGE -> MessagesScreen(protocolState, protocols) { conversationOpen = it }
                                Page.FILES -> FilesScreen(state, runtime, workspaceActions)
                                Page.SETTINGS -> SettingsScreen(state, protocolState, appearance, onAppearance, runtime::setHeap,
                                    workspaceActions, { page = Page.MESSAGE }, openDocs)
                            }
                        }
                    }
                }
            }
        }
    }
    if (showManagement) ManagementScreen(runtime, protocols) { showManagement = false }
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
    Surface(modifier.size(34.dp), color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(11.dp)) {
        Box(contentAlignment = Alignment.Center) {
            Text("JL", color = MaterialTheme.colorScheme.onPrimary, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold)
        }
    }
}
