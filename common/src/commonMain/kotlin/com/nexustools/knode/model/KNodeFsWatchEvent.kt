package com.nexustools.knode.model

/**
 * File system change notification emitted by `fs.watch`.
 */
data class KNodeFsWatchEvent(
    val eventType: String,
    val filename: String?
)
