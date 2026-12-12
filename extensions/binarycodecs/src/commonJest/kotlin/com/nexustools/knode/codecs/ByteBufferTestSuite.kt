package com.nexustools.knode.codecs

import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeByteOrder
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite
val byteBufferSuite = jestSuite("ByteBufferAndCursors") {
    describe("ByteOrder") {
        it("maps between ByteOrder and KNodeByteOrder") {
            expect(ByteOrder.LITTLE_ENDIAN.toKNodeByteOrder()).toBe(KNodeByteOrder.LITTLE_ENDIAN)
            expect(ByteOrder.BIG_ENDIAN.toKNodeByteOrder()).toBe(KNodeByteOrder.BIG_ENDIAN)
            expect(ByteOrder.fromKNodeByteOrder(KNodeByteOrder.LITTLE_ENDIAN)).toBe(ByteOrder.LITTLE_ENDIAN)
            expect(ByteOrder.fromKNodeByteOrder(KNodeByteOrder.BIG_ENDIAN)).toBe(ByteOrder.BIG_ENDIAN)
        }
    }

    describe("ByteBuffer allocation, cursor ops, capacity expansion, and slices") {
        it("supports flip, rewind, compact, clear, duplicate, copy, fill, and indexOf") {
            val buf = ByteBuffer.allocate(8, ByteOrder.LITTLE_ENDIAN)
            expect(buf.capacity).toBe(8)
            expect(buf.size).toBe(8)
            expect(buf.isEmpty).toBe(false)
            expect(buf.isNotEmpty()).toBe(true)

            buf.writeInt(0x11223344)
            buf.writeShort(0x5566)
            expect(buf.position).toBe(6)
            expect(buf.remaining).toBe(2)

            buf.flip()
            expect(buf.position).toBe(0)
            expect(buf.limit).toBe(6)
            expect(buf.readInt()).toBe(0x11223344)
            expect(buf.position).toBe(4)

            buf.compact()
            expect(buf.position).toBe(2)
            expect(buf.limit).toBe(8)
            buf.writeShort(0x7788.toShort())
            buf.flip()
            expect(buf.readShort()).toBe(0x5566.toShort())
            expect(buf.readShort()).toBe(0x7788.toShort())

            buf.rewind()
            expect(buf.position).toBe(0)
            val dup = buf.duplicate()
            dup.writeByte(0, 0x7F)
            expect(buf[0]).toBe(0x7F.toByte())

            val copied = buf.copy()
            copied[0] = 0x01
            expect(buf[0]).toBe(0x7F.toByte())

            buf.fill(0x2A, startIndex = 1, endIndex = 3)
            expect(buf.indexOf(0x2A, fromIndex = 0)).toBe(1)
            expect(buf.indexOf(0x7E, fromIndex = 0)).toBe(-1)

            buf.clear()
            expect(buf.position).toBe(0)
            expect(buf.limit).toBe(8)
        }

        it("expands capacity via ensureCapacity and preserves backing slice content") {
            val raw = byteArrayOf(1, 2, 3, 4, 5)
            val sliced = ByteBuffer.wrap(raw, offset = 1, length = 3, byteOrder = ByteOrder.BIG_ENDIAN)
            expect(sliced.size).toBe(3)
            expect(sliced.capacity).toBe(4)
            expect(sliced.toByteArray()).toEqual(byteArrayOf(2, 3, 4))

            sliced.ensureCapacity(24)
            expect(sliced.capacity).toBeGreaterThanOrEqual(24)
            expect(sliced.toByteArray()).toEqual(byteArrayOf(2, 3, 4))
            sliced.limit = 5
            sliced.position = 3
            sliced.writeByte(9)
            sliced.writeByte(10)
            expect(sliced.toByteArray(0, 5)).toEqual(byteArrayOf(2, 3, 4, 9, 10))
        }

        it("reads and writes all signed/unsigned primitives in both LE and BE") {
            val buf = ByteBuffer.allocate(128, ByteOrder.LITTLE_ENDIAN)
            buf.writeUByte(250u)
            buf.writeUShort(65000u, ByteOrder.BIG_ENDIAN)
            buf.writeUShort(64000u, ByteOrder.LITTLE_ENDIAN)
            buf.writeUInt(0xFEDCBA98u, ByteOrder.BIG_ENDIAN)
            buf.writeUInt(0x89ABCDEFu, ByteOrder.LITTLE_ENDIAN)
            for (byteCount in 1..4) {
                val sample = when (byteCount) {
                    1 -> 0xAB
                    2 -> 0xABCD
                    3 -> 0xABCDEF
                    else -> 0x12345678
                }
                buf.writeUnsignedInt(sample, byteCount, ByteOrder.LITTLE_ENDIAN)
                buf.writeUnsignedInt(sample, byteCount, ByteOrder.BIG_ENDIAN)
            }
            buf.writeULong(0xFFEEDDCCBBAA9988uL, ByteOrder.BIG_ENDIAN)
            buf.writeULong(0x1122334455667788uL, ByteOrder.LITTLE_ENDIAN)
            buf.writeFloat(-12.75f, ByteOrder.BIG_ENDIAN)
            buf.writeDouble(1234.5625, ByteOrder.LITTLE_ENDIAN)
            val strBytes = buf.writeString("hi", "utf8")
            expect(strBytes).toBe(2)

            buf.flip()
            expect(buf.readUByte()).toBe(250u.toUByte())
            expect(buf.readUShort(ByteOrder.BIG_ENDIAN)).toBe(65000u.toUShort())
            expect(buf.readUShort(ByteOrder.LITTLE_ENDIAN)).toBe(64000u.toUShort())
            expect(buf.readUInt(ByteOrder.BIG_ENDIAN)).toBe(0xFEDCBA98u)
            expect(buf.readUInt(ByteOrder.LITTLE_ENDIAN)).toBe(0x89ABCDEFu)
            for (byteCount in 1..4) {
                val expected = when (byteCount) {
                    1 -> 0xABu
                    2 -> 0xABCDu
                    3 -> 0xABCDEFu
                    else -> 0x12345678u
                }
                expect(buf.readUnsignedInt(byteCount, ByteOrder.LITTLE_ENDIAN)).toBe(expected)
                expect(buf.readUnsignedInt(byteCount, ByteOrder.BIG_ENDIAN)).toBe(expected)
            }
            expect(buf.readULong(ByteOrder.BIG_ENDIAN)).toBe(0xFFEEDDCCBBAA9988uL)
            expect(buf.readULong(ByteOrder.LITTLE_ENDIAN)).toBe(0x1122334455667788uL)
            expect(buf.readFloat(ByteOrder.BIG_ENDIAN)).toBe(-12.75f)
            expect(buf.readDouble(ByteOrder.LITTLE_ENDIAN)).toBe(1234.5625)
            expect(buf.readBytes(2).decodeToString()).toBe("hi")
            expect(buf.remainingByteArray()).toEqual(ByteArray(0))
        }

        it("supports indexed accessors, slice(start, end), buffer-to-buffer put, and encodings") {
            val buf = ByteBuffer.allocate(32, ByteOrder.BIG_ENDIAN)
            buf.writeUByte(0, 200u)
            buf.writeBoolean(1, true)
            buf.writeShort(2, -1234, ByteOrder.BIG_ENDIAN)
            buf.writeUShort(4, 50000u, ByteOrder.LITTLE_ENDIAN)
            buf.writeInt(6, -999999, ByteOrder.LITTLE_ENDIAN)
            buf.writeUInt(10, 0xCAFEBABEu, ByteOrder.BIG_ENDIAN)
            buf.writeLong(14, -9876543210123L, ByteOrder.BIG_ENDIAN)
            buf.writeULong(22, 0x0102030405060708uL, ByteOrder.LITTLE_ENDIAN)

            expect(buf.readUByte(0)).toBe(200u.toUByte())
            expect(buf.readBoolean(1)).toBe(true)
            expect(buf.readShort(2, ByteOrder.BIG_ENDIAN)).toBe((-1234).toShort())
            expect(buf.readUShort(4, ByteOrder.LITTLE_ENDIAN)).toBe(50000u.toUShort())
            expect(buf.readInt(6, ByteOrder.LITTLE_ENDIAN)).toBe(-999999)
            expect(buf.readUInt(10, ByteOrder.BIG_ENDIAN)).toBe(0xCAFEBABEu)
            expect(buf.readLong(14, ByteOrder.BIG_ENDIAN)).toBe(-9876543210123L)
            expect(buf.readULong(22, ByteOrder.LITTLE_ENDIAN)).toBe(0x0102030405060708uL)

            val sub = buf.slice(6, 14)
            expect(sub.size).toBe(8)
            expect(sub.readInt(0, ByteOrder.LITTLE_ENDIAN)).toBe(-999999)

            val dst = ByteBuffer.allocate(8)
            dst.put(sub)
            expect(sub.hasRemaining).toBe(false)
            expect(dst.toByteArray()).toEqual(buf.toByteArray(6, 14))

            // Encoding variants
            val ascii = ByteBuffer.fromString("ABC", "ascii")
            expect(ascii.toString("ascii")).toBe("ABC")
            val latin1 = ByteBuffer.fromString("\u00E9\u00FF", "latin1")
            expect(latin1.toString("latin1")).toBe("\u00E9\u00FF")
            val utf16le = ByteBuffer.fromString("Hi\u00E9", "utf16le")
            expect(utf16le.toString("utf16le")).toBe("Hi\u00E9")
            val b64url = ByteBuffer.fromString("_-8", "base64url")
            expect(b64url.toByteArray()).toEqual(byteArrayOf(0xFF.toByte(), 0xEF.toByte()))
            expect(ByteBuffer.fromBase64(" \n ").toByteArray()).toEqual(ByteArray(0))
            expect(ByteBuffer.fromHex("48 69").toString("utf8")).toBe("Hi")
            expect(ByteBuffer.wrap(byteArrayOf(1, 2))).toEqual(ByteBuffer.wrap(byteArrayOf(1, 2)))
            expect(ByteBuffer.wrap(byteArrayOf(1, 2)) == ByteBuffer.wrap(byteArrayOf(1, 3))).toBe(false)
        }

        it("throws on underflow, overflow, and invalid arguments") {
            val empty = ByteBuffer.EMPTY
            expect(empty.isEmpty).toBe(true)
            expect(empty.toKNodeBuffer().length).toBe(0)
            expect(empty.remainingToKNodeBuffer().length).toBe(0)
            expect { empty.get() }.toThrow(IndexOutOfBoundsException::class)
            expect { empty.put(1) }.toThrow(IndexOutOfBoundsException::class)

            val small = ByteBuffer.allocate(3)
            expect { small.get(ByteArray(4)) }.toThrow(IndexOutOfBoundsException::class)
            expect { small.put(ByteArray(4)) }.toThrow(IndexOutOfBoundsException::class)
            expect { small.put(ByteBuffer.allocate(4)) }.toThrow(IndexOutOfBoundsException::class)
            expect { small.readInt(0) }.toThrow(IndexOutOfBoundsException::class)
            expect { small.readByte(-1) }.toThrow(IndexOutOfBoundsException::class)
            expect { small.readBytes(-1) }.toThrow(IllegalArgumentException::class)
            expect { small.readUnsignedInt(0, 0) }.toThrow(IllegalArgumentException::class)
            expect { small.readUnsignedInt(0, 5) }.toThrow(IllegalArgumentException::class)
            expect { small.writeUnsignedInt(0, 1, 0) }.toThrow(IllegalArgumentException::class)
            expect { small.writeUnsignedInt(0, 1, 5) }.toThrow(IllegalArgumentException::class)
        }
    }

    describe("ReadableByteBuffer and WritableByteBuffer") {
        it("writes and reads sequential streams with auto-expansion and zero-copy views") {
            val writer = WritableByteBuffer(initialCapacity = 16, byteOrder = ByteOrder.BIG_ENDIAN)
            expect(writer.isEmpty).toBe(true)
            expect(writer.capacity).toBe(16)

            writer.writeByte(-1)
            writer.writeUByte(254u)
            writer.writeBoolean(true)
            writer.writeShort(-300)
            writer.writeUShort(60000u)
            writer.writeInt(-123456)
            writer.writeUInt(0xDEADBEEFu)
            writer.writeUnsignedInt(0xABCDEF, 3, ByteOrder.LITTLE_ENDIAN)
            writer.writeLong(-9876543210L)
            writer.writeULong(0xCAFEBABE12345678uL)
            writer.writeFloat(2.5f)
            writer.writeDouble(-8.125)
            writer.write(ByteBuffer.wrap(byteArrayOf(7, 8)))
            writer.write(KNodeBuffer.from(byteArrayOf(9, 10)))
            writer.writeText("abc", "utf8")
            writer.writeLine("Z", "ascii")

            expect(writer.isNotEmpty).toBe(true)
            expect(writer.capacity).toBeGreaterThan(16)
            expect(writer.bytesWritten).toBe(writer.size.toLong())

            val reader = writer.toReadable()
            expect(reader.hasRemaining).toBe(true)
            expect(reader.nextByte()).toBe((-1).toByte())
            expect(reader.nextByteOrNull()).toBe(254.toByte())
            expect(reader.nextBoolean()).toBe(true)
            expect(reader.nextShort()).toBe((-300).toShort())
            expect(reader.nextUShort()).toBe(60000u.toUShort())
            expect(reader.nextInt()).toBe(-123456)
            expect(reader.nextUInt()).toBe(0xDEADBEEFu)
            expect(reader.nextUnsignedInt(3, ByteOrder.LITTLE_ENDIAN)).toBe(0xABCDEFu)
            expect(reader.nextLong()).toBe(-9876543210L)
            expect(reader.nextULong()).toBe(0xCAFEBABE12345678uL)
            expect(reader.nextFloat()).toBe(2.5f)
            expect(reader.nextDouble()).toBe(-8.125)
            expect(reader.nextBytes(2)).toEqual(byteArrayOf(7, 8))
            expect(reader.nextKNodeBuffer(2).toByteArray()).toEqual(byteArrayOf(9, 10))
            expect(reader.nextString(3, "utf8")).toBe("abc")
            expect(reader.nextString(2, "ascii")).toBe("Z\n")
            expect(reader.hasRemaining).toBe(false)
            expect(reader.nextByteOrNull()).toBeNull()
            expect(reader.bytesRead).toBe(writer.bytesWritten)

            reader.rewind()
            expect(reader.position).toBe(0)
            reader.skip(3)
            expect(reader.position).toBe(3)
            val sliceBuf = reader.nextBuffer(2)
            expect(sliceBuf.readShort(0, ByteOrder.BIG_ENDIAN)).toBe((-300).toShort())
            expect(reader.tryReadFully(10_000)).toBeNull()
            expect { reader.readFully(10_000) }.toThrow(IndexOutOfBoundsException::class)
            val rest = reader.readAllBytes()
            expect(rest.size).toBeGreaterThan(0)
            expect(reader.toKNodeBuffer().length).toBe(0)

            writer.reset()
            expect(writer.isEmpty).toBe(true)
            expect(writer.toKNodeBuffer().length).toBe(0)
        }

        it("handles KNodeBuffer-backed ReadableByteBuffer and WritableByteBuffer bounds checks") {
            val kbuf = KNodeBuffer.from(byteArrayOf(1, 2, 3, 4))
            val reader = ReadableByteBuffer(kbuf, ByteOrder.BIG_ENDIAN)
            expect(reader.nextUByte()).toBe(1u.toUByte())
            val sub = reader.readFully(2)
            expect(sub.toByteArray()).toEqual(byteArrayOf(2, 3))
            expect(reader.readAllBuffer().toByteArray()).toEqual(byteArrayOf(4))
            expect { reader.nextBytes(1) }.toThrow(IndexOutOfBoundsException::class)
            expect { reader.nextBuffer(1) }.toThrow(IndexOutOfBoundsException::class)
            expect { reader.nextKNodeBuffer(1) }.toThrow(IndexOutOfBoundsException::class)
            expect { reader.nextString(1) }.toThrow(IndexOutOfBoundsException::class)
            expect { reader.skip(-1) }.toThrow(IllegalArgumentException::class)

            val writer = WritableByteBuffer()
            expect { writer.writeBytes(ByteArray(2), offset = 1, length = 5) }.toThrow(IllegalArgumentException::class)
            expect { writer.writeUnsignedInt(1, 0) }.toThrow(IllegalArgumentException::class)
        }
    }
}
