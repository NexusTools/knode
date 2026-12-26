package com.nexustools.knode.ast.dart

/**
 * CST node kinds emitted when [com.nexustools.knode.ast.model.AstParseMode.LOSSLESS_CST_AND_AST] is active.
 */
object DartSyntaxKind {
    const val COMPILATION_UNIT: Int = 1
    const val DIRECTIVE: Int = 2
    const val METADATA: Int = 3
    const val CLASS_DECL: Int = 4
    const val MIXIN_DECL: Int = 5
    const val EXTENSION_DECL: Int = 6
    const val EXTENSION_TYPE_DECL: Int = 7
    const val ENUM_DECL: Int = 8
    const val TYPEDEF_DECL: Int = 9
    const val FUNCTION_DECL: Int = 10
    const val METHOD_DECL: Int = 11
    const val CONSTRUCTOR_DECL: Int = 12
    const val FIELD_DECL: Int = 13
    const val PARAM_LIST: Int = 14
    const val PARAM_DECL: Int = 15
    const val TYPE_PARAMS: Int = 16
    const val TYPE_REF: Int = 17
    const val BLOCK: Int = 18
    const val STATEMENT: Int = 19
    const val EXPR: Int = 20
    const val COMMENT: Int = 21
    const val TOKEN: Int = 22
    const val ERROR: Int = 23
}
