package com.nexustools.knode.gradle

/**
 * Classification descriptor assigning one or more klibs to a logical native shared library stem.
 */
open class KNodeSharedLibraryGroupPlan(
    val stem: String,
    val tierOrder: Int,
    val isCoreRuntime: Boolean = false,
    val isDynamicModule: Boolean = false,
    val isExtension: Boolean = false,
    val isTestingFramework: Boolean = false
)
