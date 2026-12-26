package com.nexustools.knode.codeanalysis

/**
 * Batch of non-overlapping [TextEdit]s targeting a single document URI, optionally guarded by [expectedContentHash].
 */
data class TextFileEdit(
    val uri: String,
    val edits: List<TextEdit>,
    val expectedContentHash: String? = null
)
