import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    id("com.nexustools.knode.jest")
    id("com.nexustools.knode.npm")
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    android {
        namespace = "com.nexustools.knode.opc"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()

        withHostTestBuilder {
            sourceSetTreeName = "jest"
        }.configure {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }

        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
    }

    iosArm64()
    iosSimulatorArm64()

    macosArm64()

    mingwX64()
    linuxX64()
    linuxArm64()

    js {
        browser()
        nodejs()
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
        nodejs()
    }

    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("jvmAndAndroid") {
                withJvm()
                withCompilations { it.target.name == "android" }
            }
            group("native") {
                group("nativeDesktop") {
                    withMingw()
                    withLinux()
                    withMacos()
                }
            }
            group("jsAndWasm") {
                withJs()
                withWasmJs()
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":common"))
            api(project(":modules:zlib"))
            api(project(":modules:fs"))
            api(project(":modules:path"))
            api(project(":modules:stream"))
            api(project(":extensions:htmlparser"))
            api(project(":extensions:binarycodecs"))
            api(project(":extensions:nulllogger"))
            api(libs.kotlinx.coroutines.core)
        }
        val commonJest = maybeCreate("commonJest").apply {
            dependencies {
                implementation(project(":jest:core"))
            }
        }
        val systemJest = maybeCreate("systemJest").apply {
            dependsOn(commonJest)
        }
        maybeCreate("jvmJest").apply { dependsOn(systemJest) }
        maybeCreate("androidJest").apply { dependsOn(systemJest) }
        maybeCreate("nativeJest").apply { dependsOn(systemJest) }
        val jsAndWasmJest = maybeCreate("jsAndWasmJest").apply {
            dependsOn(commonJest)
            dependencies {
                implementation(project(":nodejs"))
                implementation(project(":web"))
            }
        }
        maybeCreate("jsJest").apply { dependsOn(jsAndWasmJest) }
        maybeCreate("wasmJsJest").apply { dependsOn(jsAndWasmJest) }
    }
}

kjest {
    timeoutMs.set(120_000L)
}

knodeNpm {
    packageName = "@nexustools/opc"
    packageVersion = "1.0.0"
    description = "ECMA-376 Open Packaging Conventions (XML/ZIP save packages) with Zstd default compression"
    license = "MIT"
    publishAccess = "public"
    moduleFormat = com.nexustools.knode.npm.gradle.KNodeNpmModuleFormat.ESM
    requiredNodeBuiltins = mutableListOf("zlib", "fs", "path", "stream")
    dependencies = mutableMapOf(
        "@nexustools/htmlparser" to "^1.0.0",
        "@nexustools/binarycodecs" to "^1.0.0",
        "nulllogger" to "^2.0.0"
    )
    externalModulePackages = mutableMapOf(
        ":extensions:htmlparser" to "@nexustools/htmlparser",
        ":extensions:binarycodecs" to "@nexustools/binarycodecs",
        ":extensions:nulllogger" to "nulllogger"
    )
    readmeFile = file("README.md")
    typeCheckConsumerSnippet = """
        import { OpcPackage, OpcCompressionAlgorithm, OpcCompressionOptions, OpcXmlCodec, OpcZipCodec, OpcContentTypes } from "@nexustools/opc";
        const pkg = new OpcPackage();
        pkg.putTextPart("/hello.txt", "world", "text/plain");
        const bytes: Uint8Array = pkg.toUint8Array(new OpcCompressionOptions(OpcCompressionAlgorithm.ZSTD));
        const reopened: OpcPackage = OpcPackage.open(bytes);
        const text: string = reopened.getTextPart("/hello.txt");
        const parsedXml = OpcXmlCodec.parse("<root id=\"1\"/>");
        const entries = OpcZipCodec.decode(bytes);
        const ct = OpcContentTypes.parse("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"/>");
    """.trimIndent()
    smokeTestScript = """
        import { OpcPackage, OpcCompressionAlgorithm, OpcCompressionOptions } from "@nexustools/opc";
        const pkg = new OpcPackage();
        pkg.putTextPart("/doc/main.xml", "<root><item id=\"1\">ok</item></root>", "application/xml");
        const bytes = pkg.toUint8Array(new OpcCompressionOptions(OpcCompressionAlgorithm.ZSTD));
        const reopened = OpcPackage.open(bytes);
        if (reopened.getTextPart("/doc/main.xml") !== "<root><item id=\"1\">ok</item></root>") {
            throw new Error("OPC smoke test round-trip failed");
        }
    """.trimIndent()
}
