package com.nexustools.knode.ast.javascript.compiler

import com.nexustools.knode.ast.source.TextRange

/**
 * Typed statement and declaration AST hierarchy for ES2024+ / TypeScript.
 */
sealed interface JsStmt : JsCompilerNode {
    data class EmptyStmt(
        override val range: TextRange,
        override val kind: String = "empty_stmt"
    ) : JsStmt

    data class BlockStmt(
        val statements: List<JsStmt>,
        override val range: TextRange,
        override val kind: String = "block_stmt"
    ) : JsStmt

    data class ExpressionStmt(
        val expression: JsExpr,
        override val range: TextRange,
        override val kind: String = "expression_stmt"
    ) : JsStmt

    data class VariableDeclarator(
        val id: JsBindingPattern,
        val init: JsExpr? = null,
        val typeAnnotation: JsTypeAnnotation? = null,
        val definiteAssignment: Boolean = false,
        override val range: TextRange,
        override val kind: String = "variable_declarator"
    ) : JsCompilerNode

    data class VariableDecl(
        val declKind: String, // "var", "let", "const", "using", "await using"
        val declarations: List<VariableDeclarator>,
        val isDeclare: Boolean = false,
        override val range: TextRange,
        override val kind: String = "variable_decl"
    ) : JsStmt

    data class FunctionDecl(
        val name: String,
        val params: List<JsParam>,
        val body: BlockStmt?,
        val isAsync: Boolean = false,
        val isGenerator: Boolean = false,
        val isDeclare: Boolean = false,
        val returnType: JsTypeAnnotation? = null,
        val typeParameters: String? = null,
        override val range: TextRange,
        override val kind: String = "function_decl"
    ) : JsStmt

    data class ClassDecl(
        val name: String,
        val superClass: JsExpr?,
        val implementsList: List<String> = emptyList(),
        val typeParameters: String? = null,
        val members: List<JsClassMember>,
        val isAbstract: Boolean = false,
        val isDeclare: Boolean = false,
        val decorators: List<JsDecorator> = emptyList(),
        override val range: TextRange,
        override val kind: String = "class_decl"
    ) : JsStmt

    data class IfStmt(
        val test: JsExpr,
        val consequent: JsStmt,
        val alternate: JsStmt? = null,
        override val range: TextRange,
        override val kind: String = "if_stmt"
    ) : JsStmt

    data class SwitchStmt(
        val discriminant: JsExpr,
        val cases: List<JsSwitchCase>,
        override val range: TextRange,
        override val kind: String = "switch_stmt"
    ) : JsStmt

    data class ForStmt(
        val init: JsCompilerNode?, // VariableDecl or JsExpr
        val test: JsExpr?,
        val update: JsExpr?,
        val body: JsStmt,
        override val range: TextRange,
        override val kind: String = "for_stmt"
    ) : JsStmt

    data class ForInStmt(
        val left: JsCompilerNode, // VariableDecl or JsExpr
        val right: JsExpr,
        val body: JsStmt,
        override val range: TextRange,
        override val kind: String = "for_in_stmt"
    ) : JsStmt

    data class ForOfStmt(
        val left: JsCompilerNode, // VariableDecl or JsExpr
        val right: JsExpr,
        val body: JsStmt,
        val isAwait: Boolean = false,
        override val range: TextRange,
        override val kind: String = "for_of_stmt"
    ) : JsStmt

    data class WhileStmt(
        val test: JsExpr,
        val body: JsStmt,
        override val range: TextRange,
        override val kind: String = "while_stmt"
    ) : JsStmt

    data class DoWhileStmt(
        val body: JsStmt,
        val test: JsExpr,
        override val range: TextRange,
        override val kind: String = "do_while_stmt"
    ) : JsStmt

    data class ReturnStmt(
        val argument: JsExpr?,
        override val range: TextRange,
        override val kind: String = "return_stmt"
    ) : JsStmt

    data class ThrowStmt(
        val argument: JsExpr,
        override val range: TextRange,
        override val kind: String = "throw_stmt"
    ) : JsStmt

    data class BreakStmt(
        val label: String?,
        override val range: TextRange,
        override val kind: String = "break_stmt"
    ) : JsStmt

    data class ContinueStmt(
        val label: String?,
        override val range: TextRange,
        override val kind: String = "continue_stmt"
    ) : JsStmt

    data class TryStmt(
        val block: BlockStmt,
        val handler: JsCatchClause?,
        val finalizer: BlockStmt?,
        override val range: TextRange,
        override val kind: String = "try_stmt"
    ) : JsStmt

    data class LabeledStmt(
        val label: String,
        val body: JsStmt,
        override val range: TextRange,
        override val kind: String = "labeled_stmt"
    ) : JsStmt

    data class WithStmt(
        val obj: JsExpr,
        val body: JsStmt,
        override val range: TextRange,
        override val kind: String = "with_stmt"
    ) : JsStmt

    data class DebuggerStmt(
        override val range: TextRange,
        override val kind: String = "debugger_stmt"
    ) : JsStmt

    data class ImportDecl(
        val specifiers: List<JsImportSpecifier>,
        val source: String?,
        val isTypeOnly: Boolean = false,
        val isRequireAlias: Boolean = false,
        override val range: TextRange,
        override val kind: String = "import_decl"
    ) : JsStmt

    data class ExportDecl(
        val declaration: JsStmt? = null,
        val specifiers: List<JsExportSpecifier> = emptyList(),
        val source: String? = null,
        val exportedNamespace: String? = null,
        val isDefault: Boolean = false,
        val isAll: Boolean = false,
        val isTypeOnly: Boolean = false,
        val isExportEquals: Boolean = false,
        val assignmentExpr: JsExpr? = null,
        override val range: TextRange,
        override val kind: String = "export_decl"
    ) : JsStmt

    data class InterfaceDecl(
        val name: String,
        val typeParameters: String? = null,
        val extendsList: List<String> = emptyList(),
        val bodyRaw: String,
        val isDeclare: Boolean = false,
        override val range: TextRange,
        override val kind: String = "interface_decl",
        val members: List<JsClassMember> = emptyList()
    ) : JsStmt

    data class TypeAliasDecl(
        val name: String,
        val typeParameters: String? = null,
        val typeAnnotation: JsTypeAnnotation,
        val isDeclare: Boolean = false,
        override val range: TextRange,
        override val kind: String = "type_alias_decl"
    ) : JsStmt

    data class EnumDecl(
        val name: String,
        val members: List<JsEnumMember>,
        val isConst: Boolean = false,
        val isDeclare: Boolean = false,
        override val range: TextRange,
        override val kind: String = "enum_decl"
    ) : JsStmt

    data class NamespaceDecl(
        val name: String,
        val body: BlockStmt?,
        val isStringModule: Boolean = false,
        val isDeclare: Boolean = false,
        val isGlobal: Boolean = false,
        override val range: TextRange,
        override val kind: String = "namespace_decl"
    ) : JsStmt

    data class DeclareStmt(
        val declaration: JsStmt,
        override val range: TextRange,
        override val kind: String = "declare_stmt"
    ) : JsStmt
}
