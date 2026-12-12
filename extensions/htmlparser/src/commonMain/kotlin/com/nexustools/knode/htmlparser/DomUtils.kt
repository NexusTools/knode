package com.nexustools.knode.htmlparser

/**
 * DOM querying, traversal, HTML/XML serialization, text extraction, and tree mutation
 * utilities matching `domutils`.
 */
object DomUtils {
    private val RAW_TEXT_TAGS: Set<String> = hashSetOf("script", "style", "xmp")

    /**
     * Returns `true` when [node] is an element (`TAG`, `SCRIPT`, or `STYLE`).
     */
    fun isTag(node: DomNode): Boolean =
        node.type == DomNodeType.TAG || node.type == DomNodeType.SCRIPT || node.type == DomNodeType.STYLE

    /**
     * Returns `true` when [elem] defines attribute [name].
     */
    fun hasAttrib(elem: DomElement, name: String): Boolean =
        elem.attribs.containsKey(name)

    /**
     * Returns the value of attribute [name] on [elem], or `null` if absent.
     */
    fun getAttributeValue(elem: DomElement, name: String): String? =
        elem.attribs[name]

    /**
     * Searches [nodes] depth-first and returns the first [DomElement] whose `id` attribute matches [id].
     */
    fun getElementById(id: String, nodes: List<DomNode>, recurse: Boolean = true): DomElement? =
        findOne({ it.attribs["id"] == id }, nodes, recurse)

    /**
     * Searches [root] and its descendants depth-first for the first [DomElement] whose `id` matches [id].
     */
    fun getElementById(id: String, root: DomNode, recurse: Boolean = true): DomElement? =
        getElementById(id, listOf(root), recurse)

    /**
     * Searches [nodes] depth-first for elements whose tag name equals [name] (or `"*"` for all elements).
     */
    fun getElementsByTagName(
        name: String,
        nodes: List<DomNode>,
        recurse: Boolean = true,
        limit: Int = Int.MAX_VALUE
    ): List<DomElement> {
        val predicate: (DomNode) -> Boolean = if (name == "*") {
            { it is DomElement }
        } else {
            { it is DomElement && it.name == name }
        }
        val found = find(predicate, nodes, recurse, limit)
        val out = ArrayList<DomElement>(found.size)
        for (node in found) {
            if (node is DomElement) out.add(node)
        }
        return out
    }

    /**
     * Searches [root] and its descendants depth-first for elements matching tag [name] (or `"*"`).
     */
    fun getElementsByTagName(
        name: String,
        root: DomNode,
        recurse: Boolean = true,
        limit: Int = Int.MAX_VALUE
    ): List<DomElement> = getElementsByTagName(name, listOf(root), recurse, limit)

    /**
     * Searches [nodes] depth-first for elements whose tag name satisfies [predicate].
     */
    fun getElementsByTagName(
        predicate: (String) -> Boolean,
        nodes: List<DomNode>,
        recurse: Boolean = true,
        limit: Int = Int.MAX_VALUE
    ): List<DomElement> {
        val found = find({ it is DomElement && predicate(it.name) }, nodes, recurse, limit)
        val out = ArrayList<DomElement>(found.size)
        for (node in found) {
            if (node is DomElement) out.add(node)
        }
        return out
    }

    /**
     * Searches [root] and its descendants depth-first for elements whose tag name satisfies [predicate].
     */
    fun getElementsByTagName(
        predicate: (String) -> Boolean,
        root: DomNode,
        recurse: Boolean = true,
        limit: Int = Int.MAX_VALUE
    ): List<DomElement> = getElementsByTagName(predicate, listOf(root), recurse, limit)

    /**
     * Searches [nodes] depth-first for nodes whose [DomNode.type] equals [type].
     */
    fun getElementsByTagType(
        type: DomNodeType,
        nodes: List<DomNode>,
        recurse: Boolean = true,
        limit: Int = Int.MAX_VALUE
    ): List<DomNode> = find({ it.type == type }, nodes, recurse, limit)

    /**
     * Searches [root] and its descendants depth-first for nodes whose [DomNode.type] equals [type].
     */
    fun getElementsByTagType(
        type: DomNodeType,
        root: DomNode,
        recurse: Boolean = true,
        limit: Int = Int.MAX_VALUE
    ): List<DomNode> = getElementsByTagType(type, listOf(root), recurse, limit)

