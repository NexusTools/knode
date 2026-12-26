package com.nexustools.knode.ast.c.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Statement node in the C23 compiler AST.
 */
sealed class CStmt {
    abstract val range: TextRange

    data class Compound(
        val statements: List<CStmt>,
        override val range: TextRange
    ) : CStmt()

    data class DeclStmt(
        val decl: CDecl,
        override val range: TextRange
    ) : CStmt()

    data class ExprStmt(
        val expr: CExpr,
        override val range: TextRange
    ) : CStmt()

    data class If(
        val condition: CExpr,
        val thenBranch: CStmt,
        val elseBranch: CStmt? = null,
        override val range: TextRange
    ) : CStmt()

    data class Switch(
        val condition: CExpr,
        val body: CStmt,
        override val range: TextRange
    ) : CStmt()

    data class Case(
        val value: CExpr?,
        val body: CStmt,
        override val range: TextRange
    ) : CStmt()

    data class While(
        val condition: CExpr,
        val body: CStmt,
        override val range: TextRange
    ) : CStmt()

    data class DoWhile(
        val body: CStmt,
        val condition: CExpr,
        override val range: TextRange
    ) : CStmt()

    data class For(
        val init: CStmt?,
        val condition: CExpr?,
        val update: CExpr?,
        val body: CStmt,
        override val range: TextRange
    ) : CStmt()

    data class Break(override val range: TextRange) : CStmt()
    data class Continue(override val range: TextRange) : CStmt()

    data class Return(
        val value: CExpr? = null,
        override val range: TextRange
    ) : CStmt()

    data class Goto(
        val label: String,
        override val range: TextRange
    ) : CStmt()

    data class Label(
        val name: String,
        val statement: CStmt,
        override val range: TextRange
    ) : CStmt()

    data class Empty(override val range: TextRange) : CStmt()
}
