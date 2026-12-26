package com.nexustools.knode.aitooling.antigravity

import com.nexustools.knode.aitooling.cost.CostCalculator
import com.nexustools.knode.aitooling.providers.AiStreamEvent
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
 * Sanctioned CLI bridge invoking Antigravity's `agy` CLI via `node:child_process`.
 */
class AntigravityCliBridge(
    private val cliExecutable: String? = null,
    private val childProcess: KNodeChildProcessModule = AntigravityProcessHelper.childProcessModule()
) {
    private fun resolveExecutable(): String =
        cliExecutable?.takeIf { it.isNotBlank() }
            ?: KNodeProcess.env[ENV_CLI_PATH]?.takeIf { it.isNotBlank() }
            ?: DEFAULT_CLI_EXECUTABLE

    private fun buildCliArgs(
        model: String,
        history: List<ChatHistoryItem>,
        userPrompt: String,
        stream: Boolean,
        reasoningEffort: String? = null
    ): List<String> {
        val args = ArrayList<String>()
        args.add("chat")
        if (model.isNotBlank()) {
            args.add("--model")
            args.add(model)
        }
        if (stream) {
            args.add("--stream")
        }
        args.add("--output-format")
        args.add(if (stream) "stream-json" else "json")
        if (!reasoningEffort.isNullOrBlank()) {
            args.add("--reasoning-effort")
            args.add(reasoningEffort)
        }
        val combinedPrompt = buildString {
            for (item in history) {
                append('[')
                append(item.type)
                append("] ")
                appendLine(item.text)
            }
            if (userPrompt.isNotBlank()) {
                append(userPrompt)
            }
        }.trim()
        args.add("--prompt")
        args.add(combinedPrompt)
        return args
    }

    suspend fun prompt(
        model: String,
        history: List<ChatHistoryItem>,
        userPrompt: String,
        options: ProviderPromptOptions? = null,
        workingDirectory: String? = null,
        signal: KNodeAbortSignal? = null
    ): ProviderResponse {
        val exe = resolveExecutable()
        val args = buildCliArgs(model, history, userPrompt, stream = false, reasoningEffort = options?.reasoningMode?.wireValue)
        val execRes = childProcess.execFile(
            file = exe,
            args = args,
            options = KNodeExecOptions(
                cwd = workingDirectory,
                windowsHide = true,
                signal = signal
            )
        ).await()
        val raw = execRes.stdout.toString().trim()
        if (raw.startsWith("{")) {
            val parsed = BinaryObjectCodec.jsonToValue(raw)
            val errMsg = parsed["error"]?.asString()
            if (!errMsg.isNullOrBlank()) {
                throw KNodeException("Antigravity CLI error: $errMsg", code = "ERR_ANTIGRAVITY_CLI")
            }
            val text = parsed["text"]?.asString()
                ?: parsed["content"]?.asString()
                ?: parsed["response"]?.asString()
                ?: ""
            val inputTokens = parsed["usage"]?.get("inputTokens")?.asInt()
                ?: parsed["usage"]?.get("prompt_tokens")?.asInt()
                ?: 0
            val outputTokens = parsed["usage"]?.get("outputTokens")?.asInt()
                ?: parsed["usage"]?.get("completion_tokens")?.asInt()
                ?: 0
            val costUSD = CostCalculator.calculateCost(model, inputTokens, outputTokens).totalCostUSD
            return ProviderResponse(text = text, inputTokens = inputTokens, outputTokens = outputTokens, costUSD = costUSD)
        }
        return ProviderResponse(text = raw, inputTokens = 0, outputTokens = 0, costUSD = 0.0)
    }

    suspend fun streamChat(
        model: String,
        history: List<ChatHistoryItem>,
        userPrompt: String,
        onEvent: suspend (AiStreamEvent) -> Unit,
        signal: KNodeAbortSignal? = null,
        reasoningEffort: String? = null,
        workingDirectory: String? = null
    ) {
        val exe = resolveExecutable()
        val args = buildCliArgs(model, history, userPrompt, stream = true, reasoningEffort = reasoningEffort)
        var emittedDone = false
        AntigravityProcessHelper.spawnAndStreamLines(
            childProcess = childProcess,
            command = exe,
            args = args,
            cwd = workingDirectory,
            signal = signal
        ) { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@spawnAndStreamLines
            if (trimmed.startsWith("{")) {
                val obj = try {
                    BinaryObjectCodec.jsonToValue(trimmed)
                } catch (err: Throwable) {
                    if (err is CancellationException || err is Error) throw err
                    onEvent(AiStreamEvent.Delta(trimmed))
                    return@spawnAndStreamLines
                }
                if (handleJsonStreamObject(obj, onEvent)) {
                    emittedDone = true
                }
            } else {
                onEvent(AiStreamEvent.Delta(line))
            }
        }
        if (!emittedDone && signal?.aborted != true) {
            onEvent(AiStreamEvent.Done)
        }
    }

    private suspend fun handleJsonStreamObject(
        obj: BinaryValue,
        onEvent: suspend (AiStreamEvent) -> Unit
    ): Boolean {
        val type = obj["type"]?.asString()
        when (type) {
            "delta", "content" -> {
                val text = obj["text"]?.asString() ?: obj["content"]?.asString() ?: obj["delta"]?.asString() ?: ""
                if (text.isNotEmpty()) onEvent(AiStreamEvent.Delta(content = text))
            }
            "reasoning" -> {
                val reasoning = obj["reasoning"]?.asString() ?: obj["text"]?.asString() ?: ""
                if (reasoning.isNotEmpty()) onEvent(AiStreamEvent.Delta(reasoningContent = reasoning))
            }
            "error" -> {
                val message = obj["message"]?.asString() ?: obj["error"]?.asString() ?: "Antigravity CLI error"
                onEvent(AiStreamEvent.Error(message))
                return true
            }
            "done" -> {
                onEvent(AiStreamEvent.Done)
                return true
            }
            else -> {
                val deltaText = obj["delta"]?.asString() ?: obj["text"]?.asString() ?: obj["content"]?.asString()
                if (!deltaText.isNullOrEmpty()) onEvent(AiStreamEvent.Delta(content = deltaText))
            }
        }
        return false
    }

    companion object {
        const val DEFAULT_CLI_EXECUTABLE: String = "agy"
        const val ENV_CLI_PATH: String = "ANTIGRAVITY_CLI_PATH"
    }
}
