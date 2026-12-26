package com.nexustools.knode.ast.model

/**
 * Symbol kinds surfaced in structural outlines, breadcrumbs, and symbol navigation.
 */
enum class AstOutlineSymbolKind {
    FILE,
    MODULE,
    NAMESPACE,
    PACKAGE,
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
    ENUM_MEMBER,
    TYPE_PARAMETER,
    RULE,
    SELECTOR,
    SECTION,
    TAG
}
