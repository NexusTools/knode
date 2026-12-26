package com.nexustools.knode.aitooling.orchestrator

import com.nexustools.knode.aitooling.session.AiProviderSelectOptions
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.schema.BooleanFieldSpec
import com.nexustools.knode.schema.IntFieldSpec
import com.nexustools.knode.schema.ObjectListFieldSpec
import com.nexustools.knode.schema.ObjectSchema
import com.nexustools.knode.schema.OrderedMultiSelectFieldSpec
import com.nexustools.knode.schema.SchemaDescriptor
import com.nexustools.knode.schema.SchemaGroupSpec
import com.nexustools.knode.schema.SchemaJsonCodec
import com.nexustools.knode.schema.SchemaOption
import com.nexustools.knode.schema.SchemaRegistry
import com.nexustools.knode.schema.SchemaSectionSpec
import com.nexustools.knode.schema.SchemaValueCodec
import com.nexustools.knode.schema.SelectFieldSpec
import com.nexustools.knode.schema.StringFieldSpec
import com.nexustools.knode.schema.dsl.objectSchema

/**
 * `:extensions:schema` descriptor and JSON / [BinaryValue] codec for [OrchestratorProfile],
 * automatically registered on [SchemaRegistry] under [SCHEMA_ID].
 */
object OrchestratorProfileSchema : SchemaDescriptor<OrchestratorProfile> {
    const val SCHEMA_ID: String = "knode.aitooling.orchestrator.profile"

    private val thinkingOptions: List<SchemaOption> = OrchestratorThinkingLevel.entries.map {
        SchemaOption(value = it.wireValue, label = it.name)
    }

    private val complexityOptions: List<SchemaOption> = OrchestratorComplexityTier.entries.map {
        SchemaOption(value = it.name, label = it.name)
    }

    private val costOptions: List<SchemaOption> = OrchestratorCostTier.entries.map {
        SchemaOption(value = it.name, label = it.name)
    }

    private val permissionOptions: List<SchemaOption> = OrchestratorPermissionProfile.entries.map {
        SchemaOption(value = it.name, label = it.name)
    }

    private fun buildExecutorSlotSchema(): ObjectSchema = objectSchema(
        id = "knode.aitooling.orchestrator.executor_slot",
        title = "Executor Slot"
    ) {
        stringField("executorId", label = "Executor ID", required = true)
        stringField("displayName", label = "Display Name", required = true)
        selectField(
            key = "providerType",
            label = "Provider Type",
            defaultValue = "openai",
            optionsProvider = { _ ->
                AiProviderSelectOptions.list().map { SchemaOption(value = it.value, label = it.label) }
            },
            allowUnlistedSavedValue = true
        )
        stringField("providerConfigId", label = "Provider Config ID")
        stringField("modelId", label = "Model ID", required = true)
        stringField("customBaseUrl", label = "Custom Base URL")
        stringField("routingDescription", label = "Routing Description", multiline = true, rows = 2)
        selectField(
            key = "complexityTier",
            label = "Complexity Tier",
            defaultValue = OrchestratorComplexityTier.STANDARD.name,
            staticOptions = complexityOptions
        )
        selectField(
            key = "costTier",
            label = "Cost Tier",
            defaultValue = OrchestratorCostTier.MEDIUM.name,
            staticOptions = costOptions
        )
        orderedMultiSelectField(
            key = "supportedThinkingLevels",
            label = "Supported Thinking Levels",
            defaultValue = listOf(OrchestratorThinkingLevel.NONE.wireValue),
            staticOptions = thinkingOptions
        )
        orderedMultiSelectField(
            key = "supportedModes",
            label = "Supported Executor Modes",
            defaultValue = emptyList(),
            optionsProvider = { _ ->
                OrchestratorModeRegistry.allModes().map { SchemaOption(value = it.id, label = it.displayName) }
            }
        )
        booleanField("enabled", label = "Enabled", defaultValue = true)
        stringField("fallbackExecutorId", label = "Fallback Executor ID")
        stringField("systemPromptOverride", label = "System Prompt Override", multiline = true, rows = 2)
        group("capabilities", label = "Executor Capabilities") {
            booleanField("supportsToolCalling", label = "Supports Tool Calling", defaultValue = true)
            booleanField("supportsVision", label = "Supports Vision", defaultValue = false)
            intField("maxContextTokens", label = "Max Context Tokens", defaultValue = 32768, min = 1)
            orderedMultiSelectField(
                key = "allowedPermissionProfiles",
                label = "Allowed Permission Profiles",
                defaultValue = OrchestratorPermissionProfile.entries.map { it.name },
                staticOptions = permissionOptions
            )
            orderedMultiSelectField(
                key = "excludedPathPatterns",
                label = "Excluded Path Patterns",
                defaultValue = emptyList()
            )
            intField("priorityWeight", label = "Priority Weight", defaultValue = 100, min = 0)
        }
    }

