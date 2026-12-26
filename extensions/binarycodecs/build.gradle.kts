import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidMultiplatformLibrary)
    id("com.nexustools.knode.jest")
    id("com.nexustools.knode.npm")
}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
    }

    android {
        namespace = "com.nexustools.knode.codecs"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()

        withHostTestBuilder {
            sourceSetTreeName = "jest"
        }.configure {
            isIncludeAndroidResources = true
            isReturnDefaultValues = true
        }

        compilerOptions {
            jvmTarget = JvmTarget.JVM_11
        }
    }

    iosArm64()
    iosSimulatorArm64()

    macosArm64()

    mingwX64()
    linuxX64()
    linuxArm64()

    js {
        browser()
        nodejs()
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
        nodejs()
    }

    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate {
        common {
            group("jvmAndAndroid") {
                withJvm()
                withCompilations { it.target.name == "android" }
            }
            group("native") {
                group("nativeDesktop") {
                    withMingw()
                    withLinux()
                    withMacos()
                }
            }
            group("jsAndWasm") {
                withJs()
                withWasmJs()
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":common"))
            api(project(":modules:stream"))
        }
        val commonJest = maybeCreate("commonJest").apply {
            dependencies {
                implementation(project(":jest:core"))
            }
        }
        val jsAndWasmJest = maybeCreate("jsAndWasmJest").apply {
            dependsOn(commonJest)
            dependencies {
                implementation(project(":nodejs"))
                implementation(project(":web"))
            }
        }
        maybeCreate("jsJest").apply {
            dependsOn(jsAndWasmJest)
        }
        maybeCreate("wasmJsJest").apply {
            dependsOn(jsAndWasmJest)
        }
    }
}

