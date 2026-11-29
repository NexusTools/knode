package com.nexustools.knode.gradle.nativebuild

/**
 * Declares additional native library search paths, linker flags, or runtime shared-library dependencies.
 */
open class KNodeNativeLibraryLinkConfig(
    open var name: String = "",
    open var libraryPaths: MutableList<String> = mutableListOf(),
    open var linkerOpts: MutableList<String> = mutableListOf(),
    open var bundledFiles: MutableList<String> = mutableListOf(),
    open var targetScopes: MutableList<String> = mutableListOf()
)
