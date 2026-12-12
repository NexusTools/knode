@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.nulllogger

import com.nexustools.knode.nulllogger.oslog.knode_os_log_create
import com.nexustools.knode.nulllogger.oslog.knode_os_log_emit
import com.nexustools.knode.nulllogger.oslog.os_log_t
import com.nexustools.knode.runtime.KNodePlatformLock

internal actual object AppleOsLogNative {
    private val lock = KNodePlatformLock()
    private val handles = HashMap<String, os_log_t?>()

    actual fun emit(subsystem: String, category: String, logType: UByte, message: String) {
        val key = "$subsystem\u0000$category"
        val handle = lock.withLock {
            handles.getOrPut(key) { knode_os_log_create(subsystem, category) }
        }
        if (handle != null) {
            knode_os_log_emit(handle, logType, message)
        }
    }
}
