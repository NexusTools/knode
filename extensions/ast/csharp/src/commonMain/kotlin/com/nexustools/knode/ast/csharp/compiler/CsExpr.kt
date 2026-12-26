package com.nexustools.knode.ast.csharp.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Compiler AST representation of a C# 13 expression.
 */
sealed interface CsExpr {
    val range: TextRange

    data class Literal(
        val text: String,
        val kind: LiteralKind,
        override val range: TextRange
    ) : CsExpr

    enum class LiteralKind {
        NUMBER,
        STRING,
        RAW_STRING,
        CHAR,
        BOOL,
        NULL,
        DEFAULT
    }

    data class InterpolatedStringPart(
        val text: String? = null,
        val expression: CsExpr? = null,
        val formatSpec: String? = null,
        val range: TextRange
    )

    data class InterpolatedString(
        val parts: List<InterpolatedStringPart>,
        override val range: TextRange
    ) : CsExpr

    data class Identifier(
        val name: String,
        override val range: TextRange
    ) : CsExpr

    data class TypeRefExpr(
        val type: CsTypeRef,
        override val range: TextRange
    ) : CsExpr

    data class ThisExpr(override val range: TextRange) : CsExpr
    data class BaseExpr(override val range: TextRange) : CsExpr

    data class Argument(
        val name: String?,
        val modifier: String?,
        val expression: CsExpr,
        val range: TextRange
    )

    data class MemberAccess(
        val receiver: CsExpr,
        val member: String,
        val typeArguments: List<CsTypeRef> = emptyList(),
        val isNullConditional: Boolean = false,
        override val range: TextRange
    ) : CsExpr

    data class Invocation(
        val callee: CsExpr,
        val arguments: List<Argument>,
        override val range: TextRange
    ) : CsExpr

    data class ElementAccess(
        val receiver: CsExpr,
        val arguments: List<Argument>,
        val isNullConditional: Boolean = false,
        override val range: TextRange
    ) : CsExpr

    data class Prefix(
        val operator: String,
        val operand: CsExpr,
        override val range: TextRange
    ) : CsExpr

    data class Postfix(
        val operand: CsExpr,
        val operator: String,
        override val range: TextRange
    ) : CsExpr

    data class Binary(
        val operator: String,
        val left: CsExpr,
        val right: CsExpr,
        override val range: TextRange
    ) : CsExpr

    data class Assign(
        val operator: String,
        val target: CsExpr,
        val value: CsExpr,
        override val range: TextRange
    ) : CsExpr

    data class Conditional(
        val condition: CsExpr,
        val whenTrue: CsExpr,
        val whenFalse: CsExpr,
        override val range: TextRange
    ) : CsExpr

    data class Cast(
        val targetType: CsTypeRef,
        val expression: CsExpr,
        override val range: TextRange
    ) : CsExpr

    data class TypeCheck(
        val expression: CsExpr,
        val operator: String,
        val targetType: CsTypeRef,
        val designation: String? = null,
        override val range: TextRange
    ) : CsExpr

    data class NewObject(
        val type: CsTypeRef?,
        val arguments: List<Argument>,
        val initializer: List<CsExpr> = emptyList(),
        override val range: TextRange
    ) : CsExpr

    data class NewArray(
        val elementType: CsTypeRef?,
        val sizes: List<CsExpr>,
        val initializer: List<CsExpr>,
        override val range: TextRange
    ) : CsExpr

    data class CollectionExpr(
        val elements: List<CsExpr>,
        override val range: TextRange
    ) : CsExpr

    data class TypeOfExpr(
        val type: CsTypeRef,
        override val range: TextRange
    ) : CsExpr

    data class SizeOfExpr(
        val type: CsTypeRef,
        override val range: TextRange
    ) : CsExpr

    data class DefaultExpr(
        val type: CsTypeRef?,
        override val range: TextRange
    ) : CsExpr

    data class NameOfExpr(
        val target: CsExpr,
        override val range: TextRange
    ) : CsExpr

    data class AwaitExpr(
        val expression: CsExpr,
        override val range: TextRange
    ) : CsExpr

    data class RefExpr(
        val modifier: String,
        val expression: CsExpr,
        override val range: TextRange
    ) : CsExpr

    data class RangeExpr(
        val start: CsExpr?,
        val end: CsExpr?,
        override val range: TextRange
    ) : CsExpr

    data class IndexFromEnd(
        val operand: CsExpr,
        override val range: TextRange
    ) : CsExpr

    data class ThrowExpr(
        val expression: CsExpr,
        override val range: TextRange
    ) : CsExpr

    data class SwitchArm(
        val pattern: String,
        val guard: CsExpr?,
        val expression: CsExpr,
        val range: TextRange
    )

    data class SwitchExpr(
        val subject: CsExpr,
        val arms: List<SwitchArm>,
        override val range: TextRange
    ) : CsExpr

    data class LambdaParam(
        val modifier: String?,
        val type: CsTypeRef?,
        val name: String,
        val range: TextRange
    )

    data class Lambda(
        val isAsync: Boolean,
        val isStatic: Boolean,
        val parameters: List<LambdaParam>,
        val bodyExpr: CsExpr?,
        val bodyBlock: CsStmt.Block?,
        override val range: TextRange
    ) : CsExpr

    data class WithExpr(
        val target: CsExpr,
        val initializers: List<CsExpr>,
        override val range: TextRange
    ) : CsExpr

    data class TupleExpr(
        val elements: List<CsExpr>,
        override val range: TextRange
    ) : CsExpr

    data class Spread(
        val expression: CsExpr,
        override val range: TextRange
    ) : CsExpr

    data class Parenthesized(
        val expression: CsExpr,
        override val range: TextRange
    ) : CsExpr

    data class Error(
        val text: String,
        override val range: TextRange
    ) : CsExpr
}
