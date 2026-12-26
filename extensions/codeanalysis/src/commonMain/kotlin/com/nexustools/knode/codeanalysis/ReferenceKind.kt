package com.nexustools.knode.codeanalysis

/**
 * Classification of symbol usage sites extracted from source documents.
 */
enum class ReferenceKind {
    READ,
    WRITE,
    CALL,
    MEMBER_ACCESS,
    MEMBER_CALL,
    TYPE_REFERENCE,
    IMPORT,
    EXPORT,
    INHERITANCE,
    OVERRIDE,
    INSTANTIATION,
    LABEL_REF
}
