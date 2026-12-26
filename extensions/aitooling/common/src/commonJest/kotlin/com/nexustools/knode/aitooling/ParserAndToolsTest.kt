package com.nexustools.knode.aitooling

import com.nexustools.knode.aitooling.parser.ToolCallChunk
import com.nexustools.knode.aitooling.parser.ToolCallEnd
import com.nexustools.knode.aitooling.parser.ToolCallStart
import com.nexustools.knode.aitooling.parser.ToolParser
import com.nexustools.knode.aitooling.parser.extractLiveThinkingAndReply
import com.nexustools.knode.aitooling.parser.parsePartialJson
import com.nexustools.knode.aitooling.tools.AbstractAiTool
import com.nexustools.knode.aitooling.tools.AiPlanGateContext
import com.nexustools.knode.aitooling.tools.AiToolCategory
import com.nexustools.knode.aitooling.tools.ContextualToolRegistry
import com.nexustools.knode.aitooling.tools.OpenAiToolFunctionParameters
import com.nexustools.knode.aitooling.tools.Tool
import com.nexustools.knode.aitooling.tools.ToolContextRule
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite

private data class TestToolContext(
    override val enforcePlanGate: Boolean = false,
    override var hasTaskListBeenCreated: Boolean = false,
    override var hasImplementationPlan: Boolean = false,
    val layerSelected: Boolean = false
) : AiPlanGateContext

private class SamplePaintTool : AbstractAiTool<TestToolContext>() {
    override val name: String = "paint_layer"
    override val category: AiToolCategory = AiToolCategory.RASTER
    override val icon: String = "🎨"
    override val description: String = "Paint a solid color on the active layer."
    override val parameters: OpenAiToolFunctionParameters = OpenAiToolFunctionParameters(
        properties = mapOf(
            "color" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string")))
        ),
        required = listOf("color")
    )

    override fun isAvailableInContext(context: TestToolContext?): Boolean =
        context?.layerSelected ?: true

    override fun onStreamArgsPreview(partialArgs: BinaryValue, rawArgsStr: String): String =
        "color=${partialArgs["color"]?.asString() ?: "..."}"

    override fun getLiveStatusLabel(partialArgs: BinaryValue, rawArgsStr: String): String =
        "Painting ${partialArgs["color"]?.asString() ?: "..."}"

    override fun getCompletedStatusLabel(args: BinaryValue, result: Any?): String =
        "Painted ${args["color"]?.asString()}"

    override suspend fun execute(context: TestToolContext, args: BinaryValue): Any =
        mapOf("status" to "painted", "color" to (args["color"]?.asString() ?: ""))
}

