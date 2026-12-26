package com.nexustools.knode.wifi

import com.nexustools.knode.wifi.internal.WifiChannelFrequencyHelper
import java.lang.invoke.MethodHandle
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.Optional

/**
 * JDK 22+ `java.lang.foreign` FFM bridge to Windows `wlanapi.dll`
 * (`WlanOpenHandle`, `WlanEnumInterfaces`, `WlanScan`, `WlanGetAvailableNetworkList`,
 * `WlanGetNetworkBssList`, `WlanFreeMemory`, `WlanCloseHandle`).
 */
internal class JvmWindowsWlanFfmBridge {
    private class NativeHandles(
        val nullSeg: Any,
        val arenaOfConfinedMethod: Method,
        val arenaAllocateBytesMethod: Method,
        val arenaAllocateIntMethod: Method,
        val arenaAllocateAddrMethod: Method,
        val arenaCloseMethod: Method,
        val segGetByteMethod: Method,
        val segGetShortMethod: Method,
        val segGetIntMethod: Method,
        val segGetAddrMethod: Method,
        val segSetAddrMethod: Method,
        val segReinterpretMethod: Method,
        val segAsSliceMethod: Method,
        val segAddressMethod: Method,
        val javaByteLayout: Any,
        val javaShortLayout: Any,
        val javaIntLayout: Any,
        val addressLayout: Any,
        val wlanOpenHandleFn: MethodHandle,
        val wlanCloseHandleFn: MethodHandle,
        val wlanEnumInterfacesFn: MethodHandle,
        val wlanScanFn: MethodHandle?,
        val wlanGetAvailableNetworkListFn: MethodHandle?,
        val wlanGetNetworkBssListFn: MethodHandle,
        val wlanFreeMemoryFn: MethodHandle
    )

    private val handles: NativeHandles? by lazy { initOrNull() }

    val isAvailable: Boolean
        get() {
            val h = handles ?: return false
            val arena = h.arenaOfConfinedMethod.invoke(null)
            try {
                val negVer = h.arenaAllocateIntMethod.invoke(arena, h.javaIntLayout)
                val handleOut = h.arenaAllocateAddrMethod.invoke(arena, h.addressLayout)
                val rc = h.wlanOpenHandleFn.invokeWithArguments(2, h.nullSeg, negVer, handleOut) as Int
                if (rc == 0) {
                    val clientHandle = h.segGetAddrMethod.invoke(handleOut, h.addressLayout, 0L)
                    if (!isNullSeg(h, clientHandle)) {
                        h.wlanCloseHandleFn.invokeWithArguments(clientHandle, h.nullSeg)
                        return true
                    }
                }
                return false
            } finally {
                h.arenaCloseMethod.invoke(arena)
            }
        }

