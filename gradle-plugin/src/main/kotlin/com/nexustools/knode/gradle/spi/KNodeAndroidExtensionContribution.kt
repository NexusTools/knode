package com.nexustools.knode.gradle.spi

/**
 * Android packaging and manifest contribution emitted by a [KNodeExtensionContributor].
 */
open class KNodeAndroidExtensionContribution(
    val manifestPermissions: List<String> = emptyList(),
    val serviceDeclarationsXml: List<String> = emptyList(),
    val receiverDeclarationsXml: List<String> = emptyList(),
    val mavenDependencies: List<String> = emptyList()
)