    override val schema: ObjectSchema = ObjectSchema(
        id = SCHEMA_ID,
        title = "Orchestrator Profile",
        description = "Two-tier adaptive-thinking Planner and Executor-Pool orchestration profile.",
        sections = listOf(
            SchemaSectionSpec("profile", "Profile"),
            SchemaSectionSpec("planner", "Tier-1 Planner"),
            SchemaSectionSpec("executors", "Tier-2 Executor Pool"),
            SchemaSectionSpec("policy", "Orchestration Policy")
        ),
        nodes = listOf(
            StringFieldSpec(
                key = "id",
                label = "Profile ID",
                defaultValue = "default",
                required = true,
                sectionId = "profile"
            ),
            StringFieldSpec(
                key = "name",
                label = "Profile Name",
                defaultValue = "Default Orchestrator",
                required = true,
                sectionId = "profile"
            ),
            StringFieldSpec(
                key = "description",
                label = "Description",
                defaultValue = "",
                multiline = true,
                rows = 2,
                sectionId = "profile"
            ),
            SchemaGroupSpec(
                key = "planner",
                label = "Tier-1 Planner",
                sectionId = "planner",
                children = listOf(
                    SelectFieldSpec(
                        key = "providerType",
                        label = "Provider Type",
                        defaultValue = "openai",
                        optionsProvider = { _ ->
                            AiProviderSelectOptions.list().map { SchemaOption(value = it.value, label = it.label) }
                        },
                        allowUnlistedSavedValue = true
                    ),
                    StringFieldSpec(key = "providerConfigId", label = "Provider Config ID"),
                    StringFieldSpec(key = "modelId", label = "Model ID", defaultValue = "gpt-5.4", required = true),
                    OrderedMultiSelectFieldSpec(
                        key = "supportedThinkingLevels",
                        label = "Supported Thinking Levels",
                        defaultValue = listOf(
                            OrchestratorThinkingLevel.LOW.wireValue,
                            OrchestratorThinkingLevel.MEDIUM.wireValue,
                            OrchestratorThinkingLevel.HIGH.wireValue
                        ),
                        staticOptions = thinkingOptions
                    ),
                    StringFieldSpec(key = "customBaseUrl", label = "Custom Base URL"),
                    StringFieldSpec(key = "systemPromptOverride", label = "System Prompt Override", multiline = true, rows = 3)
                )
            ),
            ObjectListFieldSpec(
                key = "executorPool",
                label = "Executor Pool",
                itemSchema = buildExecutorSlotSchema(),
                addButtonText = "Add Executor Slot",
                sectionId = "executors"
            ),
            SchemaGroupSpec(
                key = "policy",
                label = "Orchestration Policy",
                sectionId = "policy",
                children = listOf(
                    BooleanFieldSpec(
                        key = "requireUserApprovalBeforeExecute",
                        label = "Require User Approval Before Execute",
                        defaultValue = false
                    ),
                    IntFieldSpec(
                        key = "maxPlanningTurns",
                        label = "Max Planning Turns",
                        defaultValue = 8,
                        min = 1
                    ),
                    IntFieldSpec(
                        key = "maxExecutorTurnsBeforePlanReview",
                        label = "Max Executor Turns Before Plan Review",
                        defaultValue = 16,
                        min = 1
                    ),
                    IntFieldSpec(
                        key = "consecutiveIdenticalToolCallLimit",
                        label = "Consecutive Identical Tool Call Limit",
                        defaultValue = 4,
                        min = 2
                    ),
                    StringFieldSpec(
                        key = "defaultFallbackExecutorId",
                        label = "Default Fallback Executor ID"
                    ),
                    BooleanFieldSpec(
                        key = "allowParallelExecutorFanOut",
                        label = "Allow Parallel Executor Fan-Out",
                        defaultValue = true
                    ),
                    BooleanFieldSpec(
                        key = "requireCleanLintBeforeComplete",
                        label = "Require Clean Lint Before Complete",
                        defaultValue = false
                    )
                )
            )
        )
    )

