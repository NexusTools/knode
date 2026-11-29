package com.nexustools.knode.jest.snapshot

/**
 * Internal cross-platform file persistence contract for Jest snapshots and reports,
 * avoiding a circular dependency on `:modules:fs`.
 */
internal expect object PlatformSnapshotStorage {
    fun readText(path: String): String?
    fun writeText(path: String, content: String)
    fun exists(path: String): Boolean
    fun delete(path: String): Boolean
    fun resolveSnapshotPath(testFilePath: String, customDir: String? = null): String
}
