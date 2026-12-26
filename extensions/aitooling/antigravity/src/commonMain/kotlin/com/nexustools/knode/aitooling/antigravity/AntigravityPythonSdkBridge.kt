package com.nexustools.knode.aitooling.antigravity

import com.nexustools.knode.aitooling.cost.CostCalculator
import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiStreamEvent
import com.nexustools.knode.aitooling.providers.AiToolCallDelta
import com.nexustools.knode.aitooling.providers.AiToolCallDeltaFunction
import com.nexustools.knode.aitooling.providers.ChatHistoryItem
import com.nexustools.knode.aitooling.providers.ProviderPromptOptions
import com.nexustools.knode.aitooling.providers.ProviderResponse
import com.nexustools.knode.api.KNodeChildProcessModule
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.events.KNodeAbortSignal
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.model.KNodeExecOptions
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.coroutines.CancellationException

/**
 * Sanctioned Python SDK bridge invoking the official Antigravity Python SDK module over
 * `node:child_process` using structured JSON stdin/stdout envelopes.
 */
class AntigravityPythonSdkBridge(
    private val pythonExecutable: String? = null,
    private val sdkModule: String = DEFAULT_SDK_MODULE,
    private val childProcess: KNodeChildProcessModule = AntigravityProcessHelper.childProcessModule()
) {
    private fun resolvePython(): String =
        pythonExecutable?.takeIf { it.isNotBlank() }
            ?: KNodeProcess.env[ENV_PYTHON_PATH]?.takeIf { it.isNotBlank() }
            ?: DEFAULT_PYTHON_EXECUTABLE

    private fun buildRequestJson(
        model: String,
        messages: List<AiChatMessage>,
        stream: Boolean,
        reasoningEffort: String? = null
    ): String {
        val msgArray = messages.map { msg ->
            BinaryValue.ofObject(
                linkedMapOf<String, BinaryValue>(
                    "role" to BinaryValue.ofString(msg.role),
                    "content" to BinaryValue.ofString(msg.content.orEmpty())
                ).apply {
                    msg.name?.let { put("name", BinaryValue.ofString(it)) }
                    msg.toolCallId?.let { put("tool_call_id", BinaryValue.ofString(it)) }
                }
            )
        }
        val payload = linkedMapOf<String, BinaryValue>(
            "action" to BinaryValue.ofString("chat"),
            "model" to BinaryValue.ofString(model),
            "messages" to BinaryValue.ofArray(msgArray),
            "stream" to BinaryValue.ofBoolean(stream)
        )
        if (!reasoningEffort.isNullOrBlank()) {
            payload["reasoning_effort"] = BinaryValue.ofString(reasoningEffort)
        }
        return BinaryObjectCodec.valueToJson(BinaryValue.ofObject(payload))
    }

    suspend fun prompt(
        model: String,
        history: List<ChatHistoryItem>,
        userPrompt: String,
        options: ProviderPromptOptions? = null,
        workingDirectory: String? = null,
        signal: KNodeAbortSignal? = null
    ): ProviderResponse {
        val messages = history.map { AiChatMessage(role = it.type, content = it.text) } +
            AiChatMessage(role = "user", content = userPrompt)
        val reqJson = buildRequestJson(
            model = model,
            messages = messages,
            stream = false,
            reasoningEffort = options?.reasoningMode?.wireValue
        )
        val execRes = childProcess.execFile(
            file = resolvePython(),
            args = listOf("-m", sdkModule, "--request-json", reqJson),
            options = KNodeExecOptions(
                cwd = workingDirectory,
                windowsHide = true,
                signal = signal
            )
        ).await()
        val raw = execRes.stdout.toString().trim()
        if (raw.isEmpty()) {
            throw KNodeException("Antigravity Python SDK returned empty output", code = "ERR_ANTIGRAVITY_PYTHON_EMPTY")
        }
        val parsed = BinaryObjectCodec.jsonToValue(raw)
        val err = parsed["error"]?.asString()
        if (!err.isNullOrBlank()) {
            throw KNodeException("Antigravity Python SDK error: $err", code = "ERR_ANTIGRAVITY_PYTHON")
        }
        val text = parsed["text"]?.asString()
            ?: parsed["content"]?.asString()
            ?: parsed["response"]?.asString()
            ?: ""
        val inputTokens = parsed["usage"]?.get("input_tokens")?.asInt()
            ?: parsed["usage"]?.get("prompt_tokens")?.asInt()
            ?: 0
        val outputTokens = parsed["usage"]?.get("output_tokens")?.asInt()
            ?: parsed["usage"]?.get("completion_tokens")?.asInt()
            ?: 0
        val costUSD = CostCalculator.calculateCost(model, inputTokens, outputTokens).totalCostUSD
        return ProviderResponse(text = text, inputTokens = inputTokens, outputTokens = outputTokens, costUSD = costUSD)
    }

    suspend fun streamChat(
        model: String,
        messages: List<AiChatMessage>,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal? = null,
        reasoningEffort: String? = null,
        workingDirectory: String? = null
    ) {
        val reqJson = buildRequestJson(
            model = model,
            messages = messages,
            stream = true,
            reasoningEffort = reasoningEffort
        )
        var emittedDone = false
        AntigravityProcessHelper.spawnAndStreamLines(
            childProcess = childProcess,
            command = resolvePython(),
            args = listOf("-m", sdkModule, "--stream"),
            stdinPayload = "$reqJson\n",
            cwd = workingDirectory,
            signal = signal
        ) { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@spawnAndStreamLines
            val parsed = try {
                BinaryObjectCodec.jsonToValue(trimmed)
            } catch (err: Throwable) {
                if (err is CancellationException || err is Error) throw err
                onEvent(AiStreamEvent.Error("Malformed JSONL event from Antigravity Python SDK: ${err.message}"))
                emittedDone = true
                return@spawnAndStreamLines
            }
            when (parsed["type"]?.asString()) {
                "delta", "content" -> {
                    val delta = parsed["text"]?.asString() ?: parsed["content"]?.asString() ?: ""
                    if (delta.isNotEmpty()) onEvent(AiStreamEvent.Delta(content = delta))
                }
                "reasoning" -> {
                    val reasoning = parsed["reasoning"]?.asString() ?: parsed["text"]?.asString() ?: ""
                    if (reasoning.isNotEmpty()) onEvent(AiStreamEvent.Delta(reasoningContent = reasoning))
                }
                "tool_call" -> {
                    val id = parsed["id"]?.asString().orEmpty()
                    val name = parsed["name"]?.asString().orEmpty()
                    val args = parsed["arguments"]?.asString() ?: "{}"
                    if (name.isNotEmpty()) {
                        onEvent(
                            AiStreamEvent.Delta(
                                toolCalls = listOf(
                                    AiToolCallDelta(
                                        index = parsed["index"]?.asInt() ?: 0,
                                        id = id.ifEmpty { null },
                                        function = AiToolCallDeltaFunction(name = name, arguments = args)
                                    )
                                )
                            )
                        )
                    }
                }
                "error" -> {
                    val msg = parsed["message"]?.asString() ?: parsed["error"]?.asString() ?: "Antigravity Python SDK error"
                    onEvent(AiStreamEvent.Error(msg))
                    emittedDone = true
                }
                "done" -> {
                    onEvent(AiStreamEvent.Done)
                    emittedDone = true
                }
                else -> {
                    val text = parsed["text"]?.asString() ?: parsed["content"]?.asString()
                    if (!text.isNullOrEmpty()) onEvent(AiStreamEvent.Delta(content = text))
                }
            }
        }
        if (!emittedDone && signal?.aborted != true) {
            onEvent(AiStreamEvent.Done)
        }
    }

    companion object {
        const val DEFAULT_PYTHON_EXECUTABLE: String = "python3"
        const val DEFAULT_SDK_MODULE: String = "antigravity_sdk.bridge"
        const val ENV_PYTHON_PATH: String = "ANTIGRAVITY_PYTHON_PATH"
    }
}
