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
        namespace = "com.nexustools.knode.aitooling.common"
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
            group("jsAndWasm") {
                withJs()
                withWasmJs()
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":common"))
            api(project(":modules:fetch"))
            api(project(":modules:http"))
            api(project(":modules:https"))
            api(project(":modules:url"))
            api(project(":modules:fs"))
            api(project(":modules:path"))
            api(project(":modules:os"))
            api(project(":modules:crypto"))
            api(project(":extensions:binarycodecs"))
            api(project(":extensions:schema"))
            api(project(":extensions:nulllogger"))
            api(libs.kotlinx.coroutines.core)
        }
        val commonJest = maybeCreate("commonJest").apply {
            dependencies {
                implementation(project(":jest:core"))
                implementation(project(":modules:stream"))
            }
        }
        val systemJest = maybeCreate("systemJest").apply {
            dependsOn(commonJest)
        }
        maybeCreate("jvmJest").apply { dependsOn(systemJest) }
        maybeCreate("androidJest").apply { dependsOn(systemJest) }
        maybeCreate("nativeJest").apply {
            dependsOn(systemJest)
        }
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
    packageName = "@nexustools/aitooling"
    packageVersion = "2.0.0"
    description = "Modular agentic AI framework, adaptive-thinking orchestrator, multi-subagent coordinator, MCP client/server, and streaming wire primitives"
    license = "MIT"
    publishAccess = "public"
    moduleFormat = ESM
    requiredNodeBuiltins = mutableListOf("fetch", "http", "https", "url", "fs", "path", "os", "crypto")
    dependencies = mutableMapOf(
        "nulllogger" to "^2.0.0",
        "@nexustools/binarycodecs" to "^1.0.0",
        "@nexustools/schema" to "^1.0.0"
    )
    externalModulePackages = mutableMapOf(
        ":extensions:nulllogger" to "nulllogger",
        ":extensions:binarycodecs" to "@nexustools/binarycodecs",
        ":extensions:schema" to "@nexustools/schema"
    )
    readmeFile = file("README.md")
    typeCheckConsumerSnippet = """
        import {
          AiChatMessage,
          AiConfigFunctions,
          AiLiveChatSession,
          AiLiveChatSessionListener,
          AiProviderRegistry,
          AiProviderSelectOptions,
          AiReasoningLevel,
          AiReasoningMode,
          AiStreamEvent,
          AiToolCategory,
          AppConfig,
          BaseAIProvider,
          ChatHistoryItem,
          ConfigManager,
          ContextualToolRegistry,
          CostCalculation,
          CostCalculator,
          CustomAiServiceAdapter,
          EngineQueue,
          LiveThinkingAndReply,
          LmStudioAiClient,
          ModelCatalog,
          ModelInfo,
          MultiProviderClientConfig,
          OpenAIConfig,
          ParserFunctions,
          ProviderFactory,
          ProviderResponse,
          ProviderType,
          ReasoningFunctions,
          Tool,
          ToolContextRule,
          ToolParser,
          extractLiveThinkingAndReply,
          getAiToolingSettingsSchema,
          getDefaultOSConfigDir,
          parsePartialJson,
          resolveReasoningConfig,
        } from "@nexustools/aitooling";

        const defaultDir: string = getDefaultOSConfigDir("MyApp");
        const dirFromFn: string = AiConfigFunctions.getDefaultOSConfigDir("MyApp");
        const settingsDesc = getAiToolingSettingsSchema();
        const settingsFromFn = AiConfigFunctions.getAiToolingSettingsSchema();
        const parsedPartial: any = parsePartialJson('{"path":"src/');
        const parsedPartial2: any = ParserFunctions.parsePartialJson('{"a":1');
        const split: LiveThinkingAndReply = extractLiveThinkingAndReply("<think>plan</think>ok");
        const resolvedReasoning = resolveReasoningConfig("max");
        const resolvedReasoning2 = ReasoningFunctions.resolveReasoningConfig(AiReasoningMode.LOW);

        const cfg = new AppConfig("openai", new OpenAIConfig("sk-test", "gpt-4o"));
        const ptype: ProviderType | null | undefined = cfg.activeProviderType();
        const cm = new ConfigManager();
        const loadPromise: Promise<AppConfig> = cm.load();

        const cost: CostCalculation = CostCalculator.calculateCost("gpt-4o", 1000, 500);
        const models: ModelInfo[] = ModelCatalog.getFallbackModels("openai");
        const providerOpts = AiProviderSelectOptions.list();

        const parser = new ToolParser(["echo"]);
        parser.on("toolEnd", () => {});
        parser.feed('echo({"x":1})');
        parser.end();

        const registry = new ContextualToolRegistry();
        const rule = new ToolContextRule(undefined, false, false, AiToolCategory.CODE, "🔧");
        const tool = new Tool("echo", "Echo", { type: "object", properties: {} }, async () => "ok", rule);
        registry.registerTool(tool);

        const adapter: CustomAiServiceAdapter = {
          providerId: "custom-check",
          displayName: "Custom Check",
          defaultModel: "custom-m1",
          defaultBaseUrl: null,
          requiresApiKey: false,
          supportsBaseUrl: false,
          fallbackModels: models,
          createProvider: (_cfg) => null,
          fetchModels: async () => null,
          streamToolChatCompletion: async () => false,
        };
        AiProviderRegistry.registerProvider(adapter);
        ProviderFactory.unregisterCustomProvider("custom-check");

        const provider: BaseAIProvider = ProviderFactory.createProvider(cfg);
        const queue = new EngineQueue(provider);
        const queuePromise: Promise<string> = queue.prompt([new ChatHistoryItem("user", "hi")], "hello");

        const client = new LmStudioAiClient({
          configManager: null,
          getClientConfig: () => new MultiProviderClientConfig("lmstudio", "http://127.0.0.1:1234", "local-model"),
        });
        const listener: AiLiveChatSessionListener = {
          onUserMessage: (_text: string, _mode: string) => {},
          onReasoningUpdated: (_thinking: string, _mode: string, _done: boolean) => {},
          onAssistantTextUpdated: (_reply: string, _raw: string) => {},
          onToolStarted: (_id: string, _name: string) => {},
          onToolUpdated: (_id: string, _name: string, _label: string, _partial: any, _rawArgs: string) => {},
          onToolCompleted: (_id: string, _name: string, _args: any, _res: any, _label: string, _preview: string | null | undefined) => {},
          onToolFailed: (_id: string, _name: string, _err: string) => {},
          onError: (_provider: string, _msg: string) => {},
          onStatusChanged: (_status: string) => {},
          onStreamingChanged: (_streaming: boolean) => {},
          onCleared: () => {},
        };
        const session = new AiLiveChatSession({}, client, registry, AiReasoningLevel.MEDIUM, listener);
        const sendPromise: Promise<void> = session.sendMessage(AiReasoningMode.MEDIUM, "hello");
        const ev = new AiStreamEvent.Delta("hi", null, []);
        const msg = new AiChatMessage("user", "hi");
        const resp = new ProviderResponse("ok", 1, 1, 0);

        void defaultDir;
        void dirFromFn;
        void settingsDesc;
        void settingsFromFn;
        void parsedPartial;
        void parsedPartial2;
        void split;
        void resolvedReasoning;
        void resolvedReasoning2;
        void ptype;
        void loadPromise;
        void cost;
        void providerOpts;
        void queuePromise;
        void sendPromise;
        void ev;
        void msg;
        void resp;
    """.trimIndent()
    smokeTestScript = """
        import assert from "node:assert/strict";
        import {
          AiLiveChatSession,
          AiProviderRegistry,
          AiReasoningLevel,
          AiReasoningMode,
          AiStreamEvent,
          AppConfig,
          BaseAIProvider,
          ConfigManager,
          ContextualToolRegistry,
          CostCalculator,
          EngineQueue,
          LmStudioAiClient,
          ModelCatalog,
          ModelInfo,
          MultiProviderClientConfig,
          ProviderFactory,
          ProviderResponse,
          Tool,
          ToolParser,
          extractLiveThinkingAndReply,
          getAiToolingSettingsSchema,
          parsePartialJson,
        } from "@nexustools/aitooling";

        // 1. Settings schema & ConfigManager with in-memory storage
        const schemaDesc = getAiToolingSettingsSchema();
        assert.equal(schemaDesc.schema.id, "knode.aitooling.settings");
        let savedText = null;
        const memStorage = {
          readText: async () => savedText,
          writeText: async (content) => { savedText = content; },
        };
        const cm = new ConfigManager(memStorage);
        await cm.load();
        const updated = await cm.updateConfig({
          activeProvider: "openai",
          openai: { apiKey: "sk-smoke", model: "gpt-4o" },
        });
        assert.equal(updated.activeProvider, "openai");
        assert.equal(updated.openai.apiKey, "sk-smoke");
        assert.ok(savedText && savedText.includes("sk-smoke"));

        // 2. ParserFunctions & ToolParser
        const partial = parsePartialJson('{"name":"smoke","nested":{"ok":true');
        assert.equal(partial.name, "smoke");
        assert.equal(partial.nested.ok, true);
        const split = extractLiveThinkingAndReply("<think>step 1</think>Final reply");
        assert.equal(split.thinkingText, "step 1");
        assert.equal(split.visibleReplyText, "Final reply");
        assert.equal(split.isThinkingOpen, false);

        const parser = new ToolParser(["sum"]);
        const toolEnds = [];
        parser.on("toolEnd", (ev) => toolEnds.push(ev));
        parser.feed('prefix sum({"a":1,"b":2}) suffix');
        parser.end();
        assert.equal(toolEnds.length, 1);
        assert.equal(toolEnds[0].name, "sum");

        // 3. CostCalculator & ModelCatalog
        const calc = CostCalculator.calculateCost("gpt-4o", 1_000_000, 1_000_000);
        assert.equal(calc.inputCostUSD, 2.5);
        assert.equal(calc.outputCostUSD, 10.0);

        // 4. Global Symbol.for AiProviderRegistry anchoring & ProviderFactory & EngineQueue
        class SmokeProvider extends BaseAIProvider {
          get providerId() { return "smoke-custom"; }
          get model() { return "smoke-model"; }
          async prompt(_history, userPrompt) {
            return new ProviderResponse("echo:" + userPrompt, 2, 3, 0.0);
          }
          async promptStream(_history, userPrompt, onToken) {
            onToken("echo:" + userPrompt);
            return new ProviderResponse("echo:" + userPrompt, 2, 3, 0.0);
          }
        }
        AiProviderRegistry.registerProvider({
          providerId: "smoke-custom",
          displayName: "Smoke Custom",
          defaultModel: "smoke-model",
          fallbackModels: [new ModelInfo("smoke-model", "Smoke Model", 8192)],
          createProvider: () => new SmokeProvider(),
        });
        const regSymbol = globalThis[Symbol.for("nexustools.aitooling.providerRegistry")];
        assert.ok(regSymbol instanceof Map);
        assert.equal(regSymbol.has("smoke-custom"), true);
        assert.ok(ModelCatalog.getFallbackModels("smoke-custom").length > 0);

        const created = ProviderFactory.createProvider(new AppConfig("smoke-custom"));
        const queue = new EngineQueue(created);
        assert.equal(await queue.prompt([], "ping"), "echo:ping");
        AiProviderRegistry.unregisterProvider("smoke-custom");

        // 5. ContextualToolRegistry & AiLiveChatSession with customStreamHandler
        const registry = new ContextualToolRegistry();
        registry.registerTool(
          new Tool(
            "greet",
            "Greets user",
            { type: "object", properties: { name: { type: "string" } }, required: ["name"] },
            async (args) => ({ greeting: "Hello " + args.name })
          )
        );
        const client = new LmStudioAiClient({
          getClientConfig: () => new MultiProviderClientConfig("openai", undefined, undefined, "k", "gpt-4o"),
        });
        let turn = 0;
        LmStudioAiClient.customStreamHandler = (_payload, _baseUrl, onEvent) => {
          turn += 1;
          if (turn === 1) {
            onEvent(new AiStreamEvent.Delta(null, null, [
              { index: 0, id: "c1", function: { name: "greet", arguments: '{"name":"World"}' } },
            ]));
            onEvent(AiStreamEvent.Done);
          } else {
            onEvent(new AiStreamEvent.Delta("Done greeting.", null, []));
            onEvent(AiStreamEvent.Done);
          }
        };
        try {
          const replies = [];
          const session = new AiLiveChatSession({}, client, registry, AiReasoningLevel.MEDIUM, {
            onAssistantTextUpdated: (visible) => replies.push(visible),
          });
          await session.sendMessage(AiReasoningMode.MEDIUM, "Say hi");
          assert.equal(turn, 2);
          assert.equal(replies.includes("Done greeting."), true);
        } finally {
          LmStudioAiClient.customStreamHandler = null;
        }
    """.trimIndent()
}
