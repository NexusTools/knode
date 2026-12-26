package com.nexustools.knode.ast.model

/**
 * Stateful incremental parsing session retaining the latest [AstParseResult] across edits.
 */
interface AstIncrementalSession {
    val currentResult: AstParseResult
    fun applyEdit(edit: AstIncrementalEdit): AstParseResult
    fun replaceDocument(text: String): AstParseResult
}
