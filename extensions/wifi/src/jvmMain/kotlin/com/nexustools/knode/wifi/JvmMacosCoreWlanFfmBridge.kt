package com.nexustools.knode.wifi

import com.nexustools.knode.wifi.internal.WifiChannelFrequencyHelper
import java.lang.invoke.MethodHandle
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.Optional

/**
 * JDK 22+ `java.lang.foreign` FFM bridge to macOS `CoreWLAN.framework`
 * (`CWWiFiClient.sharedWiFiClient().interface().scanForNetworksWithName:error:`).
 */
internal class JvmMacosCoreWlanFfmBridge {
    private class Handles(
        val nullSeg: Any,
        val arenaOfConfinedMethod: Method,
        val arenaAllocateAddrMethod: Method,
        val arenaCloseMethod: Method,
        val segAddressMethod: Method,
        val segGetAddrMethod: Method,
        val segSetAddrMethod: Method,
        val segReinterpretMethod: Method,
        val segGetByteMethod: Method,
        val javaByteLayout: Any,
        val addressLayout: Any,
        val msgSendPtr0Fn: MethodHandle,
        val msgSendPtr1LongFn: MethodHandle,
        val msgSendPtr2PtrFn: MethodHandle,
        val msgSendLong0Fn: MethodHandle,
        val msgSendBool1LongFn: MethodHandle,
        val poolPushFn: MethodHandle?,
        val poolPopFn: MethodHandle?,
        val clsCwClient: Any,
        val selSharedWiFiClient: Any,
        val selInterface: Any,
        val selScanForNetworks: Any,
        val selAllObjects: Any,
        val selCount: Any,
        val selObjectAtIndex: Any,
        val selSsid: Any,
        val selBssid: Any,
        val selRssiValue: Any,
        val selWlanChannel: Any,
        val selChannelNumber: Any,
        val selChannelBand: Any,
        val selSupportsSecurity: Any,
        val selUtf8String: Any
    )

    private val handles: Handles? by lazy { initOrNull() }

    val isAvailable: Boolean
        get() {
            val h = handles ?: return false
            val pool = h.poolPushFn?.invokeWithArguments()
            try {
                val client = h.msgSendPtr0Fn.invokeWithArguments(h.clsCwClient, h.selSharedWiFiClient)
                if (isNil(h, client)) return false
                val iface = h.msgSendPtr0Fn.invokeWithArguments(client, h.selInterface)
                return !isNil(h, iface)
            } finally {
                if (pool != null) h.poolPopFn?.invokeWithArguments(pool)
            }
        }

    fun scanAccessPoints(): List<WifiAccessPointInfo> {
        val h = handles ?: throw WifiUnsupportedException("macOS CoreWLAN FFM bridge is unavailable.")
        val pool = h.poolPushFn?.invokeWithArguments()
        val arena = h.arenaOfConfinedMethod.invoke(null)
        try {
            val client = h.msgSendPtr0Fn.invokeWithArguments(h.clsCwClient, h.selSharedWiFiClient)
            val iface = if (!isNil(h, client)) h.msgSendPtr0Fn.invokeWithArguments(client, h.selInterface) else h.nullSeg
            if (isNil(h, iface)) {
                throw WifiUnsupportedException("No CoreWLAN Wi-Fi interface is available on macOS.")
            }
            val errOut = h.arenaAllocateAddrMethod.invoke(arena, h.addressLayout)
            h.segSetAddrMethod.invoke(errOut, h.addressLayout, 0L, h.nullSeg)
            val netSet = h.msgSendPtr2PtrFn.invokeWithArguments(iface, h.selScanForNetworks, h.nullSeg, errOut)
            val errObj = h.segGetAddrMethod.invoke(errOut, h.addressLayout, 0L)
            if (!isNil(h, errObj)) {
                throw WifiException(WifiException.NETWORK_ERROR, "CoreWLAN scanForNetworksWithName failed.")
            }
            if (isNil(h, netSet)) return emptyList()
            val netArray = h.msgSendPtr0Fn.invokeWithArguments(netSet, h.selAllObjects)
            if (isNil(h, netArray)) return emptyList()
            val count = (h.msgSendLong0Fn.invokeWithArguments(netArray, h.selCount) as Long).toInt()
            val out = ArrayList<WifiAccessPointInfo>(count)
            val seenBssids = HashSet<String>()
            for (i in 0 until count) {
                val net = h.msgSendPtr1LongFn.invokeWithArguments(netArray, h.selObjectAtIndex, i.toLong())
                if (isNil(h, net)) continue
                val bssid = readNsString(h, h.msgSendPtr0Fn.invokeWithArguments(net, h.selBssid))?.uppercase().orEmpty()
                if (bssid.isNotBlank() && !seenBssids.add(bssid)) continue
                val ssid = readNsString(h, h.msgSendPtr0Fn.invokeWithArguments(net, h.selSsid)).orEmpty()
                val rssiDbm = (h.msgSendLong0Fn.invokeWithArguments(net, h.selRssiValue) as Long).toInt()
                val chanObj = h.msgSendPtr0Fn.invokeWithArguments(net, h.selWlanChannel)
                val channel = if (!isNil(h, chanObj)) (h.msgSendLong0Fn.invokeWithArguments(chanObj, h.selChannelNumber) as Long).toInt() else 0
                val band = if (!isNil(h, chanObj)) (h.msgSendLong0Fn.invokeWithArguments(chanObj, h.selChannelBand) as Long).toInt() else 0
                val freqMhz = WifiChannelFrequencyHelper.channelToFrequencyMhz(channel, is5GhzOr6GhzHint = (band == 3))
                val security = when {
                    supportsSec(h, net, 12L) -> WifiSecurityType.WPA3_ENTERPRISE
                    supportsSec(h, net, 11L) -> WifiSecurityType.WPA3
                    supportsSec(h, net, 9L) -> WifiSecurityType.WPA2_ENTERPRISE
                    supportsSec(h, net, 4L) -> WifiSecurityType.WPA2
                    supportsSec(h, net, 8L) -> WifiSecurityType.WPA2_ENTERPRISE
                    supportsSec(h, net, 2L) -> WifiSecurityType.WPA
                    supportsSec(h, net, 1L) -> WifiSecurityType.WEP
                    supportsSec(h, net, 0L) -> WifiSecurityType.OPEN
                    else -> WifiSecurityType.UNKNOWN
                }
                out.add(WifiAccessPointInfo(ssid, bssid, rssiDbm, channel, freqMhz, security))
            }
            return out
        } finally {
            h.arenaCloseMethod.invoke(arena)
            if (pool != null) h.poolPopFn?.invokeWithArguments(pool)
        }
    }

