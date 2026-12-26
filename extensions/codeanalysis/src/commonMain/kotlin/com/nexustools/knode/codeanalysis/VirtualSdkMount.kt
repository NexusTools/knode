package com.nexustools.knode.codeanalysis

/**
 * Read-only virtual SDK file mount registered inside an [AnalysisWorkspace] under `sdk:///<sdkId>/...`.
 */
data class VirtualSdkMount(
    val sdkId: String,
    val fileUris: Set<String>
)
