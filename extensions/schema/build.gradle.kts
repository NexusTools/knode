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
        namespace = "com.nexustools.knode.schema"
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
            api(project(":extensions:binarycodecs"))
            api(libs.kotlinx.coroutines.core)
        }
        val commonJest = maybeCreate("commonJest").apply {
            dependencies {
                implementation(project(":jest:core"))
            }
        }
    }
}

kjest {
    timeoutMs.set(120_000L)
}

knodeNpm {
    packageName = "@nexustools/schema"
    packageVersion = "1.0.0"
    description = "Declarative object schema builder, validation, reactivity, and JSON/Binary serialization"
    license = "MIT"
    publishAccess = "public"
    moduleFormat = ESM
    requiredNodeBuiltins = mutableListOf()
    dependencies = mutableMapOf("@nexustools/binarycodecs" to "^1.0.0")
    externalModulePackages = mutableMapOf(":extensions:binarycodecs" to "@nexustools/binarycodecs")
    readmeFile = file("README.md")
    typeCheckConsumerSnippet = """
        import {
          objectSchema,
          ObjectSchema,
          SchemaCondition,
          SchemaConstraintTarget,
          SchemaDescriptor,
          SchemaEvalContext,
          SchemaJsonCodec,
          SchemaBinaryCodec,
          SchemaOption,
          SchemaRegistry,
          SchemaValidator,
          SchemaValueCodec,
          SchemaWidgetHint
        } from "@nexustools/schema";

        const schema: ObjectSchema = objectSchema("user", "User", "Profile", 1, (b) => {
          b.stringField("name", "Name");
          b.intField("age", "Age", undefined, 18, 0, 150);
          b.booleanField("active", "Active", undefined, true);
          b.selectField("role", "Role", undefined, "viewer", [new SchemaOption("viewer", "Viewer")]);
          b.reactiveRule("age", SchemaConstraintTarget.MIN, ["active"], undefined, (ctx: SchemaEvalContext) => {
            return ctx.getBoolean("active") === true ? 18 : 0;
          });
        });

        const defaults = schema.resolveDefaults();
        const result = schema.validateValues(defaults);
        const json: string = SchemaJsonCodec.toJsonSchema(schema, true, true);
        const binary = SchemaBinaryCodec.toBinaryValue(schema, defaults);
        const restored = SchemaBinaryCodec.fromBinaryValue(schema, binary);
        const cond = SchemaCondition.isTrue("active");
        const validator = SchemaValidator.required("Required");
        const hint: SchemaWidgetHint = SchemaWidgetHint.SWITCH;
        const descriptor = new SchemaDescriptor(schema);
        SchemaRegistry.register(descriptor);
        const found = SchemaRegistry.getById("user");
        const coerced = SchemaValueCodec.coerceObjectValues(schema, restored, false);
        void result;
        void json;
        void cond;
        void validator;
        void hint;
        void found;
        void coerced;
    """.trimIndent()
    smokeTestScript = """
        import {
          objectSchema,
          SchemaBinaryCodec,
          SchemaDescriptor,
          SchemaJsonCodec,
          SchemaOption,
          SchemaRegistry
        } from "@nexustools/schema";

        const schema = objectSchema("smoke", "Smoke", undefined, 1, (b) => {
          b.stringField("title", "Title", undefined, "Hello");
          b.intField("count", "Count", undefined, 3, 1, 10);
          b.selectField("mode", "Mode", undefined, "fast", [new SchemaOption("fast", "Fast")]);
        });
        const defaults = schema.resolveDefaults();
        if (defaults.title !== "Hello" || defaults.count !== 3) {
          throw new Error("Unexpected defaults: " + JSON.stringify(defaults));
        }
        const validation = schema.validateValues({ title: "World", count: 5, mode: "fast" });
        if (!validation.isValid) {
          throw new Error("Expected valid values");
        }
        const encoded = SchemaJsonCodec.encodeValues(schema, defaults, false);
        const decoded = SchemaJsonCodec.decodeValues(schema, encoded);
        if (decoded.title !== "Hello" || decoded.count !== 3) {
          throw new Error("JSON round-trip mismatch");
        }
        const bv = SchemaBinaryCodec.toBinaryValue(schema, defaults);
        const fromBv = SchemaBinaryCodec.fromBinaryValue(schema, bv);
        if (fromBv.title !== "Hello" || fromBv.count !== 3) {
          throw new Error("BinaryValue round-trip mismatch");
        }
        SchemaRegistry.clear();
        SchemaRegistry.register(new SchemaDescriptor(schema));
        const globalReg = globalThis[Symbol.for("nexustools.schema.registry")];
        if (!globalReg || !SchemaRegistry.getById("smoke")) {
          throw new Error("Global Symbol.for registry check failed");
        }
        SchemaRegistry.clear();
    """.trimIndent()
}
