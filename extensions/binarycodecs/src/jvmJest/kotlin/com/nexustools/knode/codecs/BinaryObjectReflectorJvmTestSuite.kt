package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

private enum class ReflectorRole {
    ADMIN,
    GUEST
}

private data class ReflectorNestedTag(
    val key: String = "default-key",
    val weight: Int = 10
)

private data class ReflectorUserRecord(
    val id: Long,
    val name: String,
    val active: Boolean = true,
    val role: ReflectorRole = ReflectorRole.GUEST,
    val nickname: String? = null,
    val tags: List<ReflectorNestedTag> = emptyList(),
    val scores: Map<String, Int> = emptyMap(),
    val labels: Set<String> = emptySet(),
    val numbers: IntArray = intArrayOf(1, 2)
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ReflectorUserRecord) return false
        return id == other.id &&
            name == other.name &&
            active == other.active &&
            role == other.role &&
            nickname == other.nickname &&
            tags == other.tags &&
            scores == other.scores &&
            labels == other.labels &&
            numbers.contentEquals(other.numbers)
    }

    override fun hashCode(): Int = id.hashCode()
}

private class NoArgMutableModel {
    var count: Int = 0
    var title: String = ""
}

private open class BaseInheritedModel(var baseField: String = "base")

private class DerivedReflectorModel : BaseInheritedModel() {
    @Transient
    var ignoredField: String = "skip"
    var byteVal: Byte = 0
    var shortVal: Short = 0
    var charVal: Char = 'A'
    var floatVal: Float = 0f
    var doubleVal: Double = 0.0
    var stringArr: Array<String> = emptyArray()
}

@JestSuite
val binaryObjectReflectorJvmSuite = jestSuite("BinaryObjectReflectorJvm") {
    describe("JVM reflection serialization and instantiation") {
        it("round-trips nested data classes, enums, default arguments, nullable fields, and collections via BinaryJson & BinaryPlist") {
            val record = ReflectorUserRecord(
                id = 42L,
                name = "Alice",
                active = false,
                role = ReflectorRole.ADMIN,
                nickname = null,
                tags = listOf(ReflectorNestedTag("core", 99)),
                scores = linkedMapOf("math" to 100, "cs" to 98),
                labels = linkedSetOf("alpha", "beta"),
                numbers = intArrayOf(7, 8, 9)
            )

            val jsonBytes = BinaryJson.encodeDataClass(record)
            val fromJson = BinaryJson.decodeDataClass<ReflectorUserRecord>(jsonBytes)
            expect(fromJson).toEqual(record)

            val plistBytes = BinaryPlist.encodeDataClass(record)
            val fromPlist = BinaryPlist.decodeDataClass<ReflectorUserRecord>(plistBytes)
            expect(fromPlist).toEqual(record)
        }

        it("applies Kotlin default parameter values when fields are omitted") {
            val partial = BinaryValue.ofObject(
                linkedMapOf(
                    "id" to BinaryValue.ofInt64(7L),
                    "name" to BinaryValue.ofString("Bob")
                )
            )
            val instantiated = BinaryObjectCodec.fromValue<ReflectorUserRecord>(partial)
            expect(instantiated).toBeNotNull()
            expect(instantiated!!.id).toBe(7L)
            expect(instantiated.name).toBe("Bob")
            expect(instantiated.active).toBe(true)
            expect(instantiated.role).toBe(ReflectorRole.GUEST)
            expect(instantiated.nickname).toBeNull()
            expect(instantiated.numbers).toEqual(intArrayOf(1, 2))
        }

        it("supports no-arg mutable classes, enum resolution, and rejects primitives in extractObjectFields") {
            expect(BinaryObjectReflector.extractObjectFields(123)).toBeNull()
            expect(BinaryObjectReflector.extractObjectFields("text")).toBeNull()
            expect(BinaryObjectReflector.extractObjectFields(true)).toBeNull()

            expect(BinaryObjectReflector.resolveEnumConstant(ReflectorRole::class, "ADMIN", null))
                .toBe(ReflectorRole.ADMIN)
            expect(BinaryObjectReflector.resolveEnumConstant(ReflectorRole::class, "UNKNOWN", ReflectorRole.GUEST))
                .toBe(ReflectorRole.GUEST)

            val model = NoArgMutableModel().apply {
                count = 15
                title = "hello"
            }
            val encoded = BinaryObjectCodec.toValue(model)
            val decoded = BinaryObjectCodec.fromValue<NoArgMutableModel>(encoded)
            expect(decoded).toBeNotNull()
            expect(decoded!!.count).toBe(15)
            expect(decoded.title).toBe("hello")

            val bufVal = BinaryObjectCodec.toValue(KNodeBuffer.from("abc"))
            expect(bufVal.isBytes).toBe(true)

            val derived = DerivedReflectorModel().apply {
                baseField = "parent-ok"
                ignoredField = "should-not-serialize"
                byteVal = 9
                shortVal = 300
                charVal = 'Q'
                floatVal = 2.5f
                doubleVal = 7.75
                stringArr = arrayOf("one", "two")
            }
            val derivedVal = BinaryObjectCodec.toValue(derived)
            expect(derivedVal["ignoredField"]).toBeNull()
            expect(derivedVal["baseField"]?.asString()).toBe("parent-ok")
            val rehydrated = BinaryObjectCodec.fromValue<DerivedReflectorModel>(derivedVal)!!
            expect(rehydrated.baseField).toBe("parent-ok")
            expect(rehydrated.byteVal).toBe(9.toByte())
            expect(rehydrated.shortVal).toBe(300.toShort())
            expect(rehydrated.charVal).toBe('Q')
            expect(rehydrated.floatVal).toBe(2.5f)
            expect(rehydrated.doubleVal).toBe(7.75)
            expect(rehydrated.stringArr).toEqual(arrayOf("one", "two"))
        }
    }
}
