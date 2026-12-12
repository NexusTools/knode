package com.nexustools.knode.htmlparser

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions

@JestSuite
val htmlParserAndDomSuite = jestSuite("HtmlParserAndDomDeep") {
    describe("HtmlParser foreign elements, implied tags, and recovery") {
        it("closes head on body, handles ruby tags, stray </p> and </br>, and foreign SVG/MathML integration points") {
            val html = "<head><title>T</title><body><ruby><rb>A<rt>a<rp>(</ruby>" +
                "<p>open</p></p></br></span>" +
                "<svg><g><rect/><foreignObject><div>html-inside-svg</div></foreignObject></g></svg>" +
                "<math><annotation-xml encoding=\"text/html\"><p>embedded</p></annotation-xml></math>"
            val doc = DomHandler.parseDocument(html)

            val head = DomUtils.getElementsByTagName("head", doc).first()
            val body = DomUtils.getElementsByTagName("body", doc).first()
            expect(head.parent).toBe(doc)
            expect(body.parent).toBe(doc)

            val ps = DomUtils.getElementsByTagName("p", doc)
            expect(ps.size).toBeGreaterThanOrEqual(2)
            val brs = DomUtils.getElementsByTagName("br", doc)
            expect(brs).toHaveLength(1)

            val divInSvg = DomUtils.getElementsByTagName("div", doc).first()
            expect(DomUtils.textContent(divInSvg)).toEqual("html-inside-svg")
            val rect = DomUtils.getElementsByTagName("rect", doc).first()
            expect(rect.children).toHaveLength(0)

            val ruby = DomUtils.getElementsByTagName("ruby", doc).first()
            expect(ruby.children.map { (it as DomElement).name }).toEqual(listOf("rb", "rt", "rp"))
        }

        it("supports recognizeSelfClosing and case preservation options in HTML mode") {
            val doc = DomHandler.parseDocument(
                "<MyTag CustomAttr=\"V\"/><Other>hi</Other>",
                HtmlParserOptions(
                    xmlMode = false,
                    lowerCaseTags = false,
                    lowerCaseAttributeNames = false,
                    recognizeSelfClosing = true
                )
            )
            val myTag = DomUtils.getElementsByTagName("MyTag", doc).first()
            expect(myTag.attribs["CustomAttr"]).toEqual("V")
            expect(myTag.children).toHaveLength(0)
            val other = DomUtils.getElementsByTagName("Other", doc).first()
            expect(DomUtils.textContent(other)).toEqual("hi")
        }

        it("invokes DomHandler completion callback and rejects appending children to text nodes") {
            var callbackNodes: List<DomNode>? = null
            var callbackErr: Throwable? = null
            val handler = DomHandler { err, nodes ->
                callbackErr = err
                callbackNodes = nodes
            }
            HtmlParser(handler).parseComplete("<div><p>ok</p></div>")
            expect(callbackErr).toBeNull()
            expect(callbackNodes).toHaveLength(1)

            val textNode = DomText("leaf")
            expect { DomUtils.appendChild(textNode, DomText("child")) }.toThrow(HtmlParseException::class)
            expect { DomUtils.prependChild(textNode, DomText("child")) }.toThrow(HtmlParseException::class)
        }
    }

    describe("DomUtils queries, predicates, serialization, and mutations") {
        it("supports tag_name, tag_type, tag_contains, attribute, recurse=false, and limit filters") {
            val doc = DomHandler.parseDocument(
                "<div id='top'><span class='a b'>hello world</span><span id='s2'>bye</span><!--c--></div>"
            )
            val top = DomUtils.getElementById("top", doc)!!
            expect(DomUtils.isTag(top)).toBe(true)
            expect(DomUtils.isTag(DomText("x"))).toBe(false)

            expect(DomUtils.getElementsByTagName({ it.startsWith("sp") }, doc, limit = 1)).toHaveLength(1)
            expect(DomUtils.getElementsByTagType({ it == DomNodeType.COMMENT }, doc)).toHaveLength(1)
            expect(DomUtils.getElements(mapOf("tag_name" to Regex("sp.*")), doc)).toHaveLength(2)
            expect(DomUtils.getElements(mapOf("tag_type" to "text"), doc)).toHaveLength(2)
            expect(DomUtils.getElements(mapOf("tag_contains" to Regex("wor.*")), doc)).toHaveLength(1)
            expect(DomUtils.getElements(mapOf("tag_name" to "span", "id" to null), doc)).toHaveLength(1)
            expect(DomUtils.getElements(mapOf("class" to Regex("a.*")), doc)).toHaveLength(1)
            expect(DomUtils.find({ true }, doc, recurse = false, limit = 1)).toHaveLength(1)
            expect(DomUtils.find({ true }, doc, limit = 0)).toHaveLength(0)

            val newSpan = DomElement("em")
            DomUtils.appendChild(top, newSpan)
            expect(top.children.last()).toBe(newSpan)
            DomUtils.replaceElement(newSpan, newSpan) // self-replace no-op
            expect(top.children.last()).toBe(newSpan)

            // Re-parent existing child to front
            DomUtils.prependChild(top, newSpan)
            expect(top.children.first()).toBe(newSpan)
            expect(DomUtils.getInnerHTML(listOf(newSpan))).toEqual("<em></em>")
            expect(DomUtils.getOuterHTML(listOf(DomComment("x")))).toEqual("<!--x-->")
            expect(DomUtils.innerText(listOf(top))).toContain("hello world")
        }
    }

    describe("HtmlEntityDecoder helpers and HtmlParserStream multi-byte / encoding / backpressure") {
        it("exposes decodeNamedEntity, decodeCodePoint, escapeText, and escapeAttribute") {
            expect(HtmlEntityDecoder.decodeNamedEntity("amp;")).toEqual("&")
            expect(HtmlEntityDecoder.decodeNamedEntity("missing;")).toBeNull()
            expect(HtmlEntityDecoder.decodeNamedEntity("")).toBeNull()
            expect(HtmlEntityDecoder.decodeCodePoint(0x1F600)).toEqual("\uD83D\uDE00")
            expect(HtmlEntityDecoder.decodeCodePoint(0x80, applyHtmlC1Remap = true)).toEqual("\u20AC")
            expect(HtmlEntityDecoder.decodeCodePoint(0x80, applyHtmlC1Remap = false)).toEqual("\u0080")
            expect(HtmlEntityDecoder.escapeText("a & b < c > d")).toEqual("a &amp; b &lt; c &gt; d")
            expect(HtmlEntityDecoder.escapeAttribute("a & \"b\"")).toEqual("a &amp; &quot;b&quot;")
        }

        it("decodes split 2/3/4-byte UTF-8, invalid/truncated UTF-8, and split UTF-16LE surrogate pairs") {
            val loop = KNodeEventLoop()
            val utf8Handler = DomHandler()
            val utf8Stream = HtmlParserStream(
                handler = utf8Handler,
                streamOptions = KNodeStreamOptions(encoding = KNodeBufferEncoding.UTF8, highWaterMark = 4)
            )
            var utf8Finished = false
            // Mix ASCII, 2-byte (é), 3-byte (あ), 4-byte (😀), plus invalid 0xFF and truncated trailing 0xE2
            val validPrefix = KNodeBuffer.from("<p>\u00E9\u3042\uD83D\uDE00</p>").toByteArray()
            val badTail = byteArrayOf(0xFF.toByte(), 0xE2.toByte())
            val combined = validPrefix + badTail

            loop.withCurrent {
                utf8Stream.onFinish { utf8Finished = true }
                for (b in combined) {
                    utf8Stream.write(KNodeBuffer.from(byteArrayOf(b)))
                }
                utf8Stream.end()
            }
            loop.run()

            expect(utf8Finished).toBe(true)
            val p = DomUtils.getElementsByTagName("p", utf8Handler.root).first()
            expect(DomUtils.textContent(p)).toEqual("\u00E9\u3042\uD83D\uDE00")
            expect(DomUtils.textContent(utf8Handler.root)).toContain("\uFFFD\uFFFD")

            val utf16Loop = KNodeEventLoop()
            val utf16Handler = DomHandler()
            val utf16Stream = HtmlParserStream(
                handler = utf16Handler,
                streamOptions = KNodeStreamOptions(encoding = KNodeBufferEncoding.UTF16LE)
            )
            var utf16Finished = false
            val text = "<b>\uD83D\uDE00</b>"
            val utf16Bytes = ByteArray(text.length * 2 + 1)
            for (i in text.indices) {
                val c = text[i].code
                utf16Bytes[i * 2] = (c and 0xFF).toByte()
                utf16Bytes[i * 2 + 1] = ((c ushr 8) and 0xFF).toByte()
            }
            utf16Bytes[utf16Bytes.lastIndex] = 0x41 // trailing odd byte -> \uFFFD
            utf16Loop.withCurrent {
                utf16Stream.onFinish { utf16Finished = true }
                for (b in utf16Bytes) {
                    utf16Stream.write(KNodeBuffer.from(byteArrayOf(b)))
                }
                utf16Stream.end()
            }
            utf16Loop.run()

            expect(utf16Finished).toBe(true)
            expect(DomUtils.textContent(DomUtils.getElementsByTagName("b", utf16Handler.root).first()))
                .toEqual("\uD83D\uDE00")
            expect(DomUtils.textContent(utf16Handler.root)).toContain("\uFFFD")
        }
    }
}
