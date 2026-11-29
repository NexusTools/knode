package com.nexustools.knode.jest.cli

import com.nexustools.knode.jest.runner.JestRunConfig

/**
 * Parsed CLI invocation flags and execution options for the `kjest` runner.
 */
data class KJestCliOptions(
    val config: JestRunConfig = JestRunConfig(),
    val showHelp: Boolean = false,
    val showVersion: Boolean = false,
    val listTests: Boolean = false,
    val passWithNoTests: Boolean = false,
    val watch: Boolean = false
)
