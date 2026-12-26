package com.nexustools.knode.npm.gradle

import com.nexustools.knode.npm.gradle.KNodeNpmPluginTestHarness.assertContains
import com.nexustools.knode.npm.gradle.KNodeNpmPluginTestHarness.assertEquals
import com.nexustools.knode.npm.gradle.KNodeNpmPluginTestHarness.assertFailsWith
import com.nexustools.knode.npm.gradle.KNodeNpmPluginTestHarness.assertFalse
import com.nexustools.knode.npm.gradle.KNodeNpmPluginTestHarness.assertNotContains
import com.nexustools.knode.npm.gradle.KNodeNpmPluginTestHarness.assertNotNull
import com.nexustools.knode.npm.gradle.KNodeNpmPluginTestHarness.assertNull
import com.nexustools.knode.npm.gradle.KNodeNpmPluginTestHarness.assertTrue
import com.nexustools.knode.npm.gradle.KNodeNpmPluginTestHarness.test
import com.nexustools.knode.npm.gradle.KNodeNpmPluginTestHarness.withTempDir
import org.gradle.api.GradleException
import org.gradle.api.internal.project.ProjectInternal
import org.gradle.testfixtures.ProjectBuilder
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrTarget
import java.io.File

object KNodeNpmPackagePluginTest {
    fun runAll() {
        println("[KNodeNpmPackagePluginTest]")

        test("configures KNodeNpmPackageConfig defaults, mutable collections, and ESM/COMMONJS constants") {
            val cfg = KNodeNpmPackageConfig()
            assertEquals(true, cfg.enabled)
            assertEquals(KNodeNpmModuleFormat.ESM, cfg.ESM)
            assertEquals(KNodeNpmModuleFormat.COMMONJS, cfg.COMMONJS)
            assertEquals(KNodeNpmModuleFormat.ESM, cfg.moduleFormat)
            assertEquals("1.0.0", cfg.packageVersion)
            assertEquals("MIT", cfg.license)
            assertEquals("NexusTools", cfg.author)
            assertEquals("public", cfg.publishAccess)
            assertEquals("latest", cfg.publishTag)
            assertEquals(">=20.0.0", cfg.enginesNode)
            assertEquals(true, cfg.autoInstallKNodeRuntime)

            cfg.packageName = "@nexustools/opc"
            cfg.moduleFormat = cfg.COMMONJS
            cfg.dependencies = mutableMapOf("@nexustools/binarycodecs" to "^1.0.0")
            cfg.requiredNodeBuiltins = mutableListOf("zlib", "fs")
            cfg.export("./sub", "./dist/sub.mjs", "./dist/sub.d.ts")

            assertEquals("nexustools-opc", cfg.sanitizedPackageSlug())
            assertEquals(KNodeNpmModuleFormat.COMMONJS, cfg.moduleFormat)
            assertEquals(mapOf("@nexustools/binarycodecs" to "^1.0.0"), cfg.dependencies)
            assertEquals(listOf("zlib", "fs"), cfg.requiredNodeBuiltins)
            assertEquals("./dist/sub.mjs", cfg.exports["./sub"]?.importPath)
        }

        test("wires dual jsWeb/jsNode project targeting jsNode only and keeping jsWeb isolated") {
            withTempDir { dir ->
                val root = ProjectBuilder.builder().withName("knode").withProjectDir(dir).build()
                val nodeJsProj = ProjectBuilder.builder().withName("nodejs").withParent(root).build()
                val extProj = ProjectBuilder.builder().withName("opc").withParent(root).build()

                extProj.plugins.apply("org.jetbrains.kotlin.multiplatform")
                extProj.plugins.apply(KNodeNpmPackagePlugin::class.java)

                val kmp = extProj.extensions.getByType(KotlinMultiplatformExtension::class.java)
                kmp.js("jsWeb") {
                    browser()
                }
                kmp.js("jsNode") {
                    nodejs()
                }

                val npmCfg = extProj.extensions.getByType(KNodeNpmPackageConfig::class.java)
                npmCfg.packageName = "@nexustools/opc"
                npmCfg.packageVersion = "0.1.0"
                npmCfg.requiredNodeBuiltins = mutableListOf("zlib", "fs", "path", "stream")

                (extProj as ProjectInternal).evaluate()

                val jsNodeMainDeps = extProj.configurations.getByName("jsNodeMainImplementation").dependencies
                assertTrue(
                    jsNodeMainDeps.any { it.name == "nodejs" },
                    "jsNodeMainImplementation should include :nodejs"
                )
                val jsWebMainDeps = extProj.configurations.getByName("jsWebMainImplementation").dependencies
                assertFalse(
                    jsWebMainDeps.any { it.name == "nodejs" },
                    "jsWebMainImplementation must NOT include :nodejs"
                )
                val commonMainDeps = extProj.configurations.getByName("commonMainImplementation").dependencies
                assertFalse(
                    commonMainDeps.any { it.name == "nodejs" },
                    "commonMainImplementation must NOT include :nodejs"
                )

                assertNotNull(extProj.tasks.findByName(KNodeNpmPackageConfigurator.TASK_GENERATE_BOOTSTRAP))
                assertNotNull(extProj.tasks.findByName(KNodeNpmPackageConfigurator.TASK_GENERATE_DTS_ENTRY))
                assertNotNull(extProj.tasks.findByName(KNodeNpmPackageConfigurator.TASK_PACKAGE_MODULE))
                assertNotNull(extProj.tasks.findByName(KNodeNpmPackageConfigurator.TASK_VERIFY_PACKAGE))
                assertNotNull(extProj.tasks.findByName(KNodeNpmPackageConfigurator.TASK_PACK_MODULE))
                assertNotNull(extProj.tasks.findByName(KNodeNpmPackageConfigurator.TASK_PUBLISH_MODULE))

                val jsNodeTarget = kmp.targets.getByName("jsNode") as KotlinJsIrTarget
                assertEquals("nexustools-opc", jsNodeTarget.compilerOptions.moduleName.orNull)
                assertEquals(nodeJsProj.name, "nodejs")
            }
        }

        test("wires single js target with browser and nodejs without breaking browser") {
            withTempDir { dir ->
                val project = ProjectBuilder.builder().withName("binarycodecs").withProjectDir(dir).build()
                project.plugins.apply("org.jetbrains.kotlin.multiplatform")
                project.plugins.apply(KNodeNpmPackagePlugin::class.java)

                val kmp = project.extensions.getByType(KotlinMultiplatformExtension::class.java)
                kmp.js {
                    browser()
                    nodejs()
                }
                val npmCfg = project.extensions.getByType(KNodeNpmPackageConfig::class.java)
                npmCfg.packageName = "@nexustools/binarycodecs"
                npmCfg.autoInstallKNodeRuntime = false

                (project as ProjectInternal).evaluate()

                val jsTarget = kmp.targets.getByName("js") as KotlinJsIrTarget
                assertTrue(jsTarget.isBrowserConfigured, "browser subtarget must remain configured")
                assertTrue(jsTarget.isNodejsConfigured, "nodejs subtarget must remain configured")
                assertEquals("nexustools-binarycodecs", jsTarget.compilerOptions.moduleName.orNull)
                val jsMainDeps = project.configurations.getByName("jsMainImplementation").dependencies
                assertFalse(
                    jsMainDeps.any { it.name == "nodejs" },
                    "jsMainImplementation must not receive :nodejs when autoInstallKNodeRuntime=false"
                )
            }
        }

        test("generates selective bootstrap without monolithic KNodeNodeJsRuntime") {
            val source = KNodeGenerateNpmBootstrapTask.renderSelectiveBootstrapSource(
                packageName = "com.nexustools.knode.npm.generated.opc",
                autoInstallKNodeRuntime = true,
                requiredNodeBuiltins = listOf("zlib", "node:fs", "path", "stream", "zlib"),
                bootstrapPreloadCalls = listOf("com.nexustools.knode.opc.installOpc()")
            )
            assertContains(source, "package com.nexustools.knode.npm.generated.opc")
            assertContains(source, "@EagerInitialization")
            assertContains(source, "process.versions.node")
            assertContains(source, "KNodeProcess.installBackend(NodeJsProcessBackend())")
            assertContains(source, "KNodeEventLoop.default.callbackDispatcher = NodeJsEventLoopHook().defaultDispatcher")
            assertContains(source, "KNodeModuleRegistry.registerFactory(KNodeModuleId.ZLIB) { NodeJsZlibModule() }")
            assertContains(source, "KNodeModuleRegistry.registerFactory(KNodeModuleId.FS) { NodeJsFsModule() }")
            assertContains(source, "KNodeModuleRegistry.registerFactory(KNodeModuleId.PATH) { NodeJsPathModule() }")
            assertContains(source, "KNodeModuleRegistry.registerFactory(KNodeModuleId.STREAM) { NodeJsStreamModule() }")
            assertContains(source, "com.nexustools.knode.opc.installOpc()")
            assertNotContains(source, "KNodeNodeJsRuntime")
            assertNotContains(source, "NodeJsHttpModule")

            assertFailsWith<IllegalArgumentException> {
                KNodeGenerateNpmBootstrapTask.renderSelectiveBootstrapSource(
                    packageName = "com.example",
                    autoInstallKNodeRuntime = true,
                    requiredNodeBuiltins = listOf("nonexistent_builtin")
                )
            }
        }

        test("parses compiler .d.ts namespaces, flattens exports, and rewrites external chunk imports") {
            withTempDir { dir ->
                val syncDir = File(dir, "sync").apply { mkdirs() }
                val distDir = File(dir, "dist")

                File(syncDir, "nexustools-opc.mjs").writeText(
                    """
                    import { BinaryReader } from './knode-extensions-binarycodecs.mjs';
                    import { HtmlParser } from './knode-extensions-htmlparser.mjs';
                    export const com = {
                        nexustools: {
                            knode: {
                                opc: {
                                    OpcPackage: class OpcPackage {},
                                    openOpc: () => new OpcPackage()
                                }
                            }
                        }
                    };
                    """.trimIndent()
                )
                File(syncDir, "nexustools-opc.d.ts").writeText(
                    """
                    import { BinaryReader } from './knode-extensions-binarycodecs.d.ts';
                    export declare namespace com.nexustools.knode.opc {
                        class OpcPackage {
                            readonly contentTypes: string[];
                            getPart(uri: string): OpcPart | null;
                        }
                        interface OpcPart {
                            readonly uri: string;
                        }
                        function openOpc(data: Uint8Array): Promise<OpcPackage>;
                        const OPC_MIME: string;
                        type CompressionMode = "normal" | "fast";
                    }
                    """.trimIndent()
                )
                File(syncDir, "knode-extensions-binarycodecs.mjs").writeText("export {};\n")

                KNodeGenerateNpmDtsEntryTask.generateDist(
                    syncDir = syncDir,
                    additionalDtsDirs = emptyList(),
                    moduleBaseName = "nexustools-opc",
                    moduleFormat = KNodeNpmModuleFormat.ESM,
                    externalModulePackages = mapOf(
                        ":extensions:binarycodecs" to "@nexustools/binarycodecs",
                        ":extensions:htmlparser" to "@nexustools/htmlparser"
                    ),
                    outputDistDir = distDir
                )

                val bundledMjs = File(distDir, "nexustools-opc.mjs").readText()
                assertContains(bundledMjs, "'@nexustools/binarycodecs'")
                assertContains(bundledMjs, "'@nexustools/htmlparser'")
                assertNotContains(bundledMjs, "knode-extensions-binarycodecs.mjs")
                assertFalse(File(distDir, "knode-extensions-binarycodecs.mjs").exists())

                val bundledDts = File(distDir, "nexustools-opc.d.ts").readText()
                assertContains(bundledDts, "'@nexustools/binarycodecs'")

                val indexDts = File(distDir, "index.d.ts").readText()
                assertContains(indexDts, "import * as _bundle from './nexustools-opc.js';")
                assertContains(indexDts, "export * from './nexustools-opc.js';")
                assertContains(indexDts, "export import OpcPackage = _bundle.com.nexustools.knode.opc.OpcPackage;")
                assertContains(indexDts, "export import OpcPart = _bundle.com.nexustools.knode.opc.OpcPart;")
                assertContains(indexDts, "export import openOpc = _bundle.com.nexustools.knode.opc.openOpc;")
                assertContains(indexDts, "export import OPC_MIME = _bundle.com.nexustools.knode.opc.OPC_MIME;")
                assertContains(indexDts, "export import CompressionMode = _bundle.com.nexustools.knode.opc.CompressionMode;")

                val indexMjs = File(distDir, "index.mjs").readText()
                assertContains(indexMjs, "export const OpcPackage = _bundle.com?.nexustools?.knode?.opc?.OpcPackage;")
                assertContains(indexMjs, "export const openOpc = _bundle.com?.nexustools?.knode?.opc?.openOpc;")
                assertContains(indexMjs, "export const OPC_MIME = _bundle.com?.nexustools?.knode?.opc?.OPC_MIME;")
                assertNotContains(indexMjs, "export const OpcPart")
                assertNotContains(indexMjs, "export const CompressionMode")
            }
        }

        test("rejects @nexustools/knode dependencies and leaked KNode internal symbols") {
            assertFailsWith<GradleException> {
                KNodePackageNpmModuleTask.validateNoMonolithicKNodeDependency(
                    dependencies = mapOf("@nexustools/knode" to "1.0.0"),
                    optionalDependencies = emptyMap(),
                    peerDependencies = emptyMap()
                )
            }
            assertFailsWith<GradleException> {
                KNodeVerifyNpmPackageTask.assertNoMonolithicKNodeInPackageJson(
                    """{"name":"bad","dependencies":{"@nexustools/knode":"^1.0.0"}}"""
                )
            }
            KNodeVerifyNpmPackageTask.assertNoMonolithicKNodeInPackageJson(
                """{"name":"good","dependencies":{"@nexustools/binarycodecs":"^1.0.0"}}"""
            )

            withTempDir { dir ->
                val distDir = File(dir, "dist").apply { mkdirs() }
                val cleanDts = File(distDir, "index.d.ts")
                cleanDts.writeText("export declare function ok(bytes: Uint8Array): Uint8Array;\n")
                KNodeVerifyNpmPackageTask.assertNoLeakedKNodeSymbolsInDts(distDir)

                File(distDir, "leaky.d.ts").writeText("export declare function bad(buf: KNodeBuffer): KNodePromise<void>;\n")
                val err = assertFailsWith<GradleException> {
                    KNodeVerifyNpmPackageTask.assertNoLeakedKNodeSymbolsInDts(distDir)
                }
                assertContains(err.message.orEmpty(), "KNodeBuffer")
            }
        }

        test("builds clean package.json and publish arguments with dry-run safety") {
            val pkgJson = KNodePackageNpmModuleTask.renderPackageJson(
                packageName = "@nexustools/opc",
                packageVersion = "0.1.0",
                description = "OPC reader/writer",
                license = "MIT",
                author = "NexusTools",
                homepage = "https://nexustools.com",
                repositoryUrl = "https://github.com/nexustools/knode",
                keywords = listOf("opc", "ooxml"),
                publishAccess = "public",
                registryUrl = "",
                enginesNode = ">=20.0.0",
                moduleFormat = KNodeNpmModuleFormat.ESM,
                dependencies = mapOf("@nexustools/binarycodecs" to "0.1.0"),
                optionalDependencies = emptyMap(),
                peerDependencies = emptyMap(),
                customExports = mapOf("./part" to KNodeNpmExportSpec("./part", "./dist/part.mjs", "./dist/part.d.ts")),
                filesEntries = listOf("dist", "README.md")
            )
            assertContains(pkgJson, "\"name\": \"@nexustools/opc\"")
            assertContains(pkgJson, "\"type\": \"module\"")
            assertContains(pkgJson, "\"./dist/index.mjs\"")
            assertContains(pkgJson, "\"./dist/index.d.ts\"")
            assertContains(pkgJson, "\"@nexustools/binarycodecs\": \"0.1.0\"")
            assertNotContains(pkgJson, "@nexustools/knode\"")

            assertEquals(
                listOf("publish", "--access", "public", "--tag", "latest", "--dry-run"),
                KNodePublishNpmModuleTask.buildPublishArgs("public", "latest", "", dryRun = true)
            )
            assertEquals(
                listOf("publish", "--access", "restricted", "--tag", "next", "--registry", "https://registry.npmjs.org"),
                KNodePublishNpmModuleTask.buildPublishArgs("restricted", "next", "https://registry.npmjs.org", dryRun = false)
            )
            assertNull(KNodeNpmPackageConfigurator.resolveJsNodeTarget(
                ProjectBuilder.builder().build().let {
                    it.plugins.apply("org.jetbrains.kotlin.multiplatform")
                    it.extensions.getByType(KotlinMultiplatformExtension::class.java)
                }
            ))
        }

        test("handles .d.mts declarations, nested package namespaces, and capitalized object namespaces") {
            withTempDir { dir ->
                val syncDir = File(dir, "sync").apply { mkdirs() }
                val extraDtsDir = File(dir, "dts").apply { mkdirs() }
                val distDir = File(dir, "dist")

                File(syncDir, "nexustools-schema.mjs").writeText(
                    """
                    export const com = {
                        nexustools: {
                            schema: {
                                SchemaRegistry: class SchemaRegistry {},
                                DefaultRegistry: { lookup: () => null }
                            }
                        }
                    };
                    """.trimIndent()
                )
                File(extraDtsDir, "nexustools-schema.d.mts").writeText(
                    """
                    export declare namespace com {
                        export namespace nexustools {
                            export namespace schema {
                                class SchemaRegistry {
                                    register(name: string): void;
                                }
                                namespace DefaultRegistry {
                                    function lookup(name: string): SchemaRegistry | null;
                                }
                                interface SchemaDescriptor {
                                    readonly name: string;
                                }
                            }
                        }
                    }
                    """.trimIndent()
                )

                KNodeGenerateNpmDtsEntryTask.generateDist(
                    syncDir = syncDir,
                    additionalDtsDirs = listOf(extraDtsDir),
                    moduleBaseName = "nexustools-schema",
                    moduleFormat = KNodeNpmModuleFormat.ESM,
                    externalModulePackages = emptyMap(),
                    outputDistDir = distDir
                )

                assertTrue(File(distDir, "nexustools-schema.d.ts").isFile, "Primary .d.mts should normalize to bundleStem.d.ts")
                val indexDts = File(distDir, "index.d.ts").readText()
                assertContains(indexDts, "export import SchemaRegistry = _bundle.com.nexustools.schema.SchemaRegistry;")
                assertContains(indexDts, "export import DefaultRegistry = _bundle.com.nexustools.schema.DefaultRegistry;")
                assertContains(indexDts, "export import SchemaDescriptor = _bundle.com.nexustools.schema.SchemaDescriptor;")
                assertNotContains(indexDts, "export import lookup")

                val indexMjs = File(distDir, "index.mjs").readText()
                assertContains(indexMjs, "export const SchemaRegistry = _bundle.com?.nexustools?.schema?.SchemaRegistry;")
                assertContains(indexMjs, "export const DefaultRegistry = _bundle.com?.nexustools?.schema?.DefaultRegistry;")
                assertNotContains(indexMjs, "export const SchemaDescriptor")
            }
        }

        test("realizes generateNpmDtsEntry alongside Production TypeScript task and wires transitive sibling packages") {
            withTempDir { dir ->
                val root = ProjectBuilder.builder().withName("knode").withProjectDir(dir).build()
                ProjectBuilder.builder().withName("nodejs").withParent(root).build()

                val binaryCodecsProj = ProjectBuilder.builder().withName("binarycodecs").withParent(root).build()
                binaryCodecsProj.plugins.apply("org.jetbrains.kotlin.multiplatform")
                binaryCodecsProj.plugins.apply(KNodeNpmPackagePlugin::class.java)
                binaryCodecsProj.extensions.getByType(KotlinMultiplatformExtension::class.java).js("jsNode") { nodejs() }
                binaryCodecsProj.extensions.getByType(KNodeNpmPackageConfig::class.java).packageName = "@nexustools/binarycodecs"

                val schemaProj = ProjectBuilder.builder().withName("schema").withParent(root).build()
                schemaProj.plugins.apply("org.jetbrains.kotlin.multiplatform")
                schemaProj.plugins.apply(KNodeNpmPackagePlugin::class.java)
                schemaProj.extensions.getByType(KotlinMultiplatformExtension::class.java).js("jsNode") { nodejs() }
                schemaProj.extensions.getByType(KNodeNpmPackageConfig::class.java).apply {
                    packageName = "@nexustools/schema"
                    externalModulePackages[":extensions:binarycodecs"] = "@nexustools/binarycodecs"
                }

                val aiToolingProj = ProjectBuilder.builder().withName("aitooling").withParent(root).build()
                aiToolingProj.plugins.apply("org.jetbrains.kotlin.multiplatform")
                aiToolingProj.plugins.apply(KNodeNpmPackagePlugin::class.java)
                aiToolingProj.extensions.getByType(KotlinMultiplatformExtension::class.java).js("jsNode") { nodejs() }
                aiToolingProj.extensions.getByType(KNodeNpmPackageConfig::class.java).apply {
                    packageName = "@nexustools/aitooling"
                    externalModulePackages[":extensions:schema"] = "@nexustools/schema"
                }

                (binaryCodecsProj as ProjectInternal).evaluate()
                (schemaProj as ProjectInternal).evaluate()
                (aiToolingProj as ProjectInternal).evaluate()

                // Realize generateNpmDtsEntry and TypeScript tasks directly without IllegalMutationException
                val dtsEntryTask = aiToolingProj.tasks.getByName(KNodeNpmPackageConfigurator.TASK_GENERATE_DTS_ENTRY)
                    as KNodeGenerateNpmDtsEntryTask
                assertNotNull(dtsEntryTask.inputSyncDir.orNull)
                assertTrue(
                    aiToolingProj.tasks.names.any {
                        it.contains("jsNode", ignoreCase = true) &&
                            it.contains("Production", ignoreCase = true) &&
                            it.contains("TypeScript", ignoreCase = true)
                    },
                    "Expected Production TypeScript task to exist on jsNode target"
                )

                val verifyTask = aiToolingProj.tasks.getByName(KNodeNpmPackageConfigurator.TASK_VERIFY_PACKAGE)
                    as KNodeVerifyNpmPackageTask
                val siblingDirs = verifyTask.siblingPackageDirs.get()
                assertTrue("@nexustools/schema" in siblingDirs, "Direct sibling @nexustools/schema should be wired")
                assertTrue("@nexustools/binarycodecs" in siblingDirs, "Transitive sibling @nexustools/binarycodecs should be wired")
            }
        }

        test("resolves gradleModuleBaseName over kotlin_org_jetbrains_kotlin_kotlin_dom_api_compat and excludes -jest artifacts") {
            withTempDir { dir ->
                val syncDir = File(dir, "sync").apply { mkdirs() }
                val distDir = File(dir, "dist")

                File(syncDir, "kotlin_org_jetbrains_kotlin_kotlin_dom_api_compat.mjs").writeText("export {};\n")
                File(syncDir, "knode-extensions-binarycodecs-jest.mjs").writeText("export {};\n")
                File(syncDir, "knode-extensions-binarycodecs-jest.d.mts").writeText("export declare function jestOnly(): void;\n")
                File(syncDir, "knode-extensions-binarycodecs.mjs").writeText(
                    "export class BinaryReader { readByte() { return 0; } }\n"
                )
                File(syncDir, "knode-extensions-binarycodecs.d.mts").writeText(
                    "export declare class BinaryReader { readByte(): number; }\n"
                )

                KNodeGenerateNpmDtsEntryTask.generateDist(
                    syncDir = syncDir,
                    additionalDtsDirs = emptyList(),
                    moduleBaseName = "nexustools-binarycodecs",
                    moduleFormat = KNodeNpmModuleFormat.ESM,
                    externalModulePackages = emptyMap(),
                    outputDistDir = distDir,
                    gradleModuleBaseName = "knode-extensions-binarycodecs"
                )

                assertTrue(File(distDir, "knode-extensions-binarycodecs.mjs").isFile)
                assertTrue(File(distDir, "knode-extensions-binarycodecs.d.ts").isFile)
                assertTrue(File(distDir, "kotlin_org_jetbrains_kotlin_kotlin_dom_api_compat.mjs").isFile)
                assertFalse(File(distDir, "knode-extensions-binarycodecs-jest.mjs").exists())
                assertFalse(File(distDir, "knode-extensions-binarycodecs-jest.d.mts").exists())

                val indexDts = File(distDir, "index.d.ts").readText()
                assertContains(indexDts, "export * from './knode-extensions-binarycodecs.js';")
                assertNotContains(indexDts, "jestOnly")
            }
        }

        test("strips __doNotUseOrImplementIt brands from interfaces and implementing classes") {
            val rawDts = """
                export interface BinaryCodec {
                    readonly codecName: string;
                    readonly __doNotUseOrImplementIt: {
                        readonly "com.nexustools.knode.binarycodecs.BinaryCodec": unique symbol;
                    };
                }
                export declare class HexCodec implements BinaryCodec {
                    readonly codecName: string;
                    readonly __doNotUseOrImplementIt: BinaryCodec["__doNotUseOrImplementIt"];
                    encode(bytes: Uint8Array): string;
                }
            """.trimIndent()

            val stripped = KNodeGenerateNpmDtsEntryTask.stripKotlinDoNotUseBrand(rawDts)
            assertNotContains(stripped, "__doNotUseOrImplementIt")
            assertContains(stripped, "readonly codecName: string;")
            assertContains(stripped, "encode(bytes: Uint8Array): string;")
        }

        test("applies restParameterMethods inside top-level class without touching nested namespaces") {
            val rawDts = """
                export declare class NullLogger {
                    constructor(scopes?: Array<string>);
                    info(messages?: Array<Nullable<any>>): NullLogger;
                    static get log(): (p0: Array<Nullable<any>>) => void;
                    static format(parts: Array<string>): string;
                    pair(a: Array<string>, b: number): void;
                }
                export declare namespace NullLogger {
                    function info(args: Array<Nullable<any>>): void;
                    abstract class ${'$'}metadata$ {
                    }
                }
            """.trimIndent()

            val updated = KNodeGenerateNpmDtsEntryTask.applyRestParametersToDts(
                rawDts,
                mapOf("NullLogger" to listOf("constructor", "info", "log", "format", "pair"))
            )
            assertContains(updated, "constructor(...scopes: Array<string>);")
            assertContains(updated, "info(...messages: Array<Nullable<any>>): NullLogger;")
            assertContains(updated, "static get log(): (...p0: Array<Nullable<any>>) => void;")
            assertContains(updated, "static format(...parts: Array<string>): string;")
            assertContains(updated, "pair(a: Array<string>, b: number): void;")
            assertContains(updated, "    function info(args: Array<Nullable<any>>): void;")
        }

        test("preserves mangled .mjs external chunks while always rewriting .d.ts specifiers") {
            withTempDir { dir ->
                val syncDir = File(dir, "sync").apply { mkdirs() }
                val distDir = File(dir, "dist")

                File(syncDir, "knode-extensions-opc.mjs").writeText(
                    """
                    import { BinaryReader_1a2b3c as BinaryReader } from './knode-extensions-binarycodecs.mjs';
                    import { HtmlParser } from './knode-extensions-htmlparser.mjs';
                    export class OpcPackage {}
                    """.trimIndent()
                )
                File(syncDir, "knode-extensions-opc.d.mts").writeText(
                    """
                    import { BinaryReader } from './knode-extensions-binarycodecs.mjs';
                    import { HtmlParser } from './knode-extensions-htmlparser.mjs';
                    export declare class OpcPackage {
                        reader(): BinaryReader;
                        parser(): HtmlParser;
                    }
                    """.trimIndent()
                )
                File(syncDir, "knode-extensions-binarycodecs.mjs").writeText("export const BinaryReader_1a2b3c = class {};\n")
                File(syncDir, "knode-extensions-binarycodecs.d.mts").writeText("export declare class BinaryReader {}\n")
                File(syncDir, "knode-extensions-htmlparser.mjs").writeText("export class HtmlParser {}\n")
                File(syncDir, "knode-extensions-htmlparser.d.mts").writeText("export declare class HtmlParser {}\n")

                KNodeGenerateNpmDtsEntryTask.generateDist(
                    syncDir = syncDir,
                    additionalDtsDirs = emptyList(),
                    moduleBaseName = "nexustools-opc",
                    moduleFormat = KNodeNpmModuleFormat.ESM,
                    externalModulePackages = mapOf(
                        ":extensions:binarycodecs" to "@nexustools/binarycodecs",
                        ":extensions:htmlparser" to "@nexustools/htmlparser"
                    ),
                    outputDistDir = distDir,
                    gradleModuleBaseName = "knode-extensions-opc"
                )

                val opcMjs = File(distDir, "knode-extensions-opc.mjs").readText()
                assertContains(opcMjs, "./knode-extensions-binarycodecs.mjs")
                assertContains(opcMjs, "'@nexustools/htmlparser'")
                assertTrue(File(distDir, "knode-extensions-binarycodecs.mjs").isFile)
                assertFalse(File(distDir, "knode-extensions-htmlparser.mjs").exists())

                val opcDts = File(distDir, "knode-extensions-opc.d.ts").readText()
                assertContains(opcDts, "'@nexustools/binarycodecs'")
                assertContains(opcDts, "'@nexustools/htmlparser'")
                assertFalse(File(distDir, "knode-extensions-binarycodecs.d.mts").exists())
                assertFalse(File(distDir, "knode-extensions-htmlparser.d.mts").exists())
            }
        }

        test("ignores top-level capitalized companion namespaces with metadata in flat ESM .d.mts") {
            val dts = """
                export declare class NullLogger {
                    info(msg: string): void;
                }
                export declare namespace NullLogger {
                    function getInstance(): NullLogger;
                    abstract class ${'$'}metadata$ {
                    }
                }
            """.trimIndent()

            val parsed = KNodeGenerateNpmDtsEntryTask.parseDtsExports(dts)
            assertTrue("NullLogger" in parsed.topLevelExports)
            assertTrue(parsed.namespacedSymbols.isEmpty(), "Capitalized top-level companion namespace must not produce flattened duplicates")

            val entryDts = KNodeGenerateNpmDtsEntryTask.renderEntryDts("knode-extensions-nulllogger", parsed.namespacedSymbols)
            assertContains(entryDts, "export * from './knode-extensions-nulllogger.js';")
            assertNotContains(entryDts, "export import")
            assertNotContains(entryDts, "metadata")
        }

        test("buildExternalStemMap includes sanitized npm package slugs while excluding generic leaf names") {
            val stemMap = KNodeGenerateNpmDtsEntryTask.buildExternalStemMap(
                mapOf(
                    ":extensions:opc" to "@nexustools/opc",
                    ":extensions:nulllogger" to "nulllogger",
                    ":extensions:websockets:common" to "@nexustools/ws-common"
                )
            )
            assertEquals("@nexustools/opc", stemMap["extensions-opc"])
            assertEquals("@nexustools/opc", stemMap["knode-extensions-opc"])
            assertEquals("@nexustools/opc", stemMap["knode-opc"])
            assertEquals("@nexustools/opc", stemMap["nexustools-opc"])

            assertEquals("nulllogger", stemMap["extensions-nulllogger"])
            assertEquals("nulllogger", stemMap["knode-extensions-nulllogger"])
            assertEquals("nulllogger", stemMap["knode-nulllogger"])
            assertEquals("nulllogger", stemMap["nulllogger"])

            assertEquals("@nexustools/ws-common", stemMap["extensions-websockets-common"])
            assertEquals("@nexustools/ws-common", stemMap["nexustools-ws-common"])
            assertNull(stemMap["common"])
            assertNull(stemMap["knode-common"])

            val rewrittenDts = KNodeGenerateNpmDtsEntryTask.rewriteExternalImports(
                """
                import { OpcPackage } from './nexustools-opc.mjs';
                import { NullLogger } from './nulllogger.d.mts';
                """.trimIndent(),
                stemMap
            )
            assertContains(rewrittenDts, "'@nexustools/opc'")
            assertContains(rewrittenDts, "'nulllogger'")
        }

        test("emits bin in package.json and rejects missing or escaping bin targets") {
            val pkgJson = KNodePackageNpmModuleTask.renderPackageJson(
                packageName = "@nexustools/cli",
                packageVersion = "1.0.0",
                description = "CLI tool",
                license = "MIT",
                author = "NexusTools",
                homepage = "",
                repositoryUrl = "",
                keywords = emptyList(),
                publishAccess = "public",
                registryUrl = "",
                enginesNode = ">=20.0.0",
                moduleFormat = KNodeNpmModuleFormat.ESM,
                dependencies = emptyMap(),
                optionalDependencies = emptyMap(),
                peerDependencies = emptyMap(),
                customExports = emptyMap(),
                filesEntries = listOf("dist", "bin"),
                bin = mapOf("my-cli" to "./bin/cli.mjs")
            )
            assertContains(pkgJson, "\"bin\"")
            assertContains(pkgJson, "\"my-cli\": \"./bin/cli.mjs\"")

            withTempDir { dir ->
                val binDir = File(dir, "bin").apply { mkdirs() }
                File(binDir, "cli.mjs").writeText("#!/usr/bin/env node\n")
                KNodeVerifyNpmPackageTask.assertBinTargetsExist(dir, pkgJson, "test package")

                val missingJson = """{"name":"@nexustools/cli","bin":{"my-cli":"./bin/missing.mjs"}}"""
                assertFailsWith<GradleException> {
                    KNodeVerifyNpmPackageTask.assertBinTargetsExist(dir, missingJson, "test package")
                }

                val escapeJson = """{"name":"@nexustools/cli","bin":{"my-cli":"../outside.mjs"}}"""
                assertFailsWith<GradleException> {
                    KNodeVerifyNpmPackageTask.assertBinTargetsExist(dir, escapeJson, "test package")
                }
            }
        }

        test("copies extraDirectories into package output and rejects path escape") {
            withTempDir { dir ->
                val distDir = File(dir, "dist").apply { mkdirs() }
                File(distDir, "index.mjs").writeText("export {};\n")
                File(distDir, "index.d.ts").writeText("export {};\n")

                val assetsDir = File(dir, "assets").apply { mkdirs() }
                File(assetsDir, "sub").mkdirs()
                File(assetsDir, "sub/data.json").writeText("{}")

                val outDir = File(dir, "out")
                val project = ProjectBuilder.builder().withName("extra-dir-test").withProjectDir(dir).build()
                val task = project.tasks.register("pkgTask", KNodePackageNpmModuleTask::class.java).get()
                task.distInputDir.set(distDir)
                task.packageName.set("@nexustools/extra")
                task.packageVersion.set("1.0.0")
                task.packageDescription.set("")
                task.license.set("MIT")
                task.author.set("NexusTools")
                task.homepage.set("")
                task.repositoryUrl.set("")
                task.keywords.set(emptyList())
                task.publishAccess.set("public")
                task.registryUrl.set("")
                task.enginesNode.set(">=20.0.0")
                task.moduleFormat.set(KNodeNpmModuleFormat.ESM)
                task.dependencies.set(emptyMap())
                task.optionalDependencies.set(emptyMap())
                task.peerDependencies.set(emptyMap())
                task.customExports.set(emptyMap())
                task.extraFileTargetPaths.set(emptyMap())
                task.bin.set(emptyMap())
                task.extraDirectoryRoots.setFrom(assetsDir)
                task.extraDirectoryTargetPaths.set(mapOf(assetsDir.absolutePath to "assets"))
                task.outputPackageDir.set(outDir)

                task.packageModule()

                assertTrue(File(outDir, "assets/sub/data.json").isFile)
                val pkgJson = File(outDir, "package.json").readText()
                assertContains(pkgJson, "\"assets\"")

                task.extraDirectoryTargetPaths.set(mapOf(assetsDir.absolutePath to "../escape"))
                assertFailsWith<GradleException> {
                    task.packageModule()
                }
            }
        }

        test("emits defaultExportSymbol in index.mjs and index.d.ts for ESM") {
            val dts = KNodeGenerateNpmDtsEntryTask.renderEntryDts(
                bundleStem = "nexustools-express",
                symbols = emptyList(),
                defaultExportSymbol = "createExpress"
            )
            assertContains(dts, "export default createExpress;")

            val esm = KNodeGenerateNpmDtsEntryTask.renderEntryJs(
                bundleFileName = "nexustools-express.mjs",
                moduleFormat = KNodeNpmModuleFormat.ESM,
                symbols = emptyList(),
                defaultExportSymbol = "createExpress"
            )
            assertContains(esm, "export default createExpress;")

            val cjs = KNodeGenerateNpmDtsEntryTask.renderEntryJs(
                bundleFileName = "nexustools-express.js",
                moduleFormat = KNodeNpmModuleFormat.COMMONJS,
                symbols = emptyList(),
                defaultExportSymbol = "createExpress"
            )
            assertNotContains(cjs, "export default")
        }

        test("buildExternalStemMap supports multiple subproject keys mapping to the same npm package") {
            val stemMap = KNodeGenerateNpmDtsEntryTask.buildExternalStemMap(
                mapOf(
                    ":jitdynamo-core" to "@nexustools/jitdynamo",
                    ":jitdynamo-runtime" to "@nexustools/jitdynamo"
                )
            )
            assertEquals("@nexustools/jitdynamo", stemMap["jitdynamo-core"])
            assertEquals("@nexustools/jitdynamo", stemMap["jitdynamo-runtime"])
            assertEquals("@nexustools/jitdynamo", stemMap["nexustools-jitdynamo"])
        }
    }
}
