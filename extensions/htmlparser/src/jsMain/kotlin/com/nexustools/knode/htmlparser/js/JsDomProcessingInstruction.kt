@file:OptIn(ExperimentalJsExport::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.htmlparser.DomNode
import com.nexustools.knode.htmlparser.DomProcessingInstruction

/**
 * Processing instruction / declaration node (`type = DomNodeType.DIRECTIVE`), covering
 * `<!DOCTYPE ...>` (`name = "!doctype"`) and `<?xml ...?>` (`name = "?xml"`).
 */
@JsExport
@JsName("DomProcessingInstruction")
class JsDomProcessingInstruction(
    name: String,
    data: String
) : JsDomNode() {
    @JsExport.Ignore
    val rawProcessingInstruction: DomProcessingInstruction =
        consumePendingRawNode<DomProcessingInstruction>() ?: DomProcessingInstruction(name, data)

    @JsExport.Ignore
    override val raw: DomNode
        get() = rawProcessingInstruction

    init {
        register(rawProcessingInstruction, this)
    }

    val name: String
        get() = rawProcessingInstruction.name

    var data: String
        get() = rawProcessingInstruction.data
        set(value) {
            rawProcessingInstruction.data = value
        }

    override val type: JsDomNodeType
        get() = JsDomNodeType.DIRECTIVE
}
