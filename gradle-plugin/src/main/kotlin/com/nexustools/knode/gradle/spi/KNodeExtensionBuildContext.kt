package com.nexustools.knode.gradle.spi

import com.nexustools.knode.gradle.KNodeTargetScope
import java.io.File

/**
 * Build-time context passed to [KNodeExtensionContributor] hooks during generation and packaging.
 */
open class KNodeExtensionBuildContext(
    val projectRootDir: File,
    val projectName: String,
    val appId: String,
    val appName: String,
    val appVersion: String,
    val baseName: String,
    val generatedPackageName: String,
    val enabledExtensionModulePaths: Set<String>,
    val customExtensionModulePaths: Set<String> = emptySet(),
    val enabledTargetScopes: Set<KNodeTargetScope> = emptySet(),
    val extensionOptions: Map<String, String> = emptyMap(),
    val discoveredSymbols: List<KNodeDiscoveredSymbol> = emptyList()
)