    /**
     * Searches [nodes] depth-first for nodes whose [DomNode.type] satisfies [predicate].
     */
    fun getElementsByTagType(
        predicate: (DomNodeType) -> Boolean,
        nodes: List<DomNode>,
        recurse: Boolean = true,
        limit: Int = Int.MAX_VALUE
    ): List<DomNode> = find({ predicate(it.type) }, nodes, recurse, limit)

    /**
     * Searches [root] and its descendants depth-first for nodes whose [DomNode.type] satisfies [predicate].
     */
    fun getElementsByTagType(
        predicate: (DomNodeType) -> Boolean,
        root: DomNode,
        recurse: Boolean = true,
        limit: Int = Int.MAX_VALUE
    ): List<DomNode> = getElementsByTagType(predicate, listOf(root), recurse, limit)

    /**
     * Filters [nodes] depth-first using `domutils`-style option keys (`"tag_name"`, `"tag_type"`,
     * `"tag_contains"`, or attribute name filters matched by exact [String], [Regex], or `null` for absent).
     */
    fun getElements(
        options: Map<String, Any?>,
        nodes: List<DomNode>,
        recurse: Boolean = true,
        limit: Int = Int.MAX_VALUE
    ): List<DomNode> = find({ node -> matchesOptions(node, options) }, nodes, recurse, limit)

    /**
     * Filters [root] and its descendants depth-first using `domutils`-style [options].
     */
    fun getElements(
        options: Map<String, Any?>,
        root: DomNode,
        recurse: Boolean = true,
        limit: Int = Int.MAX_VALUE
    ): List<DomNode> = getElements(options, listOf(root), recurse, limit)

    /**
     * Filters [nodes] depth-first using [predicate].
     */
    fun getElements(
        predicate: (DomNode) -> Boolean,
        nodes: List<DomNode>,
        recurse: Boolean = true,
        limit: Int = Int.MAX_VALUE
    ): List<DomNode> = find(predicate, nodes, recurse, limit)

    /**
     * Filters [root] and its descendants depth-first using [predicate].
     */
    fun getElements(
        predicate: (DomNode) -> Boolean,
        root: DomNode,
        recurse: Boolean = true,
        limit: Int = Int.MAX_VALUE
    ): List<DomNode> = getElements(predicate, listOf(root), recurse, limit)

    /**
     * Depth-first pre-order search across [nodes] returning up to [limit] matching [DomNode]s.
     */
    fun find(
        test: (DomNode) -> Boolean,
        nodes: List<DomNode>,
        recurse: Boolean = true,
        limit: Int = Int.MAX_VALUE
    ): List<DomNode> {
        if (limit <= 0) return emptyList()
        val result = mutableListOf<DomNode>()
        val stack = ArrayList<DomNode>(nodes.size)
        for (i in nodes.lastIndex downTo 0) {
            stack.add(nodes[i])
        }
        while (stack.isNotEmpty() && result.size < limit) {
            val node = stack.removeAt(stack.lastIndex)
            if (test(node)) {
                result.add(node)
                if (result.size >= limit) break
            }
            if (recurse) {
                val children = node.childNodes
                for (i in children.lastIndex downTo 0) {
                    stack.add(children[i])
                }
            }
        }
        return result
    }

    /**
     * Depth-first pre-order search from [root] returning up to [limit] matching [DomNode]s.
     */
    fun find(
        test: (DomNode) -> Boolean,
        root: DomNode,
        recurse: Boolean = true,
        limit: Int = Int.MAX_VALUE
    ): List<DomNode> = find(test, listOf(root), recurse, limit)

    /**
     * Depth-first search returning the first [DomElement] matching [test], or `null`.
     */
    fun findOne(
        test: (DomElement) -> Boolean,
        nodes: List<DomNode>,
        recurse: Boolean = true
    ): DomElement? {
        val stack = ArrayList<DomNode>(nodes.size)
        for (i in nodes.lastIndex downTo 0) {
            stack.add(nodes[i])
        }
        while (stack.isNotEmpty()) {
            val node = stack.removeAt(stack.lastIndex)
            if (node is DomElement && test(node)) {
                return node
            }
            if (recurse) {
                val children = node.childNodes
                for (i in children.lastIndex downTo 0) {
                    stack.add(children[i])
                }
            }
        }
        return null
    }

