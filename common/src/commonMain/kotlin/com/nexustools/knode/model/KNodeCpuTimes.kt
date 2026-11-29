package com.nexustools.knode.model

/**
 * CPU execution time breakdown in milliseconds for [KNodeCpuInfo].
 */
data class KNodeCpuTimes(
    val user: Long,
    val nice: Long,
    val sys: Long,
    val idle: Long,
    val irq: Long
)
