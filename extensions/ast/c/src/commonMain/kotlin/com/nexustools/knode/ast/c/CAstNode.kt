package com.nexustools.knode.ast.c

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced by the C23 parser.
 */
sealed class CAstNode : AstNode {

    data class PreprocessorDirective(
        val directive: String,
        val headerPath: String? = null,
        val isSystemHeader: Boolean = false,
        val bodyText: String = "",
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : CAstNode()

    data class MacroDefinition(
        val name: String,
        val nameRange: TextRange,
        val parameters: List<String>?,
        val isFunctionLike: Boolean,
        val bodyText: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.VARIABLE
    ) : CAstNode()

    data class Parameter(
        val name: String?,
        val nameRange: TextRange?,
        val typeText: String,
        val isVariadic: Boolean = false,
        val isFunctionPointer: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PARAMETER
    ) : CAstNode()

    data class FieldDecl(
        val name: String,
        val nameRange: TextRange,
        val typeText: String,
        val bitWidth: String? = null,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FIELD
    ) : CAstNode()

    data class StructOrUnionDecl(
        val name: String?,
        val nameRange: TextRange?,
        val isUnion: Boolean,
        val fields: List<FieldDecl>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STRUCT
    ) : CAstNode()

    data class EnumMember(
        val name: String,
        val nameRange: TextRange,
        val valueText: String? = null,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FIELD
    ) : CAstNode()

    data class EnumDecl(
        val name: String?,
        val nameRange: TextRange?,
        val underlyingType: String?,
        val members: List<EnumMember>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ENUM
    ) : CAstNode()

    data class TypedefDecl(
        val aliasName: String,
        val aliasRange: TextRange,
        val targetTypeText: String,
        val isFunctionPointer: Boolean = false,
        val nestedRecord: CAstNode? = null,
        override val range: TextRange,
        override val kind: String = AstNodeKind.TYPE_ALIAS
    ) : CAstNode()

    data class BlockStmt(
        val statements: List<CAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.BLOCK
    ) : CAstNode()

    data class FunctionDecl(
        val name: String,
        val nameRange: TextRange,
        val returnType: String,
        val storageSpecifiers: List<String>,
        val attributes: List<String>,
        val parameters: List<Parameter>,
        val isVariadic: Boolean,
        val body: BlockStmt?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FUNCTION
    ) : CAstNode()

    data class VariableDecl(
        val name: String,
        val nameRange: TextRange,
        val typeText: String,
        val storageSpecifiers: List<String>,
        val initializerText: String?,
        val isFunctionPointer: Boolean = false,
        override val range: TextRange,
        override val kind: String = AstNodeKind.VARIABLE
    ) : CAstNode()

    data class Statement(
        val statementKind: String,
        val text: String,
        val children: List<CAstNode> = emptyList(),
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : CAstNode()

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : CAstNode()
}
