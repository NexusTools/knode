package com.nexustools.knode.npm.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.MapProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File

/**
 * Consumes the real Kotlin/JS compiler production library outputs (`.mjs`/`.js` and `.d.ts`),
 * rewrites externalized chunk imports to [externalModulePackages] npm specifiers, and emits
 * flattened `index.mjs` (or `index.js`) and `index.d.ts` entrypoints alongside the bundle.
 */
abstract class KNodeGenerateNpmDtsEntryTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val inputSyncDir: DirectoryProperty

    @get:InputFiles
    @get:Optional
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val additionalDtsDirs: ConfigurableFileCollection

    @get:Input
    abstract val moduleBaseName: Property<String>

    @get:Input
    @get:Optional
    abstract val gradleModuleBaseName: Property<String>

    @get:Input
    abstract val moduleFormat: Property<KNodeNpmModuleFormat>

    @get:Input
    abstract val externalModulePackages: MapProperty<String, String>

    @get:Input
    abstract val restParameterMethods: MapProperty<String, List<String>>

    @get:Input
    @get:Optional
    abstract val defaultExportSymbol: Property<String>

    @get:OutputDirectory
    abstract val outputDistDir: DirectoryProperty

    @TaskAction
    open fun generateEntryPoints() {
        val syncDir = inputSyncDir.get().asFile
        if (!syncDir.isDirectory) {
            throw GradleException("Kotlin/JS production library sync directory does not exist: ${syncDir.absolutePath}")
        }
        val extraDtsRoots = additionalDtsDirs.files
            .mapNotNull { file ->
                when {
                    file.isDirectory -> file
                    file.isFile -> file.parentFile
                    else -> null
                }
            }
            .distinct()
        val baseName = moduleBaseName.get().trim()
        val gradleBaseName = gradleModuleBaseName.orNull?.trim().orEmpty()
        val format = moduleFormat.getOrElse(KNodeNpmModuleFormat.ESM)
        val externals = externalModulePackages.getOrElse(emptyMap())
        val restMethods = restParameterMethods.getOrElse(emptyMap())
        val defaultExport = defaultExportSymbol.orNull?.trim().orEmpty()
        val distOut = outputDistDir.get().asFile

        generateDist(
            syncDir = syncDir,
            additionalDtsDirs = extraDtsRoots,
            moduleBaseName = baseName,
            moduleFormat = format,
            externalModulePackages = externals,
            outputDistDir = distOut,
            gradleModuleBaseName = gradleBaseName,
            restParameterMethods = restMethods,
            defaultExportSymbol = defaultExport
        )
    }

    companion object {
        data class FlattenedSymbol(
            val name: String,
            val namespacePath: String,
            val kind: String,
            val isRuntimeValue: Boolean
        )

        data class ParsedDtsExports(
            val topLevelExports: Set<String>,
            val namespacedSymbols: List<FlattenedSymbol>
        )

        private val NAMESPACE_HEADER_REGEX =
            Regex("^\\s*(?:export\\s+)?(?:declare\\s+)?namespace\\s+([A-Za-z_$][A-Za-z0-9_$.]*)\\s*$")
        private val DECL_HEADER_REGEX =
            Regex("^\\s*(?:export\\s+)?(?:declare\\s+)?(?:abstract\\s+)?(class|interface|enum|function|const|let|var|type|namespace)\\s+([A-Za-z_$][A-Za-z0-9_$]*)\\b.*")
        private val TOP_EXPORT_DECL_REGEX =
            Regex("^\\s*export\\s+(?:declare\\s+)?(?:abstract\\s+)?(class|interface|enum|function|const|let|var|type)\\s+([A-Za-z_$][A-Za-z0-9_$]*)\\b.*")
        private val TOP_EXPORT_LIST_REGEX =
            Regex("^\\s*export\\s*(?:type\\s*)?\\{([^}]*)\\}\\s*;?\\s*$")
        private val GENERIC_MODULE_LEAF_NAMES =
            setOf("common", "client", "server", "core", "api", "impl", "runtime", "test", "tests", "jest")

        /**
         * Generates the complete `dist/` directory from the real Kotlin/JS compiler outputs.
         */
        fun generateDist(
            syncDir: File,
            additionalDtsDirs: List<File>,
            moduleBaseName: String,
            moduleFormat: KNodeNpmModuleFormat,
            externalModulePackages: Map<String, String>,
            outputDistDir: File,
            gradleModuleBaseName: String = "",
            restParameterMethods: Map<String, List<String>> = emptyMap(),
            defaultExportSymbol: String = ""
        ) {
            if (outputDistDir.exists()) {
                outputDistDir.deleteRecursively()
            }
            outputDistDir.mkdirs()

            val jsExt = if (moduleFormat == KNodeNpmModuleFormat.ESM) "mjs" else "js"
            val primaryJsFile = findPrimaryJsFile(
                syncDir = syncDir,
                moduleBaseName = moduleBaseName,
                gradleModuleBaseName = gradleModuleBaseName,
                jsExt = jsExt,
                additionalDtsDirs = additionalDtsDirs
            ) ?: throw GradleException(
                "Could not find Kotlin/JS compiled *.$jsExt output for '$moduleBaseName' in ${syncDir.absolutePath}"
            )
            val compilerStem = primaryJsFile.name.removeSuffix(".$jsExt")
            val primaryDtsFile = findPrimaryDtsFile(
                syncDir = syncDir,
                additionalDtsDirs = additionalDtsDirs,
                compilerStem = compilerStem,
                moduleBaseName = moduleBaseName,
                gradleModuleBaseName = gradleModuleBaseName
            ) ?: throw GradleException(
                "Could not find Kotlin/JS compiler-generated .d.ts file for '$compilerStem' in ${syncDir.absolutePath}"
            )

            val externalStemToPackage = buildExternalStemMap(externalModulePackages)
            val mangledExternalJsStems = findMangledExternalJsStems(
                syncDir = syncDir,
                jsExt = jsExt,
                externalStemToPackage = externalStemToPackage,
                compilerStem = compilerStem
            )
            val jsExternalStemToPackage = externalStemToPackage.filterKeys { it !in mangledExternalJsStems }
            val bundleStem = if (compilerStem == "index") "bundle" else compilerStem

            // Copy compiler outputs (JS, maps, wasm, non-external chunks, .d.ts), rewriting external chunk imports.
            val allSourceFiles = syncDir.listFiles().orEmpty().filter { it.isFile }
            for (srcFile in allSourceFiles) {
                if (srcFile.name == "package.json") continue
                if (isJestArtifact(srcFile.name)) continue
                val stemWithoutExt = stripKnownExtension(srcFile.name)
                val isDts = isDtsFileName(srcFile.name)
                val activeExternalMap = if (isDts) externalStemToPackage else jsExternalStemToPackage
                if (stemWithoutExt != compilerStem && stemWithoutExt in activeExternalMap) {
                    continue
                }
                val destName = if (srcFile.canonicalFile == primaryJsFile.canonicalFile) {
                    "$bundleStem.$jsExt"
                } else if (srcFile.canonicalFile == primaryDtsFile.canonicalFile) {
                    "$bundleStem.d.ts"
                } else {
                    srcFile.name
                }
                val destFile = File(outputDistDir, destName)
                val applyRestMethods = if (srcFile.canonicalFile == primaryDtsFile.canonicalFile) {
                    restParameterMethods
                } else {
                    emptyMap()
                }
                copyAndTransformOutputFile(
                    srcFile = srcFile,
                    destFile = destFile,
                    externalStemToPackage = activeExternalMap,
                    restParameterMethods = applyRestMethods
                )
            }

            // Ensure primary .d.ts is present in dist/ even when sourced from additionalDtsDirs.
            val distBundleDts = File(outputDistDir, "$bundleStem.d.ts")
            if (!distBundleDts.isFile) {
                copyAndTransformOutputFile(
                    srcFile = primaryDtsFile,
                    destFile = distBundleDts,
                    externalStemToPackage = externalStemToPackage,
                    restParameterMethods = restParameterMethods
                )
            }
            for (extraDir in additionalDtsDirs) {
                val dtsFiles = extraDir.listFiles().orEmpty()
                    .filter { it.isFile && isDtsFileName(it.name) && !isJestArtifact(it.name) }
                for (dtsFile in dtsFiles) {
                    val stem = stripKnownExtension(dtsFile.name)
                    if (stem != compilerStem && stem in externalStemToPackage) continue
                    val targetName = if (dtsFile.canonicalFile == primaryDtsFile.canonicalFile) {
                        "$bundleStem.d.ts"
                    } else {
                        dtsFile.name
                    }
                    val targetFile = File(outputDistDir, targetName)
                    if (!targetFile.isFile) {
                        val applyRestMethods = if (dtsFile.canonicalFile == primaryDtsFile.canonicalFile) {
                            restParameterMethods
                        } else {
                            emptyMap()
                        }
                        copyAndTransformOutputFile(
                            srcFile = dtsFile,
                            destFile = targetFile,
                            externalStemToPackage = externalStemToPackage,
                            restParameterMethods = applyRestMethods
                        )
                    }
                }
            }

            val dtsContent = distBundleDts.readText(Charsets.UTF_8)
            val parsed = parseDtsExports(dtsContent)
            val uniqueFlattened = deduplicateFlattenedSymbols(parsed)

            val entryDts = renderEntryDts(
                bundleStem = bundleStem,
                symbols = uniqueFlattened,
                defaultExportSymbol = defaultExportSymbol
            )
            File(outputDistDir, "index.d.ts").writeText(entryDts, Charsets.UTF_8)

            val entryJs = renderEntryJs(
                bundleFileName = "$bundleStem.$jsExt",
                moduleFormat = moduleFormat,
                symbols = uniqueFlattened,
                defaultExportSymbol = defaultExportSymbol
            )
            File(outputDistDir, "index.$jsExt").writeText(entryJs, Charsets.UTF_8)
        }

        private fun isDtsFileName(fileName: String): Boolean =
            fileName.endsWith(".d.ts") || fileName.endsWith(".d.mts")

        private fun isJestArtifact(fileName: String): Boolean {
            val stem = stripKnownExtension(fileName)
            return stem.endsWith("-jest") || fileName.contains("-jest.")
        }

        private fun isExcludedPrimaryCandidate(fileName: String): Boolean =
            isJestArtifact(fileName) ||
                fileName.startsWith("kotlin-") ||
                fileName.startsWith("kotlin_") ||
                fileName.startsWith("kotlinx-") ||
                fileName.startsWith("kotlinx_")

        private fun findPrimaryJsFile(
            syncDir: File,
            moduleBaseName: String,
            gradleModuleBaseName: String,
            jsExt: String,
            additionalDtsDirs: List<File>
        ): File? {
            val exact = File(syncDir, "$moduleBaseName.$jsExt")
            if (exact.isFile && !isExcludedPrimaryCandidate(exact.name)) return exact
            if (gradleModuleBaseName.isNotBlank()) {
                val byGradle = File(syncDir, "$gradleModuleBaseName.$jsExt")
                if (byGradle.isFile && !isExcludedPrimaryCandidate(byGradle.name)) return byGradle
            }
            val candidates = syncDir.listFiles().orEmpty()
                .filter {
                    it.isFile &&
                        it.name.endsWith(".$jsExt") &&
                        !it.name.endsWith(".map") &&
                        !isExcludedPrimaryCandidate(it.name)
                }
                .sortedBy { it.name }
            val dtsStems = (listOf(syncDir) + additionalDtsDirs)
                .flatMap { dir -> dir.listFiles().orEmpty().toList() }
                .filter { it.isFile && isDtsFileName(it.name) && !isExcludedPrimaryCandidate(it.name) }
                .mapTo(hashSetOf()) { stripKnownExtension(it.name) }

            return candidates.firstOrNull {
                stripKnownExtension(it.name) in dtsStems &&
                    (it.name.startsWith(moduleBaseName) ||
                        (gradleModuleBaseName.isNotBlank() && it.name.startsWith(gradleModuleBaseName)))
            }
                ?: candidates.firstOrNull { stripKnownExtension(it.name) in dtsStems }
                ?: candidates.firstOrNull { it.name.startsWith(moduleBaseName) }
                ?: candidates.singleOrNull()
                ?: candidates.firstOrNull { !it.name.startsWith("knode-") }
                ?: candidates.firstOrNull()
        }

        private fun findPrimaryDtsFile(
            syncDir: File,
            additionalDtsDirs: List<File>,
            compilerStem: String,
            moduleBaseName: String,
            gradleModuleBaseName: String
        ): File? {
            val searchDirs = listOf(syncDir) + additionalDtsDirs
            val candidateNames = buildList {
                add("$compilerStem.d.ts")
                add("$compilerStem.d.mts")
                add("$moduleBaseName.d.ts")
                add("$moduleBaseName.d.mts")
                if (gradleModuleBaseName.isNotBlank()) {
                    add("$gradleModuleBaseName.d.ts")
                    add("$gradleModuleBaseName.d.mts")
                }
            }.distinct()
            for (dir in searchDirs) {
                for (candidate in candidateNames) {
                    val f = File(dir, candidate)
                    if (f.isFile && !isExcludedPrimaryCandidate(f.name)) return f
                }
            }
            for (dir in searchDirs) {
                val anyDts = dir.listFiles().orEmpty()
                    .filter {
                        it.isFile &&
                            isDtsFileName(it.name) &&
                            it.name != "index.d.ts" &&
                            it.name != "index.d.mts" &&
                            !isExcludedPrimaryCandidate(it.name)
                    }
                    .sortedBy { it.name }
                if (anyDts.isNotEmpty()) {
                    return anyDts.firstOrNull {
                        it.name.startsWith(compilerStem) ||
                            it.name.startsWith(moduleBaseName) ||
                            (gradleModuleBaseName.isNotBlank() && it.name.startsWith(gradleModuleBaseName))
                    } ?: anyDts.first()
                }
            }
            return null
        }

        internal fun buildExternalStemMap(externalModulePackages: Map<String, String>): Map<String, String> {
            val map = linkedMapOf<String, String>()
            for ((rawKey, npmPkg) in externalModulePackages) {
                val key = rawKey.trim()
                val pkg = npmPkg.trim()
                if (key.isEmpty() || pkg.isEmpty()) continue
                if (key.startsWith(":")) {
                    val segments = key.trimStart(':').split(':').filter { it.isNotEmpty() }
                    val dashPath = segments.joinToString("-")
                    val leaf = segments.lastOrNull().orEmpty()
                    if (dashPath.isNotEmpty()) {
                        map[dashPath] = pkg
                        map["knode-$dashPath"] = pkg
                    }
                    if (leaf.isNotEmpty() && (segments.size == 1 || (segments.size == 2 && leaf !in GENERIC_MODULE_LEAF_NAMES))) {
                        map["knode-$leaf"] = pkg
                        if (segments.size == 1) {
                            map[leaf] = pkg
                        }
                    }
                } else {
                    map[key] = pkg
                }
                val pkgSlug = KNodeNpmPackageConfig.sanitizeModuleName(pkg)
                if (pkgSlug.isNotEmpty() && pkgSlug !in GENERIC_MODULE_LEAF_NAMES) {
                    map[pkgSlug] = pkg
                }
            }
            return map
        }

        internal fun findMangledExternalJsStems(
            syncDir: File,
            jsExt: String,
            externalStemToPackage: Map<String, String>,
            compilerStem: String
        ): Set<String> {
            if (externalStemToPackage.isEmpty()) return emptySet()
            val mangledStems = linkedSetOf<String>()
            val importStmtRegex = Regex(
                """import\s+([\s\S]*?)\s+from\s+(['"])\./([^'"]+?)(?:\.mjs|\.js)?\2"""
            )
            val jsFiles = syncDir.listFiles().orEmpty()
                .filter { it.isFile && it.name.endsWith(".$jsExt") && !it.name.endsWith(".map") && !isJestArtifact(it.name) }
            for (jsFile in jsFiles) {
                val ownStem = stripKnownExtension(jsFile.name)
                if (ownStem != compilerStem && ownStem in externalStemToPackage) continue
                val content = jsFile.readText(Charsets.UTF_8)
                for (match in importStmtRegex.findAll(content)) {
                    val clause = match.groupValues[1].trim()
                    val targetStem = stripKnownExtension(match.groupValues[3].trim())
                    if (targetStem == compilerStem || targetStem !in externalStemToPackage) continue
                    val braceStart = clause.indexOf('{')
                    val braceEnd = clause.lastIndexOf('}')
                    if (braceStart >= 0 && braceEnd > braceStart) {
                        val inner = clause.substring(braceStart + 1, braceEnd)
                        for (rawItem in inner.split(',')) {
                            val item = rawItem.trim()
                            if (item.isEmpty()) continue
                            val asParts = item.split(Regex("""\s+as\s+"""))
                            val importedSymbol = asParts[0].trim()
                            val aliasSymbol = asParts.getOrNull(1)?.trim()
                            if ((aliasSymbol != null && importedSymbol != aliasSymbol) ||
                                isKotlinMangledIdentifier(importedSymbol)
                            ) {
                                mangledStems.add(targetStem)
                                break
                            }
                        }
                    }
                }
            }
            return mangledStems
        }

        internal fun isKotlinMangledIdentifier(ident: String): Boolean {
            if (ident.isEmpty()) return false
            if (ident.contains('$') || ident.startsWith('_')) return true
            if (Regex("""_[0-9a-z]+$""").containsMatchIn(ident)) return true
            return Regex("""(?=[a-z0-9]*\d)[a-z0-9]{10,}$""").containsMatchIn(ident)
        }

        private fun stripKnownExtension(fileName: String): String = when {
            fileName.endsWith(".d.mts") -> fileName.removeSuffix(".d.mts")
            fileName.endsWith(".d.ts") -> fileName.removeSuffix(".d.ts")
            fileName.endsWith(".mjs.map") -> fileName.removeSuffix(".mjs.map")
            fileName.endsWith(".js.map") -> fileName.removeSuffix(".js.map")
            fileName.endsWith(".mjs") -> fileName.removeSuffix(".mjs")
            fileName.endsWith(".js") -> fileName.removeSuffix(".js")
            fileName.endsWith(".wasm") -> fileName.removeSuffix(".wasm")
            else -> fileName.substringBeforeLast('.')
        }

        private fun copyAndTransformOutputFile(
            srcFile: File,
            destFile: File,
            externalStemToPackage: Map<String, String>,
            restParameterMethods: Map<String, List<String>>
        ) {
            val isDts = isDtsFileName(srcFile.name)
            val isJs = srcFile.name.endsWith(".mjs") || srcFile.name.endsWith(".js")
            if (!isDts && !isJs) {
                srcFile.copyTo(destFile, overwrite = true)
                return
            }
            var content = srcFile.readText(Charsets.UTF_8)
            if (externalStemToPackage.isNotEmpty()) {
                content = rewriteExternalImports(content, externalStemToPackage)
            }
            if (isDts) {
                content = stripKotlinDoNotUseBrand(content)
                if (restParameterMethods.isNotEmpty()) {
                    content = applyRestParametersToDts(content, restParameterMethods)
                }
            }
            destFile.writeText(content, Charsets.UTF_8)
        }

        /**
         * Strips Kotlin/JS sealed/interface `__doNotUseOrImplementIt` branding properties
         * from emitted `.d.ts` / `.d.mts` files (both multi-line interface blocks and single-line class members).
         */
        fun stripKotlinDoNotUseBrand(dts: String): String {
            val lines = dts.lines()
            val out = ArrayList<String>(lines.size)
            val startRegex = Regex("""^\s*(?:readonly\s+)?__doNotUseOrImplementIt\b\s*\??\s*:""")
            var skipping = false
            var braceBalance = 0

            for (line in lines) {
                if (!skipping) {
                    if (startRegex.containsMatchIn(line)) {
                        braceBalance = countBraceDelta(line)
                        val terminated = braceBalance <= 0 && line.trimEnd().endsWith(";")
                        skipping = !terminated
                        continue
                    }
                    out.add(line)
                } else {
                    braceBalance += countBraceDelta(line)
                    if (braceBalance <= 0 && line.trimEnd().endsWith(";")) {
                        skipping = false
                        braceBalance = 0
                    }
                }
            }
            return out.joinToString("\n")
        }

        private fun countBraceDelta(line: String): Int {
            var delta = 0
            var stringQuote: Char? = null
            var escaped = false
            for (ch in line) {
                if (stringQuote != null) {
                    if (escaped) {
                        escaped = false
                    } else if (ch == '\\') {
                        escaped = true
                    } else if (ch == stringQuote) {
                        stringQuote = null
                    }
                    continue
                }
                if (ch == '\'' || ch == '"' || ch == '`') {
                    stringQuote = ch
                } else if (ch == '{') {
                    delta++
                } else if (ch == '}') {
                    delta--
                }
            }
            return delta
        }

        /**
         * Rewrites single-parameter `Array<...>` signatures to `...paramName: Array<...>`
         * for configured methods inside matching top-level `export declare (abstract )?class` bodies.
         */
        fun applyRestParametersToDts(
            dts: String,
            restParameterMethods: Map<String, List<String>>
        ): String {
            if (restParameterMethods.isEmpty()) return dts
            val normalizedMap = buildMap<String, Set<String>> {
                for ((cls, methods) in restParameterMethods) {
                    val cleanCls = cls.trim()
                    if (cleanCls.isEmpty()) continue
                    val methodSet = methods.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                    if (methodSet.isEmpty()) continue
                    put(cleanCls, methodSet)
                    if (cleanCls.contains('.')) {
                        put(cleanCls.substringAfterLast('.'), methodSet)
                    }
                }
            }
            if (normalizedMap.isEmpty()) return dts

            val classHeaderRegex = Regex("""^\s*export\s+(?:declare\s+)?(?:abstract\s+)?class\s+([A-Za-z_$][A-Za-z0-9_$]*)\b.*\{""")
            val lines = dts.lines()
            val out = ArrayList<String>(lines.size)
            var depth = 0
            var activeClassBodyDepth = -1
            var activeMethods: Set<String> = emptySet()

            for (line in lines) {
                var emittedLine = line
                if (depth == 0) {
                    val clsMatch = classHeaderRegex.find(line)
                    if (clsMatch != null) {
                        val clsName = clsMatch.groupValues[1]
                        val methods = normalizedMap[clsName]
                        if (methods != null) {
                            activeMethods = methods
                            activeClassBodyDepth = depth + 1
                        }
                    }
                } else if (activeClassBodyDepth > 0 && depth == activeClassBodyDepth) {
                    emittedLine = rewriteRestParametersOnMemberLine(line, activeMethods)
                }

                out.add(emittedLine)
                depth += countBraceDelta(line)
                if (depth < 0) depth = 0
                if (activeClassBodyDepth > 0 && depth < activeClassBodyDepth) {
                    activeClassBodyDepth = -1
                    activeMethods = emptySet()
                }
            }
            return out.joinToString("\n")
        }

        private fun rewriteRestParametersOnMemberLine(line: String, methods: Set<String>): String {
            for (methodName in methods) {
                val candidates = if (methodName == "constructor") {
                    listOf(
                        Regex("""\bconstructor\s*\(\s*([A-Za-z_$][A-Za-z0-9_$]*)(\??)\s*:\s*Array<""") to false
                    )
                } else {
                    val escaped = Regex.escape(methodName)
                    listOf(
                        Regex("""(?:^|[\s.])(?:static\s+)?$escaped\s*(?:<[^>]*>\s*)?\(\s*([A-Za-z_$][A-Za-z0-9_$]*)(\??)\s*:\s*Array<""") to false,
                        Regex("""(?:^|[\s.])static\s+get\s+$escaped\s*\(\s*\)\s*:\s*\(\s*([A-Za-z_$][A-Za-z0-9_$]*)(\??)\s*:\s*Array<""") to true
                    )
                }
                for ((pattern, requireArrow) in candidates) {
                    val match = pattern.find(line) ?: continue
                    val paramGroup = match.groups[1] ?: continue
                    val optGroup = match.groups[2] ?: continue
                    val arrayGenericStart = match.range.last // index of '<' in Array<
                    var angleDepth = 1
                    var pos = arrayGenericStart + 1
                    while (pos < line.length && angleDepth > 0) {
                        when (line[pos]) {
                            '<' -> angleDepth++
                            '>' -> angleDepth--
                        }
                        pos++
                    }
                    if (angleDepth != 0) continue
                    while (pos < line.length && line[pos].isWhitespace()) {
                        pos++
                    }
                    if (pos >= line.length || line[pos] != ')') continue
                    if (requireArrow) {
                        pos++
                        while (pos < line.length && line[pos].isWhitespace()) {
                            pos++
                        }
                        if (pos + 1 >= line.length || line[pos] != '=' || line[pos + 1] != '>') continue
                    }
                    return line.substring(0, paramGroup.range.first) +
                        "..." +
                        paramGroup.value +
                        line.substring(optGroup.range.last + 1)
                }
            }
            return line
        }

        /**
         * Rewrites relative Kotlin/JS module chunk imports (e.g. `./knode-extensions-binarycodecs.mjs`)
         * to their configured external npm package specifiers.
         */
        fun rewriteExternalImports(
            content: String,
            externalStemToPackage: Map<String, String>
        ): String {
            if (externalStemToPackage.isEmpty()) return content
            var updated = content
            for ((stem, pkg) in externalStemToPackage) {
                val escapedStem = Regex.escape(stem)
                val importRegex = Regex(
                    """(['"])\./$escapedStem(?:\.mjs|\.js|\.d\.ts|\.d\.mts)?\1"""
                )
                updated = importRegex.replace(updated) { match ->
                    val quote = match.groupValues[1]
                    "$quote$pkg$quote"
                }
            }
            return updated
        }

        /**
         * Parses top-level exports and package-namespaced `@JsExport` declarations from a compiler-emitted `.d.ts`.
         */
        fun parseDtsExports(dtsContent: String): ParsedDtsExports {
            val topLevel = linkedSetOf<String>()
            val namespaced = mutableListOf<FlattenedSymbol>()
            val stmt = StringBuilder()
            val namespaceStack = ArrayDeque<Pair<Int, String>>()

            var depth = 0
            var inLineComment = false
            var inBlockComment = false
            var stringQuote: Char? = null
            var escaped = false

            fun isAtCollectableDepth(): Boolean =
                depth == 0 || (namespaceStack.isNotEmpty() && depth == namespaceStack.last().first)

            fun currentNamespacePath(): String =
                namespaceStack.joinToString(".") { it.second }

            fun flushStatement(openedBrace: Boolean) {
                val raw = stmt.toString().trim()
                stmt.setLength(0)
                if (raw.isEmpty()) return

                if (openedBrace && isAtCollectableDepth()) {
                    val nsMatch = NAMESPACE_HEADER_REGEX.matchEntire(raw)
                    if (nsMatch != null) {
                        val nsName = nsMatch.groupValues[1]
                        val isPackageSegment = nsName.split('.').all { it.isNotEmpty() && it[0].isLowerCase() }
                        if (isPackageSegment) {
                            namespaceStack.addLast((depth + 1) to nsName)
                        } else if (namespaceStack.isNotEmpty()) {
                            namespaced.add(
                                FlattenedSymbol(
                                    name = nsName,
                                    namespacePath = currentNamespacePath(),
                                    kind = "namespace",
                                    isRuntimeValue = true
                                )
                            )
                        }
                        return
                    }
                    if (depth == 0) {
                        val topDecl = TOP_EXPORT_DECL_REGEX.matchEntire(raw)
                        if (topDecl != null) {
                            topLevel.add(topDecl.groupValues[2])
                        }
                        return
                    }
                }

                if (!openedBrace && depth == 0) {
                    val topDecl = TOP_EXPORT_DECL_REGEX.matchEntire(raw)
                    if (topDecl != null) {
                        topLevel.add(topDecl.groupValues[2])
                        return
                    }
                    val listMatch = TOP_EXPORT_LIST_REGEX.matchEntire(raw)
                    if (listMatch != null) {
                        for (item in listMatch.groupValues[1].split(',')) {
                            val clean = item.trim()
                            if (clean.isEmpty()) continue
                            val exportedName = if (clean.contains(" as ")) {
                                clean.substringAfterLast(" as ").trim()
                            } else {
                                clean
                            }
                            if (exportedName.isNotEmpty()) {
                                topLevel.add(exportedName)
                            }
                        }
                    }
                    return
                }

                if (namespaceStack.isNotEmpty() && depth == namespaceStack.last().first) {
                    val decl = DECL_HEADER_REGEX.matchEntire(raw)
                    if (decl != null) {
                        val kind = decl.groupValues[1]
                        val ident = decl.groupValues[2]
                        namespaced.add(
                            FlattenedSymbol(
                                name = ident,
                                namespacePath = currentNamespacePath(),
                                kind = kind,
                                isRuntimeValue = kind != "interface" && kind != "type"
                            )
                        )
                    }
                }
            }

            val len = dtsContent.length
            var i = 0
            while (i < len) {
                val ch = dtsContent[i]
                val next = if (i + 1 < len) dtsContent[i + 1] else '\u0000'

                if (inLineComment) {
                    if (ch == '\n') {
                        inLineComment = false
                    }
                    i++
                    continue
                }

                if (inBlockComment) {
                    if (ch == '*' && next == '/') {
                        inBlockComment = false
                        i += 2
                    } else {
                        i++
                    }
                    continue
                }

                if (stringQuote != null) {
                    if (isAtCollectableDepth()) stmt.append(ch)
                    if (escaped) {
                        escaped = false
                    } else if (ch == '\\') {
                        escaped = true
                    } else if (ch == stringQuote) {
                        stringQuote = null
                    }
                    i++
                    continue
                }

                if (ch == '/' && next == '/') {
                    inLineComment = true
                    i += 2
                    continue
                }
                if (ch == '/' && next == '*') {
                    inBlockComment = true
                    i += 2
                    continue
                }
                if (ch == '\'' || ch == '"' || ch == '`') {
                    stringQuote = ch
                    if (isAtCollectableDepth()) stmt.append(ch)
                    i++
                    continue
                }

                when (ch) {
                    '{' -> {
                        if (isAtCollectableDepth()) {
                            flushStatement(openedBrace = true)
                        } else {
                            stmt.setLength(0)
                        }
                        depth++
                    }
                    '}' -> {
                        if (isAtCollectableDepth()) {
                            flushStatement(openedBrace = false)
                        } else {
                            stmt.setLength(0)
                        }
                        if (depth > 0) depth--
                        while (namespaceStack.isNotEmpty() && depth < namespaceStack.last().first) {
                            namespaceStack.removeLast()
                        }
                    }
                    ';' -> {
                        if (isAtCollectableDepth()) {
                            flushStatement(openedBrace = false)
                        } else {
                            stmt.setLength(0)
                        }
                    }
                    '\r', '\n' -> {
                        if (isAtCollectableDepth()) stmt.append(' ')
                    }
                    else -> {
                        if (isAtCollectableDepth()) {
                            stmt.append(ch)
                        }
                    }
                }
                i++
            }
            if (depth == 0) {
                flushStatement(openedBrace = false)
            }
            return ParsedDtsExports(topLevelExports = topLevel, namespacedSymbols = namespaced)
        }

        private fun deduplicateFlattenedSymbols(parsed: ParsedDtsExports): List<FlattenedSymbol> {
            val seen = linkedSetOf<String>()
            seen.addAll(parsed.topLevelExports)
            val result = mutableListOf<FlattenedSymbol>()
            for (symbol in parsed.namespacedSymbols) {
                if (seen.add(symbol.name)) {
                    result.add(symbol)
                }
            }
            return result
        }

        fun renderEntryDts(
            bundleStem: String,
            symbols: List<FlattenedSymbol>,
            defaultExportSymbol: String = ""
        ): String {
            val lines = mutableListOf<String>()
            if (symbols.isNotEmpty()) {
                lines.add("import * as _bundle from './$bundleStem.js';")
            }
            lines.add("export * from './$bundleStem.js';")
            for (symbol in symbols) {
                lines.add("export import ${symbol.name} = _bundle.${symbol.namespacePath}.${symbol.name};")
            }
            val cleanDefault = defaultExportSymbol.trim()
            if (cleanDefault.isNotEmpty()) {
                if (symbols.none { it.name == cleanDefault }) {
                    lines.add("import { $cleanDefault } from './$bundleStem.js';")
                }
                lines.add("export default $cleanDefault;")
            }
            lines.add("")
            return lines.joinToString("\n")
        }

        fun renderEntryJs(
            bundleFileName: String,
            moduleFormat: KNodeNpmModuleFormat,
            symbols: List<FlattenedSymbol>,
            defaultExportSymbol: String = ""
        ): String {
            val runtimeSymbols = symbols.filter { it.isRuntimeValue }
            val lines = mutableListOf<String>()
            if (moduleFormat == KNodeNpmModuleFormat.ESM) {
                if (runtimeSymbols.isNotEmpty()) {
                    lines.add("import * as _bundle from './$bundleFileName';")
                }
                lines.add("export * from './$bundleFileName';")
                for (symbol in runtimeSymbols) {
                    val accessChain = symbol.namespacePath.split('.').joinToString("?.")
                    lines.add("export const ${symbol.name} = _bundle.$accessChain?.${symbol.name};")
                }
                val cleanDefault = defaultExportSymbol.trim()
                if (cleanDefault.isNotEmpty()) {
                    if (runtimeSymbols.none { it.name == cleanDefault }) {
                        lines.add("import { $cleanDefault } from './$bundleFileName';")
                    }
                    lines.add("export default $cleanDefault;")
                }
            } else {
                lines.add("const _bundle = require('./$bundleFileName');")
                lines.add("Object.assign(exports, _bundle);")
                for (symbol in runtimeSymbols) {
                    val accessChain = symbol.namespacePath.split('.').joinToString("?.")
                    lines.add("exports.${symbol.name} = _bundle.$accessChain?.${symbol.name};")
                }
            }
            lines.add("")
            return lines.joinToString("\n")
        }
    }
}
