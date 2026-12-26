package com.nexustools.knode.ast.rust

/**
 * CST node kinds emitted into [com.nexustools.knode.ast.syntax.SyntaxTree] for Rust 2024.
 */
object RustSyntaxKind {
    const val SOURCE_FILE: Int = 1
    const val ATTRIBUTE: Int = 2
    const val VISIBILITY: Int = 3
    const val MOD_ITEM: Int = 4
    const val USE_ITEM: Int = 5
    const val STRUCT_ITEM: Int = 6
    const val ENUM_ITEM: Int = 7
    const val TRAIT_ITEM: Int = 8
    const val IMPL_ITEM: Int = 9
    const val FN_ITEM: Int = 10
    const val CONST_OR_STATIC: Int = 11
    const val TYPE_ALIAS: Int = 12
    const val MACRO_DEF: Int = 13
    const val MACRO_CALL: Int = 14
    const val EXTERN_BLOCK: Int = 15
    const val PARAMETER_LIST: Int = 16
    const val BLOCK: Int = 17
    const val STATEMENT: Int = 18
    const val LEAF_TOKEN: Int = 19
    const val ERROR_NODE: Int = 20
}