    fun scanAccessPoints(): List<WifiAccessPointInfo> {
        val h = handles ?: throw WifiUnsupportedException("Windows wlanapi.dll FFM bridge is unavailable.")
        val arena = h.arenaOfConfinedMethod.invoke(null)
        try {
            val negVer = h.arenaAllocateIntMethod.invoke(arena, h.javaIntLayout)
            val handleOut = h.arenaAllocateAddrMethod.invoke(arena, h.addressLayout)
            val openRc = h.wlanOpenHandleFn.invokeWithArguments(2, h.nullSeg, negVer, handleOut) as Int
            if (openRc != 0) {
                throw WifiUnsupportedException("WlanOpenHandle failed (Win32 error=$openRc).")
            }
            val hClient = h.segGetAddrMethod.invoke(handleOut, h.addressLayout, 0L)
            try {
                val ifListPtrOut = h.arenaAllocateAddrMethod.invoke(arena, h.addressLayout)
                val enumRc = h.wlanEnumInterfacesFn.invokeWithArguments(hClient, h.nullSeg, ifListPtrOut) as Int
                if (enumRc != 0) {
                    throw WifiException(WifiException.NETWORK_ERROR, "WlanEnumInterfaces failed (Win32 error=$enumRc).")
                }
                val ifListRaw = h.segGetAddrMethod.invoke(ifListPtrOut, h.addressLayout, 0L)
                if (isNullSeg(h, ifListRaw)) return emptyList()
                val ifListHeader = h.segReinterpretMethod.invoke(ifListRaw, 8L)
                val ifCount = h.segGetIntMethod.invoke(ifListHeader, h.javaIntLayout, 0L) as Int
                val ifListFull = h.segReinterpretMethod.invoke(ifListRaw, 8L + ifCount.coerceAtLeast(0) * 532L)
                try {
                    val out = ArrayList<WifiAccessPointInfo>()
                    val seenBssids = HashSet<String>()
                    for (i in 0 until ifCount) {
                        val guidSeg = h.segAsSliceMethod.invoke(ifListFull, 8L + i * 532L, 16L)
                        if (h.wlanScanFn != null) {
                            val scanRc = h.wlanScanFn.invokeWithArguments(hClient, guidSeg, h.nullSeg, h.nullSeg, h.nullSeg) as Int
                            if (scanRc == 5) {
                                throw WifiException(WifiException.SECURITY_ERROR, "Windows WLAN scan denied (location permission required).")
                            }
                        }

                        val secBySsid = LinkedHashMap<String, WifiSecurityType>()
                        if (h.wlanGetAvailableNetworkListFn != null) {
                            val availPtrOut = h.arenaAllocateAddrMethod.invoke(arena, h.addressLayout)
                            val avRc = h.wlanGetAvailableNetworkListFn.invokeWithArguments(hClient, guidSeg, 3, h.nullSeg, availPtrOut) as Int
                            if (avRc == 0) {
                                val avRaw = h.segGetAddrMethod.invoke(availPtrOut, h.addressLayout, 0L)
                                if (!isNullSeg(h, avRaw)) {
                                    val avHead = h.segReinterpretMethod.invoke(avRaw, 8L)
                                    val netCount = h.segGetIntMethod.invoke(avHead, h.javaIntLayout, 0L) as Int
                                    val avFull = h.segReinterpretMethod.invoke(avRaw, 8L + netCount.coerceAtLeast(0) * 628L)
                                    try {
                                        for (n in 0 until netCount) {
                                            val nBase = 8L + n * 628L
                                            val ssid = readDot11Ssid(h, avFull, nBase + 512L)
                                            val secEnabled = (h.segGetIntMethod.invoke(avFull, h.javaIntLayout, nBase + 608L) as Int) != 0
                                            val authAlgo = h.segGetIntMethod.invoke(avFull, h.javaIntLayout, nBase + 612L) as Int
                                            secBySsid.putIfAbsent(
                                                ssid,
                                                WifiChannelFrequencyHelper.parseWindowsAuthAlgorithm(secEnabled, authAlgo)
                                            )
                                        }
                                    } finally {
                                        h.wlanFreeMemoryFn.invokeWithArguments(avRaw)
                                    }
                                }
                            }
                        }

                        val bssPtrOut = h.arenaAllocateAddrMethod.invoke(arena, h.addressLayout)
                        val bssRc = h.wlanGetNetworkBssListFn.invokeWithArguments(hClient, guidSeg, h.nullSeg, 3, 0, h.nullSeg, bssPtrOut) as Int
                        if (bssRc == 5) {
                            throw WifiException(WifiException.SECURITY_ERROR, "Windows WLAN BSS list denied (location permission required).")
                        }
                        if (bssRc == 0) {
                            val bssRaw = h.segGetAddrMethod.invoke(bssPtrOut, h.addressLayout, 0L)
                            if (!isNullSeg(h, bssRaw)) {
                                val bssHead = h.segReinterpretMethod.invoke(bssRaw, 8L)
                                val bssCount = h.segGetIntMethod.invoke(bssHead, h.javaIntLayout, 4L) as Int
                                val bssFull = h.segReinterpretMethod.invoke(bssRaw, 8L + bssCount.coerceAtLeast(0) * 360L)
                                try {
                                    for (b in 0 until bssCount) {
                                        val eBase = 8L + b * 360L
                                        val ssid = readDot11Ssid(h, bssFull, eBase)
                                        val bssid = formatMac(h, bssFull, eBase + 40L)
                                        if (!seenBssids.add(bssid)) continue
                                        val rssiDbm = h.segGetIntMethod.invoke(bssFull, h.javaIntLayout, eBase + 56L) as Int
                                        val capInfo = (h.segGetShortMethod.invoke(bssFull, h.javaShortLayout, eBase + 88L) as Short).toInt() and 0xFFFF
                                        val freqKhz = h.segGetIntMethod.invoke(bssFull, h.javaIntLayout, eBase + 92L) as Int
                                        val freqMhz = if (freqKhz > 100_000) freqKhz / 1000 else freqKhz
                                        val channel = WifiChannelFrequencyHelper.frequencyMhzToChannel(freqMhz)
                                        val sec = secBySsid[ssid] ?: if ((capInfo and 0x0010) != 0) WifiSecurityType.WPA2 else WifiSecurityType.OPEN
                                        out.add(WifiAccessPointInfo(ssid, bssid, rssiDbm, channel, freqMhz, sec))
                                    }
                                } finally {
                                    h.wlanFreeMemoryFn.invokeWithArguments(bssRaw)
                                }
                            }
                        }
                    }
                    return out
                } finally {
                    h.wlanFreeMemoryFn.invokeWithArguments(ifListRaw)
                }
            } finally {
                h.wlanCloseHandleFn.invokeWithArguments(hClient, h.nullSeg)
            }
        } finally {
            h.arenaCloseMethod.invoke(arena)
        }
    }

