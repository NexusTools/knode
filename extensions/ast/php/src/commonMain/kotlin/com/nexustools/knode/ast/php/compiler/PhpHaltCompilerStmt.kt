package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * `__halt_compiler();` statement capturing the raw trailing data offset.
 */
data class PhpHaltCompilerStmt(
    val dataOffset: Int,
    override val range: TextRange
) : PhpStatement {
    override val kind: String = "HaltCompilerStmt"
}
