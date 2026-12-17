package com.nexustools.knode.gradle.spi

import java.io.File

/**
 * Desktop packaging metadata contributed by a [KNodeExtensionContributor].
 */
open class KNodeDesktopExtensionContribution(
    val extraSharedLibraries: List<File> = emptyList(),
    val runtimeEnvVars: Map<String, String> = emptyMap(),
    val infoPlistEntries: Map<String, Any> = emptyMap(),
    val windowsSystemLibs: List<String> = emptyList()
)
