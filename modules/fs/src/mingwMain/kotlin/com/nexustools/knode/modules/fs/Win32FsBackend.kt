@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.modules.fs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.desktop.windows.Win32ErrorTranslator
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeFsConstants
import com.nexustools.knode.model.KNodeFsDirent
import com.nexustools.knode.model.KNodeFsStats
import com.nexustools.knode.model.KNodeFsWatchEvent
import com.nexustools.knode.model.KNodeFsWatchOptions
import com.nexustools.knode.promise.KNodePromise
import com.nexustools.knode.runtime.KNodePlatformLock
import com.nexustools.knode.system.io.KNodeIoDispatcher
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.UIntVar
import kotlinx.cinterop.UShortVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.get
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.plus
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readValue
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.toKString
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import platform.windows.BY_HANDLE_FILE_INFORMATION
import platform.windows.CREATE_ALWAYS
import platform.windows.CREATE_NEW
import platform.windows.CancelIoEx
import platform.windows.CloseHandle
import platform.windows.CopyFileW
import platform.windows.CreateDirectoryW
import platform.windows.CreateEventW
import platform.windows.CreateFileW
import platform.windows.CreateSymbolicLinkW
import platform.windows.DeleteFileW
import platform.windows.DeviceIoControl
import platform.windows.ERROR_ACCESS_DENIED
import platform.windows.ERROR_ALREADY_EXISTS
import platform.windows.ERROR_FILE_EXISTS
import platform.windows.ERROR_FILE_NOT_FOUND
import platform.windows.ERROR_HANDLE_EOF
import platform.windows.ERROR_INVALID_PARAMETER
import platform.windows.ERROR_IO_PENDING
import platform.windows.ERROR_NO_MORE_FILES
import platform.windows.ERROR_OPERATION_ABORTED
import platform.windows.ERROR_PATH_NOT_FOUND
import platform.windows.FALSE
import platform.windows.FILE_ACTION_ADDED
import platform.windows.FILE_ACTION_MODIFIED
import platform.windows.FILE_ACTION_REMOVED
import platform.windows.FILE_ACTION_RENAMED_NEW_NAME
import platform.windows.FILE_ACTION_RENAMED_OLD_NAME
import platform.windows.FILE_APPEND_DATA
import platform.windows.FILE_ATTRIBUTE_DIRECTORY
import platform.windows.FILE_ATTRIBUTE_NORMAL
import platform.windows.FILE_ATTRIBUTE_READONLY
import platform.windows.FILE_ATTRIBUTE_REPARSE_POINT
import platform.windows.FILE_BEGIN
import platform.windows.FILE_CURRENT
import platform.windows.FILE_END
import platform.windows.FILE_FLAG_BACKUP_SEMANTICS
import platform.windows.FILE_FLAG_OPEN_REPARSE_POINT
import platform.windows.FILE_FLAG_OVERLAPPED
import platform.windows.FILE_LIST_DIRECTORY
import platform.windows.FILE_NOTIFY_CHANGE_ATTRIBUTES
import platform.windows.FILE_NOTIFY_CHANGE_DIR_NAME
import platform.windows.FILE_NOTIFY_CHANGE_FILE_NAME
import platform.windows.FILE_NOTIFY_CHANGE_LAST_WRITE
import platform.windows.FILE_NOTIFY_CHANGE_SIZE
import platform.windows.FILE_SHARE_DELETE
import platform.windows.FILE_SHARE_READ
import platform.windows.FILE_SHARE_WRITE
import platform.windows.FlushFileBuffers
import platform.windows.FindClose
import platform.windows.FindFirstFileW
import platform.windows.FindNextFileW
import platform.windows.GENERIC_READ
import platform.windows.GENERIC_WRITE
import platform.windows.GetFileAttributesExW
import platform.windows.GetFileAttributesW
import platform.windows.GetFileInformationByHandle
import platform.windows.GetFinalPathNameByHandleW
import platform.windows.GetLastError
import platform.windows.GetOverlappedResult
import platform.windows.GET_FILEEX_INFO_LEVELS
import platform.windows.HANDLE
import platform.windows.HANDLEVar
import platform.windows.INFINITE
import platform.windows.INVALID_FILE_ATTRIBUTES
import platform.windows.INVALID_HANDLE_VALUE
import platform.windows.LARGE_INTEGER
import platform.windows.MOVEFILE_REPLACE_EXISTING
import platform.windows.MoveFileExW
import platform.windows.OPEN_ALWAYS
import platform.windows.OPEN_EXISTING
import platform.windows.OVERLAPPED
import platform.windows.ReadDirectoryChangesW
import platform.windows.ReadFile
import platform.windows.RemoveDirectoryW
import platform.windows.ResetEvent
import platform.windows.SetEndOfFile
import platform.windows.SetEvent
import platform.windows.SetFileAttributesW
import platform.windows.SetFilePointerEx
import platform.windows.Sleep
import platform.windows.TRUE
import platform.windows.TRUNCATE_EXISTING
import platform.windows.VOLUME_NAME_DOS
import platform.windows.WAIT_OBJECT_0
import platform.windows.WIN32_FILE_ATTRIBUTE_DATA
import platform.windows.WIN32_FIND_DATAW
import platform.windows.WaitForMultipleObjects
import platform.windows.WriteFile

