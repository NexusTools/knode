package com.nexustools.knode.aitooling

import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.AiStreamRequestPayload
import com.nexustools.knode.aitooling.providers.ChatImageAttachment
import com.nexustools.knode.aitooling.providers.OpenAiWire
import com.nexustools.knode.aitooling.tools.AbstractAiTool
import com.nexustools.knode.aitooling.tools.AiToolResult
import com.nexustools.knode.codecs.BinaryObjectCodec
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("MultimodalWireCommon")
val multimodalWireCommonSuite: JestSuiteNode = jestSuite("MultimodalWireCommonTest") {

    it("AbstractAiTool.toToolResult preserves AiToolResult images and previewBase64") {
        val img = ChatImageAttachment(mimeType = "image/png", base64Data = "AAAA")
        val raw = AiToolResult(
            text = "{\"ok\":true}",
            images = listOf(img),
            previewBase64 = "BBBB",
            previewMimeType = "image/jpeg"
        )
        val result = AbstractAiTool.toToolResult(raw)
        expect(result.text).toBe("{\"ok\":true}")
        expect(result.images.size).toBe(1)
        expect(result.images[0].base64Data).toBe("AAAA")
        expect(result.previewBase64).toBe("BBBB")
        expect(result.previewMimeType).toBe("image/jpeg")
    }

    it("OpenAiWire.buildStreamRequestJson emits image_url parts for user messages with images") {
        val payload = AiStreamRequestPayload(
            model = "gpt-4o",
            messages = listOf(
                AiChatMessage(
                    role = "user",
                    content = "Describe this",
                    images = listOf(ChatImageAttachment(mimeType = "image/png", base64Data = "iVBORw=="))
                )
            )
        )
        val parsed = BinaryObjectCodec.jsonToValue(OpenAiWire.buildStreamRequestJson(payload))
        val content = parsed["messages"]?.get(0)?.get("content")
        expect(content?.isArray).toBe(true)
        expect(content?.arrayElements?.size).toBe(2)
        expect(content?.get(0)?.get("type")?.asString()).toBe("text")
        expect(content?.get(1)?.get("type")?.asString()).toBe("image_url")
        expect(content?.get(1)?.get("image_url")?.get("url")?.asString()).toBe("data:image/png;base64,iVBORw==")
    }

    it("OpenAiWire.buildStreamRequestJson appends one synthetic user image message after contiguous tool run") {
        val payload = AiStreamRequestPayload(
            model = "gpt-4o",
            messages = listOf(
                AiChatMessage(role = "tool", toolCallId = "call_1", name = "shot", content = "ok1", images = listOf(ChatImageAttachment("image/png", "IMG1"))),
                AiChatMessage(role = "tool", toolCallId = "call_2", name = "shot2", content = "ok2", images = listOf(ChatImageAttachment("image/jpeg", "IMG2")))
            )
        )
        val parsed = BinaryObjectCodec.jsonToValue(OpenAiWire.buildStreamRequestJson(payload))
        val msgs = parsed["messages"]?.arrayElements.orEmpty()
        expect(msgs.size).toBe(3)
        expect(msgs[0]["role"]?.asString()).toBe("tool")
        expect(msgs[0]["content"]?.asString()).toBe("ok1")
        expect(msgs[1]["role"]?.asString()).toBe("tool")
        expect(msgs[1]["content"]?.asString()).toBe("ok2")
        expect(msgs[2]["role"]?.asString()).toBe("user")
        val parts = msgs[2]["content"]?.arrayElements.orEmpty()
        expect(parts.size).toBe(3)
        expect(parts[1]["image_url"]?.get("url")?.asString()).toBe("data:image/png;base64,IMG1")
        expect(parts[2]["image_url"]?.get("url")?.asString()).toBe("data:image/jpeg;base64,IMG2")
    }
}
