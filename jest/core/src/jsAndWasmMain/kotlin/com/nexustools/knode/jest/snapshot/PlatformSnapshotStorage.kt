package com.nexustools.knode.jest.snapshot

import com.nexustools.knode.jest.runner.JestJsPlatformBridge

internal actual object PlatformSnapshotStorage {
    private val inMemorySnapshots = linkedMapOf<String, String>()

    actual fun readText(path: String): String? {
        val disk = JestJsPlatformBridge.fsReadText(path)
        if (disk != null) return disk
        return inMemorySnapshots[normalizeKey(path)]
    }

    actual fun writeText(path: String, content: String) {
        if (!JestJsPlatformBridge.fsWriteText(path, content) || !JestJsPlatformBridge.isNodeJs()) {
            inMemorySnapshots[normalizeKey(path)] = content
        }
    }

    actual fun exists(path: String): Boolean {
        val disk = JestJsPlatformBridge.fsExists(path)
        if (disk != null) return disk
        return inMemorySnapshots.containsKey(normalizeKey(path))
    }

    actual fun delete(path: String): Boolean {
        val disk = JestJsPlatformBridge.fsDelete(path)
        if (disk != null) return disk
        return inMemorySnapshots.remove(normalizeKey(path)) != null
    }

    actual fun resolveSnapshotPath(testFilePath: String, customDir: String?): String {
        val nodeResolved = JestJsPlatformBridge.fsResolveSnapshotPath(testFilePath, customDir)
        if (nodeResolved != null) return nodeResolved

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

    private fun normalizeKey(path: String): String = path.replace('\\', '/')
}
