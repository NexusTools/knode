import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    id("com.nexustools.knode.jest")
    id("com.nexustools.knode.npm")
}

knodeNpm {
    packageName = "@nexustools/htmlparser"
    packageVersion = "1.0.0"
    description = "High-speed forgiving HTML5 and strict XML tokenizer, streaming parser, and DOM builder"
    license = "MIT"
    publishAccess = "public"
    moduleFormat = com.nexustools.knode.npm.gradle.KNodeNpmModuleFormat.ESM
    requiredNodeBuiltins = mutableListOf("stream")
    readmeFile = file("README.md")
    typeCheckConsumerSnippet = """
        import {
            DomCdata,
            DomComment,
            DomDocument,
            DomElement,
            DomHandler,
            DomNode,
            DomNodeType,
            DomProcessingInstruction,
            DomText,
            DomUtils,
            HtmlEntityDecoder,
            HtmlHandler,
            HtmlParseException,
            HtmlParser,
            HtmlParserOptions,
            HtmlParserStream,
            HtmlTokenizer,
            HtmlTokenizerCallbacks,
        } from "@nexustools/htmlparser";

        const htmlDoc: DomDocument = HtmlParser.parseDocument(
            '<div id="main"><p>One<p>Two &amp; &#x1F600;</div>'
        );
        const mainEl: DomElement | null | undefined = DomUtils.getElementById("main", htmlDoc);
        const paragraphs: DomElement[] = DomUtils.getElementsByTagName("p", htmlDoc);
        const htmlOut: string = DomUtils.getOuterHTML(htmlDoc);
        const textOut: string = DomUtils.textContent(htmlDoc);

        const xmlOpts: HtmlParserOptions = new HtmlParserOptions(true);
        const xmlDoc: DomDocument = HtmlParser.parseXml(
            '<?xml version="1.0"?><Root xmlns:x="urn:x"><Item x:k="1"/><![CDATA[<raw/>]]></Root>'
        );
        const cdataNodes: DomNode[] = DomUtils.getElementsByTagType(DomNodeType.CDATA, xmlDoc);
        const piNodes: DomNode[] = DomUtils.getElementsByTagType(DomNodeType.DIRECTIVE, xmlDoc);
        const xmlOut: string = DomUtils.getOuterHTML(xmlDoc, true);

        const handler = new DomHandler({ xmlMode: true }, (_err: HtmlParseException | null | undefined, dom: DomNode[]) => {
            const count: number = dom.length;
            void count;
        });
        const stream = new HtmlParserStream(handler);
        stream.write(new Uint8Array([60, 97, 47, 62]));
        stream.end();

        class CustomHandler extends HtmlHandler {
            override onText(data: string): void {
                void data;
            }
        }
        const parser = new HtmlParser(new CustomHandler(), xmlOpts);
        parser.parseComplete("<tag/>");

        const tokenizer = new HtmlTokenizer({ decodeEntities: true }, new HtmlTokenizerCallbacks());
        tokenizer.write("hello &mdash; world");
        tokenizer.end();

        const decoded: string = HtmlEntityDecoder.decodeHtml("&amp;&mdash;&#x1F600;");
        const decodedXml: string = HtmlEntityDecoder.decodeXml("&lt;ok/&gt;");
        const manualEl = new DomElement("span", { id: "s" }, [new DomText("hi")]);
        const comment = new DomComment("c");
        const cdata = new DomCdata([new DomText("raw")]);
        const pi = new DomProcessingInstruction("?xml", '?xml version="1.0"?');
        const err = new HtmlParseException("err", "ERR_TEST");
        void mainEl;
        void paragraphs;
        void htmlOut;
        void textOut;
        void cdataNodes;
        void piNodes;
        void xmlOut;
        void decoded;
        void decodedXml;
        void manualEl;
        void comment;
        void cdata;
        void pi;
        void err;
    """.trimIndent()
    smokeTestScript = """
        import assert from "node:assert/strict";
        import { Readable } from "node:stream";
        import { finished } from "node:stream/promises";
        import {
            DomElement,
            DomHandler,
            DomNodeType,
            DomText,
            DomUtils,
            HtmlEntityDecoder,
            HtmlParseException,
            HtmlParser,
            HtmlParserStream,
            HtmlTokenizer,
        } from "@nexustools/htmlparser";

        // 1. HTML5 forgiving parsing + DomUtils
        const htmlDoc = HtmlParser.parseDocument(
            '<section id="root"><p>First<p class="second">Hello &amp; &mdash; &#x1F600;<br><span>End</span></section>'
        );
        const rootEl = DomUtils.getElementById("root", htmlDoc);
        assert.ok(rootEl instanceof DomElement);
        assert.equal(rootEl.name, "section");
        const pTags = DomUtils.getElementsByTagName("p", htmlDoc);
        assert.equal(pTags.length, 2);
        assert.equal(DomUtils.textContent(pTags[0]), "First");
        assert.equal(DomUtils.getAttributeValue(pTags[1], "class"), "second");
        assert.equal(DomUtils.textContent(pTags[1]), "Hello & \u2014 \uD83D\uDE00End");

        // 2. Strict XML mode + CDATA + self-closing + namespaces
        const xmlDoc = HtmlParser.parseXml(
            '<?xml version="1.0"?><PkgRoot xmlns:ns="urn:test"><SelfTag ns:Key="Val"/><![CDATA[<tag>&amp;</tag>]]></PkgRoot>'
        );
        const selfTags = DomUtils.getElementsByTagName("SelfTag", xmlDoc);
        assert.equal(selfTags.length, 1);
        assert.equal(selfTags[0].attribs["ns:Key"], "Val");
        const cdataNodes = DomUtils.getElementsByTagType(DomNodeType.CDATA, xmlDoc);
        assert.equal(cdataNodes.length, 1);
        assert.equal(DomUtils.textContent(cdataNodes), "<tag>&amp;</tag>");
        const serializedXml = DomUtils.getOuterHTML(xmlDoc, true);
        assert.ok(serializedXml.includes('<SelfTag ns:Key="Val"/>'));
        assert.ok(serializedXml.includes("<![CDATA[<tag>&amp;</tag>]]>"));

        // 3. HtmlParserStream with split multi-byte UTF-8 + Node Readable.pipe
        const streamHandler = new DomHandler();
        const stream = new HtmlParserStream(streamHandler);
        const payload = Buffer.from('<div id="s">\uD83D\uDE00 &copy;</div>', "utf8");
        for (let i = 0; i < payload.length; i++) {
            stream.write(payload.subarray(i, i + 1));
        }
        stream.end();
        const streamDiv = DomUtils.getElementById("s", streamHandler.root);
        assert.ok(streamDiv);
        assert.equal(DomUtils.textContent(streamDiv), "\uD83D\uDE00 \u00A9");

        const pipedHandler = new DomHandler({ xmlMode: true });
        const pipedStream = new HtmlParserStream(pipedHandler, { xmlMode: true });
        Readable.from(["<PipeRoot>", "<Item/>", "</PipeRoot>"]).pipe(pipedStream);
        await finished(pipedStream);
        assert.equal(DomUtils.getElementsByTagName("Item", pipedHandler.root).length, 1);

        // 4. Entity decoder & tokenizer
        assert.equal(HtmlEntityDecoder.decodeHtml("&lt;a&gt;&mdash;&nbsp;"), "<a>\u2014\u00A0");
        assert.equal(HtmlEntityDecoder.decodeXml("&amp;&apos;&quot;&#65;"), "&'\"A");
        const tokens = [];
        const tok = new HtmlTokenizer(
            { decodeEntities: true },
            {
                onOpenTagName(name) { tokens.push("open:" + name); },
                onText(data) { tokens.push("text:" + data); },
                onCloseTag(name) { tokens.push("close:" + name); },
            }
        );
        tok.write("<b>hi &amp; bye</b>");
        tok.end();
        assert.deepEqual(tokens, ["open:b", "text:hi ", "text:&", "text: bye", "close:b"]);

        // 5. Typed exception check
        assert.throws(() => tok.write("more"), (e) => e instanceof HtmlParseException && e.code === "ERR_HTMLPARSER_ENDED");
        const manual = new DomText("ok");
        assert.equal(manual.data, "ok");
    """.trimIndent()
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    android {
        namespace = "com.nexustools.knode.htmlparser"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()

        withHostTestBuilder {
            sourceSetTreeName = "jest"
        }.configure {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }

        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
    }

    iosArm64()
    iosSimulatorArm64()

    macosArm64()

    mingwX64()
    linuxX64()
    linuxArm64()

    js {
        browser()
        nodejs()
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
        nodejs()
    }

    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("jvmAndAndroid") {
                withJvm()
                withCompilations { it.target.name == "android" }
            }
            group("native") {
                group("nativeDesktop") {
                    withMingw()
                    withLinux()
                    withMacos()
                }
            }
            group("jsAndWasm") {
                withJs()
                withWasmJs()
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":common"))
            api(project(":modules:stream"))
        }
        val commonJest = maybeCreate("commonJest").apply {
            dependencies {
                implementation(project(":jest:core"))
            }
        }
    }
}
