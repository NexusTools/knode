package com.nexustools.knode.codeanalysis

/**
 * Single auto-completion suggestion with optional snippet expansion and documentation.
 */
data class CompletionItem(
    val label: String,
    val kind: CompletionItemKind,
    val detail: String? = null,
    val documentation: String? = null,
    val insertText: String = label,
    val sortText: String = label,
    val isSnippet: Boolean = false
)
