package com.nexustools.knode.ast.cpp

/**
 * CST node kinds emitted into [com.nexustools.knode.ast.syntax.SyntaxTree] for C++23.
 */
object CppSyntaxKind {
    const val TRANSLATION_UNIT: Int = 1
    const val PREPROCESSOR: Int = 2
    const val MODULE_DECL: Int = 3
    const val IMPORT_DECL: Int = 4
    const val NAMESPACE_DECL: Int = 5
    const val TEMPLATE_DECL: Int = 6
    const val CONCEPT_DECL: Int = 7
    const val CLASS_DECL: Int = 8
    const val ENUM_DECL: Int = 9
    const val FUNCTION_DECL: Int = 10
    const val USING_DECL: Int = 11
    const val ATTRIBUTE: Int = 12
    const val PARAMETER_LIST: Int = 13
    const val BLOCK: Int = 14
    const val STATEMENT: Int = 15
    const val LEAF_TOKEN: Int = 16
    const val ERROR_NODE: Int = 17
}
