package com.nexustools.knode.gradle.spi

import com.nexustools.knode.gradle.KNodeTargetScope

/**
 * Describes a compile-time source annotation scan request contributed by a [KNodeExtensionContributor].
 */
open class KNodeAnnotationScanSpec(
    val annotationSimpleNames: Set<String>,
    val annotationQualifiedNames: Set<String>,
    val targetScopes: Set<KNodeTargetScope> = emptySet(),
    val scanCommonMain: Boolean = true,
    val scanSystemMain: Boolean = true
)
