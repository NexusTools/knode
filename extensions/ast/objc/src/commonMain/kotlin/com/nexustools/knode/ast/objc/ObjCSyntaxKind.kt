package com.nexustools.knode.ast.objc

/**
 * CST node kinds emitted into [com.nexustools.knode.ast.syntax.SyntaxTree] for Objective-C / Objective-C++.
 */
object ObjCSyntaxKind {
    const val TRANSLATION_UNIT: Int = 1
    const val PREPROCESSOR: Int = 2
    const val MODULE_IMPORT: Int = 3
    const val INTERFACE_DECL: Int = 4
    const val IMPLEMENTATION_DECL: Int = 5
    const val PROTOCOL_DECL: Int = 6
    const val PROPERTY_DECL: Int = 7
    const val METHOD_DECL: Int = 8
    const val FUNCTION_DECL: Int = 9
    const val BLOCK_EXPR: Int = 10
    const val MESSAGE_SEND: Int = 11
    const val BLOCK: Int = 12
    const val STATEMENT: Int = 13
    const val LEAF_TOKEN: Int = 14
    const val ERROR_NODE: Int = 15
}
