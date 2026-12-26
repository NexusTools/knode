package com.nexustools.knode.codeanalysis

/**
 * Executable quick-fix or refactoring action surfaced alongside diagnostics or cursor ranges.
 */
data class CodeAction(
    val title: String,
    val kind: CodeActionKind,
    val edit: WorkspaceEdit,
    val isPreferred: Boolean = false,
    val diagnosticCodes: List<String> = emptyList()
)
