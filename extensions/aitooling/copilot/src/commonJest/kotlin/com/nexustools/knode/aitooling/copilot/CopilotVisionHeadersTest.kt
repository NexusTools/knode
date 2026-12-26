package com.nexustools.knode.aitooling.copilot

import com.nexustools.knode.aitooling.providers.AiChatMessage
import com.nexustools.knode.aitooling.providers.ChatImageAttachment
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("CopilotVisionHeaders")
val copilotVisionHeadersSuite: JestSuiteNode = jestSuite("CopilotVisionHeadersTest") {

    it("hasVisionContent returns true when any message has attached images") {
        val without = listOf(AiChatMessage(role = "user", content = "hello"))
        val withImg = listOf(
            AiChatMessage(
                role = "user",
                content = "see image",
                images = listOf(ChatImageAttachment(mimeType = "image/png", base64Data = "AAAA"))
            )
        )
        expect(CopilotHeaders.hasVisionContent(without)).toBe(false)
        expect(CopilotHeaders.hasVisionContent(withImg)).toBe(true)
    }
}
