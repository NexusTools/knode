package com.nexustools.knode.idea.generator

import com.nexustools.knode.idea.model.KNodeExtensionModule
import com.nexustools.knode.idea.model.KNodeTargetBackend

/**
 * Snapshot parsed from an existing KNode project's `build.gradle.kts` file.
 */
open class KNodeBuildInspectionResult(
    val isKNodeProject: Boolean,
    val backends: Set<KNodeTargetBackend>,
    val extensions: Set<KNodeExtensionModule>,
    val modules: Set<String>,
    val lazyLoadModules: Boolean,
    val appId: String? = null,
    val appName: String? = null,
    val appVersion: String? = null,
    val baseName: String? = null
)
