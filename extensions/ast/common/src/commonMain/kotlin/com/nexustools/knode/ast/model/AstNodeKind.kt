package com.nexustools.knode.ast.model

/**
 * Standard canonical [AstNode.kind] tags shared across AST language plugins.
 */
object AstNodeKind {
    const val PROGRAM: String = "Program"
    const val MODULE: String = "Module"
    const val PACKAGE: String = "Package"
    const val NAMESPACE: String = "Namespace"
    const val IMPORT: String = "Import"
    const val EXPORT: String = "Export"
    const val CLASS: String = "Class"
    const val INTERFACE: String = "Interface"
    const val ENUM: String = "Enum"
    const val STRUCT: String = "Struct"
    const val TRAIT: String = "Trait"
    const val PROTOCOL: String = "Protocol"
    const val FUNCTION: String = "Function"
    const val METHOD: String = "Method"
    const val CONSTRUCTOR: String = "Constructor"
    const val PROPERTY: String = "Property"
    const val FIELD: String = "Field"
    const val VARIABLE: String = "Variable"
    const val PARAMETER: String = "Parameter"
    const val TYPE_ALIAS: String = "TypeAlias"
    const val BLOCK: String = "Block"
    const val STATEMENT: String = "Statement"
    const val EXPRESSION: String = "Expression"
    const val LITERAL: String = "Literal"
    const val IDENTIFIER: String = "Identifier"
    const val TYPE_REF: String = "TypeRef"
    const val COMMENT: String = "Comment"
    const val ERROR: String = "Error"
}
