package com.nexustools.knode.codeanalysis

/**
 * Completion suggestion categories surfaced by [CodeAnalysisService.completionsAt].
 */
enum class CompletionItemKind {
    TEXT,
    METHOD,
    FUNCTION,
    CONSTRUCTOR,
    FIELD,
    VARIABLE,
    CLASS,
    INTERFACE,
    MODULE,
    PROPERTY,
    UNIT,
    VALUE,
    ENUM,
    KEYWORD,
    SNIPPET,
    COLOR,
    FILE,
    REFERENCE,
    ENUM_MEMBER,
    CONSTANT,
    STRUCT,
    TYPE_PARAMETER
}
