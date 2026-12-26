package com.nexustools.knode.codeanalysis

/**
 * Detects project ecosystems (GenericUI, KNode, Gradle KMP, npm/TS, Composer/PHP,
 * Cargo, SwiftPM, .NET, Python, CMake), source roots, test roots, and dependencies.
 */
object ProjectModelDetector {
    val MANIFEST_FILENAMES: Set<String> = setOf(
        "genericui.json",
        "knode.json",
        "settings.gradle.kts",
        "settings.gradle",
        "build.gradle.kts",
        "build.gradle",
        "package.json",
        "tsconfig.json",
        "composer.json",
        "Cargo.toml",
        "Package.swift",
        "Directory.Build.props",
        "pyproject.toml",
        "setup.py",
        "requirements.txt",
        "CMakeLists.txt"
    )

    fun detect(workspace: AnalysisWorkspace): List<DetectedProject> {
        val docs = workspace.allSnapshots()
        val docsByUri = docs.associateBy { it.uri }
        val detected = ArrayList<DetectedProject>()
        val seenRoots = HashSet<String>()

        val sortedDocs = docs.sortedBy { it.uri }
        for (doc in sortedDocs) {
            val fileName = doc.uri.substringAfterLast('/')
            val rootDir = doc.uri.substringBeforeLast('/', "")
            val rootUri = if (rootDir.isEmpty()) "/" else rootDir

            when {
                fileName == "genericui.json" -> {
                    seenRoots.add(rootUri)
                    detected.add(parseGenericUiManifest(rootUri, doc))
                }
                fileName == "knode.json" -> {
                    seenRoots.add(rootUri)
                    detected.add(parseKNodeManifest(rootUri, doc))
                }
                fileName == "build.gradle.kts" || fileName == "build.gradle" || fileName == "settings.gradle.kts" -> {
                    val project = parseGradleProject(rootUri, doc, docsByUri.keys)
                    if (project != null) {
                        val key = "$rootUri|${project.kind}"
                        if (seenRoots.add(key)) {
                            detected.add(project)
                        }
                    }
                }
                fileName == "package.json" || fileName == "tsconfig.json" -> {
                    val key = "$rootUri|NPM_TS"
                    if (seenRoots.add(key)) {
                        val pkgDoc = docsByUri[joinPath(rootDir, "package.json")] ?: doc
                        val tsDoc = docsByUri[joinPath(rootDir, "tsconfig.json")]
                        detected.add(parseNpmTsProject(rootUri, pkgDoc, tsDoc))
                    }
                }
                fileName == "composer.json" -> {
                    seenRoots.add("$rootUri|COMPOSER_PHP")
                    detected.add(parseComposerProject(rootUri, doc))
                }
                fileName == "Cargo.toml" -> {
                    seenRoots.add("$rootUri|CARGO")
                    detected.add(parseCargoProject(rootUri, doc))
                }
                fileName == "Package.swift" -> {
                    seenRoots.add("$rootUri|SWIFT_PM")
                    detected.add(parseSwiftPmProject(rootUri, doc))
                }
                fileName.endsWith(".csproj") || fileName.endsWith(".sln") -> {
                    val key = "$rootUri|DOTNET"
                    if (seenRoots.add(key)) {
                        detected.add(parseDotNetProject(rootUri, doc))
                    }
                }
                fileName == "pyproject.toml" || fileName == "setup.py" || fileName == "requirements.txt" -> {
                    val key = "$rootUri|PYTHON"
                    if (seenRoots.add(key)) {
                        detected.add(parsePythonProject(rootUri, doc))
                    }
                }
                fileName == "CMakeLists.txt" -> {
                    seenRoots.add("$rootUri|CMAKE")
                    detected.add(parseCmakeProject(rootUri, doc))
                }
            }
        }
        return detected
    }

    private fun parseGenericUiManifest(rootUri: String, doc: WorkspaceDocument): DetectedProject {
        val name = extractJsonStringField(doc.text, "name") ?: rootUri.substringAfterLast('/')
        return DetectedProject(
            rootUri = rootUri,
            kind = ProjectKind.GENERIC_UI,
            name = name,
            manifestUri = doc.uri,
            sourceRoots = listOf(joinPath(rootUri, "src/commonMain/kotlin")),
            testRoots = listOf(joinPath(rootUri, "src/commonJestElectricRunner/kotlin")),
            dependencies = extractJsonObjectKeys(doc.text, "dependencies")
        )
    }

    private fun parseKNodeManifest(rootUri: String, doc: WorkspaceDocument): DetectedProject {
        val name = extractJsonStringField(doc.text, "name") ?: rootUri.substringAfterLast('/')
        return DetectedProject(
            rootUri = rootUri,
            kind = ProjectKind.KNODE,
            name = name,
            manifestUri = doc.uri,
            sourceRoots = listOf(joinPath(rootUri, "src/commonMain/kotlin")),
            testRoots = listOf(joinPath(rootUri, "src/commonJest/kotlin")),
            dependencies = extractJsonObjectKeys(doc.text, "dependencies")
        )
    }

