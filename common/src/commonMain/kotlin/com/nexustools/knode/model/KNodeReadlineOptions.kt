package com.nexustools.knode.model

import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.io.KNodeReadable
import com.nexustools.knode.io.KNodeWritable

/**
 * Options for `readline.createInterface`.
 */
data class KNodeReadlineOptions(
    val input: KNodeReadable,
    val output: KNodeWritable? = null,
    val terminal: Boolean? = null,
    val prompt: String = "> ",
    val historySize: Int = 30,
    val removeHistoryDuplicates: Boolean = false,
    val crlfDelayMs: Long = 100L,
    val signal: KNodeAbortSignal? = null
)
