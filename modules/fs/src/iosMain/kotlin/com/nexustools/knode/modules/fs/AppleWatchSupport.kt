@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.fs

import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.runtime.KNodePlatformLock
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.convert
import kotlinx.cinterop.get
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.coroutines.launch
import platform.darwin.EVFILT_USER
import platform.darwin.EVFILT_VNODE
import platform.darwin.EV_ADD
import platform.darwin.EV_CLEAR
import platform.darwin.EV_ENABLE
import platform.darwin.NOTE_ATTRIB
import platform.darwin.NOTE_DELETE
import platform.darwin.NOTE_EXTEND
import platform.darwin.NOTE_RENAME
import platform.darwin.NOTE_TRIGGER
import platform.darwin.NOTE_WRITE
import platform.darwin.kevent
import platform.darwin.kqueue
import platform.posix.EINTR
import platform.posix.O_EVTONLY
import platform.posix.close
import platform.posix.open
import platform.posix.posix_errno

private data class IosWatchEntrySnapshot(
    val isDir: Boolean,
    val mtimeMs: Double,
    val size: Long
)

private fun snapshotDirectory(dirPath: String): Map<String, IosWatchEntrySnapshot> {
    val entries = try {
        PlatformFs.readdirWithFileTypesSync(dirPath)
    } catch (_: KNodeSystemException) {
        return emptyMap()
    }
    val map = LinkedHashMap<String, IosWatchEntrySnapshot>(entries.size)
    for (entry in entries) {
        val childPath = PlatformFs.joinPath(dirPath, entry.name)
        val st = try {
            PlatformFs.lstatSync(childPath)
        } catch (_: KNodeSystemException) {
            continue
        }
        map[entry.name] = IosWatchEntrySnapshot(entry.isDirectory, st.mtimeMs, st.size)
    }
    return map
}

internal actual fun startAppleWatch(
    filename: String,
    options: KNodeFsWatchOptions,
    onEvent: (KNodeFsWatchEvent) -> Unit,
    onError: (Throwable) -> Unit
): FsWatchSession {
    if (options.recursive) {
        throw KNodeUnsupportedCapabilityException(
            capability = "fs.watch.recursive",
            message = "Recursive fs.watch is not supported on iOS"
        )
    }
    val st = PlatformFs.statSync(filename)
    val isDir = st.isDirectory
    val kq = kqueue()
    if (kq < 0) throw PlatformFs.watchError("kqueue", posix_errno(), filename)
    val vnodeFd = open(filename, O_EVTONLY)
    if (vnodeFd < 0) {
        val err = posix_errno()
        close(kq)
        throw PlatformFs.watchError("open", err, filename)
    }

    val stateLock = KNodePlatformLock()
    var closed = false
    var activeWaiters = 1
    var fdsClosed = false
    val leafName = filename.trimEnd('/').substringAfterLast('/').ifEmpty { filename }
    var lastSnapshot = if (isDir) snapshotDirectory(filename) else emptyMap()

    fun maybeCloseFds() {
        val closeNow = stateLock.withLock {
            if (closed && activeWaiters == 0 && !fdsClosed) {
                fdsClosed = true
                true
            } else {
                false
            }
        }
        if (closeNow) {
            close(vnodeFd)
            close(kq)
        }
    }

    memScoped {
        val changes = allocArray<kevent>(2)
        changes[0].ident = vnodeFd.convert()
        changes[0].filter = EVFILT_VNODE.convert()
        changes[0].flags = (EV_ADD or EV_ENABLE or EV_CLEAR).convert()
        changes[0].fflags = (NOTE_WRITE or NOTE_EXTEND or NOTE_ATTRIB or NOTE_RENAME or NOTE_DELETE).convert()
        changes[0].data = 0
        changes[0].udata = null

        changes[1].ident = 1u
        changes[1].filter = EVFILT_USER.convert()
        changes[1].flags = (EV_ADD or EV_ENABLE or EV_CLEAR).convert()
        changes[1].fflags = 0u
        changes[1].data = 0
        changes[1].udata = null

        if (kevent(kq, changes, 2, null, 0, null) < 0) {
            val err = posix_errno()
            close(vnodeFd)
            close(kq)
            throw PlatformFs.watchError("kevent", err, filename)
        }
    }

    PlatformFs.watchScope.launch {
        try {
            memScoped {
                val events = allocArray<kevent>(4)
                while (!stateLock.withLock { closed }) {
                    val count = kevent(kq, null, 0, events, 4, null)
                    if (count < 0) {
                        val err = posix_errno()
                        if (err == EINTR) continue
                        if (!stateLock.withLock { closed }) {
                            onError(PlatformFs.watchError("kevent", err, filename))
                        }
                        break
                    }
                    for (i in 0 until count) {
                        val ev = events[i]
                        if (ev.filter.toInt() == EVFILT_USER) {
                            break
                        }
                        val fflags = ev.fflags.toInt()
                        if (isDir) {
                            val next = snapshotDirectory(filename)
                            var emittedAny = false
                            for ((name, meta) in next) {
                                val prev = lastSnapshot[name]
                                if (prev == null) {
                                    onEvent(KNodeFsWatchEvent("rename", name))
                                    emittedAny = true
                                } else if (prev.mtimeMs != meta.mtimeMs || prev.size != meta.size) {
                                    onEvent(KNodeFsWatchEvent("change", name))
                                    emittedAny = true
                                }
                            }
                            for (name in lastSnapshot.keys) {
                                if (!next.containsKey(name)) {
                                    onEvent(KNodeFsWatchEvent("rename", name))
                                    emittedAny = true
                                }
                            }
                            lastSnapshot = next
                            if (!emittedAny) {
                                val evType = if ((fflags and (NOTE_DELETE or NOTE_RENAME)) != 0) "rename" else "change"
                                onEvent(KNodeFsWatchEvent(evType, leafName))
                            }
                        } else {
                            val evType = if ((fflags and (NOTE_DELETE or NOTE_RENAME)) != 0) "rename" else "change"
                            onEvent(KNodeFsWatchEvent(evType, leafName))
                        }
                    }
                    if (stateLock.withLock { closed }) break
                }
            }
        } finally {
            stateLock.withLock { activeWaiters-- }
            maybeCloseFds()
        }
    }

    return object : FsWatchSession {
        override fun close() {
            val doClose = stateLock.withLock {
                if (closed) false else {
                    closed = true
                    memScoped {
                        val trigger = alloc<kevent>()
                        trigger.ident = 1u
                        trigger.filter = EVFILT_USER.convert()
                        trigger.flags = 0u
                        trigger.fflags = NOTE_TRIGGER.convert()
                        trigger.data = 0
                        trigger.udata = null
                        kevent(kq, trigger.ptr, 1, null, 0, null)
                    }
                    true
                }
            }
            if (doClose) {
                maybeCloseFds()
            }
        }
    }
}
