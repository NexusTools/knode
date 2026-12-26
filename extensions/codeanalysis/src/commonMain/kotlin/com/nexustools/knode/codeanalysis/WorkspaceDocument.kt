package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.SourceDocument

/**
 * Immutable snapshot of a workspace document with version, SHA-256 content hash, and overlay status.
 */
data class WorkspaceDocument(
    val uri: String,
    val languageId: String,
    val text: String,
    val version: Int,
    val contentHash: String,
    val isOverlay: Boolean
) {
    val sourceDocument: SourceDocument by lazy { SourceDocument(uri, text) }
}
