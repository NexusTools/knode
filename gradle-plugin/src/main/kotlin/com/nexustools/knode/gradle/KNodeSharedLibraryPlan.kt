package com.nexustools.knode.gradle

import java.io.File

/**
 * Fully resolved topological build plan for a single native shared library (`knode`, `knode-windows`,
 * `knode-mod-<mod>`, `knode-ext-<ext>`, or `knode-jest`).
 */
open class KNodeSharedLibraryPlan(
    val stem: String,
    val tierOrder: Int,
    val sharedLibraryFileName: String,
    val importLibraryFileName: String?,
    val konanTarget: String,
    val klibFiles: List<File>,
    val uniqueNames: List<String>,
    val dependencyStems: List<String>,
    val isCoreRuntime: Boolean,
    val isDynamicModule: Boolean,
    val isExtension: Boolean,
    val isTestingFramework: Boolean,
    val linkDirectlyIntoConsumer: Boolean,
    val stageBesideExecutable: Boolean
)
