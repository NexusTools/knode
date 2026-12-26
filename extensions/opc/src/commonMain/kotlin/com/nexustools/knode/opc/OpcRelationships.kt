package com.nexustools.knode.opc

/**
 * Collection of [OpcRelationship] entries serialized to `/_rels/.rels` or `/<dir>/_rels/<name>.rels`.
 */
class OpcRelationships {
    private val items = LinkedHashMap<String, OpcRelationship>()
    private var nextAutoId: Int = 1

    val size: Int
        get() = items.size

    fun isEmpty(): Boolean = items.isEmpty()

    fun add(relationship: OpcRelationship): OpcRelationship {
        if (relationship.id.isBlank()) {
            throw OpcXmlParseException("OPC Relationship Id must not be blank")
        }
        if (relationship.type.isBlank()) {
            throw OpcXmlParseException("OPC Relationship Type must not be blank")
        }
        items[relationship.id] = relationship
        return relationship
    }

    fun add(
        type: String,
        target: String,
        id: String? = null,
        targetMode: String? = null
    ): OpcRelationship {
        val resolvedId = id ?: allocateId()
        return add(OpcRelationship(id = resolvedId, type = type, target = target, targetMode = targetMode))
    }

    fun all(): List<OpcRelationship> = items.values.toList()

    fun byType(type: String): List<OpcRelationship> =
        items.values.filter { it.type == type }

    fun byId(id: String): OpcRelationship? = items[id]

    fun remove(id: String): Boolean = items.remove(id) != null

    fun clear() {
        items.clear()
        nextAutoId = 1
    }

    private fun allocateId(): String {
        while (true) {
            val candidate = "rId${nextAutoId++}"
            if (!items.containsKey(candidate)) {
                return candidate
            }
        }
    }

    fun toXmlDocument(): OpcXmlDocument {
        val root = OpcXmlElement(
            tagName = "Relationships",
            attributes = linkedMapOf("xmlns" to NAMESPACE)
        )
        for (rel in items.values) {
            val attrs = linkedMapOf(
                "Id" to rel.id,
                "Type" to rel.type,
                "Target" to rel.target
            )
            if (rel.targetMode != null) {
                attrs["TargetMode"] = rel.targetMode
            }
            root.addChild(OpcXmlElement(tagName = "Relationship", attributes = attrs))
        }
        return OpcXmlDocument(root = root)
    }

    fun toXmlString(indent: Int = 2): String =
        OpcXmlCodec.stringify(toXmlDocument(), indent = indent, includeDeclaration = true)

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OpcRelationships) return false
        return items == other.items
    }

    override fun hashCode(): Int = items.hashCode()

    companion object {
        const val NAMESPACE: String = "http://schemas.openxmlformats.org/package/2006/relationships"

        fun parse(xml: String): OpcRelationships = parse(OpcXmlCodec.parse(xml))

        fun parse(document: OpcXmlDocument): OpcRelationships {
            val root = document.root
            if (root.tagName != "Relationships") {
                throw OpcXmlParseException(
                    "Expected root element <Relationships> in .rels XML, got <${root.tagName}>"
                )
            }
            val result = OpcRelationships()
            for (child in root.children) {
                if (child.tagName == "Relationship") {
                    val id = child.attr("Id")
                        ?: throw OpcXmlParseException("<Relationship> missing Id attribute")
                    val type = child.attr("Type")
                        ?: throw OpcXmlParseException("<Relationship> missing Type attribute")
                    val target = child.attr("Target")
                        ?: throw OpcXmlParseException("<Relationship> missing Target attribute")
                    val targetMode = child.attr("TargetMode")
                    result.add(OpcRelationship(id = id, type = type, target = target, targetMode = targetMode))
                }
            }
            return result
        }
    }
}
