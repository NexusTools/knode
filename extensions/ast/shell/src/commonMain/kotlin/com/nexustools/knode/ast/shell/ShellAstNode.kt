package com.nexustools.knode.ast.shell

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced for POSIX sh, Bash, Zsh, and PowerShell scripts.
 */
sealed class ShellAstNode : AstNode {
    data class FunctionNode(
        val name: String,
        val nameRange: TextRange,
        val parameters: List<String>,
        val body: List<ShellAstNode>,
        override val range: TextRange
    ) : ShellAstNode() {
        override val kind: String get() = AstNodeKind.FUNCTION
    }

    data class AssignmentNode(
        val name: String,
        val nameRange: TextRange,
        val valueRaw: String,
        val isExport: Boolean,
        val isReadonly: Boolean,
        override val range: TextRange
    ) : ShellAstNode() {
        override val kind: String get() = AstNodeKind.VARIABLE
    }

    data class PipelineNode(
        val commands: List<ShellAstNode>,
        val operators: List<String>,
        override val range: TextRange
    ) : ShellAstNode() {
        override val kind: String get() = AstNodeKind.EXPRESSION
    }

    data class CommandNode(
        val commandName: String,
        val arguments: List<String>,
        val redirections: List<RedirectionNode>,
        val variables: List<VariableNode>,
        override val range: TextRange
    ) : ShellAstNode() {
        override val kind: String get() = AstNodeKind.STATEMENT
    }

    data class RedirectionNode(
        val operator: String,
        val target: String,
        override val range: TextRange
    ) : ShellAstNode() {
        override val kind: String get() = AstNodeKind.EXPRESSION
    }

    data class VariableNode(
        val name: String,
        val isBraced: Boolean,
        val scopeOrModifier: String?,
        override val range: TextRange
    ) : ShellAstNode() {
        override val kind: String get() = AstNodeKind.IDENTIFIER
    }

    data class SubshellNode(
        val isCommandSubstitution: Boolean,
        val body: List<ShellAstNode>,
        override val range: TextRange
    ) : ShellAstNode() {
        override val kind: String get() = AstNodeKind.BLOCK
    }

    data class HeredocNode(
        val delimiter: String,
        val quoted: Boolean,
        val stripTabs: Boolean,
        val content: String,
        val bodyRange: TextRange,
        override val range: TextRange
    ) : ShellAstNode() {
        override val kind: String get() = AstNodeKind.LITERAL
    }

    data class ControlFlowNode(
        val keyword: String,
        val body: List<ShellAstNode>,
        override val range: TextRange
    ) : ShellAstNode() {
        override val kind: String get() = AstNodeKind.BLOCK
    }

    data class CommentNode(
        val text: String,
        val isBlock: Boolean,
        override val range: TextRange
    ) : ShellAstNode() {
        override val kind: String get() = AstNodeKind.COMMENT
    }

    data class ErrorNode(
        val message: String,
        override val range: TextRange
    ) : ShellAstNode() {
        override val kind: String get() = AstNodeKind.ERROR
    }
}
