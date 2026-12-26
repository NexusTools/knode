package com.nexustools.knode.codeanalysis

/**
 * Recognized project ecosystem / build-system kinds detected by [ProjectModelDetector].
 */
enum class ProjectKind {
    GENERIC_UI,
    KNODE,
    GRADLE_KMP,
    NPM_TS,
    COMPOSER_PHP,
    CARGO,
    SWIFT_PM,
    DOTNET,
    PYTHON,
    CMAKE,
    UNKNOWN
}
