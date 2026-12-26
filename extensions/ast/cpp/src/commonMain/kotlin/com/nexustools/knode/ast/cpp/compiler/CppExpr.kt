package com.nexustools.knode.ast.cpp.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Expression node in the C++23 compiler AST.
 */
sealed class CppExpr {
    abstract val range: TextRange

    data class IntLiteral(val text: String, override val range: TextRange) : CppExpr()
    data class FloatLiteral(val text: String, override val range: TextRange) : CppExpr()
    data class CharLiteral(val text: String, override val range: TextRange) : CppExpr()
    data class StringLiteral(val text: String, override val range: TextRange) : CppExpr()
    data class BoolLiteral(val value: Boolean, override val range: TextRange) : CppExpr()
    data class NullPtrLiteral(override val range: TextRange) : CppExpr()
    data class ThisExpr(override val range: TextRange) : CppExpr()
    data class Identifier(val name: String, override val range: TextRange) : CppExpr()
    data class ScopeResolution(val parts: List<String>, val isGlobal: Boolean = false, override val range: TextRange) : CppExpr()
    data class Unary(val op: String, val operand: CppExpr, val isPostfix: Boolean = false, override val range: TextRange) : CppExpr()
    data class Binary(val op: String, val left: CppExpr, val right: CppExpr, override val range: TextRange) : CppExpr()
    data class Assign(val op: String, val target: CppExpr, val value: CppExpr, override val range: TextRange) : CppExpr()
    data class Ternary(val condition: CppExpr, val thenExpr: CppExpr, val elseExpr: CppExpr, override val range: TextRange) : CppExpr()
    data class Call(val callee: CppExpr, val args: List<CppExpr>, override val range: TextRange) : CppExpr()
    data class Index(val target: CppExpr, val index: CppExpr, override val range: TextRange) : CppExpr()
    data class Member(val target: CppExpr, val member: String, val isArrow: Boolean, override val range: TextRange) : CppExpr()
    data class CastExpr(val castKind: String, val targetType: CppTypeRef, val expr: CppExpr, override val range: TextRange) : CppExpr()
    data class NewExpr(val type: CppTypeRef, val args: List<CppExpr>, override val range: TextRange) : CppExpr()
    data class DeleteExpr(val target: CppExpr, val isArray: Boolean, override val range: TextRange) : CppExpr()
    data class Lambda(val capture: String, val params: List<CppDecl.Param>, val body: CppStmt.Compound, override val range: TextRange) : CppExpr()
    data class InitList(val elements: List<CppExpr>, override val range: TextRange) : CppExpr()
    data class ThrowExpr(val expr: CppExpr? = null, override val range: TextRange) : CppExpr()
}
