package com.hlz7.jiuli.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.max
import androidx.lifecycle.compose.collectAsStateWithLifecycle

class BackgroundCropActivity : ComponentActivity() {
    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val uri = intent.getStringExtra("image")?.let(Uri::parse) ?: run { finish(); return }
        setContent {
            val prefs = remember { AppearancePreferences(applicationContext) }
            val appearance by prefs.state.collectAsStateWithLifecycle()
            var bitmap by remember { mutableStateOf<Bitmap?>(null) }
            var error by remember { mutableStateOf<String?>(null) }
            var saving by remember { mutableStateOf(false) }
            var ratio by remember { mutableFloatStateOf(resources.displayMetrics.widthPixels.toFloat() / resources.displayMetrics.heightPixels) }
            var zoom by remember { mutableFloatStateOf(1f) }
            var pan by remember { mutableStateOf(Offset.Zero) }
            var viewport by remember { mutableStateOf(IntSize.Zero) }
            val scope = rememberCoroutineScope()
            LaunchedEffect(uri) {
                try { bitmap = withContext(Dispatchers.IO) { decodeBackground(applicationContext, uri) } }
                catch (failure: Exception) { error = failure.message ?: "无法读取背景图" }
            }
            fun bounded(offset: Offset, scale: Float): Offset {
                val image = bitmap ?: return Offset.Zero
                if (viewport.width <= 0 || viewport.height <= 0) return Offset.Zero
                val fit = max(viewport.width.toFloat() / image.width, viewport.height.toFloat() / image.height)
                val x = ((image.width * fit * scale - viewport.width) / 2).coerceAtLeast(0f)
                val y = ((image.height * fit * scale - viewport.height) / 2).coerceAtLeast(0f)
                return Offset(offset.x.coerceIn(-x, x), offset.y.coerceIn(-y, y))
            }
            val transform = rememberTransformableState { factor, offset, _ ->
                zoom = (zoom * factor).coerceIn(1f, 5f)
                pan = bounded(pan + offset, zoom)
            }
            JiuLiTheme(appearance.copy(glassEnabled = false, backgroundName = null)) {
                Scaffold(topBar = {
                    TopAppBar(title = { Text("裁剪自定义背景") }, navigationIcon = {
                        IconButton(onClick = { finish() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "取消背景裁剪") }
                    }, actions = {
                        IconButton(onClick = { zoom = 1f; pan = Offset.Zero }) { Icon(Icons.Rounded.RestartAlt, "重置裁剪位置") }
                    })
                }) { insets ->
                    Column(Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets),
                        verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        error?.let { ErrorNotice(it, Modifier.padding(horizontal = 16.dp)) }
                        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
                            val width = minOf((maxWidth - 24.dp).coerceAtLeast(40.dp), (maxHeight - 24.dp).coerceAtLeast(40.dp) * ratio)
                            val height = width / ratio
                            Box(Modifier.size(width, height).clipToBounds().onSizeChanged { viewport = it }.transformable(transform)) {
                                bitmap?.let { image ->
                                    Image(image.asImageBitmap(), null, Modifier.fillMaxSize().graphicsLayer {
                                        scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y
                                    }, contentScale = ContentScale.Crop)
                                }
                                Canvas(Modifier.fillMaxSize()) {
                                    val line = 1.dp.toPx()
                                    drawRect(Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(line))
                                    for (i in 1..2) {
                                        drawLine(Color.White.copy(alpha = 0.35f), Offset(size.width * i / 3, 0f),
                                            Offset(size.width * i / 3, size.height), line)
                                        drawLine(Color.White.copy(alpha = 0.35f), Offset(0f, size.height * i / 3),
                                            Offset(size.width, size.height * i / 3), line)
                                    }
                                }
                                if (bitmap == null && error == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
                            }
                        }
                        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                            Text("双指缩放、拖动取景；下方可自定义裁剪比例。", style = MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("屏幕" to resources.displayMetrics.widthPixels.toFloat() / resources.displayMetrics.heightPixels,
                                    "9:16" to 9f / 16, "1:1" to 1f, "16:9" to 16f / 9).forEach { (label, value) ->
                                    FilterChip(kotlin.math.abs(ratio - value) < 0.01f, {
                                        ratio = value; zoom = 1f; pan = Offset.Zero
                                    }, label = { Text(label) })
                                }
                            }
                            Slider(ratio.coerceIn(0.35f, 2f), { ratio = it; zoom = 1f; pan = Offset.Zero }, valueRange = 0.35f..2f)
                            ActionButton(if (saving) "保存中…" else "使用这张背景", Icons.Rounded.Check, {
                                val source = bitmap ?: return@ActionButton
                                val box = viewport
                                if (box.width <= 0 || box.height <= 0) return@ActionButton
                                val scale = zoom
                                val translation = pan
                                saving = true
                                scope.launch {
                                    try {
                                        val name = withContext(Dispatchers.IO) {
                                            val fit = max(box.width.toFloat() / source.width, box.height.toFloat() / source.height) * scale
                                            val cropWidth = (box.width / fit).toInt().coerceIn(1, source.width)
                                            val cropHeight = (box.height / fit).toInt().coerceIn(1, source.height)
                                            val left = ((source.width - cropWidth) / 2f - translation.x / fit).toInt().coerceIn(0, source.width - cropWidth)
                                            val top = ((source.height - cropHeight) / 2f - translation.y / fit).toInt().coerceIn(0, source.height - cropHeight)
                                            val cropped = Bitmap.createBitmap(source, left, top, cropWidth, cropHeight)
                                            val factor = minOf(1f, 2800f / max(cropWidth, cropHeight))
                                            val output = if (factor < 1) Bitmap.createScaledBitmap(cropped,
                                                (cropWidth * factor).toInt().coerceAtLeast(1), (cropHeight * factor).toInt().coerceAtLeast(1), true) else cropped
                                            val folder = File(filesDir, "backgrounds").apply { mkdirs() }
                                            val file = File(folder, "${UUID.randomUUID()}.jpg")
                                            file.outputStream().use { check(output.compress(Bitmap.CompressFormat.JPEG, 92, it)) }
                                            file.name
                                        }
                                        prefs.update(if (intent.getBooleanExtra("splash", false))
                                            prefs.state.value.copy(splashBackgroundName = name)
                                            else prefs.state.value.copy(backgroundName = name))
                                        finish()
                                    } catch (failure: Exception) { error = failure.message ?: "背景保存失败" }
                                    finally { saving = false }
                                }
                            }, Modifier.fillMaxWidth(), enabled = bitmap != null && !saving)
                        }
                    }
                }
            }
        }
    }

}

internal fun decodeBackground(context: android.content.Context, uri: Uri): Bitmap {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    val input = context.contentResolver.openInputStream(uri) ?: error("图片不可读")
    // Bounds-only decoding intentionally returns null; inspect outWidth/outHeight instead.
    input.use { BitmapFactory.decodeStream(it, null, options) }
    require(options.outWidth > 0 && options.outHeight > 0) { "图片格式不支持" }
    var sample = 1
    while (max(options.outWidth, options.outHeight) / sample > 4096) sample *= 2
    val bitmap = context.contentResolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: error("图片解码失败")
    val orientation = runCatching { context.contentResolver.openInputStream(uri)?.use {
        ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.postScale(-1f, 1f) }
        ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.postScale(-1f, 1f) }
    }
    return if (matrix.isIdentity) bitmap else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}
