package com.hlz7.jiuli.runtime

import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import androidx.core.content.FileProvider
import java.io.FileNotFoundException

/** Keeps the existing per-file grants, with the same atomic writer as the system file root. */
class RuntimeShareProvider : FileProvider() {
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val first = uri.pathSegments.firstOrNull()
        if (first != "framework") return super.openFile(uri, mode) ?: throw FileNotFoundException("文件不可用")
        val app = requireNotNull(context).applicationContext
        val path = uri.pathSegments.drop(1)
        if (path.isEmpty() || path.any { !RuntimePathAccess.safeName(it) || it.startsWith(RuntimeFileEdit.STAGING_PREFIX) }) {
            throw FileNotFoundException("文件路径无效")
        }
        if (mode == "r") {
            val fd = RuntimePathAccess.open(app, path)
            try {
                if (!OsConstants.S_ISREG(RuntimePathAccess.stat(fd).st_mode)) throw FileNotFoundException("只能打开普通文件")
                return fd
            } catch (failure: Exception) { fd.close(); throw failure }
        }
        return ExternalRuntimeFileEdit.open(app, path, mode) { app.contentResolver.notifyChange(uri, null) }
    }
}
