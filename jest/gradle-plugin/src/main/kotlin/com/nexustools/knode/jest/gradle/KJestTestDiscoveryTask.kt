package com.nexustools.knode.jest.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * Scans KMP `*Test` Kotlin source files at compile time for top-level `jestSuite(...)`
 * declarations and `@JestSuite`-annotated symbols, generating `GeneratedKJestMain.kt`
 * for zero-reflection test execution.
 */
@CacheableTask
abstract class KJestTestDiscoveryTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceFiles: ConfigurableFileCollection

    @get:Input
    abstract val targetName: Property<String>

    @get:Input
    abstract val autoDiscoverSuites: Property<Boolean>

    @get:Input
    @get:Optional
    abstract val mainPrologueLines: ListProperty<String>

    @get:Input
    @get:Optional
    abstract val generatedPackage: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    init {
        generatedPackage.convention("com.nexustools.knode.jest.generated")
    }

    private enum class SymbolKind {
        PROPERTY,
        FUNCTION,
        OBJECT,
        CLASS
    }

    private data class DiscoveredSymbol(
        val qualifiedName: String,
        val kind: SymbolKind
    )

    @TaskAction
    fun generate() {
        val outRoot = outputDir.get().asFile
        val pkgName = generatedPackage.orNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: "com.nexustools.knode.jest.generated"
        val pkgDir = File(outRoot, pkgName.replace('.', '/'))
        if (outRoot.exists()) {
            outRoot.deleteRecursively()
        }
        pkgDir.mkdirs()

        val symbols = if (autoDiscoverSuites.getOrElse(true)) {
            discoverSymbols(sourceFiles.files)
        } else {
            emptyList()
        }

        val generatedFile = File(pkgDir, "GeneratedKJestMain.kt")
        generatedFile.writeText(renderMainFile(symbols, pkgName), Charsets.UTF_8)
    }

    private fun discoverSymbols(files: Set<File>): List<DiscoveredSymbol> {
        val discovered = linkedMapOf<String, DiscoveredSymbol>()
        val sortedFiles = files
            .asSequence()
            .filter { it.isFile && it.extension == "kt" && it.name != "GeneratedKJestMain.kt" }
            .sortedBy { it.absolutePath }
            .toList()

        for (file in sortedFiles) {
            val raw = file.readText(Charsets.UTF_8)
            val cleaned = stripCommentsAndStrings(raw)
            val pkg = extractPackageName(cleaned) ?: ""

            for (sym in scanTopLevelDeclarations(cleaned, pkg)) {
                discovered.putIfAbsent(sym.qualifiedName, sym)
            }
        }

        return discovered.values.sortedBy { it.qualifiedName }
    }

    private fun scanTopLevelDeclarations(cleanedSource: String, pkg: String): List<DiscoveredSymbol> {
        val results = mutableListOf<DiscoveredSymbol>()
        val lines = cleanedSource.lines()
        var braceDepth = 0
        var pendingJestSuiteAnnotation = false

        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            val startsAtTopLevel = braceDepth == 0

            if (startsAtTopLevel && line.isNotEmpty()) {
                if (JEST_SUITE_ANNOTATION_REGEX.containsMatchIn(line)) {
                    pendingJestSuiteAnnotation = true
                }

                val valMatch = TOP_LEVEL_VAL_REGEX.find(line)
                if (valMatch != null) {
                    val visibility = valMatch.groupValues[1]
                    val propName = valMatch.groupValues[2]
                    if (visibility != "private") {
                        val lookahead = collectStatementLookahead(lines, i, 4)
                        val isJestSuiteProp = JEST_SUITE_CALL_REGEX.containsMatchIn(lookahead)
                        if (isJestSuiteProp || pendingJestSuiteAnnotation) {
                            results.add(DiscoveredSymbol(qualify(pkg, propName), SymbolKind.PROPERTY))
                            pendingJestSuiteAnnotation = false
                        }
                    } else {
                        pendingJestSuiteAnnotation = false
                    }
                } else if (pendingJestSuiteAnnotation) {
                    val funMatch = TOP_LEVEL_FUN_REGEX.find(line)
                    val objMatch = TOP_LEVEL_OBJECT_REGEX.find(line)
                    val clsMatch = TOP_LEVEL_CLASS_REGEX.find(line)
                    when {
                        funMatch != null && funMatch.groupValues[1] != "private" -> {
                            val fnName = funMatch.groupValues[2]
                            results.add(DiscoveredSymbol(qualify(pkg, fnName), SymbolKind.FUNCTION))
                            pendingJestSuiteAnnotation = false
                        }
                        objMatch != null && objMatch.groupValues[1] != "private" -> {
                            val objName = objMatch.groupValues[2]
                            results.add(DiscoveredSymbol(qualify(pkg, objName), SymbolKind.OBJECT))
                            pendingJestSuiteAnnotation = false
                        }
                        clsMatch != null && clsMatch.groupValues[1] != "private" -> {
                            val clsName = clsMatch.groupValues[2]
                            results.add(DiscoveredSymbol(qualify(pkg, clsName), SymbolKind.CLASS))
                            pendingJestSuiteAnnotation = false
                        }
                        !line.startsWith("@") -> {
                            pendingJestSuiteAnnotation = false
                        }
                    }
                }
            }

            for (ch in line) {
                when (ch) {
                    '{' -> braceDepth++
                    '}' -> if (braceDepth > 0) braceDepth--
                }
            }
            i++
        }
        return results
    }

    private fun collectStatementLookahead(lines: List<String>, startIndex: Int, maxLines: Int): String =
        buildString {
            val end = minOf(lines.size, startIndex + maxLines)
            for (idx in startIndex until end) {
                val trimmed = lines[idx].trim()
                if (idx > startIndex && (
                        TOP_LEVEL_VAL_REGEX.containsMatchIn(trimmed) ||
                            TOP_LEVEL_FUN_REGEX.containsMatchIn(trimmed) ||
                            TOP_LEVEL_OBJECT_REGEX.containsMatchIn(trimmed) ||
                            TOP_LEVEL_CLASS_REGEX.containsMatchIn(trimmed)
                        )
                ) {
                    break
                }
                if (idx > startIndex) append(' ')
                append(trimmed)
            }
        }

    private fun qualify(pkg: String, name: String): String =
        if (pkg.isEmpty()) name else "$pkg.$name"

    private fun extractPackageName(cleanedSource: String): String? {
        val match = PACKAGE_REGEX.find(cleanedSource) ?: return null
        return match.groupValues[1].trim()
    }

    private fun stripCommentsAndStrings(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        var blockDepth = 0
        var inLineComment = false
        var inString = false
        var inTripleString = false
        var inChar = false

        while (i < source.length) {
            val c = source[i]
            val next = if (i + 1 < source.length) source[i + 1] else '\u0000'
            val next2 = if (i + 2 < source.length) source[i + 2] else '\u0000'

            when {
                inLineComment -> {
                    if (c == '\n') {
                        inLineComment = false
                        out.append('\n')
                    }
                    i++
                }
                blockDepth > 0 -> {
                    if (c == '/' && next == '*') {
                        blockDepth++
                        i += 2
                    } else if (c == '*' && next == '/') {
                        blockDepth--
                        i += 2
                    } else {
                        if (c == '\n') out.append('\n')
                        i++
                    }
                }
                inTripleString -> {
                    if (c == '"' && next == '"' && next2 == '"') {
                        inTripleString = false
                        out.append("\"\"")
                        i += 3
                    } else {
                        if (c == '\n') out.append('\n')
                        i++
                    }
                }
                inString -> {
                    if (c == '\\') {
                        i += 2
                    } else if (c == '"') {
                        inString = false
                        out.append('"')
                        i++
                    } else {
                        if (c == '\n') out.append('\n')
                        i++
                    }
                }
                inChar -> {
                    if (c == '\\') {
                        i += 2
                    } else if (c == '\'') {
                        inChar = false
                        out.append('\'')
                        i++
                    } else {
                        i++
                    }
                }
                c == '/' && next == '/' -> {
                    inLineComment = true
                    i += 2
                }
                c == '/' && next == '*' -> {
                    blockDepth = 1
                    i += 2
                }
                c == '"' && next == '"' && next2 == '"' -> {
                    inTripleString = true
                    out.append("\"\"")
                    i += 3
                }
                c == '"' -> {
                    inString = true
                    out.append('"')
                    i++
                }
                c == '\'' -> {
                    inChar = true
                    out.append('\'')
                    i++
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun renderMainFile(symbols: List<DiscoveredSymbol>, pkgName: String): String = buildString {
        appendLine("package $pkgName")
        appendLine()
        appendLine("import com.nexustools.knode.jest.dsl.JestSuiteNode")
        appendLine("import com.nexustools.knode.jest.dsl.JestSuiteRegistry")
        appendLine("import com.nexustools.knode.jest.runner.JestRunnerEngine")
        for (sym in symbols) {
            if (!sym.qualifiedName.contains('.')) {
                appendLine("import ${sym.qualifiedName}")
            }
        }
        appendLine()
        appendLine("private fun registerCandidate(candidate: Any?, sink: MutableList<JestSuiteNode>) {")
        appendLine("    if (candidate is JestSuiteNode) {")
        appendLine("        sink.add(candidate)")
        appendLine("    }")
        appendLine("}")
        appendLine()
        appendLine("fun main(args: Array<String>) {")
        for (stmt in mainPrologueLines.orNull.orEmpty()) {
            val trimmed = stmt.trim()
            if (trimmed.isNotEmpty()) {
                appendLine("    $trimmed")
            }
        }
        appendLine("    val discovered = mutableListOf<JestSuiteNode>()")
        for (sym in symbols) {
            when (sym.kind) {
                SymbolKind.PROPERTY, SymbolKind.OBJECT -> {
                    appendLine("    registerCandidate(${sym.qualifiedName}, discovered)")
                }
                SymbolKind.FUNCTION, SymbolKind.CLASS -> {
                    appendLine("    registerCandidate(${sym.qualifiedName}(), discovered)")
                }
            }
        }
        appendLine("    val merged = mutableListOf<JestSuiteNode>()")
        appendLine("    for (suite in discovered) {")
        appendLine("        if (merged.none { it === suite }) {")
        appendLine("            merged.add(suite)")
        appendLine("        }")
        appendLine("    }")
        appendLine("    for (suite in JestSuiteRegistry.all()) {")
        appendLine("        if (merged.none { it === suite }) {")
        appendLine("            merged.add(suite)")
        appendLine("        }")
        appendLine("    }")
        appendLine("    JestRunnerEngine.runMain(args, merged)")
        appendLine("}")
    }

    companion object {
        private val PACKAGE_REGEX = Regex("""(?m)^\s*package\s+([A-Za-z0-9_.`]+)""")
        private val JEST_SUITE_ANNOTATION_REGEX =
            Regex("""@(?:com\.nexustools\.knode\.jest\.dsl\.)?JestSuite\b""")
        private val TOP_LEVEL_VAL_REGEX =
            Regex("""^(?:(public|internal|private)\s+)?val\s+([A-Za-z_][A-Za-z0-9_]*)\b""")
        private val TOP_LEVEL_FUN_REGEX =
            Regex("""^(?:(public|internal|private)\s+)?fun\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(\s*\)""")
        private val TOP_LEVEL_OBJECT_REGEX =
            Regex("""^(?:(public|internal|private)\s+)?object\s+([A-Za-z_][A-Za-z0-9_]*)\b""")
        private val TOP_LEVEL_CLASS_REGEX =
            Regex("""^(?:(public|internal|private)\s+)?class\s+([A-Za-z_][A-Za-z0-9_]*)\b""")
        private val JEST_SUITE_CALL_REGEX =
            Regex("""=\s*(?:jestSuite|JestElectricRunner\s*\.\s*suite)\s*[({]""")
    }
}
