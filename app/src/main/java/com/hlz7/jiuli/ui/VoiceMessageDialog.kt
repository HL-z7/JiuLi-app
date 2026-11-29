package com.hlz7.jiuli.ui

import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import java.io.File

@Composable
internal fun VoiceMessageDialog(dismiss: () -> Unit, attach: (Uri) -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val file = remember { File.createTempFile("jiuli-voice-", ".amr", context.cacheDir) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var recording by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var elapsed by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    fun stop() {
        try { recorder?.stop(); ready = file.length() > 100 }
        catch (_: RuntimeException) { ready = false; error = "录音过短，请重新录制" }
        finally { recorder?.release(); recorder = null; recording = false }
    }
    fun start() {
        try {
            ready = false; elapsed = 0; error = null
            @Suppress("DEPRECATION")
            val next = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
            recorder = next
            next.setAudioSource(MediaRecorder.AudioSource.MIC)
            next.setOutputFormat(MediaRecorder.OutputFormat.AMR_NB)
            next.setAudioEncoder(MediaRecorder.AudioEncoder.AMR_NB)
            next.setAudioSamplingRate(8000); next.setAudioEncodingBitRate(12200)
            next.setOutputFile(file.absolutePath); next.prepare(); next.start(); recording = true
        } catch (failure: Exception) { recorder?.release(); recorder = null; error = failure.message ?: "无法开始录音" }
    }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted -> if (granted) start() else error = "没有录音权限，可在系统设置中允许麦克风访问" }
    LaunchedEffect(recording) {
        while (recording) { delay(1000); elapsed++; if (elapsed >= 120) stop() }
    }
    DisposableEffect(Unit) { onDispose { runCatching { recorder?.stop() }; recorder?.release(); file.delete() } }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP && recording) stop() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    AlertDialog(onDismissRequest = { if (recording) stop(); dismiss() }, title = { Text("语音消息") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (recording) "正在录音 · ${elapsed}秒" else if (ready) "录音已准备好 · ${elapsed}秒" else "录制语音后添加到消息，确认发送。最长120秒。")
            error?.let { ErrorNotice(it) }
            OutlinedButton({
                if (recording) stop()
                else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start()
                else request.launch(Manifest.permission.RECORD_AUDIO)
            }) { Icon(if (recording) Icons.Rounded.Stop else Icons.Rounded.Mic, null); Text(if (recording) "停止录音" else if (ready) "重新录制" else "开始录音") }
        } },
        confirmButton = { TextButton({ attach(Uri.fromFile(file)) }, enabled = ready && !recording) { Text("添加到消息") } },
        dismissButton = { TextButton({ if (recording) stop(); dismiss() }) { Text("取消") } })
}
