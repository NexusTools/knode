package com.nexustools.knode.htmlparser

/**
 * WHATWG HTML5 tree builder handling insertion modes, fragment parsing contexts,
 * implied table/head/body elements, foster parenting, active formatting element
 * reconstruction, the Adoption Agency Algorithm, and SVG/MathML foreign integration points.
 */
internal class Html5TreeBuilder(
    private val root: DomNode,
    private val options: HtmlParserOptions,
    private val isFragment: Boolean = false,
    private val fragmentContextTag: String? = null,
    private val fragmentContextNamespace: String? = null
) {
    internal enum class Mode {
        BEFORE_HEAD,
        IN_HEAD,
        AFTER_HEAD,
        IN_BODY,
        IN_TABLE,
        IN_CAPTION,
        IN_COLUMN_GROUP,
        IN_TABLE_BODY,
        IN_ROW,
        IN_CELL,
        IN_SELECT,
        IN_TEMPLATE
    }

    private data class OpenEntry(
        val node: DomNode,
        val lowerTag: String,
        val namespace: String,
        val attribs: Map<String, String> = emptyMap()
    )

    private sealed interface FormattingEntry {
        data class Element(
            val element: DomElement,
            val lowerTag: String,
            val attribs: Map<String, String>
        ) : FormattingEntry

        data object Marker : FormattingEntry
    }

    private val openElements = mutableListOf<OpenEntry>()
    private val activeFormatting = mutableListOf<FormattingEntry>()
    private val templateModes = mutableListOf<Mode>()
    private var insertionMode: Mode = Mode.IN_BODY
    private var formElement: DomElement? = null
    private var headElement: DomElement? = null
    private var fosterParenting: Boolean = false
    private val pendingTableText = StringBuilder()
    private var pendingTableTextStart: Int? = null
    private var pendingTableTextEnd: Int? = null
    private var activeCommentNode: DomComment? = null
    private var parser: HtmlParser? = null

    init {
        resetState()
    }

    fun bindParser(parser: HtmlParser?) {
        this.parser = parser
        if (parser != null && isFragment) {
            configureFragmentTokenizer(parser)
        }
        syncTokenizerForeignMode()
    }

    fun resetState() {
        openElements.clear()
        activeFormatting.clear()
        templateModes.clear()
        formElement = null
        headElement = null
        fosterParenting = false
        pendingTableText.clear()
        pendingTableTextStart = null
        pendingTableTextEnd = null
        activeCommentNode = null

        val rootTag = if (isFragment) "#fragment" else "#document"
        openElements.add(OpenEntry(root, rootTag, HTML_NAMESPACE))
        insertionMode = if (isFragment) {
            initialFragmentMode(fragmentContextTag?.lowercase(), fragmentContextNamespace)
        } else {
            Mode.IN_BODY
        }
        if (insertionMode == Mode.IN_TEMPLATE) {
            templateModes.add(Mode.IN_TEMPLATE)
        }
        parser?.let { p ->
            if (isFragment) configureFragmentTokenizer(p)
            syncTokenizerForeignMode()
        }
    }

    private fun configureFragmentTokenizer(p: HtmlParser) {
        val ctx = fragmentContextTag?.lowercase() ?: return
        if (isFragmentContextForeign(ctx, fragmentContextNamespace)) {
            p.setForeignModeFromTreeBuilder(true)
            return
        }
        when (ctx) {
            "title", "textarea" -> p.enterRcdataFromTreeBuilder(ctx)
            "style", "script", "xmp", "iframe", "noembed", "noframes" -> p.enterRawTextFromTreeBuilder(ctx)
        }
    }

    private fun initialFragmentMode(ctxLower: String?, ctxNs: String?): Mode {
        if (ctxLower == null) return Mode.IN_BODY
        if (isFragmentContextForeign(ctxLower, ctxNs)) return Mode.IN_BODY
        return when (ctxLower) {
            "html" -> Mode.BEFORE_HEAD
            "head" -> Mode.IN_HEAD
            "table" -> Mode.IN_TABLE
            "caption" -> Mode.IN_CAPTION
            "colgroup" -> Mode.IN_COLUMN_GROUP
            "tbody", "thead", "tfoot" -> Mode.IN_TABLE_BODY
            "tr" -> Mode.IN_ROW
            "td", "th" -> Mode.IN_CELL
            "select" -> Mode.IN_SELECT
            "template" -> Mode.IN_TEMPLATE
            else -> Mode.IN_BODY
        }
    }

    private fun isFragmentContextForeign(ctxLower: String, ctxNs: String?): Boolean = when (ctxNs) {
        SVG_NAMESPACE -> ctxLower !in SVG_HTML_INTEGRATION_POINTS
        MATHML_NAMESPACE -> ctxLower !in MATHML_TEXT_INTEGRATION_POINTS && ctxLower != "annotation-xml"
        else -> false
    }

    fun onOpenTag(name: String, attribs: Map<String, String>) {
        flushPendingTableText()
        activeCommentNode = null
        val lower = name.lowercase()
        processStartTag(name, lower, attribs)
        syncTokenizerForeignMode()
    }

    fun onCloseTag(name: String, isImplied: Boolean) {
        flushPendingTableText()
        activeCommentNode = null
        val lower = name.lowercase()
        if (isImplied && lower in HtmlParser.VOID_ELEMENTS) {
            return
        }
        processEndTag(name, lower)
        syncTokenizerForeignMode()
    }

    fun onText(data: String) {
        if (data.isEmpty()) return
        activeCommentNode = null
        val current = openElements.last()
        if (current.node is DomCdata) {
            appendOrMergeText(current.node, null, data, parser?.startIndex, parser?.endIndex)
            return
        }
        if (isEntryForeign(current)) {
            appendOrMergeText(current.node, null, data, parser?.startIndex, parser?.endIndex)
            return
        }
        if (insertionMode in TABLE_CHARACTER_MODES && current.lowerTag in TABLE_CHARACTER_TAGS) {
            if (pendingTableText.isEmpty()) {
                pendingTableTextStart = parser?.startIndex
            }
            pendingTableText.append(data)
            pendingTableTextEnd = parser?.endIndex
            return
        }
        processTextInMode(data, parser?.startIndex, parser?.endIndex)
    }

    fun onComment(data: String) {
        flushPendingTableText()
        val current = openElements.last()
        val existing = activeCommentNode
        if (existing != null && existing.parent === current.node) {
            existing.data += data
            return
        }
        val comment = DomComment(data)
        if (options.withStartIndices) {
            comment.startIndex = parser?.startIndex
        }
        DomUtils.appendChild(current.node, comment)
        activeCommentNode = comment
    }

    fun onCommentEnd() {
        val comment = activeCommentNode
        if (comment != null && options.withEndIndices) {
            comment.endIndex = parser?.endIndex
        }
        activeCommentNode = null
    }

    fun onCdataStart() {
        flushPendingTableText()
        activeCommentNode = null
        val current = openElements.last()
        val cdata = DomCdata()
        if (options.withStartIndices) {
            cdata.startIndex = parser?.startIndex
        }
        DomUtils.appendChild(current.node, cdata)
        openElements.add(OpenEntry(cdata, "#cdata", current.namespace))
    }

    fun onCdataEnd() {
        val top = openElements.lastOrNull()
        if (top != null && top.node is DomCdata) {
            openElements.removeAt(openElements.lastIndex)
            if (options.withEndIndices) {
                top.node.endIndex = parser?.endIndex
            }
        }
    }

    fun onProcessingInstruction(name: String, data: String) {
        flushPendingTableText()
        activeCommentNode = null
        val node = DomProcessingInstruction(name, data)
        if (options.withStartIndices) {
            node.startIndex = parser?.startIndex
        }
        if (options.withEndIndices) {
            node.endIndex = parser?.endIndex
        }
        DomUtils.appendChild(openElements.last().node, node)
    }

    fun onEnd() {
        flushPendingTableText()
        activeCommentNode = null
        if (isFragment && fragmentContextTag.equals("html", ignoreCase = true) &&
            (fragmentContextNamespace == null || fragmentContextNamespace == HTML_NAMESPACE)
        ) {
            if (insertionMode == Mode.BEFORE_HEAD) {
                insertHtmlElement("head", emptyMap(), push = true, ns = HTML_NAMESPACE)
                headElement = openElements.last().node as DomElement
                insertionMode = Mode.IN_HEAD
            }
            if (insertionMode == Mode.IN_HEAD) {
                if (openElements.last().lowerTag == "head") {
                    popOpenElement(updateEndIndex = false)
                }
                insertionMode = Mode.AFTER_HEAD
            }
            if (insertionMode == Mode.AFTER_HEAD) {
                insertHtmlElement("body", emptyMap(), push = true, ns = HTML_NAMESPACE)
                insertionMode = Mode.IN_BODY
            }
        }
        while (openElements.size > 1) {
            popOpenElement(updateEndIndex = true)
        }
    }

    private fun flushPendingTableText() {
        if (pendingTableText.isEmpty()) return
        val text = pendingTableText.toString()
        val startIdx = pendingTableTextStart
        val endIdx = pendingTableTextEnd
        pendingTableText.clear()
        pendingTableTextStart = null
        pendingTableTextEnd = null

        if (text.all(::isAsciiWhitespace)) {
            appendOrMergeText(openElements.last().node, null, text, startIdx, endIdx)
        } else {
            val prevFoster = fosterParenting
            fosterParenting = true
            reconstructActiveFormattingElements()
            insertTextAtAdjustedLocation(text, startIdx, endIdx)
            fosterParenting = prevFoster
        }
    }

    private fun processTextInMode(data: String, startIdx: Int?, endIdx: Int?) {
        when (insertionMode) {
            Mode.BEFORE_HEAD -> {
                val nonWs = data.dropWhile(::isAsciiWhitespace)
                if (nonWs.isEmpty()) return
                val head = insertHtmlElement("head", emptyMap(), push = true, ns = HTML_NAMESPACE)
                headElement = head
                insertionMode = Mode.IN_HEAD
                processTextInMode(nonWs, startIdx, endIdx)
            }
            Mode.IN_HEAD -> {
                if (openElements.last().lowerTag != "head") {
                    appendOrMergeText(openElements.last().node, null, data, startIdx, endIdx)
                    return
                }
                val leadingWsLen = countLeadingWhitespace(data)
                if (leadingWsLen > 0) {
                    appendOrMergeText(openElements.last().node, null, data.substring(0, leadingWsLen), startIdx, endIdx)
                }
                if (leadingWsLen < data.length) {
                    popOpenElement(updateEndIndex = false)
                    insertionMode = Mode.AFTER_HEAD
                    processTextInMode(data.substring(leadingWsLen), startIdx, endIdx)
                }
            }
            Mode.AFTER_HEAD -> {
                if (openElements.last().lowerTag in HEAD_RAW_OR_RCDATA_CLOSE_TAGS) {
                    appendOrMergeText(openElements.last().node, null, data, startIdx, endIdx)
                    return
                }
                val leadingWsLen = countLeadingWhitespace(data)
                if (leadingWsLen > 0) {
                    appendOrMergeText(openElements.last().node, null, data.substring(0, leadingWsLen), startIdx, endIdx)
                }
                if (leadingWsLen < data.length) {
                    insertHtmlElement("body", emptyMap(), push = true, ns = HTML_NAMESPACE)
                    insertionMode = Mode.IN_BODY
                    reconstructActiveFormattingElements()
                    insertTextAtAdjustedLocation(data.substring(leadingWsLen), startIdx, endIdx)
                }
            }
            Mode.IN_SELECT -> {
                appendOrMergeText(openElements.last().node, null, data, startIdx, endIdx)
            }
            Mode.IN_COLUMN_GROUP -> {
                val leadingWsLen = countLeadingWhitespace(data)
                if (leadingWsLen > 0) {
                    appendOrMergeText(openElements.last().node, null, data.substring(0, leadingWsLen), startIdx, endIdx)
                }
                if (leadingWsLen < data.length) {
                    if (openElements.last().lowerTag == "colgroup") {
                        popOpenElement(updateEndIndex = false)
                        insertionMode = Mode.IN_TABLE
                        val prevFoster = fosterParenting
                        fosterParenting = true
                        reconstructActiveFormattingElements()
                        insertTextAtAdjustedLocation(data.substring(leadingWsLen), startIdx, endIdx)
                        fosterParenting = prevFoster
                    }
                }
            }
            else -> {
                reconstructActiveFormattingElements()
                insertTextAtAdjustedLocation(data, startIdx, endIdx)
            }
        }
    }

    private fun isRootForeignFragmentContext(): Boolean {
        if (!isFragment) return false
        val ctxLower = fragmentContextTag?.lowercase() ?: return false
        return isFragmentContextForeign(ctxLower, fragmentContextNamespace)
    }

    private fun processStartTag(rawName: String, lower: String, attribs: Map<String, String>) {
        val current = openElements.last()
        val atForeignRoot = openElements.size == 1 && isRootForeignFragmentContext()
        val isForeignNow = isEntryForeign(current) || atForeignRoot
        if (isForeignNow) {
            val isFontBreakout = lower == "font" && attribs.keys.any {
                it.equals("color", ignoreCase = true) ||
                    it.equals("face", ignoreCase = true) ||
                    it.equals("size", ignoreCase = true)
            }
            if (lower in FOREIGN_BREAKOUT_TAGS || isFontBreakout) {
                if (openElements.size > 1) {
                    while (openElements.size > 1 && isEntryForeign(openElements.last())) {
                        popOpenElement(updateEndIndex = false)
                    }
                    if (!isRootForeignFragmentContext()) {
                        processStartTag(rawName, lower, attribs)
                        return
                    }
                }
                // Breakout inside foreign fragment root inserts into HTML mode
            } else {
                val foreignNs = if (atForeignRoot) {
                    fragmentContextNamespace ?: current.namespace
                } else {
                    current.namespace
                }
                insertElementWithNamespace(rawName, lower, attribs, foreignNs, push = true)
                return
            }
        }

        when (insertionMode) {
            Mode.BEFORE_HEAD -> processStartTagBeforeHead(rawName, lower, attribs)
            Mode.IN_HEAD -> processStartTagInHead(rawName, lower, attribs)
            Mode.AFTER_HEAD -> processStartTagAfterHead(rawName, lower, attribs)
            Mode.IN_BODY, Mode.IN_CAPTION, Mode.IN_CELL -> processStartTagInBody(rawName, lower, attribs)
            Mode.IN_TABLE -> processStartTagInTable(rawName, lower, attribs)
            Mode.IN_COLUMN_GROUP -> processStartTagInColumnGroup(rawName, lower, attribs)
            Mode.IN_TABLE_BODY -> processStartTagInTableBody(rawName, lower, attribs)
            Mode.IN_ROW -> processStartTagInRow(rawName, lower, attribs)
            Mode.IN_SELECT -> processStartTagInSelect(rawName, lower, attribs)
            Mode.IN_TEMPLATE -> processStartTagInTemplate(rawName, lower, attribs)
        }
    }

    private fun processStartTagBeforeHead(rawName: String, lower: String, attribs: Map<String, String>) {
        when (lower) {
            "html" -> {
                if (!isFragment && openElements.size == 1) {
                    insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                }
            }
            "head" -> {
                headElement = insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                insertionMode = Mode.IN_HEAD
            }
            else -> {
                headElement = insertHtmlElement("head", emptyMap(), push = true, ns = HTML_NAMESPACE)
                insertionMode = Mode.IN_HEAD
                processStartTagInHead(rawName, lower, attribs)
            }
        }
    }

    private fun processStartTagInHead(rawName: String, lower: String, attribs: Map<String, String>) {
        when (lower) {
            "html" -> Unit
            "base", "basefont", "bgsound", "link", "meta" -> {
                insertHtmlElement(rawName, attribs, push = false, ns = HTML_NAMESPACE)
            }
            "title", "style", "script", "noscript", "noframes", "noembed" -> {
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
            }
            "template" -> {
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                activeFormatting.add(FormattingEntry.Marker)
                templateModes.add(Mode.IN_TEMPLATE)
                insertionMode = Mode.IN_TEMPLATE
            }
            "head" -> Unit
            else -> {
                while (openElements.size > 1) {
                    val topTag = openElements.last().lowerTag
                    if (topTag == "html" || topTag == "template") break
                    popOpenElement(updateEndIndex = false)
                    if (topTag == "head") break
                }
                insertionMode = Mode.AFTER_HEAD
                processStartTagAfterHead(rawName, lower, attribs)
            }
        }
    }

    private fun processStartTagAfterHead(rawName: String, lower: String, attribs: Map<String, String>) {
        when (lower) {
            "html" -> Unit
            "body" -> {
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                insertionMode = Mode.IN_BODY
            }
            "frameset" -> {
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
            }
            "base", "basefont", "bgsound", "link", "meta", "noframes", "script", "style", "template", "title" -> {
                val headTarget = headElement
                if (headTarget != null) {
                    val push = lower !in HtmlParser.VOID_ELEMENTS
                    val el = DomElement(resolvedTagName(rawName, lower), LinkedHashMap(attribs))
                    if (options.withStartIndices) el.startIndex = parser?.startIndex
                    DomUtils.appendChild(headTarget, el)
                    if (push) {
                        openElements.add(OpenEntry(el, lower, HTML_NAMESPACE, attribs))
                        if (lower == "template") {
                            activeFormatting.add(FormattingEntry.Marker)
                            templateModes.add(Mode.IN_TEMPLATE)
                            insertionMode = Mode.IN_TEMPLATE
                        }
                    }
                } else {
                    processStartTagInHead(rawName, lower, attribs)
                }
            }
            "head" -> Unit
            else -> {
                insertHtmlElement("body", emptyMap(), push = true, ns = HTML_NAMESPACE)
                insertionMode = Mode.IN_BODY
                processStartTagInBody(rawName, lower, attribs)
            }
        }
    }

    private fun processStartTagInBody(rawName: String, lower: String, attribs: Map<String, String>) {
        if (insertionMode == Mode.IN_CAPTION && lower in CAPTION_TERMINATORS) {
            if (hasTagInTableScope("caption")) {
                generateImpliedEndTags()
                popUntilTag("caption", updateEndIndex = false)
                clearActiveFormattingToLastMarker()
                insertionMode = Mode.IN_TABLE
                processStartTagInTable(rawName, lower, attribs)
                return
            }
        }
        if (insertionMode == Mode.IN_CELL && lower in CELL_TERMINATORS) {
            if (closeCurrentCellIfInScope()) {
                processStartTag(rawName, lower, attribs)
                return
            }
        }

        when (lower) {
            "html" -> {
                val existingHtml = openElements.firstOrNull { it.lowerTag == "html" }?.node as? DomElement
                if (existingHtml != null) {
                    mergeMissingAttributes(existingHtml, attribs)
                } else if (!isFragment && openElements.size == 1) {
                    insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                }
            }
            "head" -> {
                if (!isFragment && openElements.size == 1 && headElement == null) {
                    headElement = insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                    insertionMode = Mode.IN_HEAD
                }
            }
            "body" -> {
                val existingBody = openElements.firstOrNull { it.lowerTag == "body" }?.node as? DomElement
                if (existingBody != null) {
                    mergeMissingAttributes(existingBody, attribs)
                } else {
                    insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                }
            }
            "base", "basefont", "bgsound", "link", "meta", "noframes", "script", "style", "title" -> {
                val push = lower !in HtmlParser.VOID_ELEMENTS
                insertHtmlElement(rawName, attribs, push = push, ns = HTML_NAMESPACE)
            }
            "template" -> {
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                activeFormatting.add(FormattingEntry.Marker)
                templateModes.add(Mode.IN_TEMPLATE)
                insertionMode = Mode.IN_TEMPLATE
            }
            in P_CLOSING_BLOCKS -> {
                if (hasTagInButtonScope("p")) {
                    closePElement()
                }
                reconstructActiveFormattingElements()
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
            }
            "h1", "h2", "h3", "h4", "h5", "h6" -> {
                if (hasTagInButtonScope("p")) {
                    closePElement()
                }
                if (openElements.last().lowerTag in HEADING_TAGS) {
                    popOpenElement(updateEndIndex = false)
                }
                reconstructActiveFormattingElements()
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
            }
            "form" -> {
                val hasTemplate = openElements.any { it.lowerTag == "template" }
                if (formElement != null && !hasTemplate) return
                if (hasTagInButtonScope("p")) {
                    closePElement()
                }
                reconstructActiveFormattingElements()
                val formEl = insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                if (!hasTemplate) {
                    formElement = formEl
                }
            }
            "li" -> {
                for (i in openElements.lastIndex downTo 1) {
                    val entry = openElements[i]
                    if (entry.lowerTag == "li") {
                        generateImpliedEndTags("li")
                        popUntilTag("li", updateEndIndex = false)
                        break
                    }
                    if (isSpecialTag(entry.lowerTag) && entry.lowerTag !in LI_SEARCH_PASSTHROUGH) {
                        break
                    }
                }
                if (hasTagInButtonScope("p")) {
                    closePElement()
                }
                reconstructActiveFormattingElements()
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
            }
            "dt", "dd" -> {
                for (i in openElements.lastIndex downTo 1) {
                    val entry = openElements[i]
                    if (entry.lowerTag == "dt" || entry.lowerTag == "dd") {
                        generateImpliedEndTags(entry.lowerTag)
                        popUntilTag(entry.lowerTag, updateEndIndex = false)
                        break
                    }
                    if (isSpecialTag(entry.lowerTag) && entry.lowerTag !in LI_SEARCH_PASSTHROUGH) {
                        break
                    }
                }
                if (hasTagInButtonScope("p")) {
                    closePElement()
                }
                reconstructActiveFormattingElements()
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
            }
            "rb", "rtc" -> {
                if (hasTagInScope("ruby")) generateImpliedEndTags()
                reconstructActiveFormattingElements()
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
            }
            "rt", "rp" -> {
                if (hasTagInScope("ruby")) generateImpliedEndTags("rtc")
                reconstructActiveFormattingElements()
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
            }
            "a" -> {
                val existingA = findActiveFormattingAfterMarker("a")
                if (existingA != null) {
                    runAdoptionAgency("a")
                    activeFormatting.removeAll { it is FormattingEntry.Element && it.element === existingA.element }
                    openElements.removeAll { it.node === existingA.element }
                }
                reconstructActiveFormattingElements()
                val el = insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                pushActiveFormatting(el, lower, attribs)
            }
            in SIMPLE_FORMATTING_TAGS -> {
                reconstructActiveFormattingElements()
                val el = insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                pushActiveFormatting(el, lower, attribs)
            }
            "nobr" -> {
                reconstructActiveFormattingElements()
                if (hasTagInScope("nobr")) {
                    runAdoptionAgency("nobr")
                    reconstructActiveFormattingElements()
                }
                val el = insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                pushActiveFormatting(el, lower, attribs)
            }
            "applet", "marquee", "object" -> {
                reconstructActiveFormattingElements()
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                activeFormatting.add(FormattingEntry.Marker)
            }
            "button" -> {
                if (hasTagInScope("button")) {
                    generateImpliedEndTags()
                    popUntilTag("button", updateEndIndex = false)
                }
                reconstructActiveFormattingElements()
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
            }
            "table" -> {
                if (hasTagInButtonScope("p")) {
                    closePElement()
                }
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                insertionMode = Mode.IN_TABLE
            }
            "hr" -> {
                if (hasTagInButtonScope("p")) {
                    closePElement()
                }
                reconstructActiveFormattingElements()
                insertHtmlElement(rawName, attribs, push = false, ns = HTML_NAMESPACE)
            }
            "area", "br", "embed", "img", "input", "keygen", "param", "source", "track", "wbr" -> {
                reconstructActiveFormattingElements()
                insertHtmlElement(rawName, attribs, push = false, ns = HTML_NAMESPACE)
            }
            "option" -> {
                if (openElements.last().lowerTag == "option") {
                    popOpenElement(updateEndIndex = false)
                }
                reconstructActiveFormattingElements()
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
            }
            "optgroup" -> {
                if (openElements.last().lowerTag == "option") {
                    popOpenElement(updateEndIndex = false)
                }
                if (openElements.last().lowerTag == "optgroup") {
                    popOpenElement(updateEndIndex = false)
                }
                reconstructActiveFormattingElements()
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
            }
            "select" -> {
                reconstructActiveFormattingElements()
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                insertionMode = Mode.IN_SELECT
            }
            "col", "frame" -> {
                val currentLower = openElements.last().lowerTag
                if (currentLower != "#document" && currentLower != "html" && currentLower != "body" && currentLower != "head") {
                    insertHtmlElement(rawName, attribs, push = false, ns = HTML_NAMESPACE)
                }
            }
            "caption", "colgroup", "frameset", "tbody", "td", "tfoot", "th", "thead", "tr" -> Unit
            "svg" -> {
                reconstructActiveFormattingElements()
                insertHtmlElement(rawName, attribs, push = true, ns = SVG_NAMESPACE)
            }
            "math" -> {
                reconstructActiveFormattingElements()
                insertHtmlElement(rawName, attribs, push = true, ns = MATHML_NAMESPACE)
            }
            else -> {
                reconstructActiveFormattingElements()
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
            }
        }
    }

    private fun processStartTagInTable(rawName: String, lower: String, attribs: Map<String, String>) {
        when (lower) {
            "caption" -> {
                clearStackToTableContext()
                activeFormatting.add(FormattingEntry.Marker)
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                insertionMode = Mode.IN_CAPTION
            }
            "colgroup" -> {
                clearStackToTableContext()
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                insertionMode = Mode.IN_COLUMN_GROUP
            }
            "col" -> {
                clearStackToTableContext()
                insertHtmlElement("colgroup", emptyMap(), push = true, ns = HTML_NAMESPACE)
                insertionMode = Mode.IN_COLUMN_GROUP
                processStartTagInColumnGroup(rawName, lower, attribs)
            }
            "tbody", "tfoot", "thead" -> {
                clearStackToTableContext()
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                insertionMode = Mode.IN_TABLE_BODY
            }
            "td", "th", "tr" -> {
                clearStackToTableContext()
                insertHtmlElement("tbody", emptyMap(), push = true, ns = HTML_NAMESPACE)
                insertionMode = Mode.IN_TABLE_BODY
                processStartTagInTableBody(rawName, lower, attribs)
            }
            "table" -> {
                if (hasTagInTableScope("table")) {
                    popUntilTag("table", updateEndIndex = false)
                    resetInsertionMode()
                    processStartTag(rawName, lower, attribs)
                } else if (isFragment) {
                    val prevFoster = fosterParenting
                    fosterParenting = true
                    processStartTagInBody(rawName, lower, attribs)
                    fosterParenting = prevFoster
                }
            }
            "style", "script" -> {
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
            }
            "template" -> {
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                activeFormatting.add(FormattingEntry.Marker)
                templateModes.add(Mode.IN_TEMPLATE)
                insertionMode = Mode.IN_TEMPLATE
            }
            "input" -> {
                val typeVal = attribs.entries.firstOrNull { it.key.equals("type", ignoreCase = true) }?.value
                if (typeVal != null && typeVal.equals("hidden", ignoreCase = true)) {
                    insertHtmlElement(rawName, attribs, push = false, ns = HTML_NAMESPACE)
                } else {
                    val prevFoster = fosterParenting
                    fosterParenting = true
                    processStartTagInBody(rawName, lower, attribs)
                    fosterParenting = prevFoster
                }
            }
            "form" -> {
                val hasTemplate = openElements.any { it.lowerTag == "template" }
                if (formElement != null || hasTemplate) return
                // WHATWG §13.2.6.4.9: <form> in table inserts directly and immediately pops off open stack
                val formEl = insertHtmlElement(rawName, attribs, push = false, ns = HTML_NAMESPACE)
                formElement = formEl
            }
            else -> {
                val prevFoster = fosterParenting
                fosterParenting = true
                processStartTagInBody(rawName, lower, attribs)
                fosterParenting = prevFoster
            }
        }
    }

    private fun processStartTagInColumnGroup(rawName: String, lower: String, attribs: Map<String, String>) {
        when (lower) {
            "html" -> Unit
            "col" -> insertHtmlElement(rawName, attribs, push = false, ns = HTML_NAMESPACE)
            "template" -> {
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                activeFormatting.add(FormattingEntry.Marker)
                templateModes.add(Mode.IN_TEMPLATE)
                insertionMode = Mode.IN_TEMPLATE
            }
            else -> {
                if (openElements.last().lowerTag == "colgroup") {
                    popOpenElement(updateEndIndex = false)
                    insertionMode = Mode.IN_TABLE
                    processStartTagInTable(rawName, lower, attribs)
                }
            }
        }
    }

    private fun processStartTagInTableBody(rawName: String, lower: String, attribs: Map<String, String>) {
        when (lower) {
            "tr" -> {
                clearStackToTableBodyContext()
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                insertionMode = Mode.IN_ROW
            }
            "th", "td" -> {
                clearStackToTableBodyContext()
                insertHtmlElement("tr", emptyMap(), push = true, ns = HTML_NAMESPACE)
                insertionMode = Mode.IN_ROW
                processStartTagInRow(rawName, lower, attribs)
            }
            "caption", "col", "colgroup", "tbody", "tfoot", "thead" -> {
                if (hasAnyTagInTableScope(TABLE_SECTION_TAGS)) {
                    clearStackToTableBodyContext()
                    popOpenElement(updateEndIndex = false)
                    insertionMode = Mode.IN_TABLE
                    processStartTagInTable(rawName, lower, attribs)
                }
            }
            else -> processStartTagInTable(rawName, lower, attribs)
        }
    }

    private fun processStartTagInRow(rawName: String, lower: String, attribs: Map<String, String>) {
        when (lower) {
            "th", "td" -> {
                clearStackToTableRowContext()
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
                insertionMode = Mode.IN_CELL
                activeFormatting.add(FormattingEntry.Marker)
            }
            "caption", "col", "colgroup", "tbody", "tfoot", "thead", "tr" -> {
                if (hasTagInTableScope("tr")) {
                    clearStackToTableRowContext()
                    popOpenElement(updateEndIndex = false)
                    insertionMode = Mode.IN_TABLE_BODY
                    processStartTagInTableBody(rawName, lower, attribs)
                }
            }
            else -> processStartTagInTable(rawName, lower, attribs)
        }
    }

    private fun processStartTagInSelect(rawName: String, lower: String, attribs: Map<String, String>) {
        when (lower) {
            "option" -> {
                if (openElements.last().lowerTag == "option") {
                    popOpenElement(updateEndIndex = false)
                }
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
            }
            "optgroup" -> {
                if (openElements.last().lowerTag == "option") {
                    popOpenElement(updateEndIndex = false)
                }
                if (openElements.last().lowerTag == "optgroup") {
                    popOpenElement(updateEndIndex = false)
                }
                insertHtmlElement(rawName, attribs, push = true, ns = HTML_NAMESPACE)
            }
            "select" -> {
                if (hasTagInSelectScope("select")) {
                    popUntilTag("select", updateEndIndex = false)
                    resetInsertionMode()
                }
            }
            "input", "keygen", "textarea" -> {
                if (hasTagInSelectScope("select")) {
                    popUntilTag("select", updateEndIndex = false)
                    resetInsertionMode()
                    processStartTag(rawName, lower, attribs)
                }
            }
            "script", "template" -> processStartTagInHead(rawName, lower, attribs)
        }
    }

    private fun processStartTagInTemplate(rawName: String, lower: String, attribs: Map<String, String>) {
        when (lower) {
            "base", "basefont", "bgsound", "link", "meta", "noframes", "script", "style", "template", "title" -> {
                processStartTagInHead(rawName, lower, attribs)
            }
            "caption", "colgroup", "tbody", "tfoot", "thead" -> {
                replaceTopTemplateMode(Mode.IN_TABLE)
                insertionMode = Mode.IN_TABLE
                processStartTagInTable(rawName, lower, attribs)
            }
            "col" -> {
                replaceTopTemplateMode(Mode.IN_COLUMN_GROUP)
                insertionMode = Mode.IN_COLUMN_GROUP
                processStartTagInColumnGroup(rawName, lower, attribs)
            }
            "tr" -> {
                replaceTopTemplateMode(Mode.IN_TABLE_BODY)
                insertionMode = Mode.IN_TABLE_BODY
                processStartTagInTableBody(rawName, lower, attribs)
            }
            "td", "th" -> {
                replaceTopTemplateMode(Mode.IN_ROW)
                insertionMode = Mode.IN_ROW
                processStartTagInRow(rawName, lower, attribs)
            }
            else -> {
                replaceTopTemplateMode(Mode.IN_BODY)
                insertionMode = Mode.IN_BODY
                processStartTagInBody(rawName, lower, attribs)
            }
        }
    }

    private fun processEndTag(rawName: String, lower: String) {
        val current = openElements.last()
        if (isEntryForeign(current)) {
            if (!current.lowerTag.equals(lower, ignoreCase = true)) {
                var i = openElements.lastIndex
                while (i > 0) {
                    val entry = openElements[i]
                    if (entry.lowerTag == lower) {
                        popOpenElementsDownTo(i, updateEndIndex = true)
                        return
                    }
                    if (!isEntryForeign(entry)) {
                        break
                    }
                    i--
                }
                if (i > 0 && !isEntryForeign(openElements[i])) {
                    processEndTagInMode(rawName, lower)
                }
                return
            }
            popOpenElement(updateEndIndex = true)
            return
        }
        processEndTagInMode(rawName, lower)
    }

    private fun processEndTagInMode(rawName: String, lower: String) {
        when (insertionMode) {
            Mode.BEFORE_HEAD -> {
                if (lower in HEAD_AFTER_CLOSE_FALLTHROUGH) {
                    headElement = insertHtmlElement("head", emptyMap(), push = true, ns = HTML_NAMESPACE)
                    insertionMode = Mode.IN_HEAD
                    processEndTagInHead(rawName, lower)
                }
            }
            Mode.IN_HEAD -> processEndTagInHead(rawName, lower)
            Mode.AFTER_HEAD -> {
                if (lower in HEAD_RAW_OR_RCDATA_CLOSE_TAGS && openElements.last().lowerTag == lower) {
                    popOpenElement(updateEndIndex = true)
                } else if (lower in HEAD_AFTER_CLOSE_FALLTHROUGH) {
                    insertHtmlElement("body", emptyMap(), push = true, ns = HTML_NAMESPACE)
                    insertionMode = Mode.IN_BODY
                    processEndTagInBody(rawName, lower)
                }
            }
            Mode.IN_BODY, Mode.IN_CAPTION, Mode.IN_CELL -> processEndTagInBody(rawName, lower)
            Mode.IN_TABLE -> processEndTagInTable(rawName, lower)
            Mode.IN_COLUMN_GROUP -> processEndTagInColumnGroup(rawName, lower)
            Mode.IN_TABLE_BODY -> processEndTagInTableBody(rawName, lower)
            Mode.IN_ROW -> processEndTagInRow(rawName, lower)
            Mode.IN_SELECT -> processEndTagInSelect(lower)
            Mode.IN_TEMPLATE -> {
                if (lower == "template") closeTemplateElement()
            }
        }
    }

    private fun processEndTagInHead(rawName: String, lower: String) {
        when (lower) {
            "head" -> {
                while (openElements.size > 1) {
                    val topTag = openElements.last().lowerTag
                    if (topTag == "html" || topTag == "template") break
                    val isHead = topTag == "head"
                    popOpenElement(updateEndIndex = isHead)
                    if (isHead) break
                }
                insertionMode = Mode.AFTER_HEAD
            }
            "title", "style", "script", "noscript", "noframes", "noembed" -> {
                if (openElements.last().lowerTag == lower) {
                    popOpenElement(updateEndIndex = true)
                }
            }
            "template" -> if (openElements.any { it.lowerTag == "template" }) closeTemplateElement()
            "body", "html", "br" -> {
                while (openElements.size > 1) {
                    val topTag = openElements.last().lowerTag
                    if (topTag == "html" || topTag == "template") break
                    popOpenElement(updateEndIndex = false)
                    if (topTag == "head") break
                }
                insertionMode = Mode.AFTER_HEAD
                processEndTagInMode(rawName, lower)
            }
        }
    }

    private fun processEndTagInBody(rawName: String, lower: String) {
        if (insertionMode == Mode.IN_CAPTION) {
            when (lower) {
                "caption" -> {
                    if (hasTagInTableScope("caption")) {
                        generateImpliedEndTags()
                        popUntilTag("caption", updateEndIndex = true)
                        clearActiveFormattingToLastMarker()
                        insertionMode = Mode.IN_TABLE
                    }
                    return
                }
                "table" -> {
                    if (hasTagInTableScope("caption")) {
                        generateImpliedEndTags()
                        popUntilTag("caption", updateEndIndex = false)
                        clearActiveFormattingToLastMarker()
                        insertionMode = Mode.IN_TABLE
                        processEndTagInTable(rawName, lower)
                    }
                    return
                }
                "body", "col", "colgroup", "html", "tbody", "td", "tfoot", "th", "thead", "tr" -> return
            }
        }
        if (insertionMode == Mode.IN_CELL) {
            when (lower) {
                "td", "th" -> {
                    if (hasTagInTableScope(lower)) {
                        generateImpliedEndTags()
                        popUntilTag(lower, updateEndIndex = true)
                        clearActiveFormattingToLastMarker()
                        insertionMode = Mode.IN_ROW
                    }
                    return
                }
                "table", "tbody", "tfoot", "thead", "tr" -> {
                    if (hasTagInTableScope(lower) && closeCurrentCellIfInScope()) {
                        processEndTagInMode(rawName, lower)
                    }
                    return
                }
                "body", "caption", "col", "colgroup", "html" -> return
            }
        }

        when (lower) {
            "template" -> closeTemplateElement()
            "body", "html" -> Unit
            "p" -> {
                if (!hasTagInButtonScope("p")) {
                    val emptyP = insertHtmlElement("p", emptyMap(), push = false, ns = HTML_NAMESPACE)
                    if (options.withEndIndices) emptyP.endIndex = parser?.endIndex
                } else {
                    generateImpliedEndTags("p")
                    popUntilTag("p", updateEndIndex = true)
                }
            }
            "br" -> {
                reconstructActiveFormattingElements()
                val brEl = insertHtmlElement(rawName, emptyMap(), push = false, ns = HTML_NAMESPACE)
                if (options.withEndIndices) brEl.endIndex = parser?.endIndex
            }
            "form" -> {
                val hasTemplate = openElements.any { it.lowerTag == "template" }
                if (!hasTemplate) {
                    val node = formElement
                    formElement = null
                    if (node != null && hasElementInScope(node)) {
                        generateImpliedEndTags()
                        val idx = openElements.indexOfFirst { it.node === node }
                        if (idx > 0) {
                            if (options.withEndIndices && idx == openElements.lastIndex) {
                                node.endIndex = parser?.endIndex
                            }
                            openElements.removeAt(idx)
                        }
                    }
                } else if (hasTagInScope("form")) {
                    generateImpliedEndTags()
                    popUntilTag("form", updateEndIndex = true)
                }
            }
            "li" -> {
                if (hasTagInListItemScope("li")) {
                    generateImpliedEndTags("li")
                    popUntilTag("li", updateEndIndex = true)
                }
            }
            "dd", "dt" -> {
                if (hasTagInScope(lower)) {
                    generateImpliedEndTags(lower)
                    popUntilTag(lower, updateEndIndex = true)
                }
            }
            "h1", "h2", "h3", "h4", "h5", "h6" -> {
                if (hasAnyTagInScope(HEADING_TAGS)) {
                    generateImpliedEndTags()
                    popUntilAnyTag(HEADING_TAGS, updateEndIndex = true)
                }
            }
            "a", "b", "big", "code", "em", "font", "i", "nobr", "s", "small", "strike", "strong", "tt", "u" -> {
                runAdoptionAgency(lower)
            }
            "applet", "marquee", "object" -> {
                if (hasTagInScope(lower)) {
                    generateImpliedEndTags()
                    popUntilTag(lower, updateEndIndex = true)
                    clearActiveFormattingToLastMarker()
                }
            }
            in P_CLOSING_BLOCKS, "button" -> {
                if (hasTagInScope(lower)) {
                    generateImpliedEndTags()
                    popUntilTag(lower, updateEndIndex = true)
                }
            }
            else -> {
                for (i in openElements.lastIndex downTo 1) {
                    val entry = openElements[i]
                    if (entry.lowerTag == lower) {
                        generateImpliedEndTags(lower)
                        val matchIdx = openElements.indexOfLast { it.lowerTag == lower }
                        if (matchIdx > 0) {
                            popOpenElementsDownTo(matchIdx, updateEndIndex = true)
                        }
                        break
                    }
                    if (isSpecialTag(entry.lowerTag)) {
                        break
                    }
                }
            }
        }
    }

    private fun processEndTagInTable(rawName: String, lower: String) {
        when (lower) {
            "table" -> {
                if (hasTagInTableScope("table")) {
                    popUntilTag("table", updateEndIndex = true)
                    resetInsertionMode()
                }
            }
            "body", "caption", "col", "colgroup", "html", "tbody", "td", "tfoot", "th", "thead", "tr" -> Unit
            "template" -> closeTemplateElement()
            else -> {
                val prevFoster = fosterParenting
                fosterParenting = true
                processEndTagInBody(rawName, lower)
                fosterParenting = prevFoster
            }
        }
    }

    private fun processEndTagInColumnGroup(rawName: String, lower: String) {
        when (lower) {
            "colgroup" -> {
                if (openElements.last().lowerTag == "colgroup") {
                    popOpenElement(updateEndIndex = true)
                    insertionMode = Mode.IN_TABLE
                }
            }
            "col" -> Unit
            "template" -> closeTemplateElement()
            else -> {
                if (openElements.last().lowerTag == "colgroup") {
                    popOpenElement(updateEndIndex = false)
                    insertionMode = Mode.IN_TABLE
                    processEndTagInTable(rawName, lower)
                }
            }
        }
    }

    private fun processEndTagInTableBody(rawName: String, lower: String) {
        when (lower) {
            "tbody", "tfoot", "thead" -> {
                if (hasTagInTableScope(lower)) {
                    clearStackToTableBodyContext()
                    popOpenElement(updateEndIndex = true)
                    insertionMode = Mode.IN_TABLE
                }
            }
            "table" -> {
                if (hasAnyTagInTableScope(TABLE_SECTION_TAGS)) {
                    clearStackToTableBodyContext()
                    popOpenElement(updateEndIndex = false)
                    insertionMode = Mode.IN_TABLE
                    processEndTagInTable(rawName, lower)
                }
            }
            "body", "caption", "col", "colgroup", "html", "td", "th", "tr" -> Unit
            else -> processEndTagInTable(rawName, lower)
        }
    }

    private fun processEndTagInRow(rawName: String, lower: String) {
        when (lower) {
            "tr" -> {
                if (hasTagInTableScope("tr")) {
                    clearStackToTableRowContext()
                    popOpenElement(updateEndIndex = true)
                    insertionMode = Mode.IN_TABLE_BODY
                }
            }
            "table" -> {
                if (hasTagInTableScope("tr")) {
                    clearStackToTableRowContext()
                    popOpenElement(updateEndIndex = false)
                    insertionMode = Mode.IN_TABLE_BODY
                    processEndTagInTableBody(rawName, lower)
                }
            }
            "tbody", "tfoot", "thead" -> {
                if (hasTagInTableScope(lower) && hasTagInTableScope("tr")) {
                    clearStackToTableRowContext()
                    popOpenElement(updateEndIndex = false)
                    insertionMode = Mode.IN_TABLE_BODY
                    processEndTagInTableBody(rawName, lower)
                }
            }
            "body", "caption", "col", "colgroup", "html", "td", "th" -> Unit
            else -> processEndTagInTable(rawName, lower)
        }
    }

    private fun processEndTagInSelect(lower: String) {
        when (lower) {
            "optgroup" -> {
                val lastIdx = openElements.lastIndex
                if (lastIdx >= 2 && openElements[lastIdx].lowerTag == "option" &&
                    openElements[lastIdx - 1].lowerTag == "optgroup"
                ) {
                    popOpenElement(updateEndIndex = false)
                }
                if (openElements.last().lowerTag == "optgroup") {
                    popOpenElement(updateEndIndex = true)
                }
            }
            "option" -> {
                if (openElements.last().lowerTag == "option") {
                    popOpenElement(updateEndIndex = true)
                }
            }
            "select" -> {
                if (hasTagInSelectScope("select")) {
                    popUntilTag("select", updateEndIndex = true)
                    resetInsertionMode()
                }
            }
            "template" -> closeTemplateElement()
            "script" -> if (openElements.last().lowerTag == "script") popOpenElement(updateEndIndex = true)
        }
    }

    private fun closeTemplateElement() {
        val idx = openElements.indexOfLast { it.lowerTag == "template" }
        if (idx <= 0) return
        generateImpliedEndTags()
        popOpenElementsDownTo(idx, updateEndIndex = true)
        clearActiveFormattingToLastMarker()
        if (templateModes.isNotEmpty()) {
            templateModes.removeAt(templateModes.lastIndex)
        }
        resetInsertionMode()
    }

    private fun closeCurrentCellIfInScope(): Boolean {
        val cellTag = when {
            hasTagInTableScope("td") -> "td"
            hasTagInTableScope("th") -> "th"
            else -> return false
        }
        generateImpliedEndTags()
        popUntilTag(cellTag, updateEndIndex = false)
        clearActiveFormattingToLastMarker()
        insertionMode = Mode.IN_ROW
        return true
    }

    /**
     * WHATWG §13.2.6.4.7 Adoption Agency Algorithm for misnested formatting elements.
     */
    private fun runAdoptionAgency(subject: String) {
        val current = openElements.last()
        if (current.lowerTag == subject && current.namespace == HTML_NAMESPACE &&
            activeFormatting.none { it is FormattingEntry.Element && it.element === current.node }
        ) {
            popOpenElement(updateEndIndex = true)
            return
        }

        var outerLoop = 0
        while (outerLoop < 8) {
            outerLoop++
            val formattingEntry = findActiveFormattingAfterMarker(subject) ?: run {
                // Fall back to standard end-tag recovery when no active formatting element matches
                for (i in openElements.lastIndex downTo 1) {
                    val entry = openElements[i]
                    if (entry.lowerTag == subject) {
                        generateImpliedEndTags(subject)
                        val matchIdx = openElements.indexOfLast { it.lowerTag == subject }
                        if (matchIdx > 0) popOpenElementsDownTo(matchIdx, updateEndIndex = true)
                        break
                    }
                    if (isSpecialTag(entry.lowerTag)) break
                }
                return
            }

            val formattingIdx = openElements.indexOfFirst { it.node === formattingEntry.element }
            if (formattingIdx < 0) {
                activeFormatting.removeAll { it is FormattingEntry.Element && it.element === formattingEntry.element }
                return
            }
            if (!hasElementInScope(formattingEntry.element)) {
                return
            }

            var furthestBlockIdx = -1
            for (i in (formattingIdx + 1)..openElements.lastIndex) {
                if (isSpecialEntry(openElements[i])) {
                    furthestBlockIdx = i
                    break
                }
            }
            if (furthestBlockIdx < 0) {
                popOpenElementsDownTo(formattingIdx, updateEndIndex = true)
                activeFormatting.removeAll { it is FormattingEntry.Element && it.element === formattingEntry.element }
                return
            }

            val furthestBlock = openElements[furthestBlockIdx].node as DomElement
            val commonAncestor = openElements[formattingIdx - 1].node
            var bookmark = activeFormatting.indexOfFirst {
                it is FormattingEntry.Element && it.element === formattingEntry.element
            }

            var nodeIdx = furthestBlockIdx
            var lastNode: DomNode = furthestBlock
            var innerLoop = 0

            while (true) {
                innerLoop++
                nodeIdx--
                var nodeEntry = openElements[nodeIdx]
                if (nodeEntry.node === formattingEntry.element) break

                var afIdx = activeFormatting.indexOfFirst {
                    it is FormattingEntry.Element && it.element === nodeEntry.node
                }
                if (innerLoop > 3 && afIdx >= 0) {
                    activeFormatting.removeAt(afIdx)
                    if (afIdx < bookmark) bookmark--
                    afIdx = -1
                }
                if (afIdx < 0) {
                    openElements.removeAt(nodeIdx)
                    continue
                }

                val afEntry = activeFormatting[afIdx] as FormattingEntry.Element
                val replacement = DomElement(afEntry.element.name, LinkedHashMap(afEntry.attribs))
                activeFormatting[afIdx] = FormattingEntry.Element(replacement, afEntry.lowerTag, afEntry.attribs)
                nodeEntry = OpenEntry(replacement, afEntry.lowerTag, HTML_NAMESPACE, afEntry.attribs)
                openElements[nodeIdx] = nodeEntry

                if (lastNode === furthestBlock) {
                    bookmark = afIdx + 1
                }
                DomUtils.appendChild(replacement, lastNode)
                lastNode = replacement
            }

            insertNodeAtAdjustedLocation(lastNode, overrideTarget = commonAncestor)

            val newFormatting = DomElement(
                formattingEntry.element.name,
                LinkedHashMap(formattingEntry.attribs)
            )
            val existingChildren = furthestBlock.children.toList()
            for (child in existingChildren) {
                DomUtils.appendChild(newFormatting, child)
            }
            DomUtils.appendChild(furthestBlock, newFormatting)

            val oldAfIdx = activeFormatting.indexOfFirst {
                it is FormattingEntry.Element && it.element === formattingEntry.element
            }
            if (oldAfIdx >= 0) {
                activeFormatting.removeAt(oldAfIdx)
                if (oldAfIdx < bookmark) bookmark--
            }
            val insertAfPos = bookmark.coerceIn(0, activeFormatting.size)
            activeFormatting.add(
                insertAfPos,
                FormattingEntry.Element(newFormatting, formattingEntry.lowerTag, formattingEntry.attribs)
            )

            val oldOpenIdx = openElements.indexOfFirst { it.node === formattingEntry.element }
            if (oldOpenIdx >= 0) {
                openElements.removeAt(oldOpenIdx)
            }
            val newFurthestIdx = openElements.indexOfFirst { it.node === furthestBlock }
            val insertOpenPos = if (newFurthestIdx >= 0) newFurthestIdx + 1 else openElements.size
            openElements.add(
                insertOpenPos,
                OpenEntry(newFormatting, formattingEntry.lowerTag, HTML_NAMESPACE, formattingEntry.attribs)
            )
        }
    }

    private fun pushActiveFormatting(element: DomElement, lowerTag: String, attribs: Map<String, String>) {
        var matchCount = 0
        var earliestIdx = -1
        for (i in activeFormatting.lastIndex downTo 0) {
            val entry = activeFormatting[i]
            if (entry is FormattingEntry.Marker) break
            if (entry is FormattingEntry.Element &&
                entry.lowerTag == lowerTag &&
                entry.attribs == attribs
            ) {
                matchCount++
                earliestIdx = i
            }
        }
        if (matchCount >= 3 && earliestIdx >= 0) {
            activeFormatting.removeAt(earliestIdx)
        }
        activeFormatting.add(FormattingEntry.Element(element, lowerTag, LinkedHashMap(attribs)))
    }

    private fun reconstructActiveFormattingElements() {
        if (activeFormatting.isEmpty()) return
        val last = activeFormatting.last()
        if (last is FormattingEntry.Marker || isFormattingEntryOnStack(last)) return

        var idx = activeFormatting.lastIndex
        while (idx > 0) {
            val prev = activeFormatting[idx - 1]
            if (prev is FormattingEntry.Marker || isFormattingEntryOnStack(prev)) {
                break
            }
            idx--
        }

        while (idx < activeFormatting.size) {
            val entry = activeFormatting[idx] as? FormattingEntry.Element
            if (entry != null) {
                val cloned = insertHtmlElement(entry.element.name, entry.attribs, push = true, ns = HTML_NAMESPACE)
                activeFormatting[idx] = FormattingEntry.Element(cloned, entry.lowerTag, entry.attribs)
            }
            idx++
        }
    }

    private fun clearActiveFormattingToLastMarker() {
        while (activeFormatting.isNotEmpty()) {
            val popped = activeFormatting.removeAt(activeFormatting.lastIndex)
            if (popped is FormattingEntry.Marker) break
        }
    }

    private fun findActiveFormattingAfterMarker(lowerTag: String): FormattingEntry.Element? {
        for (i in activeFormatting.lastIndex downTo 0) {
            when (val entry = activeFormatting[i]) {
                is FormattingEntry.Marker -> return null
                is FormattingEntry.Element -> if (entry.lowerTag == lowerTag) return entry
            }
        }
        return null
    }

    private fun isFormattingEntryOnStack(entry: FormattingEntry): Boolean =
        entry is FormattingEntry.Element && openElements.any { it.node === entry.element }

    private fun insertHtmlElement(
        rawName: String,
        attribs: Map<String, String>,
        push: Boolean,
        ns: String
    ): DomElement = insertElementWithNamespace(rawName, rawName.lowercase(), attribs, ns, push)

    private fun insertElementWithNamespace(
        rawName: String,
        lowerTag: String,
        attribs: Map<String, String>,
        ns: String,
        push: Boolean
    ): DomElement {
        val el = DomElement(resolvedTagName(rawName, lowerTag), LinkedHashMap(attribs))
        if (options.withStartIndices) {
            el.startIndex = parser?.startIndex
        }
        insertNodeAtAdjustedLocation(el, overrideTarget = null)
        if (push) {
            openElements.add(OpenEntry(el, lowerTag, ns, LinkedHashMap(attribs)))
        }
        return el
    }

    private fun resolvedTagName(rawName: String, lowerTag: String): String =
        if (options.lowerCaseTags) lowerTag else rawName

    private fun insertNodeAtAdjustedLocation(node: DomNode, overrideTarget: DomNode?) {
        val (parent, refNode) = resolveInsertionPoint(overrideTarget)
        DomUtils.insertBefore(parent, node, refNode)
    }

    private fun insertTextAtAdjustedLocation(data: String, startIdx: Int?, endIdx: Int?) {
        val (parent, refNode) = resolveInsertionPoint(overrideTarget = null)
        appendOrMergeText(parent, refNode, data, startIdx, endIdx)
    }

    private fun resolveInsertionPoint(overrideTarget: DomNode?): Pair<DomNode, DomNode?> {
        val target = overrideTarget ?: openElements.last().node
        val targetEntry = openElements.lastOrNull { it.node === target }
        val shouldFoster = fosterParenting &&
            targetEntry != null &&
            targetEntry.namespace == HTML_NAMESPACE &&
            targetEntry.lowerTag in TABLE_CHARACTER_TAGS

        if (!shouldFoster) {
            return target to null
        }

        val lastTableIdx = openElements.indexOfLast { it.lowerTag == "table" && it.namespace == HTML_NAMESPACE }
        val lastTemplateIdx = openElements.indexOfLast { it.lowerTag == "template" && it.namespace == HTML_NAMESPACE }
        if (lastTemplateIdx >= 0 && (lastTableIdx < 0 || lastTemplateIdx > lastTableIdx)) {
            return openElements[lastTemplateIdx].node to null
        }
        if (lastTableIdx > 0) {
            val tableNode = openElements[lastTableIdx].node
            val tableParent = tableNode.parent
            if (tableParent != null) {
                return tableParent to tableNode
            }
            return openElements[lastTableIdx - 1].node to null
        }
        return openElements.first().node to null
    }

    private fun appendOrMergeText(
        parent: DomNode,
        beforeNode: DomNode?,
        data: String,
        startIdx: Int?,
        endIdx: Int?
    ) {
        val prevSibling = if (beforeNode != null) beforeNode.prev else parent.childNodes.lastOrNull()
        if (prevSibling is DomText) {
            prevSibling.data += data
            if (options.withEndIndices && endIdx != null) {
                prevSibling.endIndex = endIdx
            }
            return
        }
        val textNode = DomText(data)
        if (options.withStartIndices) {
            textNode.startIndex = startIdx
        }
        if (options.withEndIndices) {
            textNode.endIndex = endIdx
        }
        DomUtils.insertBefore(parent, textNode, beforeNode)
    }

    private fun popOpenElement(updateEndIndex: Boolean) {
        if (openElements.size <= 1) return
        val popped = openElements.removeAt(openElements.lastIndex)
        if (updateEndIndex && options.withEndIndices) {
            popped.node.endIndex = parser?.endIndex
        }
    }

    private fun popOpenElementsDownTo(index: Int, updateEndIndex: Boolean) {
        while (openElements.lastIndex >= index && openElements.size > 1) {
            popOpenElement(updateEndIndex = updateEndIndex && openElements.lastIndex == index)
        }
    }

    private fun popUntilTag(lowerTag: String, updateEndIndex: Boolean) {
        while (openElements.size > 1) {
            val isTarget = openElements.last().lowerTag == lowerTag
            popOpenElement(updateEndIndex = updateEndIndex && isTarget)
            if (isTarget) break
        }
    }

    private fun popUntilAnyTag(tags: Set<String>, updateEndIndex: Boolean) {
        while (openElements.size > 1) {
            val isTarget = openElements.last().lowerTag in tags
            popOpenElement(updateEndIndex = updateEndIndex && isTarget)
            if (isTarget) break
        }
    }

    private fun generateImpliedEndTags(exclude: String? = null) {
        while (openElements.size > 1) {
            val top = openElements.last()
            if (top.namespace == HTML_NAMESPACE && top.lowerTag != exclude && top.lowerTag in IMPLIED_END_TAGS) {
                popOpenElement(updateEndIndex = false)
            } else {
                break
            }
        }
    }

    private fun closePElement() {
        generateImpliedEndTags("p")
        popUntilTag("p", updateEndIndex = false)
    }

    private fun clearStackToTableContext() {
        while (openElements.size > 1) {
            val tag = openElements.last().lowerTag
            if (tag == "table" || tag == "template" || tag == "html") break
            popOpenElement(updateEndIndex = false)
        }
    }

    private fun clearStackToTableBodyContext() {
        while (openElements.size > 1) {
            val tag = openElements.last().lowerTag
            if (tag == "tbody" || tag == "tfoot" || tag == "thead" || tag == "template" || tag == "html") break
            popOpenElement(updateEndIndex = false)
        }
    }

    private fun clearStackToTableRowContext() {
        while (openElements.size > 1) {
            val tag = openElements.last().lowerTag
            if (tag == "tr" || tag == "template" || tag == "html") break
            popOpenElement(updateEndIndex = false)
        }
    }

    private fun resetInsertionMode() {
        for (i in openElements.lastIndex downTo 0) {
            val entry = openElements[i]
            val last = (i == 0)
            val tag = if (last && isFragment) fragmentContextTag?.lowercase() ?: entry.lowerTag else entry.lowerTag
            when (tag) {
                "select" -> { insertionMode = Mode.IN_SELECT; return }
                "td", "th" -> if (!last) { insertionMode = Mode.IN_CELL; return }
                "tr" -> { insertionMode = Mode.IN_ROW; return }
                "tbody", "thead", "tfoot" -> { insertionMode = Mode.IN_TABLE_BODY; return }
                "caption" -> { insertionMode = Mode.IN_CAPTION; return }
                "colgroup" -> { insertionMode = Mode.IN_COLUMN_GROUP; return }
                "table" -> { insertionMode = Mode.IN_TABLE; return }
                "template" -> {
                    insertionMode = templateModes.lastOrNull() ?: Mode.IN_TEMPLATE
                    return
                }
                "head" -> if (!last) { insertionMode = Mode.IN_HEAD; return }
                "body" -> { insertionMode = Mode.IN_BODY; return }
                "html" -> {
                    insertionMode = if (headElement == null) Mode.BEFORE_HEAD else Mode.AFTER_HEAD
                    return
                }
            }
            if (last) {
                insertionMode = Mode.IN_BODY
                return
            }
        }
    }

    private fun hasTagInScope(lowerTag: String): Boolean =
        hasTagInSpecificScope(lowerTag, BASE_SCOPE_BARRIERS)

    private fun hasAnyTagInScope(tags: Set<String>): Boolean {
        for (i in openElements.lastIndex downTo 0) {
            val entry = openElements[i]
            if (entry.lowerTag in tags && entry.namespace == HTML_NAMESPACE) return true
            if (isScopeBarrier(entry, BASE_SCOPE_BARRIERS)) return false
        }
        return false
    }

    private fun hasElementInScope(target: DomElement): Boolean {
        for (i in openElements.lastIndex downTo 0) {
            val entry = openElements[i]
            if (entry.node === target) return true
            if (isScopeBarrier(entry, BASE_SCOPE_BARRIERS)) return false
        }
        return false
    }

    private fun hasTagInButtonScope(lowerTag: String): Boolean =
        hasTagInSpecificScope(lowerTag, BUTTON_SCOPE_BARRIERS)

    private fun hasTagInListItemScope(lowerTag: String): Boolean =
        hasTagInSpecificScope(lowerTag, LIST_ITEM_SCOPE_BARRIERS)

    private fun hasTagInTableScope(lowerTag: String): Boolean =
        hasTagInSpecificScope(lowerTag, TABLE_SCOPE_BARRIERS)

    private fun hasAnyTagInTableScope(tags: Set<String>): Boolean {
        for (i in openElements.lastIndex downTo 0) {
            val entry = openElements[i]
            if (entry.namespace == HTML_NAMESPACE && entry.lowerTag in tags) return true
            if (entry.namespace == HTML_NAMESPACE && entry.lowerTag in TABLE_SCOPE_BARRIERS) return false
        }
        return false
    }

    private fun hasTagInSpecificScope(lowerTag: String, barriers: Set<String>): Boolean {
        for (i in openElements.lastIndex downTo 0) {
            val entry = openElements[i]
            if (entry.namespace == HTML_NAMESPACE && entry.lowerTag == lowerTag) return true
            if (isScopeBarrier(entry, barriers)) return false
        }
        return false
    }

    private fun hasTagInSelectScope(lowerTag: String): Boolean {
        for (i in openElements.lastIndex downTo 0) {
            val entry = openElements[i]
            if (entry.namespace == HTML_NAMESPACE && entry.lowerTag == lowerTag) return true
            if (entry.lowerTag != "optgroup" && entry.lowerTag != "option") return false
        }
        return false
    }

    private fun isScopeBarrier(entry: OpenEntry, htmlBarriers: Set<String>): Boolean = when (entry.namespace) {
        HTML_NAMESPACE -> entry.lowerTag in htmlBarriers
        SVG_NAMESPACE -> entry.lowerTag in SVG_HTML_INTEGRATION_POINTS
        MATHML_NAMESPACE -> entry.lowerTag in MATHML_TEXT_INTEGRATION_POINTS || entry.lowerTag == "annotation-xml"
        else -> false
    }

    private fun isEntryForeign(entry: OpenEntry): Boolean = when (entry.namespace) {
        HTML_NAMESPACE -> false
        SVG_NAMESPACE -> entry.lowerTag !in SVG_HTML_INTEGRATION_POINTS
        MATHML_NAMESPACE -> {
            if (entry.lowerTag in MATHML_TEXT_INTEGRATION_POINTS) {
                false
            } else if (entry.lowerTag == "annotation-xml") {
                val enc = entry.attribs.entries
                    .firstOrNull { it.key.equals("encoding", ignoreCase = true) }
                    ?.value?.trim()?.lowercase()
                enc != "text/html" && enc != "application/xhtml+xml"
            } else {
                true
            }
        }
        else -> false
    }

    private fun isCurrentForeign(): Boolean {
        if (openElements.size == 1 && isRootForeignFragmentContext()) return true
        val current = openElements.lastOrNull() ?: return false
        if (current.node is DomCdata) {
            val parentEntry = openElements.getOrNull(openElements.lastIndex - 1) ?: return false
            if (openElements.size == 2 && parentEntry.lowerTag == "#fragment" && isRootForeignFragmentContext()) {
                return true
            }
            return isEntryForeign(parentEntry)
        }
        return isEntryForeign(current)
    }

    private fun syncTokenizerForeignMode() {
        parser?.setForeignModeFromTreeBuilder(isCurrentForeign())
    }

    private fun mergeMissingAttributes(target: DomElement, attribs: Map<String, String>) {
        for ((k, v) in attribs) {
            if (!target.attribs.containsKey(k)) {
                target.attribs[k] = v
            }
        }
    }

    private fun isSpecialEntry(entry: OpenEntry): Boolean = when (entry.namespace) {
        HTML_NAMESPACE -> isSpecialTag(entry.lowerTag)
        SVG_NAMESPACE -> entry.lowerTag in SVG_HTML_INTEGRATION_POINTS
        MATHML_NAMESPACE -> entry.lowerTag in MATHML_TEXT_INTEGRATION_POINTS || entry.lowerTag == "annotation-xml"
        else -> false
    }

    private fun isSpecialTag(lowerTag: String): Boolean = lowerTag in SPECIAL_ELEMENTS

    private fun replaceTopTemplateMode(mode: Mode) {
        if (templateModes.isNotEmpty()) {
            templateModes[templateModes.lastIndex] = mode
        } else {
            templateModes.add(mode)
        }
    }

    private fun countLeadingWhitespace(s: String): Int {
        var i = 0
        while (i < s.length && isAsciiWhitespace(s[i])) i++
        return i
    }

    private fun isAsciiWhitespace(c: Char): Boolean =
        c == ' ' || c == '\t' || c == '\n' || c == '\u000C' || c == '\r'

    private companion object {
        const val HTML_NAMESPACE: String = "http://www.w3.org/1999/xhtml"
        const val SVG_NAMESPACE: String = "http://www.w3.org/2000/svg"
        const val MATHML_NAMESPACE: String = "http://www.w3.org/1998/Math/MathML"

        val SVG_HTML_INTEGRATION_POINTS: Set<String> = hashSetOf("foreignobject", "desc", "title")
        val MATHML_TEXT_INTEGRATION_POINTS: Set<String> = hashSetOf("mi", "mo", "mn", "ms", "mtext")

        val TABLE_CHARACTER_MODES: Set<Mode> = hashSetOf(Mode.IN_TABLE, Mode.IN_TABLE_BODY, Mode.IN_ROW)
        val TABLE_CHARACTER_TAGS: Set<String> = hashSetOf("table", "tbody", "tfoot", "thead", "tr")
        val TABLE_SECTION_TAGS: Set<String> = hashSetOf("tbody", "thead", "tfoot")
        val HEADING_TAGS: Set<String> = hashSetOf("h1", "h2", "h3", "h4", "h5", "h6")
        val HEAD_AFTER_CLOSE_FALLTHROUGH: Set<String> = hashSetOf("body", "html", "br")
        val HEAD_RAW_OR_RCDATA_CLOSE_TAGS: Set<String> = hashSetOf("title", "style", "script", "noscript", "noframes", "noembed")
        val LI_SEARCH_PASSTHROUGH: Set<String> = hashSetOf("address", "div", "p")
        val IMPLIED_END_TAGS: Set<String> = hashSetOf(
            "dd", "dt", "li", "optgroup", "option", "p", "rb", "rp", "rt", "rtc"
        )
        val SIMPLE_FORMATTING_TAGS: Set<String> = hashSetOf(
            "b", "big", "code", "em", "font", "i", "s", "small", "strike", "strong", "tt", "u"
        )
        val P_CLOSING_BLOCKS: Set<String> = hashSetOf(
            "address", "article", "aside", "blockquote", "center", "details", "dialog", "dir",
            "div", "dl", "fieldset", "figcaption", "figure", "footer", "header", "hgroup",
            "listing", "main", "menu", "nav", "ol", "p", "pre", "search", "section", "summary", "ul"
        )
        val CAPTION_TERMINATORS: Set<String> = hashSetOf(
            "caption", "col", "colgroup", "tbody", "td", "tfoot", "th", "thead", "tr"
        )
        val CELL_TERMINATORS: Set<String> = hashSetOf(
            "caption", "col", "colgroup", "tbody", "td", "tfoot", "th", "thead", "tr"
        )
        val BASE_SCOPE_BARRIERS: Set<String> = hashSetOf(
            "applet", "caption", "html", "table", "td", "th", "marquee", "object", "template"
        )
        val BUTTON_SCOPE_BARRIERS: Set<String> = BASE_SCOPE_BARRIERS + "button"
        val LIST_ITEM_SCOPE_BARRIERS: Set<String> = BASE_SCOPE_BARRIERS + setOf("ol", "ul")
        val TABLE_SCOPE_BARRIERS: Set<String> = hashSetOf("html", "table", "template")
        val FOREIGN_BREAKOUT_TAGS: Set<String> = hashSetOf(
            "b", "big", "blockquote", "body", "br", "center", "code", "dd", "div", "dl", "dt",
            "em", "embed", "h1", "h2", "h3", "h4", "h5", "h6", "head", "hr", "i", "img", "li",
            "listing", "menu", "meta", "nobr", "ol", "p", "pre", "ruby", "s", "small", "span",
            "strong", "strike", "sub", "sup", "table", "tt", "u", "ul", "var"
        )
        val SPECIAL_ELEMENTS: Set<String> = hashSetOf(
            "address", "applet", "area", "article", "aside", "base", "basefont", "bgsound",
            "blockquote", "body", "br", "button", "caption", "center", "col", "colgroup",
            "dd", "details", "dir", "div", "dl", "dt", "embed", "fieldset", "figcaption",
            "figure", "footer", "form", "frame", "frameset", "h1", "h2", "h3", "h4", "h5", "h6",
            "head", "header", "hgroup", "hr", "html", "iframe", "img", "input", "keygen",
            "li", "link", "listing", "main", "marquee", "menu", "meta", "nav", "noembed",
            "noframes", "noscript", "object", "ol", "p", "param", "plaintext", "pre",
            "script", "search", "section", "select", "source", "style", "summary",
            "table", "tbody", "td", "template", "textarea", "tfoot", "th", "thead",
            "title", "tr", "track", "ul", "wbr", "xmp"
        )
    }
}
