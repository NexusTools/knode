package com.nexustools.knode.opc

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.jestSuite
import com.nexustools.knode.model.KNodeFsRmOptions
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.path.KNodePath
import com.nexustools.knode.runtime.KNodeProcess

@JestSuite("OpcPackageTestSuite")
val opcPackageTestSuite: JestSuiteNode = jestSuite("OpcPackageTestSuite") {
    beforeAll {
        ensureOpcTestPlatformInstalled()
    }

    describe("PKZIP & Compression") {
        it("defaultsToZstdMethod93AndEmitsRfc8878Frames") {
            val pkg = OpcPackage()
            val repeatedText = "Zstandard OPC payload line 0123456789 ABCDEF! ".repeat(40)
            pkg.putTextPart("/canvas/document.xml", "<doc>$repeatedText</doc>", OpcContentTypes.XML_CONTENT_TYPE)

            val rawZip = pkg.toByteArray()
            // Verify LFH compression method is 93 (ZSTD) and RFC 8878 magic 28 B5 2F FD appears in payload
            val archive = OpcZipCodec.decode(rawZip)
            val docEntry = archive.require("canvas/document.xml")
            expect(docEntry.compressionMethod).toBe(93)
            expect(docEntry.data.decodeToString()).toBe("<doc>$repeatedText</doc>")

            val zstdMagicFound = findBytes(rawZip, byteArrayOf(0x28, 0xB5.toByte(), 0x2F, 0xFD.toByte()))
            expect(zstdMagicFound).toBe(true)

            val reopened = OpcPackage.open(KNodeBuffer.wrap(rawZip))
            expect(reopened.getTextPart("/canvas/document.xml")).toBe("<doc>$repeatedText</doc>")
        }

        it("supportsZstdLevelAndDictionaryOptions") {
            val dict = ("ZstdSharedDictionaryPrefix:canvas-layer-node-transform-opacity-blendMode-stroke-fill ").encodeToByteArray()
            val payload = ("ZstdSharedDictionaryPrefix:canvas-layer-node-transform-opacity-blendMode-stroke-fill " +
                "node-id-42-width-1920-height-1080 ").repeat(20)
            val pkg = OpcPackage()
            pkg.putTextPart("/canvas/scene.txt", payload)

            val opts = OpcCompressionOptions(
                algorithm = OpcCompressionAlgorithm.ZSTD,
                level = 5,
                dictionary = dict
            )
            val zipBytes = pkg.toByteArray(opts)
            val reopened = OpcPackage.open(zipBytes, dictionary = dict)
            expect(reopened.getTextPart("/canvas/scene.txt")).toBe(payload)
        }

        it("supportsDeflateMethod8AndStoreMethod0RoundTrips") {
            val pkg = OpcPackage()
            val text = "DEFLATE and STORE round-trip content ".repeat(15)
            val bin = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
            pkg.putTextPart("/data/readme.txt", text)
            pkg.putBytesPart("/data/raw.bin", bin)

            val storeBytes = pkg.toByteArray(OpcCompressionOptions(algorithm = OpcCompressionAlgorithm.STORE))
            val storeEntries = OpcZipCodec.decode(storeBytes)
            expect(storeEntries.require("data/readme.txt").compressionMethod).toBe(0)
            expect(storeEntries.require("data/raw.bin").compressionMethod).toBe(0)
            expect(OpcPackage.open(storeBytes).getTextPart("/data/readme.txt")).toBe(text)

            val deflateOpts = OpcCompressionOptions(algorithm = OpcCompressionAlgorithm.DEFLATE)
            val deflateBytes = if (isBrowserTestEnvironment()) {
                pkg.toByteArrayAsync(deflateOpts)
            } else {
                pkg.toByteArray(deflateOpts)
            }
            val deflateArchive = if (isBrowserTestEnvironment()) {
                OpcZipCodec.decodeAsync(deflateBytes)
            } else {
                OpcZipCodec.decode(deflateBytes)
            }
            expect(deflateArchive.require("data/readme.txt").compressionMethod).toBe(8)
            val reopenedDeflate = if (isBrowserTestEnvironment()) {
                OpcPackage.openAsync(deflateBytes)
            } else {
                OpcPackage.open(deflateBytes)
            }
            expect(reopenedDeflate.getTextPart("/data/readme.txt")).toBe(text)
            expect(reopenedDeflate.getBytesPart("/data/raw.bin").contentEquals(bin)).toBe(true)
        }

        it("supportsMixedCompressionPerPartAndStoreExtensions") {
            val archive = OpcZipArchive()
            val xmlBytes = "<scene><layer id=\"1\"/></scene>".repeat(12).encodeToByteArray()
            val pngBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
            val jsonBytes = "{\"name\":\"mixed\",\"items\":[1,2,3]}".repeat(10).encodeToByteArray()
            val txtBytes = "plain text note".encodeToByteArray()

            archive.put(OpcZipEntry("scene.xml", xmlBytes))
            archive.put(OpcZipEntry("assets/thumb.png", pngBytes))
            archive.put(OpcZipEntry("meta/info.json", jsonBytes))
            archive.put(OpcZipEntry("notes.txt", txtBytes))

            val opts = OpcCompressionOptions(
                algorithm = OpcCompressionAlgorithm.ZSTD,
                storeExtensions = setOf("png", ".jpg"),
                perPartAlgorithm = mapOf(
                    "/meta/info.json" to OpcCompressionAlgorithm.DEFLATE,
                    "notes.txt" to OpcCompressionAlgorithm.STORE
                )
            )
            expect(opts.resolveAlgorithmForPart("/scene.xml")).toBe(OpcCompressionAlgorithm.ZSTD)
            expect(opts.resolveAlgorithmForPart("/assets/thumb.PNG")).toBe(OpcCompressionAlgorithm.STORE)
            expect(opts.resolveAlgorithmForPart("/meta/info.json")).toBe(OpcCompressionAlgorithm.DEFLATE)
            expect(opts.resolveAlgorithmForPart("/notes.txt")).toBe(OpcCompressionAlgorithm.STORE)

            val encoded = if (isBrowserTestEnvironment()) {
                OpcZipCodec.encodeAsync(archive, opts)
            } else {
                OpcZipCodec.encode(archive, opts)
            }
            val decoded = if (isBrowserTestEnvironment()) {
                OpcZipCodec.decodeAsync(encoded)
            } else {
                OpcZipCodec.decode(encoded)
            }

            expect(decoded.require("scene.xml").compressionMethod).toBe(93)
            expect(decoded.require("assets/thumb.png").compressionMethod).toBe(0)
            expect(decoded.require("meta/info.json").compressionMethod).toBe(8)
            expect(decoded.require("notes.txt").compressionMethod).toBe(0)

            expect(decoded.require("scene.xml").data.contentEquals(xmlBytes)).toBe(true)
            expect(decoded.require("assets/thumb.png").data.contentEquals(pngBytes)).toBe(true)
            expect(decoded.require("meta/info.json").data.contentEquals(jsonBytes)).toBe(true)
            expect(decoded.require("notes.txt").data.contentEquals(txtBytes)).toBe(true)
        }

        it("writesAndReadsZip64ExtraFieldsAndLocators") {
            val pkg = OpcPackage()
            pkg.putTextPart("/zip64/data.txt", "ZIP64 extra field verification payload ".repeat(10))
            pkg.putBytesPart("/zip64/raw.bin", byteArrayOf(10, 20, 30, 40))

            val zip64Bytes = pkg.toByteArray(
                compression = OpcCompressionOptions(algorithm = OpcCompressionAlgorithm.ZSTD),
                forceZip64 = true
            )

            // Verify ZIP64 EOCD (50 4B 06 06) and Locator (50 4B 06 07) signatures exist
            expect(findBytes(zip64Bytes, byteArrayOf(0x50, 0x4B, 0x06, 0x06))).toBe(true)
            expect(findBytes(zip64Bytes, byteArrayOf(0x50, 0x4B, 0x06, 0x07))).toBe(true)

            val reopened = OpcPackage.open(zip64Bytes)
            expect(reopened.getTextPart("/zip64/data.txt")).toBe("ZIP64 extra field verification payload ".repeat(10))
            expect(reopened.getBytesPart("/zip64/raw.bin").contentEquals(byteArrayOf(10, 20, 30, 40))).toBe(true)
        }

        it("rejectsCorruptCrc32TruncatedArchivesAndUnsupportedCompression") {
            val pkg = OpcPackage()
            pkg.putTextPart("/hello.txt", "Hello OPC Integrity Check!")
            val validStore = pkg.toByteArray(OpcCompressionOptions(algorithm = OpcCompressionAlgorithm.STORE))

            // Corrupt a byte inside "Hello OPC Integrity Check!"
            val corruptedPayload = validStore.copyOf()
            val idx = findBytesIndex(corruptedPayload, "Integrity".encodeToByteArray())
            expect(idx >= 0).toBe(true)
            corruptedPayload[idx] = (corruptedPayload[idx].toInt() xor 0xFF).toByte()
            expect {
                OpcPackage.open(corruptedPayload)
            }.toThrow(OpcCorruptArchiveException::class)

            // Truncated archive
            expect {
                OpcZipCodec.decode(validStore.copyOf(10))
            }.toThrow(OpcCorruptArchiveException::class)

            // Unsupported compression method (patch LFH & CDFH method from 0 -> 99)
            val unsupported = validStore.copyOf()
            // Patch method in first LFH (offset 8..9) and CDFH (find 50 4B 01 02 + 10..11)
            val cdIdx = findBytesIndex(unsupported, byteArrayOf(0x50, 0x4B, 0x01, 0x02))
            expect(cdIdx >= 0).toBe(true)
            unsupported[cdIdx + 10] = 99
            unsupported[cdIdx + 11] = 0
            expect {
                OpcZipCodec.decode(unsupported)
            }.toThrow(OpcUnsupportedCompressionException::class)
        }

        it("rejectsPathTraversalAndUnsafeZipPaths") {
            val unsafePaths = listOf(
                "../secret.txt",
                "dir/../../secret.txt",
                "dir\\..\\secret.txt",
                "/leading/slash.txt",
                "C:\\Windows\\system.ini",
                "null\u0000byte.txt",
                "./dot.txt",
                "empty//segment.txt",
                ""
            )
            for (bad in unsafePaths) {
                expect {
                    OpcZipArchive.normalizePath(bad)
                }.toThrow(OpcCorruptArchiveException::class)
            }

            // Manually forge a ZIP containing "../evil.txt" in the Central Directory
            val clean = OpcZipCodec.encode(
                OpcZipArchive(listOf(OpcZipEntry("safe/file.txt", "abc".encodeToByteArray()))),
                OpcCompressionOptions(algorithm = OpcCompressionAlgorithm.STORE)
            )
            val forged = clean.copyOf()
            val nameBytes = "safe/file.txt".encodeToByteArray()
            val evilBytes = "../evil.x.txt".encodeToByteArray()
            expect(nameBytes.size).toBe(evilBytes.size)
            val cdIdx = findBytesIndex(forged, byteArrayOf(0x50, 0x4B, 0x01, 0x02))
            val cdNamePos = cdIdx + 46
            evilBytes.copyInto(forged, destinationOffset = cdNamePos)
            expect {
                OpcZipCodec.decode(forged)
            }.toThrow(OpcCorruptArchiveException::class)
        }
    }

    describe("XML & OPC Metadata") {
        it("roundTripsXmlWithEntitiesAttributesAndCdata") {
            val rawXml = """
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <canvas title="A &amp; B &lt;1&gt; &quot;quoted&quot;" version="2">
                  <layer id="l1" visible="true">Hello &amp; World</layer>
                  <scriptData><![CDATA[<raw>&unescaped</raw>]]></scriptData>
                  <empty flag="1"/>
                </canvas>
            """.trimIndent()

            val doc = OpcXmlCodec.parse(rawXml)
            expect(doc.root.tagName).toBe("canvas")
            expect(doc.root.attr("title")).toBe("A & B <1> \"quoted\"")
            expect(doc.root.attr("version")).toBe("2")
            expect(doc.root.firstChild("layer")?.textContent).toBe("Hello & World")
            expect(doc.root.firstChild("scriptData")?.textContent).toBe("<raw>&unescaped</raw>")
            expect(doc.root.firstChild("empty")?.attr("flag")).toBe("1")

            val serialized = doc.toXmlString(indent = 2)
            val reparsed = OpcXmlCodec.parse(serialized)
            expect(reparsed.root).toEqual(doc.root)

            // Malformed XML must throw OpcXmlParseException
            expect { OpcXmlCodec.parse("") }.toThrow(OpcXmlParseException::class)
            expect { OpcXmlCodec.parse("<root><unclosed></root>") }.toThrow(OpcXmlParseException::class)
            expect { OpcXmlCodec.parse("<a/><b/>") }.toThrow(OpcXmlParseException::class)
        }

        it("preservesContentTypesPackageAndPartRelationshipsAndBinaryValues") {
            val pkg = OpcPackage()
            pkg.contentTypes.putDefault("png", "image/png")
            pkg.putXmlPart("/canvas/document.xml", "<document><page id=\"p1\"/></document>")
            pkg.putBytesPart("/canvas/media/icon.png", byteArrayOf(1, 2, 3, 4), "image/png")
            pkg.putTextPart("/canvas/notes.txt", "Design notes", "text/plain; charset=utf-8")

            val bv = BinaryValue.ofObject(
                mapOf(
                    "title" to BinaryValue.ofString("Hero"),
                    "count" to BinaryValue.ofUInt64(9007199254740993UL),
                    "createdAt" to BinaryValue.ofDate(1700000000000L),
                    "uid" to BinaryValue.ofUid(42UL),
                    "blob" to BinaryValue.ofBytes(byteArrayOf(9, 8, 7))
                )
            )
            pkg.putBinaryValuePart("/canvas/state.bin", bv)

            pkg.addRelationship(
                type = "http://schemas.nexustools.com/opc/rel/document",
                target = "/canvas/document.xml"
            )
            pkg.addPartRelationship(
                sourcePartUri = "/canvas/document.xml",
                type = "http://schemas.nexustools.com/opc/rel/image",
                target = "media/icon.png"
            )
            pkg.addPartRelationship(
                sourcePartUri = "/canvas/document.xml",
                type = "http://schemas.nexustools.com/opc/rel/link",
                target = "https://example.com",
                targetMode = OpcRelationship.TARGET_MODE_EXTERNAL
            )

            val savedBytes = pkg.toByteArray()
            val reopened = OpcPackage.open(savedBytes)

            expect(reopened.listParts()).toEqual(
                listOf("/canvas/document.xml", "/canvas/media/icon.png", "/canvas/notes.txt", "/canvas/state.bin")
            )
            expect(reopened.hasPart("/canvas/document.xml")).toBe(true)
            expect(reopened.getPart("/canvas/media/icon.png").contentType).toBe("image/png")
            expect(reopened.getPart("/canvas/notes.txt").contentType).toBe("text/plain; charset=utf-8")
            expect(reopened.getXmlPart("/canvas/document.xml").root.firstChild("page")?.attr("id")).toBe("p1")
            expect(reopened.getBinaryValuePart("/canvas/state.bin")).toEqual(bv)

            val pkgRels = reopened.getRelationships("http://schemas.nexustools.com/opc/rel/document")
            expect(pkgRels.size).toBe(1)
            expect(pkgRels[0].target).toBe("/canvas/document.xml")

            val partRels = reopened.getPartRelationships("/canvas/document.xml")
            expect(partRels.size).toBe(2)
            expect(partRels[0].target).toBe("media/icon.png")
            expect(partRels[1].targetMode).toBe(OpcRelationship.TARGET_MODE_EXTERNAL)

            expect(reopened.removePart("/canvas/notes.txt")).toBe(true)
            expect(reopened.hasPart("/canvas/notes.txt")).toBe(false)
            expect { reopened.getPart("/canvas/notes.txt") }.toThrow(OpcPartNotFoundException::class)

            // Missing [Content_Types].xml must fail
            val noCtArchive = OpcZipArchive(listOf(OpcZipEntry("plain.txt", "hi".encodeToByteArray())))
            val noCtBytes = OpcZipCodec.encode(noCtArchive)
            expect { OpcPackage.open(noCtBytes) }.toThrow(OpcCorruptArchiveException::class)
        }

        it("savesAndOpensPackagesViaAsyncFilesystem") {
            if (isBrowserTestEnvironment()) {
                return@it
            }
            val tmpBase = KNodeProcess.env["TMPDIR"]
                ?: KNodeProcess.env["TEMP"]
                ?: KNodeProcess.env["TMP"]
                ?: "."
            val workDir = KNodeFs.mkdtemp("${tmpBase.trimEnd('/', '\\')}/knode-opc-test-").await()
            val filePath = KNodePath.join(workDir, "nested", "save.kdoc")
            try {
                val pkg = OpcPackage()
                pkg.putTextPart("/meta/version.txt", "1.0.0", "text/plain")
                pkg.putXmlPart("/doc/main.xml", "<main><item name=\"a\"/></main>")
                pkg.saveToFile(filePath)

                val loaded = OpcPackage.openFile(filePath)
                expect(loaded.getTextPart("/meta/version.txt")).toBe("1.0.0")
                expect(loaded.getXmlPart("/doc/main.xml").root.firstChild("item")?.attr("name")).toBe("a")
            } finally {
                KNodeFs.rm(workDir, KNodeFsRmOptions(recursive = true, force = true)).await()
            }
        }
    }
}

private fun findBytes(haystack: ByteArray, needle: ByteArray): Boolean =
    findBytesIndex(haystack, needle) >= 0

private fun findBytesIndex(haystack: ByteArray, needle: ByteArray): Int {
    if (needle.isEmpty() || needle.size > haystack.size) return -1
    val limit = haystack.size - needle.size
    for (i in 0..limit) {
        var match = true
        for (j in needle.indices) {
            if (haystack[i + j] != needle[j]) {
                match = false
                break
            }
        }
        if (match) return i
    }
    return -1
}
