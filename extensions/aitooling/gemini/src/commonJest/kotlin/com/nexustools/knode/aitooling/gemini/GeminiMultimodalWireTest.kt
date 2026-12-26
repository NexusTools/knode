package com.nexustools.knode.aitooling.gemini

import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.ChatImageAttachment
import com.nexustools.knode.aitooling.providers.GeminiWire
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("GeminiMultimodalWire")
val geminiMultimodalWireSuite: JestSuiteNode = jestSuite("GeminiMultimodalWireTest") {

    it("GeminiWire groups consecutive functionResponse parts and emits trailing user inlineData turn") {
        val payload = AiStreamRequestPayload(
            model = "gemini-2.5-flash",
            messages = listOf(
                AiChatMessage(role = "tool", toolCallId = "t1", name = "shot", content = "{\"ok\":true}", images = listOf(ChatImageAttachment("image/png", "PNG1"))),
                AiChatMessage(role = "tool", toolCallId = "t2", name = "info", content = "{\"ok\":true}")
            )
        )
        val parsed = BinaryObjectCodec.jsonToValue(GeminiWire.buildStreamRequestJson(payload))
        val contents = parsed["contents"]?.arrayElements.orEmpty()
        expect(contents.size).toBe(2)
        expect(contents[0]["role"]?.asString()).toBe("function")
        expect(contents[0]["parts"]?.arrayElements?.size).toBe(2)
        expect(contents[1]["role"]?.asString()).toBe("user")
        expect(contents[1]["parts"]?.get(1)?.get("inlineData")?.get("data")?.asString()).toBe("PNG1")
    }
}
