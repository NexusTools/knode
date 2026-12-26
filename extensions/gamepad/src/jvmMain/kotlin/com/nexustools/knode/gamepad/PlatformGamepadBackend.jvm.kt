package com.nexustools.knode.gamepad

import java.io.File
import java.io.IOException
import java.lang.invoke.MethodHandle
import java.lang.reflect.Array as ReflectArray
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

/**
 * JVM desktop (`jvmMain`) [PlatformGamepadBackend] merging:
 * 1. Direct host snapshots via [JvmGamepadBridge].
 * 2. Non-blocking native Linux `/dev/input/js*` (`O_RDONLY | O_NONBLOCK` via FFM `open`/`read`/`close`)
 *    + `/sys/class/input` + `/sys/class/leds` + `/dev/hidraw*` when running on Linux JVM with FFM.
 * 3. Pluggable polling integrations registered via [JvmGamepadPollSource].
 */
actual object PlatformGamepadBackend {
    private const val LINUX_O_RDONLY = 0
    private const val LINUX_O_NONBLOCK = 0x800
    private const val LINUX_EINTR = 4
    private const val LINUX_EAGAIN = 11
    private const val JS_EVENT_BYTES = 8L

    private class LinuxPosixBridge(
        val arenaOfConfinedMethod: Method,
        val arenaAllocateArrayMethod: Method,
        val arenaAllocateUtf8Method: Method,
        val arenaCloseMethod: Method,
        val segGetByteMethod: Method,
        val segGetIntMethod: Method,
        val captureLayoutSize: Long,
        val errnoOffset: Long,
        val javaByteLayout: Any,
        val javaIntLayout: Any,
        val openFn: MethodHandle,
        val readFn: MethodHandle,
        val closeFn: MethodHandle
    )

    private class LinuxJsJvmSlot(
        val fd: Int,
        val vendorId: Int,
        val productId: Int,
        val name: String,
        val buttons: BooleanArray = BooleanArray(32),
        val axes: FloatArray = FloatArray(16)
    )

    private val linuxSlots = ConcurrentHashMap<Int, LinuxJsJvmSlot>()
    private val isLinuxOs: Boolean = System.getProperty("os.name").orEmpty().lowercase().contains("linux")
    private val isWindowsOs: Boolean = System.getProperty("os.name").orEmpty().lowercase().contains("win")
    private val isMacOs: Boolean = System.getProperty("os.name").orEmpty().lowercase().let { "mac" in it || "darwin" in it }
    private val linuxPosix: LinuxPosixBridge? by lazy {
        if (isLinuxOs) initLinuxPosixBridgeOrNull() else null
    }
    private val windowsXInputSource: JvmWindowsXInputPollSource? by lazy {
        if (isWindowsOs) JvmWindowsXInputPollSource().takeIf { it.isAvailable } else null
    }
    private val macosGcControllerSource: JvmMacosGcControllerPollSource? by lazy {
        if (isMacOs) JvmMacosGcControllerPollSource().takeIf { it.isAvailable } else null
    }

    actual val isHardwarePollingSupported: Boolean
        get() = (isLinuxOs && linuxPosix != null) ||
            windowsXInputSource != null ||
            macosGcControllerSource != null ||
            JvmGamepadPollSource.registeredSources().isNotEmpty()

    actual fun pollControllers(
        maxPlayers: Int,
        previousSnapshots: List<GamepadFrameSnapshot>
    ): List<GamepadFrameSnapshot> {
        val result = linkedMapOf<Int, GamepadFrameSnapshot>()
        for ((slot, state) in JvmGamepadBridge.snapshotSlots()) {
            if (slot in 0 until maxPlayers) {
                result[slot] = state
            }
        }
        val posix = linuxPosix
        if (isLinuxOs && posix != null) {
            pollLinuxJsNodes(posix, maxPlayers, previousSnapshots, result)
        }
        windowsXInputSource?.pollControllers(maxPlayers, previousSnapshots, result)
        macosGcControllerSource?.pollControllers(maxPlayers, previousSnapshots, result)
        for (source in JvmGamepadPollSource.registeredSources()) {
            source.pollControllers(maxPlayers, previousSnapshots, result)
        }
        return result.values.sortedBy { it.playerIndex }
    }

    actual fun setRumble(playerIndex: Int, request: GamepadRumbleRequest): Boolean {
        val clamped = request.clamped()
        val xinput = windowsXInputSource
        if (xinput != null && xinput.setRumble(playerIndex, clamped)) {
            return true
        }
        if (isLinuxOs) {
            val hidSlot = linuxSlots[playerIndex]
            if (hidSlot?.vendorId == GamepadLayoutMapper.VENDOR_SONY) {
                return writeLinuxHidrawDualSense(
                    leftRumble = (clamped.lowFrequency * 255f).toInt(),
                    rightRumble = (clamped.highFrequency * 255f).toInt()
                )
            }
        }
        return false
    }

    actual fun setPlayStationLightbar(playerIndex: Int, r: Int, g: Int, b: Int): Boolean {
        if (!isLinuxOs) return false
        return writeMatchingSysfsLed("rgb:indicator", "multi_intensity", "${r.coerceIn(0, 255)} ${g.coerceIn(0, 255)} ${b.coerceIn(0, 255)}\n") ||
            writeLinuxHidrawDualSense(enableLightbar = true, r = r, g = g, b = b)
    }

    actual fun setPlayStationPlayerLedMask(playerIndex: Int, mask: Int): Boolean {
        if (!isLinuxOs) return false
        var any = false
        for (i in 1..5) {
            val v = if ((mask and (1 shl (i - 1))) != 0) "1\n" else "0\n"
            if (writeMatchingSysfsLed("player-$i", "brightness", v)) any = true
        }
        return any || writeLinuxHidrawDualSense(enablePlayerLeds = true, playerLedMask = mask and 0x1F)
    }

    actual fun setPlayStationMuteLed(playerIndex: Int, state: MuteLedState): Boolean {
        if (!isLinuxOs) return false
        val b = if (state == MuteLedState.OFF) "0\n" else "1\n"
        return writeMatchingSysfsLed("micmute", "brightness", b) ||
            writeMatchingSysfsLed("mute", "brightness", b)
    }

    actual fun setPlayStationAdaptiveTrigger(
        playerIndex: Int,
        side: AdaptiveTriggerSide,
        effect: AdaptiveTriggerEffect
    ): Boolean {
        if (!isLinuxOs) return false
        return writeLinuxHidrawDualSense(
            rightEffect = if (side == AdaptiveTriggerSide.RIGHT || side == AdaptiveTriggerSide.BOTH) effect else null,
            leftEffect = if (side == AdaptiveTriggerSide.LEFT || side == AdaptiveTriggerSide.BOTH) effect else null
        )
    }

    actual fun setSwitchHdRumble(playerIndex: Int, command: SwitchHdRumbleCommand): Boolean {
        if (!isLinuxOs) return false
        val c = command.clamped()
        val pkt = ByteArray(49)
        pkt[0] = 0x10
        pkt[2] = ((c.leftHighFreqHz - 40f) / 10f).toInt().coerceIn(0, 127).toByte()
        pkt[3] = (c.leftHighAmp * 100f).toInt().coerceIn(0, 100).toByte()
        pkt[4] = ((c.leftLowFreqHz - 40f) / 5f).toInt().coerceIn(0, 127).toByte()
        pkt[5] = (c.leftLowAmp * 100f).toInt().coerceIn(0, 100).toByte()
        pkt[6] = ((c.rightHighFreqHz - 40f) / 10f).toInt().coerceIn(0, 127).toByte()
        pkt[7] = (c.rightHighAmp * 100f).toInt().coerceIn(0, 100).toByte()
        pkt[8] = ((c.rightLowFreqHz - 40f) / 5f).toInt().coerceIn(0, 127).toByte()
        pkt[9] = (c.rightLowAmp * 100f).toInt().coerceIn(0, 100).toByte()
        return writeLinuxHidraw(GamepadLayoutMapper.VENDOR_NINTENDO, pkt)
    }

    actual fun setSwitchPlayerLeds(playerIndex: Int, mask: Int): Boolean {
        if (!isLinuxOs) return false
        val pkt = ByteArray(49)
        pkt[0] = 0x01
        pkt[10] = 0x30
        pkt[11] = (mask and 0x0F).toByte()
        return writeLinuxHidraw(GamepadLayoutMapper.VENDOR_NINTENDO, pkt)
    }

    actual fun setSwitchHomeLedPattern(playerIndex: Int, pattern: SwitchHomeLedPattern): Boolean {
        if (!isLinuxOs) return false
        val p = pattern.clamped()
        val pkt = ByteArray(49)
        pkt[0] = 0x01
        pkt[10] = 0x38
        pkt[11] = 0x12
        pkt[12] = (((p.baseIntensity * 15f).toInt() shl 4) or p.cycleCount).toByte()
        pkt[13] = (((p.maxIntensity * 15f).toInt() shl 4) or 0x04).toByte()
        return writeLinuxHidraw(GamepadLayoutMapper.VENDOR_NINTENDO, pkt)
    }

    private fun pollLinuxJsNodes(
        posix: LinuxPosixBridge,
        maxPlayers: Int,
        previousSnapshots: List<GamepadFrameSnapshot>,
        out: MutableMap<Int, GamepadFrameSnapshot>
    ) {
        val eventBytes = ByteArray(JS_EVENT_BYTES.toInt())
        for (slot in 0 until maxPlayers) {
            if (slot in out) continue
            val jsFile = File("/dev/input/js$slot")
            if (!jsFile.exists()) {
                linuxSlots.remove(slot)?.let { closeLinuxFd(posix, it.fd) }
                continue
            }
            var entry = linuxSlots[slot]
            if (entry == null) {
                val openedFd = openLinuxNonBlocking(posix, jsFile.absolutePath)
                if (openedFd < 0) continue
                val vid = readTrimmedTextOrNull(File("/sys/class/input/js$slot/device/id/vendor"))
                    ?.toIntOrNull(16) ?: 0
                val pid = readTrimmedTextOrNull(File("/sys/class/input/js$slot/device/id/product"))
                    ?.toIntOrNull(16) ?: 0
                val name = readTrimmedTextOrNull(File("/sys/class/input/js$slot/device/name"))
                    ?.takeIf { it.isNotEmpty() } ?: "Linux JVM Gamepad #$slot"
                entry = LinuxJsJvmSlot(openedFd, vid, pid, name)
                val existing = linuxSlots.putIfAbsent(slot, entry)
                if (existing != null) {
                    closeLinuxFd(posix, openedFd)
                    entry = existing
                }
            }

            if (!drainLinuxJsEvents(posix, entry, eventBytes)) {
                linuxSlots.remove(slot, entry)
                closeLinuxFd(posix, entry.fd)
                continue
            }

            val prev = previousSnapshots.firstOrNull { it.playerIndex == slot }
            val hatMask = GamepadLayoutMapper.hatAxesToMask(entry.axes[6], entry.axes[7])
            out[slot] = GamepadLayoutMapper.mapRawInput(
                playerIndex = slot,
                buttons = entry.buttons,
                axes = floatArrayOf(entry.axes[0], entry.axes[1], entry.axes[2], entry.axes[3], entry.axes[4], entry.axes[5]),
                hatMask = hatMask,
                vendorId = entry.vendorId,
                productId = entry.productId,
                deviceName = entry.name,
                deviceId = "jvm-linux-js-$slot",
                invertRawY = true,
                triggersAreSigned = true,
                usePositionalSwitchLayout = prev?.switchFeatures?.usePositionalActionButtons ?: true
            )
        }
    }

    internal fun applyLinuxJsEventPacket(
        packet: ByteArray,
        buttons: BooleanArray,
        axes: FloatArray
    ): Boolean {
        if (packet.size < 8) return false
        val lo = packet[4].toInt() and 0xFF
        val hi = packet[5].toInt()
        val value = ((hi shl 8) or lo).toShort()
        val type = packet[6].toInt() and 0x7F
        val number = packet[7].toInt() and 0xFF
        return when (type) {
            1 -> {
                if (number in buttons.indices) {
                    buttons[number] = value.toInt() != 0
                }
                true
            }
            2 -> {
                if (number in axes.indices) {
                    axes[number] = (value / 32767f).coerceIn(-1f, 1f)
                }
                true
            }
            else -> false
        }
    }

    private fun openLinuxNonBlocking(posix: LinuxPosixBridge, path: String): Int {
        val arena = posix.arenaOfConfinedMethod.invoke(null)
        try {
            val capture = posix.arenaAllocateArrayMethod.invoke(arena, posix.javaByteLayout, posix.captureLayoutSize)
            val pathSeg = posix.arenaAllocateUtf8Method.invoke(arena, path)
            return posix.openFn.invokeWithArguments(capture, pathSeg, LINUX_O_RDONLY or LINUX_O_NONBLOCK) as Int
        } finally {
            posix.arenaCloseMethod.invoke(arena)
        }
    }

    private fun drainLinuxJsEvents(
        posix: LinuxPosixBridge,
        slot: LinuxJsJvmSlot,
        eventBytes: ByteArray
    ): Boolean {
        val arena = posix.arenaOfConfinedMethod.invoke(null)
        try {
            val capture = posix.arenaAllocateArrayMethod.invoke(arena, posix.javaByteLayout, posix.captureLayoutSize)
            val bufSeg = posix.arenaAllocateArrayMethod.invoke(arena, posix.javaByteLayout, JS_EVENT_BYTES)
            while (true) {
                val got = posix.readFn.invokeWithArguments(capture, slot.fd, bufSeg, JS_EVENT_BYTES) as Long
                if (got == 0L) {
                    return false
                }
                if (got < 0L) {
                    val err = posix.segGetIntMethod.invoke(capture, posix.javaIntLayout, posix.errnoOffset) as Int
                    return if (err == LINUX_EAGAIN) {
                        true
                    } else if (err == LINUX_EINTR) {
                        continue
                    } else {
                        false
                    }
                }
                if (got < JS_EVENT_BYTES) {
                    return true
                }
                for (i in 0 until JS_EVENT_BYTES.toInt()) {
                    eventBytes[i] = posix.segGetByteMethod.invoke(bufSeg, posix.javaByteLayout, i.toLong()) as Byte
                }
                applyLinuxJsEventPacket(eventBytes, slot.buttons, slot.axes)
            }
        } finally {
            posix.arenaCloseMethod.invoke(arena)
        }
    }

    private fun closeLinuxFd(posix: LinuxPosixBridge, fd: Int) {
        if (fd < 0) return
        val arena = posix.arenaOfConfinedMethod.invoke(null)
        try {
            val capture = posix.arenaAllocateArrayMethod.invoke(arena, posix.javaByteLayout, posix.captureLayoutSize)
            posix.closeFn.invokeWithArguments(capture, fd)
        } finally {
            posix.arenaCloseMethod.invoke(arena)
        }
    }

    private fun initLinuxPosixBridgeOrNull(): LinuxPosixBridge? {
        return try {
            val linkerClass = Class.forName("java.lang.foreign.Linker")
            val optionClass = Class.forName("java.lang.foreign.Linker\$Option")
            val arenaClass = Class.forName("java.lang.foreign.Arena")
            val lookupClass = Class.forName("java.lang.foreign.SymbolLookup")
            val fdClass = Class.forName("java.lang.foreign.FunctionDescriptor")
            val memLayoutClass = Class.forName("java.lang.foreign.MemoryLayout")
            val pathElementClass = Class.forName("java.lang.foreign.MemoryLayout\$PathElement")
            val valueLayoutClass = Class.forName("java.lang.foreign.ValueLayout")
            val ofByteClass = Class.forName("java.lang.foreign.ValueLayout\$OfByte")
            val ofIntClass = Class.forName("java.lang.foreign.ValueLayout\$OfInt")
            val segClass = Class.forName("java.lang.foreign.MemorySegment")

            val nativeLinker = linkerClass.getMethod("nativeLinker").invoke(null)
            val defaultLookup = linkerClass.getMethod("defaultLookup").invoke(nativeLinker)
            val findMethod = lookupClass.getMethod("find", String::class.java)

            val captureCallStateMethod = optionClass.getMethod("captureCallState", Array<String>::class.java)
            val captureStateLayoutMethod = optionClass.getMethod("captureStateLayout")
            val captureOpt = captureCallStateMethod.invoke(null, arrayOf("errno"))
            val captureLayout = captureStateLayoutMethod.invoke(null)
            val captureLayoutSize = memLayoutClass.getMethod("byteSize").invoke(captureLayout) as Long

            val groupElementMethod = pathElementClass.getMethod("groupElement", String::class.java)
            val pathElemArray = ReflectArray.newInstance(pathElementClass, 1)
            ReflectArray.set(pathElemArray, 0, groupElementMethod.invoke(null, "errno"))
            val errnoOffset = memLayoutClass.getMethod("byteOffset", pathElemArray.javaClass)
                .invoke(captureLayout, pathElemArray) as Long

            val javaByte = valueLayoutClass.getField("JAVA_BYTE").get(null)
            val javaInt = valueLayoutClass.getField("JAVA_INT").get(null)
            val javaLong = valueLayoutClass.getField("JAVA_LONG").get(null)
            val addressLayout = valueLayoutClass.getField("ADDRESS").get(null)

            val layoutArrayType = ReflectArray.newInstance(memLayoutClass, 0).javaClass
            val optionArrayType = ReflectArray.newInstance(optionClass, 0).javaClass
            val fdOfMethod = fdClass.getMethod("of", memLayoutClass, layoutArrayType)
            val downcallMethod = linkerClass.getMethod("downcallHandle", segClass, fdClass, optionArrayType)

            val captureOptions = ReflectArray.newInstance(optionClass, 1)
            ReflectArray.set(captureOptions, 0, captureOpt)

            fun downcall(name: String, ret: Any, vararg args: Any): MethodHandle {
                @Suppress("UNCHECKED_CAST")
                val opt = findMethod.invoke(defaultLookup, name) as Optional<Any>
                val symbol = opt.orElseThrow { NoSuchMethodException("Missing libc symbol: $name") }
                val argArray = ReflectArray.newInstance(memLayoutClass, args.size)
                for (i in args.indices) {
                    ReflectArray.set(argArray, i, args[i])
                }
                val descriptor = fdOfMethod.invoke(null, ret, argArray)
                return downcallMethod.invoke(nativeLinker, symbol, descriptor, captureOptions) as MethodHandle
            }

            LinuxPosixBridge(
                arenaOfConfinedMethod = arenaClass.getMethod("ofConfined"),
                arenaAllocateArrayMethod = arenaClass.getMethod("allocate", memLayoutClass, Long::class.javaPrimitiveType),
                arenaAllocateUtf8Method = arenaClass.getMethod("allocateFrom", String::class.java),
                arenaCloseMethod = arenaClass.getMethod("close"),
                segGetByteMethod = segClass.getMethod("get", ofByteClass, Long::class.javaPrimitiveType),
                segGetIntMethod = segClass.getMethod("get", ofIntClass, Long::class.javaPrimitiveType),
                captureLayoutSize = captureLayoutSize,
                errnoOffset = errnoOffset,
                javaByteLayout = javaByte,
                javaIntLayout = javaInt,
                openFn = downcall("open", javaInt, addressLayout, javaInt),
                readFn = downcall("read", javaLong, javaInt, addressLayout, javaLong),
                closeFn = downcall("close", javaInt, javaInt)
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
            val cause = e.cause
            if (cause is IllegalCallerException ||
                cause is SecurityException ||
                cause is UnsupportedOperationException ||
                cause is LinkageError
            ) {
                null
            } else {
                throw e
            }
        } catch (_: IllegalCallerException) {
            null
        }
    }

    private fun readTrimmedTextOrNull(file: File): String? {
        if (!file.exists() || !file.canRead()) return null
        return try {
            file.readText().trim()
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    private fun writeMatchingSysfsLed(filter: String, file: String, content: String): Boolean {
        val dirs = File("/sys/class/leds").listFiles() ?: return false
        for (dir in dirs) {
            if (!dir.name.contains(filter)) continue
            val target = File(dir, file)
            if (target.exists() && target.canWrite()) {
                return try {
                    target.writeText(content)
                    true
                } catch (_: IOException) {
                    false
                } catch (_: SecurityException) {
                    false
                }
            }
        }
        return false
    }

    private fun writeLinuxHidrawDualSense(
        leftRumble: Int? = null,
        rightRumble: Int? = null,
        enableLightbar: Boolean = false,
        r: Int = 0,
        g: Int = 0,
        b: Int = 0,
        enablePlayerLeds: Boolean = false,
        playerLedMask: Int = 0,
        leftEffect: AdaptiveTriggerEffect? = null,
        rightEffect: AdaptiveTriggerEffect? = null
    ): Boolean {
        val report = ByteArray(48)
        report[0] = 0x02
        var f0 = 0
        var f1 = 0
        if (leftRumble != null || rightRumble != null) {
            f0 = f0 or 0x03
            report[3] = (rightRumble ?: 0).coerceIn(0, 255).toByte()
            report[4] = (leftRumble ?: 0).coerceIn(0, 255).toByte()
        }
        if (rightEffect != null) {
            f0 = f0 or 0x04
            report[11] = when (rightEffect) {
                AdaptiveTriggerEffect.Off -> 0x05
                is AdaptiveTriggerEffect.ContinuousResistance -> 0x01
                is AdaptiveTriggerEffect.SectionResistance -> 0x02
                is AdaptiveTriggerEffect.VibrationPulse -> 0x06
            }
        }
        if (leftEffect != null) {
            f0 = f0 or 0x08
            report[22] = when (leftEffect) {
                AdaptiveTriggerEffect.Off -> 0x05
                is AdaptiveTriggerEffect.ContinuousResistance -> 0x01
                is AdaptiveTriggerEffect.SectionResistance -> 0x02
                is AdaptiveTriggerEffect.VibrationPulse -> 0x06
            }
        }
        if (enableLightbar) {
            f1 = f1 or 0x04
            report[45] = r.coerceIn(0, 255).toByte()
            report[46] = g.coerceIn(0, 255).toByte()
            report[47] = b.coerceIn(0, 255).toByte()
        }
        if (enablePlayerLeds) {
            f1 = f1 or 0x10
            report[44] = playerLedMask.toByte()
        }
        report[1] = f0.toByte()
        report[2] = f1.toByte()
        return writeLinuxHidraw(GamepadLayoutMapper.VENDOR_SONY, report)
    }

    private fun writeLinuxHidraw(targetVendorId: Int, packet: ByteArray): Boolean {
        val hexVid = targetVendorId.toString(16).padStart(4, '0').lowercase()
        for (h in 0 until 16) {
            val uevent = File("/sys/class/hidraw/hidraw$h/device/uevent")
            val text = readTrimmedTextOrNull(uevent)?.lowercase() ?: continue
            if (hexVid !in text) continue
            val dev = File("/dev/hidraw$h")
            if (!dev.exists() || !dev.canWrite()) continue
            val wrote = try {
                dev.writeBytes(packet)
                true
            } catch (_: IOException) {
                false
            } catch (_: SecurityException) {
                false
            }
            if (wrote) return true
        }
        return false
    }
}
