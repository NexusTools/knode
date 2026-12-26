package com.nexustools.knode.codeanalysis

/**
 * Canonical semantic symbol kinds surfaced across indexing, navigation, completions, and linting.
 */
enum class SymbolKind {
    FILE,
    MODULE,
    PACKAGE,
    NAMESPACE,
    CLASS,
    INTERFACE,
    ENUM,
    STRUCT,
    TRAIT,
    PROTOCOL,
    FUNCTION,
    METHOD,
    CONSTRUCTOR,
    PROPERTY,
    FIELD,
    VARIABLE,
    CONSTANT,
    PARAMETER,
    ENUM_MEMBER,
    TYPE_ALIAS,
    TYPE_PARAMETER,
    RULE,
    SELECTOR,
    SECTION,
    TAG,
    HEADING,
    UNIFORM,
    TABLE,
    COLUMN,
    MACRO,
    EXPORT
}
