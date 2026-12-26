package com.nexustools.knode.codeanalysis

/**
 * Canonical diagnostic codes emitted by [SemanticLintEngine] and [ExternalDiagnosticBridge].
 */
object LintCode {
    const val SYNTAX_ERROR: String = "SYNTAX_ERROR"
    const val UNDECLARED_SYMBOL: String = "UNDECLARED_SYMBOL"
    const val UNKNOWN_MEMBER: String = "UNKNOWN_MEMBER"
    const val TYPE_MISMATCH: String = "TYPE_MISMATCH"
    const val MUTABILITY_VIOLATION: String = "MUTABILITY_VIOLATION"
    const val ARITY_MISMATCH: String = "ARITY_MISMATCH"
    const val PARAMETER_TYPE_MISMATCH: String = "PARAMETER_TYPE_MISMATCH"
    const val UNRESOLVED_IMPORT: String = "UNRESOLVED_IMPORT"
    const val DUPLICATE_DECLARATION: String = "DUPLICATE_DECLARATION"
    const val UNUSED_IMPORT: String = "UNUSED_IMPORT"
    const val UNUSED_LOCAL: String = "UNUSED_LOCAL"
    const val UNRESOLVED_LINK: String = "UNRESOLVED_LINK"
    const val EXTERNAL: String = "EXTERNAL"
}
