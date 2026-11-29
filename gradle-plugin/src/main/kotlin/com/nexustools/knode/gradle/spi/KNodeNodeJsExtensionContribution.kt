package com.nexustools.knode.gradle.spi

/**
 * Node.js / Wasm-Node runtime contribution emitted by a [KNodeExtensionContributor].
 */
open class KNodeNodeJsExtensionContribution(
    val npmDependencies: Map<String, String> = emptyMap(),
    val bootstrapPreloadModules: List<String> = emptyList()
)
