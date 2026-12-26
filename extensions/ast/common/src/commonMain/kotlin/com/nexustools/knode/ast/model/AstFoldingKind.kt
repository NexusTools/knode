package com.nexustools.knode.ast.model

/**
 * Semantic classification for collapsible code-folding regions.
 */
enum class AstFoldingKind {
    CLASS,
    FUNCTION,
    BLOCK,
    IMPORTS,
    COMMENT,
    REGION,
    TAG
}