    /**
     * Depth-first search from [root] returning the first [DomElement] matching [test], or `null`.
     */
    fun findOne(
        test: (DomElement) -> Boolean,
        root: DomNode,
        recurse: Boolean = true
    ): DomElement? = findOne(test, listOf(root), recurse)

    /**
     * Depth-first search returning all [DomElement]s matching [test].
     */
    fun findAll(
        test: (DomElement) -> Boolean,
        nodes: List<DomNode>
    ): List<DomElement> {
        val out = mutableListOf<DomElement>()
        val stack = ArrayList<DomNode>(nodes.size)
        for (i in nodes.lastIndex downTo 0) {
            stack.add(nodes[i])
        }
        while (stack.isNotEmpty()) {
            val node = stack.removeAt(stack.lastIndex)
            if (node is DomElement && test(node)) {
                out.add(node)
            }
            val children = node.childNodes
            for (i in children.lastIndex downTo 0) {
                stack.add(children[i])
            }
        }
        return out
    }

    /**
     * Depth-first search from [root] returning all [DomElement]s matching [test].
     */
    fun findAll(
        test: (DomElement) -> Boolean,
        root: DomNode
    ): List<DomElement> = findAll(test, listOf(root))

    /**
     * Concatenates text content across [node] and all descendants (including `<script>`/`<style>`
     * and CDATA text, excluding comments and processing instructions), matching DOM `textContent`.
     */
    fun textContent(node: DomNode): String {
        val sb = StringBuilder()
        appendTextContent(node, sb)
        return sb.toString()
    }

    /**
     * Concatenates [textContent] across all [nodes].
     */
    fun textContent(nodes: List<DomNode>): String {
        val sb = StringBuilder()
        for (node in nodes) {
            appendTextContent(node, sb)
        }
        return sb.toString()
    }

    /**
     * Extracts visible inner text across [node] (including `TAG`, `ROOT`, and `CDATA`, while
     * excluding `<script>`, `<style>`, comments, and processing instructions), matching `domutils.innerText`.
     */
    fun innerText(node: DomNode): String {
        val sb = StringBuilder()
        appendInnerText(node, sb)
        return sb.toString()
    }

    /**
     * Concatenates [innerText] across all [nodes].
     */
    fun innerText(nodes: List<DomNode>): String {
        val sb = StringBuilder()
        for (node in nodes) {
            appendInnerText(node, sb)
        }
        return sb.toString()
    }

    /**
     * Serializes [node] (including its outer tag/markers) back to HTML or XML.
     */
    fun getOuterHTML(node: DomNode, xmlMode: Boolean = false): String {
        val sb = StringBuilder()
        appendOuterHtml(node, xmlMode, sb)
        return sb.toString()
    }

    /**
     * Serializes all [nodes] back to HTML or XML.
     */
    fun getOuterHTML(nodes: List<DomNode>, xmlMode: Boolean = false): String {
        val sb = StringBuilder()
        for (node in nodes) {
            appendOuterHtml(node, xmlMode, sb)
        }
        return sb.toString()
    }

    /**
     * Serializes the children of [node] to HTML or XML.
     */
    fun getInnerHTML(node: DomNode, xmlMode: Boolean = false): String =
        getInnerHTML(node.childNodes, xmlMode)

    /**
     * Serializes [nodes] concatenated as inner HTML or XML.
     */
    fun getInnerHTML(nodes: List<DomNode>, xmlMode: Boolean = false): String {
        val sb = StringBuilder()
        for (child in nodes) {
            appendOuterHtml(child, xmlMode, sb)
        }
        return sb.toString()
    }

    /**
     * Appends [child] as the last child of [parent], detaching [child] from any prior parent
     * and maintaining `parent`, `prev`, `next`, and `children` invariants.
     */
    fun appendChild(parent: DomNode, child: DomNode) {
        if (child.parent != null) {
            removeElement(child)
        }
        val children = requireMutableChildren(parent)
        val previous = children.lastOrNull()
        if (previous != null) {
            previous.next = child
            child.prev = previous
        } else {
            child.prev = null
        }
        child.next = null
        child.parent = parent
        children.add(child)
    }