    private fun parseGradleProject(
        rootUri: String,
        doc: WorkspaceDocument,
        allUris: Set<String>
    ): DetectedProject? {
        val text = doc.text
        val isGenericUi = text.contains("genericui", ignoreCase = true) ||
            text.contains("GenericUI", ignoreCase = false)
        val isKNode = text.contains("com.nexustools.knode") || text.contains("knode")
        val isKmp = text.contains("kotlinMultiplatform") || text.contains("kotlin(\"multiplatform\")") || text.contains("commonMain")

        val kind = when {
            isGenericUi -> ProjectKind.GENERIC_UI
            isKNode -> ProjectKind.KNODE
            isKmp -> ProjectKind.GRADLE_KMP
            else -> ProjectKind.GRADLE_KMP
        }
        val projectName = extractRegexGroup(text, Regex("""rootProject\.name\s*=\s*"([^"]+)""""))
            ?: rootUri.substringAfterLast('/').ifEmpty { "gradle-project" }

        val srcRoots = linkedSetOf<String>()
        val testRoots = linkedSetOf<String>()
        val candidateSourceDirs = listOf(
            "src/commonMain/kotlin",
            "src/jvmMain/kotlin",
            "src/androidMain/kotlin",
            "src/main/kotlin",
            "src/main/java"
        )
        val candidateTestDirs = listOf(
            "src/commonJest/kotlin",
            "src/commonJestElectricRunner/kotlin",
            "src/jest/kotlin"
        )
        for (rel in candidateSourceDirs) {
            val abs = joinPath(rootUri, rel)
            if (allUris.any { it.startsWith("$abs/") } || isKmp) {
                srcRoots.add(abs)
            }
        }
        if (srcRoots.isEmpty()) {
            srcRoots.add(joinPath(rootUri, "src/main/kotlin"))
        }
        for (rel in candidateTestDirs) {
            val abs = joinPath(rootUri, rel)
            if (allUris.any { it.startsWith("$abs/") } || (kind == ProjectKind.KNODE && rel == "src/commonJest/kotlin")) {
                testRoots.add(abs)
            }
        }

        val deps = Regex("""(?:api|implementation)\s*\(\s*(?:project\("([^"]+)"\)|"([^"]+)")""")
            .findAll(text)
            .mapNotNull { it.groupValues[1].ifEmpty { it.groupValues[2] }.takeIf { s -> s.isNotEmpty() } }
            .distinct()
            .toList()

        return DetectedProject(
            rootUri = rootUri,
            kind = kind,
            name = projectName,
            manifestUri = doc.uri,
            sourceRoots = srcRoots.toList(),
            testRoots = testRoots.toList(),
            dependencies = deps
        )
    }

    private fun parseNpmTsProject(
        rootUri: String,
        pkgDoc: WorkspaceDocument,
        tsDoc: WorkspaceDocument?
    ): DetectedProject {
        val text = pkgDoc.text
        val name = extractJsonStringField(text, "name") ?: rootUri.substringAfterLast('/')
        val deps = (extractJsonObjectKeys(text, "dependencies") + extractJsonObjectKeys(text, "devDependencies")).distinct()
        val rootDir = tsDoc?.let { extractJsonStringField(it.text, "rootDir") } ?: "src"
        return DetectedProject(
            rootUri = rootUri,
            kind = ProjectKind.NPM_TS,
            name = name,
            manifestUri = pkgDoc.uri,
            sourceRoots = listOf(joinPath(rootUri, rootDir.trimStart('.', '/').ifEmpty { "src" })),
            testRoots = listOf(joinPath(rootUri, "test"), joinPath(rootUri, "tests")),
            dependencies = deps
        )
    }

    private fun parseComposerProject(rootUri: String, doc: WorkspaceDocument): DetectedProject {
        val name = extractJsonStringField(doc.text, "name") ?: rootUri.substringAfterLast('/')
        val psr4Roots = Regex(""""[^"]+\\\\?"\s*:\s*"([^"]+)"""")
            .findAll(doc.text)
            .map { joinPath(rootUri, it.groupValues[1].trimEnd('/')) }
            .distinct()
            .toList()
        return DetectedProject(
            rootUri = rootUri,
            kind = ProjectKind.COMPOSER_PHP,
            name = name,
            manifestUri = doc.uri,
            sourceRoots = psr4Roots.ifEmpty { listOf(joinPath(rootUri, "src")) },
            testRoots = listOf(joinPath(rootUri, "tests")),
            dependencies = extractJsonObjectKeys(doc.text, "require")
        )
    }

    private fun parseCargoProject(rootUri: String, doc: WorkspaceDocument): DetectedProject {
        val name = extractTomlStringField(doc.text, "name") ?: rootUri.substringAfterLast('/')
        val deps = extractTomlSectionKeys(doc.text, "dependencies")
        return DetectedProject(
            rootUri = rootUri,
            kind = ProjectKind.CARGO,
            name = name,
            manifestUri = doc.uri,
            sourceRoots = listOf(joinPath(rootUri, "src")),
            testRoots = listOf(joinPath(rootUri, "tests")),
            dependencies = deps
        )
    }

    private fun parseSwiftPmProject(rootUri: String, doc: WorkspaceDocument): DetectedProject {
        val name = extractRegexGroup(doc.text, Regex("""name\s*:\s*"([^"]+)""""))
            ?: rootUri.substringAfterLast('/')
        return DetectedProject(
            rootUri = rootUri,
            kind = ProjectKind.SWIFT_PM,
            name = name,
            manifestUri = doc.uri,
            sourceRoots = listOf(joinPath(rootUri, "Sources")),
            testRoots = listOf(joinPath(rootUri, "Tests"))
        )
    }

    private fun parseDotNetProject(rootUri: String, doc: WorkspaceDocument): DetectedProject {
        val fileName = doc.uri.substringAfterLast('/')
        val name = fileName.substringBeforeLast('.')
        val deps = Regex("""<PackageReference\s+Include="([^"]+)"""")
            .findAll(doc.text)
            .map { it.groupValues[1] }
            .toList()
        return DetectedProject(
            rootUri = rootUri,
            kind = ProjectKind.DOTNET,
            name = name,
            manifestUri = doc.uri,
            sourceRoots = listOf(rootUri),
            dependencies = deps
        )
    }

    private fun parsePythonProject(rootUri: String, doc: WorkspaceDocument): DetectedProject {
        val name = extractTomlStringField(doc.text, "name")
            ?: extractRegexGroup(doc.text, Regex("""name\s*=\s*['"]([^'"]+)['"]"""))
            ?: rootUri.substringAfterLast('/')
        return DetectedProject(
            rootUri = rootUri,
            kind = ProjectKind.PYTHON,
            name = name,
            manifestUri = doc.uri,
            sourceRoots = listOf(joinPath(rootUri, "src"), rootUri).distinct(),
            testRoots = listOf(joinPath(rootUri, "tests"))
        )
    }

    private fun parseCmakeProject(rootUri: String, doc: WorkspaceDocument): DetectedProject {
        val name = extractRegexGroup(doc.text, Regex("""project\s*\(\s*([A-Za-z0-9_.-]+)""", RegexOption.IGNORE_CASE))
            ?: rootUri.substringAfterLast('/')
        return DetectedProject(
            rootUri = rootUri,
            kind = ProjectKind.CMAKE,
            name = name,
            manifestUri = doc.uri,
            sourceRoots = listOf(joinPath(rootUri, "src"), joinPath(rootUri, "include"))
        )
    }

    private fun joinPath(base: String, child: String): String {
        val cleanBase = base.trimEnd('/')
        val cleanChild = child.trimStart('/')
        return if (cleanBase.isEmpty()) cleanChild else "$cleanBase/$cleanChild"
    }

    private fun extractRegexGroup(text: String, regex: Regex): String? =
        regex.find(text)?.groupValues?.getOrNull(1)

    private fun extractJsonStringField(json: String, field: String): String? =
        Regex(""""${Regex.escape(field)}"\s*:\s*"([^"]*)"""")
            .find(json)?.groupValues?.getOrNull(1)

    private fun extractJsonObjectKeys(json: String, field: String): List<String> {
        val match = Regex(""""${Regex.escape(field)}"\s*:\s*\{([^}]*)\}""")
            .find(json) ?: return emptyList()
        return Regex(""""([^"]+)"\s*:""")
            .findAll(match.groupValues[1])
            .map { it.groupValues[1] }
            .toList()
    }

    private fun extractTomlStringField(toml: String, field: String): String? =
        Regex("""^\s*${Regex.escape(field)}\s*=\s*"([^"]*)"""", RegexOption.MULTILINE)
            .find(toml)?.groupValues?.getOrNull(1)

    private fun extractTomlSectionKeys(toml: String, section: String): List<String> {
        val lines = toml.lines()
        val keys = ArrayList<String>()
        var inSection = false
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith('[')) {
                inSection = trimmed == "[$section]"
                continue
            }
            if (inSection && trimmed.isNotEmpty() && !trimmed.startsWith('#')) {
                val eqIdx = trimmed.indexOf('=')
                if (eqIdx > 0) {
                    keys.add(trimmed.substring(0, eqIdx).trim().trim('"'))
                }
            }
        }
        return keys
    }
}