    init {
        registerBuiltins()
    }

    fun registerBuiltins() {
        SchemaRegistry.register(this, OrchestratorProfile::class)
    }

    override fun defaultInstance(): OrchestratorProfile = OrchestratorProfile()

    override fun toValueMap(instance: OrchestratorProfile): Map<String, Any?> = linkedMapOf(
        "id" to instance.id,
        "name" to instance.name,
        "description" to instance.description,
        "planner" to linkedMapOf<String, Any?>(
            "providerType" to instance.planner.providerType,
            "providerConfigId" to instance.planner.providerConfigId.orEmpty(),
            "modelId" to instance.planner.modelId,
            "supportedThinkingLevels" to instance.planner.supportedThinkingLevels.map { it.wireValue },
            "customBaseUrl" to instance.planner.customBaseUrl.orEmpty(),
            "systemPromptOverride" to instance.planner.systemPromptOverride.orEmpty()
        ),
        "executorPool" to instance.executorPool.map(::slotToMap),
        "policy" to linkedMapOf<String, Any?>(
            "requireUserApprovalBeforeExecute" to instance.policy.requireUserApprovalBeforeExecute,
            "maxPlanningTurns" to instance.policy.maxPlanningTurns,
            "maxExecutorTurnsBeforePlanReview" to instance.policy.maxExecutorTurnsBeforePlanReview,
            "consecutiveIdenticalToolCallLimit" to instance.policy.consecutiveIdenticalToolCallLimit,
            "defaultFallbackExecutorId" to instance.policy.defaultFallbackExecutorId.orEmpty(),
            "allowParallelExecutorFanOut" to instance.policy.allowParallelExecutorFanOut,
            "requireCleanLintBeforeComplete" to instance.policy.requireCleanLintBeforeComplete
        )
    )

