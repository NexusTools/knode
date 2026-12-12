package com.nexustools.knode.aitooling.parser

import com.nexustools.knode.aitooling.internal.KNodeModuleAccess
import com.nexustools.knode.events.KNodeEventEmitter

/**
 * Parses a continuous LLM text stream, detecting tool calls in the format `tool_name(...)` and
 * emitting `text`, `toolStart`, `toolArgsChunk`, and `toolEnd` events.
 */
class ToolParser(
    registeredTools: Collection<String> = emptyList()
) : KNodeEventEmitter() {
    private enum class State {
        TEXT,
        TOOL_ARGS
    }

    private var buffer = StringBuilder()
    private var state = State.TEXT
    private var currentToolName = ""
    private var currentToolArgs = StringBuilder()
    private var currentToolId = ""
    private var depth = 0
    private var inString = false
    private var escapeNext = false
    private var stringChar = '\u0000'
    private var toolSeq = 0
    private var registeredTools: Set<String> = registeredTools.toSet()

    fun setRegisteredTools(registeredTools: Collection<String>) {
        this.registeredTools = registeredTools.toSet()
    }

    /**
     * Feeds a chunk of streamed text into the parser.
     */
    fun feed(chunk: String) {
        for (ch in chunk) {
            if (state == State.TEXT) {
                buffer.append(ch)
                val currentText = buffer.toString()
                for (tool in registeredTools) {
                    val trigger = "$tool("
                    if (currentText.endsWith(trigger)) {
                        val textBefore = currentText.substring(0, currentText.length - trigger.length)
                        if (textBefore.isNotEmpty()) {
                            emit("text", textBefore)
                        }
                        buffer.clear()
                        state = State.TOOL_ARGS
                        currentToolName = tool
                        currentToolArgs.clear()
                        toolSeq++
                        currentToolId = "tool_${KNodeModuleAccess.nowMillis()}_$toolSeq"
                        depth = 1
                        inString = false
                        escapeNext = false

                        emit("toolStart", ToolCallStart(id = currentToolId, name = currentToolName))
                        break
                    }
                }
            } else {
                if (escapeNext) {
                    escapeNext = false
                    currentToolArgs.append(ch)
                    emit("toolArgsChunk", ToolCallChunk(id = currentToolId, chunk = ch.toString()))
                    continue
                }

                if (ch == '\\') {
                    escapeNext = true
                } else if (inString) {
                    if (ch == stringChar) {
                        inString = false
                    }
                } else {
                    when (ch) {
                        '"', '\'', '`' -> {
                            inString = true
                            stringChar = ch
                        }
                        '(', '{', '[' -> depth++
                        ')', '}', ']' -> depth--
                    }
                }

                if (depth == 0 && ch == ')') {
                    emit(
                        "toolEnd",
                        ToolCallEnd(
                            id = currentToolId,
                            name = currentToolName,
                            args = currentToolArgs.toString()
                        )
                    )
                    state = State.TEXT
                    currentToolName = ""
                    currentToolArgs.clear()
                    currentToolId = ""
                } else {
                    currentToolArgs.append(ch)
                    emit("toolArgsChunk", ToolCallChunk(id = currentToolId, chunk = ch.toString()))
                }
            }
        }
    }

    /**
     * Signals the end of the stream and flushes any remaining buffered text.
     */
    fun end() {
        if (state == State.TEXT && buffer.isNotEmpty()) {
            emit("text", buffer.toString())
            buffer.clear()
        } else if (state == State.TOOL_ARGS) {
            emit("text", "$currentToolName($currentToolArgs")
            state = State.TEXT
            currentToolName = ""
            currentToolArgs.clear()
            currentToolId = ""
        }
    }
}
