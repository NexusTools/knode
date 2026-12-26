package com.nexustools.knode.opc

import com.nexustools.knode.htmlparser.DomCdata
import com.nexustools.knode.htmlparser.DomComment
import com.nexustools.knode.htmlparser.DomElement
import com.nexustools.knode.htmlparser.DomHandler
import com.nexustools.knode.htmlparser.DomProcessingInstruction
import com.nexustools.knode.htmlparser.DomText
import com.nexustools.knode.htmlparser.HtmlHandler
import com.nexustools.knode.htmlparser.HtmlParser
import com.nexustools.knode.htmlparser.HtmlParserOptions

/**
 * XML parser and deterministic writer built directly on `knode:extensions:htmlparser` (`xmlMode = true`).
 */
object OpcXmlCodec {
    private val XML_PARSER_OPTIONS = HtmlParserOptions(
        xmlMode = true,
        decodeEntities = true,
        lowerCaseTags = false,
        lowerCaseAttributeNames = false,
        recognizeSelfClosing = true,
        recognizeCDATA = true
    )

    private val XML_DECL_ATTR_REGEX = Regex("""(\w+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")

    fun parse(xml: String): OpcXmlDocument {
        val trimmed = xml.trim()
        if (trimmed.isEmpty()) {
            throw OpcXmlParseException("XML input must not be empty")
        }

        val domHandler = DomHandler(XML_PARSER_OPTIONS)
        val validatingHandler = ValidatingXmlHandler(domHandler)
        val parser = HtmlParser(validatingHandler, XML_PARSER_OPTIONS)
        parser.parseComplete(trimmed)

        var version = "1.0"
        var encoding = "UTF-8"
        var standalone: String? = "yes"
        var sawXmlDecl = false
        val topElements = mutableListOf<DomElement>()

        for (node in domHandler.dom) {
            when (node) {
                is DomProcessingInstruction -> {
                    if (node.name.equals("?xml", ignoreCase = true)) {
                        sawXmlDecl = true
                        var parsedStandalone: String? = null
                        for (match in XML_DECL_ATTR_REGEX.findAll(node.data)) {
                            val key = match.groupValues[1]
                            val value = match.groupValues[2].ifEmpty { match.groupValues[3] }
                            when (key) {
                                "version" -> version = value
                                "encoding" -> encoding = value
                                "standalone" -> parsedStandalone = value
                            }
                        }
                        standalone = parsedStandalone
                    }
                }
                is DomElement -> topElements.add(node)
                is DomText -> {
                    if (node.data.isNotBlank()) {
                        throw OpcXmlParseException("Unexpected top-level text outside XML root element")
                    }
                }
                is DomComment -> Unit
            }
        }

        if (!sawXmlDecl) {
            standalone = "yes"
        }

        if (topElements.isEmpty()) {
            throw OpcXmlParseException("XML document does not contain a root element")
        }
        if (topElements.size > 1) {
            throw OpcXmlParseException("XML document contains multiple root elements (${topElements.size})")
        }

        val rootElement = convertElement(topElements[0])
        return OpcXmlDocument(
            root = rootElement,
            version = version,
            encoding = encoding,
            standalone = standalone
        )
    }

    fun stringify(
        document: OpcXmlDocument,
        indent: Int = 2,
        includeDeclaration: Boolean = true
    ): String {
        val sb = StringBuilder(256)
        if (includeDeclaration) {
            sb.append("<?xml version=\"").append(escapeAttribute(document.version)).append('"')
            sb.append(" encoding=\"").append(escapeAttribute(document.encoding)).append('"')
            val standaloneVal = document.standalone
            if (standaloneVal != null) {
                sb.append(" standalone=\"").append(escapeAttribute(standaloneVal)).append('"')
            }
            sb.append("?>")
            if (indent > 0) {
                sb.append('\n')
            }
        }
        appendElement(sb, document.root, depth = 0, indent = indent)
        return sb.toString()
    }

    fun stringifyElement(element: OpcXmlElement, indent: Int = 2): String {
        val sb = StringBuilder(128)
        appendElement(sb, element, depth = 0, indent = indent)
        return sb.toString()
    }

    private fun convertElement(domElement: DomElement): OpcXmlElement {
        val childElements = mutableListOf<OpcXmlElement>()
        val directText = StringBuilder()

        for (child in domElement.children) {
            when (child) {
                is DomElement -> childElements.add(convertElement(child))
                is DomText -> directText.append(child.data)
                is DomCdata -> {
                    for (cdataChild in child.children) {
                        if (cdataChild is DomText) {
                            directText.append(cdataChild.data)
                        }
                    }
                }
                is DomComment, is DomProcessingInstruction -> Unit
            }
        }

        val text = if (childElements.isEmpty()) {
            directText.toString()
        } else {
            val raw = directText.toString()
            if (raw.isBlank()) "" else raw.trim()
        }

        return OpcXmlElement(
            tagName = domElement.name,
            attributes = domElement.attribs,
            children = childElements,
            textContent = text
        )
    }

    private fun appendElement(sb: StringBuilder, element: OpcXmlElement, depth: Int, indent: Int) {
        if (indent > 0 && depth > 0) {
            repeat(depth * indent) { sb.append(' ') }
        }
        sb.append('<').append(element.tagName)
        for ((attrName, attrVal) in element.attributes) {
            sb.append(' ').append(attrName).append("=\"").append(escapeAttribute(attrVal)).append('"')
        }

        val hasChildren = element.children.isNotEmpty()
        val hasText = element.textContent.isNotEmpty()
        if (!hasChildren && !hasText) {
            sb.append("/>")
            return
        }

        sb.append('>')
        if (hasChildren) {
            if (hasText) {
                sb.append(escapeText(element.textContent))
            }
            for (child in element.children) {
                if (indent > 0) {
                    sb.append('\n')
                }
                appendElement(sb, child, depth + 1, indent)
            }
            if (indent > 0) {
                sb.append('\n')
                repeat(depth * indent) { sb.append(' ') }
            }
        } else {
            sb.append(escapeText(element.textContent))
        }
        sb.append("</").append(element.tagName).append('>')
    }

    private fun escapeText(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun escapeAttribute(value: String): String {
        val sb = StringBuilder(value.length)
        for (ch in value) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                '\n' -> sb.append("&#xA;")
                '\r' -> sb.append("&#xD;")
                '\t' -> sb.append("&#x9;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private class ValidatingXmlHandler(
        private val delegate: DomHandler
    ) : HtmlHandler {
        override fun onParserInit(parser: HtmlParser) = delegate.onParserInit(parser)
        override fun onReset() = delegate.onReset()
        override fun onEnd() = delegate.onEnd()
        override fun onOpenTagName(name: String) = delegate.onOpenTagName(name)
        override fun onAttribute(name: String, value: String, quote: String?) = delegate.onAttribute(name, value, quote)
        override fun onText(data: String) = delegate.onText(data)
        override fun onComment(data: String) = delegate.onComment(data)
        override fun onCommentEnd() = delegate.onCommentEnd()
        override fun onCdataStart() = delegate.onCdataStart()
        override fun onCdataEnd() = delegate.onCdataEnd()
        override fun onProcessingInstruction(name: String, data: String) = delegate.onProcessingInstruction(name, data)

        override fun onError(error: Throwable) {
            delegate.onError(error)
            throw OpcXmlParseException("XML parser error: ${error.message}", error)
        }

        override fun onOpenTag(name: String, attribs: Map<String, String>, isImplied: Boolean) {
            if (isImplied) {
                throw OpcXmlParseException("Unexpected implied open XML tag: <$name>")
            }
            delegate.onOpenTag(name, attribs, isImplied = false)
        }

        override fun onCloseTag(name: String, isImplied: Boolean) {
            if (isImplied) {
                throw OpcXmlParseException("Unclosed or mismatched XML tag: <$name>")
            }
            delegate.onCloseTag(name, isImplied = false)
        }
    }
}
