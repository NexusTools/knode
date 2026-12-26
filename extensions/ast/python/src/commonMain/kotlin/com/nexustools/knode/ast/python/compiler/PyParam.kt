package com.nexustools.knode.ast.python.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Python function parameter with optional type annotation, default value, and variadic marker.
 */
data class PyParam(
    val name: String,
    val range: TextRange,
    val annotation: PyExpr? = null,
    val defaultValue: PyExpr? = null,
    val isVarArg: Boolean = false,
    val isKwArg: Boolean = false,
    val isPosOnly: Boolean = false,
    val isKwOnly: Boolean = false
)
