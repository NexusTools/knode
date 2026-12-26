package com.nexustools.knode.ast.typescript

import com.nexustools.knode.ast.javascript.JavaScriptTokenKind
import com.nexustools.knode.ast.model.AstTokenCategory

/**
 * Token kind constants and category helpers for TypeScript/TSX/`.d.ts` reusing [JavaScriptTokenKind].
 */
object TypeScriptTokenKind {
    const val DIALECT_TS: Int = JavaScriptTokenKind.DIALECT_TYPESCRIPT
    const val DIALECT_TSX: Int = JavaScriptTokenKind.DIALECT_TYPESCRIPT or JavaScriptTokenKind.DIALECT_JSX
    const val DIALECT_DTS: Int = JavaScriptTokenKind.DIALECT_TYPESCRIPT or JavaScriptTokenKind.DIALECT_DTS

    const val IDENT: Int = JavaScriptTokenKind.IDENT
    const val PRIVATE_IDENT: Int = JavaScriptTokenKind.PRIVATE_IDENT
    const val NUMBER: Int = JavaScriptTokenKind.NUMBER
    const val STRING: Int = JavaScriptTokenKind.STRING
    const val REGEX: Int = JavaScriptTokenKind.REGEX
    const val COMMENT: Int = JavaScriptTokenKind.COMMENT
    const val DOC_COMMENT: Int = JavaScriptTokenKind.DOC_COMMENT
    const val AT: Int = JavaScriptTokenKind.AT

    const val KW_TYPE: Int = JavaScriptTokenKind.KW_TYPE
    const val KW_INTERFACE: Int = JavaScriptTokenKind.KW_INTERFACE
    const val KW_NAMESPACE: Int = JavaScriptTokenKind.KW_NAMESPACE
    const val KW_MODULE: Int = JavaScriptTokenKind.KW_MODULE
    const val KW_DECLARE: Int = JavaScriptTokenKind.KW_DECLARE
    const val KW_IMPLEMENTS: Int = JavaScriptTokenKind.KW_IMPLEMENTS
    const val KW_READONLY: Int = JavaScriptTokenKind.KW_READONLY
    const val KW_ABSTRACT: Int = JavaScriptTokenKind.KW_ABSTRACT
    const val KW_OVERRIDE: Int = JavaScriptTokenKind.KW_OVERRIDE
    const val KW_PUBLIC: Int = JavaScriptTokenKind.KW_PUBLIC
    const val KW_PRIVATE: Int = JavaScriptTokenKind.KW_PRIVATE
    const val KW_PROTECTED: Int = JavaScriptTokenKind.KW_PROTECTED
    const val KW_SATISFIES: Int = JavaScriptTokenKind.KW_SATISFIES
    const val KW_KEYOF: Int = JavaScriptTokenKind.KW_KEYOF
    const val KW_INFER: Int = JavaScriptTokenKind.KW_INFER
    const val KW_IS: Int = JavaScriptTokenKind.KW_IS
    const val KW_ASSERTS: Int = JavaScriptTokenKind.KW_ASSERTS
    const val KW_ENUM: Int = JavaScriptTokenKind.KW_ENUM
    const val EOF: Int = JavaScriptTokenKind.EOF

    fun categoryOf(kind: Int): AstTokenCategory = JavaScriptTokenKind.categoryOf(kind)

    fun categoryFromFlags(flags: Int): AstTokenCategory = JavaScriptTokenKind.categoryFromFlags(flags)
}
