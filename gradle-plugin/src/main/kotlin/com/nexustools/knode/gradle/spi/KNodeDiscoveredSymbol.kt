package com.nexustools.knode.gradle.spi

import java.io.File

/**
 * Represents a class or top-level symbol matched during an annotation or declaration scan.
 */
open class KNodeDiscoveredSymbol(
    val packageName: String,
    val simpleName: String,
    val qualifiedName: String,
    val annotationNames: Set<String>,
    val sourceFile: File? = null
)
