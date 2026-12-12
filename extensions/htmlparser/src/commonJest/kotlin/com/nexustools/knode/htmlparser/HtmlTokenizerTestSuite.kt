package com.nexustools.knode.htmlparser

import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

private class TokenizerRecorder : HtmlHandler {
    val events = mutableListOf<String>()
    var ended = false

    override fun onOpenTagName(name: String) {
        events.add("openName:$name")
    }

    override fun onAttribute(name: String, value: String, quote: String?) {
        events.add("attr:$name=$value@${quote ?: "none"}")
    }

    override fun onOpenTag(name: String, attribs: Map<String, String>, isImplied: Boolean) {
        val attrs = attribs.entries.joinToString(",") { "${it.key}=${it.value}" }
        events.add("open:$name[$attrs]")
    }

    override fun onText(data: String) {
        events.add("text:$data")
    }

    override fun onCloseTag(name: String, isImplied: Boolean) {
        events.add("close:$name")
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

@JestSuite
val htmlTokenizerSuite = jestSuite("HtmlTokenizerDirect") {
    describe("Direct HtmlTokenizer state transitions, attributes, comments, PI, and CDATA") {
        it("tokenizes quoted, unquoted, boolean, trailing-slash, and duplicate attributes") {
            val rec = TokenizerRecorder()
            val tok = HtmlTokenizer(HtmlParserOptions(), rec)
            tok.write("<Div a=\"1\" a='dup' b='2' c=https://x.y/?k=1&amp;z=2 d e=val f/g/>")
            tok.end()

            expect(rec.ended).toBe(true)
            expect(rec.events).toContain("openName:div")
            expect(rec.events).toContain("attr:a=1@\"")
            expect(rec.events).toContain("attr:b=2@'")
            expect(rec.events).toContain("attr:c=https://x.y/?k=1&z=2@none")
            expect(rec.events).toContain("attr:d=@none")
            expect(rec.events).toContain("attr:e=val@none")
            expect(rec.events).toContain("attr:f=@none")
            expect(rec.events).toContain("attr:g=@none")
            expect(rec.events).toContain("open:div[a=1,b=2,c=https://x.y/?k=1&z=2,d=,e=val,f=,g=]")
            expect(rec.events).toContain("close:div")
        }

        it("handles bogus comments, special comments, dashed comments, declarations, and PIs in HTML and XML modes") {
            val recHtml = TokenizerRecorder()
            val tokHtml = HtmlTokenizer(HtmlParserOptions(recognizeCDATA = false), recHtml)
            tokHtml.write("<!-x><!---><!----><!DOCTYPE html><?xml version='1.0'?></123><!bad><![notcdata]>")
            tokHtml.end()

            expect(recHtml.events).toContain("comment:-x")
            expect(recHtml.events).toContain("comment:")
            expect(recHtml.events).toContain("pi:!doctype|!DOCTYPE html")
            expect(recHtml.events).toContain("comment:?xml version='1.0'?")
            expect(recHtml.events).toContain("comment:123")
            expect(recHtml.events).toContain("pi:!bad|!bad")
            expect(recHtml.events).toContain("comment:[notcdata]")

            val recXml = TokenizerRecorder()
            val tokXml = HtmlTokenizer(HtmlParserOptions(xmlMode = true), recXml)
            tokXml.write("<?target a>b?><!-- a --! b --><![CDATA[x]]>y]]>")
            tokXml.end()

            expect(recXml.events).toContain("pi:?target|?target a>b?")
            expect(recXml.events).toContain("comment: a --! b ")
            expect(recXml.events).toContain("cdataStart")
            expect(recXml.events).toContain("text:x")
            expect(recXml.events).toContain("cdataEnd")
            expect(recXml.events).toContain("text:y]]>")
        }

        it("handles stray '<', broken tags, and pause/resume/reset/post-end write errors") {
            val rec = TokenizerRecorder()
            val tok = HtmlTokenizer(HtmlParserOptions(), rec)
            tok.write("<<div ><123></><div  x  >ok</div   extra  >")
            tok.end()

            expect(rec.events).toContain("text:<")
            expect(rec.events).toContain("text:123>")
            expect(rec.events).toContain("open:div[x=]")
            expect(rec.events).toContain("text:ok")
            expect(rec.events).toContain("close:div")

            expect { tok.write("more") }.toThrow(HtmlParseException::class)

            tok.reset()
            rec.events.clear()
            rec.ended = false
            tok.pause()
            expect(tok.isPaused).toBe(true)
            tok.write("<p>queued</p>")
            expect(rec.events.isEmpty()).toBe(true)
            tok.end()
            expect(rec.ended).toBe(false)
            tok.resume()
            expect(tok.isPaused).toBe(false)
            expect(rec.ended).toBe(true)
            expect(rec.events).toContain("text:queued")
        }
    }

    describe("HtmlTokenizer EOF edge-case recovery across every open state") {
        it("flushes open tags, attributes, comments, CDATA, declarations, PIs, and entities cleanly at EOF") {
            val eofSamples = listOf(
                "<",
                "<div",
                "<div/",
                "<div ",
                "<div attr",
                "<div attr ",
                "<div attr=",
                "<div attr=\"val",
                "<div attr='val",
                "<div attr=val",
                "</div",
                "</div ",
                "<!",
                "<!-",
                "<!--",
                "<!---",
                "<!--x-",
                "<!--x--",
                "<!--x--!",
                "<![CD",
                "<![CDATA[abc]",
                "<![CDATA[abc]]",
                "<?pi",
                "&",
                "&#",
                "&#x",
                "&#65",
                "&#x41",
                "&amp",
                "<a b=\"&amp",
                "<a b=\"&#65",
                "<a b=\"&#x"
            )
            for (sample in eofSamples) {
                val rec = TokenizerRecorder()
                val tok = HtmlTokenizer(HtmlParserOptions(recognizeCDATA = true), rec)
                for (ch in sample) {
                    tok.write(ch.toString())
                }
                tok.end()
                expect(rec.ended).toBe(true)
            }
        }

        it("produces identical output across random chunk splits for rawtext and RCDATA") {
            val raw = "<script>var s = '</sc' + '</scriptx>' + '&amp;';</script   >" +
                "<title>A &amp; B </ti </titlex> end</title>"
            val full = DomHandler.parseDocument(raw)
            val chunkedHandler = DomHandler()
            val parser = HtmlParser(chunkedHandler)
            val sizes = intArrayOf(1, 2, 3, 5, 1, 4, 2)
            var pos = 0
            var step = 0
            while (pos < raw.length) {
                val next = minOf(raw.length, pos + sizes[step % sizes.size])
                parser.write(raw.substring(pos, next))
                pos = next
                step++
            }
            parser.end()
            expect(DomUtils.getOuterHTML(chunkedHandler.root)).toEqual(DomUtils.getOuterHTML(full))
        }

        it("normalizes CRLF and standalone CR to LF across chunk boundaries and emits bogus comments in HTML mode") {
            val rec = TokenizerRecorder()
            val tok = HtmlTokenizer(HtmlParserOptions(recognizeCDATA = false), rec)
            tok.write("a\r")
            tok.write("\nb\rc<div title=\"x\r\ny\rz\">")
            tok.write("<?import namespace=\"foo\" implementation=\"#bar\">")
            tok.write("<![CDATA[x]]>")
            tok.end()

            expect(rec.events).toContain("text:a\n")
            expect(rec.events).toContain("text:b\nc")
            expect(rec.events).toContain("attr:title=x\ny\nz@\"")
            expect(rec.events).toContain("comment:?import namespace=\"foo\" implementation=\"#bar\"")
            expect(rec.events).toContain("comment:[CDATA[x]]")
        }
    }
}
