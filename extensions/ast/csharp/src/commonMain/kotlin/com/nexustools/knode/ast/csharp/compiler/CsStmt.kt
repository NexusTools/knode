package com.nexustools.knode.ast.csharp.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Compiler AST representation of a C# 13 statement.
 */
sealed interface CsStmt {
    val range: TextRange

    data class Block(
        val statements: List<CsStmt>,
        override val range: TextRange
    ) : CsStmt

    data class LocalVarDeclarator(
        val name: String,
        val initializer: CsExpr?,
        val range: TextRange
    )

    data class LocalVarDecl(
        val isConst: Boolean,
        val isUsing: Boolean,
        val isRef: Boolean,
        val type: CsTypeRef,
        val declarators: List<LocalVarDeclarator>,
        override val range: TextRange
    ) : CsStmt

    data class LocalFunc(
        val declaration: CsDecl.MethodDecl,
        override val range: TextRange
    ) : CsStmt

    data class ExprStmt(
        val expression: CsExpr,
        override val range: TextRange
    ) : CsStmt

    data class Empty(
        override val range: TextRange
    ) : CsStmt

    data class If(
        val condition: CsExpr,
        val thenBranch: CsStmt,
        val elseBranch: CsStmt?,
        override val range: TextRange
    ) : CsStmt

    data class SwitchSection(
        val labels: List<String>,
        val statements: List<CsStmt>,
        val range: TextRange
    )

    data class Switch(
        val expression: CsExpr,
        val sections: List<SwitchSection>,
        override val range: TextRange
    ) : CsStmt

    data class While(
        val condition: CsExpr,
        val body: CsStmt,
        override val range: TextRange
    ) : CsStmt

    data class DoWhile(
        val body: CsStmt,
        val condition: CsExpr,
        override val range: TextRange
    ) : CsStmt

    data class For(
        val initializer: CsStmt?,
        val initializers: List<CsExpr>,
        val condition: CsExpr?,
        val iterators: List<CsExpr>,
        val body: CsStmt,
        override val range: TextRange
    ) : CsStmt

    data class ForEach(
        val isAwait: Boolean,
        val elementType: CsTypeRef,
        val variableName: String,
        val collection: CsExpr,
        val body: CsStmt,
        override val range: TextRange
    ) : CsStmt

    data class UsingStmt(
        val isAwait: Boolean,
        val resourceDecl: LocalVarDecl?,
        val resourceExpr: CsExpr?,
        val body: CsStmt,
        override val range: TextRange
    ) : CsStmt

    data class CatchClause(
        val exceptionType: CsTypeRef?,
        val variableName: String?,
        val filter: CsExpr?,
        val block: Block,
        val range: TextRange
    )

    data class TryCatchFinally(
        val tryBlock: Block,
        val catches: List<CatchClause>,
        val finallyBlock: Block?,
        override val range: TextRange
    ) : CsStmt

    data class Throw(
        val expression: CsExpr?,
        override val range: TextRange
    ) : CsStmt

    data class Return(
        val expression: CsExpr?,
        override val range: TextRange
    ) : CsStmt

    data class YieldReturn(
        val expression: CsExpr,
        override val range: TextRange
    ) : CsStmt

    data class YieldBreak(
        override val range: TextRange
    ) : CsStmt

    data class Break(
        override val range: TextRange
    ) : CsStmt

    data class Continue(
        override val range: TextRange
    ) : CsStmt

    data class Lock(
        val target: CsExpr,
        val body: CsStmt,
        override val range: TextRange
    ) : CsStmt

    data class Checked(
        val isUnchecked: Boolean,
        val block: Block,
        override val range: TextRange
    ) : CsStmt

    data class Error(
        val text: String,
        override val range: TextRange
    ) : CsStmt
}
