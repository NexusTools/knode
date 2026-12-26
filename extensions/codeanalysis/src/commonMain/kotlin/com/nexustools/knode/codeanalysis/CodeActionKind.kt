package com.nexustools.knode.codeanalysis

/**
 * Categories for quick-fixes and automated refactoring [CodeAction]s.
 */
enum class CodeActionKind {
    QUICKFIX,
    REFACTOR,
    REFACTOR_EXTRACT,
    REFACTOR_INLINE,
    SOURCE_ORGANIZE_IMPORTS
}
