# @nexustools/opc (`knode:extensions:opc`)

Multiplatform ECMA-376 Open Packaging Conventions (OPC) container library for Kotlin Multiplatform and Node.js/Browser JavaScript/TypeScript.

## Features

- **ECMA-376 OPC Container**:
  - Automatic `[Content_Types].xml` management (`Default` extensions and `Override` part types)
  - Package relationships (`/_rels/.rels`) and per-part relationships (`/<dir>/_rels/<name>.rels`)
  - Normalized, validated part URIs (`OpcPartUri`) with path-traversal protection
  - First-class support for bytes, UTF-8 text, XML documents/elements, and `BinaryJson` (`BinaryValue`) parts
- **PKZIP Container with Zstd Default Compression**:
  - **Zstandard (ZIP Method `93`)** by default via `node:zlib` / `KNodeZstdCodec` (RFC 8878 frames, optional compression level and dictionary)
  - **DEFLATE (ZIP Method `8`)** and **STORE (ZIP Method `0`)** support
  - Mixed-compression reading across entries (`93`, `8`, `0`), per-part and per-extension algorithm overrides (`storeExtensions`, `perPartAlgorithm`)
  - **ZIP64** support (Extended Information extra field `0x0001`, ZIP64 EOCD & Locator)
  - **UTF-8 GPBF bit 11**, strict IEEE 802.3 **CRC-32** verification, and path-traversal / NUL-byte rejection
- **XML Codec**:
  - Built directly on `knode:extensions:htmlparser` (`xmlMode = true`) with deterministic indented XML output and strict escaping

## Usage (Kotlin Multiplatform)

```kotlin
import com.nexustools.knode.opc.OpcCompressionAlgorithm
import com.nexustools.knode.opc.OpcCompressionOptions
import com.nexustools.knode.opc.OpcPackage

val pkg = OpcPackage()
pkg.putTextPart("/canvas/manifest.json", """{"version":1}""", "application/json")
pkg.putXmlPart("/canvas/document.xml", "<document id=\"1\"><layer name=\"bg\"/></document>")
pkg.addRelationship(
    type = "http://schemas.nexustools.com/opc/relationships/document",
    target = "/canvas/document.xml"
)

// Zstd (ZIP Method 93) is used by default
val archiveBytes = pkg.toByteArray()
val reopened = OpcPackage.open(archiveBytes)
```

## Usage (TypeScript / JavaScript ESM)

```ts
import {
  OpcCompressionAlgorithm,
  OpcCompressionOptions,
  OpcPackage
} from "@nexustools/opc";

const pkg = new OpcPackage();
pkg.putTextPart("/canvas/notes.txt", "hello opc", "text/plain");
pkg.putBinaryValuePart("/canvas/state.bin", { zoom: 1.5, layers: ["bg", "fg"] });

const options = new OpcCompressionOptions(
  OpcCompressionAlgorithm.ZSTD,
  undefined,
  undefined,
  ["png", "jpg"]
);
const bytes = pkg.toUint8Array(options);
const reopened = OpcPackage.open(bytes);
```
