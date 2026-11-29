package com.nexustools.knode.modules.console

import com.nexustools.knode.io.KNodeWritable
import com.nexustools.knode.model.KNodeUtilInspectOptions

/**
 * Configuration options for [Console].
 */
data class ConsoleOptions(
    val stdout: KNodeWritable? = null,
    val stderr: KNodeWritable? = null,
    val ignoreErrors: Boolean = false,
    val colorMode: Boolean = false,
    val groupIndentation: Int = 2,
    val inspectOptions: KNodeUtilInspectOptions = KNodeUtilInspectOptions()
)
