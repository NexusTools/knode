package com.nexustools.knode.ast.python.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Python 3.13 statement AST node.
 */
sealed interface PyStmt {
    val range: TextRange

    data class ImportAlias(
        val name: String,
        val asName: String?,
        val range: TextRange
    )

    data class WithItem(
        val contextExpr: PyExpr,
        val optionalVars: PyExpr?
    )

    data class ExceptHandler(
        val type: PyExpr?,
        val name: String?,
        val isStar: Boolean,
        val body: List<PyStmt>,
        val range: TextRange
    )

    data class MatchCase(
        val pattern: PyPattern,
        val guard: PyExpr?,
        val body: List<PyStmt>,
        val range: TextRange
    )

    data class TypeParam(
        val name: String,
        val bound: PyExpr?,
        val defaultValue: PyExpr?,
        val isParamSpec: Boolean,
        val isTypeVarTuple: Boolean,
        val range: TextRange
    )

    data class FuncDef(
        val name: String,
        val nameRange: TextRange,
        val params: List<PyParam>,
        val body: List<PyStmt>,
        val decorators: List<PyDecorator>,
        val returns: PyExpr?,
        val typeParams: List<TypeParam>,
        override val range: TextRange
    ) : PyStmt

    data class AsyncFuncDef(
        val name: String,
        val nameRange: TextRange,
        val params: List<PyParam>,
        val body: List<PyStmt>,
        val decorators: List<PyDecorator>,
        val returns: PyExpr?,
        val typeParams: List<TypeParam>,
        override val range: TextRange
    ) : PyStmt

    data class ClassDef(
        val name: String,
        val nameRange: TextRange,
        val bases: List<PyExpr>,
        val keywords: List<PyExpr.KeywordArg>,
        val body: List<PyStmt>,
        val decorators: List<PyDecorator>,
        val typeParams: List<TypeParam>,
        override val range: TextRange
    ) : PyStmt

    data class Assign(
        val targets: List<PyExpr>,
        val value: PyExpr,
        override val range: TextRange
    ) : PyStmt

    data class AugAssign(
        val target: PyExpr,
        val op: String,
        val value: PyExpr,
        override val range: TextRange
    ) : PyStmt

    data class AnnAssign(
        val target: PyExpr,
        val annotation: PyExpr,
        val value: PyExpr?,
        override val range: TextRange
    ) : PyStmt

    data class Return(
        val value: PyExpr?,
        override val range: TextRange
    ) : PyStmt

    data class Delete(
        val targets: List<PyExpr>,
        override val range: TextRange
    ) : PyStmt

    data class If(
        val test: PyExpr,
        val body: List<PyStmt>,
        val orElse: List<PyStmt>,
        override val range: TextRange
    ) : PyStmt

    data class While(
        val test: PyExpr,
        val body: List<PyStmt>,
        val orElse: List<PyStmt>,
        override val range: TextRange
    ) : PyStmt

    data class For(
        val target: PyExpr,
        val iter: PyExpr,
        val body: List<PyStmt>,
        val orElse: List<PyStmt>,
        override val range: TextRange
    ) : PyStmt

    data class AsyncFor(
        val target: PyExpr,
        val iter: PyExpr,
        val body: List<PyStmt>,
        val orElse: List<PyStmt>,
        override val range: TextRange
    ) : PyStmt

    data class With(
        val items: List<WithItem>,
        val body: List<PyStmt>,
        override val range: TextRange
    ) : PyStmt

    data class AsyncWith(
        val items: List<WithItem>,
        val body: List<PyStmt>,
        override val range: TextRange
    ) : PyStmt

    data class Match(
        val subject: PyExpr,
        val cases: List<MatchCase>,
        override val range: TextRange
    ) : PyStmt

    data class Raise(
        val exc: PyExpr?,
        val cause: PyExpr?,
        override val range: TextRange
    ) : PyStmt

    data class Try(
        val body: List<PyStmt>,
        val handlers: List<ExceptHandler>,
        val orElse: List<PyStmt>,
        val finalBody: List<PyStmt>,
        override val range: TextRange
    ) : PyStmt

    data class Assert(
        val test: PyExpr,
        val msg: PyExpr?,
        override val range: TextRange
    ) : PyStmt

    data class Import(
        val names: List<ImportAlias>,
        override val range: TextRange
    ) : PyStmt

    data class ImportFrom(
        val level: Int,
        val module: String?,
        val names: List<ImportAlias>,
        override val range: TextRange
    ) : PyStmt

    data class Global(
        val names: List<String>,
        override val range: TextRange
    ) : PyStmt

    data class Nonlocal(
        val names: List<String>,
        override val range: TextRange
    ) : PyStmt

    data class ExprStmt(
        val value: PyExpr,
        override val range: TextRange
    ) : PyStmt

    data class Pass(
        override val range: TextRange
    ) : PyStmt

    data class Break(
        override val range: TextRange
    ) : PyStmt

    data class Continue(
        override val range: TextRange
    ) : PyStmt

    data class TypeAlias(
        val name: String,
        val nameRange: TextRange,
        val typeParams: List<TypeParam>,
        val value: PyExpr,
        override val range: TextRange
    ) : PyStmt
}
