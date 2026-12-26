package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.source.TextRange

/**
 * Directed call-graph edge from an enclosing caller symbol to a callee symbol or name.
 */
data class CallEdge(
    val callerSymbolId: String,
    val calleeSymbolId: String?,
    val calleeName: String,
    val callerUri: String,
    val callRange: TextRange
)
