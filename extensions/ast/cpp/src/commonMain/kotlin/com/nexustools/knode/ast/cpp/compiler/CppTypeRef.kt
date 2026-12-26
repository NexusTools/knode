package com.nexustools.knode.ast.cpp.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Type reference in the C++23 compiler AST.
 */
sealed class CppTypeRef {
    abstract val range: TextRange

    data class Primitive(val name: String, override val range: TextRange) : CppTypeRef()
    data class Pointer(val target: CppTypeRef, val qualifiers: List<String> = emptyList(), override val range: TextRange) : CppTypeRef()
    data class LValueRef(val target: CppTypeRef, override val range: TextRange) : CppTypeRef()
    data class RValueRef(val target: CppTypeRef, override val range: TextRange) : CppTypeRef()
    data class Array(val element: CppTypeRef, val size: CppExpr? = null, override val range: TextRange) : CppTypeRef()
    data class ScopedName(val parts: List<String>, val isGlobal: Boolean = false, override val range: TextRange) : CppTypeRef()
    data class TemplateInstance(val base: CppTypeRef, val typeArgs: List<CppTypeRef>, override val range: TextRange) : CppTypeRef()
    data class Auto(override val range: TextRange) : CppTypeRef()
    data class Decltype(val expr: CppExpr, override val range: TextRange) : CppTypeRef()
    data class Qualified(val qualifiers: List<String>, val base: CppTypeRef, override val range: TextRange) : CppTypeRef()
}
