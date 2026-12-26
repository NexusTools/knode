package com.nexustools.knode.codeanalysis

/**
 * Descriptor for a detected project manifest, source roots, test roots, and declared dependencies.
 */
data class DetectedProject(
    val rootUri: String,
    val kind: ProjectKind,
    val name: String,
    val manifestUri: String,
    val sourceRoots: List<String> = emptyList(),
    val testRoots: List<String> = emptyList(),
    val dependencies: List<String> = emptyList(),
    val metadata: Map<String, String> = emptyMap()
)
