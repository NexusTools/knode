# `@nexustools/htmlparser`

High-speed forgiving HTML5 and strict XML tokenizer, streaming parser, and DOM builder compiled from KNode's multiplatform `htmlparser` engine.

## Features

- **Forgiving HTML5 Tree Builder**: Implied tag closing, void elements, rawtext/RCDATA handling (`<script>`, `<style>`, `<textarea>`, `<title>`, `<xmp>`), foreign `<svg>`/`<math>` integration points, and WHATWG entity decoding.
- **Strict XML Mode (`xmlMode: true`)**: Case-preserving tag and attribute names, namespace attributes (`xmlns:*`, `ns:attr`), self-closing tags, processing instructions (`<?xml ...?>`), and `<![CDATA[ ... ]]>` sections.
- **Streaming `HtmlParserStream`**: Node.js Writable-compatible stream supporting `Buffer`, `Uint8Array`, `ArrayBuffer`, and string chunks with stateful multi-byte UTF-8 and UTF-16LE surrogate decoding across chunk boundaries, plus `Readable.pipe()` and `stream/promises` support.
- **`DomUtils` Query & Serialization**: `getElementById`, `getElementsByTagName`, `getElementsByTagType`, `getElements`, `find`, `findOne`, `findAll`, `textContent`, `innerText`, `getOuterHTML`, `getInnerHTML`, and tree mutations.
- **`HtmlEntityDecoder` & `HtmlTokenizer`**: Full WHATWG character reference decoder/escaper and low-level streaming state-machine tokenizer.

## Usage

```ts
import {
  HtmlParser,
  DomHandler,
  DomUtils,
  DomNodeType,
  HtmlParserStream,
  HtmlEntityDecoder,
} from "@nexustools/htmlparser";

// Forgiving HTML5
const doc = HtmlParser.parseDocument("<p>Hello<p id='msg'>World &mdash; &#x1F600;</p>");
const msg = DomUtils.getElementById("msg", doc);
console.log(DomUtils.textContent(msg)); // "World — 😀"

// Strict XML with CDATA and self-closing elements
const xml = HtmlParser.parseXml(
  '<?xml version="1.0"?><Root xmlns:x="urn:x"><Item x:id="1"/><![CDATA[<raw>&amp;</raw>]]></Root>'
);
const cdataNodes = DomUtils.getElementsByTagType(DomNodeType.CDATA, xml);
console.log(DomUtils.textContent(cdataNodes)); // "<raw>&amp;</raw>"
```
