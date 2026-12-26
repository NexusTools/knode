package com.nexustools.knode.ast.csharp

/**
 * CST node kinds emitted into [com.nexustools.knode.ast.syntax.SyntaxTree] for C# 13.
 */
object CSharpSyntaxKind {
    const val COMPILATION_UNIT: Int = 1
    const val PREPROCESSOR: Int = 2
    const val USING_DIRECTIVE: Int = 3
    const val NAMESPACE_DECL: Int = 4
    const val ATTRIBUTE_LIST: Int = 5
    const val TYPE_DECL: Int = 6
    const val ENUM_DECL: Int = 7
    const val DELEGATE_DECL: Int = 8
    const val METHOD_DECL: Int = 9
    const val PROPERTY_DECL: Int = 10
    const val FIELD_DECL: Int = 11
    const val PARAMETER_LIST: Int = 12
    const val BLOCK: Int = 13
    const val STATEMENT: Int = 14
    const val LEAF_TOKEN: Int = 15
    const val ERROR_NODE: Int = 16
}
