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
        namespace = "com.nexustools.knode.nulllogger"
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

    listOf(
        iosArm64(),
        iosSimulatorArm64(),
        macosArm64()
    ).forEach { appleTarget ->
        appleTarget.compilations.getByName("main") {
            cinterops {
                create("oslog") {
                    defFile(project.file("src/nativeInterop/cinterop/oslog.def"))
                    packageName("com.nexustools.knode.nulllogger.oslog")
                }
            }
        }
    }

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
            group("system") {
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
            }
            group("web") {
                withJs()
                withWasmJs()
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":common"))
            api(project(":modules:tty"))
            api(project(":modules:util"))
            api(libs.kotlinx.coroutines.core)
        }
        val commonJest = maybeCreate("commonJest").apply {
            dependencies {
                implementation(project(":jest:core"))
                implementation(project(":modules:stream"))
            }
        }
        val webJest = maybeCreate("webJest").apply {
            dependsOn(commonJest)
        }
        maybeCreate("jsJest").apply {
            dependsOn(webJest)
        }
        named("androidMain").dependencies {
            api(project(":mobile"))
        }
        named("appleMain").dependencies {
            api(project(":apple"))
        }
    }
}

kjest {
    timeoutMs.set(120_000L)
}

knodeNpm {
    packageName = "nulllogger"
    packageVersion = "2.0.0"
    description = "Cross-platform structured logging with color scopes, timers, memory ring buffer, and relay backends"
    license = "Apache-2.0"
    publishAccess = "public"
    moduleFormat = com.nexustools.knode.npm.gradle.KNodeNpmModuleFormat.ESM
    requiredNodeBuiltins = mutableListOf("tty", "util")
    dependencies = mutableMapOf()
    restParameterMethods = mutableMapOf(
        "NullLogger" to listOf(
            "constructor", "extend",
            "gears", "debugging", "debug", "performance", "perf",
            "information", "info", "warning", "warn", "error", "fatal"
        ),
        "CompositeLoggerBackend" to listOf("constructor")
    )
    readmeFile = file("README.md")
    typeCheckConsumerSnippet = """
        import {
            NullLogger,
            LoggerLevel,
            ColoredText,
            NullLoggerEntry,
            NullLoggerFormat,
            NullLoggerTagMode,
            NullLoggerMemoryBuffer,
            NullLoggerBackendSelector,
            AnsiConsoleLoggerBackend,
            TextLoggerBackend,
            SilentLoggerBackend,
            MemoryLoggerBackend,
            CompositeLoggerBackend,
            NullLoggerConfigureOptions,
            type NullLoggerRelay,
            type NullLoggerBackend
        } from "nulllogger";

        async function verifyTypes(): Promise<void> {
            NullLogger.configure({
                minLevel: LoggerLevel.DEBUGGING,
                tagMode: NullLoggerTagMode.NO_TIMESTAMP
            });
            NullLogger.configure(
                new NullLoggerConfigureOptions(
                    LoggerLevel.GEARS,
                    undefined,
                    false,
                    NullLoggerTagMode.DEFAULT
                )
            );

            const mem = new MemoryLoggerBackend(new NullLoggerMemoryBuffer(256, LoggerLevel.GEARS));
            const text = new TextLoggerBackend(
                (_line: string) => {},
                (_line: string) => {},
                new NullLoggerFormat(NullLoggerTagMode.NO_TIMESTAMP)
            );
            const ansi = new AnsiConsoleLoggerBackend((_line: string) => {});
            const silent = new SilentLoggerBackend();
            const composite = new CompositeLoggerBackend(mem, text, ansi);

            NullLogger.active = composite;
            NullLogger.setMinLevel(LoggerLevel.INFORMATION);
            const activeLevel: LoggerLevel = NullLogger.minLevel();
            const activeId: string = NullLogger.impl();
            void activeLevel;
            void activeId;
            void silent;

            const log = new NullLogger("cyan:App", "Auth");
            const scopes: string[] = log.scopes;
            void scopes;

            const colored: ColoredText = NullLogger.makeColored("ok", "green");
            log.gears("g").debugging("d").debug("d").performance("p").perf("p")
                .information("i").info("i", colored).warning("w").warn("w").error("e");

            const syncResult = log.timer("syncOp", (child) => {
                child.info("running");
            });
            void syncResult;

            const asyncResult = await log.timerAsync("asyncOp", async (child) => {
                child.debug("running async");
                return 42;
            });
            void asyncResult;

            const relayBuf = new NullLoggerMemoryBuffer(64, LoggerLevel.GEARS);
            const disposeRelay = NullLogger.addRelay(relayBuf);
            const entries: NullLoggerEntry[] = relayBuf.snapshot();
            void entries;
            disposeRelay();
            NullLogger.removeRelay(relayBuf);

            const customRelay: NullLoggerRelay = {
                minLevel: LoggerLevel.WARNING,
                onLog(entry: NullLoggerEntry) {
                    void entry.sourceLabel();
                }
            };
            NullLogger.addRelay(customRelay);
            NullLogger.removeRelay(customRelay);
            NullLogger.clearRelays();

            const customBackend: NullLoggerBackend = {
                id: "custom",
                supportsColors: false,
                log(_level, _scopes, _messages) {}
            };
            NullLoggerBackendSelector.registerBackend("custom", () => customBackend);
            const ids: string[] = NullLoggerBackendSelector.registeredIds();
            void ids;
            NullLogger.reset();
        }
        void verifyTypes;
    """.trimIndent()
    smokeTestScript = """
        import assert from "node:assert/strict";
        import {
            NullLogger,
            LoggerLevel,
            MemoryLoggerBackend,
            CompositeLoggerBackend,
            TextLoggerBackend,
            SilentLoggerBackend,
            NullLoggerMemoryBuffer,
            NullLoggerFormat,
            NullLoggerTagMode,
            NullLoggerConfigureOptions
        } from "nulllogger";

        NullLogger.reset();
        const mem = new MemoryLoggerBackend(
            new NullLoggerMemoryBuffer(100),
            new NullLoggerFormat(NullLoggerTagMode.NO_TIMESTAMP)
        );
        const lines = [];
        const text = new TextLoggerBackend(
            (s) => lines.push(s),
            (s) => lines.push(s),
            new NullLoggerFormat(NullLoggerTagMode.NO_TIMESTAMP)
        );
        NullLogger.active = new CompositeLoggerBackend(mem, text);
        NullLogger.setMinLevel(LoggerLevel.WARNING);

        const log = new NullLogger("cyan:HTTP", "Auth");
        log.info("ignored-below-min");
        log.warn("slow", { ms: 120 });
        log.error("failed");

        assert.equal(mem.buffer.size, 2);
        assert.equal(lines.length, 2);
        assert.deepEqual(mem.buffer.snapshot()[0].scopes, ["HTTP", "Auth"]);
        assert.ok(mem.buffer.snapshot()[0].renderedLine.includes("*HTTP* *Auth* slow"));

        const relayCaptured = [];
        const relay = {
            minLevel: LoggerLevel.GEARS,
            onLog(entry) {
                relayCaptured.push(entry);
            }
        };
        const dispose = NullLogger.addRelay(relay);
        log.gears("relay-trace");
        assert.equal(relayCaptured.length, 1);
        assert.equal(relayCaptured[0].level, LoggerLevel.GEARS);
        assert.equal(mem.buffer.size, 2);
        NullLogger.removeRelay(relay);
        log.error("after-remove");
        assert.equal(relayCaptured.length, 1);
        dispose();

        NullLogger.setMinLevel(LoggerLevel.GEARS);
        log.timer("syncTask", (child) => {
            child.info("sync-body");
        });
        const asyncRes = await log.timerAsync("asyncTask", async (child) => {
            await new Promise((r) => setTimeout(r, 5));
            child.debug("async-body");
            return 77;
        });
        assert.equal(asyncRes, 77);
        assert.ok(mem.buffer.snapshot().some((e) => e.message.includes("sync-body")));
        assert.ok(mem.buffer.snapshot().some((e) => e.message.includes("async-body")));
        assert.ok(mem.buffer.snapshot().some((e) => e.level === LoggerLevel.TIMER && e.message.includes("took ")));

        const sharedState = globalThis[Symbol.for("nexustools.nulllogger.state")];
        assert.ok(sharedState != null);

        NullLogger.configure(new NullLoggerConfigureOptions(LoggerLevel.FATAL));
        assert.equal(NullLogger.minLevel(), LoggerLevel.FATAL);
        assert.equal(NullLogger.impl(), SilentLoggerBackend.ID);
        NullLogger.reset();
    """.trimIndent()
}
