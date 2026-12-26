package com.nexustools.knode.htmlparser

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.loop.KNodeEventLoop
import com.nexustools.knode.modules.stream.KNodeStream

private class RecordingHtmlHandler : HtmlHandler {
    val events = mutableListOf<String>()
    val textChunks = StringBuilder()
    var ended = false
    var resetCount = 0
    var initCount = 0
    var pauseAfterTag: String? = null
    private var attachedParser: HtmlParser? = null

    override fun onParserInit(parser: HtmlParser) {
        attachedParser = parser
        initCount++
    }

    override fun onReset() {
        resetCount++
        events.clear()
        textChunks.clear()
        ended = false
    }

    override fun onOpenTagName(name: String) {
        events.add("openName:$name")
    }

    override fun onAttribute(name: String, value: String, quote: String?) {
        events.add("attr:$name=$value@${quote ?: "none"}")
    }

    override fun onOpenTag(name: String, attribs: Map<String, String>, isImplied: Boolean) {
        val attrStr = attribs.entries.joinToString(",") { "${it.key}=${it.value}" }
        events.add("open:$name[$attrStr](implied=$isImplied)")
        if (pauseAfterTag == name) {
            pauseAfterTag = null
            attachedParser?.pause()
        }
    }

    override fun onText(data: String) {
        textChunks.append(data)
        events.add("text:$data")
    }

    override fun onCloseTag(name: String, isImplied: Boolean) {
        events.add("close:$name(implied=$isImplied)")
    }

    override fun onComment(data: String) {
        events.add("comment:$data")
    }

    override fun onCommentEnd() {
        events.add("commentEnd")
    }

    override fun onCdataStart() {
        events.add("cdataStart")
    }

    override fun onCdataEnd() {
        events.add("cdataEnd")
    }

    override fun onProcessingInstruction(name: String, data: String) {
        events.add("pi:$name|$data")
    }

    override fun onEnd() {
        ended = true
        events.add("end")
    }
}

private fun parseInSingleCharChunks(
    html: String,
    options: HtmlParserOptions = HtmlParserOptions()
): DomDocument {
    val handler = DomHandler(options)
    val parser = HtmlParser(handler, options)
    for (i in 0 until html.length) {
        parser.write(html.substring(i, i + 1))
    }
    parser.end()
    return handler.root
}

