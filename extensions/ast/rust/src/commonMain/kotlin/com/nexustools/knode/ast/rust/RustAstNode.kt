package com.nexustools.knode.ast.rust

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced by the Rust 2024 parser.
 */
sealed class RustAstNode : AstNode {

    data class AttributeNode(
        val isInner: Boolean,
        val text: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPRESSION
    ) : RustAstNode()

    data class ModItem(
        val name: String,
        val nameRange: TextRange,
        val visibility: String?,
        val attributes: List<AttributeNode>,
        val items: List<RustAstNode>?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.MODULE
    ) : RustAstNode()

    data class UseItem(
        val pathText: String,
        val visibility: String?,
        val attributes: List<AttributeNode>,
        val specifiers: List<String>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : RustAstNode()

    data class FieldDecl(
        val name: String?,
        val nameRange: TextRange?,
        val typeText: String,
        val visibility: String?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FIELD
    ) : RustAstNode()

    data class StructItem(
        val name: String,
        val nameRange: TextRange,
        val visibility: String?,
        val attributes: List<AttributeNode>,
        val generics: String?,
        val fields: List<FieldDecl>,
        val isTupleStruct: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STRUCT
    ) : RustAstNode()

    data class EnumVariant(
        val name: String,
        val nameRange: TextRange,
        val payloadText: String?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FIELD
    ) : RustAstNode()

    data class EnumItem(
        val name: String,
        val nameRange: TextRange,
        val visibility: String?,
        val attributes: List<AttributeNode>,
        val generics: String?,
        val variants: List<EnumVariant>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ENUM
    ) : RustAstNode()

    data class TraitItem(
        val name: String,
        val nameRange: TextRange,
        val visibility: String?,
        val attributes: List<AttributeNode>,
        val generics: String?,
        val isUnsafe: Boolean,
        val members: List<RustAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.TRAIT
    ) : RustAstNode()

    data class ImplItem(
        val targetType: String,
        val targetRange: TextRange,
        val traitName: String?,
        val generics: String?,
        val isUnsafe: Boolean,
        val members: List<RustAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.CLASS
    ) : RustAstNode()

    data class Parameter(
        val patternText: String,
        val typeText: String?,
        val isSelf: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PARAMETER
    ) : RustAstNode()

    data class BlockExpr(
        val statements: List<RustAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.BLOCK
    ) : RustAstNode()

    data class FnItem(
        val name: String,
        val nameRange: TextRange,
        val visibility: String?,
        val attributes: List<AttributeNode>,
        val qualifiers: List<String>,
        val generics: String?,
        val parameters: List<Parameter>,
        val returnType: String?,
        val body: BlockExpr?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FUNCTION
    ) : RustAstNode()

    data class ConstOrStaticItem(
        val name: String,
        val nameRange: TextRange,
        val isStatic: Boolean,
        val isMutable: Boolean,
        val visibility: String?,
        val typeText: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.VARIABLE
    ) : RustAstNode()

    data class TypeAliasItem(
        val name: String,
        val nameRange: TextRange,
        val visibility: String?,
        val generics: String?,
        val targetText: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.TYPE_ALIAS
    ) : RustAstNode()

    data class MacroDef(
        val name: String,
        val nameRange: TextRange,
        val visibility: String?,
        val attributes: List<AttributeNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FUNCTION
    ) : RustAstNode()

    data class MacroCall(
        val path: String,
        val pathRange: TextRange,
        override val range: TextRange,
        override val kind: String = AstNodeKind.EXPRESSION
    ) : RustAstNode()

    data class ExternBlock(
        val abi: String?,
        val isUnsafe: Boolean,
        val items: List<RustAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.BLOCK
    ) : RustAstNode()

    data class Statement(
        val statementKind: String,
        val text: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : RustAstNode()

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : RustAstNode()
}
