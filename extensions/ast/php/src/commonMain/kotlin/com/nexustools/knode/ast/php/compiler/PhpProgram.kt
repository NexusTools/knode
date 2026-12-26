package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.SourceDocument
import com.nexustools.knode.ast.source.SourceSpan
import com.nexustools.knode.ast.source.TextRange

/**
 * Root compiler AST node for a PHP compilation unit.
 */
data class PhpProgram(
    val statements: List<PhpStatement>,
    val document: SourceDocument,
    override val range: TextRange
) : PhpCompilerNode {
    override val kind: String = "Program"

    fun spanOf(range: TextRange): SourceSpan = document.spanOf(range)
}