    override fun fromValueMap(values: Map<String, Any?>): OrchestratorProfile {
        val coerced = SchemaValueCodec.coerceObjectValues(schema, values)
        val defaults = OrchestratorProfile()

        val plannerMap = SchemaValueCodec.coerceToMap(coerced["planner"])
        val plannerLevels = decodeThinkingLevels(
            plannerMap["supportedThinkingLevels"],
            defaults.planner.supportedThinkingLevels
        )
        val planner = OrchestratorPlannerConfig(
            providerType = plannerMap["providerType"]?.toString()?.takeIf { it.isNotBlank() }
                ?: defaults.planner.providerType,
            providerConfigId = plannerMap["providerConfigId"]?.toString()?.takeIf { it.isNotBlank() },
            modelId = plannerMap["modelId"]?.toString()?.takeIf { it.isNotBlank() }
                ?: defaults.planner.modelId,
            supportedThinkingLevels = plannerLevels,
            customBaseUrl = plannerMap["customBaseUrl"]?.toString()?.takeIf { it.isNotBlank() },
            systemPromptOverride = plannerMap["systemPromptOverride"]?.toString()?.takeIf { it.isNotBlank() }
        )

        val rawSlots = (coerced["executorPool"] as? List<*>) ?: emptyList<Any?>()
        val slots = rawSlots.mapNotNull { raw ->
            val m = SchemaValueCodec.coerceToMap(raw)
            val execId = m["executorId"]?.toString()?.trim().orEmpty()
            if (execId.isEmpty()) return@mapNotNull null
            mapToSlot(m)
        }

        val policyMap = SchemaValueCodec.coerceToMap(coerced["policy"])
        val policy = OrchestratorPolicy(
            requireUserApprovalBeforeExecute = (policyMap["requireUserApprovalBeforeExecute"] as? Boolean)
                ?: defaults.policy.requireUserApprovalBeforeExecute,
            maxPlanningTurns = (policyMap["maxPlanningTurns"] as? Number)?.toInt()
                ?: defaults.policy.maxPlanningTurns,
            maxExecutorTurnsBeforePlanReview = (policyMap["maxExecutorTurnsBeforePlanReview"] as? Number)?.toInt()
                ?: defaults.policy.maxExecutorTurnsBeforePlanReview,
            consecutiveIdenticalToolCallLimit = (policyMap["consecutiveIdenticalToolCallLimit"] as? Number)?.toInt()
                ?: defaults.policy.consecutiveIdenticalToolCallLimit,
            defaultFallbackExecutorId = policyMap["defaultFallbackExecutorId"]?.toString()?.takeIf { it.isNotBlank() },
            allowParallelExecutorFanOut = (policyMap["allowParallelExecutorFanOut"] as? Boolean)
                ?: defaults.policy.allowParallelExecutorFanOut,
            requireCleanLintBeforeComplete = (policyMap["requireCleanLintBeforeComplete"] as? Boolean)
                ?: defaults.policy.requireCleanLintBeforeComplete
        )

        return OrchestratorProfile(
            id = coerced["id"]?.toString()?.takeIf { it.isNotBlank() } ?: defaults.id,
            name = coerced["name"]?.toString()?.takeIf { it.isNotBlank() } ?: defaults.name,
            description = coerced["description"]?.toString().orEmpty(),
            planner = planner,
            executorPool = slots,
            policy = policy
        )
    }

    override fun toBinaryValue(instance: OrchestratorProfile): BinaryValue {
        val fields = linkedMapOf<String, BinaryValue>(
            "id" to BinaryValue.ofString(instance.id),
            "name" to BinaryValue.ofString(instance.name),
            "description" to BinaryValue.ofString(instance.description),
            "planner" to encodePlanner(instance.planner),
            "executorPool" to BinaryValue.ofArray(instance.executorPool.map(::encodeSlot)),
            "policy" to encodePolicy(instance.policy)
        )
        return BinaryValue.ofObject(fields)
    }

