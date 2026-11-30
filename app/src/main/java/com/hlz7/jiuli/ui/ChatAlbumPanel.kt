package com.hlz7.jiuli.ui

import android.Manifest
import android.content.ContentUris
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil3.compose.AsyncImage
import com.hlz7.jiuli.protocol.ChatMedia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ChatAlbumPanel(online: Boolean, systemPicker: () -> Unit, attach: (List<Uri>) -> Unit, dismiss: () -> Unit) {
    val context = LocalContext.current
    var photos by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var selected by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var revision by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { revision++ }
    val readable = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
    val allowed = ContextCompat.checkSelfPermission(context, readable) == PackageManager.PERMISSION_GRANTED ||
        Build.VERSION.SDK_INT >= 34 && ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED
    LaunchedEffect(revision) {
        if (allowed) try {
            photos = withContext(Dispatchers.IO) {
                context.contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, arrayOf(MediaStore.Images.Media._ID),
                    null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC")?.use { cursor ->
                    buildList { while (cursor.moveToNext() && size < 120) add(ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cursor.getLong(0))) }
                }.orEmpty()
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (failure: Exception) { error = failure.message }
    }
    Surface(Modifier.fillMaxWidth().padding(8.dp), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow, border = surfaceOutline()) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row {
                Text("相册 · 最多选9张", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                TextButton(dismiss) { Text("收起") }
            }
            if (allowed && photos.isNotEmpty()) LazyVerticalGrid(GridCells.Fixed(4), Modifier.fillMaxWidth().height(222.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                items(photos, key = Uri::toString) { uri ->
                    Surface(onClick = { selected = if (uri in selected) selected - uri else if (selected.size < 9) selected + uri else selected },
                        shape = MaterialTheme.shapes.medium) {
                        Box {
                            AsyncImage(uri, contentDescription = "相册图片", imageLoader = ChatMedia.get(context).imageLoader, contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxWidth().aspectRatio(1f))
                            Checkbox(uri in selected, null, Modifier.size(28.dp))
                        }
                    }
                }
            } else Text(if (allowed) "没有可读取的照片，可使用系统选择器。" else "授权后可在聊天内查看相册，也可直接使用系统选择器。", style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            Row {
                TextButton(systemPicker, enabled = online) { Text("系统选择器") }
                TextButton({ permission.launch(if (Build.VERSION.SDK_INT >= 34) arrayOf(readable, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) else arrayOf(readable)) }) { Text("照片授权") }
                Spacer(Modifier.weight(1f))
                FilledTonalButton({ attach(selected); selected = emptyList(); dismiss() }, enabled = online && selected.isNotEmpty()) { Text("添加 ${selected.size} 张") }
            }
        }
    }
}
