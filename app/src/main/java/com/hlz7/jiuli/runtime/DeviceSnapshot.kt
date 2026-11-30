package com.hlz7.jiuli.runtime

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import org.json.JSONObject

object DeviceSnapshot {
    fun read(context: Context): JSONObject {
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val framework = RuntimeFiles(context).resolve(listOf("package.json"))
        val version = runCatching { if (framework.isFile && framework.length() <= 100_000) JSONObject(framework.readText()).optString("version") else "未安装" }.getOrDefault("未知")
        return JSONObject().put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
            .put("android", "${Build.VERSION.RELEASE} · API ${Build.VERSION.SDK_INT}")
            .put("arch", Build.SUPPORTED_ABIS.joinToString()).put("cores", Runtime.getRuntime().availableProcessors())
            .put("memoryTotal", memory.totalMem).put("memoryAvailable", memory.availMem).put("lowMemory", memory.lowMemory)
            .put("battery", if (level < 0 || scale <= 0) "不可用" else "${level * 100 / scale}%")
            .put("charging", battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
            .put("frameworkVersion", version).put("appVersion", context.packageManager.getPackageInfo(context.packageName, 0).versionName)
            .put("configFiles", RuntimeFiles(context).resolve(listOf("config")).listFiles().orEmpty().count { it.isFile })
    }
}
