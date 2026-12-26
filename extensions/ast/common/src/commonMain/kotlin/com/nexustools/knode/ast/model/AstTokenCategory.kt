package com.nexustools.knode.ast.model

/**
 * Semantic highlighting and parser classification categories for AST tokens.
 */
enum class AstTokenCategory {
    KEYWORD,
    SOFT_KEYWORD,
    CONTROL_KEYWORD,
    OPERATOR,
    PUNCTUATION,
    IDENTIFIER,
    TYPE_IDENTIFIER,
    FUNCTION_IDENTIFIER,
    PROPERTY_IDENTIFIER,
    PARAMETER_IDENTIFIER,
    NUMBER,
    STRING,
    STRING_TEMPLATE_DELIMITER,
    STRING_ESCAPE,
    REGEX,
    COMMENT,
    DOC_COMMENT,
    ANNOTATION,
    PREPROCESSOR,
    TAG,
    ATTRIBUTE_NAME,
    SELECTOR,
    CSS_UNIT,
    CSS_COLOR,
    WHITESPACE,
    NEWLINE,
    INVALID,
    EOF
}
