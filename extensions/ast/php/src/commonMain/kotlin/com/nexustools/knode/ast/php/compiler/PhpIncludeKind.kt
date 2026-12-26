package com.nexustools.knode.ast.php.compiler

/**
 * Kind of PHP include/require expression.
 */
enum class PhpIncludeKind {
    INCLUDE,
    INCLUDE_ONCE,
    REQUIRE,
    REQUIRE_ONCE
}
