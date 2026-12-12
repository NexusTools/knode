package com.nexustools.knode.daemon

import com.nexustools.knode.runtime.KNodePlatformLock

/**
 * Thread-safe newline splitter used to emit complete stdout/stderr lines and flush trailing
 * content on process exit.
 */
class DaemonLineSplitter(
    private val lock: KNodePlatformLock = KNodePlatformLock()
) {
    private val buffer = StringBuilder()

    fun appendAndExtractLines(chunkText: String): List<String> = lock.withLock {
        buffer.append(chunkText)
        val completed = mutableListOf<String>()
        while (true) {
            val nlIdx = buffer.indexOf("\n")
            if (nlIdx < 0) break
            val line = buffer.substring(0, nlIdx).trimEnd('\r')
            buffer.deleteRange(0, nlIdx + 1)
            completed.add(line)
        }
        completed
    }

    fun flushTail(): String? = lock.withLock {
        if (buffer.isEmpty()) null else buffer.toString().also { buffer.clear() }
    }
}
