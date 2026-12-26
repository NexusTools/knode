package com.nexustools.knode.codeanalysis

import com.nexustools.knode.ast.model.AstLanguageId
import com.nexustools.knode.ast.registry.AstLanguageRegistry
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite
val workspaceRegistryProjectCacheSuite: JestSuiteNode = jestSuite("WorkspaceRegistryProjectCache") {
    beforeAll {
        CodeAnalysisTestBootstrap.ensureRuntimeInstalled()
        AstPluginRegistrationHelper.registerAll24()
        SemanticAnalyzerRegistry.clear()
        SemanticAnalyzerRegistry.registerDefaults()
    }

    afterAll {
        AstLanguageRegistry.clear()
    }

    describe("Hot-loadable SemanticAnalyzerRegistry, ProjectModelDetector, GitignoreFilter, and PersistentIndexCache") {
        it("hot-loads and unloads custom SemanticAnalyzer plugins at runtime") {
            val customId = "test.jdp.kotlin.override"
            val customAnalyzer = object : SemanticAnalyzer {
                override val id: String = customId
                override val languageIds: Set<String> = setOf(AstLanguageId.KOTLIN)
                override val priority: Int = 100

                override fun analyze(context: SemanticAnalysisContext): FileSemanticModel {
                    val customSym = IndexedSymbol(
                        id = "${context.uri}#CustomJdpMarker@0",
                        name = "CustomJdpMarker",
                        qualifiedName = "CustomJdpMarker",
                        kind = SymbolKind.CONSTANT,
                        uri = context.uri,
                        languageId = context.languageId,
                        range = TextRange.of(0, context.document.length.coerceAtMost(1)),
                        selectionRange = TextRange.of(0, context.document.length.coerceAtMost(1))
                    )
                    val scope = ScopeNode(0, null, ScopeKind.FILE, null, TextRange.of(0, context.document.length), listOf(customSym.id))
                    return FileSemanticModel(
                        uri = context.uri,
                        languageId = context.languageId,
                        contentHash = context.contentHash,
                        symbols = listOf(customSym),
                        symbolTable = SymbolTable(listOf(scope), listOf(customSym))
                    )
                }
            }

            try {
                SemanticAnalyzerRegistry.register(customAnalyzer)
                expect(SemanticAnalyzerRegistry.findForLanguage(AstLanguageId.KOTLIN)?.id).toBe(customId)

                val service = CodeAnalysisService()
                service.openDocument("src/HotReload.kt", "fun normalFn() {}")
                expect(service.documentSymbols("src/HotReload.kt").map { it.symbol.name }).toContain("CustomJdpMarker")

                // Unload plugin dynamically -> reverts to built-in analyzer
                expect(SemanticAnalyzerRegistry.unregister(customId)).toBe(true)
                expect(SemanticAnalyzerRegistry.findForLanguage(AstLanguageId.KOTLIN)?.id).toBe("builtin:kotlin")

                service.refreshIndex(force = true)
                expect(service.documentSymbols("src/HotReload.kt").map { it.symbol.name }).toContain("normalFn")
            } finally {
                SemanticAnalyzerRegistry.unregister(customId)
            }
        }

        it("detects GenericUI, KNode, Gradle KMP, npm/TS, Composer, Cargo, SwiftPM, .NET, Python, and CMake projects") {
            val ws = AnalysisWorkspace()
            ws.openDocument("/ws/gui/genericui.json", """{"name":"MyGenericApp","dependencies":{"core":"1.0"}}""")
            ws.openDocument("/ws/knode-mod/build.gradle.kts", """plugins { alias(libs.plugins.kotlinMultiplatform) }\n// com.nexustools.knode""")
            ws.openDocument("/ws/web/package.json", """{"name":"web-app","dependencies":{"react":"19.0.0"}}""")
            ws.openDocument("/ws/web/tsconfig.json", """{"compilerOptions":{"rootDir":"app"}}""")
            ws.openDocument("/ws/php/composer.json", """{"name":"acme/site","autoload":{"psr-4":{"App\\":"src/"}}}""")
            ws.openDocument("/ws/rs/Cargo.toml", "[package]\nname = \"fast-cli\"\n[dependencies]\nserde = \"1.0\"")
            ws.openDocument("/ws/swift/Package.swift", """let package = Package(name: "SwiftTool")""")
            ws.openDocument("/ws/dotnet/App.csproj", """<Project><ItemGroup><PackageReference Include="Newtonsoft.Json" /></ItemGroup></Project>""")
            ws.openDocument("/ws/py/pyproject.toml", "[project]\nname = \"ml-pipeline\"")
            ws.openDocument("/ws/cpp/CMakeLists.txt", "project(NativeEngine)")

            val projects = ProjectModelDetector.detect(ws)
            val kinds = projects.map { it.kind }.toSet()

            expect(kinds).toContain(ProjectKind.GENERIC_UI)
            expect(kinds).toContain(ProjectKind.KNODE)
            expect(kinds).toContain(ProjectKind.NPM_TS)
            expect(kinds).toContain(ProjectKind.COMPOSER_PHP)
            expect(kinds).toContain(ProjectKind.CARGO)
            expect(kinds).toContain(ProjectKind.SWIFT_PM)
            expect(kinds).toContain(ProjectKind.DOTNET)
            expect(kinds).toContain(ProjectKind.PYTHON)
            expect(kinds).toContain(ProjectKind.CMAKE)

            val tsProject = projects.first { it.kind == ProjectKind.NPM_TS }
            expect(tsProject.sourceRoots).toContain("/ws/web/app")
            expect(tsProject.dependencies).toContain("react")
        }

        it("filters paths via GitignoreFilter and round-trips PersistentIndexCache in binary and on disk") {
            val filter = GitignoreFilter(listOf("build/", "*.log", "!important.log"))
            expect(filter.isIgnored("build/out.jar")).toBe(true)
            expect(filter.isIgnored("debug.log")).toBe(true)
            expect(filter.isIgnored("important.log")).toBe(false)
            expect(filter.isIgnored("src/Main.kt")).toBe(false)

            val service = CodeAnalysisService()
            service.openDocument("src/CacheTarget.kt", "class CachedModel(val id: Int)\nfun getId(m: CachedModel): Int = m.id")

            val cache = PersistentIndexCache()
            val bytes = cache.encodeToBytes(service.index)
            expect(bytes.size).toBeGreaterThan(16)

            val decodedModels = cache.decodeFromBytes(bytes)
            expect(decodedModels.size).toBe(1)
            expect(decodedModels.first().symbols.map { it.name }).toContain("CachedModel")

            // Verify TextRange equality via .packed and toEqual
            val origSym = service.index.symbolsByName("CachedModel").first()
            val decodedSym = decodedModels.first().symbols.first { it.name == "CachedModel" }
            expect(decodedSym.selectionRange.packed).toBe(origSym.selectionRange.packed)
            expect(decodedSym.selectionRange).toEqual(origSym.selectionRange)

            if (CodeAnalysisTestBootstrap.hasWorkingFileSystem()) {
                val baseDir = KNodeOs.tmpdir()
                val pathMod = if (baseDir.contains('\\') || (baseDir.length >= 2 && baseDir[1] == ':')) KNodePath.win32 else KNodePath.posix
                val tempRoot = KNodeFs.mkdtempSync("${baseDir.trimEnd('/', '\\')}${pathMod.sep}knode-ca-test-${KNodeProcess.pid}-")
                try {
                    val srcFile = pathMod.join(tempRoot, "Main.kt")
                    val cacheFile = pathMod.join(tempRoot, "index.kcx")
                    val diskWs = AnalysisWorkspace(listOf(tempRoot))
                    diskWs.saveDocumentToDisk(srcFile, "fun diskHello(): Int = 7")
                    diskWs.scanDiskRoots()
                    val diskIndex = CodeIndex(diskWs)
                    diskIndex.indexWorkspace()

                    cache.saveToDisk(cacheFile, diskIndex)
                    val reloadedIndex = CodeIndex(diskWs)
                    val reloaded = cache.loadIntoIndex(cacheFile, reloadedIndex)
                    expect(reloaded.size).toBe(1)
                    expect(reloadedIndex.symbolsByName("diskHello").size).toBe(1)
                } finally {
                    KNodeFs.rm(tempRoot, KNodeFsRmOptions(recursive = true, force = true)).await()
                }
            }
        }
    }
}
