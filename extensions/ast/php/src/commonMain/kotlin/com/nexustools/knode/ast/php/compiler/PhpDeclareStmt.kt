package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `declare(directive = value) ...;` statement.
 */
data class PhpDeclareStmt(
    val directives: List<Pair<String, PhpExpression>>,
    val body: List<PhpStatement>? = null,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "DeclareStmt"
}
