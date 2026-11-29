package com.nexustools.knode.gradle.nativebuild

/**
 * Declares an optional C/C++ JNI shared library build configuration for JVM/Android hosts.
 */
open class KNodeJniConfig(
    open var enabled: Boolean = false,
    open var libraryName: String = "",
    open var sourceDirs: MutableList<String> = mutableListOf(),
    open var includeDirs: MutableList<String> = mutableListOf(),
    open var compilerFlags: MutableList<String> = mutableListOf(),
    open var linkerFlags: MutableList<String> = mutableListOf()
)
