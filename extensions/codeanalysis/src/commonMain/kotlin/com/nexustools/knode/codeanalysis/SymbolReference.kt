package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Single usage site of an identifier, member, type, or link within a document.
 */
data class SymbolReference(
    val uri: String,
    val range: TextRange,
    val name: String,
    val kind: ReferenceKind,
    val scopeId: Int = 0,
    val receiverName: String? = null,
    val receiverType: String? = null,
    val targetSymbolId: String? = null,
    val argCount: Int? = null,
    val argumentTypes: List<String?> = emptyList(),
    val argumentRanges: List<TextRange> = emptyList(),
    val isWrite: Boolean = false
) {
    fun location(): DocumentLocation = DocumentLocation(uri, range)
}
