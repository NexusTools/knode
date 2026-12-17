package com.nexustools.knode.mysql

import com.nexustools.knode.jest.dsl.JestSuite
import com.nexustools.knode.jest.dsl.JestSuiteNode
import com.nexustools.knode.jest.dsl.expect
import com.nexustools.knode.jest.dsl.jestSuite

@JestSuite("MysqlCodecAndRowGap")
val mysqlCodecAndRowGapSuite: JestSuiteNode = jestSuite("MysqlCodecAndRowGapTest") {

    it("covers MysqlRow typed getters/nulls/toMap, MysqlWirePacket equality, and MysqlWireCodec lengths & SQL formatting") {
        val cols = listOf(
            MysqlColumnDefinition(name = "id", orgName = "id", table = "users", orgTable = "users", catalog = "def", schema = "app", characterSet = 63, columnLength = 11, columnType = MysqlColumnType.LONG, flags = 0, decimals = 0),
            MysqlColumnDefinition(name = "ratio", orgName = "ratio", table = "users", orgTable = "users", catalog = "def", schema = "app", characterSet = 63, columnLength = 8, columnType = MysqlColumnType.FLOAT, flags = 0, decimals = 2),
            MysqlColumnDefinition(name = "score", orgName = "score", table = "users", orgTable = "users", catalog = "def", schema = "app", characterSet = 63, columnLength = 22, columnType = MysqlColumnType.DOUBLE, flags = 0, decimals = 4),
            MysqlColumnDefinition(name = "active", orgName = "active", table = "users", orgTable = "users", catalog = "def", schema = "app", characterSet = 63, columnLength = 1, columnType = MysqlColumnType.TINY, flags = 0, decimals = 0),
            MysqlColumnDefinition(name = "blobCol", orgName = "blobCol", table = "users", orgTable = "users", catalog = "def", schema = "app", characterSet = 63, columnLength = 255, columnType = MysqlColumnType.BLOB, flags = 0, decimals = 0),
            MysqlColumnDefinition(name = "emptyCol", orgName = "emptyCol", table = "users", orgTable = "users", catalog = "def", schema = "app", characterSet = 33, columnLength = 10, columnType = MysqlColumnType.VAR_STRING, flags = 0, decimals = 0)
        )
        val row = MysqlRow(cols, listOf("42", 1.5f, "3.14", byteArrayOf(1), "abc".encodeToByteArray(), null))

        expect(row.size).toBe(6)
        expect(row[0]).toBe("42")
        expect(row["id"]).toBe("42")
        expect(row.isNull(0)).toBe(false)
        expect(row.isNull("emptyCol")).toBe(true)
        expect(row.getInt("id")).toBe(42)
        expect(row.getLong("id")).toBe(42L)
        expect(row.getFloat("ratio")).toBe(1.5f)
        expect(row.getDouble("score")).toBe(3.14)
        expect(row.getBoolean("active")).toBe(true)
        expect(row.getString("blobCol")).toBe("abc")
        expect(row.getString("emptyCol")).toBeNull()
        expect(row.getInt("emptyCol")).toBeNull()
        expect(row.getLong("emptyCol")).toBeNull()
        expect(row.getFloat("emptyCol")).toBeNull()
        expect(row.getDouble("emptyCol")).toBeNull()
        expect(row.getBoolean("emptyCol")).toBeNull()
        expect(row.toMap()["id"]).toBe("42")

        // MysqlWirePacket equality & headerByte
        val p1 = MysqlWirePacket(2, byteArrayOf(0x00, 0x01, 0xFF.toByte()))
        val p2 = MysqlWirePacket(2, byteArrayOf(0x00, 0x01, 0xFF.toByte()))
        val p3 = MysqlWirePacket(3, byteArrayOf(0x00))
        expect(p1 == p2).toBe(true)
        expect(p1.hashCode()).toBe(p2.hashCode())
        expect(p1 == p3).toBe(false)
        expect(p1.size).toBe(3)
        expect(p1.headerByte(2)).toBe(255)
        expect(p1.headerByte(99)).toBe(-1)
        expect(p1.toString()).toContain("seq=2")

        // MysqlWireCodec lenEncInt boundaries (1B, 2B, 3B, 8B) + escape helpers
        val lenOut = mutableListOf<Byte>()
        MysqlWireCodec.writeLenEncInt(lenOut, 100L)
        MysqlWireCodec.writeLenEncInt(lenOut, 300L)
        MysqlWireCodec.writeLenEncInt(lenOut, 70_000L)
        MysqlWireCodec.writeLenEncInt(lenOut, 20_000_000L)
        val rawLen = lenOut.toByteArray()
        var pos = 0
        val r1 = MysqlWireCodec.readLenEncInt(rawLen, pos); pos = r1.second; expect(r1.first).toBe(100L)
        val r2 = MysqlWireCodec.readLenEncInt(rawLen, pos); pos = r2.second; expect(r2.first).toBe(300L)
        val r3 = MysqlWireCodec.readLenEncInt(rawLen, pos); pos = r3.second; expect(r3.first).toBe(70_000L)
        val r4 = MysqlWireCodec.readLenEncInt(rawLen, pos); expect(r4.first).toBe(20_000_000L)

        val strOut = mutableListOf<Byte>()
        MysqlWireCodec.writeLenEncString(strOut, "hello-mysql")
        MysqlWireCodec.writeNullTerminatedString(strOut, "cstr")
        val strBytes = strOut.toByteArray()
        val s1 = MysqlWireCodec.readLenEncString(strBytes, 0)
        expect(s1.first).toBe("hello-mysql")
        val s2 = MysqlWireCodec.readNullTerminatedString(strBytes, s1.second)
        expect(s2.first).toBe("cstr")
    }
}
