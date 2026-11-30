package com.hlz7.jiuli.protocol

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.hlz7.jiuli.MainActivity
import com.hlz7.jiuli.R

object MessageNotifications {
    fun show(context: Context, profile: String, message: MessageEnvelope, config: ProtocolConfig?) {
        if (message.isOutgoing || message.text.isBlank()) return
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val process = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState)
        if (process.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) return
        val quiet = SessionPreferences.get(context).quiet(profile, message.sessionId)
        if (quiet && MessageContent.parts(message).none { it.type == "at" && it.value("qq") in setOf("all", config?.selfId.orEmpty()) }) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("messages", "消息提醒", NotificationManager.IMPORTANCE_DEFAULT))
        val intent = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, "messages").setSmallIcon(R.drawable.ic_jiuli)
            .setContentTitle(message.senderName).setContentText(message.text.take(160)).setAutoCancel(true).setContentIntent(intent).build()
        manager.notify((profile + message.sessionId).hashCode(), notification)
    }
}
