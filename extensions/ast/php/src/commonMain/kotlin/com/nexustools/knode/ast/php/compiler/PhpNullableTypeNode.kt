package com.nexustools.knode.ast.php.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Nullable PHP type (`?T`).
 */
data class PhpNullableTypeNode(
    val inner: PhpTypeNode,
    override val range: TextRange
) : PhpTypeNode {
    override val kind: String = "NullableType"
}
