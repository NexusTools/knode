package com.nexustools.knode.model

/**
 * Logical CPU descriptor returned by `os.cpus`.
 */
data class KNodeCpuInfo(
    val model: String,
    val speed: Int,
    val times: KNodeCpuTimes
)