knodeNpm {
    packageName = "@nexustools/binarycodecs"
    packageVersion = "1.0.0"
    description = "Cross-platform binary codecs, endian byte buffers, BinaryValue/BinaryObjectCodec, BinaryJson, and BinaryPlist for Node.js"
    license = "MIT"
    publishAccess = "public"
    moduleFormat = com.nexustools.knode.npm.gradle.KNodeNpmModuleFormat.ESM
    requiredNodeBuiltins = mutableListOf("stream")
    readmeFile = file("README.md")
    typeCheckConsumerSnippet = """
        import {
          ByteOrder,
          ByteBuffer,
          ReadableByteBuffer,
          WritableByteBuffer,
          BinaryBufferStreamAdapter,
          BinaryValue,
          BinaryValueKind,
          BinaryValueCodec,
          BinaryCodec,
          BinaryCodecRegistry,
          BinaryObjectCodec,
          BinaryJson,
          BinaryPlist,
          BinaryTypeAdapter,
          BinarySerializable,
          BinarySerializableObject,
        } from "@nexustools/binarycodecs";

        const buf: ByteBuffer = ByteBuffer.allocate(32, ByteOrder.BIG_ENDIAN);
        buf.writeInt(42).writeString("ok", "utf8");
        buf.flip();
        const numVal: number = buf.readInt();
        const rawBytes: Uint8Array = buf.toUint8Array();

        const writer: WritableByteBuffer = new WritableByteBuffer(64, ByteOrder.LITTLE_ENDIAN);
        writer.writeInt(123).writeDouble(4.5).writeString("hi", "utf8");
        const writtenBytes: Uint8Array = writer.toUint8Array();

        const reader: ReadableByteBuffer = new ReadableByteBuffer(writtenBytes, ByteOrder.LITTLE_ENDIAN);
        const readIntVal: number = reader.nextInt();
        const readDoubleVal: number = reader.nextDouble();
        const readStrVal: string = reader.nextString(2, "utf8");

        const nodeReadable = BinaryBufferStreamAdapter.toReadable(new ReadableByteBuffer(writtenBytes));
        const nodeWritable = BinaryBufferStreamAdapter.toWritable(new WritableByteBuffer());
        const streamedBufPromise: Promise<ByteBuffer> = BinaryBufferStreamAdapter.readAllByteBuffer(nodeReadable, ByteOrder.LITTLE_ENDIAN);
        const wrotePromise: Promise<void> = BinaryBufferStreamAdapter.writeFrom(nodeWritable, writer, true);

        const bv: BinaryValue = BinaryValue.ofInt32(readIntVal);
        const bvKind: BinaryValueKind = bv.kind;
        const bvFromJs: BinaryValue = BinaryValueCodec.fromJs({
          id: numVal,
          text: readStrVal,
          data: rawBytes,
          ratio: readDoubleVal,
        });
        const roundTripped: any = BinaryValueCodec.toJs(bvFromJs);

        const customCodec: BinaryCodec = {
          encode(value: any): BinaryValue {
            return BinaryValue.ofString(String(value.label));
          },
          decode(value: BinaryValue): any {
            return { label: value.asString("") ?? "" };
          },
        };
        const customAdapter: BinaryTypeAdapter = {
          toValue(value: any): BinaryValue {
            return BinaryValue.ofString(String(value));
          },
          fromValue(value: BinaryValue): any {
            return value.asString("");
          },
        };
        class SampleSerializable implements BinarySerializableObject {
          toBinaryMap(): any {
            return { kind: bvKind.name };
          }
          fromBinaryFields(fields: any): any {
            return fields;
          }
        }
        BinarySerializable.mark(SampleSerializable, customCodec);
        BinaryCodecRegistry.register("SampleCodec", customCodec);
        BinaryObjectCodec.registerTypeAdapter("SampleAdapter", customAdapter);

        const jsonStr: string = BinaryObjectCodec.encodeToJson(roundTripped);
        const jsonVal: BinaryValue = BinaryObjectCodec.jsonToValue(jsonStr);
        const bjsonBytes: Uint8Array = BinaryJson.encodeValue(jsonVal);
        const bjsonDecoded: any = BinaryJson.decode(bjsonBytes);
        const plistBytes: Uint8Array = BinaryPlist.encode(bjsonDecoded);
        const plistXml: string = BinaryPlist.encodeXml(BinaryPlist.decodeValue(plistBytes), 2);
        const plistDecoded: BinaryValue = BinaryPlist.decodeXml(plistXml, true);
        void streamedBufPromise;
        void wrotePromise;
        void plistDecoded;
    """.trimIndent()
    smokeTestScript = """
        import assert from "node:assert/strict";
        import { PassThrough } from "node:stream";
        import {
          ByteOrder,
          ByteBuffer,
          ReadableByteBuffer,
          WritableByteBuffer,
          BinaryBufferStreamAdapter,
          BinaryValue,
          BinaryValueKind,
          BinaryValueCodec,
          BinaryCodecRegistry,
          BinaryObjectCodec,
          BinaryJson,
          BinaryPlist,
          BinarySerializable,
        } from "@nexustools/binarycodecs";

        const writer = new WritableByteBuffer(32, ByteOrder.BIG_ENDIAN);
        writer.writeInt(0x12345678);
        writer.writeShort(0x1234, ByteOrder.LITTLE_ENDIAN);
        writer.writeDouble(3.5);
        writer.writeString("abc", "utf8");
        const bytes = writer.toUint8Array();
        assert.ok(bytes instanceof Uint8Array);

        const reader = new ReadableByteBuffer(bytes, ByteOrder.BIG_ENDIAN);
        assert.equal(reader.nextInt(), 0x12345678);
        assert.equal(reader.nextShort(ByteOrder.LITTLE_ENDIAN), 0x1234);
        assert.equal(reader.nextDouble(), 3.5);
        assert.equal(reader.nextString(3, "utf8"), "abc");
        assert.equal(reader.hasRemaining, false);

        const buf = ByteBuffer.wrap(bytes, 0, bytes.byteLength, ByteOrder.BIG_ENDIAN);
        assert.equal(buf.readIntAt(0, ByteOrder.BIG_ENDIAN), 0x12345678);

        const pt = new PassThrough();
        await BinaryBufferStreamAdapter.writeByteBuffer(pt, ByteBuffer.wrap(new Uint8Array([10, 20, 30, 40])), true);
        const readBack = await BinaryBufferStreamAdapter.readAllByteBuffer(pt, ByteOrder.LITTLE_ENDIAN);
        assert.deepEqual(Array.from(readBack.toUint8Array()), [10, 20, 30, 40]);

        const sample = {
          id: 42,
          flag: true,
          ratio: 1.5,
          label: "knode",
          payload: new Uint8Array([1, 2, 3, 4]),
          nested: [1, "two", null],
        };
        const bv = BinaryValueCodec.fromJs(sample);
        assert.equal(bv.kind, BinaryValueKind.OBJECT);
        const jsBack = BinaryValueCodec.toJs(bv);
        assert.equal(jsBack.id, 42);
        assert.equal(jsBack.flag, true);
        assert.equal(jsBack.ratio, 1.5);
        assert.equal(jsBack.label, "knode");
        assert.ok(jsBack.payload instanceof Uint8Array);
        assert.deepEqual(Array.from(jsBack.payload), [1, 2, 3, 4]);
        assert.deepEqual(jsBack.nested, [1, "two", null]);

        const jsonText = BinaryObjectCodec.encodeToJson({ a: 1, b: "hello" });
        const fromJson = BinaryObjectCodec.decodeFromJson(jsonText);
        assert.equal(fromJson.a, 1);
        assert.equal(fromJson.b, "hello");

        const bjsonBytes = BinaryJson.encode(sample);
        assert.ok(bjsonBytes instanceof Uint8Array);
        assert.equal(BinaryJson.isBinaryJson(bjsonBytes), true);
        const bjsonOut = BinaryJson.decode(bjsonBytes);
        assert.equal(bjsonOut.id, 42);
        assert.equal(bjsonOut.label, "knode");
        assert.deepEqual(Array.from(bjsonOut.payload), [1, 2, 3, 4]);

        const plistBytes = BinaryPlist.encode(sample);
        assert.ok(plistBytes instanceof Uint8Array);
        assert.equal(BinaryPlist.isBinaryPlist(plistBytes), true);
        const plistOut = BinaryPlist.decode(plistBytes);
        assert.equal(plistOut.id, 42);
        assert.equal(plistOut.label, "knode");
        assert.deepEqual(Array.from(plistOut.payload), [1, 2, 3, 4]);

        const xml = BinaryPlist.encodeXml(sample, 2);
        assert.equal(BinaryPlist.isXmlPlist(xml), true);
        const xmlVal = BinaryPlist.decodeXml(xml, true);
        assert.equal(xmlVal.get("label")?.asString(), "knode");

        const sym = Symbol.for("nexustools.binarycodecs.registry");
        class TagRecord {
          constructor(name) { this.name = name; }
        }
        BinarySerializable.mark(TagRecord, {
          encode: (v) => BinaryValue.ofString(v.name),
          decode: (bv2) => new TagRecord(bv2.asString("") ?? ""),
        });
        assert.ok(globalThis[sym]);
        assert.equal(BinaryCodecRegistry.hasCodec(TagRecord), true);
        const encodedTag = BinaryCodecRegistry.encode(new TagRecord("alpha"), TagRecord);
        const decodedTag = BinaryCodecRegistry.decode(TagRecord, encodedTag);
        assert.equal(decodedTag.name, "alpha");
    """.trimIndent()
}
