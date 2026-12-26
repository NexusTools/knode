package com.nexustools.knode.ast.model

/**
 * Canonical language identifiers registered by first-party AST language plugins.
 */
object AstLanguageId {
    const val KOTLIN: String = "kotlin"
    const val JAVA: String = "java"
    const val JAVASCRIPT: String = "javascript"
    const val TYPESCRIPT: String = "typescript"
    const val PHP: String = "php"
    const val SWIFT: String = "swift"
    const val PYTHON: String = "python"
    const val C: String = "c"
    const val CPP: String = "cpp"
    const val OBJC: String = "objc"
    const val CSHARP: String = "csharp"
    const val RUST: String = "rust"
    const val GO: String = "go"
    const val DART: String = "dart"
    const val RUBY: String = "ruby"
    const val SQL: String = "sql"
    const val HTML: String = "html"
    const val CSS: String = "css"
    const val JSON: String = "json"
    const val YAML: String = "yaml"
    const val TOML: String = "toml"
    const val MARKDOWN: String = "markdown"
    const val SHELL: String = "shell"
    const val GLSL: String = "glsl"

    val ALL: List<String> = listOf(
        KOTLIN,
        JAVA,
        JAVASCRIPT,
        TYPESCRIPT,
        PHP,
        SWIFT,
        PYTHON,
        C,
        CPP,
        OBJC,
        CSHARP,
        RUST,
        GO,
        DART,
        RUBY,
        SQL,
        HTML,
        CSS,
        JSON,
        YAML,
        TOML,
        MARKDOWN,
        SHELL,
        GLSL
    )
}