    /**
     * Inserts [child] immediately before [referenceNode] inside [parent] (or appends at the end
     * when [referenceNode] is `null`), detaching [child] from any prior parent and maintaining
     * `parent`, `prev`, `next`, and `children` invariants.
     */
    fun insertBefore(parent: DomNode, child: DomNode, referenceNode: DomNode?) {
        if (referenceNode == null) {
            appendChild(parent, child)
            return
        }
        if (child === referenceNode) return
        if (child.parent != null) {
            removeElement(child)
        }
        val children = requireMutableChildren(parent)
        val refIdx = children.indexOfFirst { it === referenceNode }
        if (refIdx < 0) {
            throw HtmlParseException(
                "Reference node is not a child of target parent",
                code = "ERR_HTMLPARSER_DOM_REF"
            )
        }
        val oldPrev = referenceNode.prev
        child.prev = oldPrev
        child.next = referenceNode
        child.parent = parent
        oldPrev?.next = child
        referenceNode.prev = child
        children.add(refIdx, child)
    }

    /**
     * Inserts [child] as the first child of [parent], detaching [child] from any prior parent
     * and maintaining `parent`, `prev`, `next`, and `children` invariants.
     */
    fun prependChild(parent: DomNode, child: DomNode) {
        if (child.parent != null) {
            removeElement(child)
        }
        val children = requireMutableChildren(parent)
        val first = children.firstOrNull()
        if (first != null) {
            first.prev = child
            child.next = first
        } else {
            child.next = null
        }
        child.prev = null
        child.parent = parent
        children.add(0, child)
    }

    /**
     * Detaches [elem] from its parent and sibling chain cleanly.
     */
    fun removeElement(elem: DomNode) {
        val oldPrev = elem.prev
        val oldNext = elem.next
        oldPrev?.next = oldNext
        oldNext?.prev = oldPrev

        val parent = elem.parent
        val siblings = parent?.mutableChildrenOrNull()
        if (siblings != null) {
            val idx = siblings.indexOfFirst { it === elem }
            if (idx >= 0) {
                siblings.removeAt(idx)
            }
        }
        elem.parent = null
        elem.prev = null
        elem.next = null
    }

    /**
     * Replaces [elem] with [replacement] in [elem]'s parent and sibling chain, detaching [elem]
     * and re-linking [replacement].
     */
    fun replaceElement(elem: DomNode, replacement: DomNode) {
        if (elem === replacement) return
        if (replacement.parent != null) {
            removeElement(replacement)
        }
        val parent = elem.parent
        val prev = elem.prev
        val next = elem.next

        replacement.prev = prev
        replacement.next = next
        replacement.parent = parent

        prev?.next = replacement
        next?.prev = replacement

        val siblings = parent?.mutableChildrenOrNull()
        if (siblings != null) {
            val idx = siblings.indexOfFirst { it === elem }
            if (idx >= 0) {
                siblings[idx] = replacement
            }
        }

        elem.parent = null
        elem.prev = null
        elem.next = null
    }

    private fun requireMutableChildren(parent: DomNode): MutableList<DomNode> =
        parent.mutableChildrenOrNull()
            ?: throw HtmlParseException(
                "DOM node of type ${parent.type} does not support child nodes",
                code = "ERR_HTMLPARSER_DOM_PARENT"
            )

    private fun matchesOptions(node: DomNode, options: Map<String, Any?>): Boolean {
        for ((key, criterion) in options) {
            when (key) {
                "tag_name" -> {
                    if (node !is DomElement) return false
                    if (!matchesStringCriterion(node.name, criterion, allowWildcard = true)) return false
                }
                "tag_type" -> {
                    if (!matchesTypeCriterion(node.type, criterion)) return false
                }
                "tag_contains" -> {
                    if (node !is DomText) return false
                    if (!matchesContainsCriterion(node.data, criterion)) return false
                }
                else -> {
                    if (node !is DomElement) return false
                    val attrVal = node.attribs[key]
                    if (!matchesNullableStringCriterion(attrVal, criterion)) return false
                }
            }
        }
        return true
    }

