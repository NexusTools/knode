package com.nexustools.knode.codeanalysis

import com.nexustools.knode.api.KNodeFsModule
import com.nexustools.knode.api.KNodePathModule
import com.nexustools.knode.ast.source.TextRange
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.codecs.ByteOrder
import com.nexustools.knode.codecs.ReadableByteBuffer
import com.nexustools.knode.codecs.WritableByteBuffer
import com.nexustools.knode.model.KNodeFsMkdirOptions
import com.nexustools.knode.modules.fs.KNodeFs
import com.nexustools.knode.modules.path.KNodePath

/**
 * Binary persistent cache for [CodeIndex] models serialized via `extensions:binarycodecs`
 * (`KCX1` envelope) and persisted asynchronously via `knode:modules:fs`.
 */
class PersistentIndexCache(
    private val fs: KNodeFsModule = KNodeFs,
    private val path: KNodePathModule = KNodePath
) {
    fun encodeToBytes(index: CodeIndex): ByteArray {
        val models = index.rawFileModels()
        val out = WritableByteBuffer(initialCapacity = 1024, byteOrder = ByteOrder.BIG_ENDIAN)
        out.writeBytes(MAGIC)
        out.writeInt(FORMAT_VERSION)
        out.writeInt(models.size)
        for (model in models) {
            writeFileModel(out, model)
        }
        return out.toByteArray()
    }

    fun decodeFromBytes(bytes: ByteArray): List<FileSemanticModel> {
        if (bytes.size < 12) {
            throw CodeAnalysisException("Invalid PersistentIndexCache payload (too short: ${bytes.size} bytes)", code = "CA_CORRUPT_CACHE")
        }
        val reader = ReadableByteBuffer(bytes, byteOrder = ByteOrder.BIG_ENDIAN)
        val magic = reader.nextBytes(4)
        if (!magic.contentEquals(MAGIC)) {
            throw CodeAnalysisException("Invalid PersistentIndexCache magic header", code = "CA_CORRUPT_CACHE")
        }
        val version = reader.nextInt()
        if (version != FORMAT_VERSION) {
            throw CodeAnalysisException("Unsupported PersistentIndexCache version: $version", code = "CA_UNSUPPORTED_CACHE_VERSION")
        }
        val count = reader.nextInt()
        if (count < 0) {
            throw CodeAnalysisException("Negative model count in PersistentIndexCache: $count", code = "CA_CORRUPT_CACHE")
        }
        val models = ArrayList<FileSemanticModel>(count)
        repeat(count) {
            models.add(readFileModel(reader))
        }
        return models
    }

    suspend fun saveToDisk(cacheFilePath: String, index: CodeIndex) {
        val bytes = encodeToBytes(index)
        val parent = path.posix.dirname(cacheFilePath.replace('\\', '/'))
        if (parent.isNotEmpty() && parent != "." && parent != "/") {
            fs.mkdir(parent, KNodeFsMkdirOptions(recursive = true)).await()
        }
        fs.writeFile(cacheFilePath, KNodeBuffer.from(bytes)).await()
    }

    suspend fun loadIntoIndex(cacheFilePath: String, index: CodeIndex): List<FileSemanticModel> {
        val buf = fs.readFile(cacheFilePath).await()
        val models = decodeFromBytes(buf.toByteArray())
        index.putCachedModels(models)
        return models
    }

    private fun writeFileModel(out: WritableByteBuffer, model: FileSemanticModel) {
        writeStr(out, model.uri)
        writeStr(out, model.languageId)
        writeStr(out, model.contentHash)
        writeOptStr(out, model.packageOrNamespace)

        out.writeInt(model.symbols.size)
        for (sym in model.symbols) {
            writeSymbol(out, sym)
        }

        out.writeInt(model.references.size)
        for (ref in model.references) {
            writeReference(out, ref)
        }

        out.writeInt(model.imports.size)
        for (imp in model.imports) {
            writeImport(out, imp)
        }

        out.writeInt(model.exports.size)
        for (exp in model.exports) {
            writeExport(out, exp)
        }

        out.writeInt(model.callEdges.size)
        for (edge in model.callEdges) {
            writeStr(out, edge.callerSymbolId)
            writeOptStr(out, edge.calleeSymbolId)
            writeStr(out, edge.calleeName)
            writeStr(out, edge.callerUri)
            writeRange(out, edge.callRange)
        }

        out.writeInt(model.typeEdges.size)
        for (edge in model.typeEdges) {
            writeStr(out, edge.subTypeId)
            writeStr(out, edge.subTypeName)
            writeStr(out, edge.superTypeName)
            writeOptStr(out, edge.superTypeId)
            writeStr(out, edge.uri)
            writeRange(out, edge.range)
            out.writeInt(edge.relation.ordinal)
        }

        out.writeInt(model.symbolTable.scopes.size)
        for (scope in model.symbolTable.scopes) {
            out.writeInt(scope.id)
            out.writeInt(scope.parentId ?: -1)
            out.writeInt(scope.kind.ordinal)
            writeOptStr(out, scope.name)
            writeRange(out, scope.range)
            out.writeInt(scope.symbolIds.size)
            for (sId in scope.symbolIds) {
                writeStr(out, sId)
            }
        }
    }

    private fun readFileModel(reader: ReadableByteBuffer): FileSemanticModel {
        val uri = readStr(reader)
        val languageId = readStr(reader)
        val contentHash = readStr(reader)
        val packageOrNamespace = readOptStr(reader)

        val symCount = reader.nextInt()
        val symbols = ArrayList<IndexedSymbol>(symCount)
        repeat(symCount) { symbols.add(readSymbol(reader)) }

        val refCount = reader.nextInt()
        val references = ArrayList<SymbolReference>(refCount)
        repeat(refCount) { references.add(readReference(reader)) }

        val impCount = reader.nextInt()
        val imports = ArrayList<ImportBinding>(impCount)
        repeat(impCount) { imports.add(readImport(reader)) }

        val expCount = reader.nextInt()
        val exports = ArrayList<ExportBinding>(expCount)
        repeat(expCount) { exports.add(readExport(reader)) }

        val callCount = reader.nextInt()
        val calls = ArrayList<CallEdge>(callCount)
        repeat(callCount) {
            calls.add(
                CallEdge(
                    callerSymbolId = readStr(reader),
                    calleeSymbolId = readOptStr(reader),
                    calleeName = readStr(reader),
                    callerUri = readStr(reader),
                    callRange = readRange(reader)
                )
            )
        }

        val typeEdgeCount = reader.nextInt()
        val typeEdges = ArrayList<TypeHierarchyEdge>(typeEdgeCount)
        repeat(typeEdgeCount) {
            typeEdges.add(
                TypeHierarchyEdge(
                    subTypeId = readStr(reader),
                    subTypeName = readStr(reader),
                    superTypeName = readStr(reader),
                    superTypeId = readOptStr(reader),
                    uri = readStr(reader),
                    range = readRange(reader),
                    relation = TypeRelationKind.entries[reader.nextInt()]
                )
            )
        }

        val scopeCount = reader.nextInt()
        val scopes = ArrayList<ScopeNode>(scopeCount)
        repeat(scopeCount) {
            val id = reader.nextInt()
            val parentRaw = reader.nextInt()
            val kind = ScopeKind.entries[reader.nextInt()]
            val name = readOptStr(reader)
            val range = readRange(reader)
            val sIdCount = reader.nextInt()
            val sIds = ArrayList<String>(sIdCount)
            repeat(sIdCount) { sIds.add(readStr(reader)) }
            scopes.add(ScopeNode(id, if (parentRaw < 0) null else parentRaw, kind, name, range, sIds))
        }

        return FileSemanticModel(
            uri = uri,
            languageId = languageId,
            contentHash = contentHash,
            packageOrNamespace = packageOrNamespace,
            symbols = symbols,
            references = references,
            imports = imports,
            exports = exports,
            callEdges = calls,
            typeEdges = typeEdges,
            symbolTable = SymbolTable(scopes, symbols)
        )
    }

    private fun writeSymbol(out: WritableByteBuffer, sym: IndexedSymbol) {
        writeStr(out, sym.id)
        writeStr(out, sym.name)
        writeStr(out, sym.qualifiedName)
        out.writeInt(sym.kind.ordinal)
        writeStr(out, sym.uri)
        writeStr(out, sym.languageId)
        writeRange(out, sym.range)
        writeRange(out, sym.selectionRange)
        writeOptStr(out, sym.containerId)
        writeOptStr(out, sym.containerQualifiedName)
        out.writeInt(sym.visibility.ordinal)
        writeOptStr(out, sym.typeText)
        writeOptStr(out, sym.returnType)
        out.writeInt(sym.parameters.size)
        for (p in sym.parameters) {
            writeStr(out, p.name)
            writeOptStr(out, p.typeText)
            out.writeBoolean(p.isOptional)
            out.writeBoolean(p.isVariadic)
            writeOptStr(out, p.defaultValue)
            writeRange(out, p.selectionRange)
        }
        out.writeInt(sym.superTypes.size)
        for (st in sym.superTypes) writeStr(out, st)
        out.writeBoolean(sym.isMutable)
        out.writeBoolean(sym.isStatic)
        out.writeBoolean(sym.isAbstract)
        out.writeBoolean(sym.isAsync)
        out.writeBoolean(sym.isDeprecated)
        writeOptStr(out, sym.docComment)
        writeOptStr(out, sym.signature)
        out.writeInt(sym.scopeId)
    }

    private fun readSymbol(reader: ReadableByteBuffer): IndexedSymbol {
        val id = readStr(reader)
        val name = readStr(reader)
        val qName = readStr(reader)
        val kind = SymbolKind.entries[reader.nextInt()]
        val uri = readStr(reader)
        val lang = readStr(reader)
        val range = readRange(reader)
        val selRange = readRange(reader)
        val containerId = readOptStr(reader)
        val containerQName = readOptStr(reader)
        val vis = SymbolVisibility.entries[reader.nextInt()]
        val typeText = readOptStr(reader)
        val returnType = readOptStr(reader)
        val pCount = reader.nextInt()
        val params = ArrayList<ParameterInfo>(pCount)
        repeat(pCount) {
            params.add(
                ParameterInfo(
                    name = readStr(reader),
                    typeText = readOptStr(reader),
                    isOptional = reader.nextBoolean(),
                    isVariadic = reader.nextBoolean(),
                    defaultValue = readOptStr(reader),
                    selectionRange = readRange(reader)
                )
            )
        }
        val stCount = reader.nextInt()
        val superTypes = ArrayList<String>(stCount)
        repeat(stCount) { superTypes.add(readStr(reader)) }
        return IndexedSymbol(
            id = id,
            name = name,
            qualifiedName = qName,
            kind = kind,
            uri = uri,
            languageId = lang,
            range = range,
            selectionRange = selRange,
            containerId = containerId,
            containerQualifiedName = containerQName,
            visibility = vis,
            typeText = typeText,
            returnType = returnType,
            parameters = params,
            superTypes = superTypes,
            isMutable = reader.nextBoolean(),
            isStatic = reader.nextBoolean(),
            isAbstract = reader.nextBoolean(),
            isAsync = reader.nextBoolean(),
            isDeprecated = reader.nextBoolean(),
            docComment = readOptStr(reader),
            signature = readOptStr(reader),
            scopeId = reader.nextInt()
        )
    }

    private fun writeReference(out: WritableByteBuffer, ref: SymbolReference) {
        writeStr(out, ref.uri)
        writeRange(out, ref.range)
        writeStr(out, ref.name)
        out.writeInt(ref.kind.ordinal)
        out.writeInt(ref.scopeId)
        writeOptStr(out, ref.receiverName)
        writeOptStr(out, ref.receiverType)
        writeOptStr(out, ref.targetSymbolId)
        out.writeInt(ref.argCount ?: -1)
        out.writeInt(ref.argumentTypes.size)
        for (t in ref.argumentTypes) writeOptStr(out, t)
        out.writeInt(ref.argumentRanges.size)
        for (r in ref.argumentRanges) writeRange(out, r)
        out.writeBoolean(ref.isWrite)
    }

    private fun readReference(reader: ReadableByteBuffer): SymbolReference {
        val uri = readStr(reader)
        val range = readRange(reader)
        val name = readStr(reader)
        val kind = ReferenceKind.entries[reader.nextInt()]
        val scopeId = reader.nextInt()
        val recvName = readOptStr(reader)
        val recvType = readOptStr(reader)
        val targetId = readOptStr(reader)
        val rawArgCount = reader.nextInt()
        val argTypeCount = reader.nextInt()
        val argTypes = ArrayList<String?>(argTypeCount)
        repeat(argTypeCount) { argTypes.add(readOptStr(reader)) }
        val argRangeCount = reader.nextInt()
        val argRanges = ArrayList<TextRange>(argRangeCount)
        repeat(argRangeCount) { argRanges.add(readRange(reader)) }
        val isWrite = reader.nextBoolean()
        return SymbolReference(
            uri = uri,
            range = range,
            name = name,
            kind = kind,
            scopeId = scopeId,
            receiverName = recvName,
            receiverType = recvType,
            targetSymbolId = targetId,
            argCount = if (rawArgCount < 0) null else rawArgCount,
            argumentTypes = argTypes,
            argumentRanges = argRanges,
            isWrite = isWrite
        )
    }

    private fun writeImport(out: WritableByteBuffer, imp: ImportBinding) {
        writeStr(out, imp.uri)
        writeStr(out, imp.specifier)
        writeOptStr(out, imp.importedName)
        writeOptStr(out, imp.localName)
        writeOptStr(out, imp.alias)
        out.writeBoolean(imp.isWildcard)
        out.writeBoolean(imp.isTypeOnly)
        writeRange(out, imp.range)
        writeRange(out, imp.localRange)
    }

    private fun readImport(reader: ReadableByteBuffer): ImportBinding = ImportBinding(
        uri = readStr(reader),
        specifier = readStr(reader),
        importedName = readOptStr(reader),
        localName = readOptStr(reader),
        alias = readOptStr(reader),
        isWildcard = reader.nextBoolean(),
        isTypeOnly = reader.nextBoolean(),
        range = readRange(reader),
        localRange = readRange(reader)
    )

    private fun writeExport(out: WritableByteBuffer, exp: ExportBinding) {
        writeStr(out, exp.uri)
        writeStr(out, exp.name)
        out.writeBoolean(exp.isDefault)
        writeOptStr(out, exp.sourceSpecifier)
        writeRange(out, exp.range)
        writeOptStr(out, exp.targetSymbolId)
    }

    private fun readExport(reader: ReadableByteBuffer): ExportBinding = ExportBinding(
        uri = readStr(reader),
        name = readStr(reader),
        isDefault = reader.nextBoolean(),
        sourceSpecifier = readOptStr(reader),
        range = readRange(reader),
        targetSymbolId = readOptStr(reader)
    )

    private fun writeRange(out: WritableByteBuffer, range: TextRange) {
        out.writeLong(range.packed)
    }

    private fun readRange(reader: ReadableByteBuffer): TextRange = TextRange(reader.nextLong())

    private fun writeStr(out: WritableByteBuffer, value: String) {
        val bytes = value.encodeToByteArray()
        out.writeInt(bytes.size)
        out.writeBytes(bytes)
    }

    private fun readStr(reader: ReadableByteBuffer): String {
        val len = reader.nextInt()
        if (len < 0) throw CodeAnalysisException("Negative string length in PersistentIndexCache: $len", code = "CA_CORRUPT_CACHE")
        if (len == 0) return ""
        return reader.nextBytes(len).decodeToString()
    }

    private fun writeOptStr(out: WritableByteBuffer, value: String?) {
        if (value == null) {
            out.writeBoolean(false)
        } else {
            out.writeBoolean(true)
            writeStr(out, value)
        }
    }

    private fun readOptStr(reader: ReadableByteBuffer): String? =
        if (reader.nextBoolean()) readStr(reader) else null

    companion object {
        private val MAGIC = byteArrayOf(0x4B, 0x43, 0x58, 0x31) // "KCX1"
        private const val FORMAT_VERSION = 1
    }
}
