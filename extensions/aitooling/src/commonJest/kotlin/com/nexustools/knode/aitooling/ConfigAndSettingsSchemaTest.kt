package com.nexustools.knode.aitooling

import com.nexustools.knode.aitooling.config.AiConfigStorage
import com.nexustools.knode.aitooling.config.AiSecretStore
import com.nexustools.knode.aitooling.config.AiToolingSettingsSchema
import com.nexustools.knode.aitooling.config.AppConfig
import com.nexustools.knode.aitooling.config.ConfigManager
import com.nexustools.knode.aitooling.config.CustomTargetEntry
import com.nexustools.knode.aitooling.config.FsAiConfigStorage
import com.nexustools.knode.aitooling.config.GeminiConfig
import com.nexustools.knode.aitooling.config.GeminiOAuthTokens
import com.nexustools.knode.aitooling.config.ModelPricing
import com.nexustools.knode.aitooling.config.OpenAIConfig
import com.nexustools.knode.aitooling.config.getDefaultOSConfigDir
import com.nexustools.knode.aitooling.internal.PlatformAiTooling
import com.nexustools.knode.aitooling.providers.AiProviderRegistry
import com.nexustools.knode.aitooling.providers.AiReasoningLevel
import com.nexustools.knode.aitooling.providers.CustomAiServiceAdapter
import com.nexustools.knode.aitooling.providers.ProviderFactory
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.os.KNodeOs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.schema.ObjectListFieldSpec
import com.nexustools.knode.schema.SchemaEvalContext
import com.nexustools.knode.schema.SchemaGroupSpec
import com.nexustools.knode.schema.SchemaJsonCodec
import com.nexustools.knode.schema.SchemaRegistry
import com.nexustools.knode.schema.SelectFieldSpec

private class InMemoryConfigStorage(var content: String? = null) : AiConfigStorage {
    override suspend fun readText(): String? = content
    override suspend fun writeText(content: String) {
        this.content = content
    }
}

private class InMemorySecretStore : AiSecretStore {
    val secrets = LinkedHashMap<String, String>()
    override suspend fun get(account: String): String? = secrets[account]
    override suspend fun set(account: String, secret: String) {
        secrets[account] = secret
    }
    override suspend fun delete(account: String) {
        secrets.remove(account)
    }
}

