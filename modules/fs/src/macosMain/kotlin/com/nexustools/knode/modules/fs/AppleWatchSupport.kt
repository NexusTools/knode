@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlin.concurrent.atomics.ExperimentalAtomicApi::class
)

package com.nexustools.knode.modules.fs

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.modules.fs.fsevents.knode_fsevents_item_event_mask
import com.nexustools.knode.modules.fs.fsevents.knode_fsevents_rename_event_mask
import com.nexustools.knode.modules.fs.fsevents.knode_fsevents_start
import com.nexustools.knode.modules.fs.fsevents.knode_fsevents_stop
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.StableRef
import kotlinx.cinterop.asStableRef
import kotlinx.cinterop.staticCFunction
import kotlinx.cinterop.toKString
import platform.posix.EIO
import kotlin.concurrent.atomics.AtomicBoolean

private class MacosFsEventsHolder(
    val rootPrefix: String,
    val targetRealPath: String,
    val targetLeaf: String?,
    val recursive: Boolean,
    val onEvent: (KNodeFsWatchEvent) -> Unit
) {
    val closed = AtomicBoolean(false)
}

private val ITEM_EVENT_MASK: UInt = knode_fsevents_item_event_mask()

private val RENAME_EVENT_MASK: UInt = knode_fsevents_rename_event_mask()

private fun onFsEventCallback(
    pathPtr: CPointer<ByteVar>?,
    flags: UInt,
    ctx: COpaquePointer?
) {
    val ctxPtr = ctx ?: return
    val holder = ctxPtr.asStableRef<MacosFsEventsHolder>().get()
    if (holder.closed.load()) return
    if ((flags and ITEM_EVENT_MASK) == 0u) return
    val rawPath = pathPtr?.toKString()?.trimEnd('/') ?: return

    val relPath = when {
        rawPath.startsWith(holder.rootPrefix) -> rawPath.substring(holder.rootPrefix.length)
        holder.targetLeaf != null && rawPath == holder.targetRealPath -> holder.targetLeaf
        rawPath == holder.targetRealPath -> return
        else -> return
    }
    if (relPath.isEmpty()) return

    if (holder.targetLeaf != null) {
        if (relPath != holder.targetLeaf) return
    } else if (!holder.recursive && '/' in relPath) {
        return
    }

    val eventType = if ((flags and RENAME_EVENT_MASK) != 0u) "rename" else "change"
    holder.onEvent(KNodeFsWatchEvent(eventType = eventType, filename = relPath))
}

internal actual fun startAppleWatch(
    filename: String,
    options: KNodeFsWatchOptions,
    onEvent: (KNodeFsWatchEvent) -> Unit,
    onError: (Throwable) -> Unit
): FsWatchSession {
    val st = PlatformFs.statSync(filename)
    val isDir = st.isDirectory
    val normPath = filename.trimEnd('/').ifEmpty { "/" }
    val watchDir = if (isDir) normPath else (PlatformFs.parentDirectory(normPath) ?: ".")
    val targetLeaf = if (isDir) null else normPath.substringAfterLast('/')
    val realDir = PlatformFs.realpathSync(watchDir).trimEnd('/')
    val targetReal = if (isDir) realDir else "$realDir/$targetLeaf"
    val rootPrefix = if (realDir.isEmpty()) "/" else "$realDir/"

    val holder = MacosFsEventsHolder(
        rootPrefix = rootPrefix,
        targetRealPath = targetReal,
        targetLeaf = targetLeaf,
        recursive = options.recursive,
        onEvent = onEvent
    )
    val holderRef = StableRef.create(holder)
    val nativeSession = knode_fsevents_start(
        realDir.ifEmpty { "/" },
        staticCFunction(::onFsEventCallback),
        holderRef.asCPointer()
    )
    if (nativeSession == null) {
        holderRef.dispose()
        throw KNodeSystemException("EIO", -EIO, "watch", path = filename, message = "Unable to start FSEvents stream for '$filename'")
    }

    return object : FsWatchSession {
        override fun close() {
            if (!holder.closed.compareAndSet(false, true)) return
            knode_fsevents_stop(nativeSession)
            holderRef.dispose()
        }
    }
}
