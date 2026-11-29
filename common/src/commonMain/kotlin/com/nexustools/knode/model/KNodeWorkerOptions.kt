package com.nexustools.knode.model

/**
 * Options for `worker_threads.createWorker`.
 */
data class KNodeWorkerOptions(
    val workerData: Any? = null,
    val env: Map<String, String>? = null,
    val argv: List<String> = emptyList(),
    val name: String? = null
)
