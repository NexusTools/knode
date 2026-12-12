package com.nexustools.knode.htmlparser

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.model.KNodeStreamOptions

private class DefaultHtmlHandlerCheck : HtmlHandler {
    var ended = false
    override fun onEnd() {
        ended = true
    }
}

@JestSuite
val htmlParserCoverageGapSuite = jestSuite("HtmlParserCoverageGap") {
    describe("HtmlTokenizer state-machine edge transitions") {
        it("exercises self-closing repeated slashes, attribute whitespace/EQ, unquoted entities, CDATA, comments, and XML names") {
            val doc = DomHandler.parseDocument(
                "<div//><div/ x='1'><span a = \"1\" b /></span>" +
                    "<p data=hi&amp;bye c=></p>" +
                    "</ div><!--> <!---x--> <!--a-b--> <!--a--!-b--!x-->" +
                    "<![CDnot]><![CDATA[a]]b]]> &#z &#xz &#65 &#x41",
                HtmlParserOptions(recognizeCDATA = true, recognizeSelfClosing = true)
            )
            val p = DomUtils.getElementsByTagName("p", doc).first()
            expect(p.attribs["data"]).toBe("hi&bye")
            expect(p.attribs["c"]).toBe("")
            val span = DomUtils.getElementsByTagName("span", doc).first()
            expect(span.attribs["a"]).toBe("1")
            expect(span.attribs["b"]).toBe("")
            expect(DomUtils.textContent(doc)).toContain("&#z &#xz A A")

            // XML non-ASCII / underscore / colon tag names & numeric entities without ';' kept literal
            val xmlDoc = DomHandler.parseDocument(
                "<_ns:Tag\u00E9>&#65 &#x41</_ns:Tag\u00E9>",
                HtmlParserOptions(xmlMode = true)
            )
            val xmlEl = DomUtils.getElementsByTagName("_ns:Tag\u00E9", xmlDoc).first()
            expect(DomUtils.textContent(xmlEl)).toBe("&#65 &#x41")

            // Unterminated rawtext partial closing tag at EOF & default HtmlHandler methods
            val defHandler = DefaultHtmlHandlerCheck()
            val tok = HtmlTokenizer(HtmlParserOptions(), defHandler)
            tok.updateOptions(HtmlParserOptions(decodeEntities = true))
            tok.write("<script>alert(1)</sc")
            tok.end()
            expect(defHandler.ended).toBe(true)
        }
    }

    describe("HtmlParserStream encodings, split multi-byte UTF-8, invalid sequences, and UTF-16LE surrogates") {
        it("decodes ASCII, LATIN1, HEX, and BASE64 streams plus split and invalid UTF-8 sequences") {
            for (enc in listOf(
                KNodeBufferEncoding.ASCII,
                KNodeBufferEncoding.LATIN1,
                KNodeBufferEncoding.HEX,
                KNodeBufferEncoding.BASE64
            )) {
                val loop = KNodeEventLoop()
                val h = DomHandler()
                val stream = HtmlParserStream(h, streamOptions = KNodeStreamOptions(encoding = enc))
                val raw = "<p>ok</p>"
                val buf = when (enc) {
                    KNodeBufferEncoding.HEX,
                    KNodeBufferEncoding.BASE64 -> KNodeBuffer.from(raw, KNodeBufferEncoding.UTF8)
                    else -> KNodeBuffer.from(raw, enc)
                }
                loop.withCurrent {
                    stream.write(buf)
                    stream.end()
                }
                loop.run()
                val expectedText = when (enc) {
                    KNodeBufferEncoding.HEX -> buf.toString(KNodeBufferEncoding.HEX)
                    KNodeBufferEncoding.BASE64 -> buf.toString(KNodeBufferEncoding.BASE64)
                    else -> "ok"
                }
                expect(DomUtils.textContent(h.root)).toBe(expectedText)
            }

            // Invalid UTF-8 sequences (overlong 0xE0 0x80, surrogate 0xED 0xA0, >U+10FFFF 0xF4 0x90, bad 3rd/4th bytes)
            // + valid 2-byte/3-byte/4-byte chars split across 1-byte chunks
            val loop = KNodeEventLoop()
            val h = DomHandler()
            val stream = HtmlParserStream(h, streamOptions = KNodeStreamOptions(encoding = KNodeBufferEncoding.UTF8))
            val testBytes = byteArrayOf(
                0xC3.toByte(), 0xA9.toByte(), // é (2-byte)
                0xE2.toByte(), 0x82.toByte(), 0xAC.toByte(), // € (3-byte)
                0xF0.toByte(), 0x9F.toByte(), 0x98.toByte(), 0x80.toByte(), // 😀 (4-byte)
                0xE0.toByte(), 0x80.toByte(), // invalid 2nd byte for E0
                0xED.toByte(), 0xA0.toByte(), // invalid 2nd byte for ED
                0xF0.toByte(), 0x80.toByte(), // invalid 2nd byte for F0
                0xF4.toByte(), 0x90.toByte(), // invalid 2nd byte for F4
                0xE2.toByte(), 0x82.toByte(), 0x20, // invalid 3rd byte
                0xF0.toByte(), 0x9F.toByte(), 0x98.toByte(), 0x20 // invalid 4th byte
            )
            loop.withCurrent {
                for (b in testBytes) {
                    stream.write(KNodeBuffer.from(byteArrayOf(b)))
                }
                stream.end()
            }
            loop.run()
            val txt = DomUtils.textContent(h.root)
            expect(txt).toContain("\u00E9\u20AC\uD83D\uDE00")
            expect(txt).toContain("\uFFFD")

            // UTF-16LE dangling high surrogate at EOF & non-low surrogate after high surrogate
            val u16Loop = KNodeEventLoop()
            val u16Handler = DomHandler()
            val u16Stream = HtmlParserStream(u16Handler, streamOptions = KNodeStreamOptions(encoding = KNodeBufferEncoding.UTF16LE))
            val u16Bytes = byteArrayOf(
                0x00, 0xD8.toByte(), // high surrogate
                0x41, 0x00, // 'A' (not low surrogate -> flushes high surrogate + 'A')
                0x01, 0xD8.toByte() // dangling high surrogate at EOF
            )
            u16Loop.withCurrent {
                u16Stream.write(KNodeBuffer.from(u16Bytes))
                u16Stream.end()
            }
            u16Loop.run()
            expect(DomUtils.textContent(u16Handler.root)).toContain("A")
        }
    }

    describe("DomUtils list overloads, predicate options, DomNode properties, and DomHandler.onError") {
        it("exercises DomUtils list/predicate/limit/recurse variants and DomNode sibling/child helpers") {
            val doc = DomHandler.parseDocument("<div id='r'><p class='c'>one</p><span id='s'>two</span></div>")
            val nodes = doc.children
            expect(DomUtils.getElementById("s", nodes)?.name).toBe("span")
            expect(DomUtils.getElementsByTagName("p", nodes, recurse = true, limit = 1)).toHaveLength(1)
            expect(DomUtils.getElementsByTagName({ it == "span" }, nodes)).toHaveLength(1)
            expect(DomUtils.getElementsByTagName({ it == "span" }, doc, limit = 1)).toHaveLength(1)
            expect(DomUtils.getElementsByTagType(DomNodeType.TEXT, nodes)).toHaveLength(2)
            expect(DomUtils.getElementsByTagType({ it == DomNodeType.TAG }, nodes)).toHaveLength(3)
            expect(DomUtils.getElements({ it is DomElement && it.name == "p" }, doc)).toHaveLength(1)
            expect(DomUtils.getElements(mapOf("tag_name" to { n: String -> n == "span" }), doc)).toHaveLength(1)
            expect(DomUtils.getElements(mapOf("tag_type" to { t: DomNodeType -> t == DomNodeType.TAG }), doc)).toHaveLength(3)
            expect(DomUtils.getElements(mapOf("tag_contains" to { s: String -> s == "one" }), doc)).toHaveLength(1)
            expect(DomUtils.getElements(mapOf("class" to { v: String? -> v == "c" }), doc)).toHaveLength(1)
            expect(DomUtils.findOne({ it.name == "div" }, doc, recurse = false)).toBeNull()
            expect(DomUtils.textContent(nodes)).toBe("onetwo")

            val div = DomUtils.getElementById("r", doc)!!
            expect(div.name).toBe("div")
            expect(div.parent).toBe(doc)
            expect(div.childNodes.first().type).toBe(DomNodeType.TAG)
            expect(div.childNodes.last().type).toBe(DomNodeType.TAG)
            expect(div.childNodes.first().next).toBe(div.childNodes.last())
            expect(div.childNodes.last().prev).toBe(div.childNodes.first())

            // Deep cloneNode across Document, Element, Text, Comment, Cdata, ProcessingInstruction
            val fullDoc = DomHandler.parseDocument(
                "<?pi test?><box k='v'>txt<!--c--><![CDATA[cd]]></box>",
                HtmlParserOptions(xmlMode = true, recognizeCDATA = true)
            )
            val clonedDoc = fullDoc.cloneNode(recursive = true) as DomDocument
            expect(DomUtils.getOuterHTML(clonedDoc, xmlMode = true))
                .toBe(DomUtils.getOuterHTML(fullDoc, xmlMode = true))
            expect(clonedDoc.children.first().parent).toBe(clonedDoc)
            expect(fullDoc.cloneNode(recursive = false).childNodes).toHaveLength(0)

            // Re-parent & prepend into empty element & replace with already-parented node
            val emptyBox = DomElement("section")
            val moved = DomElement("b")
            DomUtils.prependChild(emptyBox, moved)
            expect(emptyBox.children).toHaveLength(1)
            DomUtils.appendChild(div, moved) // re-parents from emptyBox
            expect(emptyBox.children).toHaveLength(0)
            val pEl = DomUtils.getElementsByTagName("p", div).first()
            DomUtils.replaceElement(pEl, moved) // moves `moved` from div tail to replace pEl
            expect(div.children.first()).toBe(moved)

            var errSeen: Throwable? = null
            val h = DomHandler { err, _ -> errSeen = err }
            h.onError(HtmlParseException("dom-err"))
            expect(errSeen?.message).toBe("dom-err")
            expect(h.dom).toHaveLength(0)
        }
    }
}
