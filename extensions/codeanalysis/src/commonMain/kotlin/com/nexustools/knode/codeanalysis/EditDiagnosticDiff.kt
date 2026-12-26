package com.nexustools.knode.codeanalysis

/**
 * Post-edit diagnostic delta across directly edited documents and their reverse-dependent callers.
 */
data class EditDiagnosticDiff(
    val editedUris: Set<String>,
    val affectedUris: Set<String>,
    val introduced: List<LintDiagnostic>,
    val resolved: List<LintDiagnostic>,
    val persisting: List<LintDiagnostic>
) {
    val hasNewErrors: Boolean
        get() = introduced.any { it.severity == LintSeverity.ERROR }

    fun formatForAgentFeedback(): String = buildString {
        appendLine("=== Post-Edit Diagnostic Feedback ===")
        appendLine("Edited URIs (${editedUris.size}): ${editedUris.sorted().joinToString(", ")}")
        appendLine("Affected URIs (${affectedUris.size}): ${affectedUris.sorted().joinToString(", ")}")
        appendLine("Summary: +${introduced.size} introduced, -${resolved.size} resolved, ${persisting.size} persisting")
        if (introduced.isNotEmpty()) {
            appendLine()
            appendLine("Introduced diagnostics:")
            for (diag in introduced) {
                append("  [")
                append(diag.severity.name)
                append("] ")
                append(diag.uri)
                append(" (")
                append(diag.range.start)
                append("..")
                append(diag.range.end)
                append(") ")
                append(diag.code)
                append(": ")
                append(diag.message)
                if (diag.quickFixes.isNotEmpty()) {
                    append(" [QuickFixes: ")
                    append(diag.quickFixes.joinToString("; ") { it.title })
                    append("]")
                }
                appendLine()
            }
        }
        if (resolved.isNotEmpty()) {
            appendLine()
            appendLine("Resolved diagnostics (${resolved.size}):")
            for (diag in resolved) {
                appendLine("  [FIXED] ${diag.uri} ${diag.code}: ${diag.message}")
            }
        }
        if (persisting.isNotEmpty()) {
            val persistingErrors = persisting.filter { it.severity == LintSeverity.ERROR }
            if (persistingErrors.isNotEmpty()) {
                appendLine()
                appendLine("Persisting errors (${persistingErrors.size}):")
                for (diag in persistingErrors) {
                    appendLine("  [${diag.severity.name}] ${diag.uri} (${diag.range.start}..${diag.range.end}) ${diag.code}: ${diag.message}")
                }
            }
        }
    }.trimEnd()
}
