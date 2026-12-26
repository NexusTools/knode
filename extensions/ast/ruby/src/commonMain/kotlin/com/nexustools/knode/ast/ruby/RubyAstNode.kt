package com.nexustools.knode.ast.ruby

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes for Ruby 3.4 modules, classes, singleton classes, methods, blocks,
 * heredocs, regexes, symbols, and expressions.
 */
sealed interface RubyAstNode : AstNode {

    data class ModuleDecl(
        val name: String,
        val nameRange: TextRange,
        val body: List<RubyAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.MODULE
    ) : RubyAstNode

    data class ClassDecl(
        val name: String,
        val nameRange: TextRange,
        val superclass: String?,
        val isSingleton: Boolean,
        val singletonTarget: ExprNode?,
        val body: List<RubyAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.CLASS
    ) : RubyAstNode

    data class ParameterDecl(
        val name: String,
        val nameRange: TextRange,
        val paramKind: String, // "req", "opt", "rest", "key", "keyreq", "keyrest", "block", "forward"
        val defaultValue: ExprNode?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PARAMETER
    ) : RubyAstNode

    data class DefDecl(
        val name: String,
        val nameRange: TextRange,
        val receiver: String?,
        val params: List<ParameterDecl>,
        val body: List<RubyAstNode>,
        val isEndless: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.METHOD
    ) : RubyAstNode

    data class RequireStmt(
        val specifier: String,
        val isRelative: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : RubyAstNode

    data class AttrDecl(
        val accessorKind: String, // attr_reader, attr_writer, attr_accessor
        val names: List<String>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PROPERTY
    ) : RubyAstNode

    data class MixinIncludeStmt(
        val mixinKind: String, // include, extend, prepend
        val target: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : RubyAstNode

    data class ConstantAssign(
        val name: String,
        val nameRange: TextRange,
        val value: ExprNode,
        override val range: TextRange,
        override val kind: String = AstNodeKind.VARIABLE
    ) : RubyAstNode

    data class BlockExpr(
        val isBraceBlock: Boolean,
        val params: List<String>,
        val body: List<RubyAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.BLOCK
    ) : ExprNode

    data class IfExpr(
        val isUnless: Boolean,
        val condition: ExprNode,
        val thenBody: List<RubyAstNode>,
        val elseBody: List<RubyAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : ExprNode

    data class CaseExpr(
        val subject: ExprNode?,
        val branchCount: Int,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : ExprNode

    data class BeginExpr(
        val body: List<RubyAstNode>,
        val rescueCount: Int,
        val hasEnsure: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.BLOCK
    ) : ExprNode

    data class ReturnOrYieldStmt(
        val keyword: String,
        val value: ExprNode?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : RubyAstNode

    data class ExprStmt(
        val expr: ExprNode,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : RubyAstNode

    sealed interface ExprNode : RubyAstNode {
        override val kind: String get() = AstNodeKind.EXPRESSION
    }

    data class IdentExpr(
        val name: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IDENTIFIER
    ) : ExprNode

    data class LiteralExpr(
        val raw: String,
        val tokenKind: Int,
        override val range: TextRange,
        override val kind: String = AstNodeKind.LITERAL
    ) : ExprNode

    data class InterpolatedStringExpr(
        val parts: List<ExprNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.LITERAL
    ) : ExprNode

    data class HeredocExpr(
        val tag: String,
        val modifier: String, // "", "-", "~"
        val bodyText: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.LITERAL
    ) : ExprNode

    data class RegexExpr(
        val raw: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.LITERAL
    ) : ExprNode

    data class PercentArrayExpr(
        val raw: String,
        val items: List<String>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.LITERAL
    ) : ExprNode

    data class UnaryExpr(
        val operator: String,
        val operand: ExprNode,
        override val range: TextRange
    ) : ExprNode

    data class BinaryExpr(
        val operator: String,
        val left: ExprNode,
        val right: ExprNode,
        override val range: TextRange
    ) : ExprNode

    data class CallExpr(
        val receiver: ExprNode?,
        val methodName: String,
        val args: List<ExprNode>,
        val block: BlockExpr?,
        val isSafeNav: Boolean = false,
        override val range: TextRange
    ) : ExprNode

    data class ArrayExpr(
        val elements: List<ExprNode>,
        override val range: TextRange
    ) : ExprNode

    data class HashExpr(
        val entries: List<Pair<ExprNode, ExprNode>>,
        override val range: TextRange
    ) : ExprNode

    data class LambdaExpr(
        val params: List<ParameterDecl>,
        val body: BlockExpr?,
        override val range: TextRange
    ) : ExprNode

    data class CommentNode(
        val text: String,
        val isDocBlock: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.COMMENT
    ) : RubyAstNode

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : RubyAstNode
}
