package com.nexustools.knode.ast.yaml

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced for YAML 1.2 documents.
 */
sealed class YamlAstNode : AstNode {
    data class DocumentNode(
        val index: Int,
        val explicitStart: Boolean,
        val explicitEnd: Boolean,
        val root: YamlAstNode?,
        override val range: TextRange
    ) : YamlAstNode() {
        override val kind: String get() = AstNodeKind.MODULE
    }

    data class MappingNode(
        val entries: List<MappingEntryNode>,
        val isFlow: Boolean,
        val anchor: String? = null,
        val tag: String? = null,
        override val range: TextRange
    ) : YamlAstNode() {
        override val kind: String get() = AstNodeKind.BLOCK
    }

    data class MappingEntryNode(
        val key: String,
        val keyRange: TextRange,
        val isMerge: Boolean,
        val value: YamlAstNode,
        val anchor: String? = null,
        val tag: String? = null,
        override val range: TextRange
    ) : YamlAstNode() {
        override val kind: String get() = AstNodeKind.PROPERTY
    }

    data class SequenceNode(
        val items: List<YamlAstNode>,
        val isFlow: Boolean,
        val anchor: String? = null,
        val tag: String? = null,
        override val range: TextRange
    ) : YamlAstNode() {
        override val kind: String get() = AstNodeKind.BLOCK
    }

    data class ScalarNode(
        val value: String,
        val style: ScalarStyle,
        val anchor: String? = null,
        val tag: String? = null,
        override val range: TextRange
    ) : YamlAstNode() {
        override val kind: String get() = AstNodeKind.LITERAL
    }

    data class BlockScalarNode(
        val value: String,
        val isFolded: Boolean,
        val chomp: Chomping,
        val explicitIndent: Int?,
        val anchor: String? = null,
        val tag: String? = null,
        override val range: TextRange
    ) : YamlAstNode() {
        override val kind: String get() = AstNodeKind.LITERAL
    }

    data class AliasNode(
        val name: String,
        override val range: TextRange
    ) : YamlAstNode() {
        override val kind: String get() = AstNodeKind.IDENTIFIER
    }

    data class CommentNode(
        val text: String,
        override val range: TextRange
    ) : YamlAstNode() {
        override val kind: String get() = AstNodeKind.COMMENT
    }

    data class ErrorNode(
        val message: String,
        override val range: TextRange
    ) : YamlAstNode() {
        override val kind: String get() = AstNodeKind.ERROR
    }

    enum class ScalarStyle {
        PLAIN,
        SINGLE_QUOTED,
        DOUBLE_QUOTED
    }

    enum class Chomping {
        CLIP,
        STRIP,
        KEEP
    }
}
