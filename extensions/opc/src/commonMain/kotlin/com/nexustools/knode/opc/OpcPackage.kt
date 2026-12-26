package com.nexustools.knode.opc

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.BinaryJson
import com.nexustools.knode.codecs.BinaryValue
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.opc.internal.KNodeModuleAccess

/**
 * ECMA-376 Open Packaging Conventions (OPC) container supporting `[Content_Types].xml`,
 * package/part `.rels` relationships, typed part helpers (bytes, text, XML, `BinaryValue`),
 * PKZIP serialization with Zstd (method `93`) default compression, and async file I/O.
 */
class OpcPackage(
    val contentTypes: OpcContentTypes = OpcContentTypes(),
    val packageRelationships: OpcRelationships = OpcRelationships()
) {
    private val parts = LinkedHashMap<OpcPartUri, OpcPart>()
    private val partRelationships = LinkedHashMap<OpcPartUri, OpcRelationships>()

    fun putPart(part: OpcPart): OpcPackage {
        if (part.uri.isContentTypesPart() || part.uri.isRelationshipsPart()) {
            throw OpcCorruptArchiveException("Cannot register reserved OPC metadata URI as user part: ${part.uri}")
        }
        parts[part.uri] = part
        contentTypes.registerPartContentType(part.uri.value, part.contentType)
        return this
    }

    fun putBytesPart(
        uri: String,
        bytes: ByteArray,
        contentType: String = "application/octet-stream"
    ): OpcPart {
        val part = OpcPart(OpcPartUri.parse(uri), contentType, bytes)
        putPart(part)
        return part
    }

    fun putTextPart(
        uri: String,
        text: String,
        contentType: String = "text/plain; charset=utf-8"
    ): OpcPart = putBytesPart(uri, text.encodeToByteArray(), contentType)

    fun putXmlPart(
        uri: String,
        document: OpcXmlDocument,
        contentType: String = OpcContentTypes.XML_CONTENT_TYPE,
        indent: Int = 2
    ): OpcPart = putTextPart(uri, document.toXmlString(indent = indent), contentType)

    fun putXmlPart(
        uri: String,
        xml: String,
        contentType: String = OpcContentTypes.XML_CONTENT_TYPE
    ): OpcPart {
        // Validate XML structure before storing
        OpcXmlCodec.parse(xml)
        return putTextPart(uri, xml, contentType)
    }

    fun putBinaryValuePart(
        uri: String,
        value: BinaryValue,
        contentType: String = "application/x-binary-json"
    ): OpcPart = putBytesPart(uri, BinaryJson.encodeBtf1Value(value), contentType)

    fun putBinaryObjectPart(
        uri: String,
        value: Any?,
        contentType: String = "application/x-binary-json"
    ): OpcPart = putBytesPart(uri, BinaryJson.encodeBtf1(value), contentType)

    fun getPart(uri: String): OpcPart {
        val parsed = OpcPartUri.parse(uri)
        return parts[parsed] ?: throw OpcPartNotFoundException(parsed.value)
    }

    fun getPartOrNull(uri: String): OpcPart? =
        parts[OpcPartUri.parse(uri)]

    fun getBytesPart(uri: String): ByteArray = getPart(uri).bytes

    fun getTextPart(uri: String): String = getPart(uri).asText()

    fun getXmlPart(uri: String): OpcXmlDocument = getPart(uri).asXml()

    fun getBinaryValuePart(uri: String): BinaryValue = getPart(uri).asBinaryValue()

    fun removePart(uri: String): Boolean {
        val parsed = OpcPartUri.parse(uri)
        val removed = parts.remove(parsed) != null
        contentTypes.removeOverride(parsed.value)
        partRelationships.remove(parsed)
        return removed
    }

    fun listParts(): List<String> =
        parts.keys.map { it.value }.sorted()

    fun hasPart(uri: String): Boolean =
        parts.containsKey(OpcPartUri.parse(uri))

    fun addRelationship(
        type: String,
        target: String,
        id: String? = null,
        targetMode: String? = null
    ): OpcRelationship = packageRelationships.add(type = type, target = target, id = id, targetMode = targetMode)

    fun getRelationships(type: String? = null): List<OpcRelationship> =
        if (type == null) packageRelationships.all() else packageRelationships.byType(type)

    fun addPartRelationship(
        sourcePartUri: String,
        type: String,
        target: String,
        id: String? = null,
        targetMode: String? = null
    ): OpcRelationship {
        val parsed = OpcPartUri.parse(sourcePartUri)
        if (!parts.containsKey(parsed)) {
            throw OpcPartNotFoundException(parsed.value)
        }
        val rels = partRelationships.getOrPut(parsed) { OpcRelationships() }
        return rels.add(type = type, target = target, id = id, targetMode = targetMode)
    }

    fun getPartRelationships(sourcePartUri: String, type: String? = null): List<OpcRelationship> {
        val parsed = OpcPartUri.parse(sourcePartUri)
        val rels = partRelationships[parsed] ?: return emptyList()
        return if (type == null) rels.all() else rels.byType(type)
    }

    fun toZipArchive(): OpcZipArchive {
        val archive = OpcZipArchive()
        for (part in parts.values) {
            contentTypes.registerPartContentType(part.uri.value, part.contentType)
        }
        archive.put(
            OpcZipEntry(
                path = OpcPartUri.CONTENT_TYPES.toZipPath(),
                data = contentTypes.toXmlString().encodeToByteArray()
            )
        )
        if (!packageRelationships.isEmpty()) {
            archive.put(
                OpcZipEntry(
                    path = OpcPartUri.PACKAGE_RELS.toZipPath(),
                    data = packageRelationships.toXmlString().encodeToByteArray()
                )
            )
        }
        val sortedPartRels = partRelationships.entries.sortedBy { it.key.value }
        for ((sourceUri, rels) in sortedPartRels) {
            if (!rels.isEmpty()) {
                archive.put(
                    OpcZipEntry(
                        path = sourceUri.relsPartUri().toZipPath(),
                        data = rels.toXmlString().encodeToByteArray()
                    )
                )
            }
        }
        val sortedParts = parts.entries.sortedBy { it.key.value }
        for ((uri, part) in sortedParts) {
            archive.put(
                OpcZipEntry(
                    path = uri.toZipPath(),
                    data = part.bytes
                )
            )
        }
        return archive
    }

    fun toByteArray(
        compression: OpcCompressionOptions = OpcCompressionOptions(),
        forceZip64: Boolean = false
    ): ByteArray {
        val archive = toZipArchive()
        KNodeModuleAccess.logger.debugging("Encoding OPC package (${archive.size} entries) with ${compression.algorithm}")
        return OpcZipCodec.encode(archive, compression, forceZip64 = forceZip64)
    }

    suspend fun toByteArrayAsync(
        compression: OpcCompressionOptions = OpcCompressionOptions(),
        forceZip64: Boolean = false
    ): ByteArray {
        val archive = toZipArchive()
        KNodeModuleAccess.logger.debugging("Encoding OPC package async (${archive.size} entries) with ${compression.algorithm}")
        return OpcZipCodec.encodeAsync(archive, compression, forceZip64 = forceZip64)
    }

    fun toBuffer(
        compression: OpcCompressionOptions = OpcCompressionOptions(),
        forceZip64: Boolean = false
    ): KNodeBuffer = KNodeBuffer.wrap(toByteArray(compression, forceZip64))

    suspend fun saveToFile(
        filePath: String,
        compression: OpcCompressionOptions = OpcCompressionOptions()
    ) {
        val bytes = toByteArrayAsync(compression)
        val dir = KNodeModuleAccess.path.dirname(filePath)
        if (dir.isNotEmpty() && dir != "." && dir != filePath) {
            KNodeModuleAccess.fs.mkdir(dir, KNodeFsMkdirOptions(recursive = true)).await()
        }
        KNodeModuleAccess.fs.writeFile(filePath, KNodeBuffer.wrap(bytes)).await()
        KNodeModuleAccess.logger.debugging("Saved OPC package (${bytes.size} bytes) to $filePath")
    }

    companion object {
        fun open(bytes: ByteArray, dictionary: ByteArray? = null): OpcPackage {
            val archive = OpcZipCodec.decode(bytes, dictionary = dictionary)
            return fromZipArchive(archive)
        }

        suspend fun openAsync(bytes: ByteArray, dictionary: ByteArray? = null): OpcPackage {
            val archive = OpcZipCodec.decodeAsync(bytes, dictionary = dictionary)
            return fromZipArchive(archive)
        }

        fun open(buffer: KNodeBuffer, dictionary: ByteArray? = null): OpcPackage =
            open(buffer.toByteArray(), dictionary = dictionary)

        suspend fun openFile(filePath: String, dictionary: ByteArray? = null): OpcPackage {
            val buf = KNodeModuleAccess.fs.readFile(filePath).await()
            KNodeModuleAccess.logger.debugging("Opened OPC package (${buf.length} bytes) from $filePath")
            return openAsync(buf.toByteArray(), dictionary = dictionary)
        }

        fun fromZipArchive(archive: OpcZipArchive): OpcPackage {
            val ctEntry = archive.get(OpcPartUri.CONTENT_TYPES.toZipPath())
                ?: throw OpcCorruptArchiveException("Missing required [Content_Types].xml in OPC package")
            val contentTypes = OpcContentTypes.parse(ctEntry.data.decodeToString())

            val pkgRelsEntry = archive.get(OpcPartUri.PACKAGE_RELS.toZipPath())
            val pkgRels = if (pkgRelsEntry != null) {
                OpcRelationships.parse(pkgRelsEntry.data.decodeToString())
            } else {
                OpcRelationships()
            }

            val pkg = OpcPackage(contentTypes = contentTypes, packageRelationships = pkgRels)
            val pendingPartRels = mutableListOf<Pair<OpcPartUri, OpcRelationships>>()

            for (entry in archive.entries) {
                val uri = OpcPartUri.parse(entry.path)
                if (uri.isContentTypesPart() || uri == OpcPartUri.PACKAGE_RELS) {
                    continue
                }
                val ownerPart = OpcPartUri.sourcePartUriFromRels(uri.value)
                if (ownerPart != null) {
                    pendingPartRels.add(ownerPart to OpcRelationships.parse(entry.data.decodeToString()))
                    continue
                }
                val resolvedType = contentTypes.resolveContentType(uri.value) ?: "application/octet-stream"
                pkg.parts[uri] = OpcPart(uri, resolvedType, entry.data)
            }

            for ((ownerPart, rels) in pendingPartRels) {
                pkg.partRelationships[ownerPart] = rels
            }

            return pkg
        }
    }
}
