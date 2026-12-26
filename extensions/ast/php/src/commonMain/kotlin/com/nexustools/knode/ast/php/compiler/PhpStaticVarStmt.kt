package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `static $a = 1, $b;` statement.
 */
data class PhpStaticVarStmt(
    val items: List<PhpStaticVarItemNode>,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "StaticVarStmt"
}