@JestSuite("ParserAndTools")
val parserAndToolsSuite: JestSuiteNode = jestSuite("ParserAndToolsTest") {

    it("parsePartialJson recovers unclosed strings, nested structures, trailing commas, and trailing colons") {
        expect(parsePartialJson("").mapEntries).toEqual(emptyMap<String, BinaryValue>())
        expect(parsePartialJson("   \n ").mapEntries).toEqual(emptyMap<String, BinaryValue>())
        expect(parsePartialJson("[1, 2, 3]").mapEntries).toEqual(emptyMap<String, BinaryValue>())

        val valid = parsePartialJson("""{"path":"/tmp/a.txt","count":3}""")
        expect(valid["path"]?.asString()).toBe("/tmp/a.txt")
        expect(valid["count"]?.asInt()).toBe(3)

        val unclosedStr = parsePartialJson("""{"path":"/src/App.kt","note":"hel""")
        expect(unclosedStr["path"]?.asString()).toBe("/src/App.kt")
        expect(unclosedStr["note"]?.asString()).toBe("hel")

        val trailingComma = parsePartialJson("""{"items":["a","b",""")
        expect(trailingComma["items"]?.arrayElements?.map { it.asString() }).toEqual(listOf("a", "b"))

        val trailingColon = parsePartialJson("""{"nested":{"key":""")
        expect(trailingColon["nested"]?.get("key")?.isNull).toBe(true)

        val unrecoverable = parsePartialJson("{not:valid")
        expect(unrecoverable.mapEntries).toEqual(emptyMap<String, BinaryValue>())
    }

    it("ToolParser parses text and tool_name(...) invocations across split chunks and nested quotes") {
        val parser = ToolParser(listOf("read_file", "write_file"))
        val texts = mutableListOf<String>()
        val starts = mutableListOf<ToolCallStart>()
        val chunks = mutableListOf<ToolCallChunk>()
        val ends = mutableListOf<ToolCallEnd>()

        parser.on("text") { args -> texts.add(args[0] as String) }
        parser.on("toolStart") { args -> starts.add(args[0] as ToolCallStart) }
        parser.on("toolArgsChunk") { args -> chunks.add(args[0] as ToolCallChunk) }
        parser.on("toolEnd") { args -> ends.add(args[0] as ToolCallEnd) }

        parser.feed("Inspecting now: ")
        parser.feed("""read_file({"path":"a)b\"c(d",""")
        parser.feed(""" "line":1}) Done.""")
        parser.end()

        expect(texts).toEqual(listOf("Inspecting now: ", " Done."))
        expect(starts.size).toBe(1)
        expect(starts[0].name).toBe("read_file")
        expect(ends.size).toBe(1)
        expect(ends[0].name).toBe("read_file")
        expect(ends[0].args).toBe("""{"path":"a)b\"c(d", "line":1}""")
        expect(chunks.joinToString("") { it.chunk }).toBe(ends[0].args)

        val unclosedParser = ToolParser(listOf("write_file"))
        val unclosedTexts = mutableListOf<String>()
        unclosedParser.on("text") { args -> unclosedTexts.add(args[0] as String) }
        unclosedParser.feed("""write_file({"a":1""")
        unclosedParser.end()
        expect(unclosedTexts).toEqual(listOf("""write_file({"a":1"""))
    }

    it("extractLiveThinkingAndReply splits closed and open <think> blocks with explicit reasoning") {
        val openRes = extractLiveThinkingAndReply("<think>Step 1", "Prior")
        expect(openRes.isThinkingOpen).toBe(true)
        expect(openRes.thinkingText).toBe("Prior\nStep 1")
        expect(openRes.visibleReplyText).toBe("")

        val closedRes = extractLiveThinkingAndReply("<think>Check plan</think>Here is the result.")
        expect(closedRes.isThinkingOpen).toBe(false)
        expect(closedRes.thinkingText).toBe("Check plan")
        expect(closedRes.visibleReplyText).toBe("Here is the result.")
    }

    it("Tool validates required parameters, strips @ in OpenAI schema, and ContextualToolRegistry enforces rules & plan gating") {
        val createTaskTool = Tool<TestToolContext>(
            name = "@create_task_list",
            description = "Create a task list",
            jsonSchema = BinaryValue.ofObject(
                mapOf(
                    "properties" to BinaryValue.ofObject(
                        mapOf("title" to BinaryValue.ofObject(mapOf("type" to BinaryValue.ofString("string"))))
                    ),
                    "required" to BinaryValue.ofArray(listOf(BinaryValue.ofString("title")))
                )
            ),
            executor = { args, ctx ->
                ctx?.hasTaskListBeenCreated = true
                "created:${args["title"]?.asString()}"
            },
            contextRule = ToolContextRule(hideAfterPlanOrTaskList = true, category = AiToolCategory.AGENT, icon = "📋")
        )
        val inspectTool = Tool<TestToolContext>(
            name = "@inspect_scene",
            description = "Inspect scene",
            executor = { _, _ -> "ok" }
        )
        val editTool = Tool<TestToolContext>(
            name = "apply_edit",
            description = "Edit item",
            executor = { _, _ -> "edited" },
            contextRule = ToolContextRule(requiresPlanOrTaskList = true, category = AiToolCategory.CODE)
        )
        val paintTool = SamplePaintTool()

        val schema = createTaskTool.toOpenAiSchema()
        expect(schema.function.name).toBe("create_task_list")
        expect(schema.function.parameters.required).toEqual(listOf("title"))
        expect(createTaskTool.toPromptString().contains("@create_task_list(")).toBe(true)

        var invalidErr: KNodeException? = null
        try {
            createTaskTool.callTool("{bad", TestToolContext())
        } catch (err: KNodeException) {
            invalidErr = err
        }
        expect(invalidErr?.code).toBe("ERR_INVALID_TOOL_ARGS")

        var missingErr: KNodeException? = null
        try {
            createTaskTool.callTool("{}", TestToolContext())
        } catch (err: KNodeException) {
            missingErr = err
        }
        expect(missingErr?.code).toBe("ERR_MISSING_TOOL_ARG")

        val registry = ContextualToolRegistry<TestToolContext>()
        registry.registerTool(createTaskTool)
        registry.registerTool(inspectTool)
        registry.registerTool(editTool)
        registry.registerAiTool(paintTool)

        val prePlanCtx = TestToolContext(enforcePlanGate = true, hasTaskListBeenCreated = false, layerSelected = true)
        expect(registry.getActiveToolNames(prePlanCtx)).toEqual(listOf("@create_task_list", "@inspect_scene"))

        val createdRes = registry.executeTool("@create_task_list", prePlanCtx, BinaryValue.ofObject(mapOf("title" to BinaryValue.ofString("Build"))))
        expect(createdRes).toBe("created:Build")
        expect(prePlanCtx.hasTaskListBeenCreated).toBe(true)

        expect(registry.getActiveToolNames(prePlanCtx)).toEqual(listOf("@inspect_scene", "apply_edit", "paint_layer"))

        val noLayerCtx = prePlanCtx.copy(layerSelected = false)
        expect(registry.getActiveToolNames(noLayerCtx)).toEqual(listOf("@inspect_scene", "apply_edit"))

        var unavailableErr: KNodeException? = null
        try {
            registry.executeTool("paint_layer", noLayerCtx)
        } catch (err: KNodeException) {
            unavailableErr = err
        }
        expect(unavailableErr?.code).toBe("ERR_TOOL_UNAVAILABLE")

        expect(registry.getLiveToolStatusLabel("paint_layer", parsePartialJson("""{"color":"red"""), "")).toBe("🎨 Painting red")
        expect(registry.getCompletedToolStatusLabel("paint_layer", parsePartialJson("""{"color":"red"}"""), null)).toBe("Painted red")
        expect(paintTool.onStreamArgsPreview(parsePartialJson("""{"color":"blue"}"""), "")).toBe("color=blue")
        expect(registry.buildToolsPromptSection(prePlanCtx).contains("## Available Tools")).toBe(true)
    }
}
