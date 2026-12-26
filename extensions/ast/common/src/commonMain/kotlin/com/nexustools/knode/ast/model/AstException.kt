package com.nexustools.knode.ast.model

import com.nexustools.knode.exception.KNodeException

/**
 * Typed exception raised for invalid AST source positions, buffer operations,
 * syntax tree invariants, or language plugin failures.
 */
open class AstException(
    message: String,
    cause: Throwable? = null,
    code: String? = null
) : KNodeException(message, cause, code)
