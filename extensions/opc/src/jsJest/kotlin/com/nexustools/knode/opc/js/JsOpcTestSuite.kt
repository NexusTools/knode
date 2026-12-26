package com.nexustools.knode.opc.js

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.opc.ensureOpcTestPlatformInstalled
import com.nexustools.knode.opc.isBrowserTestEnvironment
import com.nexustools.knode.runtime.KNodeProcess
import kotlinx.coroutines.await
import org.khronos.webgl.Int8Array
import org.khronos.webgl.Uint8Array

@JestSuite("JsOpcTestSuite")
val jsOpcTestSuite: JestSuiteNode = jestSuite("JsOpcTestSuite") {
    beforeAll {
        ensureOpcTestPlatformInstalled()
    }

    describe("JS @JsExport OPC Facade") {
        it("roundTripsOpcPackageWithZstdBinaryValuesXmlAndRelationships") {
            val pkg = JsOpcPackage()
            pkg.contentTypes.putDefault("png", "image/png")

            val textPart = pkg.putTextPart("/doc/readme.txt", "Hello JS OPC!".repeat(10), "text/plain")
            expect(textPart.asText()).toBe("Hello JS OPC!".repeat(10))

            val xmlRoot = JsOpcXmlElement("scene")
                .setAttr("version", "3")
                .addChild(JsOpcXmlElement("node", textContent = "Main & Primary"))
            pkg.putXmlElementPart("/doc/scene.xml", xmlRoot)

            val rawBytes = byteArrayToUint8(byteArrayOf(0x01, 0x02, 0x03, 0x04))
            pkg.putBytesPart("/doc/blob.png", rawBytes, "image/png")

            val jsPayload = js("({ title: 'Canvas', count: 42, active: true, tags: ['a', 'b'] })")
            pkg.putBinaryValuePart("/doc/state.bin", jsPayload)

            pkg.addRelationship("http://schemas.nexustools.com/opc/rel/scene", "/doc/scene.xml")
            pkg.addPartRelationship("/doc/scene.xml", "http://schemas.nexustools.com/opc/rel/blob", "blob.png")

            val opts = JsOpcCompressionOptions(
                algorithm = JsOpcCompressionAlgorithm.ZSTD,
                level = 4,
                storeExtensions = arrayOf("png")
            )
            expect(opts.resolveAlgorithmForPart("/doc/blob.png")).toBe(JsOpcCompressionAlgorithm.STORE)
            expect(opts.resolveAlgorithmForPart("/doc/scene.xml")).toBe(JsOpcCompressionAlgorithm.ZSTD)

            val zipBytes = pkg.toUint8Array(opts)
            val rawEntries = JsOpcZipCodec.decode(zipBytes)
            val pngEntry = rawEntries.first { it.path == "doc/blob.png" }
            val xmlEntry = rawEntries.first { it.path == "doc/scene.xml" }
            expect(pngEntry.compressionMethod).toBe(0)
            expect(xmlEntry.compressionMethod).toBe(93)

            val reopened = JsOpcPackage.open(zipBytes)
            expect(reopened.hasPart("/doc/readme.txt")).toBe(true)
            expect(reopened.getTextPart("/doc/readme.txt")).toBe("Hello JS OPC!".repeat(10))
            expect(reopened.getXmlPart("/doc/scene.xml").firstChild("node")?.textContent).toBe("Main & Primary")

            val decodedState: dynamic = reopened.getBinaryValuePart("/doc/state.bin")
            expect(decodedState.title as String).toBe("Canvas")
            expect((decodedState.count as Number).toInt()).toBe(42)
            expect(decodedState.active as Boolean).toBe(true)

            expect(reopened.getRelationships().size).toBe(1)
            expect(reopened.getPartRelationships("/doc/scene.xml").size).toBe(1)
            expect(reopened.listParts().size).toBe(4)
        }

        it("supportsZipCodecAsyncAndXmlCodecAndErrorMapping") {
            val raw = "JS ZIP async round-trip payload ".repeat(12).encodeToByteArray()
            val entry = JsOpcZipEntry("data/test.txt", byteArrayToUint8(raw))
            val opts = JsOpcCompressionOptions(JsOpcCompressionAlgorithm.DEFLATE)
            val encoded = JsOpcZipCodec.encodeAsync(arrayOf(entry), opts).await()
            val decoded = JsOpcZipCodec.decodeAsync(encoded).await()
            expect(decoded.size).toBe(1)
            expect(decoded[0].compressionMethod).toBe(8)
            expect(JsOpcZipCodec.crc32(decoded[0].data)).toBe(JsOpcZipCodec.crc32(byteArrayToUint8(raw)))

            val parsedXml = JsOpcXmlCodec.parse("<root id=\"1\"><item>ok</item></root>")
            expect(parsedXml.attr("id")).toBe("1")
            val serialized = JsOpcXmlCodec.stringify(parsedXml, indent = 0, includeDeclaration = false)
            expect(serialized).toBe("<root id=\"1\"><item>ok</item></root>")

            val pkg = JsOpcPackage()
            var missingCode: String? = null
            try {
                pkg.getPart("/missing.txt")
            } catch (err: JsOpcException) {
                missingCode = err.code
            }
            expect(missingCode).toBe("ERR_OPC_PART_NOT_FOUND")
        }

        it("savesAndOpensViaPromiseFileApiOnNodeJs") {
            if (isBrowserTestEnvironment()) {
                return@it
            }
            val tmpBase = KNodeProcess.env["TMPDIR"]
                ?: KNodeProcess.env["TEMP"]
                ?: KNodeProcess.env["TMP"]
                ?: "."
            val workDir = KNodeFs.mkdtemp("${tmpBase.trimEnd('/', '\\')}/knode-js-opc-").await()
            val filePath = KNodePath.join(workDir, "package.opc")
            try {
                val pkg = JsOpcPackage()
                pkg.putTextPart("/info.txt", "Saved via JS Promise")
                pkg.saveToFile(filePath).await()

                val reopened = JsOpcPackage.openFile(filePath).await()
                expect(reopened.getTextPart("/info.txt")).toBe("Saved via JS Promise")
            } finally {
                KNodeFs.rm(workDir, KNodeFsRmOptions(recursive = true, force = true)).await()
            }
        }
    }
}

private fun byteArrayToUint8(bytes: ByteArray): Uint8Array {
    if (bytes.isEmpty()) return Uint8Array(0)
    val i8 = bytes.copyOf().unsafeCast<Int8Array>()
    return Uint8Array(i8.buffer, i8.byteOffset, i8.byteLength)
}
