package com.nexustools.knode.ast.c.compiler

/**
 * Configuration for the deterministic, sandboxed [CPreprocessor].
 *
 * Includes are resolved exclusively via [includeResolver] (zero host filesystem access).
 * The resolver receives `(headerName, isSystemInclude)` and returns the virtual header
 * source text, or `null` if not found.
 */
data class CPreprocessorConfig(
    val initialDefines: Map<String, String> = emptyMap(),
    val includeResolver: (String, Boolean) -> String? = { _, _ -> null },
    val maxIncludeDepth: Int = 32,
    val maxMacroExpansionDepth: Int = 32,
    val maxOutputLength: Int = 4 * 1024 * 1024
)