    private fun supportsSec(h: Handles, net: Any, code: Long): Boolean =
        (h.msgSendBool1LongFn.invokeWithArguments(net, h.selSupportsSecurity, code) as Byte) != 0.toByte()

    private fun isNil(h: Handles, seg: Any?): Boolean =
        seg == null || seg === h.nullSeg || (h.segAddressMethod.invoke(seg) as Long) == 0L

    private fun readNsString(h: Handles, nsStr: Any?): String? {
        if (isNil(h, nsStr)) return null
        val utf8 = h.msgSendPtr0Fn.invokeWithArguments(nsStr!!, h.selUtf8String)
        if (isNil(h, utf8)) return null
        val bounded = h.segReinterpretMethod.invoke(utf8, 512L)
        val bytes = ArrayList<Byte>()
        for (i in 0L until 511L) {
            val ch = h.segGetByteMethod.invoke(bounded, h.javaByteLayout, i) as Byte
            if (ch == 0.toByte()) break
            bytes.add(ch)
        }
        return bytes.toByteArray().decodeToString()
    }

    private fun initOrNull(): Handles? {
        return try {
            val linkerClass = Class.forName("java.lang.foreign.Linker")
            val optionClass = Class.forName("java.lang.foreign.Linker\$Option")
            val arenaClass = Class.forName("java.lang.foreign.Arena")
            val lookupClass = Class.forName("java.lang.foreign.SymbolLookup")
            val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
            val memLayoutClass = Class.forName("java.lang.foreign.MemoryLayout")
            val valueLayoutClass = Class.forName("java.lang.foreign.ValueLayout")
            val ofByteClass = Class.forName("java.lang.foreign.ValueLayout\$OfByte")
            val addrLayoutClass = Class.forName("java.lang.foreign.AddressLayout")
            val segClass = Class.forName("java.lang.foreign.MemorySegment")

            val nativeLinker = linkerClass.getMethod("nativeLinker").invoke(null)
            val globalArena = arenaClass.getMethod("ofAuto").invoke(null)
            val libraryLookupMethod = lookupClass.getMethod("libraryLookup", String::class.java, arenaClass)
            val findMethod = lookupClass.getMethod("find", String::class.java)

            val objcLookup = libraryLookupMethod.invoke(null, "/usr/lib/libobjc.A.dylib", globalArena)
            libraryLookupMethod.invoke(null, "/System/Library/Frameworks/Foundation.framework/Foundation", globalArena)
            libraryLookupMethod.invoke(null, "/System/Library/Frameworks/CoreWLAN.framework/CoreWLAN", globalArena)

            val javaByte = valueLayoutClass.getField("JAVA_BYTE").get(null)
            val javaLong = valueLayoutClass.getField("JAVA_LONG").get(null)
            val addressLayout = valueLayoutClass.getField("ADDRESS").get(null)

            val layoutArrayType = ReflectArray.newInstance(memLayoutClass, 0).javaClass
            val optionArrayType = ReflectArray.newInstance(optionClass, 0).javaClass
            val fdOfMethod = fdClass.getMethod("of", memLayoutClass, layoutArrayType)
            val fdOfVoidMethod = fdClass.getMethod("ofVoid", layoutArrayType)
            val downcallMethod = linkerClass.getMethod("downcallHandle", segClass, fdClass, optionArrayType)
            val noOptions = ReflectArray.newInstance(optionClass, 0)

            fun downcall(name: String, ret: Any?, vararg args: Any): MethodHandle? {
                @Suppress("UNCHECKED_CAST")
                val opt = findMethod.invoke(objcLookup, name) as Optional<Any>
                if (!opt.isPresent) return null
                val argArray = ReflectArray.newInstance(memLayoutClass, args.size)
                for (i in args.indices) ReflectArray.set(argArray, i, args[i])
                val desc = if (ret == null) fdOfVoidMethod.invoke(null, argArray) else fdOfMethod.invoke(null, ret, argArray)
                return downcallMethod.invoke(nativeLinker, opt.get(), desc, noOptions) as MethodHandle
            }

            val objcGetClassFn = downcall("objc_getClass", addressLayout, addressLayout) ?: return null
            val selRegisterNameFn = downcall("sel_registerName", addressLayout, addressLayout) ?: return null
            val msgSendPtr0Fn = downcall("objc_msgSend", addressLayout, addressLayout, addressLayout) ?: return null
            val msgSendPtr1LongFn = downcall("objc_msgSend", addressLayout, addressLayout, addressLayout, javaLong) ?: return null
            val msgSendPtr2PtrFn = downcall("objc_msgSend", addressLayout, addressLayout, addressLayout, addressLayout, addressLayout) ?: return null
            val msgSendLong0Fn = downcall("objc_msgSend", javaLong, addressLayout, addressLayout) ?: return null
            val msgSendBool1LongFn = downcall("objc_msgSend", javaByte, addressLayout, addressLayout, javaLong) ?: return null
            val poolPushFn = downcall("objc_autoreleasePoolPush", addressLayout)
            val poolPopFn = downcall("objc_autoreleasePoolPop", null, addressLayout)

            val arenaOfConfinedMethod = arenaClass.getMethod("ofConfined")
            val arenaAllocateUtf8Method = arenaClass.getMethod("allocateFrom", String::class.java)
            val arenaCloseMethod = arenaClass.getMethod("close")
            val segAddressMethod = segClass.getMethod("address")

            val arena = arenaOfConfinedMethod.invoke(null)
            val clsCwClient: Any
            val sels = HashMap<String, Any>()
            try {
                clsCwClient = objcGetClassFn.invokeWithArguments(arenaAllocateUtf8Method.invoke(arena, "CWWiFiClient"))
                if ((segAddressMethod.invoke(clsCwClient) as Long) == 0L) return null
                for (name in listOf(
                    "sharedWiFiClient", "interface", "scanForNetworksWithName:error:",
                    "allObjects", "count", "objectAtIndex:",
                    "ssid", "bssid", "rssiValue", "wlanChannel", "channelNumber", "channelBand",
                    "supportsSecurity:", "UTF8String"
                )) {
                    sels[name] = selRegisterNameFn.invokeWithArguments(arenaAllocateUtf8Method.invoke(arena, name))
                }
            } finally {
                arenaCloseMethod.invoke(arena)
            }

            Handles(
                nullSeg = segClass.getField("NULL").get(null),
                arenaOfConfinedMethod = arenaOfConfinedMethod,
                arenaAllocateAddrMethod = arenaClass.getMethod("allocate", memLayoutClass),
                arenaCloseMethod = arenaCloseMethod,
                segAddressMethod = segAddressMethod,
                segGetAddrMethod = segClass.getMethod("get", addrLayoutClass, Long::class.javaPrimitiveType),
                segSetAddrMethod = segClass.getMethod("set", addrLayoutClass, Long::class.javaPrimitiveType, segClass),
                segReinterpretMethod = segClass.getMethod("reinterpret", Long::class.javaPrimitiveType),
                segGetByteMethod = segClass.getMethod("get", ofByteClass, Long::class.javaPrimitiveType),
                javaByteLayout = javaByte,
                addressLayout = addressLayout,
                msgSendPtr0Fn = msgSendPtr0Fn,
                msgSendPtr1LongFn = msgSendPtr1LongFn,
                msgSendPtr2PtrFn = msgSendPtr2PtrFn,
                msgSendLong0Fn = msgSendLong0Fn,
                msgSendBool1LongFn = msgSendBool1LongFn,
                poolPushFn = poolPushFn,
                poolPopFn = poolPopFn,
                clsCwClient = clsCwClient,
                selSharedWiFiClient = sels["sharedWiFiClient"]!!,
                selInterface = sels["interface"]!!,
                selScanForNetworks = sels["scanForNetworksWithName:error:"]!!,
                selAllObjects = sels["allObjects"]!!,
                selCount = sels["count"]!!,
                selObjectAtIndex = sels["objectAtIndex:"]!!,
                selSsid = sels["ssid"]!!,
                selBssid = sels["bssid"]!!,
                selRssiValue = sels["rssiValue"]!!,
                selWlanChannel = sels["wlanChannel"]!!,
                selChannelNumber = sels["channelNumber"]!!,
                selChannelBand = sels["channelBand"]!!,
                selSupportsSecurity = sels["supportsSecurity:"]!!,
                selUtf8String = sels["UTF8String"]!!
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
