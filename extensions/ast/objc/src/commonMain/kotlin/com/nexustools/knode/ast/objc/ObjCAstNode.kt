package com.nexustools.knode.ast.objc

import com.nexustools.knode.ast.model.AstNode
import com.nexustools.knode.ast.model.AstNodeKind
import com.nexustools.knode.ast.source.TextRange

/**
 * Typed AST nodes produced by the Objective-C / Objective-C++ parser.
 */
sealed class ObjCAstNode : AstNode {

    data class ImportDirective(
        val specifier: String,
        val isModuleImport: Boolean,
        val isSystemHeader: Boolean,
        override val range: TextRange,
        override val kind: String = AstNodeKind.IMPORT
    ) : ObjCAstNode()

    data class PreprocessorDirective(
        val directive: String,
        val bodyText: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : ObjCAstNode()

    data class PropertyDecl(
        val name: String,
        val nameRange: TextRange,
        val attributes: List<String>,
        val typeText: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PROPERTY
    ) : ObjCAstNode()

    data class MethodParameter(
        val label: String,
        val typeText: String,
        val paramName: String,
        val range: TextRange
    )

    data class BlockStmt(
        val statements: List<ObjCAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.BLOCK
    ) : ObjCAstNode()

    data class MethodDecl(
        val selector: String,
        val selectorRange: TextRange,
        val isClassMethod: Boolean,
        val returnType: String,
        val parameters: List<MethodParameter>,
        val body: BlockStmt?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.METHOD
    ) : ObjCAstNode()

    data class InterfaceDecl(
        val className: String,
        val nameRange: TextRange,
        val superClass: String?,
        val categoryName: String?,
        val typeParams: List<String>,
        val protocols: List<String>,
        val members: List<ObjCAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.CLASS
    ) : ObjCAstNode()

    data class ImplementationDecl(
        val className: String,
        val nameRange: TextRange,
        val categoryName: String?,
        val members: List<ObjCAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.CLASS
    ) : ObjCAstNode()

    data class ProtocolDecl(
        val name: String,
        val nameRange: TextRange,
        val inheritedProtocols: List<String>,
        val members: List<ObjCAstNode>,
        override val range: TextRange,
        override val kind: String = AstNodeKind.PROTOCOL
    ) : ObjCAstNode()

    data class StructOrEnumDecl(
        val name: String?,
        val nameRange: TextRange?,
        val declKind: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STRUCT
    ) : ObjCAstNode()

    data class FunctionDecl(
        val name: String,
        val nameRange: TextRange,
        val returnType: String,
        val body: BlockStmt?,
        override val range: TextRange,
        override val kind: String = AstNodeKind.FUNCTION
    ) : ObjCAstNode()

    data class Statement(
        val statementKind: String,
        val text: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.STATEMENT
    ) : ObjCAstNode()

    data class ErrorNode(
        val message: String,
        override val range: TextRange,
        override val kind: String = AstNodeKind.ERROR
    ) : ObjCAstNode()
}
