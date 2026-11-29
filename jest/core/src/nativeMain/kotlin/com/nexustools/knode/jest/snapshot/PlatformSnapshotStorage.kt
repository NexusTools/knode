@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.nexustools.knode.jest.snapshot

import com.nexustools.knode.exception.KNodeException
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.posix.EEXIST
import platform.posix.F_OK
import platform.posix.access
import platform.posix.fclose
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fwrite
import platform.posix.posix_errno
import platform.posix.remove

internal actual object PlatformSnapshotStorage {
    actual fun readText(path: String): String? {
        val file = fopen(path, "rb") ?: return null
        try {
            val chunks = mutableListOf<ByteArray>()
            var total = 0
            val buffer = ByteArray(16384)
            while (true) {
                val readCount = buffer.usePinned { pinned ->
                    fread(pinned.addressOf(0), 1.convert(), buffer.size.convert(), file).toInt()
                }
                if (readCount <= 0) break
                chunks.add(if (readCount == buffer.size) buffer.copyOf() else buffer.copyOfRange(0, readCount))
                total += readCount
            }
            if (total == 0) return ""
            val combined = ByteArray(total)
            var offset = 0
            for (chunk in chunks) {
                chunk.copyInto(combined, destinationOffset = offset)
                offset += chunk.size
            }
            return combined.decodeToString()
        } finally {
            fclose(file)
        }
    }

    actual fun writeText(path: String, content: String) {
        ensureParentDirectories(path)
        val file = fopen(path, "wb")
            ?: throw KNodeException("Failed to open snapshot/report file for writing: $path (errno=${posix_errno()})")
        try {
            val bytes = content.encodeToByteArray()
            if (bytes.isNotEmpty()) {
                var offset = 0
                while (offset < bytes.size) {
                    val remaining = bytes.size - offset
                    val written = bytes.usePinned { pinned ->
                        fwrite(pinned.addressOf(offset), 1.convert(), remaining.convert(), file).toInt()
                    }
                    if (written <= 0) {
                        throw KNodeException("Failed to write snapshot/report file: $path (errno=${posix_errno()})")
                    }
                    offset += written
                }
            }
        } finally {
            fclose(file)
        }
    }

    actual fun exists(path: String): Boolean = access(path, F_OK) == 0

    actual fun delete(path: String): Boolean = remove(path) == 0

    actual fun resolveSnapshotPath(testFilePath: String, customDir: String?): String {
        val normalized = testFilePath.trim().ifEmpty { "default.spec.kt" }.replace('\\', '/')
        val lastSlash = normalized.lastIndexOf('/')
        val parent = if (lastSlash > 0) normalized.substring(0, lastSlash) else if (lastSlash == 0) "/" else ""
        val baseName = if (lastSlash >= 0) normalized.substring(lastSlash + 1) else normalized
        val fileName = "$baseName.snap"
        val snapDir = if (!customDir.isNullOrBlank()) {
            customDir.trimEnd('/', '\\')
        } else if (parent.isEmpty()) {
            "__snapshots__"
        } else if (parent == "/") {
            "/__snapshots__"
        } else {
            "$parent/__snapshots__"
        }
        return "$snapDir/$fileName"
    }

    private fun ensureParentDirectories(filePath: String) {
        val normalized = filePath.replace('\\', '/')
        val lastSlash = normalized.lastIndexOf('/')
        if (lastSlash <= 0) return
        val parent = normalized.substring(0, lastSlash)
        val segments = parent.split('/')
        val current = StringBuilder()
        for ((index, segment) in segments.withIndex()) {
            if (segment.isEmpty()) {
                if (index == 0) current.append('/')
                continue
            }
            if (current.isNotEmpty() && current[current.length - 1] != '/') {
                current.append('/')
            }
            current.append(segment)
            val candidate = current.toString()
            if (candidate.length == 2 && candidate[1] == ':') {
                // Windows drive root like "D:" does not need mkdir.
                continue
            }
            if (access(candidate, F_OK) != 0) {
                val res = nativePosixMkdir(candidate)
                if (res != 0 && posix_errno() != EEXIST && access(candidate, F_OK) != 0) {
                    throw KNodeException("Failed to create directory: $candidate (errno=${posix_errno()})")
                }
            }
        }
    }
}