    private fun matchesStringCriterion(actual: String, criterion: Any?, allowWildcard: Boolean): Boolean =
        when (criterion) {
            null -> false
            is String -> (allowWildcard && criterion == "*") || actual == criterion
            is Regex -> criterion.matches(actual)
            is Function1<*, *> -> {
                @Suppress("UNCHECKED_CAST")
                val fn = criterion as (String) -> Boolean
                fn(actual)
            }
            else -> false
        }

    private fun matchesNullableStringCriterion(actual: String?, criterion: Any?): Boolean =
        when (criterion) {
            null -> actual == null
            is String -> actual == criterion
            is Regex -> actual != null && criterion.matches(actual)
            is Function1<*, *> -> {
                @Suppress("UNCHECKED_CAST")
                val fn = criterion as (String?) -> Boolean
                fn(actual)
            }
            else -> false
        }

    private fun matchesTypeCriterion(actual: DomNodeType, criterion: Any?): Boolean =
        when (criterion) {
            is DomNodeType -> actual == criterion
            is String -> actual.name.equals(criterion, ignoreCase = true)
            is Function1<*, *> -> {
                @Suppress("UNCHECKED_CAST")
                val fn = criterion as (DomNodeType) -> Boolean
                fn(actual)
            }
            else -> false
        }

    private fun matchesContainsCriterion(actual: String, criterion: Any?): Boolean =
        when (criterion) {
            is String -> actual.contains(criterion)
            is Regex -> criterion.containsMatchIn(actual)
            is Function1<*, *> -> {
                @Suppress("UNCHECKED_CAST")
                val fn = criterion as (String) -> Boolean
                fn(actual)
            }
            else -> false
        }

    private fun appendTextContent(node: DomNode, sb: StringBuilder) {
        when (node) {
            is DomText -> sb.append(node.data)
            is DomDocument, is DomElement, is DomCdata -> {
                for (child in node.childNodes) {
                    appendTextContent(child, sb)
                }
            }
            else -> Unit
        }
    }

    private fun appendInnerText(node: DomNode, sb: StringBuilder) {
        when {
            node is DomText -> sb.append(node.data)
            node is DomDocument || node is DomCdata -> {
                for (child in node.childNodes) {
                    appendInnerText(child, sb)
                }
            }
            node is DomElement && node.type == DomNodeType.TAG -> {
                for (child in node.childNodes) {
                    appendInnerText(child, sb)
                }
            }
        }
    }

    private fun appendOuterHtml(node: DomNode, xmlMode: Boolean, sb: StringBuilder) {
        when (node) {
            is DomDocument -> {
                for (child in node.children) {
                    appendOuterHtml(child, xmlMode, sb)
                }
            }
            is DomText -> {
                val parent = node.parent
                val rawParent = parent is DomCdata ||
                    (!xmlMode && parent is DomElement && parent.name.lowercase() in RAW_TEXT_TAGS)
                sb.append(if (rawParent) node.data else HtmlEntityDecoder.escapeText(node.data))
            }
            is DomComment -> {
                sb.append("<!--").append(node.data).append("-->")
            }
            is DomProcessingInstruction -> {
                sb.append('<').append(node.data).append('>')
            }
            is DomCdata -> {
                sb.append("<![CDATA[")
                for (child in node.children) {
                    appendOuterHtml(child, xmlMode, sb)
                }
                sb.append("]]>")
            }
            is DomElement -> {
                sb.append('<').append(node.name)
                for ((k, v) in node.attribs) {
                    sb.append(' ').append(k).append("=\"").append(HtmlEntityDecoder.escapeAttribute(v)).append('"')
                }
                if (xmlMode && node.children.isEmpty()) {
                    sb.append("/>")
                } else if (!xmlMode && node.name.lowercase() in HtmlParser.VOID_ELEMENTS && node.children.isEmpty()) {
                    sb.append('>')
                } else {
                    sb.append('>')
                    for (child in node.children) {
                        appendOuterHtml(child, xmlMode, sb)
                    }
                    sb.append("</").append(node.name).append('>')
                }
            }
        }
    }
}
