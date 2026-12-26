package com.nexustools.knode.ast.model

/**
 * End-of-line lexer state enabling incremental line-range re-tokenization across multi-line constructs.
 */
data class AstLineLexState(
    val lineIndex: Int,
    val modeStackHash: Long,
    val primaryMode: Int,
    val delimiter: String? = null
)
