package com.nexustools.knode.ast.dart

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes for Dart 3.7 declarations, null-safe types, cascades, patterns, and expressions.
 */
sealed interface DartAstNode : AstNode {

    data class AnnotationNode(
        val name: String,
        val arguments: List<ExprNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PROPERTY
    ) : DartAstNode

    data class LibraryDirective(
        val name: String?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PACKAGE
    ) : DartAstNode

    data class ImportDirective(
        val uri: String,
        val uriRange: TextRange,
        val isDeferred: Boolean,
        val alias: String?,
        val aliasRange: TextRange?,
        val showNames: List<String>,
        val hideNames: List<String>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : DartAstNode

    data class ExportDirective(
        val uri: String,
        val uriRange: TextRange,
        val showNames: List<String>,
        val hideNames: List<String>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPORT
    ) : DartAstNode

    data class PartDirective(
        val isPartOf: Boolean,
        val target: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : DartAstNode

    data class TypeParam(
        val name: String,
        val nameRange: TextRange,
        val bound: TypeRefNode?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.TYPE_REF
    ) : DartAstNode

    sealed interface TypeRefNode : DartAstNode {
        val isNullable: Boolean
        override val kind: String get() = AstNodeKind.TYPE_REF
    }

    data class NamedTypeNode(
        val name: String,
        val typeArgs: List<TypeRefNode>,
        override val isNullable: Boolean,
        override val range: TextRange
    ) : TypeRefNode

    data class FunctionTypeNode(
        val returnType: TypeRefNode?,
        val typeParams: List<TypeParam>,
        val params: List<ParameterDecl>,
        override val isNullable: Boolean,
        override val range: TextRange
    ) : TypeRefNode

    data class RecordTypeNode(
        val positionalFields: List<TypeRefNode>,
        val namedFields: List<Pair<String, TypeRefNode>>,
        override val isNullable: Boolean,
        override val range: TextRange
    ) : TypeRefNode

    data class ParameterDecl(
        val name: String,
        val nameRange: TextRange,
        val typeRef: TypeRefNode?,
        val isRequired: Boolean,
        val isFinal: Boolean,
        val isCovariant: Boolean,
        val isThisParam: Boolean,
        val isSuperParam: Boolean,
        val isNamed: Boolean,
        val isOptionalPositional: Boolean,
        val defaultValue: ExprNode?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PARAMETER
    ) : DartAstNode

    data class ClassDecl(
        val name: String,
        val nameRange: TextRange,
        val modifiers: Set<String>, // abstract, base, final, interface, sealed, mixin
        val typeParams: List<TypeParam>,
        val superclass: TypeRefNode?,
        val mixins: List<TypeRefNode>,
        val interfaces: List<TypeRefNode>,
        val members: List<DartAstNode>,
        val metadata: List<AnnotationNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.CLASS
    ) : DartAstNode

    data class MixinDecl(
        val name: String,
        val nameRange: TextRange,
        val isBase: Boolean,
        val typeParams: List<TypeParam>,
        val onTypes: List<TypeRefNode>,
        val interfaces: List<TypeRefNode>,
        val members: List<DartAstNode>,
        val metadata: List<AnnotationNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.TRAIT
    ) : DartAstNode

    data class ExtensionDecl(
        val name: String?,
        val nameRange: TextRange?,
        val typeParams: List<TypeParam>,
        val onType: TypeRefNode?,
        val members: List<DartAstNode>,
        val metadata: List<AnnotationNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.CLASS
    ) : DartAstNode

    data class ExtensionTypeDecl(
        val name: String,
        val nameRange: TextRange,
        val isConst: Boolean,
        val typeParams: List<TypeParam>,
        val primaryCtorName: String?,
        val representationType: TypeRefNode?,
        val representationField: String?,
        val interfaces: List<TypeRefNode>,
        val members: List<DartAstNode>,
        val metadata: List<AnnotationNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STRUCT
    ) : DartAstNode

    data class EnumConstant(
        val name: String,
        val nameRange: TextRange,
        val args: List<ExprNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FIELD
    ) : DartAstNode

    data class EnumDecl(
        val name: String,
        val nameRange: TextRange,
        val typeParams: List<TypeParam>,
        val mixins: List<TypeRefNode>,
        val interfaces: List<TypeRefNode>,
        val constants: List<EnumConstant>,
        val members: List<DartAstNode>,
        val metadata: List<AnnotationNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ENUM
    ) : DartAstNode

    data class TypedefDecl(
        val name: String,
        val nameRange: TextRange,
        val typeParams: List<TypeParam>,
        val aliasedType: TypeRefNode,
        val metadata: List<AnnotationNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.TYPE_ALIAS
    ) : DartAstNode

    data class FunctionDecl(
        val name: String,
        val nameRange: TextRange,
        val returnType: TypeRefNode?,
        val typeParams: List<TypeParam>,
        val params: List<ParameterDecl>,
        val isExternal: Boolean,
        val isStatic: Boolean,
        val isAbstract: Boolean,
        val isGetter: Boolean,
        val isSetter: Boolean,
        val isOperator: Boolean,
        val isAsync: Boolean,
        val isGenerator: Boolean, // async* or sync*
        val generatorKind: String?, // "async*", "sync*", "async", null
        val body: StmtNode?,
        val metadata: List<AnnotationNode>,
        val isMember: Boolean,
        override val range: TextRange,
        override val kind: String = if (isMember) AstNodeKind.METHOD else AstNodeKind.FUNCTION
    ) : DartAstNode

    data class ConstructorDecl(
        val className: String,
        val constructorName: String?,
        val nameRange: TextRange,
        val isConst: Boolean,
        val isFactory: Boolean,
        val params: List<ParameterDecl>,
        val body: StmtNode?,
        val metadata: List<AnnotationNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.CONSTRUCTOR
    ) : DartAstNode

    data class VariableDecl(
        val name: String,
        val nameRange: TextRange,
        val typeRef: TypeRefNode?,
        val initializer: ExprNode?,
        val isLate: Boolean,
        val isFinal: Boolean,
        val isConst: Boolean,
        val isStatic: Boolean,
        val isCovariant: Boolean,
        val isField: Boolean,
        val metadata: List<AnnotationNode>,
        override val range: TextRange,
        override val kind: String = if (isField) AstNodeKind.FIELD else AstNodeKind.VARIABLE
    ) : DartAstNode

    sealed interface StmtNode : DartAstNode {
        override val kind: String get() = AstNodeKind.STATEMENT
    }

    data class BlockStmt(
        val statements: List<StmtNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.BLOCK
    ) : StmtNode

    data class DeclStmt(
        val decl: DartAstNode,
        override val range: TextRange
    ) : StmtNode

    data class ArrowBodyStmt(
        val expr: ExprNode,
        override val range: TextRange
    ) : StmtNode

    data class IfStmt(
        val condition: ExprNode,
        val casePattern: String?,
        val thenBranch: StmtNode,
        val elseBranch: StmtNode?,
        override val range: TextRange
    ) : StmtNode

    data class ForStmt(
        val isAsyncFor: Boolean,
        val isForIn: Boolean,
        val body: StmtNode,
        override val range: TextRange
    ) : StmtNode

    data class WhileStmt(
        val condition: ExprNode,
        val body: StmtNode,
        val isDoWhile: Boolean,
        override val range: TextRange
    ) : StmtNode

    data class SwitchStmt(
        val expression: ExprNode,
        val caseCount: Int,
        override val range: TextRange
    ) : StmtNode

    data class TryStmt(
        val tryBlock: BlockStmt,
        val catchCount: Int,
        val finallyBlock: BlockStmt?,
        override val range: TextRange
    ) : StmtNode

    data class ReturnStmt(
        val value: ExprNode?,
        override val range: TextRange
    ) : StmtNode

    data class YieldStmt(
        val isYieldStar: Boolean,
        val value: ExprNode,
        override val range: TextRange
    ) : StmtNode

    data class ExprStmt(
        val expr: ExprNode,
        override val range: TextRange
    ) : StmtNode

    sealed interface ExprNode : DartAstNode {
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

    data class UnaryExpr(
        val operator: String,
        val operand: ExprNode,
        val isPostfix: Boolean,
        override val range: TextRange
    ) : ExprNode

    data class BinaryExpr(
        val operator: String,
        val left: ExprNode,
        val right: ExprNode,
        override val range: TextRange
    ) : ExprNode

    data class ConditionalExpr(
        val condition: ExprNode,
        val thenExpr: ExprNode,
        val elseExpr: ExprNode,
        override val range: TextRange
    ) : ExprNode

    data class CascadeExpr(
        val target: ExprNode,
        val isNullAware: Boolean,
        val sections: List<ExprNode>,
        override val range: TextRange
    ) : ExprNode

    data class CallExpr(
        val callee: ExprNode,
        val args: List<ExprNode>,
        override val range: TextRange
    ) : ExprNode

    data class MemberAccessExpr(
        val target: ExprNode,
        val member: String,
        val isNullAware: Boolean,
        override val range: TextRange
    ) : ExprNode

    data class IndexExpr(
        val target: ExprNode,
        val index: ExprNode,
        val isNullAware: Boolean,
        override val range: TextRange
    ) : ExprNode

    data class LambdaExpr(
        val params: List<ParameterDecl>,
        val isAsync: Boolean,
        val body: StmtNode,
        override val range: TextRange
    ) : ExprNode

    data class CollectionOrRecordExpr(
        val elements: List<ExprNode>,
        override val range: TextRange
    ) : ExprNode

    data class CommentNode(
        val text: String,
        val isDoc: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.COMMENT
    ) : DartAstNode

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : DartAstNode
}