    override fun fromBinaryValue(value: BinaryValue): OrchestratorProfile {
        if (!value.isObject && !value.isMap) return OrchestratorProfile()
        val defaults = OrchestratorProfile()
        val plannerVal = value["planner"]
        val planner = if (plannerVal != null && (plannerVal.isObject || plannerVal.isMap)) {
            val levels = plannerVal["supportedThinkingLevels"]
                ?.takeIf { it.isArray }
                ?.arrayElements
                ?.mapNotNull { OrchestratorThinkingLevel.fromWireValue(it.asString()) }
                ?.takeIf { it.isNotEmpty() }
                ?: defaults.planner.supportedThinkingLevels
            OrchestratorPlannerConfig(
                providerType = plannerVal["providerType"]?.asString()?.takeIf { it.isNotBlank() }
                    ?: defaults.planner.providerType,
                providerConfigId = plannerVal["providerConfigId"]?.asString()?.takeIf { it.isNotBlank() },
                modelId = plannerVal["modelId"]?.asString()?.takeIf { it.isNotBlank() }
                    ?: defaults.planner.modelId,
                supportedThinkingLevels = levels,
                customBaseUrl = plannerVal["customBaseUrl"]?.asString()?.takeIf { it.isNotBlank() },
                systemPromptOverride = plannerVal["systemPromptOverride"]?.asString()?.takeIf { it.isNotBlank() }
            )
        } else {
            defaults.planner
        }

        val slots = value["executorPool"]
            ?.takeIf { it.isArray }
            ?.arrayElements
            ?.mapNotNull(::decodeSlot)
            ?: emptyList()

        val policyVal = value["policy"]
        val policy = if (policyVal != null && (policyVal.isObject || policyVal.isMap)) {
            OrchestratorPolicy(
                requireUserApprovalBeforeExecute = policyVal["requireUserApprovalBeforeExecute"]?.asBoolean()
                    ?: defaults.policy.requireUserApprovalBeforeExecute,
                maxPlanningTurns = policyVal["maxPlanningTurns"]?.let { if (it.isNull) null else it.asInt() }
                    ?: defaults.policy.maxPlanningTurns,
                maxExecutorTurnsBeforePlanReview = policyVal["maxExecutorTurnsBeforePlanReview"]?.let { if (it.isNull) null else it.asInt() }
                    ?: defaults.policy.maxExecutorTurnsBeforePlanReview,
                consecutiveIdenticalToolCallLimit = policyVal["consecutiveIdenticalToolCallLimit"]?.let { if (it.isNull) null else it.asInt() }
                    ?: defaults.policy.consecutiveIdenticalToolCallLimit,
                defaultFallbackExecutorId = policyVal["defaultFallbackExecutorId"]?.asString()?.takeIf { it.isNotBlank() },
                allowParallelExecutorFanOut = policyVal["allowParallelExecutorFanOut"]?.asBoolean()
                    ?: defaults.policy.allowParallelExecutorFanOut,
                requireCleanLintBeforeComplete = policyVal["requireCleanLintBeforeComplete"]?.asBoolean()
                    ?: defaults.policy.requireCleanLintBeforeComplete
            )
        } else {
            defaults.policy
        }

        return OrchestratorProfile(
            id = value["id"]?.asString()?.takeIf { it.isNotBlank() } ?: defaults.id,
            name = value["name"]?.asString()?.takeIf { it.isNotBlank() } ?: defaults.name,
            description = value["description"]?.asString().orEmpty(),
            planner = planner,
            executorPool = slots,
            policy = policy
        )
    }

    override fun toJson(instance: OrchestratorProfile): String = toJson(instance, pretty = true)

    fun toJson(instance: OrchestratorProfile, pretty: Boolean): String =
        SchemaJsonCodec.encodeValues(schema, toValueMap(instance), pretty = pretty)

    override fun fromJson(json: String): OrchestratorProfile =
        fromValueMap(SchemaJsonCodec.decodeValues(schema, json))

    private fun slotToMap(slot: OrchestratorExecutorSlot): LinkedHashMap<String, Any?> = linkedMapOf(
        "executorId" to slot.executorId,
        "displayName" to slot.displayName,
        "providerType" to slot.providerType,
        "providerConfigId" to slot.providerConfigId.orEmpty(),
        "modelId" to slot.modelId,
        "customBaseUrl" to slot.customBaseUrl.orEmpty(),
        "routingDescription" to slot.routingDescription,
        "complexityTier" to slot.complexityTier.name,
        "costTier" to slot.costTier.name,
        "supportedThinkingLevels" to slot.supportedThinkingLevels.map { it.wireValue },
        "supportedModes" to slot.supportedModes.toList(),
        "enabled" to slot.enabled,
        "fallbackExecutorId" to slot.fallbackExecutorId.orEmpty(),
        "systemPromptOverride" to slot.systemPromptOverride.orEmpty(),
        "capabilities" to linkedMapOf<String, Any?>(
            "supportsToolCalling" to slot.capabilities.supportsToolCalling,
            "supportsVision" to slot.capabilities.supportsVision,
            "maxContextTokens" to slot.capabilities.maxContextTokens,
            "allowedPermissionProfiles" to slot.capabilities.allowedPermissionProfiles.map { it.name },
            "excludedPathPatterns" to slot.capabilities.excludedPathPatterns,
            "priorityWeight" to slot.capabilities.priorityWeight
        )
    )

