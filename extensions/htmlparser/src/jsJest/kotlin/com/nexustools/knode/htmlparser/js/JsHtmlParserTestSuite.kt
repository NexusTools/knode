package com.nexustools.knode.htmlparser.js

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite
import org.khronos.webgl.Uint8Array

@JestSuite("JsHtmlParser")
val jsHtmlParserTestSuite = jestSuite("JsHtmlParser") {
    describe("HTML5 parsing, DomHandler, and DomNode wrappers") {
        it("parses forgiving HTML5 documents and maintains WeakMap wrapper identity and raw accessors") {
            val doc = JsHtmlParser.parseDocument(
                "<div id=\"root\" data-role=\"main\"><p>First<p class=\"lead\">Hello &amp; &mdash; &#x1F600;<br><span>End</span></div>"
            )
            expect(doc.type).toEqual(JsDomNodeType.ROOT)
            expect(doc.rawDocument.children.size).toEqual(1)
            expect(doc.raw === doc.rawDocument).toBe(true)

            val root = JsDomUtils.getElementById("root", doc)
            expect(root).not.toBeNull()
            expect(root!!.name).toEqual("div")
            expect(root.rawElement === root.raw).toBe(true)
            expect(root === doc.children[0]).toBe(true)
            expect(root.children[0].parent === root).toBe(true)

            val pTags = JsDomUtils.getElementsByTagName("p", doc)
            expect(pTags.size).toEqual(2)
            expect(JsDomUtils.textContent(pTags[0])).toEqual("First")
            expect(JsDomUtils.getAttributeValue(pTags[1], "class")).toEqual("lead")
            expect(JsDomUtils.textContent(pTags[1])).toEqual("Hello & \u2014 \uD83D\uDE00End")

            // Live Proxy attribs synchronization
            root.attribs["data-extra"] = "yes"
            expect(JsDomUtils.hasAttrib(root, "data-extra")).toBe(true)
            expect(JsDomUtils.getAttributeValue(root, "data-extra")).toEqual("yes")
            js("delete root.attribs['data-role']")
            expect(JsDomUtils.hasAttrib(root, "data-role")).toBe(false)
        }

        it("supports DomHandler callback, parseFragment, startIndex/endIndex, and pause/resume/reset") {
            var callbackNodes: Array<JsDomNode> = emptyArray()
            var callbackErr: JsHtmlParseException? = null
            val opts = js("({ withStartIndices: true, withEndIndices: true })")
            val handler = JsDomHandler(opts) { err, nodes ->
                callbackErr = err
                callbackNodes = nodes
            }
            val parser = JsHtmlParser(handler, opts)
            parser.write("<section><p>One</p>")
            parser.pause()
            parser.write("<p>Two</p>")
            parser.resume()
            parser.end("</section>")

            expect(callbackErr).toBeNull()
            expect(callbackNodes.size).toEqual(1)
            val section = callbackNodes[0] as JsDomElement
            expect(section.startIndex).toEqual(0)
            expect(section.children.size).toEqual(2)

            val fragment = JsDomHandler.parseFragment("<td>Cell A</td><td>Cell B</td>", contextTag = "tr")
            expect(fragment.size).toEqual(2)
            expect((fragment[0] as JsDomElement).name).toEqual("td")
            expect(JsDomUtils.textContent(fragment[1])).toEqual("Cell B")

            parser.reset()
            parser.parseComplete("<b>Fresh</b>")
            expect(JsDomUtils.getOuterHTML(handler.root)).toEqual("<b>Fresh</b>")
        }
    }

    describe("Strict XML mode, CDATA, namespaces, comments, and processing instructions") {
        it("parses strict XML with case-sensitive tags/attributes, namespaces, PI, comments, and CDATA") {
            val xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" +
                "<!-- header comment -->" +
                "<PkgRoot xmlns:r=\"urn:rel\" r:Version=\"1.0\">" +
                "<SelfItem Key=\"Val\"/>" +
                "<![CDATA[<raw>&amp;data</raw>]]>" +
                "</PkgRoot>"
            val doc = JsHtmlParser.parseXml(xml)

            val directives = JsDomUtils.getElementsByTagType(JsDomNodeType.DIRECTIVE, doc)
            expect(directives.size).toEqual(1)
            val pi = directives[0] as JsDomProcessingInstruction
            expect(pi.name).toEqual("?xml")

            val comments = JsDomUtils.getElementsByTagType(JsDomNodeType.COMMENT, doc)
            expect(comments.size).toEqual(1)
            expect((comments[0] as JsDomComment).data).toEqual(" header comment ")

            val roots = JsDomUtils.getElementsByTagName("PkgRoot", doc)
            expect(roots.size).toEqual(1)
            expect(roots[0].attribs["xmlns:r"]).toEqual("urn:rel")
            expect(roots[0].attribs["r:Version"]).toEqual("1.0")

            val selfItems = JsDomUtils.getElementsByTagName("SelfItem", doc)
            expect(selfItems.size).toEqual(1)
            expect(selfItems[0].attribs["Key"]).toEqual("Val")

            val cdataList = JsDomUtils.getElementsByTagType(JsDomNodeType.CDATA, doc)
            expect(cdataList.size).toEqual(1)
            val cdata = cdataList[0] as JsDomCdata
            expect(cdata.children.size).toEqual(1)
            expect(JsDomUtils.textContent(cdata)).toEqual("<raw>&amp;data</raw>")

            val serialized = JsDomUtils.getOuterHTML(doc, xmlMode = true)
            expect(serialized).toContain("<SelfItem Key=\"Val\"/>")
            expect(serialized).toContain("<![CDATA[<raw>&amp;data</raw>]]>")
        }
    }

    describe("DomUtils queries, serialization, and DOM tree mutations") {
        it("queries nodes with options objects, regexes, predicates, and mutates DOM links") {
            val doc = JsHtmlParser.parseDocument(
                "<main><ul id=\"list\"><li class=\"item active\">One</li><li class=\"item\">Two</li></ul><script>const x = 1;</script></main>"
            )
            expect(JsDomUtils.isTag(doc)).toBe(false)
            val ul = JsDomUtils.getElementById("list", doc)!!
            expect(JsDomUtils.isTag(ul)).toBe(true)

            val queryOpts = js("({ tag_name: 'li', class: /active/ })")
            val activeItems = JsDomUtils.getElements(queryOpts, doc)
            expect(activeItems.size).toEqual(1)
            expect(JsDomUtils.textContent(activeItems[0])).toEqual("One")

            val byPredicate = JsDomUtils.findAll({ el -> el.name == "li" }, doc)
            expect(byPredicate.size).toEqual(2)
            val firstLi = JsDomUtils.findOne({ el -> el.name == "li" }, doc)!!
            expect(firstLi === byPredicate[0]).toBe(true)

            // innerText excludes <script> while textContent includes it
            expect(JsDomUtils.innerText(doc)).toEqual("OneTwo")
            expect(JsDomUtils.textContent(doc)).toEqual("OneTwoconst x = 1;")

            // Tree mutations & cloneNode
            val added = JsDomElement("li", js("({ class: 'item' })"), arrayOf(JsDomText("Three")))
            JsDomUtils.appendChild(ul, added)
            val prepended = JsDomElement("li", js("({ class: 'item' })"), arrayOf(JsDomText("Zero")))
            JsDomUtils.prependChild(ul, prepended)
            val inserted = JsDomElement("li", js("({ class: 'item' })"), arrayOf(JsDomText("Mid")))
            JsDomUtils.insertBefore(ul, inserted, added)

            expect(JsDomUtils.innerText(ul)).toEqual("ZeroOneTwoMidThree")
            val cloned = inserted.cloneNode(recursive = true) as JsDomElement
            expect(cloned.parent).toBeNull()
            expect(JsDomUtils.textContent(cloned)).toEqual("Mid")

            val replacement = JsDomElement("li", null, arrayOf(JsDomText("Replaced")))
            JsDomUtils.replaceElement(inserted, replacement)
            JsDomUtils.removeElement(prepended)
            expect(JsDomUtils.innerText(ul)).toEqual("OneTwoReplacedThree")
            expect(JsDomUtils.getInnerHTML(ul)).toContain("<li>Replaced</li>")
        }
    }

    describe("HtmlParserStream, HtmlTokenizer, HtmlHandler, and HtmlEntityDecoder") {
        it("decodes split multi-byte UTF-8 Uint8Array and UTF-16LE chunks through HtmlParserStream") {
            val domHandler = JsDomHandler()
            val stream = JsHtmlParserStream(domHandler)
            var finishEventFired = false
            var closeEventFired = false
            var unpipeSeen = false
            stream.on("finish", { finishEventFired = true })
            stream.once("close", { closeEventFired = true })
            stream.on("unpipe", { src: dynamic, opts: dynamic ->
                unpipeSeen = (src == "src" && opts?.hasUnpiped == true)
            })
            val dynStream: dynamic = stream
            expect(dynStream.emit("unpipe", "src", js("({ hasUnpiped: true })")) as Boolean).toBe(true)
            expect(unpipeSeen).toBe(true)

            val html = "<div id=\"stream\">\uD83D\uDE00 &mdash; Stream</div>"
            val utf8Bytes = encodeUtf8(html)
            for (i in 0 until utf8Bytes.length) {
                val slice = Uint8Array(utf8Bytes.buffer, utf8Bytes.byteOffset + i, 1)
                expect(stream.write(slice)).toBe(true)
            }
            var endCallbackRan = false
            stream.end({ endCallbackRan = true })
            expect(stream.writableEnded).toBe(true)
            expect(stream.writable).toBe(false)

            val div = JsDomUtils.getElementById("stream", domHandler.root)!!
            expect(JsDomUtils.textContent(div)).toEqual("\uD83D\uDE00 \u2014 Stream")

            // Drain microtask queue for finish/close assertions
            awaitMicrotasks()
            expect(stream.writableFinished).toBe(true)
            expect(finishEventFired).toBe(true)
            expect(closeEventFired).toBe(true)
            expect(endCallbackRan).toBe(true)

            // Write after end throws JsHtmlParseException
            expect { stream.write("more") }.toThrow()
        }

        it("supports UTF-16LE stream decoding across odd byte and surrogate boundaries") {
            val handler = JsDomHandler()
            val stream = JsHtmlParserStream(handler, null, js("({ encoding: 'utf16le' })"))
            val text = "<p>\uD83D\uDE00</p>"
            val bytes = Uint8Array(text.length * 2)
            val dyn: dynamic = bytes
            for (i in 0 until text.length) {
                val code = text[i].code
                dyn[i * 2] = code and 0xFF
                dyn[i * 2 + 1] = (code ushr 8) and 0xFF
            }
            for (i in 0 until bytes.length) {
                stream.write(Uint8Array(bytes.buffer, bytes.byteOffset + i, 1))
            }
            stream.end()
            expect(JsDomUtils.textContent(handler.root)).toEqual("\uD83D\uDE00")
        }

        it("streams low-level tokens via HtmlTokenizer, HtmlTokenizerCallbacks, HtmlHandler, and HtmlEntityDecoder") {
            val events = mutableListOf<String>()
            val callbacks = object : JsHtmlTokenizerCallbacks() {
                override fun onOpenTagName(name: String, startIndex: Int, endIndex: Int) {
                    events.add("openName:$name@$startIndex..$endIndex")
                }

                override fun onAttribName(name: String, startIndex: Int) {
                    events.add("attrName:$name")
                }

                override fun onAttribData(data: String) {
                    events.add("attrData:$data")
                }

                override fun onAttribEnd(quote: String?, endIndex: Int) {
                    events.add("attrEnd:$quote")
                }

                override fun onOpenTagEnd(endIndex: Int) {
                    events.add("openEnd")
                }

                override fun onText(data: String, startIndex: Int, endIndex: Int) {
                    events.add("text:$data")
                }

                override fun onCloseTag(name: String, startIndex: Int, endIndex: Int) {
                    events.add("close:$name")
                }

                override fun onEnd() {
                    events.add("end")
                }
            }
            val tokenizer = JsHtmlTokenizer(js("({ decodeEntities: true })"), callbacks)
            tokenizer.write("<a href=\"/x?a=1&amp;b=2\">Go &rarr;</a>")
            tokenizer.end()

            expect(events.joinToString("|")).toEqual(
                "openName:a@0..2|attrName:href|attrData:/x?a=1|attrData:&b=2|attrEnd:\"|openEnd|text:Go |text:\u2192|close:a|end"
            )
            expect { tokenizer.write("after") }.toThrow()

            val handlerEvents = mutableListOf<String>()
            val customHandler = object : JsHtmlHandler() {
                override fun onOpenTag(name: String, attribs: dynamic, isImplied: Boolean) {
                    handlerEvents.add("open:$name:${attribs.id}")
                }

                override fun onText(data: String) {
                    handlerEvents.add("text:$data")
                }
            }
            val parser = JsHtmlParser(customHandler)
            parser.parseComplete("<span id=\"h\">ok</span>")
            expect(handlerEvents.joinToString("|")).toEqual("open:span:h|text:ok")

            expect(JsHtmlEntityDecoder.decodeHtml("&amp;&mdash;&copy;&#x1F600;"))
                .toEqual("&\u2014\u00A9\uD83D\uDE00")
            expect(JsHtmlEntityDecoder.decodeXml("&lt;&gt;&amp;&apos;&quot;")).toEqual("<>&'\"")
            expect(JsHtmlEntityDecoder.decodeNamedEntity("nbsp;")).toEqual("\u00A0")
            expect(JsHtmlEntityDecoder.decodeCodePoint(0x80, applyHtmlC1Remap = true)).toEqual("\u20AC")
            expect(JsHtmlEntityDecoder.escapeText("a & b < c > d")).toEqual("a &amp; b &lt; c &gt; d")
            expect(JsHtmlEntityDecoder.escapeAttribute("a&\"b")).toEqual("a&amp;&quot;b")
        }
    }
}

private fun encodeUtf8(value: String): Uint8Array {
    val encoder: dynamic = js("new TextEncoder()")
    return encoder.encode(value).unsafeCast<Uint8Array>()
}

private suspend fun awaitMicrotasks() {
    kotlin.coroutines.suspendCoroutine<Unit> { cont ->
        val resumeFn: () -> Unit = { cont.resumeWith(Result.success(Unit)) }
        js("Promise.resolve().then(function() { return Promise.resolve(); }).then(resumeFn)")
    }
}
