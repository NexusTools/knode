package com.nexustools.knode.ast.css

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes for CSS Level 4, SCSS, and GenericUI backend stylesheet directives.
 */
sealed interface CssAstNode : AstNode {

    /**
     * GenericUI platform/backend directive such as `@windows { ... }`, `@android { ... }`,
     * `@web { ... }`, or `@backend(windows, macos) { ... }`.
     */
    data class BackendDirectiveNode(
        val directiveName: String,
        val targets: List<String>,
        val body: List<CssAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.NAMESPACE
    ) : CssAstNode

    data class AtRuleNode(
        val name: String,
        val prelude: String,
        val body: List<CssAstNode>?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.MODULE
    ) : CssAstNode

    data class UseDirectiveNode(
        val specifier: String,
        val namespaceAlias: String?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : CssAstNode

    data class ForwardDirectiveNode(
        val specifier: String,
        val prefix: String?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPORT
    ) : CssAstNode

    data class ImportDirectiveNode(
        val specifier: String,
        val mediaQuery: String?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : CssAstNode

    data class MixinDeclNode(
        val name: String,
        val nameRange: TextRange,
        val params: List<String>,
        val body: List<CssAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FUNCTION
    ) : CssAstNode

    data class IncludeDirectiveNode(
        val name: String,
        val nameRange: TextRange,
        val args: String?,
        val body: List<CssAstNode>?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : CssAstNode

    data class RuleSetNode(
        val selectors: List<String>,
        val selectorText: String,
        val selectorRange: TextRange,
        val declarations: List<DeclarationNode>,
        val nestedNodes: List<CssAstNode>,
        val hasNestingAmpersand: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.CLASS
    ) : CssAstNode

    data class DeclarationNode(
        val property: String,
        val propertyRange: TextRange,
        val value: String,
        val valueRange: TextRange,
        val isCustomProperty: Boolean,
        val isImportant: Boolean,
        val functionsUsed: List<String>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PROPERTY
    ) : CssAstNode

    data class VariableDeclNode(
        val name: String,
        val nameRange: TextRange,
        val value: String,
        val valueRange: TextRange,
        val isDefault: Boolean,
        val isGlobal: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.VARIABLE
    ) : CssAstNode

    data class CommentNode(
        val text: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.COMMENT
    ) : CssAstNode

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : CssAstNode
}
