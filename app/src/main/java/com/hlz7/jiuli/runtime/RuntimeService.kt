package com.hlz7.jiuli.runtime

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.hlz7.jiuli.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

class RuntimeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var manager: RuntimeManager
    @Volatile private var operating = false
    @Volatile private var generation = 0
    private val channel = "jiuli-runtime"
    private var keepJob: Job? = null
    private var frameworkJob: Job? = null
    private var mirrorJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        manager = RuntimeManager.get(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, "JiuLi 运行环境", NotificationManager.IMPORTANCE_LOW))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_KEEP -> {
                startForeground(NOTIFICATION_ID, notification("JiuLi 运行环境与交互会话"))
                monitorWork()
            }
            ACTION_STOP -> {
                val owned = ++generation
                scope.launch { manager.stop(); finishOperation(owned) }
            }
            ACTION_FORCE_STOP, ACTION_FORCE_RESTART -> {
                val restart = intent.action == ACTION_FORCE_RESTART
                startForeground(NOTIFICATION_ID, notification(if (restart) "正在强制重启 JiuLi" else "正在强制停止 JiuLi"))
                val state = manager.state.value
                if (state.busy && !state.starting || !state.installed) {
                    monitorWork()
                    return START_NOT_STICKY
                }
                val previous = frameworkJob
                operating = true
                val owned = ++generation
                monitorWork()
                frameworkJob = scope.launch {
                    try {
                        if (owned != generation) return@launch
                        if (!state.running) previous?.cancel()
                        manager.stop(force = true)
                        if (restart && owned == generation) manager.start(importShared = false)
                    } finally { finishOperation(owned) }
                }
            }
            ACTION_CANCEL -> manager.cancelInstall()
            ACTION_CANCEL_MIRROR -> {
                val switch = mirrorJob
                if (switch?.isActive == true && manager.state.value.switchingMirror) {
                    manager.markMirrorCancelling()
                    switch.cancel()
                }
            }
            ACTION_MAINTENANCE -> {
                val action = EnvironmentAction.entries.firstOrNull { it.name == intent.getStringExtra("operation") }
                    ?: return START_NOT_STICKY
                val mirror = LinuxMirror.entries.firstOrNull { it.name == intent.getStringExtra("mirror") }
                val options = mirror?.let {
                    manager.installOptions().copy(mirror = it, customPackages = intent.getStringExtra("customPackages").orEmpty(),
                        customSecurity = intent.getStringExtra("customSecurity").orEmpty(), fallback = intent.getBooleanExtra("fallback", true))
                }
                startForeground(NOTIFICATION_ID, notification(action.label))
                if (operating || manager.state.value.busy) { monitorWork(); return START_NOT_STICKY }
                operating = true
                val owned = ++generation
                monitorWork()
                val job = scope.launch {
                    try { manager.maintain(action, options, intent.getStringArrayListExtra("packages")) }
                    finally { finishOperation(owned) }
                }
                if (action == EnvironmentAction.SWITCH_MIRROR) mirrorJob = job
            }
            ACTION_INSTALL, ACTION_START, ACTION_RESTART -> {
                val restart = intent.action == ACTION_RESTART
                if (manager.state.value.busy || (!restart && (operating || manager.state.value.running))) return START_NOT_STICKY
                operating = true
                val owned = ++generation
                startForeground(NOTIFICATION_ID, notification(if (intent.action == ACTION_INSTALL) "正在安装运行环境" else "JiuLi 进程运行中"))
                monitorWork()
                val job = scope.launch {
                    try {
                        if (restart) manager.stop()
                        if (owned == generation) {
                            if (intent.action == ACTION_INSTALL) manager.install() else manager.start()
                        }
                    } finally { finishOperation(owned) }
                }
                if (intent.action != ACTION_INSTALL) frameworkJob = job
            }
            else -> stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    private fun finishOperation(owned: Int) {
        if (owned != generation) return
        operating = false
        if (!hasWork()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }
    private fun monitorWork() {
        if (keepJob?.isActive == true) return
        keepJob = scope.launch {
            delay(1000)
            while (hasWork()) delay(1000)
            if (!hasWork()) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
        }
    }

    private fun hasWork(): Boolean = operating || manager.state.value.running || manager.state.value.busy ||
        ProtocolRuntime.get(this).state.value.let { it.running || it.busy } || InteractiveTerminal.get(this).state.value.let { it.running || it.closing } ||
        AppUpdates.get(this).state.value.busy

    private fun notification(message: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, channel)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim).setContentTitle("JiuLi").setContentText(message)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).build()
    }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onDestroy() {
        manager.cancelInstall()
        ProtocolRuntime.get(this).cancelInstall()
        ProtocolRuntime.get(this).stop()
        InteractiveTerminal.get(this).stop()
        AppUpdates.get(this).cancel()
        scope.cancel(); super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_ID = 7001
        const val ACTION_INSTALL = "com.hlz7.jiuli.runtime.INSTALL"
        const val ACTION_START = "com.hlz7.jiuli.runtime.START"
        const val ACTION_RESTART = "com.hlz7.jiuli.runtime.RESTART"
        const val ACTION_STOP = "com.hlz7.jiuli.runtime.STOP"
        const val ACTION_FORCE_STOP = "com.hlz7.jiuli.runtime.FORCE_STOP"
        const val ACTION_FORCE_RESTART = "com.hlz7.jiuli.runtime.FORCE_RESTART"
        const val ACTION_CANCEL = "com.hlz7.jiuli.runtime.CANCEL"
        const val ACTION_CANCEL_MIRROR = "com.hlz7.jiuli.runtime.CANCEL_MIRROR"
        const val ACTION_KEEP = "com.hlz7.jiuli.runtime.KEEP"
        private const val ACTION_MAINTENANCE = "com.hlz7.jiuli.runtime.MAINTENANCE"

        fun maintenance(context: Context, action: EnvironmentAction, options: LinuxInstallOptions? = null, packages: List<String>? = null) {
            val intent = Intent(context, RuntimeService::class.java).setAction(ACTION_MAINTENANCE)
                .putExtra("operation", action.name)
            if (options != null) intent.putExtra("mirror", options.mirror.name)
                .putExtra("customPackages", options.customPackages).putExtra("customSecurity", options.customSecurity)
                .putExtra("fallback", options.fallback)
            if (packages != null) intent.putStringArrayListExtra("packages", ArrayList(packages))
            context.startForegroundService(intent)
        }

        fun request(context: Context, action: String) {
            val intent = Intent(context, RuntimeService::class.java).setAction(action)
            if (action in setOf(ACTION_START, ACTION_INSTALL, ACTION_RESTART, ACTION_FORCE_STOP, ACTION_FORCE_RESTART, ACTION_KEEP))
                context.startForegroundService(intent)
            else context.startService(intent)
        }
    }
}
