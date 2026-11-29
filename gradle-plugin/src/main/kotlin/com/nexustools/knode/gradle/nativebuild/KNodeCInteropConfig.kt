package com.nexustools.knode.gradle.nativebuild

/**
 * Declares an optional Kotlin/Native `cinterop` definition file mapped to matching Konan targets.
 */
open class KNodeCInteropConfig(
    open var name: String = "",
    open var defFilePath: String = "",
    open var packageName: String = "",
    open var includeDirs: MutableList<String> = mutableListOf(),
    open var compilerOpts: MutableList<String> = mutableListOf(),
    open var linkerOpts: MutableList<String> = mutableListOf(),
    open var konanTargets: MutableList<String> = mutableListOf()
)
