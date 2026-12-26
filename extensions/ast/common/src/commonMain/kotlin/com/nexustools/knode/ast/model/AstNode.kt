package com.nexustools.knode.ast.model

import com.nexustools.knode.ast.source.TextRange

/**
 * Base contract for all typed AST nodes produced by language parsers.
 */
interface AstNode {
    val range: TextRange
    val kind: String
}
