package com.nexustools.knode.codeanalysis.internal

import com.nexustools.knode.ast.model.AstLanguageId

internal enum class LanguageFamily {
    CODE_BRACE,
    CODE_INDENT,
    CODE_END,
    SQL,
    HTML,
    CSS,
    DATA_KEY_VALUE,
    MARKDOWN,
    SHELL,
    GLSL
}

internal data class LanguageSemanticProfile(
    val languageId: String,
    val family: LanguageFamily,
    val keywords: Set<String>,
    val builtins: Set<String>,
    val supportsOverloads: Boolean = false,
    val caseInsensitive: Boolean = false,
    val immutableKeywords: Set<String> = setOf("const", "readonly", "final", "val"),
    val lineCommentPrefixes: List<String> = listOf("//"),
    val hasBlockComments: Boolean = true,
    val isDynamicTyped: Boolean = false
) {
    fun canonicalType(raw: String?): String? {
        if (raw == null) return null
        val cleaned = raw.trim()
            .removeSuffix("?")
            .removeSuffix("!")
            .substringBefore('<')
            .substringBefore('[')
            .trim()
        if (cleaned.isEmpty()) return null
        return when (cleaned.lowercase()) {
            "int", "int32", "int64", "long", "short", "byte", "i32", "i64", "u32", "u64", "usize", "isize", "integer" -> "int"
            "float", "double", "f32", "f64", "float32", "float64", "decimal" -> "float"
            "number" -> "number"
            "string", "str", "charsequence" -> "string"
            "bool", "boolean" -> "boolean"
            "void", "unit", "none", "null", "nil", "undefined" -> "void"
            "array", "list", "vec", "slice" -> "array"
            "map", "dict", "hashmap", "record", "object" -> "map"
            else -> cleaned
        }
    }

    fun areTypesCompatible(expected: String?, actual: String?): Boolean {
        val exp = canonicalType(expected) ?: return true
        val act = canonicalType(actual) ?: return true
        if (exp == act) return true
        if (exp == "any" || act == "any" || exp == "unknown" || exp == "dynamic" || exp == "auto" || exp == "var" || exp == "object") {
            return true
        }
        if ((exp == "number" && (act == "int" || act == "float")) ||
            (act == "number" && (exp == "int" || exp == "float"))
        ) {
            return true
        }
        if (exp == "float" && act == "int") return true
        if (exp == "void" && act == "void") return true
        return false
    }

    companion object {
        private val COMMON_PRIMITIVES = setOf(
            "Int", "Long", "Short", "Byte", "Float", "Double", "Boolean", "String", "Char", "Unit", "Any", "Nothing",
            "List", "MutableList", "Set", "MutableSet", "Map", "MutableMap", "Array", "Pair", "Triple", "Result",
            "int", "long", "short", "byte", "float", "double", "boolean", "bool", "char", "void", "string", "number",
            "object", "unknown", "never", "any", "undefined", "null", "true", "false", "this", "self", "super",
            "it", "cls", "args", "kwargs"
        )

        val ALL_PROFILES: Map<String, LanguageSemanticProfile> by lazy {
            listOf(
                LanguageSemanticProfile(
                    languageId = AstLanguageId.KOTLIN,
                    family = LanguageFamily.CODE_BRACE,
                    keywords = setOf(
                        "package", "import", "as", "class", "interface", "enum", "object", "fun", "val", "var",
                        "const", "data", "sealed", "value", "inner", "open", "abstract", "override", "final",
                        "public", "internal", "protected", "private", "companion", "init", "constructor",
                        "if", "else", "when", "for", "while", "do", "return", "break", "continue", "throw",
                        "try", "catch", "finally", "in", "out", "is", "as", "by", "delegate", "suspend",
                        "inline", "infix", "operator", "vararg", "reified", "tailrec", "external", "expect", "actual",
                        "typealias", "this", "super", "true", "false", "null", "get", "set", "field", "where"
                    ),
                    builtins = COMMON_PRIMITIVES + setOf(
                        "println", "print", "require", "check", "error", "TODO", "listOf", "mutableListOf",
                        "mapOf", "mutableMapOf", "setOf", "mutableSetOf", "arrayOf", "emptyList", "emptyMap",
                        "emptySet", "Pair", "Exception", "RuntimeException", "IllegalArgumentException",
                        "IllegalStateException", "StringBuilder", "Regex", "Comparable", "Iterable", "Collection",
                        "Sequence", "Throwable", "Error", "Number", "UInt", "ULong", "UShort", "UByte"
                    ),
                    supportsOverloads = true
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.JAVA,
                    family = LanguageFamily.CODE_BRACE,
                    keywords = setOf(
                        "package", "import", "class", "interface", "enum", "record", "extends", "implements",
                        "public", "protected", "private", "static", "final", "abstract", "synchronized",
                        "volatile", "transient", "native", "strictfp", "default", "sealed", "permits", "non-sealed",
                        "void", "boolean", "byte", "short", "int", "long", "char", "float", "double", "var",
                        "if", "else", "switch", "case", "for", "while", "do", "return", "break", "continue",
                        "throw", "throws", "try", "catch", "finally", "new", "instanceof", "this", "super",
                        "true", "false", "null", "assert"
                    ),
                    builtins = COMMON_PRIMITIVES + setOf(
                        "System", "Object", "Integer", "Class", "Override", "Deprecated", "SuppressWarnings",
                        "ArrayList", "HashMap", "HashSet", "Optional", "Stream", "Runnable", "Thread"
                    ),
                    supportsOverloads = true
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.TYPESCRIPT,
                    family = LanguageFamily.CODE_BRACE,
                    keywords = setOf(
                        "import", "export", "from", "as", "default", "class", "interface", "enum", "type",
                        "namespace", "module", "declare", "abstract", "implements", "extends", "public",
                        "protected", "private", "readonly", "static", "override", "async", "await", "function",
                        "const", "let", "var", "if", "else", "switch", "case", "for", "of", "in", "while", "do",
                        "return", "break", "continue", "throw", "try", "catch", "finally", "new", "typeof",
                        "keyof", "infer", "is", "asserts", "satisfies", "instanceof", "delete", "void", "this",
                        "super", "true", "false", "null", "undefined", "constructor", "get", "set"
                    ),
                    builtins = COMMON_PRIMITIVES + setOf(
                        "console", "Math", "JSON", "Object", "Array", "Promise", "Set", "Map", "WeakMap", "WeakSet",
                        "Date", "RegExp", "Error", "TypeError", "Symbol", "BigInt", "Uint8Array", "ArrayBuffer",
                        "Buffer", "process", "globalThis", "window", "document", "fetch", "setTimeout", "clearTimeout",
                        "Record", "Partial", "Required", "Readonly", "Pick", "Omit", "Exclude", "Extract", "ReturnType",
                        "parseInt", "parseFloat", "isNaN", "Number", "Boolean", "String"
                    ),
                    supportsOverloads = true
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.JAVASCRIPT,
                    family = LanguageFamily.CODE_BRACE,
                    keywords = setOf(
                        "import", "export", "from", "as", "default", "class", "extends", "static", "async", "await",
                        "function", "const", "let", "var", "if", "else", "switch", "case", "for", "of", "in",
                        "while", "do", "return", "break", "continue", "throw", "try", "catch", "finally", "new",
                        "typeof", "instanceof", "delete", "void", "yield", "this", "super", "true", "false",
                        "null", "undefined", "constructor", "get", "set"
                    ),
                    builtins = COMMON_PRIMITIVES + setOf(
                        "console", "Math", "JSON", "Object", "Array", "Promise", "Set", "Map", "Date", "RegExp",
                        "Error", "Buffer", "process", "globalThis", "window", "document", "fetch", "require", "module",
                        "exports", "setTimeout", "parseInt", "parseFloat"
                    ),
                    isDynamicTyped = true
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.PHP,
                    family = LanguageFamily.CODE_BRACE,
                    keywords = setOf(
                        "namespace", "use", "as", "class", "interface", "trait", "enum", "extends", "implements",
                        "public", "protected", "private", "readonly", "static", "final", "abstract", "function",
                        "fn", "const", "var", "if", "elseif", "else", "switch", "case", "match", "for", "foreach",
                        "while", "do", "return", "break", "continue", "throw", "try", "catch", "finally", "new",
                        "instanceof", "echo", "print", "require", "require_once", "include", "include_once",
                        "array", "callable", "iterable", "mixed", "never", "void", "self", "parent", "static",
                        "true", "false", "null", "int", "float", "string", "bool"
                    ),
                    builtins = COMMON_PRIMITIVES + setOf(
                        "strlen", "substr", "explode", "implode", "count", "array_map", "array_filter", "array_merge",
                        "json_encode", "json_decode", "sprintf", "printf", "var_dump", "Exception", "Throwable",
                        "DateTime", "stdClass", "__construct", "__destruct", "__toString"
                    ),
                    lineCommentPrefixes = listOf("//", "#"),
                    isDynamicTyped = true
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.SWIFT,
                    family = LanguageFamily.CODE_BRACE,
                    keywords = setOf(
                        "import", "class", "struct", "enum", "protocol", "extension", "actor", "func", "init",
                        "deinit", "let", "var", "typealias", "associatedtype", "public", "internal", "fileprivate",
                        "private", "open", "static", "final", "override", "mutating", "async", "await", "throws",
                        "rethrows", "if", "else", "guard", "switch", "case", "default", "for", "in", "while",
                        "repeat", "return", "break", "continue", "throw", "do", "try", "catch", "as", "is",
                        "where", "self", "Self", "super", "true", "false", "nil", "some", "any", "inout"
                    ),
                    builtins = COMMON_PRIMITIVES + setOf(
                        "print", "debugPrint", "fatalError", "Int", "Double", "Float", "Bool", "String",
                        "Array", "Dictionary", "Set", "Optional", "Error", "Void", "Never", "Result"
                    ),
                    supportsOverloads = true,
                    immutableKeywords = setOf("let")
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.PYTHON,
                    family = LanguageFamily.CODE_INDENT,
                    keywords = setOf(
                        "import", "from", "as", "class", "def", "async", "await", "return", "yield", "pass",
                        "if", "elif", "else", "for", "in", "while", "break", "continue", "try", "except",
                        "finally", "raise", "with", "match", "case", "lambda", "global", "nonlocal", "del",
                        "assert", "and", "or", "not", "is", "type", "True", "False", "None", "self", "cls"
                    ),
                    builtins = COMMON_PRIMITIVES + setOf(
                        "print", "len", "range", "enumerate", "zip", "map", "filter", "sorted", "reversed",
                        "str", "int", "float", "bool", "list", "dict", "set", "tuple", "bytes", "bytearray",
                        "isinstance", "issubclass", "hasattr", "getattr", "setattr", "super", "Exception",
                        "ValueError", "TypeError", "KeyError", "RuntimeError", "Optional", "Union", "Any",
                        "Callable", "Sequence", "Mapping", "Iterable", "dataclass", "property", "staticmethod",
                        "classmethod", "__init__", "__name__"
                    ),
                    lineCommentPrefixes = listOf("#"),
                    hasBlockComments = false,
                    isDynamicTyped = true
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.C,
                    family = LanguageFamily.CODE_BRACE,
                    keywords = setOf(
                        "auto", "break", "case", "char", "const", "continue", "default", "do", "double", "else",
                        "enum", "extern", "float", "for", "goto", "if", "inline", "int", "long", "register",
                        "restrict", "return", "short", "signed", "sizeof", "static", "struct", "switch", "typedef",
                        "union", "unsigned", "void", "volatile", "while", "_Bool", "_Complex", "bool", "true", "false",
                        "NULL", "nullptr", "include", "define", "ifdef", "ifndef", "endif", "pragma"
                    ),
                    builtins = COMMON_PRIMITIVES + setOf(
                        "printf", "fprintf", "snprintf", "malloc", "calloc", "realloc", "free", "memcpy", "memset",
                        "strlen", "strcmp", "strcpy", "size_t", "ssize_t", "int8_t", "int16_t", "int32_t", "int64_t",
                        "uint8_t", "uint16_t", "uint32_t", "uint64_t", "FILE", "stdin", "stdout", "stderr"
                    )
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.CPP,
                    family = LanguageFamily.CODE_BRACE,
                    keywords = setOf(
                        "namespace", "using", "class", "struct", "union", "enum", "template", "typename", "concept",
                        "requires", "public", "protected", "private", "virtual", "override", "final", "static",
                        "inline", "constexpr", "consteval", "constinit", "const", "mutable", "explicit", "friend",
                        "operator", "auto", "void", "bool", "char", "short", "int", "long", "float", "double",
                        "signed", "unsigned", "if", "else", "switch", "case", "default", "for", "while", "do",
                        "return", "break", "continue", "goto", "try", "catch", "throw", "noexcept", "new", "delete",
                        "sizeof", "alignof", "decltype", "this", "true", "false", "nullptr", "co_await", "co_return"
                    ),
                    builtins = COMMON_PRIMITIVES + setOf(
                        "std", "string", "vector", "map", "unordered_map", "set", "unique_ptr", "shared_ptr",
                        "optional", "variant", "span", "string_view", "cout", "cerr", "endl", "size_t",
                        "int32_t", "int64_t", "uint32_t", "uint64_t", "move", "forward", "make_unique", "make_shared"
                    ),
                    supportsOverloads = true
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.OBJC,
                    family = LanguageFamily.CODE_BRACE,
                    keywords = setOf(
                        "interface", "implementation", "protocol", "end", "property", "synthesize", "dynamic",
                        "class", "selector", "encode", "try", "catch", "finally", "throw", "synchronized",
                        "autoreleasepool", "import", "include", "if", "else", "for", "in", "while", "do",
                        "switch", "case", "default", "return", "break", "continue", "const", "static", "void",
                        "BOOL", "YES", "NO", "nil", "Nil", "self", "super", "id", "instancetype", "nullable", "nonnull"
                    ),
                    builtins = COMMON_PRIMITIVES + setOf(
                        "NSObject", "NSString", "NSArray", "NSDictionary", "NSNumber", "NSError", "NSLog", "CGFloat"
                    )
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.CSHARP,
                    family = LanguageFamily.CODE_BRACE,
                    keywords = setOf(
                        "namespace", "using", "class", "interface", "struct", "enum", "record", "delegate", "event",
                        "public", "internal", "protected", "private", "static", "readonly", "const", "abstract",
                        "virtual", "override", "sealed", "partial", "async", "await", "var", "dynamic", "void",
                        "bool", "byte", "sbyte", "short", "ushort", "int", "uint", "long", "ulong", "float",
                        "double", "decimal", "char", "string", "object", "if", "else", "switch", "case", "default",
                        "for", "foreach", "in", "while", "do", "return", "break", "continue", "throw", "try",
                        "catch", "finally", "new", "is", "as", "typeof", "nameof", "this", "base", "true", "false", "null"
                    ),
                    builtins = COMMON_PRIMITIVES + setOf(
                        "Console", "Task", "ValueTask", "List", "Dictionary", "IEnumerable", "IReadOnlyList",
                        "Exception", "ArgumentException", "Math", "Guid", "DateTime", "StringBuilder"
                    ),
                    supportsOverloads = true
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.RUST,
                    family = LanguageFamily.CODE_BRACE,
                    keywords = setOf(
                        "mod", "use", "pub", "crate", "super", "self", "Self", "struct", "enum", "trait", "impl",
                        "type", "fn", "let", "mut", "const", "static", "ref", "move", "async", "await", "unsafe",
                        "extern", "dyn", "where", "for", "in", "loop", "while", "if", "else", "match", "return",
                        "break", "continue", "as", "true", "false", "macro_rules"
                    ),
                    builtins = COMMON_PRIMITIVES + setOf(
                        "Vec", "String", "str", "Option", "Some", "None", "Result", "Ok", "Err", "Box", "Rc", "Arc",
                        "HashMap", "HashSet", "println", "eprintln", "format", "vec", "panic", "i8", "i16", "i32",
                        "i64", "i128", "isize", "u8", "u16", "u32", "u64", "u128", "usize", "f32", "f64", "bool", "char"
                    ),
                    immutableKeywords = setOf("let", "const", "static")
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.GO,
                    family = LanguageFamily.CODE_BRACE,
                    keywords = setOf(
                        "package", "import", "type", "struct", "interface", "func", "var", "const", "map", "chan",
                        "if", "else", "switch", "case", "default", "select", "for", "range", "return", "break",
                        "continue", "goto", "fallthrough", "defer", "go", "true", "false", "nil", "iota"
                    ),
                    builtins = COMMON_PRIMITIVES + setOf(
                        "fmt", "Println", "Printf", "Sprintf", "len", "cap", "make", "new", "append", "copy",
                        "delete", "close", "panic", "recover", "error", "string", "int", "int64", "uint", "byte",
                        "rune", "float64", "bool", "any", "comparable", "context"
                    )
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.DART,
                    family = LanguageFamily.CODE_BRACE,
                    keywords = setOf(
                        "library", "import", "export", "part", "show", "hide", "as", "class", "mixin", "enum",
                        "extension", "typedef", "abstract", "interface", "sealed", "base", "final", "extends",
                        "implements", "with", "on", "static", "const", "var", "late", "required", "async",
                        "await", "yield", "void", "dynamic", "if", "else", "switch", "case", "default", "for",
                        "in", "while", "do", "return", "break", "continue", "throw", "rethrow", "try", "catch",
                        "finally", "new", "is", "this", "super", "true", "false", "null", "get", "set", "factory"
                    ),
                    builtins = COMMON_PRIMITIVES + setOf(
                        "print", "Future", "Stream", "Iterable", "List", "Map", "Set", "String", "int", "double",
                        "num", "bool", "Object", "Exception", "Error", "Duration", "DateTime"
                    )
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.RUBY,
                    family = LanguageFamily.CODE_END,
                    keywords = setOf(
                        "module", "class", "def", "end", "do", "begin", "rescue", "ensure", "raise", "return",
                        "yield", "if", "elsif", "else", "unless", "case", "when", "while", "until", "for", "in",
                        "break", "next", "redo", "retry", "self", "super", "true", "false", "nil", "and", "or", "not",
                        "require", "require_relative", "include", "extend", "prepend", "attr_reader", "attr_writer",
                        "attr_accessor", "private", "protected", "public"
                    ),
                    builtins = COMMON_PRIMITIVES + setOf(
                        "puts", "print", "p", "pp", "String", "Integer", "Float", "Array", "Hash", "Symbol",
                        "StandardError", "RuntimeError", "Enumerable", "Kernel", "Object"
                    ),
                    lineCommentPrefixes = listOf("#"),
                    hasBlockComments = false,
                    isDynamicTyped = true
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.SQL,
                    family = LanguageFamily.SQL,
                    keywords = setOf(
                        "SELECT", "FROM", "WHERE", "JOIN", "INNER", "LEFT", "RIGHT", "FULL", "OUTER", "ON", "AS",
                        "GROUP", "BY", "HAVING", "ORDER", "ASC", "DESC", "LIMIT", "OFFSET", "INSERT", "INTO",
                        "VALUES", "UPDATE", "SET", "DELETE", "CREATE", "ALTER", "DROP", "TABLE", "VIEW",
                        "INDEX", "TRIGGER", "FUNCTION", "PROCEDURE", "DATABASE", "SCHEMA", "EXTENSION", "IF",
                        "NOT", "EXISTS", "PRIMARY", "KEY", "FOREIGN", "REFERENCES", "UNIQUE", "NULL", "DEFAULT",
                        "AND", "OR", "IN", "IS", "LIKE", "ILIKE", "BETWEEN", "CASE", "WHEN", "THEN", "ELSE", "END",
                        "WITH", "RECURSIVE", "UNION", "ALL", "DISTINCT", "RETURNING", "CASCADE", "REPLACE",
                        "MATERIALIZED", "TEMPORARY", "INT", "INTEGER", "BIGINT", "TEXT", "VARCHAR", "BOOLEAN", "TIMESTAMP"
                    ),
                    builtins = setOf("COUNT", "SUM", "AVG", "MIN", "MAX", "COALESCE", "NOW", "LOWER", "UPPER"),
                    caseInsensitive = true,
                    lineCommentPrefixes = listOf("--")
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.HTML,
                    family = LanguageFamily.HTML,
                    keywords = setOf("DOCTYPE", "html", "head", "body", "div", "span", "script", "link", "style", "meta"),
                    builtins = emptySet(),
                    lineCommentPrefixes = emptyList(),
                    hasBlockComments = true
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.CSS,
                    family = LanguageFamily.CSS,
                    keywords = setOf(
                        "@import", "@use", "@forward", "@mixin", "@include", "@media", "@keyframes", "@supports",
                        "@layer", "@font-face", "@windows", "@macos", "@linux", "@android", "@ios", "@web",
                        "@backend", "var", "calc", "rgb", "rgba", "hsl", "important", "from", "to"
                    ),
                    builtins = setOf("inherit", "initial", "unset", "revert", "none", "auto", "block", "flex", "grid"),
                    lineCommentPrefixes = listOf("//"),
                    hasBlockComments = true
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.JSON,
                    family = LanguageFamily.DATA_KEY_VALUE,
                    keywords = setOf("true", "false", "null"),
                    builtins = emptySet()
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.YAML,
                    family = LanguageFamily.DATA_KEY_VALUE,
                    keywords = setOf("true", "false", "null", "yes", "no", "on", "off"),
                    builtins = emptySet(),
                    lineCommentPrefixes = listOf("#"),
                    hasBlockComments = false
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.TOML,
                    family = LanguageFamily.DATA_KEY_VALUE,
                    keywords = setOf("true", "false"),
                    builtins = emptySet(),
                    lineCommentPrefixes = listOf("#"),
                    hasBlockComments = false
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.MARKDOWN,
                    family = LanguageFamily.MARKDOWN,
                    keywords = emptySet(),
                    builtins = emptySet(),
                    lineCommentPrefixes = emptyList(),
                    hasBlockComments = true
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.SHELL,
                    family = LanguageFamily.SHELL,
                    keywords = setOf(
                        "if", "then", "elif", "else", "fi", "case", "esac", "for", "while", "until", "do", "done",
                        "in", "function", "select", "time", "export", "readonly", "local", "declare", "typeset",
                        "unset", "source", "return", "exit", "break", "continue", "true", "false"
                    ),
                    builtins = setOf(
                        "echo", "printf", "read", "cd", "pwd", "ls", "cp", "mv", "rm", "mkdir", "cat", "grep",
                        "sed", "awk", "find", "test", "env", "PATH", "HOME", "PWD", "USER", "SHELL"
                    ),
                    lineCommentPrefixes = listOf("#"),
                    hasBlockComments = false,
                    immutableKeywords = setOf("readonly"),
                    isDynamicTyped = true
                ),
                LanguageSemanticProfile(
                    languageId = AstLanguageId.GLSL,
                    family = LanguageFamily.GLSL,
                    keywords = setOf(
                        "attribute", "const", "uniform", "varying", "buffer", "shared", "coherent", "volatile",
                        "restrict", "readonly", "writeonly", "layout", "centroid", "flat", "smooth", "noperspective",
                        "patch", "sample", "in", "out", "inout", "struct", "void", "bool", "int", "uint", "float",
                        "double", "vec2", "vec3", "vec4", "ivec2", "ivec3", "ivec4", "uvec2", "uvec3", "uvec4",
                        "mat2", "mat3", "mat4", "sampler2D", "samplerCube", "if", "else", "for", "while", "do",
                        "switch", "case", "default", "return", "break", "continue", "discard", "true", "false",
                        "fn", "let", "var", "type"
                    ),
                    builtins = setOf(
                        "gl_Position", "gl_FragCoord", "gl_FragColor", "gl_VertexID", "gl_InstanceID",
                        "texture", "mix", "clamp", "dot", "cross", "normalize", "length", "distance",
                        "reflect", "refract", "sin", "cos", "tan", "pow", "sqrt", "abs", "min", "max", "floor", "ceil",
                        "vec2", "vec3", "vec4", "mat2", "mat3", "mat4"
                    ),
                    supportsOverloads = true
                )
            ).associateBy { it.languageId }
        }

        fun forLanguage(languageId: String): LanguageSemanticProfile {
            val norm = languageId.trim().lowercase()
            return ALL_PROFILES[norm] ?: LanguageSemanticProfile(
                languageId = norm.ifEmpty { "plaintext" },
                family = LanguageFamily.CODE_BRACE,
                keywords = emptySet(),
                builtins = COMMON_PRIMITIVES
            )
        }
    }
}
