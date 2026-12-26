package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * A single captured variable inside a closure `use ($a, &$b)` list.
 */
data class PhpClosureUseNode(
    val name: String,
    val byRef: Boolean = false,
    override val range: TextRange
) : PhpCompilerNode {
    override val kind: String = "ClosureUseNode"
}
