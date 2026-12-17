package com.nexustools.knode.aitooling.config

import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.schema.SchemaJsonCodec
import com.nexustools.knode.schema.SchemaValueCodec
import kotlinx.coroutines.CancellationException

/**
 * Loads, validates, merges, and persists [AppConfig] through [AiToolingSettingsSchema],
 * routing `secret = true` fields to [secretStore] unless [PlainConfigSecretStore] is used.
 */
class ConfigManager(
    private val storage: AiConfigStorage = FsAiConfigStorage(getDefaultOSConfigDir()),
    private val secretStore: AiSecretStore = PlainConfigSecretStore()
) {
    constructor(
        configDirectory: String,
        secretStore: AiSecretStore = PlainConfigSecretStore()
    ) : this(FsAiConfigStorage(configDirectory), secretStore)

    private var config: AppConfig = AppConfig()

    suspend fun load(): AppConfig {
        val raw = storage.readText()
        if (raw.isNullOrBlank()) {
            config = AppConfig()
            save()
            return config
        }

        val parsed = try {
            SchemaJsonCodec.parseJsonObject(raw)
        } catch (err: Throwable) {
            if (err is CancellationException) throw err
            throw KNodeException(
                message = "Failed to parse aitooling configuration JSON: ${err.message}",
                cause = err,
                code = "ERR_INVALID_CONFIG"
            )
        }

        val normalized = normalizeLoadedMap(parsed)
        val coerced = SchemaValueCodec.coerceObjectValues(AiToolingSettingsSchema.objectSchema, normalized)
        val hydrated = if (secretStore !is PlainConfigSecretStore) {
            AiToolingSettingsSchema.injectSecrets(coerced, secretStore::get)
        } else {
            coerced
        }

        val validation = AiToolingSettingsSchema.objectSchema.validateValues(hydrated)
        if (!validation.isValid) {
            throw KNodeException(
                message = "Invalid aitooling configuration: ${validation.fieldErrors}",
                code = "ERR_INVALID_CONFIG"
            )
        }

        val decoded = AiToolingSettingsSchema.fromValueMap(hydrated)
        val preservedSizes = parseContextSizes(parsed["lmStudioModelContextSizes"])
        val preservedProjects = parseProjects(parsed["openProjects"])
        val preservedExtra = parseExtraFields(parsed)

        config = decoded.copy(
            lmStudioModelContextSizes = preservedSizes,
            openProjects = preservedProjects,
            extra = preservedExtra
        )
        return config
    }

    suspend fun save() {
        val valueMap = AiToolingSettingsSchema.toValueMap(config)
        val validation = AiToolingSettingsSchema.objectSchema.validateValues(valueMap)
        if (!validation.isValid) {
            throw KNodeException(
                message = "Invalid aitooling configuration: ${validation.fieldErrors}",
                code = "ERR_INVALID_CONFIG"
            )
        }

        val persistMap = if (secretStore !is PlainConfigSecretStore) {
            val (redacted, extractedSecrets) = AiToolingSettingsSchema.extractSecrets(valueMap)
            for ((account, secret) in extractedSecrets) {
                if (secret.isNotBlank()) {
                    secretStore.set(account, secret)
                } else {
                    secretStore.delete(account)
                }
            }
            redacted
        } else {
            valueMap
        }

        val encodedSchemaJson = SchemaJsonCodec.encodeValues(
            AiToolingSettingsSchema.objectSchema,
            persistMap,
            pretty = true
        )

        val finalJson = if (
            config.lmStudioModelContextSizes.isNotEmpty() ||
            config.openProjects.isNotEmpty() ||
            config.extra.isNotEmpty()
        ) {
            val merged = LinkedHashMap<String, Any?>(SchemaJsonCodec.parseJsonObject(encodedSchemaJson))
            for ((k, v) in config.extra) {
                if (k !in merged) {
                    merged[k] = v.toPlainValue()
                }
            }
            if (config.lmStudioModelContextSizes.isNotEmpty()) {
                merged["lmStudioModelContextSizes"] = config.lmStudioModelContextSizes
            }
            if (config.openProjects.isNotEmpty()) {
                merged["openProjects"] = config.openProjects.map(::projectToPlainMap)
            }
            SchemaJsonCodec.toJson(merged, pretty = true)
        } else {
            encodedSchemaJson
        }

        storage.writeText(finalJson)
    }

    fun getConfig(): AppConfig = config

    suspend fun updateConfig(newConfig: AppConfig): AppConfig {
        config = newConfig
        save()
        return config
    }

    suspend fun updateConfig(transform: (AppConfig) -> AppConfig): AppConfig {
        config = transform(config)
        save()
        return config
    }

    /**
     * Deep-merges [patch] onto the current configuration (mirroring TypeScript `Partial<AppConfig>`
     * merge semantics) and persists the validated result.
     */
    suspend fun updateConfig(patch: Map<String, Any?>): AppConfig {
        val currentMap = LinkedHashMap<String, Any?>(AiToolingSettingsSchema.toValueMap(config))
        val normalizedPatch = normalizeLoadedMap(patch, includeDefaults = false)

        val mergedMap = LinkedHashMap<String, Any?>(currentMap)
        for ((k, v) in normalizedPatch) {
            when (k) {
                "openai", "claude", "grok", "customOpenAI", "customClaude", "lmStudioTarget" -> {
                    val base = LinkedHashMap<String, Any?>(SchemaValueCodec.coerceToMap(mergedMap[k]))
                    base.putAll(SchemaValueCodec.coerceToMap(v))
                    mergedMap[k] = base
                }
                "gemini" -> {
                    val base = LinkedHashMap<String, Any?>(SchemaValueCodec.coerceToMap(mergedMap[k]))
                    val incoming = SchemaValueCodec.coerceToMap(v)
                    for ((gk, gv) in incoming) {
                        if (gk == "oauthTokens") {
                            val baseTokens = LinkedHashMap<String, Any?>(SchemaValueCodec.coerceToMap(base["oauthTokens"]))
                            baseTokens.putAll(SchemaValueCodec.coerceToMap(gv))
                            base["oauthTokens"] = baseTokens
                        } else {
                            base[gk] = gv
                        }
                    }
                    mergedMap[k] = base
                }
                "customPricing" -> {
                    val existingPricing = LinkedHashMap<String, ModelPricing>(config.customPricing)
                    val incomingList = (v as? List<*>) ?: emptyList<Any?>()
                    for (item in incomingList) {
                        val m = SchemaValueCodec.coerceToMap(item)
                        val modelId = m["model"]?.toString()?.trim().orEmpty()
                        if (modelId.isNotEmpty()) {
                            existingPricing[modelId] = ModelPricing(
                                inputCostPer1M = (m["inputCostPer1M"] as? Number)?.toDouble() ?: 0.0,
                                outputCostPer1M = (m["outputCostPer1M"] as? Number)?.toDouble() ?: 0.0
                            )
                        }
                    }
                    mergedMap["customPricing"] = existingPricing.entries.map { (modelId, pricing) ->
                        linkedMapOf<String, Any?>(
                            "model" to modelId,
                            "inputCostPer1M" to pricing.inputCostPer1M,
                            "outputCostPer1M" to pricing.outputCostPer1M
                        )
                    }
                }
                else -> if (k in AiToolingSettingsSchema.objectSchema.nodesByKey) {
                    mergedMap[k] = v
                }
            }
        }
        if ("defaultModel" !in normalizedPatch) {
            mergedMap.remove("defaultModel")
        }

        val updated = AiToolingSettingsSchema.fromValueMap(mergedMap)
        val mergedSizes = if ("lmStudioModelContextSizes" in patch) {
            parseContextSizes(patch["lmStudioModelContextSizes"])
        } else {
            config.lmStudioModelContextSizes
        }
        val mergedProjects = if ("openProjects" in patch) {
            parseProjects(patch["openProjects"])
        } else {
            config.openProjects
        }
        val mergedExtra = LinkedHashMap<String, BinaryValue>(config.extra).apply {
            putAll(parseExtraFields(patch))
        }

        config = updated.copy(
            lmStudioModelContextSizes = mergedSizes,
            openProjects = mergedProjects,
            extra = mergedExtra
        )
        save()
        return config
    }

    private fun normalizeLoadedMap(
        raw: Map<String, Any?>,
        includeDefaults: Boolean = true
    ): LinkedHashMap<String, Any?> {
        val out = if (includeDefaults) {
            LinkedHashMap(AiToolingSettingsSchema.toValueMap(AppConfig()))
        } else {
            LinkedHashMap()
        }
        for ((k, v) in raw) {
            when (k) {
                "customPricing" -> {
                    when (v) {
                        is Map<*, *> -> {
                            val list = mutableListOf<Map<String, Any?>>()
                            for ((modelKey, pricingVal) in v) {
                                val modelId = modelKey?.toString()?.trim().orEmpty()
                                val pm = SchemaValueCodec.coerceToMap(pricingVal)
                                if (modelId.isNotEmpty()) {
                                    list.add(
                                        linkedMapOf(
                                            "model" to modelId,
                                            "inputCostPer1M" to ((pm["inputCostPer1M"] as? Number)?.toDouble() ?: 0.0),
                                            "outputCostPer1M" to ((pm["outputCostPer1M"] as? Number)?.toDouble() ?: 0.0)
                                        )
                                    )
                                }
                            }
                            out["customPricing"] = list
                        }
                        is List<*> -> out["customPricing"] = v
                    }
                }
                "openai", "claude", "grok", "customOpenAI", "customClaude", "lmStudioTarget" -> {
                    val merged = LinkedHashMap<String, Any?>(SchemaValueCodec.coerceToMap(out[k]))
                    merged.putAll(SchemaValueCodec.coerceToMap(v))
                    out[k] = merged
                }
                "gemini" -> {
                    val merged = LinkedHashMap<String, Any?>(SchemaValueCodec.coerceToMap(out["gemini"]))
                    val incoming = SchemaValueCodec.coerceToMap(v)
                    for ((gk, gv) in incoming) {
                        if (gk == "oauthTokens") {
                            val mergedTokens = LinkedHashMap<String, Any?>(SchemaValueCodec.coerceToMap(merged["oauthTokens"]))
                            mergedTokens.putAll(SchemaValueCodec.coerceToMap(gv))
                            merged["oauthTokens"] = mergedTokens
                        } else {
                            merged[gk] = gv
                        }
                    }
                    out["gemini"] = merged
                }
                else -> if (k in AiToolingSettingsSchema.objectSchema.nodesByKey) {
                    out[k] = v
                }
            }
        }
        return out
    }

    private fun parseContextSizes(raw: Any?): Map<String, Int> {
        val m = raw as? Map<*, *> ?: return emptyMap()
        val out = LinkedHashMap<String, Int>()
        for ((k, v) in m) {
            val key = k?.toString() ?: continue
            val num = (v as? Number)?.toInt() ?: continue
            out[key] = num
        }
        return out
    }

    private fun parseProjects(raw: Any?): List<SavedProjectSession> {
        val list = raw as? List<*> ?: return emptyList()
        return list.map { item ->
            val m = SchemaValueCodec.coerceToMap(item)
            val sshRaw = m["sshConfig"]?.let { SchemaValueCodec.coerceToMap(it) }?.takeIf { it.isNotEmpty() }
            SavedProjectSession(
                id = m["id"]?.toString().orEmpty(),
                title = m["title"]?.toString().orEmpty(),
                folderPath = m["folderPath"]?.toString().orEmpty(),
                isSSH = SchemaValueCodec.coerceBoolean(m["isSSH"], false),
                sshConfig = sshRaw?.let { s ->
                    SshSessionConfig(
                        host = s["host"]?.toString().orEmpty(),
                        port = (s["port"] as? Number)?.toInt() ?: 22,
                        username = s["username"]?.toString().orEmpty(),
                        auth = s["auth"]?.toString().orEmpty(),
                        remotePath = s["remotePath"]?.toString().orEmpty()
                    )
                }
            )
        }
    }

    private fun parseExtraFields(raw: Map<String, Any?>): Map<String, BinaryValue> {
        val known = AiToolingSettingsSchema.objectSchema.nodesByKey.keys +
            setOf("lmStudioModelContextSizes", "openProjects")
        val extra = LinkedHashMap<String, BinaryValue>()
        for ((k, v) in raw) {
            if (k !in known) {
                extra[k] = BinaryObjectCodec.toValue(v)
            }
        }
        return extra
    }

    private fun projectToPlainMap(project: SavedProjectSession): Map<String, Any?> = linkedMapOf<String, Any?>(
        "id" to project.id,
        "title" to project.title,
        "folderPath" to project.folderPath,
        "isSSH" to project.isSSH
    ).apply {
        project.sshConfig?.let { ssh ->
            put(
                "sshConfig",
                linkedMapOf<String, Any?>(
                    "host" to ssh.host,
                    "port" to ssh.port,
                    "username" to ssh.username,
                    "auth" to ssh.auth,
                    "remotePath" to ssh.remotePath
                )
            )
        }
    }
}
