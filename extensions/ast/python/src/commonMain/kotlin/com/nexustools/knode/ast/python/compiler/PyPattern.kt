package com.nexustools.knode.ast.python.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Python 3.10+ structural pattern matching AST node.
 */
sealed interface PyPattern {
    val range: TextRange

    data class MatchValue(
        val value: PyExpr,
        override val range: TextRange
    ) : PyPattern

    data class MatchSingleton(
        val value: String,
        override val range: TextRange
    ) : PyPattern

    data class MatchSequence(
        val patterns: List<PyPattern>,
        override val range: TextRange
    ) : PyPattern

    data class MatchMapping(
        val keys: List<PyExpr>,
        val patterns: List<PyPattern>,
        val rest: String?,
        override val range: TextRange
    ) : PyPattern

    data class MatchClass(
        val cls: PyExpr,
        val patterns: List<PyPattern>,
        val kwdAttrs: List<String>,
        val kwdPatterns: List<PyPattern>,
        override val range: TextRange
    ) : PyPattern

    data class MatchStar(
        val name: String?,
        override val range: TextRange
    ) : PyPattern

    data class MatchAs(
        val pattern: PyPattern?,
        val name: String?,
        override val range: TextRange
    ) : PyPattern

    data class MatchOr(
        val patterns: List<PyPattern>,
        override val range: TextRange
    ) : PyPattern
}
