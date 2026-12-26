package com.nexustools.knode.opc

/**
 * Manages ECMA-376 `[Content_Types].xml` `Default` extension mappings and `Override` part mappings.
 */
class OpcContentTypes {
    val defaults: LinkedHashMap<String, String> = linkedMapOf(
        "rels" to RELS_CONTENT_TYPE,
        "xml" to XML_CONTENT_TYPE
    )
    val overrides: LinkedHashMap<String, String> = linkedMapOf()

    fun putDefault(extension: String, contentType: String) {
        val ext = normalizeExtension(extension)
        if (ext.isEmpty()) {
            throw OpcXmlParseException("ContentTypes Default Extension must not be empty")
        }
        val trimmedType = contentType.trim()
        if (trimmedType.isEmpty()) {
            throw OpcXmlParseException("ContentTypes ContentType must not be empty for extension '$ext'")
        }
        defaults[ext] = trimmedType
    }

    fun removeDefault(extension: String): Boolean =
        defaults.remove(normalizeExtension(extension)) != null

    fun putOverride(partUri: String, contentType: String) {
        val uri = OpcPartUri.normalize(partUri)
        val trimmedType = contentType.trim()
        if (trimmedType.isEmpty()) {
            throw OpcXmlParseException("ContentTypes ContentType must not be empty for part '$uri'")
        }
        overrides[uri] = trimmedType
    }

    fun removeOverride(partUri: String): Boolean =
        overrides.remove(OpcPartUri.normalize(partUri)) != null

    fun resolveContentType(partUri: String): String? {
        val parsed = OpcPartUri.parse(partUri)
        overrides[parsed.value]?.let { return it }
        val ext = parsed.extension
        return if (ext.isNotEmpty()) defaults[ext] else null
    }

    fun registerPartContentType(partUri: String, contentType: String) {
        val parsed = OpcPartUri.parse(partUri)
        val trimmedType = contentType.trim()
        if (trimmedType.isEmpty()) {
            throw OpcXmlParseException("Part content type must not be empty for '${parsed.value}'")
        }
        val ext = parsed.extension
        if (ext.isNotEmpty() && defaults[ext] == trimmedType) {
            overrides.remove(parsed.value)
        } else {
            overrides[parsed.value] = trimmedType
        }
    }

    fun toXmlDocument(): OpcXmlDocument {
        val root = OpcXmlElement(
            tagName = "Types",
            attributes = linkedMapOf("xmlns" to NAMESPACE)
        )
        for ((ext, type) in defaults) {
            root.addChild(
                OpcXmlElement(
                    tagName = "Default",
                    attributes = linkedMapOf(
                        "Extension" to ext,
                        "ContentType" to type
                    )
                )
            )
        }
        for ((partName, type) in overrides) {
            root.addChild(
                OpcXmlElement(
                    tagName = "Override",
                    attributes = linkedMapOf(
                        "PartName" to partName,
                        "ContentType" to type
                    )
                )
            )
        }
        return OpcXmlDocument(root = root)
    }

    fun toXmlString(indent: Int = 2): String =
        OpcXmlCodec.stringify(toXmlDocument(), indent = indent, includeDeclaration = true)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OpcContentTypes) return false
        return defaults == other.defaults && overrides == other.overrides
    }

    override fun hashCode(): Int = 31 * defaults.hashCode() + overrides.hashCode()

    companion object {
        const val NAMESPACE: String = "http://schemas.openxmlformats.org/package/2006/content-types"
        const val RELS_CONTENT_TYPE: String = "application/vnd.openxmlformats-package.relationships+xml"
        const val XML_CONTENT_TYPE: String = "application/xml"

        private fun normalizeExtension(extension: String): String =
            extension.trim().removePrefix(".").lowercase()

        fun parse(xml: String): OpcContentTypes = parse(OpcXmlCodec.parse(xml))

        fun parse(document: OpcXmlDocument): OpcContentTypes {
            val root = document.root
            if (root.tagName != "Types") {
                throw OpcXmlParseException("Expected root element <Types> in [Content_Types].xml, got <${root.tagName}>")
            }
            val result = OpcContentTypes()
            result.defaults.clear()
            result.overrides.clear()

            for (child in root.children) {
                when (child.tagName) {
                    "Default" -> {
                        val ext = child.attr("Extension")
                            ?: throw OpcXmlParseException("<Default> missing Extension attribute")
                        val contentType = child.attr("ContentType")
                            ?: throw OpcXmlParseException("<Default> missing ContentType attribute")
                        result.putDefault(ext, contentType)
                    }
                    "Override" -> {
                        val partName = child.attr("PartName")
                            ?: throw OpcXmlParseException("<Override> missing PartName attribute")
                        val contentType = child.attr("ContentType")
                            ?: throw OpcXmlParseException("<Override> missing ContentType attribute")
                        result.putOverride(partName, contentType)
                    }
                }
            }
            if (!result.defaults.containsKey("rels")) {
                result.defaults["rels"] = RELS_CONTENT_TYPE
            }
            return result
        }
    }
}
