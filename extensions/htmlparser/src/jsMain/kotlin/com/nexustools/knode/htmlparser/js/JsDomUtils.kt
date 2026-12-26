@file:OptIn(ExperimentalJsExport::class, ExperimentalJsStatic::class)

package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.htmlparser.DomElement
import com.nexustools.knode.htmlparser.DomNode
import com.nexustools.knode.htmlparser.DomNodeType
import com.nexustools.knode.htmlparser.DomUtils
import com.nexustools.knode.htmlparser.HtmlParseException
import kotlin.js.JsStatic

/**
 * DOM querying, traversal, HTML/XML serialization, text extraction, and tree mutation
 * utilities exported to JavaScript/TypeScript.
 */
@JsExport
@JsName("DomUtils")
class JsDomUtils private constructor() {
    companion object {
        /**
         * Returns `true` when [node] is an element (`TAG`, `SCRIPT`, or `STYLE`).
         */
        @JsStatic
        fun isTag(node: JsDomNode): Boolean = DomUtils.isTag(node.raw)

        /**
         * Returns `true` when [elem] defines attribute [name].
         */
        @JsStatic
        fun hasAttrib(elem: JsDomElement, name: String): Boolean =
            DomUtils.hasAttrib(elem.rawElement, name)

        /**
         * Returns the value of attribute [name] on [elem], or `null` if absent.
         */
        @JsStatic
        fun getAttributeValue(elem: JsDomElement, name: String): String? =
            DomUtils.getAttributeValue(elem.rawElement, name)

        /**
         * Searches [nodes] (a [JsDomNode] or `DomNode[]`) depth-first and returns the first [JsDomElement]
         * whose `id` attribute matches [id].
         */
        @JsStatic
        fun getElementById(id: String, nodes: dynamic, recurse: Boolean = true): JsDomElement? {
            val found = DomUtils.getElementById(id, toDomNodeList(nodes), recurse)
            return found?.let { JsDomNode.wrap(it) as JsDomElement }
        }

        /**
         * Searches [nodes] depth-first for elements whose tag name matches [nameOrPredicate]
         * (string tag name, `"*"`, or `(name: string) => boolean`).
         */
        @JsStatic
        fun getElementsByTagName(
            nameOrPredicate: dynamic,
            nodes: dynamic,
            recurse: Boolean = true,
            limit: Int = Int.MAX_VALUE
        ): Array<JsDomElement> {
            val nodeList = toDomNodeList(nodes)
            val found: List<DomElement> = when {
                nameOrPredicate is String ->
                    DomUtils.getElementsByTagName(nameOrPredicate as String, nodeList, recurse, limit)
                js("typeof nameOrPredicate === 'function'") as Boolean -> {
                    val predicate: (String) -> Boolean = { tagName ->
                        js("Boolean(nameOrPredicate(tagName))") as Boolean
                    }
                    DomUtils.getElementsByTagName(predicate, nodeList, recurse, limit)
                }
                else -> throwJsParseError(
                    HtmlParseException(
                        "Expected tag name string or predicate function",
                        code = "ERR_HTMLPARSER_QUERY"
                    )
                )
            }
            return wrapElements(found)
        }

        /**
         * Searches [nodes] depth-first for nodes whose `type` matches [typeOrPredicate]
         * ([JsDomNodeType], type name string, or `(type: DomNodeType) => boolean`).
         */
        @JsStatic
        fun getElementsByTagType(
            typeOrPredicate: dynamic,
            nodes: dynamic,
            recurse: Boolean = true,
            limit: Int = Int.MAX_VALUE
        ): Array<JsDomNode> {
            val nodeList = toDomNodeList(nodes)
            val found: List<DomNode> = when {
                typeOrPredicate is JsDomNodeType ->
                    DomUtils.getElementsByTagType(
                        (typeOrPredicate as JsDomNodeType).toCommonNodeType(),
                        nodeList,
                        recurse,
                        limit
                    )
                typeOrPredicate is String -> {
                    val typeName = typeOrPredicate as String
                    val parsed = DomNodeType.entries.firstOrNull {
                        it.name.equals(typeName, ignoreCase = true)
                    } ?: throwJsParseError(
                        HtmlParseException(
                            "Unknown DomNodeType: $typeName",
                            code = "ERR_HTMLPARSER_QUERY"
                        )
                    )
                    DomUtils.getElementsByTagType(parsed, nodeList, recurse, limit)
                }
                js("typeof typeOrPredicate === 'function'") as Boolean -> {
                    val predicate: (DomNodeType) -> Boolean = { nodeType ->
                        val jsType = nodeType.toJsNodeType()
                        js("Boolean(typeOrPredicate(jsType))") as Boolean
                    }
                    DomUtils.getElementsByTagType(predicate, nodeList, recurse, limit)
                }
                else -> throwJsParseError(
                    HtmlParseException(
                        "Expected DomNodeType, type string, or predicate function",
                        code = "ERR_HTMLPARSER_QUERY"
                    )
                )
            }
            return wrapNodes(found)
        }

        /**
         * Filters [nodes] depth-first using either `domutils`-style option object or a predicate function.
         */
        @JsStatic
        fun getElements(
            optionsOrPredicate: dynamic,
            nodes: dynamic,
            recurse: Boolean = true,
            limit: Int = Int.MAX_VALUE
        ): Array<JsDomNode> {
            val nodeList = toDomNodeList(nodes)
            val found: List<DomNode> = when {
                js("typeof optionsOrPredicate === 'function'") as Boolean -> {
                    val predicate: (DomNode) -> Boolean = { node ->
                        val wrapped = JsDomNode.wrap(node)
                        js("Boolean(optionsOrPredicate(wrapped))") as Boolean
                    }
                    DomUtils.getElements(predicate, nodeList, recurse, limit)
                }
                optionsOrPredicate != null && optionsOrPredicate !== undefined &&
                    (js("typeof optionsOrPredicate === 'object'") as Boolean) ->
                    DomUtils.getElements(toOptionsMap(optionsOrPredicate), nodeList, recurse, limit)
                else -> throwJsParseError(
                    HtmlParseException(
                        "Expected options object or predicate function",
                        code = "ERR_HTMLPARSER_QUERY"
                    )
                )
            }
            return wrapNodes(found)
        }

        /**
         * Depth-first pre-order search across [nodes] returning up to [limit] matching [JsDomNode]s.
         */
        @JsStatic
        fun find(
            test: (JsDomNode) -> Boolean,
            nodes: dynamic,
            recurse: Boolean = true,
            limit: Int = Int.MAX_VALUE
        ): Array<JsDomNode> {
            val found = DomUtils.find({ node -> test(JsDomNode.wrap(node)) }, toDomNodeList(nodes), recurse, limit)
            return wrapNodes(found)
        }

        /**
         * Depth-first search returning the first [JsDomElement] matching [test], or `null`.
         */
        @JsStatic
        fun findOne(
            test: (JsDomElement) -> Boolean,
            nodes: dynamic,
            recurse: Boolean = true
        ): JsDomElement? {
            val found = DomUtils.findOne(
                { elem -> test(JsDomNode.wrap(elem) as JsDomElement) },
                toDomNodeList(nodes),
                recurse
            )
            return found?.let { JsDomNode.wrap(it) as JsDomElement }
        }

        /**
         * Depth-first search returning all [JsDomElement]s matching [test].
         */
        @JsStatic
        fun findAll(
            test: (JsDomElement) -> Boolean,
            nodes: dynamic
        ): Array<JsDomElement> {
            val found = DomUtils.findAll(
                { elem -> test(JsDomNode.wrap(elem) as JsDomElement) },
                toDomNodeList(nodes)
            )
            return wrapElements(found)
        }

        /**
         * Concatenates text content across [nodes] (a [JsDomNode] or `DomNode[]`).
         */
        @JsStatic
        fun textContent(nodes: dynamic): String =
            DomUtils.textContent(toDomNodeList(nodes))

        /**
         * Extracts visible inner text across [nodes] (a [JsDomNode] or `DomNode[]`).
         */
        @JsStatic
        fun innerText(nodes: dynamic): String =
            DomUtils.innerText(toDomNodeList(nodes))

        /**
         * Serializes [nodes] (a [JsDomNode] or `DomNode[]`) back to HTML or XML.
         */
        @JsStatic
        fun getOuterHTML(nodes: dynamic, xmlMode: Boolean = false): String =
            DomUtils.getOuterHTML(toDomNodeList(nodes), xmlMode)

        /**
         * Serializes the children of [nodes] (a single [JsDomNode] or `DomNode[]`) to HTML or XML.
         */
        @JsStatic
        fun getInnerHTML(nodes: dynamic, xmlMode: Boolean = false): String =
            if (nodes is JsDomNode) {
                DomUtils.getInnerHTML((nodes as JsDomNode).raw, xmlMode)
            } else {
                DomUtils.getInnerHTML(toDomNodeList(nodes), xmlMode)
            }

        /**
         * Appends [child] as the last child of [parent].
         */
        @JsStatic
        fun appendChild(parent: JsDomNode, child: JsDomNode) {
            runHtmlParserAction { DomUtils.appendChild(parent.raw, child.raw) }
        }

        /**
         * Inserts [child] immediately before [referenceNode] inside [parent].
         */
        @JsStatic
        fun insertBefore(parent: JsDomNode, child: JsDomNode, referenceNode: JsDomNode?) {
            runHtmlParserAction { DomUtils.insertBefore(parent.raw, child.raw, referenceNode?.raw) }
        }

        /**
         * Inserts [child] as the first child of [parent].
         */
        @JsStatic
        fun prependChild(parent: JsDomNode, child: JsDomNode) {
            runHtmlParserAction { DomUtils.prependChild(parent.raw, child.raw) }
        }

        /**
         * Detaches [elem] from its parent and sibling chain cleanly.
         */
        @JsStatic
        fun removeElement(elem: JsDomNode) {
            DomUtils.removeElement(elem.raw)
        }

        /**
         * Replaces [elem] with [replacement] in [elem]'s parent and sibling chain.
         */
        @JsStatic
        fun replaceElement(elem: JsDomNode, replacement: JsDomNode) {
            runHtmlParserAction { DomUtils.replaceElement(elem.raw, replacement.raw) }
        }

        private fun wrapNodes(nodes: List<DomNode>): Array<JsDomNode> =
            Array(nodes.size) { i -> JsDomNode.wrap(nodes[i]) }

        private fun wrapElements(elements: List<DomElement>): Array<JsDomElement> =
            Array(elements.size) { i -> JsDomNode.wrap(elements[i]) as JsDomElement }

        private fun toOptionsMap(options: dynamic): Map<String, Any?> {
            val map = linkedMapOf<String, Any?>()
            val keys = js("Object.keys(options)").unsafeCast<Array<String>>()
            for (key in keys) {
                val rawVal: dynamic = options[key]
                map[key] = convertOptionCriterion(key, rawVal)
            }
            return map
        }

        private fun convertOptionCriterion(key: String, rawVal: dynamic): Any? {
            if (rawVal === undefined || rawVal == null) return null
            if (rawVal is String) return rawVal as String
            if (rawVal is JsDomNodeType) return (rawVal as JsDomNodeType).toCommonNodeType()
            if (js("rawVal instanceof RegExp") as Boolean) {
                if (key == "tag_contains") {
                    return { text: String -> js("Boolean(rawVal.test(text))") as Boolean }
                }
                if (key == "tag_name") {
                    return { tag: String -> js("Boolean(rawVal.test(tag))") as Boolean }
                }
                return { attr: String? -> attr != null && (js("Boolean(rawVal.test(attr))") as Boolean) }
            }
            if (js("typeof rawVal === 'function'") as Boolean) {
                return when (key) {
                    "tag_type" -> { t: DomNodeType ->
                        val jsType = t.toJsNodeType()
                        js("Boolean(rawVal(jsType))") as Boolean
                    }
                    "tag_name", "tag_contains" -> { s: String ->
                        js("Boolean(rawVal(s))") as Boolean
                    }
                    else -> { s: String? ->
                        js("Boolean(rawVal(s))") as Boolean
                    }
                }
            }
            return rawVal.toString()
        }
    }
}