    private fun isNullSeg(h: NativeHandles, seg: Any?): Boolean =
        seg == null || seg === h.nullSeg || (h.segAddressMethod.invoke(seg) as Long) == 0L

    private fun readDot11Ssid(h: NativeHandles, seg: Any, offset: Long): String {
        val len = (h.segGetIntMethod.invoke(seg, h.javaIntLayout, offset) as Int).coerceIn(0, 32)
        if (len == 0) return ""
        val bytes = ByteArray(len) { idx ->
            h.segGetByteMethod.invoke(seg, h.javaByteLayout, offset + 4L + idx) as Byte
        }
        return bytes.decodeToString()
    }

    private fun formatMac(h: NativeHandles, seg: Any, offset: Long): String =
        (0 until 6).joinToString(":") { idx ->
            val b = h.segGetByteMethod.invoke(seg, h.javaByteLayout, offset + idx) as Byte
            (b.toInt() and 0xFF).toString(16).padStart(2, '0').uppercase()
        }

    private fun initOrNull(): NativeHandles? {
        return try {
            val linkerClass = Class.forName("java.lang.foreign.Linker")
            val optionClass = Class.forName("java.lang.foreign.Linker\$Option")
            val arenaClass = Class.forName("java.lang.foreign.Arena")
            val lookupClass = Class.forName("java.lang.foreign.SymbolLookup")
            val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
            val memLayoutClass = Class.forName("java.lang.foreign.MemoryLayout")
            val valueLayoutClass = Class.forName("java.lang.foreign.ValueLayout")
            val ofByteClass = Class.forName("java.lang.foreign.ValueLayout\$OfByte")
            val ofShortClass = Class.forName("java.lang.foreign.ValueLayout\$OfShort")
            val ofIntClass = Class.forName("java.lang.foreign.ValueLayout\$OfInt")
            val addrLayoutClass = Class.forName("java.lang.foreign.AddressLayout")
            val segClass = Class.forName("java.lang.foreign.MemorySegment")

            val nativeLinker = linkerClass.getMethod("nativeLinker").invoke(null)
            val globalArena = arenaClass.getMethod("ofAuto").invoke(null)
            val libraryLookupMethod = lookupClass.getMethod("libraryLookup", String::class.java, arenaClass)
            val findMethod = lookupClass.getMethod("find", String::class.java)
            val wlanLookup = libraryLookupMethod.invoke(null, "wlanapi", globalArena)

            val javaByte = valueLayoutClass.getField("JAVA_BYTE").get(null)
            val javaShort = valueLayoutClass.getField("JAVA_SHORT").get(null)
            val javaInt = valueLayoutClass.getField("JAVA_INT").get(null)
            val addressLayout = valueLayoutClass.getField("ADDRESS").get(null)

            val layoutArrayType = ReflectArray.newInstance(memLayoutClass, 0).javaClass
            val optionArrayType = ReflectArray.newInstance(optionClass, 0).javaClass
            val fdOfMethod = fdClass.getMethod("of", memLayoutClass, layoutArrayType)
            val fdOfVoidMethod = fdClass.getMethod("ofVoid", layoutArrayType)
            val downcallMethod = linkerClass.getMethod("downcallHandle", segClass, fdClass, optionArrayType)
            val noOptions = ReflectArray.newInstance(optionClass, 0)

            fun downcall(name: String, ret: Any?, vararg args: Any): MethodHandle? {
                @Suppress("UNCHECKED_CAST")
                val opt = findMethod.invoke(wlanLookup, name) as Optional<Any>
                if (!opt.isPresent) return null
                val argArray = ReflectArray.newInstance(memLayoutClass, args.size)
                for (i in args.indices) ReflectArray.set(argArray, i, args[i])
                val desc = if (ret == null) fdOfVoidMethod.invoke(null, argArray) else fdOfMethod.invoke(null, ret, argArray)
                return downcallMethod.invoke(nativeLinker, opt.get(), desc, noOptions) as MethodHandle
            }

            NativeHandles(
                nullSeg = segClass.getField("NULL").get(null),
                arenaOfConfinedMethod = arenaClass.getMethod("ofConfined"),
                arenaAllocateBytesMethod = arenaClass.getMethod("allocate", memLayoutClass, Long::class.javaPrimitiveType),
                arenaAllocateIntMethod = arenaClass.getMethod("allocate", memLayoutClass),
                arenaAllocateAddrMethod = arenaClass.getMethod("allocate", memLayoutClass),
                arenaCloseMethod = arenaClass.getMethod("close"),
                segGetByteMethod = segClass.getMethod("get", ofByteClass, Long::class.javaPrimitiveType),
                segGetShortMethod = segClass.getMethod("get", ofShortClass, Long::class.javaPrimitiveType),
                segGetIntMethod = segClass.getMethod("get", ofIntClass, Long::class.javaPrimitiveType),
                segGetAddrMethod = segClass.getMethod("get", addrLayoutClass, Long::class.javaPrimitiveType),
                segSetAddrMethod = segClass.getMethod("set", addrLayoutClass, Long::class.javaPrimitiveType, segClass),
                segReinterpretMethod = segClass.getMethod("reinterpret", Long::class.javaPrimitiveType),
                segAsSliceMethod = segClass.getMethod("asSlice", Long::class.javaPrimitiveType, Long::class.javaPrimitiveType),
                segAddressMethod = segClass.getMethod("address"),
                javaByteLayout = javaByte,
                javaShortLayout = javaShort,
                javaIntLayout = javaInt,
                addressLayout = addressLayout,
                wlanOpenHandleFn = downcall("WlanOpenHandle", javaInt, javaInt, addressLayout, addressLayout, addressLayout) ?: return null,
                wlanCloseHandleFn = downcall("WlanCloseHandle", javaInt, addressLayout, addressLayout) ?: return null,
                wlanEnumInterfacesFn = downcall("WlanEnumInterfaces", javaInt, addressLayout, addressLayout, addressLayout) ?: return null,
                wlanScanFn = downcall("WlanScan", javaInt, addressLayout, addressLayout, addressLayout, addressLayout, addressLayout),
                wlanGetAvailableNetworkListFn = downcall("WlanGetAvailableNetworkList", javaInt, addressLayout, addressLayout, javaInt, addressLayout, addressLayout),
                wlanGetNetworkBssListFn = downcall("WlanGetNetworkBssList", javaInt, addressLayout, addressLayout, addressLayout, javaInt, javaInt, addressLayout, addressLayout) ?: return null,
                wlanFreeMemoryFn = downcall("WlanFreeMemory", null, addressLayout) ?: return null
            )
        } catch (_: ClassNotFoundException) {
            null
        } catch (_: NoSuchMethodException) {
            null
        } catch (_: NoSuchFieldException) {
            null
        } catch (_: LinkageError) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: UnsupportedOperationException) {
            null
        } catch (e: InvocationTargetException) {
            val c = e.cause
            if (c is IllegalCallerException || c is IllegalArgumentException || c is SecurityException || c is UnsupportedOperationException || c is LinkageError) {
                null
            } else {
                throw e
            }
        } catch (_: IllegalCallerException) {
            null
        }
    }
}
