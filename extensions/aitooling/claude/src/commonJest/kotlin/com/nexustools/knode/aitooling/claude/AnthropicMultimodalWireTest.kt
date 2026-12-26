package com.nexustools.knode.aitooling.claude

import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.AnthropicWire
import com.nexustools.knode.aitooling.providers.ChatImageAttachment
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("AnthropicMultimodalWire")
val anthropicMultimodalWireSuite: JestSuiteNode = jestSuite("AnthropicMultimodalWireTest") {

    it("AnthropicWire groups consecutive tool messages and embeds tool_result images") {
        val payload = AiStreamRequestPayload(
            model = "claude-sonnet-4-5",
            messages = listOf(
                AiChatMessage(role = "tool", toolCallId = "t1", name = "shot", content = "captured", images = listOf(ChatImageAttachment("image/png", "PNG1"))),
                AiChatMessage(role = "tool", toolCallId = "t2", name = "info", content = "plain")
            )
        )
        val parsed = BinaryObjectCodec.jsonToValue(AnthropicWire.buildStreamRequestJson(payload))
        val msgs = parsed["messages"]?.arrayElements.orEmpty()
        expect(msgs.size).toBe(1)
        expect(msgs[0]["role"]?.asString()).toBe("user")
        val blocks = msgs[0]["content"]?.arrayElements.orEmpty()
        expect(blocks.size).toBe(2)
        expect(blocks[0]["type"]?.asString()).toBe("tool_result")
        expect(blocks[0]["content"]?.isArray).toBe(true)
        expect(blocks[0]["content"]?.get(1)?.get("type")?.asString()).toBe("image")
        expect(blocks[1]["type"]?.asString()).toBe("tool_result")
        expect(blocks[1]["content"]?.asString()).toBe("plain")
    }
}