    private fun mapToSlot(m: Map<String, Any?>): OrchestratorExecutorSlot {
        val capMap = SchemaValueCodec.coerceToMap(m["capabilities"])
        val defaultCap = OrchestratorExecutorCapabilities()
        val allowedPerms = ((capMap["allowedPermissionProfiles"] as? List<*>) ?: emptyList<Any?>())
            .mapNotNull { item ->
                val raw = item?.toString()?.trim()?.uppercase().orEmpty()
                OrchestratorPermissionProfile.entries.firstOrNull { it.name == raw }
            }
            .toSet()
            .ifEmpty { defaultCap.allowedPermissionProfiles }
        val excludedPaths = ((capMap["excludedPathPatterns"] as? List<*>) ?: emptyList<Any?>())
            .mapNotNull { it?.toString()?.takeIf { s -> s.isNotBlank() } }

        val capabilities = OrchestratorExecutorCapabilities(
            supportsToolCalling = (capMap["supportsToolCalling"] as? Boolean) ?: defaultCap.supportsToolCalling,
            supportsVision = (capMap["supportsVision"] as? Boolean) ?: defaultCap.supportsVision,
            maxContextTokens = (capMap["maxContextTokens"] as? Number)?.toInt() ?: defaultCap.maxContextTokens,
            allowedPermissionProfiles = allowedPerms,
            excludedPathPatterns = excludedPaths,
            priorityWeight = (capMap["priorityWeight"] as? Number)?.toInt() ?: defaultCap.priorityWeight
        )

        val complexityRaw = m["complexityTier"]?.toString()?.trim()?.uppercase().orEmpty()
        val complexity = OrchestratorComplexityTier.entries.firstOrNull { it.name == complexityRaw }
            ?: OrchestratorComplexityTier.STANDARD

        val costRaw = m["costTier"]?.toString()?.trim()?.uppercase().orEmpty()
        val cost = OrchestratorCostTier.entries.firstOrNull { it.name == costRaw }
            ?: OrchestratorCostTier.MEDIUM

        val levels = decodeThinkingLevels(
            m["supportedThinkingLevels"],
            listOf(OrchestratorThinkingLevel.NONE)
        )
        val modes = ((m["supportedModes"] as? List<*>) ?: emptyList<Any?>())
            .mapNotNull { it?.toString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
            .toSet()

        val execId = m["executorId"]?.toString()?.trim().orEmpty()
        return OrchestratorExecutorSlot(
            executorId = execId,
            displayName = m["displayName"]?.toString()?.takeIf { it.isNotBlank() } ?: execId,
            providerType = m["providerType"]?.toString()?.takeIf { it.isNotBlank() } ?: "openai",
            providerConfigId = m["providerConfigId"]?.toString()?.takeIf { it.isNotBlank() },
            modelId = m["modelId"]?.toString().orEmpty(),
            customBaseUrl = m["customBaseUrl"]?.toString()?.takeIf { it.isNotBlank() },
            routingDescription = m["routingDescription"]?.toString().orEmpty(),
            complexityTier = complexity,
            costTier = cost,
            supportedThinkingLevels = levels,
            capabilities = capabilities,
            enabled = (m["enabled"] as? Boolean) ?: true,
            fallbackExecutorId = m["fallbackExecutorId"]?.toString()?.takeIf { it.isNotBlank() },
            systemPromptOverride = m["systemPromptOverride"]?.toString()?.takeIf { it.isNotBlank() },
            supportedModes = modes
        )
    }

    private fun decodeThinkingLevels(
        raw: Any?,
        fallback: List<OrchestratorThinkingLevel>
    ): List<OrchestratorThinkingLevel> {
        val list = (raw as? List<*>) ?: return fallback
        val parsed = list.mapNotNull { OrchestratorThinkingLevel.fromWireValue(it?.toString()) }
        return parsed.ifEmpty { fallback }
    }

    private fun encodePlanner(planner: OrchestratorPlannerConfig): BinaryValue = BinaryValue.ofObject(
        linkedMapOf<String, BinaryValue>(
            "providerType" to BinaryValue.ofString(planner.providerType),
            "modelId" to BinaryValue.ofString(planner.modelId),
            "supportedThinkingLevels" to BinaryValue.ofArray(
                planner.supportedThinkingLevels.map { BinaryValue.ofString(it.wireValue) }
            )
        ).apply {
            planner.providerConfigId?.let { put("providerConfigId", BinaryValue.ofString(it)) }
            planner.customBaseUrl?.let { put("customBaseUrl", BinaryValue.ofString(it)) }
            planner.systemPromptOverride?.let { put("systemPromptOverride", BinaryValue.ofString(it)) }
        }
    )

    private fun encodeSlot(slot: OrchestratorExecutorSlot): BinaryValue = BinaryValue.ofObject(
        linkedMapOf<String, BinaryValue>(
            "executorId" to BinaryValue.ofString(slot.executorId),
            "displayName" to BinaryValue.ofString(slot.displayName),
            "providerType" to BinaryValue.ofString(slot.providerType),
            "modelId" to BinaryValue.ofString(slot.modelId),
            "routingDescription" to BinaryValue.ofString(slot.routingDescription),
            "complexityTier" to BinaryValue.ofString(slot.complexityTier.name),
            "costTier" to BinaryValue.ofString(slot.costTier.name),
            "supportedThinkingLevels" to BinaryValue.ofArray(
                slot.supportedThinkingLevels.map { BinaryValue.ofString(it.wireValue) }
            ),
            "supportedModes" to BinaryValue.ofArray(
                slot.supportedModes.map { BinaryValue.ofString(it) }
            ),
            "enabled" to BinaryValue.ofBoolean(slot.enabled),
            "capabilities" to BinaryValue.ofObject(
                linkedMapOf(
                    "supportsToolCalling" to BinaryValue.ofBoolean(slot.capabilities.supportsToolCalling),
                    "supportsVision" to BinaryValue.ofBoolean(slot.capabilities.supportsVision),
                    "maxContextTokens" to BinaryValue.ofInt(slot.capabilities.maxContextTokens),
                    "allowedPermissionProfiles" to BinaryValue.ofArray(
                        slot.capabilities.allowedPermissionProfiles.map { BinaryValue.ofString(it.name) }
                    ),
                    "excludedPathPatterns" to BinaryValue.ofArray(
                        slot.capabilities.excludedPathPatterns.map { BinaryValue.ofString(it) }
                    ),
                    "priorityWeight" to BinaryValue.ofInt(slot.capabilities.priorityWeight)
                )
            )
        ).apply {
            slot.providerConfigId?.let { put("providerConfigId", BinaryValue.ofString(it)) }
            slot.customBaseUrl?.let { put("customBaseUrl", BinaryValue.ofString(it)) }
            slot.fallbackExecutorId?.let { put("fallbackExecutorId", BinaryValue.ofString(it)) }
            slot.systemPromptOverride?.let { put("systemPromptOverride", BinaryValue.ofString(it)) }
        }
    )

    private fun decodeSlot(v: BinaryValue): OrchestratorExecutorSlot? {
        val execId = v["executorId"]?.asString()?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val defaultCap = OrchestratorExecutorCapabilities()
        val capVal = v["capabilities"]
        val capabilities = if (capVal != null && (capVal.isObject || capVal.isMap)) {
            val perms = capVal["allowedPermissionProfiles"]
                ?.takeIf { it.isArray }
                ?.arrayElements
                ?.mapNotNull { el ->
                    val raw = el.asString()?.trim()?.uppercase().orEmpty()
                    OrchestratorPermissionProfile.entries.firstOrNull { it.name == raw }
                }
                ?.toSet()
                ?.ifEmpty { defaultCap.allowedPermissionProfiles }
                ?: defaultCap.allowedPermissionProfiles
            val excluded = capVal["excludedPathPatterns"]
                ?.takeIf { it.isArray }
                ?.arrayElements
                ?.mapNotNull { it.asString()?.takeIf { s -> s.isNotBlank() } }
                ?: emptyList()
            OrchestratorExecutorCapabilities(
                supportsToolCalling = capVal["supportsToolCalling"]?.asBoolean() ?: defaultCap.supportsToolCalling,
                supportsVision = capVal["supportsVision"]?.asBoolean() ?: defaultCap.supportsVision,
                maxContextTokens = capVal["maxContextTokens"]?.let { if (it.isNull) null else it.asInt() }
                    ?: defaultCap.maxContextTokens,
                allowedPermissionProfiles = perms,
                excludedPathPatterns = excluded,
                priorityWeight = capVal["priorityWeight"]?.let { if (it.isNull) null else it.asInt() }
                    ?: defaultCap.priorityWeight
            )
        } else {
            defaultCap
        }

        val complexityRaw = v["complexityTier"]?.asString()?.trim()?.uppercase().orEmpty()
        val complexity = OrchestratorComplexityTier.entries.firstOrNull { it.name == complexityRaw }
            ?: OrchestratorComplexityTier.STANDARD
        val costRaw = v["costTier"]?.asString()?.trim()?.uppercase().orEmpty()
        val cost = OrchestratorCostTier.entries.firstOrNull { it.name == costRaw }
            ?: OrchestratorCostTier.MEDIUM
        val levels = v["supportedThinkingLevels"]
            ?.takeIf { it.isArray }
            ?.arrayElements
            ?.mapNotNull { OrchestratorThinkingLevel.fromWireValue(it.asString()) }
            ?.takeIf { it.isNotEmpty() }
            ?: listOf(OrchestratorThinkingLevel.NONE)
        val modes = v["supportedModes"]
            ?.takeIf { it.isArray }
            ?.arrayElements
            ?.mapNotNull { it.asString()?.trim()?.takeIf { s -> s.isNotEmpty() } }
            ?.toSet()
            ?: emptySet()

        return OrchestratorExecutorSlot(
            executorId = execId,
            displayName = v["displayName"]?.asString()?.takeIf { it.isNotBlank() } ?: execId,
            providerType = v["providerType"]?.asString()?.takeIf { it.isNotBlank() } ?: "openai",
            providerConfigId = v["providerConfigId"]?.asString()?.takeIf { it.isNotBlank() },
            modelId = v["modelId"]?.asString().orEmpty(),
            customBaseUrl = v["customBaseUrl"]?.asString()?.takeIf { it.isNotBlank() },
            routingDescription = v["routingDescription"]?.asString().orEmpty(),
            complexityTier = complexity,
            costTier = cost,
            supportedThinkingLevels = levels,
            capabilities = capabilities,
            enabled = v["enabled"]?.asBoolean() ?: true,
            fallbackExecutorId = v["fallbackExecutorId"]?.asString()?.takeIf { it.isNotBlank() },
            systemPromptOverride = v["systemPromptOverride"]?.asString()?.takeIf { it.isNotBlank() },
            supportedModes = modes
        )
    }

    private fun encodePolicy(policy: OrchestratorPolicy): BinaryValue = BinaryValue.ofObject(
        linkedMapOf<String, BinaryValue>(
            "requireUserApprovalBeforeExecute" to BinaryValue.ofBoolean(policy.requireUserApprovalBeforeExecute),
            "maxPlanningTurns" to BinaryValue.ofInt(policy.maxPlanningTurns),
            "maxExecutorTurnsBeforePlanReview" to BinaryValue.ofInt(policy.maxExecutorTurnsBeforePlanReview),
            "consecutiveIdenticalToolCallLimit" to BinaryValue.ofInt(policy.consecutiveIdenticalToolCallLimit),
            "allowParallelExecutorFanOut" to BinaryValue.ofBoolean(policy.allowParallelExecutorFanOut),
            "requireCleanLintBeforeComplete" to BinaryValue.ofBoolean(policy.requireCleanLintBeforeComplete)
        ).apply {
            policy.defaultFallbackExecutorId?.let { put("defaultFallbackExecutorId", BinaryValue.ofString(it)) }
        }
    )
}
