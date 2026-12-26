package com.nexustools.knode.ast.model

/**
 * Controls whether a parser builds only the compact typed AST or also retains a lossless flat CST arena.
 */
enum class AstParseMode {
    COMPACT_AST,
    LOSSLESS_CST_AND_AST
}
