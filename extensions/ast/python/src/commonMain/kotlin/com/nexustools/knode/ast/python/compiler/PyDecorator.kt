package com.nexustools.knode.ast.python.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Python decorator (`@expr`).
 */
data class PyDecorator(
    val expr: PyExpr,
    val range: TextRange
)
