package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Typed expression AST hierarchy for ES2024+ / TypeScript / JSX.
 */
sealed interface JsExpr : JsCompilerNode {
    data class Identifier(
        val name: String,
        override val range: TextRange,
        override val kind: String = "identifier"
    ) : JsExpr

    data class PrivateIdentifier(
        val name: String,
        override val range: TextRange,
        override val kind: String = "private_identifier"
    ) : JsExpr

    data class NumberLiteral(
        val raw: String,
        val isBigInt: Boolean = false,
        override val range: TextRange,
        override val kind: String = "number_literal"
    ) : JsExpr

    data class StringLiteral(
        val raw: String,
        val value: String,
        override val range: TextRange,
        override val kind: String = "string_literal"
    ) : JsExpr

    data class BooleanLiteral(
        val value: Boolean,
        override val range: TextRange,
        override val kind: String = "boolean_literal"
    ) : JsExpr

    data class NullLiteral(
        override val range: TextRange,
        override val kind: String = "null_literal"
    ) : JsExpr

    data class RegexLiteral(
        val pattern: String,
        val flags: String,
        override val range: TextRange,
        override val kind: String = "regex_literal"
    ) : JsExpr

    data class TemplateLiteral(
        val quasis: List<String>,
        val expressions: List<JsExpr>,
        override val range: TextRange,
        override val kind: String = "template_literal"
    ) : JsExpr

    data class TaggedTemplate(
        val tag: JsExpr,
        val quasi: TemplateLiteral,
        override val range: TextRange,
        override val kind: String = "tagged_template"
    ) : JsExpr

    data class ThisExpr(
        override val range: TextRange,
        override val kind: String = "this_expr"
    ) : JsExpr

    data class SuperExpr(
        override val range: TextRange,
        override val kind: String = "super_expr"
    ) : JsExpr

    data class ArrayExpr(
        val elements: List<JsExpr?>,
        override val range: TextRange,
        override val kind: String = "array_expr"
    ) : JsExpr

    data class ObjectExpr(
        val properties: List<JsObjectProperty>,
        override val range: TextRange,
        override val kind: String = "object_expr"
    ) : JsExpr

    data class SpreadExpr(
        val argument: JsExpr,
        override val range: TextRange,
        override val kind: String = "spread_expr"
    ) : JsExpr

    data class FunctionExpr(
        val name: String?,
        val params: List<JsParam>,
        val body: JsStmt.BlockStmt,
        val isAsync: Boolean = false,
        val isGenerator: Boolean = false,
        val returnType: JsTypeAnnotation? = null,
        val typeParameters: String? = null,
        override val range: TextRange,
        override val kind: String = "function_expr"
    ) : JsExpr

    data class ArrowFunctionExpr(
        val params: List<JsParam>,
        val body: JsCompilerNode, // JsStmt.BlockStmt or JsExpr
        val isAsync: Boolean = false,
        val returnType: JsTypeAnnotation? = null,
        val typeParameters: String? = null,
        override val range: TextRange,
        override val kind: String = "arrow_function_expr"
    ) : JsExpr

    data class ClassExpr(
        val name: String?,
        val superClass: JsExpr?,
        val implementsList: List<String> = emptyList(),
        val typeParameters: String? = null,
        val members: List<JsClassMember>,
        val decorators: List<JsDecorator> = emptyList(),
        override val range: TextRange,
        override val kind: String = "class_expr"
    ) : JsExpr

    data class UnaryExpr(
        val operator: String,
        val argument: JsExpr,
        val prefix: Boolean = true,
        override val range: TextRange,
        override val kind: String = "unary_expr"
    ) : JsExpr

    data class UpdateExpr(
        val operator: String,
        val argument: JsExpr,
        val prefix: Boolean,
        override val range: TextRange,
        override val kind: String = "update_expr"
    ) : JsExpr

    data class BinaryExpr(
        val operator: String,
        val left: JsExpr,
        val right: JsExpr,
        override val range: TextRange,
        override val kind: String = "binary_expr"
    ) : JsExpr

    data class LogicalExpr(
        val operator: String,
        val left: JsExpr,
        val right: JsExpr,
        override val range: TextRange,
        override val kind: String = "logical_expr"
    ) : JsExpr

    data class AssignmentExpr(
        val operator: String,
        val left: JsExpr,
        val right: JsExpr,
        override val range: TextRange,
        override val kind: String = "assignment_expr"
    ) : JsExpr

    data class ConditionalExpr(
        val test: JsExpr,
        val consequent: JsExpr,
        val alternate: JsExpr,
        override val range: TextRange,
        override val kind: String = "conditional_expr"
    ) : JsExpr

    data class SequenceExpr(
        val expressions: List<JsExpr>,
        override val range: TextRange,
        override val kind: String = "sequence_expr"
    ) : JsExpr

    data class CallExpr(
        val callee: JsExpr,
        val arguments: List<JsExpr>,
        val optional: Boolean = false,
        val typeArguments: String? = null,
        override val range: TextRange,
        override val kind: String = "call_expr"
    ) : JsExpr

    data class NewExpr(
        val callee: JsExpr,
        val arguments: List<JsExpr>,
        val typeArguments: String? = null,
        override val range: TextRange,
        override val kind: String = "new_expr"
    ) : JsExpr

    data class MemberExpr(
        val obj: JsExpr,
        val property: JsExpr,
        val computed: Boolean = false,
        val optional: Boolean = false,
        override val range: TextRange,
        override val kind: String = "member_expr"
    ) : JsExpr

    data class AwaitExpr(
        val argument: JsExpr,
        override val range: TextRange,
        override val kind: String = "await_expr"
    ) : JsExpr

    data class YieldExpr(
        val argument: JsExpr?,
        val delegate: Boolean = false,
        override val range: TextRange,
        override val kind: String = "yield_expr"
    ) : JsExpr

    data class MetaProperty(
        val meta: String,
        val property: String,
        override val range: TextRange,
        override val kind: String = "meta_property"
    ) : JsExpr

    data class AsExpr(
        val expression: JsExpr,
        val typeAnnotation: JsTypeAnnotation,
        override val range: TextRange,
        override val kind: String = "as_expr"
    ) : JsExpr

    data class SatisfiesExpr(
        val expression: JsExpr,
        val typeAnnotation: JsTypeAnnotation,
        override val range: TextRange,
        override val kind: String = "satisfies_expr"
    ) : JsExpr

    data class NonNullExpr(
        val expression: JsExpr,
        override val range: TextRange,
        override val kind: String = "non_null_expr"
    ) : JsExpr

    data class TypeAssertionExpr(
        val typeAnnotation: JsTypeAnnotation,
        val expression: JsExpr,
        override val range: TextRange,
        override val kind: String = "type_assertion_expr"
    ) : JsExpr

    data class JsxAttribute(
        val name: String,
        val value: JsExpr?,
        override val range: TextRange,
        override val kind: String = "jsx_attribute"
    ) : JsExpr

    data class JsxElement(
        val tagName: String,
        val attributes: List<JsxAttribute>,
        val children: List<JsExpr>,
        val selfClosing: Boolean = false,
        override val range: TextRange,
        override val kind: String = "jsx_element"
    ) : JsExpr

    data class JsxFragment(
        val children: List<JsExpr>,
        override val range: TextRange,
        override val kind: String = "jsx_fragment"
    ) : JsExpr

    data class JsxText(
        val value: String,
        override val range: TextRange,
        override val kind: String = "jsx_text"
    ) : JsExpr
}
