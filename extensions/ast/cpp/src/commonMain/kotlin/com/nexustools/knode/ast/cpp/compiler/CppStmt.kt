package com.nexustools.knode.ast.cpp.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Statement node in the C++23 compiler AST.
 */
sealed class CppStmt {
    abstract val range: TextRange

    data class Compound(val statements: List<CppStmt>, override val range: TextRange) : CppStmt()
    data class DeclStmt(val decl: CppDecl, override val range: TextRange) : CppStmt()
    data class ExprStmt(val expr: CppExpr, override val range: TextRange) : CppStmt()
    data class If(val condition: CppExpr, val thenBranch: CppStmt, val elseBranch: CppStmt? = null, override val range: TextRange) : CppStmt()
    data class ConstexprIf(val condition: CppExpr, val thenBranch: CppStmt, val elseBranch: CppStmt? = null, override val range: TextRange) : CppStmt()
    data class Switch(val condition: CppExpr, val body: CppStmt, override val range: TextRange) : CppStmt()
    data class Case(val value: CppExpr?, val body: CppStmt, override val range: TextRange) : CppStmt()
    data class While(val condition: CppExpr, val body: CppStmt, override val range: TextRange) : CppStmt()
    data class DoWhile(val body: CppStmt, val condition: CppExpr, override val range: TextRange) : CppStmt()
    data class For(val init: CppStmt?, val condition: CppExpr?, val update: CppExpr?, val body: CppStmt, override val range: TextRange) : CppStmt()
    data class RangeFor(val variable: String, val varType: CppTypeRef, val iterable: CppExpr, val body: CppStmt, override val range: TextRange) : CppStmt()
    data class CatchClause(val exceptionDecl: String?, val body: CppStmt.Compound, val range: TextRange)
    data class TryCatch(val tryBody: CppStmt.Compound, val catches: List<CatchClause>, override val range: TextRange) : CppStmt()
    data class Throw(val expr: CppExpr? = null, override val range: TextRange) : CppStmt()
    data class Break(override val range: TextRange) : CppStmt()
    data class Continue(override val range: TextRange) : CppStmt()
    data class Return(val value: CppExpr? = null, override val range: TextRange) : CppStmt()
    data class Empty(override val range: TextRange) : CppStmt()
}