@JestSuite("ConfigAndSettingsSchema")
val configAndSettingsSchemaSuite: JestSuiteNode = jestSuite("ConfigAndSettingsSchemaTest") {

    afterEach {
        AiProviderRegistry.clearCustomProviders()
    }

    it("AiToolingSettingsSchema registers on SchemaRegistry, validates fields, evaluates visibleWhen, and resolves dynamic options") {
        AiToolingSettingsSchema.registerBuiltins()
        val descriptor = SchemaRegistry.getById(AiToolingSettingsSchema.SCHEMA_ID)
        expect(descriptor).toBeNotNull()
        expect(SchemaRegistry.getForClass<AppConfig>()).toBeNotNull()

        val schema = AiToolingSettingsSchema.objectSchema
        val defaultsMap = AiToolingSettingsSchema.toValueMap(AppConfig())
        expect(schema.validateValues(defaultsMap).isValid).toBe(true)

        // Invalid LM Studio URL when lmstudio is active
        val invalidLmValues = AiToolingSettingsSchema.toValueMap(
            AppConfig(
                activeProvider = "lmstudio",
                lmStudioTarget = CustomTargetEntry(baseUrl = "ftp://invalid")
            )
        )
        val lmValidation = schema.validateValues(invalidLmValues)
        expect(lmValidation.isValid).toBe(false)
        expect(lmValidation.fieldErrors.containsKey("lmStudioTarget.baseUrl")).toBe(true)

        // Invalid custom OpenAI target (missing id and invalid baseUrl)
        val invalidCustomValues = AiToolingSettingsSchema.toValueMap(
            AppConfig(
                activeProvider = "custom-openai",
                customOpenAITargets = listOf(CustomTargetEntry(id = "", baseUrl = "bad-url"))
            )
        )
        val customValidation = schema.validateValues(invalidCustomValues)
        expect(customValidation.isValid).toBe(false)
        expect(customValidation.fieldErrors.containsKey("customOpenAITargets[0].id")).toBe(true)
        expect(customValidation.fieldErrors.containsKey("customOpenAITargets[0].baseUrl")).toBe(true)

        // visibleWhen checks
        val openAiCtx = SchemaEvalContext(mapOf("activeProvider" to "openai"))
        expect(schema.nodesByKey["openai"]?.visibleWhen?.evaluate(openAiCtx)).toBe(true)
        expect(schema.nodesByKey["claude"]?.visibleWhen?.evaluate(openAiCtx)).toBe(false)
        expect(schema.nodesByKey["lmStudioTarget"]?.visibleWhen?.evaluate(openAiCtx)).toBe(false)

        val geminiGroup = schema.nodesByKey["gemini"] as SchemaGroupSpec
        val gemApiCtx = SchemaEvalContext(mapOf("activeProvider" to "gemini")).child(emptyMap())
        val gemOAuthCtx = SchemaEvalContext(mapOf("activeProvider" to "gemini-googleone")).child(emptyMap())
        expect(geminiGroup.children.first { it.key == "apiKey" }.visibleWhen?.evaluate(gemApiCtx)).toBe(true)
        expect(geminiGroup.children.first { it.key == "oauthTokens" }.visibleWhen?.evaluate(gemApiCtx)).toBe(false)
        expect(geminiGroup.children.first { it.key == "apiKey" }.visibleWhen?.evaluate(gemOAuthCtx)).toBe(false)
        expect(geminiGroup.children.first { it.key == "oauthTokens" }.visibleWhen?.evaluate(gemOAuthCtx)).toBe(true)

        // activeProvider options reflect custom providers registered on ProviderFactory
        ProviderFactory.registerCustomProvider(object : CustomAiServiceAdapter {
            override val providerId: String = "bedrock-custom"
            override val displayName: String = "Bedrock Custom"
        })
        val providerField = schema.fieldsByKey["activeProvider"] as SelectFieldSpec
        val providerOpts = providerField.optionsProvider?.invoke(SchemaEvalContext()).orEmpty()
        expect(providerOpts.any { it.value == "openai" }).toBe(true)
        expect(providerOpts.any { it.value == "bedrock-custom" }).toBe(true)

        // defaultModel options combine ModelCatalog + unlisted custom free-text override
        val modelField = schema.fieldsByKey["defaultModel"] as SelectFieldSpec
        expect(modelField.allowUnlistedSavedValue).toBe(true)
        val modelOpts = modelField.optionsProvider?.invoke(
            SchemaEvalContext(mapOf("activeProvider" to "openai", "defaultModel" to "my-custom-ft"))
        ).orEmpty()
        expect(modelOpts.first().value).toBe("my-custom-ft")
        expect(modelOpts.any { it.value == "gpt-4o" }).toBe(true)

        // ObjectListFieldSpec present for custom targets & pricing
        expect(schema.fieldsByKey["customOpenAITargets"] is ObjectListFieldSpec).toBe(true)
        expect(schema.fieldsByKey["customPricing"] is ObjectListFieldSpec).toBe(true)
    }

    it("AiToolingSettingsSchema extracts and redacts secret=true fields in SchemaJsonCodec") {
        val cfg = AppConfig(
            activeProvider = "openai",
            openai = OpenAIConfig(apiKey = "sk-top-secret", model = "gpt-6.1-sol"),
            gemini = GeminiConfig(
                apiKey = "gem-secret",
                oauthTokens = GeminiOAuthTokens(accessToken = "oauth-acc", refreshToken = "oauth-ref", expiryDate = 12345L)
            ),
            customOpenAITargets = listOf(
                CustomTargetEntry(id = "t1", label = "Local", baseUrl = "http://localhost:8000/v1", apiKey = "target-secret", model = "m1")
            )
        )
        val values = AiToolingSettingsSchema.toValueMap(cfg)
        val (redacted, extracted) = AiToolingSettingsSchema.extractSecrets(values)

        expect(extracted["openai.apiKey"]).toBe("sk-top-secret")
        expect(extracted["gemini.apiKey"]).toBe("gem-secret")
        expect(extracted["gemini.oauthTokens.access_token"]).toBe("oauth-acc")
        expect(extracted["gemini.oauthTokens.refresh_token"]).toBe("oauth-ref")
        expect(extracted["customOpenAITargets[0].apiKey"]).toBe("target-secret")

        val redactedJson = AiToolingSettingsSchema.redactSecretsToJson(values)
        expect(redactedJson.contains("sk-top-secret")).toBe(false)
        expect(redactedJson.contains("gem-secret")).toBe(false)
        expect(redactedJson.contains("oauth-acc")).toBe(false)
        expect(redactedJson.contains("target-secret")).toBe(false)

        val decodedRedacted = SchemaJsonCodec.decodeValues(AiToolingSettingsSchema.objectSchema, redactedJson)
        expect(AiToolingSettingsSchema.fromValueMap(decodedRedacted).openai.apiKey).toBe("")
        expect(redacted["activeProvider"]).toBe("openai")
    }

    it("ConfigManager routes secrets via AiSecretStore, preserves plain JSON when PlainConfigSecretStore, and deep-merges updates") {
        val storage = InMemoryConfigStorage()
        val secretStore = InMemorySecretStore()
        val manager = ConfigManager(storage, secretStore)

        val initial = manager.load()
        expect(initial.activeProvider).toBe("")
        expect(storage.content).toBeNotNull()

        manager.updateConfig(
            mapOf(
                "activeProvider" to "openai",
                "defaultReasoningLevel" to "max",
                "openai" to mapOf("apiKey" to "sk-real-key"),
                "customPricing" to mapOf("my-model" to mapOf("inputCostPer1M" to 1.5, "outputCostPer1M" to 3.0))
            )
        )

        expect(manager.getConfig().openai.apiKey).toBe("sk-real-key")
        expect(manager.getConfig().openai.model).toBe("gpt-4o")
        expect(manager.getConfig().defaultReasoningLevel).toBe(AiReasoningLevel.MAX)
        expect(manager.getConfig().customPricing["my-model"]).toEqual(ModelPricing(1.5, 3.0))
        expect(secretStore.secrets["openai.apiKey"]).toBe("sk-real-key")
        expect(storage.content!!.contains("sk-real-key")).toBe(false)

        // Partial merge preserves existing openai.apiKey while changing openai.model
        manager.updateConfig(mapOf("openai" to mapOf("model" to "gpt-6-astra")))
        expect(manager.getConfig().openai.apiKey).toBe("sk-real-key")
        expect(manager.getConfig().openai.model).toBe("gpt-6-astra")

        // Reload in fresh ConfigManager restores secret from secretStore
        val reloaded = ConfigManager(storage, secretStore).load()
        expect(reloaded.openai.apiKey).toBe("sk-real-key")
        expect(reloaded.openai.model).toBe("gpt-6-astra")
        expect(reloaded.customPricing["my-model"]).toEqual(ModelPricing(1.5, 3.0))

        // PlainConfigSecretStore keeps keys inline in JSON
        val plainStorage = InMemoryConfigStorage()
        val plainManager = ConfigManager(plainStorage)
        plainManager.updateConfig(AppConfig(activeProvider = "claude", claude = plainManager.getConfig().claude.copy(apiKey = "ant-plain")))
        expect(plainStorage.content!!.contains("ant-plain")).toBe(true)

        // Malformed JSON fails fast with KNodeException
        val corruptManager = ConfigManager(InMemoryConfigStorage("{not-valid"))
        var parseErr: KNodeException? = null
        try {
            corruptManager.load()
        } catch (err: KNodeException) {
            parseErr = err
        }
        expect(parseErr?.code).toBe("ERR_INVALID_CONFIG")
    }

    it("getDefaultOSConfigDir and FsAiConfigStorage persist config.json on non-browser targets", timeoutMs = 15_000L) {
        ensureAiToolingTestPlatformInstalled()
        val fakeLinuxOs = object : com.nexustools.knode.api.KNodeOsModule by KNodeOs {
            override fun platform(): String = "linux"
            override fun homedir(): String = "/home/tester"
        }
        val fakeDarwinOs = object : com.nexustools.knode.api.KNodeOsModule by KNodeOs {
            override fun platform(): String = "darwin"
            override fun homedir(): String = "/Users/tester"
        }
        val fakeWinOs = object : com.nexustools.knode.api.KNodeOsModule by KNodeOs {
            override fun platform(): String = "win32"
            override fun homedir(): String = "C:\\Users\\tester"
        }
        expect(
            getDefaultOSConfigDir(
                appName = "AppTest",
                osModule = fakeLinuxOs,
                pathModule = KNodePath.posix,
                env = mapOf("XDG_CONFIG_HOME" to "/tmp/xdg")
            )
        ).toBe("/tmp/xdg/apptest")
        expect(
            getDefaultOSConfigDir(
                appName = "AppTest",
                osModule = fakeDarwinOs,
                pathModule = KNodePath.posix,
                env = mapOf("HOME" to "/Users/tester")
            )
        ).toBe("/Users/tester/Library/Application Support/AppTest")
        expect(
            getDefaultOSConfigDir(
                appName = "AppTest",
                osModule = fakeWinOs,
                pathModule = KNodePath.win32,
                env = mapOf("APPDATA" to "C:\\Users\\tester\\AppData\\Roaming")
            )
        ).toBe("C:\\Users\\tester\\AppData\\Roaming\\AppTest")

        if (PlatformAiTooling.isBrowserEnvironment() || !hasWorkingFileSystemForTest()) {
            return@it
        }

        val dir = KNodeFs.mkdtempSync(KNodePath.join(KNodeOs.tmpdir(), "knode-aitooling-cfg-"))
        try {
            runOnDefaultLoop {
                val mgr = ConfigManager(FsAiConfigStorage(dir))
                mgr.load()
                mgr.updateConfig(AppConfig(activeProvider = "grok"))
                val reloaded = ConfigManager(dir).load()
                expect(reloaded.activeProvider).toBe("grok")
            }
        } finally {
            cleanupTestTempDir(dir)
        }
    }
}
