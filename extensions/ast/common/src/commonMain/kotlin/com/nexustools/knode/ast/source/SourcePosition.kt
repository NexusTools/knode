package com.nexustools.knode.ast.source

import com.nexustools.knode.ast.model.AstException

/**
 * 1-based line and column coordinate paired with a 0-based UTF-16 character offset.
 */
data class SourcePosition(
    val line: Int,
    val column: Int,
    val offset: Int
) {
    init {
        if (line < 1 || column < 1 || offset < 0) {
            throw AstException(
                "Invalid SourcePosition(line=$line, column=$column, offset=$offset)",
                code = "AST_INVALID_POSITION"
            )
        }
    }
}
