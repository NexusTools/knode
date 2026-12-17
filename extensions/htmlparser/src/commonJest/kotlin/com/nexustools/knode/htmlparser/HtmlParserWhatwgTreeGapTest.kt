package com.nexustools.knode.htmlparser

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeStreamOptions

@JestSuite("HtmlParserWhatwgTreeGap")
val htmlParserWhatwgTreeGapSuite: JestSuiteNode = jestSuite("HtmlParserWhatwgTreeGapTest") {

    it("covers WHATWG template insertion modes, table foster parenting, colgroup/row/cell end tags, and select recovery") {
        val html = """
            <!doctype html>
            <html lang="en">
            </br>
            <head><title>Gap</title></head>
            </p>
            <body id="main">
            <html data-extra="yes"><body class="added">
            <template id="t1"><td>cell</td></template>
            <template id="t2"><tr><td>row</td></tr></template>
            <template id="t3"><col span="2"/></template>
            <template id="t4"><caption>Cap</caption><style>p{}</style><p>body</p></template>
            <table id="tbl">
              foster text
              <caption><span>cap</span></caption>
              <colgroup><col class="c1"/><span>fostered-from-colgroup</span></colgroup>
              <input type="hidden" name="tok" value="1"/>
              <form id="tbl-form"><input name="x"/></form>
              <tbody>
                <tr><th>H1<td>C1</td><td>C2</tr>
                </col></colgroup></tr>
              </tbody>
              </thead>
            </table>
            <select id="sel">
              <optgroup label="g1"><option value="a">A<option value="b">B</optgroup>
              <option value="c"><textarea>ignored</textarea><input type="text"/><img src="x"/></option>
              <hr/>
            </select>
            </body>
            </html>
        """.trimIndent()

        val doc = DomHandler.parseDocument(html, HtmlParserOptions())
        val htmlEl = DomUtils.findOne({ it is DomElement && it.name == "html" }, doc.children) as? DomElement
        expect(htmlEl?.attribs?.get("data-extra")).toBe("yes")
        val bodyEl = DomUtils.findOne({ it is DomElement && it.name == "body" }, doc.children) as? DomElement
        expect(bodyEl?.attribs?.get("class")).toBe("added")

        val tbl = DomUtils.getElementById("tbl", doc.children)
        expect(tbl).toBeNotNull()
        val tdCount = DomUtils.getElementsByTagName("td", doc.children).size
        expect(tdCount >= 2).toBe(true)

        val sel = DomUtils.getElementById("sel", doc.children)
        expect(sel).toBeNotNull()
        val opts = DomUtils.getElementsByTagName("option", sel!!.children)
        expect(opts.size).toBe(3)
    }

    it("covers Adoption Agency Algorithm, active formatting reconstruction, Noah's Ark rule, and foreign SVG/MathML content") {
        val misnested = """
            <html><body>
            <p><b class="x">one<i>two</b>three</i></p>
            <p><a href="#1">first<a href="#2">second</a></a></p>
            <p><b><b><b><b>four</b></b></b></b></p>
            <p><b class="keep">head<div>inside</div>tail</b></p>
            <svg viewBox="0 0 10 10"><g><rect width="5" height="5"/></g><p>breakout</p></svg>
            <math><mi>x</mi><mglyph/><mn>1</mn></math>
            </body></html>
        """.trimIndent()
        val doc = DomHandler.parseDocument(misnested, HtmlParserOptions())
        expect(DomUtils.getElementsByTagName("svg", doc.children).size).toBe(1)
        expect(DomUtils.getElementsByTagName("math", doc.children).size).toBe(1)
        expect(DomUtils.getElementsByTagName("b", doc.children).isNotEmpty()).toBe(true)
        expect(DomUtils.getElementsByTagName("a", doc.children).size >= 2).toBe(true)
    }

    it("covers DomHandler.parseFragment across HTML, table, select, template, rawtext, rcdata, and foreign contexts") {
        expect(DomHandler.parseFragment("<title>Ignored</title>", contextTag = "html").isNotEmpty()).toBe(true)
        expect(DomHandler.parseFragment("<meta charset='utf-8'/>", contextTag = "head").isNotEmpty()).toBe(true)
        expect(DomHandler.parseFragment("<tr><td>A</td></tr>", contextTag = "table").isNotEmpty()).toBe(true)
        expect(DomHandler.parseFragment("<span>C</span>", contextTag = "caption").isNotEmpty()).toBe(true)
        expect(DomHandler.parseFragment("<col span='1'/>", contextTag = "colgroup").isNotEmpty()).toBe(true)
        expect(DomHandler.parseFragment("<tr><td>B</td></tr>", contextTag = "tbody").isNotEmpty()).toBe(true)
        expect(DomHandler.parseFragment("<td>Cell</td>", contextTag = "tr").isNotEmpty()).toBe(true)
        expect(DomHandler.parseFragment("<b>CellBody</b>", contextTag = "td").isNotEmpty()).toBe(true)
        expect(DomHandler.parseFragment("<option>Opt</option>", contextTag = "select").isNotEmpty()).toBe(true)
        expect(DomHandler.parseFragment("<div>Tmp</div>", contextTag = "template").isNotEmpty()).toBe(true)
        expect(DomHandler.parseFragment("a &amp; <b>b</b>", contextTag = "textarea").isNotEmpty()).toBe(true)
        expect(DomHandler.parseFragment("var x = 1 < 2;", contextTag = "script").isNotEmpty()).toBe(true)
        expect(DomHandler.parseFragment("<rect x='1'/>", contextTag = "svg", contextNamespace = "http://www.w3.org/2000/svg").isNotEmpty()).toBe(true)
        expect(DomHandler.parseFragment("<mi>y</mi>", contextTag = "math", contextNamespace = "http://www.w3.org/1998/Math/MathML").isNotEmpty()).toBe(true)
    }

    it("covers HtmlParserStream split UTF-8 and UTF-16LE decoding, DomUtils criteria, XML outerHtml, and HtmlHandler defaults") {
        val handler = DomHandler(HtmlParserOptions(withStartIndices = true, withEndIndices = true, xmlMode = true))
        val stream = HtmlParserStream(handler, HtmlParserOptions(withStartIndices = true, withEndIndices = true, xmlMode = true))

        // 2-byte (é), 3-byte (中), 4-byte (🚀), plus invalid UTF-8 byte 0xFF and valid XML nodes
        val prefix = "<root id='r1' class='a b'><![CDATA[raw&txt]]><?pi data?><!--c--><empty/><txt>".encodeToByteArray()
        val multi = "é中🚀".encodeToByteArray()
        val invalidAndSuffix = byteArrayOf(0xFF.toByte(), 0xE2.toByte(), 0x20.toByte()) + "</txt></root>".encodeToByteArray()

        // Feed byte-by-byte across multi-byte UTF-8 region to hit every boundary split branch
        stream.write(KNodeBuffer.wrap(prefix))
        for (b in multi) {
            stream.write(KNodeBuffer.wrap(byteArrayOf(b)))
        }
        stream.write(KNodeBuffer.wrap(invalidAndSuffix))
        // Also test dangling partial UTF-8 sequence flushed at end on a second stream
        val truncatedStream = HtmlParserStream(DomHandler())
        truncatedStream.write(KNodeBuffer.wrap(byteArrayOf(0xF0.toByte(), 0x9F.toByte())))
        truncatedStream.end().await()

        stream.end().await()

        val root = handler.root
        val r1 = DomUtils.getElementById("r1", root.children)
        expect(r1).toBeNotNull()
        expect(r1?.startIndex != null).toBe(true)
        expect(r1?.endIndex != null).toBe(true)

        val xmlOut = DomUtils.getOuterHTML(root, xmlMode = true)
        expect(xmlOut).toContain("<![CDATA[raw&txt]]>")
        expect(xmlOut).toContain("<empty/>")
        expect(xmlOut).toContain("é中🚀")
        expect(DomUtils.textContent(r1!!)).toContain("é中🚀")
        expect(DomUtils.innerText(r1)).toContain("é中🚀")

        val regexHits = DomUtils.find(
            test = { el -> el is DomElement && el.name == "txt" && el.parent === r1 },
            nodes = root.children,
            recurse = true,
            limit = 5
        )
        expect(regexHits.size).toBe(1)
        expect(
            DomUtils.findAll(
                test = { el -> el.attribs["class"]?.split(' ')?.contains("a") == true },
                nodes = root.children
            ).size
        ).toBe(1)

        // UTF-16LE split odd byte + surrogate pair check
        val utf16Handler = DomHandler()
        val utf16Stream = HtmlParserStream(
            utf16Handler,
            streamOptions = KNodeStreamOptions(encoding = KNodeBufferEncoding.UTF16LE)
        )
        val u16Bytes = KNodeBuffer.from("<p>Hi 🚀</p>", KNodeBufferEncoding.UTF16LE).toByteArray()
        for (b in u16Bytes) {
            utf16Stream.write(KNodeBuffer.wrap(byteArrayOf(b)))
        }
        utf16Stream.end().await()
        expect(DomUtils.textContent(utf16Handler.root)).toContain("Hi 🚀")

        // Base HtmlHandler no-op defaults coverage
        val noopHandler = object : HtmlHandler {}
        noopHandler.onParserInit(HtmlParser(noopHandler))
        noopHandler.onOpenTagName("div")
        noopHandler.onAttribute("k", "v", "\"")
        noopHandler.onProcessingInstruction("xml", "version='1.0'")
        noopHandler.onCdataStart()
        noopHandler.onCdataEnd()
        noopHandler.onError(HtmlParseException("warn"))
    }

    it("covers all WHATWG Html5TreeBuilder insertion modes, foster parenting, AAA innerLoop>3, select recovery, and foreign integration points") {
        // 1. BEFORE_HEAD leading whitespace + text auto-creating head/body, plus end tags before/in/after head
        val headRecoveryNodes = DomHandler.parseFragment("   hello </head><div>after</div>", contextTag = "html")
        expect(headRecoveryNodes.joinToString("") { DomUtils.textContent(it) }).toContain("hello")
        expect(DomUtils.getElementsByTagName("head", headRecoveryNodes).size).toBe(1)
        expect(DomUtils.getElementsByTagName("div", headRecoveryNodes).size).toBe(1)

        val headTextFallbackNodes = DomHandler.parseFragment("<head>  after-ws-text<title>T</title><base href='/'/><noscript>ns</noscript><style>a{}</style><template><div>tmpl</div></template><head/>trailing</head><frameset></frameset><script>var s=1;</script>", contextTag = "html")
        expect(headTextFallbackNodes.joinToString("") { DomUtils.textContent(it) }).toContain("after-ws-text")
        expect(DomUtils.getElementsByTagName("template", headTextFallbackNodes).size).toBe(1)

        val afterHeadEndTagNodes = DomHandler.parseFragment("<head></head>  </br><b>bold</b>", contextTag = "html")
        expect(DomUtils.getElementsByTagName("br", afterHeadEndTagNodes).size).toBe(1)
        expect(DomUtils.getElementsByTagName("b", afterHeadEndTagNodes).size).toBe(1)

        // 2. IN_BODY end-tag recovery (stray </p>, </br>, </form>, </li>, </dd>, </dt>, </h1>..</h6>, <marquee>, <span>, AAA > 3 inner formatting tags & Noah's Ark)
        val bodyEdgeDoc = DomHandler.parseDocument(
            """
            <html><body>
            </p></br>
            <form id="f1"><input name="a"/></form>
            <ul><li>item1<li>item2</ul>
            <dl><dt>term<dd>def</dl>
            <h1>H1</h2><h3>H3</h4>
            <marquee><b>m</b></marquee>
            <div><span>text</p></span></div>
            <p><b><i><u><s><q><span>inline<div>block-break</b></q></s></u></i></p>
            <p><b><b><b><b><b>five-deep</b></b></b></b></b></p>
            </body></html>
            """.trimIndent()
        )
        expect(DomUtils.getElementsByTagName("p", bodyEdgeDoc.children).isNotEmpty()).toBe(true)
        expect(DomUtils.getElementsByTagName("br", bodyEdgeDoc.children).size).toBe(1)
        expect(DomUtils.getElementsByTagName("li", bodyEdgeDoc.children).size).toBe(2)
        expect(DomUtils.getElementsByTagName("dt", bodyEdgeDoc.children).size).toBe(1)
        expect(DomUtils.getElementsByTagName("dd", bodyEdgeDoc.children).size).toBe(1)

        // 3. IN_TABLE, IN_CAPTION, IN_COLUMN_GROUP, IN_TABLE_BODY, IN_ROW, IN_CELL, and template-in-table transitions
        val tableRecoveryDoc = DomHandler.parseDocument(
            """
            <html><body>
            <table>
              <caption>capText<span>inCap</span></caption>
              <colgroup>  nonWsFostered</colgroup>
              <colgroup><col/><div>colgroupDivFoster</colgroup>
              <colgroup><template><col span="3"/></template></colgroup>
              <input type="text" name="fosteredInput"/>
              <form id="tf1"><form id="tf2"></form>
              <script>var t=1;</script>
              <thead><tr><td>hCell<table><tr><td>nestedTable</td></tr></table></td><th>h2</thead>
              <tbody>
                <th>autoTr</th>
                <tr><td>c1<td>c2</tr>
                <div>fosterDivInTableBody</div>
              </tbody>
              <template><td>tCell</td><tr><td>tRow</td></tr><col/><caption>tCap</caption><span>tSpan</span></template>
            </table>
            <table><caption>closedByTable</table>
            <table><tbody><tr><td>closedByTableEnd</table>
            </body></html>
            """.trimIndent()
        )
        expect(DomUtils.getElementsByTagName("table", tableRecoveryDoc.children).size >= 3).toBe(true)
        expect(DomUtils.getElementsByTagName("td", tableRecoveryDoc.children).size >= 5).toBe(true)
        expect(DomUtils.getElementsByTagName("th", tableRecoveryDoc.children).size >= 2).toBe(true)
        expect(DomUtils.textContent(tableRecoveryDoc)).toContain("nonWsFostered")
        expect(DomUtils.textContent(tableRecoveryDoc)).toContain("colgroupDivFoster")

        // 4. IN_SELECT end tags and breakout controls
        val selectDoc = DomHandler.parseDocument(
            """
            <html><body>
            <select>
              <optgroup label="g"><option>1</optgroup>
              <option>2<option>3</option>
              <script>var sel=1;</script>
              <template><option>4</option></template>
              <select><option>nestedIgnored</option></select>
              <keygen/>
            </select>
            <select><option>A<textarea>breaks-select</textarea></select>
            </body></html>
            """.trimIndent()
        )
        expect(DomUtils.getElementsByTagName("select", selectDoc.children).size >= 2).toBe(true)
        expect(DomUtils.getElementsByTagName("textarea", selectDoc.children).size).toBe(1)

        // 5. Foreign SVG/MathML integration points, <font color> breakout, annotation-xml, and mismatched closing tags
        val foreignDoc = DomHandler.parseDocument(
            """
            <html><body>
            <svg>
              <g><path d="M0 0"/></path></g>
              <foreignObject><p>insideForeignObj</p></foreignObject>
              <desc><span>insideDesc</span></desc>
              <title><b>insideTitle</b></title>
              <font color="red">breakoutRed</font>
              <rect/><span>afterMismatchSvg</span>
            </svg>
            <math>
              <mi><b>inMathMi</b></mi>
              <annotation-xml encoding="text/html"><div>htmlInsideMath</div></annotation-xml>
              <annotation-xml encoding="application/mathml+xml"><mrow><mn>42</mn></mrow></annotation-xml>
              <mtext><p>inMtext</p></mtext>
            </math>
            </body></html>
            """.trimIndent()
        )
        expect(DomUtils.textContent(foreignDoc)).toContain("insideForeignObj")
        expect(DomUtils.textContent(foreignDoc)).toContain("breakoutRed")
        expect(DomUtils.textContent(foreignDoc)).toContain("htmlInsideMath")
        expect(DomUtils.getElementsByTagName("mi", foreignDoc.children).size).toBe(1)

        // Foreign fragment root breakout (<svg> root with <font size='3'> and mismatched close tag)
        val svgFrag = DomHandler.parseFragment("<rect/><font size='3'>breakout</font>", contextTag = "svg", contextNamespace = "http://www.w3.org/2000/svg")
        expect(svgFrag.isNotEmpty()).toBe(true)
        val tdFrag = DomHandler.parseFragment("<b>cell</b>", contextTag = "td")
        expect(tdFrag.isNotEmpty()).toBe(true)
        val colgroupFrag = DomHandler.parseFragment("<col/>", contextTag = "colgroup")
        expect(colgroupFrag.isNotEmpty()).toBe(true)
    }
}