internal class Win32FsBackend : FsPlatformBackend {
    private class OpenFileEntry(
        val handle: HANDLE,
        val append: Boolean,
        val ioLock: KNodePlatformLock = KNodePlatformLock()
    )

    private val tableLock = KNodePlatformLock()
    private var nextFd = 3
    private val openFiles = HashMap<Int, OpenFileEntry>()
    private val watchScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun readFileSync(path: String): ByteArray {
        val handle = CreateFileW(
            lpFileName = path,
            dwDesiredAccess = GENERIC_READ.toUInt(),
            dwShareMode = SHARE_ALL,
            lpSecurityAttributes = null,
            dwCreationDisposition = OPEN_EXISTING.toUInt(),
            dwFlagsAndAttributes = FILE_ATTRIBUTE_NORMAL.toUInt(),
            hTemplateFile = null
        )
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            throw Win32ErrorTranslator.toSystemException("open", GetLastError(), path)
        }
        try {
            return memScoped {
                val info = alloc<BY_HANDLE_FILE_INFORMATION>()
                if (GetFileInformationByHandle(handle, info.ptr) != 0 &&
                    (info.dwFileAttributes.toInt() and FILE_ATTRIBUTE_DIRECTORY) != 0
                ) {
                    throw KNodeSystemException("EISDIR", -21, "read", path = path, message = "EISDIR: illegal operation on a directory, read")
                }
                val chunks = mutableListOf<ByteArray>()
                val buf = ByteArray(65536)
                val readVar = alloc<UIntVar>()
                while (true) {
                    val ok = buf.usePinned { pin ->
                        ReadFile(handle, pin.addressOf(0), buf.size.toUInt(), readVar.ptr, null)
                    }
                    if (ok == 0) {
                        val err = GetLastError().toInt()
                        if (err == ERROR_HANDLE_EOF) break
                        throw Win32ErrorTranslator.toSystemException("read", err.toUInt(), path)
                    }
                    val count = readVar.value.toInt()
                    if (count <= 0) break
                    chunks.add(buf.copyOf(count))
                }
                combineChunks(chunks)
            }
        } finally {
            CloseHandle(handle)
        }
    }

    override fun writeFileSync(path: String, data: ByteArray, mode: Int) {
        val handle = CreateFileW(
            lpFileName = path,
            dwDesiredAccess = GENERIC_WRITE.toUInt(),
            dwShareMode = SHARE_ALL,
            lpSecurityAttributes = null,
            dwCreationDisposition = CREATE_ALWAYS.toUInt(),
            dwFlagsAndAttributes = FILE_ATTRIBUTE_NORMAL.toUInt(),
            hTemplateFile = null
        )
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            throw Win32ErrorTranslator.toSystemException("open", GetLastError(), path)
        }
        try {
            writeAllSync(handle, data, path)
        } finally {
            CloseHandle(handle)
        }
        if ((mode and 0x80) == 0) {
            chmodSync(path, mode)
        }
    }

    override fun appendFileSync(path: String, data: ByteArray) {
        val handle = CreateFileW(
            lpFileName = path,
            dwDesiredAccess = FILE_APPEND_DATA.toUInt(),
            dwShareMode = SHARE_ALL,
            lpSecurityAttributes = null,
            dwCreationDisposition = OPEN_ALWAYS.toUInt(),
            dwFlagsAndAttributes = FILE_ATTRIBUTE_NORMAL.toUInt(),
            hTemplateFile = null
        )
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            throw Win32ErrorTranslator.toSystemException("open", GetLastError(), path)
        }
        try {
            writeAllSync(handle, data, path)
        } finally {
            CloseHandle(handle)
        }
    }

    override fun accessSync(path: String, mode: Int) {
        memScoped {
            val data = alloc<WIN32_FILE_ATTRIBUTE_DATA>()
            if (GetFileAttributesExW(path, GET_FILEEX_INFO_LEVELS.GetFileExInfoStandard, data.ptr) == 0) {
                throw Win32ErrorTranslator.toSystemException("access", GetLastError(), path)
            }
            val attr = data.dwFileAttributes.toInt()
            if ((mode and KNodeFsConstants.W_OK) != 0 &&
                (attr and FILE_ATTRIBUTE_READONLY) != 0 &&
                (attr and FILE_ATTRIBUTE_DIRECTORY) == 0
            ) {
                throw KNodeSystemException("EACCES", -13, "access", path = path, message = "EACCES: permission denied, access '$path'")
            }
        }
    }

    override fun statSync(path: String): KNodeFsStats = memScoped {
        val data = alloc<WIN32_FILE_ATTRIBUTE_DATA>()
        if (GetFileAttributesExW(path, GET_FILEEX_INFO_LEVELS.GetFileExInfoStandard, data.ptr) == 0) {
            throw Win32ErrorTranslator.toSystemException("stat", GetLastError(), path)
        }
        val attr = data.dwFileAttributes.toInt()
        if ((attr and FILE_ATTRIBUTE_REPARSE_POINT) != 0) {
            val targetHandle = CreateFileW(
                lpFileName = path,
                dwDesiredAccess = 0u,
                dwShareMode = SHARE_ALL,
                lpSecurityAttributes = null,
                dwCreationDisposition = OPEN_EXISTING.toUInt(),
                dwFlagsAndAttributes = FILE_FLAG_BACKUP_SEMANTICS.toUInt(),
                hTemplateFile = null
            )
            if (targetHandle != null && targetHandle != INVALID_HANDLE_VALUE) {
                try {
                    return@memScoped statHandleInternal(targetHandle, path, forceFollow = true)
                } finally {
                    CloseHandle(targetHandle)
                }
            }
        }
        buildStatsFromAttributes(
            attr = attr,
            sizeHigh = data.nFileSizeHigh,
            sizeLow = data.nFileSizeLow,
            atimeHigh = data.ftLastAccessTime.dwHighDateTime,
            atimeLow = data.ftLastAccessTime.dwLowDateTime,
            mtimeHigh = data.ftLastWriteTime.dwHighDateTime,
            mtimeLow = data.ftLastWriteTime.dwLowDateTime,
            ctimeHigh = data.ftCreationTime.dwHighDateTime,
            ctimeLow = data.ftCreationTime.dwLowDateTime,
            isSymlink = false
        )
    }

    override fun lstatSync(path: String): KNodeFsStats = memScoped {
        val data = alloc<WIN32_FILE_ATTRIBUTE_DATA>()
        if (GetFileAttributesExW(path, GET_FILEEX_INFO_LEVELS.GetFileExInfoStandard, data.ptr) == 0) {
            throw Win32ErrorTranslator.toSystemException("lstat", GetLastError(), path)
        }
        val attr = data.dwFileAttributes.toInt()
        val isLink = (attr and FILE_ATTRIBUTE_REPARSE_POINT) != 0
        buildStatsFromAttributes(
            attr = attr,
            sizeHigh = data.nFileSizeHigh,
            sizeLow = data.nFileSizeLow,
            atimeHigh = data.ftLastAccessTime.dwHighDateTime,
            atimeLow = data.ftLastAccessTime.dwLowDateTime,
            mtimeHigh = data.ftLastWriteTime.dwHighDateTime,
            mtimeLow = data.ftLastWriteTime.dwLowDateTime,
            ctimeHigh = data.ftCreationTime.dwHighDateTime,
            ctimeLow = data.ftCreationTime.dwLowDateTime,
            isSymlink = isLink
        )
    }

    override fun mkdirSync(path: String, mode: Int) {
        if (CreateDirectoryW(path, null) == 0) {
            throw Win32ErrorTranslator.toSystemException("mkdir", GetLastError(), path)
        }
    }

    override fun createTempDirectorySync(candidatePath: String): Boolean {
        if (CreateDirectoryW(candidatePath, null) != 0) return true
        val err = GetLastError().toInt()
        if (err == ERROR_ALREADY_EXISTS || err == ERROR_FILE_EXISTS) return false
        throw Win32ErrorTranslator.toSystemException("mkdtemp", err.toUInt(), candidatePath)
    }

    override fun readdirWithFileTypesSync(path: String): List<KNodeFsDirent> = memScoped {
        val pattern = joinPath(path, "*")
        val findData = alloc<WIN32_FIND_DATAW>()
        val handle = FindFirstFileW(pattern, findData.ptr)
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            val st = statSync(path)
            if (!st.isDirectory) {
                throw KNodeSystemException("ENOTDIR", -20, "scandir", path = path)
            }
            val err = GetLastError().toInt()
            if (err == ERROR_NO_MORE_FILES || err == ERROR_FILE_NOT_FOUND) return@memScoped emptyList()
            throw Win32ErrorTranslator.toSystemException("scandir", err.toUInt(), path)
        }
        val entries = mutableListOf<KNodeFsDirent>()
        try {
            while (true) {
                val name = findData.cFileName.toKString()
                if (name != "." && name != "..") {
                    val attr = findData.dwFileAttributes.toInt()
                    val isLink = (attr and FILE_ATTRIBUTE_REPARSE_POINT) != 0
                    val isDir = !isLink && (attr and FILE_ATTRIBUTE_DIRECTORY) != 0
                    entries.add(
                        KNodeFsDirent(
                            name = name,
                            parentPath = path,
                            isFile = !isLink && !isDir,
                            isDirectory = isDir,
                            isSymbolicLink = isLink
                        )
                    )
                }
                if (FindNextFileW(handle, findData.ptr) == 0) {
                    val err = GetLastError().toInt()
                    if (err == ERROR_NO_MORE_FILES) break
                    throw Win32ErrorTranslator.toSystemException("scandir", err.toUInt(), path)
                }
            }
        } finally {
            FindClose(handle)
        }
        entries
    }

    override fun unlinkSync(path: String) {
        val attr = GetFileAttributesW(path)
        if (attr == INVALID_FILE_ATTRIBUTES) {
            throw Win32ErrorTranslator.toSystemException("unlink", GetLastError(), path)
        }
        val flags = attr.toInt()
        val isReparseDir = (flags and FILE_ATTRIBUTE_DIRECTORY) != 0 && (flags and FILE_ATTRIBUTE_REPARSE_POINT) != 0
        if ((flags and FILE_ATTRIBUTE_DIRECTORY) != 0 && !isReparseDir) {
            throw KNodeSystemException("EPERM", -1, "unlink", path = path, message = "EPERM: operation not permitted, unlink '$path'")
        }
        val ok = if (isReparseDir) RemoveDirectoryW(path) else DeleteFileW(path)
        if (ok == 0) {
            throw Win32ErrorTranslator.toSystemException("unlink", GetLastError(), path)
        }
    }

    override fun rmdirSync(path: String) {
        if (RemoveDirectoryW(path) == 0) {
            throw Win32ErrorTranslator.toSystemException("rmdir", GetLastError(), path)
        }
    }

    override fun renameSync(oldPath: String, newPath: String) {
        if (MoveFileExW(oldPath, newPath, MOVEFILE_REPLACE_EXISTING.toUInt()) == 0) {
            throw Win32ErrorTranslator.toSystemException("rename", GetLastError(), oldPath, newPath)
        }
    }

    override fun copyFileSync(src: String, dest: String, exclusive: Boolean) {
        if (CopyFileW(src, dest, if (exclusive) TRUE else FALSE) == 0) {
            throw Win32ErrorTranslator.toSystemException("copyfile", GetLastError(), src, dest)
        }
    }

    override fun symlinkSync(target: String, path: String, type: String?) {
        val normTarget = target.replace('/', '\\')
        val isDir = when (type) {
            "dir", "junction" -> true
            "file" -> false
            else -> {
                val attr = GetFileAttributesW(normTarget)
                attr != INVALID_FILE_ATTRIBUTES && (attr.toInt() and FILE_ATTRIBUTE_DIRECTORY) != 0
            }
        }
        val baseFlag = if (isDir) 1u else 0u
        val unprivileged = baseFlag or 2u // SYMBOLIC_LINK_FLAG_ALLOW_UNPRIVILEGED_CREATE
        val ok = CreateSymbolicLinkW(path, normTarget, unprivileged)
        if (ok.toInt() != 0) return
        val err = GetLastError().toInt()
        if (err == ERROR_INVALID_PARAMETER) {
            val fallback = CreateSymbolicLinkW(path, normTarget, baseFlag)
            if (fallback.toInt() != 0) return
            throw Win32ErrorTranslator.toSystemException("symlink", GetLastError(), target, path)
        }
        throw Win32ErrorTranslator.toSystemException("symlink", err.toUInt(), target, path)
    }

    override fun readlinkSync(path: String): String {
        val handle = CreateFileW(
            lpFileName = path,
            dwDesiredAccess = 0u,
            dwShareMode = SHARE_ALL,
            lpSecurityAttributes = null,
            dwCreationDisposition = OPEN_EXISTING.toUInt(),
            dwFlagsAndAttributes = FILE_FLAG_BACKUP_SEMANTICS.toUInt() or FILE_FLAG_OPEN_REPARSE_POINT.toUInt(),
            hTemplateFile = null
        )
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            throw Win32ErrorTranslator.toSystemException("readlink", GetLastError(), path)
        }
        try {
            return memScoped {
                val outBuf = allocArray<UByteVar>(16384)
                val bytesReturned = alloc<UIntVar>()
                val ok = DeviceIoControl(
                    hDevice = handle,
                    dwIoControlCode = FSCTL_GET_REPARSE_POINT,
                    lpInBuffer = null,
                    nInBufferSize = 0u,
                    lpOutBuffer = outBuf,
                    nOutBufferSize = 16384u,
                    lpBytesReturned = bytesReturned.ptr,
                    lpOverlapped = null
                )
                if (ok == 0) {
                    throw Win32ErrorTranslator.toSystemException("readlink", GetLastError(), path)
                }
                parseReparseTarget(outBuf, bytesReturned.value.toInt(), path)
            }
        } finally {
            CloseHandle(handle)
        }
    }

    override fun realpathSync(path: String): String {
        val handle = CreateFileW(
            lpFileName = path,
            dwDesiredAccess = 0u,
            dwShareMode = SHARE_ALL,
            lpSecurityAttributes = null,
            dwCreationDisposition = OPEN_EXISTING.toUInt(),
            dwFlagsAndAttributes = FILE_FLAG_BACKUP_SEMANTICS.toUInt(),
            hTemplateFile = null
        )
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            throw Win32ErrorTranslator.toSystemException("realpath", GetLastError(), path)
        }
        try {
            return memScoped {
                val buf = allocArray<UShortVar>(32768)
                val len = GetFinalPathNameByHandleW(handle, buf, 32768u, VOLUME_NAME_DOS.toUInt())
                if (len == 0u || len >= 32768u) {
                    throw Win32ErrorTranslator.toSystemException("realpath", GetLastError(), path)
                }
                val raw = buf.toKString()
                when {
                    raw.startsWith("\\\\?\\UNC\\", ignoreCase = true) -> "\\\\" + raw.substring(8)
                    raw.startsWith("\\\\?\\") -> raw.substring(4)
                    else -> raw
                }
            }
        } finally {
            CloseHandle(handle)
        }
    }

    override fun chmodSync(path: String, mode: Int) {
        val attr = GetFileAttributesW(path)
        if (attr == INVALID_FILE_ATTRIBUTES) {
            throw Win32ErrorTranslator.toSystemException("chmod", GetLastError(), path)
        }
        val writable = (mode and 0x80) != 0
        val nextAttr = if (writable) {
            attr and FILE_ATTRIBUTE_READONLY.toUInt().inv()
        } else {
            attr or FILE_ATTRIBUTE_READONLY.toUInt()
        }
        if (SetFileAttributesW(path, nextAttr) == 0) {
            throw Win32ErrorTranslator.toSystemException("chmod", GetLastError(), path)
        }
    }

    override fun chownSync(path: String, uid: Int, gid: Int) {
        if (GetFileAttributesW(path) == INVALID_FILE_ATTRIBUTES) {
            throw Win32ErrorTranslator.toSystemException("chown", GetLastError(), path)
        }
    }

    override fun truncatePathSync(path: String, length: Long) {
        val handle = CreateFileW(
            lpFileName = path,
            dwDesiredAccess = GENERIC_WRITE.toUInt(),
            dwShareMode = SHARE_ALL,
            lpSecurityAttributes = null,
            dwCreationDisposition = OPEN_EXISTING.toUInt(),
            dwFlagsAndAttributes = FILE_ATTRIBUTE_NORMAL.toUInt(),
            hTemplateFile = null
        )
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            throw Win32ErrorTranslator.toSystemException("truncate", GetLastError(), path)
        }
        try {
            truncateHandleSync(handle, length, path)
        } finally {
            CloseHandle(handle)
        }
    }

    override fun openSync(path: String, flags: FsOpenFlags, mode: Int): Int {
        val access = when {
            flags.append && flags.read -> GENERIC_READ.toUInt() or FILE_APPEND_DATA.toUInt()
            flags.append -> FILE_APPEND_DATA.toUInt()
            flags.read && flags.write -> GENERIC_READ.toUInt() or GENERIC_WRITE.toUInt()
            flags.write -> GENERIC_WRITE.toUInt()
            else -> GENERIC_READ.toUInt()
        }
        val disp = when {
            flags.create && flags.exclusive -> CREATE_NEW
            flags.create && flags.truncate -> CREATE_ALWAYS
            flags.create -> OPEN_ALWAYS
            flags.truncate -> TRUNCATE_EXISTING
            else -> OPEN_EXISTING
        }
        val handle = CreateFileW(
            lpFileName = path,
            dwDesiredAccess = access,
            dwShareMode = SHARE_ALL,
            lpSecurityAttributes = null,
            dwCreationDisposition = disp.toUInt(),
            dwFlagsAndAttributes = FILE_ATTRIBUTE_NORMAL.toUInt(),
            hTemplateFile = null
        )
        if (handle == null || handle == INVALID_HANDLE_VALUE) {
            throw Win32ErrorTranslator.toSystemException("open", GetLastError(), path)
        }
        return tableLock.withLock {
            val fd = nextFd++
            openFiles[fd] = OpenFileEntry(handle, append = flags.append)
            fd
        }
    }

    override fun closeSync(fd: Int) {
        val entry = tableLock.withLock { openFiles.remove(fd) }
            ?: throw KNodeSystemException("EBADF", -9, "close", message = "Bad file descriptor: $fd")
        if (CloseHandle(entry.handle) == 0) {
            throw Win32ErrorTranslator.toSystemException("close", GetLastError())
        }
    }

    override fun readSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int {
        val entry = getEntry(fd, "read")
        if (length == 0) return 0
        return entry.ioLock.withLock {
            memScoped {
                var savedPos: Long? = null
                if (position != null) {
                    val cur = alloc<LARGE_INTEGER>()
                    val zero = alloc<LARGE_INTEGER>()
                    zero.QuadPart = 0L
                    if (SetFilePointerEx(entry.handle, zero.readValue(), cur.ptr, FILE_CURRENT.toUInt()) != 0) {
                        savedPos = cur.QuadPart
                    }
                    val target = alloc<LARGE_INTEGER>()
                    target.QuadPart = position.coerceAtLeast(0L)
                    if (SetFilePointerEx(entry.handle, target.readValue(), null, FILE_BEGIN.toUInt()) == 0) {
                        throw Win32ErrorTranslator.toSystemException("read", GetLastError())
                    }
                }
                try {
                    val bytesRead = alloc<UIntVar>()
                    val ok = buffer.backing.usePinned { pin ->
                        ReadFile(entry.handle, pin.addressOf(buffer.byteOffset + offset), length.toUInt(), bytesRead.ptr, null)
                    }
                    if (ok == 0) {
                        val err = GetLastError().toInt()
                        if (err == ERROR_HANDLE_EOF) return@withLock 0
                        throw Win32ErrorTranslator.toSystemException("read", err.toUInt())
                    }
                    bytesRead.value.toInt()
                } finally {
                    if (savedPos != null) {
                        val restore = alloc<LARGE_INTEGER>()
                        restore.QuadPart = savedPos
                        SetFilePointerEx(entry.handle, restore.readValue(), null, FILE_BEGIN.toUInt())
                    }
                }
            }
        }
    }

    override fun writeSync(fd: Int, buffer: KNodeBuffer, offset: Int, length: Int, position: Long?): Int {
        val entry = getEntry(fd, "write")
        if (length == 0) return 0
        return entry.ioLock.withLock {
            memScoped {
                var savedPos: Long? = null
                if (position != null) {
                    val cur = alloc<LARGE_INTEGER>()
                    val zero = alloc<LARGE_INTEGER>()
                    zero.QuadPart = 0L
                    if (SetFilePointerEx(entry.handle, zero.readValue(), cur.ptr, FILE_CURRENT.toUInt()) != 0) {
                        savedPos = cur.QuadPart
                    }
                    val target = alloc<LARGE_INTEGER>()
                    target.QuadPart = position.coerceAtLeast(0L)
                    if (SetFilePointerEx(entry.handle, target.readValue(), null, FILE_BEGIN.toUInt()) == 0) {
                        throw Win32ErrorTranslator.toSystemException("write", GetLastError())
                    }
                } else if (entry.append) {
                    val zero = alloc<LARGE_INTEGER>()
                    zero.QuadPart = 0L
                    SetFilePointerEx(entry.handle, zero.readValue(), null, FILE_END.toUInt())
                }
                try {
                    val bytesWritten = alloc<UIntVar>()
                    val ok = buffer.backing.usePinned { pin ->
                        WriteFile(entry.handle, pin.addressOf(buffer.byteOffset + offset), length.toUInt(), bytesWritten.ptr, null)
                    }
                    if (ok == 0) {
                        throw Win32ErrorTranslator.toSystemException("write", GetLastError())
                    }
                    bytesWritten.value.toInt()
                } finally {
                    if (savedPos != null) {
                        val restore = alloc<LARGE_INTEGER>()
                        restore.QuadPart = savedPos
                        SetFilePointerEx(entry.handle, restore.readValue(), null, FILE_BEGIN.toUInt())
                    }
                }
            }
        }
    }

    override fun statFdSync(fd: Int): KNodeFsStats {
        val entry = getEntry(fd, "fstat")
        return statHandleInternal(entry.handle, path = null, forceFollow = true)
    }

    override fun truncateFdSync(fd: Int, length: Long) {
        val entry = getEntry(fd, "ftruncate")
        entry.ioLock.withLock {
            truncateHandleSync(entry.handle, length, path = null)
        }
    }

    override fun syncFdSync(fd: Int, dataOnly: Boolean) {
        val entry = getEntry(fd, "fsync")
        if (FlushFileBuffers(entry.handle) == 0) {
            throw Win32ErrorTranslator.toSystemException(if (dataOnly) "fdatasync" else "fsync", GetLastError())
        }
    }

    override fun startWatch(
        filename: String,
        options: KNodeFsWatchOptions,
        onEvent: (KNodeFsWatchEvent) -> Unit,
        onError: (Throwable) -> Unit
    ): FsWatchSession {
        val st = statSync(filename)
        val dirPath = if (st.isDirectory) filename else (parentDirectory(filename) ?: ".")
        val targetLeaf = if (st.isDirectory) null else filename.replace('/', '\\').substringAfterLast('\\')
        val dirHandle = CreateFileW(
            lpFileName = dirPath,
            dwDesiredAccess = FILE_LIST_DIRECTORY.toUInt(),
            dwShareMode = SHARE_ALL,
            lpSecurityAttributes = null,
            dwCreationDisposition = OPEN_EXISTING.toUInt(),
            dwFlagsAndAttributes = FILE_FLAG_BACKUP_SEMANTICS.toUInt() or FILE_FLAG_OVERLAPPED.toUInt(),
            hTemplateFile = null
        )
        if (dirHandle == null || dirHandle == INVALID_HANDLE_VALUE) {
            throw Win32ErrorTranslator.toSystemException("watch", GetLastError(), filename)
        }
        val watchEvent = CreateEventW(null, TRUE, FALSE, null)
            ?: throw Win32ErrorTranslator.toSystemException("CreateEventW", GetLastError(), filename)
        val closeEvent = CreateEventW(null, TRUE, FALSE, null)
            ?: throw Win32ErrorTranslator.toSystemException("CreateEventW", GetLastError(), filename)

        val stateLock = KNodePlatformLock()
        var closed = false
        var activeWaiters = 1
        var handlesClosed = false

        fun maybeCloseHandles() {
            val closeNow = stateLock.withLock {
                if (closed && activeWaiters == 0 && !handlesClosed) {
                    handlesClosed = true
                    true
                } else {
                    false
                }
            }
            if (closeNow) {
                CloseHandle(dirHandle)
                CloseHandle(watchEvent)
                CloseHandle(closeEvent)
            }
        }

        val notifyFilter = (
            FILE_NOTIFY_CHANGE_FILE_NAME or
                FILE_NOTIFY_CHANGE_DIR_NAME or
                FILE_NOTIFY_CHANGE_ATTRIBUTES or
                FILE_NOTIFY_CHANGE_SIZE or
                FILE_NOTIFY_CHANGE_LAST_WRITE
            ).toUInt()

        watchScope.launch {
            try {
                memScoped {
                    val buf = allocArray<UByteVar>(32768)
                    val bytesReturned = alloc<UIntVar>()
                    val ov = alloc<OVERLAPPED>()
                    ov.hEvent = watchEvent
                    val handles = allocArray<HANDLEVar>(2)
                    handles[0] = watchEvent
                    handles[1] = closeEvent
                    while (!stateLock.withLock { closed }) {
                        ResetEvent(watchEvent)
                        val started = ReadDirectoryChangesW(
                            hDirectory = dirHandle,
                            lpBuffer = buf,
                            nBufferLength = 32768u,
                            bWatchSubtree = if (st.isDirectory && options.recursive) TRUE else FALSE,
                            dwNotifyFilter = notifyFilter,
                            lpBytesReturned = bytesReturned.ptr,
                            lpOverlapped = ov.ptr,
                            lpCompletionRoutine = null
                        )
                        if (started == 0) {
                            val err = GetLastError().toInt()
                            if (stateLock.withLock { closed } || err == ERROR_OPERATION_ABORTED) break
                            onError(Win32ErrorTranslator.toSystemException("ReadDirectoryChangesW", err.toUInt(), filename))
                            break
                        }
                        val waitRes = WaitForMultipleObjects(2u, handles, FALSE, INFINITE)
                        if (waitRes != WAIT_OBJECT_0.toUInt() || stateLock.withLock { closed }) {
                            CancelIoEx(dirHandle, ov.ptr)
                            break
                        }
                        val transferred = alloc<UIntVar>()
                        if (GetOverlappedResult(dirHandle, ov.ptr, transferred.ptr, FALSE) == 0) {
                            val err = GetLastError().toInt()
                            if (stateLock.withLock { closed } || err == ERROR_OPERATION_ABORTED) break
                            onError(Win32ErrorTranslator.toSystemException("ReadDirectoryChangesW", err.toUInt(), filename))
                            break
                        }
                        val totalBytes = transferred.value.toInt()
                        if (totalBytes > 0) {
                            var offset = 0
                            while (offset + 12 <= totalBytes) {
                                val nextOff = readUIntLE(buf, offset).toInt()
                                val action = readUIntLE(buf, offset + 4).toInt()
                                val nameBytes = readUIntLE(buf, offset + 8).toInt()
                                val charCount = nameBytes / 2
                                val namePtr = (buf + offset + 12)!!.reinterpret<UShortVar>()
                                val name = buildString(charCount) {
                                    for (i in 0 until charCount) {
                                        append(Char(namePtr[i].toInt()))
                                    }
                                }.replace('\\', '/')
                                val evType = when (action) {
                                    FILE_ACTION_MODIFIED -> "change"
                                    FILE_ACTION_ADDED, FILE_ACTION_REMOVED,
                                    FILE_ACTION_RENAMED_OLD_NAME, FILE_ACTION_RENAMED_NEW_NAME -> "rename"
                                    else -> "change"
                                }
                                if (targetLeaf == null || name.substringAfterLast('/') == targetLeaf) {
                                    onEvent(KNodeFsWatchEvent(eventType = evType, filename = name))
                                }
                                if (nextOff <= 0) break
                                offset += nextOff
                            }
                        }
                    }
                }
            } finally {
                stateLock.withLock { activeWaiters-- }
                maybeCloseHandles()
            }
        }

        return object : FsWatchSession {
            override fun close() {
                val doClose = stateLock.withLock {
                    if (closed) false else {
                        closed = true
                        true
                    }
                }
                if (doClose) {
                    SetEvent(closeEvent)
                    CancelIoEx(dirHandle, null)
                    maybeCloseHandles()
                }
            }
        }
    }

    override fun <T> submitAsync(work: () -> T): KNodePromise<T> =
        KNodeIoDispatcher.shared.submit(KNodeEventLoop.current(), work)

    override fun sleepMsSync(ms: Long) {
        Sleep(ms.coerceAtLeast(0L).toUInt())
    }

    override fun joinPath(parent: String, child: String): String {
        if (parent.isEmpty()) return child
        if (child.isEmpty()) return parent
        return parent.trimEnd('\\', '/') + "\\" + child.trimStart('\\', '/')
    }

    override fun parentDirectory(path: String): String? {
        val norm = path.replace('/', '\\').trimEnd('\\')
        if (norm.length <= 2 && norm.endsWith(':')) return null
        val idx = norm.lastIndexOf('\\')
        if (idx < 0) return null
        if (idx == 0) return "\\"
        val prefix = norm.substring(0, idx)
        return if (prefix.length == 2 && prefix[1] == ':') "$prefix\\" else prefix
    }

    private fun getEntry(fd: Int, syscall: String): OpenFileEntry =
        tableLock.withLock { openFiles[fd] }
            ?: throw KNodeSystemException("EBADF", -9, syscall, message = "Bad file descriptor: $fd")

    private fun writeAllSync(handle: HANDLE, data: ByteArray, path: String) {
        if (data.isEmpty()) return
        memScoped {
            val writtenVar = alloc<UIntVar>()
            var offset = 0
            data.usePinned { pin ->
                while (offset < data.size) {
                    val ok = WriteFile(handle, pin.addressOf(offset), (data.size - offset).toUInt(), writtenVar.ptr, null)
                    if (ok == 0) {
                        throw Win32ErrorTranslator.toSystemException("write", GetLastError(), path)
                    }
                    val step = writtenVar.value.toInt()
                    if (step <= 0) break
                    offset += step
                }
            }
        }
    }

    private fun truncateHandleSync(handle: HANDLE, length: Long, path: String?) = memScoped {
        val target = alloc<LARGE_INTEGER>()
        target.QuadPart = length.coerceAtLeast(0L)
        if (SetFilePointerEx(handle, target.readValue(), null, FILE_BEGIN.toUInt()) == 0) {
            throw Win32ErrorTranslator.toSystemException("truncate", GetLastError(), path)
        }
        if (SetEndOfFile(handle) == 0) {
            throw Win32ErrorTranslator.toSystemException("truncate", GetLastError(), path)
        }
    }

    private fun statHandleInternal(handle: HANDLE, path: String?, forceFollow: Boolean): KNodeFsStats = memScoped {
        val info = alloc<BY_HANDLE_FILE_INFORMATION>()
        if (GetFileInformationByHandle(handle, info.ptr) == 0) {
            throw Win32ErrorTranslator.toSystemException("fstat", GetLastError(), path)
        }
        val attr = info.dwFileAttributes.toInt()
        val isLink = !forceFollow && (attr and FILE_ATTRIBUTE_REPARSE_POINT) != 0
        buildStatsFromAttributes(
            attr = attr,
            sizeHigh = info.nFileSizeHigh,
            sizeLow = info.nFileSizeLow,
            atimeHigh = info.ftLastAccessTime.dwHighDateTime,
            atimeLow = info.ftLastAccessTime.dwLowDateTime,
            mtimeHigh = info.ftLastWriteTime.dwHighDateTime,
            mtimeLow = info.ftLastWriteTime.dwLowDateTime,
            ctimeHigh = info.ftCreationTime.dwHighDateTime,
            ctimeLow = info.ftCreationTime.dwLowDateTime,
            isSymlink = isLink,
            dev = info.dwVolumeSerialNumber.toLong(),
            nlink = info.nNumberOfLinks.toLong()
        )
    }

    private fun buildStatsFromAttributes(
        attr: Int,
        sizeHigh: UInt,
        sizeLow: UInt,
        atimeHigh: UInt,
        atimeLow: UInt,
        mtimeHigh: UInt,
        mtimeLow: UInt,
        ctimeHigh: UInt,
        ctimeLow: UInt,
        isSymlink: Boolean,
        dev: Long = 0L,
        nlink: Long = 1L
    ): KNodeFsStats {
        val isDir = !isSymlink && (attr and FILE_ATTRIBUTE_DIRECTORY) != 0
        val isFile = !isSymlink && !isDir
        val readonly = (attr and FILE_ATTRIBUTE_READONLY) != 0
        val typeBits = when {
            isSymlink -> 0xA000
            isDir -> 0x4000
            else -> 0x8000
        }
        val permBits = if (readonly) 0x124 else if (isDir) 0x1FF else 0x1B6
        val size = if (isFile) ((sizeHigh.toLong() shl 32) or (sizeLow.toLong() and 0xFFFFFFFFL)) else 0L
        val atimeMs = fileTimeToEpochMs(atimeHigh, atimeLow)
        val mtimeMs = fileTimeToEpochMs(mtimeHigh, mtimeLow)
        val btimeMs = fileTimeToEpochMs(ctimeHigh, ctimeLow)
        return KNodeFsStats(
            isFile = isFile,
            isDirectory = isDir,
            isSymbolicLink = isSymlink,
            dev = dev,
            mode = typeBits or permBits,
            nlink = nlink,
            size = size,
            atimeMs = atimeMs,
            mtimeMs = mtimeMs,
            ctimeMs = mtimeMs,
            birthtimeMs = btimeMs
        )
    }

    private fun fileTimeToEpochMs(high: UInt, low: UInt): Double {
        val ticks = (high.toLong() shl 32) or (low.toLong() and 0xFFFFFFFFL)
        if (ticks == 0L) return 0.0
        return (ticks - 116444736000000000L) / 10000.0
    }

    private fun parseReparseTarget(buf: CPointer<UByteVar>, totalBytes: Int, path: String): String {
        if (totalBytes < 16) {
            throw KNodeSystemException("EINVAL", -22, "readlink", path = path, message = "Invalid reparse buffer")
        }
        val tag = readUIntLE(buf, 0)
        val subOffsetBytes = readUShortLE(buf, 8)
        val subLenBytes = readUShortLE(buf, 10)
        val printOffsetBytes = readUShortLE(buf, 12)
        val printLenBytes = readUShortLE(buf, 14)
        val pathBufferBase = when (tag) {
            0xA000000Cu -> 20 // IO_REPARSE_TAG_SYMLINK (+4 bytes Flags)
            0xA0000003u -> 16 // IO_REPARSE_TAG_MOUNT_POINT
            else -> throw KNodeSystemException("EINVAL", -22, "readlink", path = path, message = "Unsupported reparse tag 0x${tag.toString(16)}")
        }
        val (off, len) = if (printLenBytes > 0) (printOffsetBytes to printLenBytes) else (subOffsetBytes to subLenBytes)
        val charCount = len / 2
        val start = pathBufferBase + off
        val raw = buildString(charCount) {
            for (i in 0 until charCount) {
                append(Char(readUShortLE(buf, start + i * 2)))
            }
        }
        return if (raw.startsWith("\\??\\")) raw.substring(4) else raw
    }

    private fun readUShortLE(buf: CPointer<UByteVar>, offset: Int): Int =
        (buf[offset].toInt() and 0xFF) or ((buf[offset + 1].toInt() and 0xFF) shl 8)

    private fun readUIntLE(buf: CPointer<UByteVar>, offset: Int): UInt =
        ((buf[offset].toUInt() and 0xFFu) or
            ((buf[offset + 1].toUInt() and 0xFFu) shl 8) or
            ((buf[offset + 2].toUInt() and 0xFFu) shl 16) or
            ((buf[offset + 3].toUInt() and 0xFFu) shl 24))

    private fun combineChunks(chunks: List<ByteArray>): ByteArray {
        val total = chunks.sumOf { it.size }
        val out = ByteArray(total)
        var off = 0
        for (c in chunks) {
            c.copyInto(out, off)
            off += c.size
        }
        return out
    }

    private companion object {
        private val SHARE_ALL: UInt = FILE_SHARE_READ.toUInt() or FILE_SHARE_WRITE.toUInt() or FILE_SHARE_DELETE.toUInt()
        private const val FSCTL_GET_REPARSE_POINT: UInt = 0x000900A8u
    }
}
