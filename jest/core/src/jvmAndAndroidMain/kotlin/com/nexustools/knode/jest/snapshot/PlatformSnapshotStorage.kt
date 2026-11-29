package com.nexustools.knode.jest.snapshot

import java.io.File

internal actual object PlatformSnapshotStorage {
    actual fun readText(path: String): String? {
        val file = File(path)
        if (!file.isFile) return null
        return file.readText(Charsets.UTF_8)
    }

    actual fun writeText(path: String, content: String) {
        val file = File(path).absoluteFile
        file.parentFile?.mkdirs()
        file.writeText(content, Charsets.UTF_8)
    }

    actual fun exists(path: String): Boolean = File(path).exists()

    actual fun delete(path: String): Boolean {
        val file = File(path)
        return if (file.exists()) file.delete() else false
    }

    actual fun resolveSnapshotPath(testFilePath: String, customDir: String?): String {
        val normalized = testFilePath.trim().ifEmpty { "default.spec.kt" }
        val file = File(normalized)
        val fileName = "${file.name}.snap"
        val snapDir = if (!customDir.isNullOrBlank()) {
            File(customDir)
        } else {
            val parent = file.parentFile
            if (parent != null) File(parent, "__snapshots__") else File("__snapshots__")
        }
        return File(snapDir, fileName).path
    }
}
