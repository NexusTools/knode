package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * A single `$name [= default]` item inside a [PhpStaticVarStmt].
 */
data class PhpStaticVarItemNode(
    val name: String,
    val defaultValue: PhpExpression? = null,
    override val range: TextRange,
    val canonicalKey: String = ""
) : PhpCompilerNode {
    override val kind: String = "StaticVarItemNode"
}
