package com.nexustools.knode.jvm

import com.nexustools.knode.exception.KNodeUnsupportedCapabilityException
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method

/**
 * Reflective JDK 22+ Foreign Function & Memory (FFM) lookup and linker helper (`java.lang.foreign.*`).
 *
 * Isolates reflective JDK 22+ API discovery so `:jvm` compiles cleanly targeting JVM 11 and
 * Android minSdk 24 while unlocking native symbol lookups when running on JDK 22+.
 */
class KNodeJvmFfmLookup private constructor(
    val linker: Any,
    val defaultLookup: Any,
    private val linkerDowncallMethod: Method,
    private val symbolFindMethod: Method,
    private val libraryLookupFactoryMethod: Method,
    private val arenaOfConfinedMethod: Method,
    private val arenaOfSharedMethod: Method
) {
    fun findSymbolInDefaultLookup(symbolName: String): Any? =
        invokeOptional(symbolFindMethod, defaultLookup, symbolName)

    fun loadLibraryLookup(libraryPathOrName: String, arena: Any): Any {
        return try {
            libraryLookupFactoryMethod.invoke(null, libraryPathOrName, arena)
        } catch (err: InvocationTargetException) {
            throw (err.targetException ?: err)
        }
    }

    fun findSymbol(symbolLookup: Any, symbolName: String): Any? =
        invokeOptional(symbolFindMethod, symbolLookup, symbolName)

    fun newConfinedArena(): AutoCloseable {
        return try {
            arenaOfConfinedMethod.invoke(null) as AutoCloseable
        } catch (err: InvocationTargetException) {
            throw (err.targetException ?: err)
        }
    }

    fun newSharedArena(): AutoCloseable {
        return try {
            arenaOfSharedMethod.invoke(null) as AutoCloseable
        } catch (err: InvocationTargetException) {
            throw (err.targetException ?: err)
        }
    }

    fun downcallHandle(symbolSegment: Any, functionDescriptor: Any, vararg linkerOptions: Any): Any {
        return try {
            val optionsArray = java.lang.reflect.Array.newInstance(optionInterfaceClass, linkerOptions.size)
            for (i in linkerOptions.indices) {
                java.lang.reflect.Array.set(optionsArray, i, linkerOptions[i])
            }
            linkerDowncallMethod.invoke(linker, symbolSegment, functionDescriptor, optionsArray)
        } catch (err: InvocationTargetException) {
            throw (err.targetException ?: err)
        }
    }

    private fun invokeOptional(method: Method, target: Any, arg: String): Any? {
        val optional = try {
            method.invoke(target, arg)
        } catch (err: InvocationTargetException) {
            throw (err.targetException ?: err)
        }
        val isPresent = optional.javaClass.getMethod("isPresent").invoke(optional) as Boolean
        return if (isPresent) optional.javaClass.getMethod("get").invoke(optional) else null
    }

    companion object {
        private val optionInterfaceClass: Class<*> by lazy {
            Class.forName("java.lang.foreign.Linker\$Option")
        }

        fun isSupported(): Boolean {
            return try {
                Class.forName("java.lang.foreign.Linker")
                Class.forName("java.lang.foreign.SymbolLookup")
                Class.forName("java.lang.foreign.FunctionDescriptor")
                Class.forName("java.lang.foreign.Arena")
                true
            } catch (_: ClassNotFoundException) {
                false
            }
        }

        fun open(): KNodeJvmFfmLookup {
            try {
                val linkerClass = Class.forName("java.lang.foreign.Linker")
                val symbolLookupClass = Class.forName("java.lang.foreign.SymbolLookup")
                val memorySegmentClass = Class.forName("java.lang.foreign.MemorySegment")
                val functionDescriptorClass = Class.forName("java.lang.foreign.FunctionDescriptor")
                val arenaClass = Class.forName("java.lang.foreign.Arena")
                val optionArrayClass = java.lang.reflect.Array.newInstance(optionInterfaceClass, 0).javaClass

                val nativeLinker = requireNotNull(linkerClass.getMethod("nativeLinker").invoke(null)) {
                    "Linker.nativeLinker() returned null"
                }
                val defaultLookup = requireNotNull(linkerClass.getMethod("defaultLookup").invoke(nativeLinker)) {
                    "Linker.defaultLookup() returned null"
                }
                val downcallMethod = linkerClass.getMethod(
                    "downcallHandle",
                    memorySegmentClass,
                    functionDescriptorClass,
                    optionArrayClass
                )
                val findMethod = symbolLookupClass.getMethod("find", String::class.java)
                val libraryLookupMethod = symbolLookupClass.getMethod(
                    "libraryLookup",
                    String::class.java,
                    arenaClass
                )
                val confinedMethod = arenaClass.getMethod("ofConfined")
                val sharedMethod = arenaClass.getMethod("ofShared")

                return KNodeJvmFfmLookup(
                    linker = nativeLinker,
                    defaultLookup = defaultLookup,
                    linkerDowncallMethod = downcallMethod,
                    symbolFindMethod = findMethod,
                    libraryLookupFactoryMethod = libraryLookupMethod,
                    arenaOfConfinedMethod = confinedMethod,
                    arenaOfSharedMethod = sharedMethod
                )
            } catch (err: ReflectiveOperationException) {
                throw KNodeUnsupportedCapabilityException(
                    capability = "jdk.ffm",
                    message = "JDK 22+ Foreign Function & Memory API (java.lang.foreign) is unavailable on this runtime",
                    cause = err
                )
            }
        }
    }
}
