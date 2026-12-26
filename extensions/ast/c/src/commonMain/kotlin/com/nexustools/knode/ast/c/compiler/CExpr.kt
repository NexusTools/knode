package com.nexustools.knode.ast.c.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Expression node in the C23 compiler AST.
 */
sealed class CExpr {
    abstract val range: TextRange

    data class IntLiteral(val text: String, override val range: TextRange) : CExpr()
    data class FloatLiteral(val text: String, override val range: TextRange) : CExpr()
    data class CharLiteral(val text: String, override val range: TextRange) : CExpr()
    data class StringLiteral(val text: String, override val range: TextRange) : CExpr()
    data class BoolLiteral(val value: Boolean, override val range: TextRange) : CExpr()
    data class NullPtrLiteral(override val range: TextRange) : CExpr()
    data class Identifier(val name: String, override val range: TextRange) : CExpr()

    data class Unary(
        val op: String,
        val operand: CExpr,
        val isPostfix: Boolean = false,
        override val range: TextRange
    ) : CExpr()

    data class Binary(
        val op: String,
        val left: CExpr,
        val right: CExpr,
        override val range: TextRange
    ) : CExpr()

    data class Assign(
        val op: String,
        val target: CExpr,
        val value: CExpr,
        override val range: TextRange
    ) : CExpr()

    data class Ternary(
        val condition: CExpr,
        val thenExpr: CExpr,
        val elseExpr: CExpr,
        override val range: TextRange
    ) : CExpr()

    data class Call(
        val callee: CExpr,
        val args: List<CExpr>,
        override val range: TextRange
    ) : CExpr()

    data class Index(
        val target: CExpr,
        val index: CExpr,
        override val range: TextRange
    ) : CExpr()

    data class Member(
        val target: CExpr,
        val member: String,
        val isArrow: Boolean,
        override val range: TextRange
    ) : CExpr()

    data class Cast(
        val targetType: CTypeRef,
        val expr: CExpr,
        override val range: TextRange
    ) : CExpr()

    data class Sizeof(
        val expr: CExpr?,
        val type: CTypeRef?,
        override val range: TextRange
    ) : CExpr()

    data class InitList(
        val elements: List<CExpr>,
        override val range: TextRange
    ) : CExpr()
}
