package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `try { ... } catch (...) { ... } finally { ... }` statement.
 */
data class PhpTryStmt(
    val body: List<PhpStatement>,
    val catches: List<PhpCatchClauseNode>,
    val finallyBody: List<PhpStatement>? = null,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "TryStmt"
}
