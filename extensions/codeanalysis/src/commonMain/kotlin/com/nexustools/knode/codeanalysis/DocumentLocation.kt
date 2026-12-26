package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Canonical source location pairing a normalized document URI with a [TextRange].
 */
data class DocumentLocation(
    val uri: String,
    val range: TextRange
)
