package com.nexustools.knode.gradle

/**
 * Immutable descriptor summarizing a configured KNode compilation target.
 */
open class KNodeTargetBackendDescriptor(
    val id: String,
    val scope: KNodeTargetScope,
    val displayName: String,
    val kotlinTargetNames: List<String>,
    val konanTargets: List<String> = emptyList(),
    val supportsDynamicSharedLibraries: Boolean = false
)
