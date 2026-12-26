package com.nexustools.knode.ast.model

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.TextRange

/**
 * Root AST node representing a parsed [SourceDocument] in a given [languageId].
 */
data class AstProgram(
    val document: SourceDocument,
    val languageId: String,
    val children: List<AstNode>,
    override val range: TextRange = TextRange.of(0, document.length),
    override val kind: String = AstNodeKind.PROGRAM
) : AstNode
