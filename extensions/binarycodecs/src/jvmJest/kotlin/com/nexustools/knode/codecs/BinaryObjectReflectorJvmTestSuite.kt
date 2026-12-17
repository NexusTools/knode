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

private class CustomCodecNumberJvm(private val raw: Double) : Number() {
    override fun toByte(): Byte = raw.toInt().toByte()
    override fun toDouble(): Double = raw
    override fun toFloat(): Float = raw.toFloat()
    override fun toInt(): Int = raw.toInt()
    override fun toLong(): Long = raw.toLong()
    override fun toShort(): Short = raw.toInt().toShort()
}

private class NoArgMutableModel {
    var count: Int = 0
    var title: String = ""
}

private abstract class AbstractReflectorTarget(val x: Int = 1)

private class MultiArgNoDefaults(val code: Int, val title: String)

private open class FinalAndStaticFieldsModel {
    val immutableVal: Int = 5
    var mutableTitle: String = "init"
    companion object {
        const val CONST_TAG: String = "skip"
    }
}

private data class GenericWildcardHolder(
    val numbers: List<out Number> = emptyList(),
    val taggedMap: Map<String, out Any?> = emptyMap()
)

private data class AllArraysAndDefaultsRecord(
    val requiredInt: Int = 77,
    val optionalName: String? = "default-opt",
    val flags: BooleanArray = booleanArrayOf(true),
    val bytes: ByteArray = byteArrayOf(1),
    val shorts: ShortArray = shortArrayOf(2),
    val chars: CharArray = charArrayOf('a'),
    val longs: LongArray = longArrayOf(3L),
    val floats: FloatArray = floatArrayOf(1.5f),
    val doubles: DoubleArray = doubleArrayOf(2.5),
    val setOfNums: Set<Int> = emptySet(),
    val dict: Map<String, Int> = emptyMap(),
    val nestedList: List<String> = emptyList(),
    val anyVal: Any? = null
)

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

            val customNumVal = BinaryValue.ofNumber(CustomCodecNumberJvm(12.5))
            expect(customNumVal.isFloatingPoint).toBe(true)
            expect(customNumVal.asDouble()).toBe(12.5)
        }

        it("fails fast on InaccessibleObjectException and uses explicit BinaryCodec before reflection") {
            BinaryCodecRegistry.register(object : BinaryCodec<java.io.File> {
                override fun encode(value: java.io.File): BinaryValue = BinaryValue.ofString(value.path)
                override fun decode(value: BinaryValue): java.io.File = java.io.File(value.asString() ?: "")
            })
            try {
                val encodedFile = BinaryObjectCodec.toValue(java.io.File("sample.txt"))
                expect(encodedFile.asString()).toBe("sample.txt")
                expect(BinaryObjectCodec.fromValue<java.io.File>(encodedFile)?.path).toBe("sample.txt")
            } finally {
                BinaryCodecRegistry.unregister<java.io.File>()
            }

            if (Runtime.version().feature() >= 17) {
                expect {
                    BinaryObjectReflector.extractObjectFields(java.time.Instant.ofEpochSecond(123456L))
                }.toThrow(java.lang.reflect.InaccessibleObjectException::class)
            }
        }

        it("covers primitive arrays, null default mask handling, type mismatches, and abstract targets") {
            expect(BinaryObjectCodec.fromValue<Runnable>(BinaryValue.ofObject(emptyMap()))).toBeNull()
            expect(BinaryObjectCodec.fromValue<AbstractReflectorTarget>(BinaryValue.ofObject(emptyMap()))).toBeNull()
            expect(BinaryObjectReflector.resolveEnumConstant(ReflectorNestedTag::class, "X", null)).toBeNull()

            val fullInput = BinaryValue.ofObject(
                linkedMapOf(
                    "requiredInt" to BinaryValue.Null,
                    "optionalName" to BinaryValue.Null,
                    "flags" to BinaryValue.ofArray(listOf(BinaryValue.ofBoolean(false), BinaryValue.ofBoolean(true))),
                    "bytes" to BinaryValue.ofBytes(byteArrayOf(9, 10)),
                    "shorts" to BinaryValue.ofArray(listOf(BinaryValue.ofInt16(4), BinaryValue.ofInt16(5))),
                    "chars" to BinaryValue.ofString("XY"),
                    "longs" to BinaryValue.ofArray(listOf(BinaryValue.ofInt64(99L))),
                    "floats" to BinaryValue.ofArray(listOf(BinaryValue.ofFloat32(3.25f))),
                    "doubles" to BinaryValue.ofArray(listOf(BinaryValue.ofFloat64(8.5))),
                    "setOfNums" to BinaryValue.ofArray(listOf(BinaryValue.ofInt32(10))),
                    "dict" to BinaryValue.ofMap(linkedMapOf("a" to BinaryValue.ofInt32(2))),
                    "nestedList" to BinaryValue.ofArray(listOf(BinaryValue.ofString("ok"))),
                    "anyVal" to BinaryValue.ofString("plain-any")
                )
            )
            val instantiated = BinaryObjectCodec.fromValue<AllArraysAndDefaultsRecord>(fullInput)!!
            expect(instantiated.requiredInt).toBe(77)
            expect(instantiated.optionalName).toBeNull()
            expect(instantiated.flags).toEqual(booleanArrayOf(false, true))
            expect(instantiated.bytes).toEqual(byteArrayOf(9, 10))
            expect(instantiated.shorts).toEqual(shortArrayOf(4, 5))
            expect(instantiated.chars).toEqual(charArrayOf('X', 'Y'))
            expect(instantiated.longs).toEqual(longArrayOf(99L))
            expect(instantiated.floats).toEqual(floatArrayOf(3.25f))
            expect(instantiated.doubles).toEqual(doubleArrayOf(8.5))
            expect(instantiated.setOfNums).toEqual(setOf(10))
            expect(instantiated.dict).toEqual(mapOf("a" to 2))
            expect(instantiated.nestedList).toEqual(listOf("ok"))
            expect(instantiated.anyVal).toBe("plain-any")

            // Mismatched container types yield nulls -> fallback/null safely handled
            val mismatched = BinaryObjectReflector.instantiateObject(
                DerivedReflectorModel::class,
                linkedMapOf("stringArr" to BinaryValue.ofInt32(5)),
                null
            )!!
            expect(mismatched.stringArr).toBeNull()

            // Non-default constructor invocation, incomplete primitives returning default, wildcards, and container mismatches
            val multiArg = BinaryObjectReflector.instantiateObject(
                MultiArgNoDefaults::class,
                linkedMapOf("code" to BinaryValue.ofInt32(8), "title" to BinaryValue.ofString("ok")),
                null
            )!!
            expect(multiArg.code).toBe(8)
            expect(multiArg.title).toBe("ok")

            val fallbackMulti = MultiArgNoDefaults(1, "fb")
            expect(
                BinaryObjectReflector.instantiateObject(
                    MultiArgNoDefaults::class,
                    linkedMapOf("title" to BinaryValue.ofString("missing-int")),
                    fallbackMulti
                )
            ).toBe(fallbackMulti)

            val noArgWithMissingField = BinaryObjectReflector.instantiateObject(
                FinalAndStaticFieldsModel::class,
                linkedMapOf("mutableTitle" to BinaryValue.ofString("updated")),
                null
            )!!
            expect(noArgWithMissingField.mutableTitle).toBe("updated")

            val wildcardVal = BinaryValue.ofObject(
                linkedMapOf(
                    "numbers" to BinaryValue.ofArray(listOf(BinaryValue.ofInt32(3), BinaryValue.ofFloat64(4.5))),
                    "taggedMap" to BinaryValue.ofMap(linkedMapOf("k" to BinaryValue.ofString("v")))
                )
            )
            val wildcardDecoded = BinaryObjectCodec.fromValue<GenericWildcardHolder>(wildcardVal)!!
            expect(wildcardDecoded.numbers.size).toBe(2)
            expect(wildcardDecoded.taggedMap["k"]).toBe("v")

            val badContainers = BinaryObjectReflector.instantiateObject(
                AllArraysAndDefaultsRecord::class,
                linkedMapOf(
                    "setOfNums" to BinaryValue.ofInt32(1),
                    "dict" to BinaryValue.ofInt32(1),
                    "nestedList" to BinaryValue.ofInt32(1)
                ),
                null
            )!!
            expect(badContainers.setOfNums).toEqual(emptySet<Int>())
            expect(badContainers.dict).toEqual(emptyMap<String, Int>())
            expect(badContainers.nestedList).toEqual(emptyList<String>())
        }
    }
}