@JestSuite("HtmlParser")
val htmlParserSuite = jestSuite("HtmlParser") {
    describe("HtmlEntityDecoder") {
        it("decodes full WHATWG 2125+ named entities including multi-codepoint and astral math symbols") {
            expect(HtmlEntityDecoder.decodeHtml("&amp;&lt;&gt;&quot;&apos;&nbsp;&mdash;&hellip;"))
                .toEqual("&<>\"'\u00A0\u2014\u2026")
            expect(HtmlEntityDecoder.decodeHtml("&CounterClockwiseContourIntegral;"))
                .toEqual("\u2233")
            expect(HtmlEntityDecoder.decodeHtml("&fjlig;")).toEqual("fj")
            expect(HtmlEntityDecoder.decodeHtml("&ngeqq;")).toEqual("\u2267\u0338")
            expect(HtmlEntityDecoder.decodeHtml("&Afr;&aopf;&zscr;"))
                .toEqual("\uD835\uDD04\uD835\uDD52\uD835\uDCCF")
            expect(HtmlEntityDecoder.decodeHtml("&AElig;&aelig;&AMP;&GT;"))
                .toEqual("\u00C6\u00E6&>")
        }

        it("decodes numeric decimal and hex entities with supplementary surrogate pairs") {
            expect(HtmlEntityDecoder.decodeHtml("&#65;&#x42;&#x2713;")).toEqual("AB\u2713")
            expect(HtmlEntityDecoder.decodeHtml("&#128512;")).toEqual("\uD83D\uDE00")
            expect(HtmlEntityDecoder.decodeHtml("&#x1F600;")).toEqual("\uD83D\uDE00")
            expect(HtmlEntityDecoder.decodeHtml("&#x1f680;")).toEqual("\uD83D\uDE80")
        }

        it("applies Windows-1252 C1 remapping for #x80..#x9F and U+FFFD for invalid code points") {
            expect(HtmlEntityDecoder.decodeHtml("&#x80;&#x82;&#x83;&#x84;&#x85;&#x89;&#x8A;&#x8C;&#x8E;"))
                .toEqual("\u20AC\u201A\u0192\u201E\u2026\u2030\u0160\u0152\u017D")
            expect(HtmlEntityDecoder.decodeHtml("&#x91;&#x92;&#x93;&#x94;&#x95;&#x96;&#x97;&#x99;&#x9A;&#x9C;&#x9E;&#x9F;"))
                .toEqual("\u2018\u2019\u201C\u201D\u2022\u2013\u2014\u2122\u0161\u0153\u017E\u0178")
            expect(HtmlEntityDecoder.decodeHtml("&#x81;&#x8D;&#x8F;&#x90;&#x9D;"))
                .toEqual("\u0081\u008D\u008F\u0090\u009D")
            expect(HtmlEntityDecoder.decodeHtml("&#0;&#xD800;&#xDFFF;&#x110000;&#999999999999;"))
                .toEqual("\uFFFD\uFFFD\uFFFD\uFFFD\uFFFD")
        }

        it("supports semicolon-less legacy entities in text and suppresses them before = or alnum in attributes") {
            expect(HtmlEntityDecoder.decodeHtml("&amp &copy &reg &nbsp &aacute &Aacute", inAttribute = false))
                .toEqual("& \u00A9 \u00AE \u00A0 \u00E1 \u00C1")
            expect(HtmlEntityDecoder.decodeHtml("&notit;", inAttribute = false)).toEqual("\u00ACit;")
            expect(HtmlEntityDecoder.decodeHtml("&notin;", inAttribute = false)).toEqual("\u2209")

            expect(HtmlEntityDecoder.decodeHtml("?a=1&copy=2&reg=3&notit=4", inAttribute = true))
                .toEqual("?a=1&copy=2&reg=3&notit=4")
            expect(HtmlEntityDecoder.decodeHtml("?a=1&copy;2&copy 3", inAttribute = true))
                .toEqual("?a=1\u00A92\u00A9 3")
        }

        it("keeps lenient unescaped ampersands and enforces strict XML entity rules in xmlMode") {
            expect(HtmlEntityDecoder.decodeHtml("A & B &unknown; &#; &#x; &"))
                .toEqual("A & B &unknown; &#; &#x; &")
            expect(HtmlEntityDecoder.decodeXml("&amp;&lt;&gt;&quot;&apos;&#65;&#x1F600;"))
                .toEqual("&<>\"'A\uD83D\uDE00")
            expect(HtmlEntityDecoder.decodeXml("&nbsp;&copy&#65;&#x80;"))
                .toEqual("&nbsp;&copyA\u0080")
        }
    }

    describe("Streaming 1-byte chunk boundary invariance") {
        it("produces identical DOM across 1-char streaming splits for tags, attrs, entities, comments, CDATA, and rawtext") {
            val sample = "<!DOCTYPE html>" +
                "<!-- leading comment -->" +
                "<div id=\"root\" class='a b' data-url=https://example.com/?a=1&copy=2&amp;ok=1 disabled>" +
                "<span title=\"&copy right &amp; &CounterClockwiseContourIntegral;\">&#128512; &notit; & &amp</span>" +
                "<script>if (a < b) { const x = '</scripture>'; }</script>" +
                "<style>body > p { content: \"&amp; <div>\"; }</style>" +
                "<textarea><p>literal &amp; &copy</p></textarea>" +
                "<title>Title &mdash; <b>ignored</b></title>" +
                "<xmp><span>raw &amp; xmp</span></xmp>" +
                "<svg viewBox=\"0 0 10 10\"><path d=\"M0 0\"/><![CDATA[a < b & c ] ]]]]></svg>" +
                "<!----><!--ab--!><!--c---></div>"

            val options = HtmlParserOptions(
                recognizeCDATA = true,
                withStartIndices = true,
                withEndIndices = true
            )
            val fullDoc = DomHandler.parseDocument(sample, options)
            val streamedDoc = parseInSingleCharChunks(sample, options)

            expect(DomUtils.getOuterHTML(streamedDoc)).toEqual(DomUtils.getOuterHTML(fullDoc))

            val span = DomUtils.findOne({ it.name == "span" }, streamedDoc)
            expect(span).toBeNotNull()
            expect(DomUtils.textContent(span!!)).toEqual("\uD83D\uDE00 \u00ACit; & &")
            expect(span.attribs["title"]).toEqual("\u00A9 right & \u2233")

            val rootDiv = DomUtils.getElementById("root", streamedDoc)
            expect(rootDiv).toBeNotNull()
            expect(rootDiv!!.attribs["data-url"]).toEqual("https://example.com/?a=1&copy=2&ok=1")
            expect(DomUtils.hasAttrib(rootDiv, "disabled")).toBe(true)
            expect(DomUtils.getAttributeValue(rootDiv, "disabled")).toEqual("")

            val scriptEl = DomUtils.getElementsByTagName("script", streamedDoc).first()
            expect(scriptEl.type).toBe(DomNodeType.SCRIPT)
            expect(DomUtils.textContent(scriptEl))
                .toEqual("if (a < b) { const x = '</scripture>'; }")

            val styleEl = DomUtils.getElementsByTagName("style", streamedDoc).first()
            expect(styleEl.type).toBe(DomNodeType.STYLE)
            expect(DomUtils.textContent(styleEl))
                .toEqual("body > p { content: \"&amp; <div>\"; }")

            val textareaEl = DomUtils.getElementsByTagName("textarea", streamedDoc).first()
            expect(textareaEl.children).toHaveLength(1)
            expect(DomUtils.textContent(textareaEl))
                .toEqual("<p>literal & \u00A9</p>")

            val titleEl = DomUtils.getElementsByTagName("title", streamedDoc).first()
            expect(titleEl.children).toHaveLength(1)
            expect(DomUtils.textContent(titleEl))
                .toEqual("Title \u2014 <b>ignored</b>")

            val xmpEl = DomUtils.getElementsByTagName("xmp", streamedDoc).first()
            expect(DomUtils.textContent(xmpEl)).toEqual("<span>raw &amp; xmp</span>")

            val cdataNodes = DomUtils.getElementsByTagType(DomNodeType.CDATA, streamedDoc)
            expect(cdataNodes).toHaveLength(1)
            expect(DomUtils.textContent(cdataNodes.first())).toEqual("a < b & c ] ]]")

            val comments = DomUtils.getElementsByTagType(DomNodeType.COMMENT, streamedDoc)
                .map { (it as DomComment).data }
            expect(comments).toEqual(listOf(" leading comment ", "", "ab", "c-"))
        }

        it("supports pause(), chunk queuing while paused, resume(), and reset()") {
            val handler = RecordingHtmlHandler()
            handler.pauseAfterTag = "p"
            val parser = HtmlParser(handler)

            parser.write("<div><p>hello</p>")
            expect(handler.events).toContain("open:p[](implied=false)")
            expect(handler.events).not.toContain("text:hello")

            parser.write("<span>after</span></div>")
            expect(handler.ended).toBe(false)
            expect(handler.textChunks.toString()).toEqual("")

            parser.end()
            expect(handler.ended).toBe(false)

            parser.resume()
            expect(handler.ended).toBe(true)
            expect(handler.textChunks.toString()).toEqual("helloafter")

            parser.reset()
            expect(handler.resetCount).toBe(1)
            expect(handler.initCount).toBe(2)
            parser.parseComplete("<b>ok</b>")
            expect(handler.ended).toBe(true)
            expect(handler.textChunks.toString()).toEqual("ok")
        }
    }

    describe("Void elements, implied closing tags, and XML mode") {
        it("treats all 16 HTML void elements as self-closing without swallowing siblings") {
            val voidTags = listOf(
                "area", "base", "basefont", "br", "col", "embed", "frame", "hr",
                "img", "input", "link", "meta", "param", "source", "track", "wbr"
            )
            val html = "<div>" + voidTags.joinToString("") { "<$it id=\"v-$it\">" } + "<p>tail</p></div>"
            val doc = DomHandler.parseDocument(html)
            val div = DomUtils.getElementsByTagName("div", doc).first()
            expect(div.children).toHaveLength(voidTags.size + 1)
            for ((idx, tag) in voidTags.withIndex()) {
                val child = div.children[idx] as DomElement
                expect(child.name).toEqual(tag)
                expect(child.children).toHaveLength(0)
            }
            expect((div.children.last() as DomElement).name).toEqual("p")
        }

        it("auto-closes implied tags (<p>, <li>, <dt>, <dd>, <tr>, <td>, <th>, <option>, <optgroup>, <colgroup>, <thead/tbody/tfoot>)") {
            val html = "<p>P1<p>P2<div>D1</div>" +
                "<ul><li>L1<ul><li>Nested</li></ul><li>L2</ul>" +
                "<dl><dt>T1<dd>D1<dt>T2<dd>D2</dl>" +
                "<select><optgroup label=\"A\"><option>1<option>2<optgroup label=\"B\"><option>3</select>" +
                "<table><colgroup><col><col><thead><tr><th>H1<th>H2<tbody><tr><td>C1<td>C2<tfoot><tr><td>F1</table>"

            val recorder = RecordingHtmlHandler()
            HtmlParser(recorder).parseComplete(html)
            expect(recorder.events).toContain("close:p(implied=true)")
            expect(recorder.events).toContain("close:li(implied=true)")
            expect(recorder.events).toContain("close:dt(implied=true)")
            expect(recorder.events).toContain("close:dd(implied=true)")
            expect(recorder.events).toContain("close:option(implied=true)")
            expect(recorder.events).toContain("close:optgroup(implied=true)")
            expect(recorder.events).toContain("close:colgroup(implied=true)")
            expect(recorder.events).toContain("close:thead(implied=true)")
            expect(recorder.events).toContain("close:tbody(implied=true)")
            expect(recorder.events).toContain("close:tr(implied=true)")
            expect(recorder.events).toContain("close:th(implied=true)")
            expect(recorder.events).toContain("close:td(implied=true)")

            val doc = DomHandler.parseDocument(html)
            val ul = DomUtils.getElementsByTagName("ul", doc).first()
            expect(ul.children).toHaveLength(2)
            val firstLi = ul.children[0] as DomElement
            expect(firstLi.children).toHaveLength(2)

            val select = DomUtils.getElementsByTagName("select", doc).first()
            expect(select.children).toHaveLength(2)
            expect((select.children[0] as DomElement).children).toHaveLength(2)

            val table = DomUtils.getElementsByTagName("table", doc).first()
            expect(table.children.map { (it as DomElement).name })
                .toEqual(listOf("colgroup", "thead", "tbody", "tfoot"))
        }

        it("enforces XML mode case sensitivity, self-closing, processing instructions, and decodeEntities=false") {
            val xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<SvgRoot viewBox=\"0 0 100 100\">" +
                "<linearGradient id=\"g1\"/>" +
                "<br>inside-br</br>" +
                "<CaseMismatch></casemismatch></CaseMismatch>" +
                "<RawAmp>&amp;</RawAmp>" +
                "</SvgRoot>"

            val xmlOpts = HtmlParserOptions(xmlMode = true)
            val xmlDoc = DomHandler.parseDocument(xml, xmlOpts)
            val pi = xmlDoc.children.first() as DomProcessingInstruction
            expect(pi.type).toBe(DomNodeType.DIRECTIVE)
            expect(pi.name).toEqual("?xml")
            expect(pi.data).toEqual("?xml version=\"1.0\" encoding=\"UTF-8\"?")

            val svgRoot = xmlDoc.children[1] as DomElement
            expect(svgRoot.name).toEqual("SvgRoot")
            expect(svgRoot.attribs["viewBox"]).toEqual("0 0 100 100")

            val grad = DomUtils.getElementById("g1", xmlDoc)
            expect(grad).toBeNotNull()
            expect(grad!!.name).toEqual("linearGradient")

            val br = DomUtils.getElementsByTagName("br", xmlDoc).first()
            expect(DomUtils.textContent(br)).toEqual("inside-br")

            val caseEl = DomUtils.getElementsByTagName("CaseMismatch", xmlDoc).first()
            expect(caseEl).toBeNotNull()
            val rawAmp = DomUtils.getElementsByTagName("RawAmp", xmlDoc).first()
            expect(DomUtils.textContent(rawAmp)).toEqual("&")
            expect(DomUtils.getOuterHTML(rawAmp, xmlMode = true)).toEqual("<RawAmp>&amp;</RawAmp>")

            val noDecodeDoc = DomHandler.parseDocument(
                "<p title=\"&amp;\">&amp;</p>",
                HtmlParserOptions(decodeEntities = false)
            )
            val p = DomUtils.getElementsByTagName("p", noDecodeDoc).first()
            expect(p.attribs["title"]).toEqual("&amp;")
            expect(DomUtils.textContent(p)).toEqual("&amp;")
        }
    }

    describe("DomHandler, startIndex/endIndex, DomUtils, and HtmlParserStream") {
        it("populates parent/child/prev/next pointers and accurate startIndex/endIndex") {
            val html = "<div id=\"a\">hi</div><!--c-->"
            val doc = DomHandler.parseDocument(
                html,
                HtmlParserOptions(withStartIndices = true, withEndIndices = true)
            )
            expect(doc.children).toHaveLength(2)
            val div = doc.children[0] as DomElement
            val comment = doc.children[1] as DomComment

            expect(div.parent).toBe(doc)
            expect(div.prev).toBeNull()
            expect(div.next).toBe(comment)
            expect(comment.parent).toBe(doc)
            expect(comment.prev).toBe(div)
            expect(comment.next).toBeNull()

            expect(div.startIndex).toEqual(0)
            expect(div.endIndex).toEqual(19)
            val text = div.children[0] as DomText
            expect(text.startIndex).toEqual(12)
            expect(text.endIndex).toEqual(13)
            expect(comment.startIndex).toEqual(20)
            expect(comment.endIndex).toEqual(27)
        }

        it("supports all DomUtils query, serialization, and tree mutation operations") {
            val html = "<section id=\"s\">" +
                "<h1 class=\"title\">Hello</h1>" +
                "<style>.a{}</style><script>var k=1;</script>" +
                "<p id=\"p1\" class=\"body\"> World &amp; Sun</p>" +
                "</section>"
            val doc = DomHandler.parseDocument(html)
            val section = DomUtils.getElementById("s", doc)!!
            expect(DomUtils.getElementsByTagName("*", section)).toHaveLength(5)
            expect(DomUtils.getElements(mapOf("tag_name" to "p", "class" to "body"), doc)).toHaveLength(1)
            expect(DomUtils.find({ it is DomText && "Sun" in it.data }, doc)).toHaveLength(1)
            expect(DomUtils.findAll({ it.attribs.containsKey("id") }, doc)).toHaveLength(2)

            expect(DomUtils.textContent(section)).toEqual("Hello.a{}var k=1; World & Sun")
            expect(DomUtils.innerText(section)).toEqual("Hello World & Sun")
            expect(DomUtils.getInnerHTML(DomUtils.getElementById("p1", doc)!!))
                .toEqual(" World &amp; Sun")

            val added = DomElement("span", linkedMapOf("id" to "new-span"))
            DomUtils.appendChild(added, DomText("X"))
            DomUtils.prependChild(section, added)
            expect(section.children.first()).toBe(added)
            expect(added.prev).toBeNull()
            expect(added.next?.parent).toBe(section)

            val replacement = DomElement("em", linkedMapOf("id" to "rep"))
            DomUtils.replaceElement(added, replacement)
            expect(added.parent).toBeNull()
            expect(added.next).toBeNull()
            expect(section.children.first()).toBe(replacement)
            expect(replacement.next?.prev).toBe(replacement)

            DomUtils.removeElement(replacement)
            expect(DomUtils.getElementById("rep", doc)).toBeNull()
            expect(section.children.first().prev).toBeNull()
        }

        it("streams 1-byte UTF-8 KNodeBuffer chunks and Readable.pipe through HtmlParserStream") {
            val loop1 = KNodeEventLoop()
            val domHandler1 = DomHandler()
            val stream1 = HtmlParserStream(domHandler1)
            var finished1 = false
            val payloadBytes = KNodeBuffer.from("<div class=\"ok\">Hello \uD83D\uDE00 &amp; Stream</div>")

            loop1.withCurrent {
                stream1.onFinish { finished1 = true }
                for (i in 0 until payloadBytes.length) {
                    stream1.write(payloadBytes.subarray(i, i + 1))
                }
                stream1.end()
            }
            loop1.run()

            expect(finished1).toBe(true)
            val div = DomUtils.getElementsByTagName("div", domHandler1.root).first()
            expect(div.attribs["class"]).toEqual("ok")
            expect(DomUtils.textContent(div)).toEqual("Hello \uD83D\uDE00 & Stream")

            val loop2 = KNodeEventLoop()
            val domHandler2 = DomHandler()
            val stream2 = HtmlParserStream(domHandler2)
            var pipedBytes = -1L
            var pipeErr: Throwable? = null
            val pipePromise = loop2.withCurrent {
                val src = KNodeStream.readableFromBuffer(
                    KNodeBuffer.from("<article><h1>Piped &mdash; HTML</h1></article>")
                )
                src.pipe(stream2)
                    .then {
                        pipedBytes = it
                        it
                    }
                    .catchError {
                        pipeErr = it
                        -1L
                    }
            }
            loop2.run()
            pipePromise.await()

            expect(pipeErr).toBeNull()
            expect(pipedBytes).toEqual(46L)
            val h1 = DomUtils.getElementsByTagName("h1", domHandler2.root).first()
            expect(DomUtils.textContent(h1)).toEqual("Piped \u2014 HTML")
        }
    }

    describe("WHATWG HTML5 tokenizer normalization, bogus comments, fragments, foster parenting, and adoption agency") {
        it("normalizes CR/CRLF to LF and turns HTML PIs and HTML-namespace CDATA into bogus comments") {
            val crDoc = DomHandler.parseDocument("a\r\nb\rc<a href=\"1\r\n2\r3\"></a>")
            val crText = crDoc.children.first() as DomText
            expect(crText.data).toEqual("a\nb\nc")
            val link = crDoc.children[1] as DomElement
            expect(link.attribs["href"]).toEqual("1\n2\n3")

            val piDoc = DomHandler.parseDocument("<?import namespace=\"foo\" implementation=\"#bar\">")
            val piComment = piDoc.children.single() as DomComment
            expect(piComment.data).toEqual("?import namespace=\"foo\" implementation=\"#bar\"")

            val htmlCdataDoc = DomHandler.parseDocument("<div><![CDATA[x]]></div>")
            val div = htmlCdataDoc.children.single() as DomElement
            val cdataComment = div.children.single() as DomComment
            expect(cdataComment.data).toEqual("[CDATA[x]]")

            val foreignCdataDoc = DomHandler.parseDocument("<svg><![CDATA[x]]></svg><math><![CDATA[y]]></math>")
            val svg = foreignCdataDoc.children[0] as DomElement
            val math = foreignCdataDoc.children[1] as DomElement
            expect(svg.children.single().type).toBe(DomNodeType.CDATA)
            expect(DomUtils.textContent(svg)).toEqual("x")
            expect(math.children.single().type).toBe(DomNodeType.CDATA)
            expect(DomUtils.textContent(math)).toEqual("y")
        }

        it("supports fragment context parsing for html root and table colgroup wrapping") {
            val htmlKids = DomHandler.parseFragment("", contextTag = "html")
            expect(htmlKids.map { (it as DomElement).name }).toEqual(listOf("head", "body"))

            val tableKids = DomHandler.parseFragment("<col>", contextTag = "table")
            expect(tableKids).toHaveLength(1)
            val colgroup = tableKids.single() as DomElement
            expect(colgroup.name).toEqual("colgroup")
            expect((colgroup.children.single() as DomElement).name).toEqual("col")
        }

        it("foster-parents non-table content before table while keeping form and hidden input inside") {
            val doc = DomHandler.parseDocument(
                "<div><table><form><input type=hidden><input></form><div></div></table></div>"
            )
            val rootDiv = doc.children.single() as DomElement
            expect(rootDiv.children).toHaveLength(3)
            expect((rootDiv.children[0] as DomElement).name).toEqual("input")
            expect((rootDiv.children[1] as DomElement).name).toEqual("div")
            val table = rootDiv.children[2] as DomElement
            expect(table.name).toEqual("table")
            expect(table.children).toHaveLength(2)
            val form = table.children[0] as DomElement
            expect(form.name).toEqual("form")
            expect(form.children).toHaveLength(0)
            val hiddenInput = table.children[1] as DomElement
            expect(hiddenInput.name).toEqual("input")
            expect(hiddenInput.attribs["type"]).toEqual("hidden")
        }

        it("runs the WHATWG Adoption Agency Algorithm on misnested formatting tags") {
            val doc = DomHandler.parseDocument("<div><i>A<b>B<p></i>C</b>D</div>")
            val rootDiv = doc.children.single() as DomElement
            expect(rootDiv.children).toHaveLength(3)

            val firstI = rootDiv.children[0] as DomElement
            expect(firstI.name).toEqual("i")
            expect(firstI.children).toHaveLength(2)
            expect((firstI.children[0] as DomText).data).toEqual("A")
            val innerB = firstI.children[1] as DomElement
            expect(innerB.name).toEqual("b")
            expect((innerB.children.single() as DomText).data).toEqual("B")

            val emptyB = rootDiv.children[1] as DomElement
            expect(emptyB.name).toEqual("b")
            expect(emptyB.children).toHaveLength(0)

            val p = rootDiv.children[2] as DomElement
            expect(p.name).toEqual("p")
            expect(p.children).toHaveLength(2)
            val adoptedB = p.children[0] as DomElement
            expect(adoptedB.name).toEqual("b")
            expect(adoptedB.children).toHaveLength(2)
            val adoptedI = adoptedB.children[0] as DomElement
            expect(adoptedI.name).toEqual("i")
            expect(adoptedI.children).toHaveLength(0)
            expect((adoptedB.children[1] as DomText).data).toEqual("C")
            expect((p.children[1] as DomText).data).toEqual("D")
        }
    }
}
