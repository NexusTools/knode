package com.nexustools.knode.ast.python.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Python 3.13 expression AST node.
 */
sealed interface PyExpr {
    val range: TextRange

    data class Comprehension(
        val target: PyExpr,
        val iter: PyExpr,
        val ifs: List<PyExpr>,
        val isAsync: Boolean
    )

    data class KeywordArg(
        val name: String?,
        val value: PyExpr,
        val range: TextRange
    )

    data class CompareOp(
        val op: String,
        val comparator: PyExpr
    )

    data class DictEntry(
        val key: PyExpr?,
        val value: PyExpr
    )

    data class BoolOp(
        val op: String,
        val values: List<PyExpr>,
        override val range: TextRange
    ) : PyExpr

    data class BinOp(
        val left: PyExpr,
        val op: String,
        val right: PyExpr,
        override val range: TextRange
    ) : PyExpr

    data class UnaryOp(
        val op: String,
        val operand: PyExpr,
        override val range: TextRange
    ) : PyExpr

    data class Lambda(
        val params: List<PyParam>,
        val body: PyExpr,
        override val range: TextRange
    ) : PyExpr

    data class IfExp(
        val body: PyExpr,
        val test: PyExpr,
        val orElse: PyExpr,
        override val range: TextRange
    ) : PyExpr

    data class Dict(
        val entries: List<DictEntry>,
        override val range: TextRange
    ) : PyExpr

    data class Set(
        val elts: List<PyExpr>,
        override val range: TextRange
    ) : PyExpr

    data class ListComp(
        val elt: PyExpr,
        val generators: List<Comprehension>,
        override val range: TextRange
    ) : PyExpr

    data class SetComp(
        val elt: PyExpr,
        val generators: List<Comprehension>,
        override val range: TextRange
    ) : PyExpr

    data class DictComp(
        val key: PyExpr,
        val value: PyExpr,
        val generators: List<Comprehension>,
        override val range: TextRange
    ) : PyExpr

    data class GeneratorExp(
        val elt: PyExpr,
        val generators: List<Comprehension>,
        override val range: TextRange
    ) : PyExpr

    data class Await(
        val value: PyExpr,
        override val range: TextRange
    ) : PyExpr

    data class Yield(
        val value: PyExpr?,
        override val range: TextRange
    ) : PyExpr

    data class YieldFrom(
        val value: PyExpr,
        override val range: TextRange
    ) : PyExpr

    data class Compare(
        val left: PyExpr,
        val ops: List<CompareOp>,
        override val range: TextRange
    ) : PyExpr

    data class Call(
        val func: PyExpr,
        val args: List<PyExpr>,
        val keywords: List<KeywordArg>,
        override val range: TextRange
    ) : PyExpr

    data class JoinedStr(
        val values: List<PyExpr>,
        override val range: TextRange
    ) : PyExpr

    data class FormattedValue(
        val value: PyExpr,
        val conversion: Char? = null,
        val formatSpec: String? = null,
        override val range: TextRange
    ) : PyExpr

    data class Constant(
        val raw: String,
        val kind: ConstantKind,
        override val range: TextRange
    ) : PyExpr

    enum class ConstantKind {
        STRING,
        BYTES,
        NUMBER,
        BOOL,
        NONE,
        ELLIPSIS
    }

    data class Attribute(
        val value: PyExpr,
        val attr: String,
        override val range: TextRange
    ) : PyExpr

    data class Subscript(
        val value: PyExpr,
        val slice: PyExpr,
        override val range: TextRange
    ) : PyExpr

    data class Slice(
        val lower: PyExpr?,
        val upper: PyExpr?,
        val step: PyExpr?,
        override val range: TextRange
    ) : PyExpr

    data class Starred(
        val value: PyExpr,
        override val range: TextRange
    ) : PyExpr

    data class Name(
        val id: String,
        override val range: TextRange
    ) : PyExpr

    data class ListExpr(
        val elts: List<PyExpr>,
        override val range: TextRange
    ) : PyExpr

    data class TupleExpr(
        val elts: List<PyExpr>,
        override val range: TextRange
    ) : PyExpr

    data class NamedExpr(
        val target: Name,
        val value: PyExpr,
        override val range: TextRange
    ) : PyExpr
}
