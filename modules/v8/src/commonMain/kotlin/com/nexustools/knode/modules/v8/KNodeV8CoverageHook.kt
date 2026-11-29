package com.nexustools.knode.modules.v8

/**
 * Pluggable coverage hook SPI invoked by [KNodeV8.takeCoverage] and [KNodeV8.stopCoverage].
 */
interface KNodeV8CoverageHook {
    fun takeCoverage()
    fun stopCoverage()
}
