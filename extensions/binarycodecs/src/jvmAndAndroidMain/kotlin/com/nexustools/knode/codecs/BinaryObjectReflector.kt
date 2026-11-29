package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer
import java.lang.reflect.Array as JavaReflectArray
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.lang.reflect.WildcardType
import kotlin.reflect.KClass

internal actual object BinaryObjectReflector {

    private data class DefaultConstructorLayout(
        val defaultCtor: Constructor<*>,
        val realParamCount: Int,
        val maskWordCount: Int,
        val primaryCtor: Constructor<*>?
    )

    actual fun extractObjectFields(instance: Any): Map<String, Any?>? {
        val jClass = instance::class.java
        if (jClass.isPrimitive || jClass == String::class.java || instance is Number || instance is Boolean) {
            return null
        }
        val fields = linkedMapOf<String, Any?>()
        var current: Class<*>? = jClass
        val hierarchy = mutableListOf<Class<*>>()
        while (current != null && current != Any::class.java) {
            hierarchy.add(current)
            current = current.superclass
        }
        for (i in hierarchy.lastIndex downTo 0) {
            for (field in hierarchy[i].declaredFields) {
                if (Modifier.isStatic(field.modifiers) || Modifier.isTransient(field.modifiers)) continue
                if (field.isSynthetic) continue
                try {
                    field.isAccessible = true
                    fields[field.name] = field.get(instance)
                } catch (_: Throwable) {
                }
            }
        }
        return if (fields.isEmpty()) null else fields
    }

    @Suppress("UNCHECKED_CAST")
    actual fun <T : Any> instantiateObject(
        targetClass: KClass<T>,
        fields: Map<String, BinaryValue>,
        defaultValue: T?
    ): T? {
        val jClass = targetClass.java
        val allCtors = jClass.declaredConstructors.toList()
        for (ctor in allCtors) {
            try {
                ctor.isAccessible = true
            } catch (_: Throwable) {
            }
        }
        val instanceFields = collectDeclarationFields(jClass)

        val defaultLayouts = resolveDefaultConstructorLayouts(allCtors)
        for (layout in defaultLayouts) {
            val instance = tryInvokeDefaultConstructor<T>(layout, instanceFields, fields)
            if (instance != null) return instance
        }

        val regularCtors = allCtors
            .filter { !it.isSynthetic }
            .sortedByDescending { it.parameterCount }
        for (ctor in regularCtors) {
            val params = ctor.parameters
            if (params.isEmpty()) {
                try {
                    val instance = ctor.newInstance() as T
                    applyDeclaredFields(jClass, instance, fields)
                    return instance
                } catch (_: Throwable) {
                    continue
                }
            }
            val paramNames = resolveParameterNames(ctor, ctor.parameterCount, instanceFields)
            val paramTypes = ctor.parameterTypes
            val genericTypes = ctor.genericParameterTypes
            val args = arrayOfNulls<Any>(params.size)
            var matched = true
            for (i in params.indices) {
                val pType = paramTypes[i]
                val gType = genericTypes.getOrElse(i) { pType }
                val raw = fields[paramNames[i]]
                if (raw == null) {
                    if (pType.isPrimitive) {
                        matched = false
                        break
                    }
                    args[i] = null
                } else {
                    args[i] = convertForJavaType(raw, gType, pType)
                }
            }
            if (matched) {
                try {
                    return ctor.newInstance(*args) as T
                } catch (_: Throwable) {
                }
            }
        }
        return defaultValue
    }

    @Suppress("UNCHECKED_CAST")
    actual fun <T : Any> resolveEnumConstant(
        targetClass: KClass<T>,
        name: String,
        defaultValue: T?
    ): T? {
        val jClass = targetClass.java
        if (!jClass.isEnum) return defaultValue
        val constants = jClass.enumConstants ?: return defaultValue
        for (c in constants) {
            if ((c as Enum<*>).name == name) {
                return c as T
            }
        }
        return defaultValue
    }

    private fun collectDeclarationFields(jClass: Class<*>): List<Field> {
        val result = ArrayList<Field>()
        for (field in jClass.declaredFields) {
            if (Modifier.isStatic(field.modifiers) || Modifier.isTransient(field.modifiers)) continue
            if (field.isSynthetic) continue
            try {
                field.isAccessible = true
            } catch (_: Throwable) {
            }
            result.add(field)
        }
        return result
    }

    private fun resolveDefaultConstructorLayouts(allCtors: List<Constructor<*>>): List<DefaultConstructorLayout> {
        val nonSynthetic = allCtors.filter { !it.isSynthetic }
        val layouts = ArrayList<DefaultConstructorLayout>()
        for (ctor in allCtors) {
            if (!ctor.isSynthetic) continue
            val paramTypes = ctor.parameterTypes
            val total = paramTypes.size
            if (total < 3) continue
            if (paramTypes[total - 1].name != DEFAULT_MARKER_CLASS_NAME) continue
            var resolved: DefaultConstructorLayout? = null
            for (realCount in (total - 2) downTo 1) {
                val maskWords = (realCount + 31) / 32
                if (realCount + maskWords + 1 != total) continue
                var allMasksInt = true
                for (m in 0 until maskWords) {
                    if (paramTypes[realCount + m] != Int::class.javaPrimitiveType) {
                        allMasksInt = false
                        break
                    }
                }
                if (!allMasksInt) continue
                val primary = nonSynthetic.firstOrNull { candidate ->
                    candidate.parameterCount == realCount &&
                        candidate.parameterTypes.indices.all { idx -> candidate.parameterTypes[idx] == paramTypes[idx] }
                }
                resolved = DefaultConstructorLayout(ctor, realCount, maskWords, primary)
                break
            }
            if (resolved != null) {
                layouts.add(resolved)
            }
        }
        return layouts.sortedByDescending { it.realParamCount }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> tryInvokeDefaultConstructor(
        layout: DefaultConstructorLayout,
        instanceFields: List<Field>,
        fields: Map<String, BinaryValue>
    ): T? {
        val realCount = layout.realParamCount
        val total = layout.defaultCtor.parameterCount
        val signatureCtor = layout.primaryCtor ?: layout.defaultCtor
        val paramNames = resolveParameterNames(signatureCtor, realCount, instanceFields)
        val paramTypes = signatureCtor.parameterTypes
        val genericTypes = signatureCtor.genericParameterTypes
        val params = signatureCtor.parameters
        val masks = IntArray(layout.maskWordCount)
        val args = arrayOfNulls<Any>(total)

        for (i in 0 until realCount) {
            val pType = paramTypes[i]
            val gType = genericTypes.getOrElse(i) { pType }
            val name = paramNames[i]
            val raw = fields[name]
            val annotations = params.getOrNull(i)?.annotations ?: emptyArray()
            val hasNotNull = annotations.any { it.annotationClass.java.simpleName == "NotNull" }
            val hasNullable = annotations.any { it.annotationClass.java.simpleName == "Nullable" }
            if (raw == null) {
                masks[i / 32] = masks[i / 32] or (1 shl (i % 32))
                args[i] = defaultPlaceholderForType(pType)
            } else if (raw.isNull) {
                if (pType.isPrimitive || (hasNotNull && !hasNullable)) {
                    masks[i / 32] = masks[i / 32] or (1 shl (i % 32))
                    args[i] = defaultPlaceholderForType(pType)
                } else {
                    args[i] = null
                }
            } else {
                args[i] = convertForJavaType(raw, gType, pType)
            }
        }

        for (m in 0 until layout.maskWordCount) {
            args[realCount + m] = masks[m]
        }
        args[total - 1] = null

        return try {
            layout.defaultCtor.newInstance(*args) as T
        } catch (_: Throwable) {
            null
        }
    }

    private fun resolveParameterNames(
        ctor: Constructor<*>,
        realCount: Int,
        instanceFields: List<Field>
    ): List<String> {
        val params = ctor.parameters
        val paramTypes = ctor.parameterTypes
        val canMapFromFields = instanceFields.size >= realCount &&
            (0 until realCount).all { i -> instanceFields[i].type == paramTypes[i] }
        val names = ArrayList<String>(realCount)
        for (i in 0 until realCount) {
            val p = params[i]
            val resolved = when {
                p.isNamePresent -> p.name
                canMapFromFields -> instanceFields[i].name
                i < instanceFields.size -> instanceFields[i].name
                else -> p.name
            }
            names.add(resolved)
        }
        return names
    }

    private fun defaultPlaceholderForType(type: Class<*>): Any? = when (type) {
        Boolean::class.javaPrimitiveType -> false
        Byte::class.javaPrimitiveType -> 0.toByte()
        Short::class.javaPrimitiveType -> 0.toShort()
        Char::class.javaPrimitiveType -> '\u0000'
        Int::class.javaPrimitiveType -> 0
        Long::class.javaPrimitiveType -> 0L
        Float::class.javaPrimitiveType -> 0f
        Double::class.javaPrimitiveType -> 0.0
        else -> null
    }

    private fun applyDeclaredFields(
        clazz: Class<*>,
        instance: Any,
        fields: Map<String, BinaryValue>
    ) {
        var current: Class<*>? = clazz
        while (current != null && current != Any::class.java) {
            for (field in current.declaredFields) {
                if (Modifier.isStatic(field.modifiers) || Modifier.isFinal(field.modifiers)) continue
                val bv = fields[field.name] ?: continue
                try {
                    field.isAccessible = true
                    field.set(instance, convertForJavaType(bv, field.genericType, field.type))
                } catch (_: Throwable) {
                }
            }
            current = current.superclass
        }
    }

    private fun unwrapGenericType(type: Type): Type = when (type) {
        is WildcardType -> type.upperBounds.firstOrNull() ?: Any::class.java
        else -> type
    }

    private fun rawClassOf(type: Type): Class<*> = when (val unwrapped = unwrapGenericType(type)) {
        is Class<*> -> unwrapped
        is ParameterizedType -> (unwrapped.rawType as? Class<*>) ?: Any::class.java
        else -> Any::class.java
    }

    private fun convertForJavaType(value: BinaryValue, genericType: Type, rawType: Class<*>): Any? {
        if (value.isNull) return null
        val unwrappedType = unwrapGenericType(genericType)
        val effectiveRaw = if (unwrappedType is Class<*>) unwrappedType else rawType

        return when {
            effectiveRaw == BinaryValue::class.java -> value
            effectiveRaw == String::class.java || effectiveRaw == CharSequence::class.java -> value.asString()
            effectiveRaw == Boolean::class.javaPrimitiveType || effectiveRaw == Boolean::class.javaObjectType ->
                value.asBoolean()
            effectiveRaw == Byte::class.javaPrimitiveType || effectiveRaw == Byte::class.javaObjectType ->
                value.asByte()
            effectiveRaw == Short::class.javaPrimitiveType || effectiveRaw == Short::class.javaObjectType ->
                value.asShort()
            effectiveRaw == Char::class.javaPrimitiveType || effectiveRaw == Char::class.javaObjectType ->
                value.asString()?.firstOrNull() ?: value.asInt().toChar()
            effectiveRaw == Int::class.javaPrimitiveType || effectiveRaw == Int::class.javaObjectType ->
                value.asInt()
            effectiveRaw == Long::class.javaPrimitiveType || effectiveRaw == Long::class.javaObjectType ->
                value.asLong()
            effectiveRaw == Float::class.javaPrimitiveType || effectiveRaw == Float::class.javaObjectType ->
                value.asFloat()
            effectiveRaw == Double::class.javaPrimitiveType || effectiveRaw == Double::class.javaObjectType ->
                value.asDouble()
            effectiveRaw == KNodeBuffer::class.java -> BinaryObjectCodec.fromValue(value, KNodeBuffer::class)
            effectiveRaw == ByteArray::class.java -> BinaryObjectCodec.fromValue(value, ByteArray::class)
            effectiveRaw == ShortArray::class.java -> BinaryObjectCodec.fromValue(value, ShortArray::class)
            effectiveRaw == CharArray::class.java -> BinaryObjectCodec.fromValue(value, CharArray::class)
            effectiveRaw == IntArray::class.java -> BinaryObjectCodec.fromValue(value, IntArray::class)
            effectiveRaw == LongArray::class.java -> BinaryObjectCodec.fromValue(value, LongArray::class)
            effectiveRaw == FloatArray::class.java -> BinaryObjectCodec.fromValue(value, FloatArray::class)
            effectiveRaw == DoubleArray::class.java -> BinaryObjectCodec.fromValue(value, DoubleArray::class)
            effectiveRaw == BooleanArray::class.java -> BinaryObjectCodec.fromValue(value, BooleanArray::class)
            effectiveRaw.isEnum -> resolveEnumConstant(effectiveRaw.kotlin, value.asString() ?: "", null)
            Set::class.java.isAssignableFrom(effectiveRaw) -> {
                if (!value.isArray) {
                    null
                } else {
                    val elemType = (unwrappedType as? ParameterizedType)?.actualTypeArguments?.getOrNull(0)
                        ?: Any::class.java
                    val elemRaw = rawClassOf(elemType)
                    val out = LinkedHashSet<Any?>(value.arrayElements.size)
                    for (item in value.arrayElements) {
                        out.add(convertForJavaType(item, elemType, elemRaw))
                    }
                    out
                }
            }
            Iterable::class.java.isAssignableFrom(effectiveRaw) -> {
                if (!value.isArray) {
                    null
                } else {
                    val elemType = (unwrappedType as? ParameterizedType)?.actualTypeArguments?.getOrNull(0)
                        ?: Any::class.java
                    val elemRaw = rawClassOf(elemType)
                    val out = ArrayList<Any?>(value.arrayElements.size)
                    for (item in value.arrayElements) {
                        out.add(convertForJavaType(item, elemType, elemRaw))
                    }
                    out
                }
            }
            Map::class.java.isAssignableFrom(effectiveRaw) -> {
                if (!value.isMap && !value.isObject) {
                    null
                } else {
                    val valType = (unwrappedType as? ParameterizedType)?.actualTypeArguments?.getOrNull(1)
                        ?: Any::class.java
                    val valRaw = rawClassOf(valType)
                    val out = LinkedHashMap<String, Any?>(value.mapEntries.size)
                    for ((k, v) in value.mapEntries) {
                        out[k] = convertForJavaType(v, valType, valRaw)
                    }
                    out
                }
            }
            effectiveRaw.isArray -> {
                if (!value.isArray) {
                    null
                } else {
                    val compClass = effectiveRaw.componentType
                    val arr = JavaReflectArray.newInstance(compClass, value.arrayElements.size)
                    for (idx in value.arrayElements.indices) {
                        JavaReflectArray.set(
                            arr,
                            idx,
                            convertForJavaType(value.arrayElements[idx], compClass, compClass)
                        )
                    }
                    arr
                }
            }
            effectiveRaw == Any::class.java -> value.toPlainValue()
            else -> BinaryObjectCodec.fromValue(value, effectiveRaw.kotlin)
        }
    }

    private const val DEFAULT_MARKER_CLASS_NAME = "kotlin.jvm.internal.DefaultConstructorMarker"
}
