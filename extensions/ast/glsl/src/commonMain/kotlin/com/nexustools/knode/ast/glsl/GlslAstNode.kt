package com.nexustools.knode.ast.glsl

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced for GLSL ES 3.20, Vulkan SPIR-V GLSL 4.60, and WGSL shaders.
 */
sealed class GlslAstNode : AstNode {
    data class PreprocessorNode(
        val directive: String,
        val rawLine: String,
        val definedName: String? = null,
        val includePath: String? = null,
        override val range: TextRange
    ) : GlslAstNode() {
        override val kind: String get() = AstNodeKind.IMPORT
    }

    data class StructNode(
        val name: String,
        val nameRange: TextRange,
        val fields: List<FieldNode>,
        val attributes: List<String>,
        override val range: TextRange
    ) : GlslAstNode() {
        override val kind: String get() = AstNodeKind.STRUCT
    }

    data class InterfaceBlockNode(
        val qualifier: String,
        val blockName: String,
        val nameRange: TextRange,
        val instanceName: String?,
        val fields: List<FieldNode>,
        val layoutText: String?,
        override val range: TextRange
    ) : GlslAstNode() {
        override val kind: String get() = AstNodeKind.NAMESPACE
    }

    data class FieldNode(
        val name: String,
        val nameRange: TextRange,
        val typeName: String,
        val attributes: List<String>,
        override val range: TextRange
    ) : GlslAstNode() {
        override val kind: String get() = AstNodeKind.FIELD
    }

    data class FunctionNode(
        val name: String,
        val nameRange: TextRange,
        val returnType: String,
        val parameters: List<ParameterNode>,
        val attributes: List<String>,
        val isEntryPoint: Boolean,
        override val range: TextRange
    ) : GlslAstNode() {
        override val kind: String get() = AstNodeKind.FUNCTION
    }

    data class ParameterNode(
        val name: String,
        val typeName: String,
        val qualifiers: List<String>,
        override val range: TextRange
    ) : GlslAstNode() {
        override val kind: String get() = AstNodeKind.PARAMETER
    }

    data class GlobalVariableNode(
        val name: String,
        val nameRange: TextRange,
        val typeName: String,
        val qualifiers: List<String>,
        val attributes: List<String>,
        val layoutText: String?,
        val isConst: Boolean,
        override val range: TextRange
    ) : GlslAstNode() {
        override val kind: String get() = AstNodeKind.VARIABLE
    }

    data class TypeAliasNode(
        val name: String,
        val nameRange: TextRange,
        val targetType: String,
        override val range: TextRange
    ) : GlslAstNode() {
        override val kind: String get() = AstNodeKind.TYPE_ALIAS
    }

    data class CommentNode(
        val text: String,
        val isBlock: Boolean,
        override val range: TextRange
    ) : GlslAstNode() {
        override val kind: String get() = AstNodeKind.COMMENT
    }

    data class ErrorNode(
        val message: String,
        override val range: TextRange
    ) : GlslAstNode() {
        override val kind: String get() = AstNodeKind.ERROR
    }
}
