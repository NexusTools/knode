# @nexustools/binarycodecs

Cross-platform binary codecs, endian byte buffers, `BinaryValue` / `BinaryObjectCodec`, `BinaryJson` (13-tag + `BTF1`), and `BinaryPlist` (`bplist00` + XML) for Node.js ESM.

## Exports

- **Endian Byte Buffers**: `ByteOrder`, `ByteBuffer`, `ReadableByteBuffer`, `WritableByteBuffer`
- **Node.js Stream Bridges**: `BinaryBufferStreamAdapter` (`toReadable`, `toWritable`, `readAllByteBuffer`, `readAllReader`, `writeByteBuffer`, `writeFrom`)
- **Typed AST & Codec Registry**: `BinaryValue`, `BinaryValueKind`, `BinaryValueCodec`, `BinaryCodec`, `BinaryCodecRegistry`, `BinaryTypeAdapter`, `BinarySerializable`, `BinarySerializableObject`
- **Wire Formats**: `BinaryObjectCodec`, `BinaryJson`, `BinaryPlist`

## Quick Start

```js
import {
  ByteOrder,
  WritableByteBuffer,
  ReadableByteBuffer,
  BinaryValueCodec,
  BinaryJson,
  BinaryPlist,
} from "@nexustools/binarycodecs";

const writer = new WritableByteBuffer(64, ByteOrder.BIG_ENDIAN);
writer.writeInt(0x12345678).writeString("knode", "utf8");
const reader = new ReadableByteBuffer(writer.toUint8Array(), ByteOrder.BIG_ENDIAN);
console.log(reader.nextInt(), reader.nextString(5, "utf8"));

const payload = { id: 42, ok: true, bytes: new Uint8Array([1, 2, 3]) };
const decodedJson = BinaryJson.decode(BinaryJson.encode(payload));
const decodedPlist = BinaryPlist.decode(BinaryPlist.encode(payload));
const bv = BinaryValueCodec.fromJs(payload);
console.log(decodedJson, decodedPlist, BinaryValueCodec.toJs(bv));
```
