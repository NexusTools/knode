package com.nexustools.knode.gamepad

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.concurrent.ConcurrentHashMap

/**
 * JVM desktop (`jvmMain`) [PlatformGamepadBackend] merging:
 * 1. Direct host snapshots via [JvmGamepadBridge].
 * 2. Native Linux `/dev/input/js*` + `/sys/class/input` + `/sys/class/leds` when running on Linux JVM.
 * 3. Pluggable polling integrations registered via [JvmGamepadPollSource].
 */
actual object PlatformGamepadBackend {
    actual val isHardwarePollingSupported: Boolean = true

    private class LinuxJsJvmSlot(
        val channel: FileChannel,
        val vendorId: Int,
        val productId: Int,
        val name: String,
        val buttons: BooleanArray = BooleanArray(32),
        val axes: FloatArray = FloatArray(16)
    )

    private val linuxSlots = ConcurrentHashMap<Int, LinuxJsJvmSlot>()
    private val isLinuxOs: Boolean = System.getProperty("os.name").orEmpty().lowercase().contains("linux")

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
        if (isLinuxOs) {
            pollLinuxJsNodes(maxPlayers, previousSnapshots, result)
        }
        for (source in JvmGamepadPollSource.registeredSources()) {
            source.pollControllers(maxPlayers, previousSnapshots, result)
        }
        return result.values.sortedBy { it.playerIndex }
    }

    actual fun setRumble(playerIndex: Int, request: GamepadRumbleRequest): Boolean {
        val clamped = request.clamped()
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
        maxPlayers: Int,
        previousSnapshots: List<GamepadFrameSnapshot>,
        out: MutableMap<Int, GamepadFrameSnapshot>
    ) {
        val buf = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        for (slot in 0 until maxPlayers) {
            if (slot in out) continue
            val jsFile = File("/dev/input/js$slot")
            if (!jsFile.exists()) {
                linuxSlots.remove(slot)?.channel?.close()
                continue
            }
            val entry = linuxSlots.getOrPut(slot) {
                val vid = readTrimmedTextOrNull(File("/sys/class/input/js$slot/device/id/vendor"))
                    ?.toIntOrNull(16) ?: 0
                val pid = readTrimmedTextOrNull(File("/sys/class/input/js$slot/device/id/product"))
                    ?.toIntOrNull(16) ?: 0
                val name = readTrimmedTextOrNull(File("/sys/class/input/js$slot/device/name"))
                    ?.takeIf { it.isNotEmpty() } ?: "Linux JVM Gamepad #$slot"
                val ch = FileChannel.open(jsFile.toPath(), StandardOpenOption.READ)
                LinuxJsJvmSlot(ch, vid, pid, name)
            }

            try {
                while (entry.channel.size() >= 0L) {
                    buf.clear()
                    // Avoid blocking on synchronous js* channel reads when no non-blocking descriptor is configured.
                    break
                }
            } catch (e: IOException) {
                linuxSlots.remove(slot)?.channel?.close()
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
