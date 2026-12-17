@file:OptIn(
    kotlinx.cinterop.ExperimentalForeignApi::class,
    kotlin.experimental.ExperimentalNativeApi::class,
    KNodeInternalNativeSpi::class
)

package com.nexustools.knode.modules.crypto

import com.nexustools.knode.api.KNodeCryptoCipher
import com.nexustools.knode.api.KNodeCryptoDecipher
import com.nexustools.knode.api.KNodeCryptoHash
import com.nexustools.knode.api.KNodeCryptoHmac
import com.nexustools.knode.buffer.KNodeBuffer
import com.nexustools.knode.buffer.KNodeBufferEncoding
import com.nexustools.knode.desktop.linux.PosixDynamicLibraryLoader
import com.nexustools.knode.exception.KNodeException
import com.nexustools.knode.exception.KNodeSystemException
import com.nexustools.knode.model.KNodeCryptoKeyPair
import com.nexustools.knode.model.KNodeKeyPairOptions
import com.nexustools.knode.runtime.KNodeInternalNativeSpi
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.CFunction
import kotlinx.cinterop.COpaquePointer
import kotlinx.cinterop.COpaquePointerVar
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.ULongVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.cstr
import kotlinx.cinterop.invoke
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlin.native.ref.createCleaner
import platform.posix.O_RDONLY
import platform.posix.close
import platform.posix.open
import platform.posix.read

internal actual object PlatformCrypto {
    actual fun getHashes(): List<String> =
        listOf("md5", "sha1", "sha256", "sha384", "sha512")

    actual fun getCiphers(): List<String> = listOf(
        "aes-128-cbc", "aes-192-cbc", "aes-256-cbc",
        "aes-128-ctr", "aes-192-ctr", "aes-256-ctr",
        "aes-128-gcm", "aes-192-gcm", "aes-256-gcm",
        "aes-128-ecb", "aes-192-ecb", "aes-256-ecb",
        "chacha20-poly1305"
    )

    actual fun createHash(algorithm: String): KNodeCryptoHash {
        val md = resolveEvpDigest(algorithm)
        val ctx = fnEvpMdCtxNew()
            ?: throw KNodeSystemException(code = "ENOMEM", errno = -12, syscall = "EVP_MD_CTX_new", message = "EVP_MD_CTX_new failed")
        if (fnEvpDigestInitEx(ctx, md, null) != 1) {
            fnEvpMdCtxFree(ctx)
            throw KNodeException("Failed to initialize digest '$algorithm'", code = "ERR_CRYPTO_HASH_UNKNOWN")
        }
        return LinuxHash(md, ctx)
    }

    actual fun createHmac(algorithm: String, key: KNodeBuffer): KNodeCryptoHmac {
        val norm = CryptoAlgorithmParser.normalizeDigest(algorithm)
        return Rfc2104Hmac(norm, key.toByteArray()) { createHash(norm) }
    }

    actual fun createCipheriv(
        algorithm: String,
        key: KNodeBuffer,
        iv: KNodeBuffer,
        authTagLength: Int?
    ): KNodeCryptoCipher = LinuxCipher(
        LinuxCipherEngine(
            spec = CryptoAlgorithmParser.parseCipher(algorithm),
            encryptMode = true,
            keyBytes = key.toByteArray(),
            ivBytes = iv.toByteArray(),
            authTagLength = authTagLength ?: 16
        )
    )

    actual fun createDecipheriv(
        algorithm: String,
        key: KNodeBuffer,
        iv: KNodeBuffer,
        authTagLength: Int?
    ): KNodeCryptoDecipher = LinuxDecipher(
        LinuxCipherEngine(
            spec = CryptoAlgorithmParser.parseCipher(algorithm),
            encryptMode = false,
            keyBytes = key.toByteArray(),
            ivBytes = iv.toByteArray(),
            authTagLength = authTagLength ?: 16
        )
    )

    actual fun randomBytes(size: Int): KNodeBuffer {
        if (size == 0) return KNodeBuffer.EMPTY
        val out = ByteArray(size)
        val randFn = fnRandBytes
        if (randFn != null) {
            val ok = out.usePinned { pinned -> randFn(pinned.addressOf(0), size) }
            if (ok == 1) return KNodeBuffer.wrap(out)
        }
        val fd = open("/dev/urandom", O_RDONLY)
        if (fd < 0) {
            throw KNodeSystemException(code = "EIO", errno = -5, syscall = "open(/dev/urandom)", message = "Failed to open /dev/urandom")
        }
        try {
            var offset = 0
            out.usePinned { pinned ->
                while (offset < size) {
                    val n = read(fd, pinned.addressOf(offset), (size - offset).toULong()).toInt()
                    if (n <= 0) {
                        throw KNodeSystemException(code = "EIO", errno = -5, syscall = "read(/dev/urandom)", message = "Short read from /dev/urandom")
                    }
                    offset += n
                }
            }
            return KNodeBuffer.wrap(out)
        } finally {
            close(fd)
        }
    }

    actual fun pbkdf2Sync(
        password: KNodeBuffer,
        salt: KNodeBuffer,
        iterations: Int,
        keylen: Int,
        digest: String
    ): KNodeBuffer {
        val md = resolveEvpDigest(digest)
        val pwdBytes = password.toByteArray()
        val saltBytes = salt.toByteArray()
        val out = ByteArray(keylen)
        val ok = pwdBytes.usePinned { pPin ->
            saltBytes.usePinned { sPin ->
                out.usePinned { oPin ->
                    fnPkcs5Pbkdf2Hmac(
                        if (pwdBytes.isEmpty()) null else pPin.addressOf(0),
                        pwdBytes.size,
                        if (saltBytes.isEmpty()) null else sPin.addressOf(0),
                        saltBytes.size,
                        iterations,
                        md,
                        keylen,
                        oPin.addressOf(0)
                    )
                }
            }
        }
        if (ok != 1) {
            throw KNodeException("PKCS5_PBKDF2_HMAC failed", code = "ERR_CRYPTO_PBKDF2")
        }
        return KNodeBuffer.wrap(out)
    }

    actual fun sign(algorithm: String?, data: KNodeBuffer, privateKeyPem: String): KNodeBuffer {
        val pkey = readPemPrivateKey(privateKeyPem)
        try {
            val md = algorithm?.let { resolveEvpDigest(it) }
            val mdCtx = fnEvpMdCtxNew()!!
            try {
                if (fnEvpDigestSignInit(mdCtx, null, md, null, pkey) != 1) {
                    throw KNodeException("EVP_DigestSignInit failed", code = "ERR_CRYPTO_SIGN")
                }
                val raw = data.toByteArray()
                return memScoped {
                    val lenVar = alloc<ULongVar>()
                    val directOk = raw.usePinned { dPin ->
                        fnEvpDigestSign(mdCtx, null, lenVar.ptr, if (raw.isEmpty()) null else dPin.addressOf(0), raw.size.toULong())
                    }
                    if (directOk != 1) {
                        if (raw.isNotEmpty()) {
                            raw.usePinned { fnEvpDigestSignUpdate(mdCtx, it.addressOf(0), raw.size.toULong()) }
                        }
                        if (fnEvpDigestSignFinal(mdCtx, null, lenVar.ptr) != 1) {
                            throw KNodeException("EVP_DigestSignFinal sizing failed", code = "ERR_CRYPTO_SIGN")
                        }
                        val sig = ByteArray(lenVar.value.toInt())
                        sig.usePinned {
                            if (fnEvpDigestSignFinal(mdCtx, it.addressOf(0), lenVar.ptr) != 1) {
                                throw KNodeException("EVP_DigestSignFinal failed", code = "ERR_CRYPTO_SIGN")
                            }
                        }
                        return@memScoped KNodeBuffer.wrap(sig.copyOf(lenVar.value.toInt()))
                    }
                    val sig = ByteArray(lenVar.value.toInt())
                    sig.usePinned { sPin ->
                        raw.usePinned { dPin ->
                            if (fnEvpDigestSign(mdCtx, sPin.addressOf(0), lenVar.ptr, if (raw.isEmpty()) null else dPin.addressOf(0), raw.size.toULong()) != 1) {
                                throw KNodeException("EVP_DigestSign failed", code = "ERR_CRYPTO_SIGN")
                            }
                        }
                    }
                    KNodeBuffer.wrap(sig.copyOf(lenVar.value.toInt()))
                }
            } finally {
                fnEvpMdCtxFree(mdCtx)
            }
        } finally {
            fnEvpPkeyFree(pkey)
        }
    }

    actual fun verify(
        algorithm: String?,
        data: KNodeBuffer,
        publicKeyPem: String,
        signature: KNodeBuffer
    ): Boolean {
        val pkey = readPemPublicKey(publicKeyPem)
        try {
            val md = algorithm?.let { resolveEvpDigest(it) }
            val mdCtx = fnEvpMdCtxNew()!!
            try {
                if (fnEvpDigestVerifyInit(mdCtx, null, md, null, pkey) != 1) {
                    return false
                }
                val raw = data.toByteArray()
                val sigBytes = signature.toByteArray()
                if (sigBytes.isEmpty()) return false
                val rc = if (md == null) {
                    sigBytes.usePinned { sPin ->
                        raw.usePinned { rPin ->
                            fnEvpDigestVerify(
                                mdCtx,
                                sPin.addressOf(0),
                                sigBytes.size.toULong(),
                                if (raw.isEmpty()) null else rPin.addressOf(0),
                                raw.size.toULong()
                            )
                        }
                    }
                } else {
                    if (raw.isNotEmpty()) {
                        raw.usePinned { fnEvpDigestVerifyUpdate(mdCtx, it.addressOf(0), raw.size.toULong()) }
                    }
                    sigBytes.usePinned { sPin ->
                        fnEvpDigestVerifyFinal(mdCtx, sPin.addressOf(0), sigBytes.size.toULong())
                    }
                }
                return rc == 1
            } finally {
                fnEvpMdCtxFree(mdCtx)
            }
        } finally {
            fnEvpPkeyFree(pkey)
        }
    }

    actual fun generateKeyPairSync(type: String, options: KNodeKeyPairOptions): KNodeCryptoKeyPair {
        val nid = when (type.trim().lowercase()) {
            "rsa" -> 6 // EVP_PKEY_RSA
            "ec" -> 408 // EVP_PKEY_EC
            "ed25519" -> 1087 // EVP_PKEY_ED25519
            else -> throw KNodeException("Unsupported key pair type '$type'", code = "ERR_CRYPTO_INVALID_KEYTYPE")
        }
        val ctx = fnEvpPkeyCtxNewId(nid, null)
            ?: throw KNodeException("EVP_PKEY_CTX_new_id($nid) failed", code = "ERR_CRYPTO_KEYGEN")
        var pkey: COpaquePointer? = null
        try {
            if (fnEvpPkeyKeygenInit(ctx) <= 0) {
                throw KNodeException("EVP_PKEY_keygen_init failed", code = "ERR_CRYPTO_KEYGEN")
            }
            if (nid == 6) {
                // EVP_PKEY_CTRL_RSA_KEYGEN_BITS = 0x1003
                if (fnEvpPkeyCtxCtrl(ctx, 6, 4, 0x1003, options.modulusLength, null) <= 0) {
                    throw KNodeException("Failed to set RSA keygen bits=${options.modulusLength}", code = "ERR_CRYPTO_KEYGEN")
                }
            } else if (nid == 408) {
                val curveNid = when (PemDerCodec.normalizeCurveName(options.namedCurve ?: "prime256v1")) {
                    "secp256r1" -> 415 // NID_X9_62_prime256v1
                    "secp384r1" -> 715 // NID_secp384r1
                    "secp521r1" -> 716 // NID_secp521r1
                    else -> 415
                }
                // EVP_PKEY_CTRL_EC_PARAMGEN_CURVE_NID = 0x1001
                if (fnEvpPkeyCtxCtrl(ctx, 408, 6, 0x1001, curveNid, null) <= 0) {
                    throw KNodeException("Failed to set EC curve NID=$curveNid", code = "ERR_CRYPTO_INVALID_CURVE")
                }
            }
            pkey = memScoped {
                val pVar = alloc<COpaquePointerVar>()
                if (fnEvpPkeyKeygen(ctx, pVar.ptr) <= 0) {
                    throw KNodeException("EVP_PKEY_keygen failed", code = "ERR_CRYPTO_KEYGEN")
                }
                pVar.value!!
            }
            return KNodeCryptoKeyPair(
                publicKeyPem = writePemPublicKey(pkey),
                privateKeyPem = writePemPrivateKey(pkey)
            )
        } finally {
            if (pkey != null) fnEvpPkeyFree(pkey)
            fnEvpPkeyCtxFree(ctx)
        }
    }

    private fun writePemPublicKey(pkey: COpaquePointer): String {
        val bio = fnBioNew(fnBioSMem())!!
        try {
            if (fnPemWriteBioPubkey(bio, pkey) != 1) {
                throw KNodeException("PEM_write_bio_PUBKEY failed", code = "ERR_CRYPTO_KEYGEN")
            }
            return readBioString(bio)
        } finally {
            fnBioFree(bio)
        }
    }

    private fun writePemPrivateKey(pkey: COpaquePointer): String {
        val bio = fnBioNew(fnBioSMem())!!
        try {
            if (fnPemWriteBioPkcs8PrivateKey(bio, pkey, null, null, 0, null, null) != 1) {
                throw KNodeException("PEM_write_bio_PKCS8PrivateKey failed", code = "ERR_CRYPTO_KEYGEN")
            }
            return readBioString(bio)
        } finally {
            fnBioFree(bio)
        }
    }

    private fun readBioString(bio: COpaquePointer): String {
        val chunk = ByteArray(1024)
        val out = mutableListOf<Byte>()
        chunk.usePinned { pinned ->
            while (true) {
                val n = fnBioRead(bio, pinned.addressOf(0), chunk.size)
                if (n <= 0) break
                for (i in 0 until n) out.add(chunk[i])
            }
        }
        return out.toByteArray().decodeToString().trimEnd()
    }

    private fun readPemPrivateKey(pem: String): COpaquePointer {
        val bytes = pem.encodeToByteArray()
        if (bytes.isEmpty()) throw KNodeException("Invalid PEM private key", code = "ERR_CRYPTO_INVALID_KEY")
        return bytes.usePinned { pinned ->
            val bio = fnBioNewMemBuf(pinned.addressOf(0), bytes.size)
                ?: throw KNodeException("BIO_new_mem_buf failed", code = "ERR_CRYPTO_INVALID_KEY")
            try {
                fnPemReadBioPrivateKey(bio, null, null, null)
                    ?: throw KNodeException("Invalid PEM private key", code = "ERR_CRYPTO_INVALID_KEY")
            } finally {
                fnBioFree(bio)
            }
        }
    }

    private fun readPemPublicKey(pem: String): COpaquePointer {
        val bytes = pem.encodeToByteArray()
        if (bytes.isEmpty()) throw KNodeException("Invalid PEM public key", code = "ERR_CRYPTO_INVALID_KEY")
        return bytes.usePinned { pinned ->
            val bio = fnBioNewMemBuf(pinned.addressOf(0), bytes.size)
                ?: throw KNodeException("BIO_new_mem_buf failed", code = "ERR_CRYPTO_INVALID_KEY")
            try {
                fnPemReadBioPubkey(bio, null, null, null)
                    ?: throw KNodeException("Invalid PEM public key", code = "ERR_CRYPTO_INVALID_KEY")
            } finally {
                fnBioFree(bio)
            }
        }
    }

    private class MdCtxHolder(var ptr: COpaquePointer?)

    private class LinuxHash(
        private val md: COpaquePointer,
        initialCtx: COpaquePointer?
    ) : KNodeCryptoHash {
        private val ctxHolder = MdCtxHolder(initialCtx)
        @Suppress("unused")
        private val cleaner = createCleaner(ctxHolder) { holder ->
            holder.ptr?.let { fnEvpMdCtxFree(it) }
            holder.ptr = null
        }
        private var finalized = false

        override fun update(data: KNodeBuffer): KNodeCryptoHash {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            val ctx = ctxHolder.ptr ?: throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            val bytes = data.toByteArray()
            if (bytes.isNotEmpty()) {
                bytes.usePinned { pinned ->
                    if (fnEvpDigestUpdate(ctx, pinned.addressOf(0), bytes.size.toULong()) != 1) {
                        throw KNodeException("EVP_DigestUpdate failed", code = "ERR_CRYPTO_HASH")
                    }
                }
            }
            return this
        }

        override fun update(data: String, encoding: KNodeBufferEncoding): KNodeCryptoHash =
            update(KNodeBuffer.from(data, encoding))

        override fun digest(): KNodeBuffer {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            val ctx = ctxHolder.ptr ?: throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            finalized = true
            try {
                val out = ByteArray(64)
                return memScoped {
                    val lenVar = alloc<IntVar>()
                    out.usePinned { pinned ->
                        if (fnEvpDigestFinalEx(ctx, pinned.addressOf(0), lenVar.ptr) != 1) {
                            throw KNodeException("EVP_DigestFinal_ex failed", code = "ERR_CRYPTO_HASH")
                        }
                    }
                    KNodeBuffer.wrap(out.copyOf(lenVar.value))
                }
            } finally {
                ctxHolder.ptr?.let { fnEvpMdCtxFree(it) }
                ctxHolder.ptr = null
            }
        }

        override fun digest(encoding: KNodeBufferEncoding): String = digest().toString(encoding)

        override fun copy(): KNodeCryptoHash {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            val ctx = ctxHolder.ptr ?: throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            val copyCtx = fnEvpMdCtxNew()!!
            if (fnEvpMdCtxCopyEx(copyCtx, ctx) != 1) {
                fnEvpMdCtxFree(copyCtx)
                throw KNodeException("EVP_MD_CTX_copy_ex failed", code = "ERR_CRYPTO_HASH")
            }
            return LinuxHash(md, copyCtx)
        }
    }

    private class Rfc2104Hmac(
        algorithm: String,
        rawKey: ByteArray,
        private val newHash: () -> KNodeCryptoHash
    ) : KNodeCryptoHmac {
        private val blockSize = CryptoAlgorithmParser.digestBlockSize(algorithm)
        private val outerPad = ByteArray(blockSize) { 0x5C }
        private val innerHash: KNodeCryptoHash
        private var finalized = false

        init {
            val normalizedKey = if (rawKey.size > blockSize) {
                newHash().update(KNodeBuffer.wrap(rawKey)).digest().toByteArray()
            } else {
                rawKey
            }
            val innerPad = ByteArray(blockSize) { i ->
                val kb = if (i < normalizedKey.size) normalizedKey[i].toInt() and 0xFF else 0
                (kb xor 0x36).toByte()
            }
            for (i in 0 until blockSize) {
                val kb = if (i < normalizedKey.size) normalizedKey[i].toInt() and 0xFF else 0
                outerPad[i] = (kb xor 0x5C).toByte()
            }
            innerHash = newHash().update(KNodeBuffer.wrap(innerPad))
        }

        override fun update(data: KNodeBuffer): KNodeCryptoHmac {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            innerHash.update(data)
            return this
        }

        override fun update(data: String, encoding: KNodeBufferEncoding): KNodeCryptoHmac =
            update(KNodeBuffer.from(data, encoding))

        override fun digest(): KNodeBuffer {
            if (finalized) throw KNodeException("Digest already called", code = "ERR_CRYPTO_HASH_FINALIZED")
            finalized = true
            val innerDigest = innerHash.digest()
            return newHash().update(KNodeBuffer.wrap(outerPad)).update(innerDigest).digest()
        }

        override fun digest(encoding: KNodeBufferEncoding): String = digest().toString(encoding)
    }

    private class LinuxCipher(private val engine: LinuxCipherEngine) : KNodeCryptoCipher {
        override fun setAAD(buffer: KNodeBuffer): KNodeCryptoCipher {
            engine.setAAD(buffer)
            return this
        }

        override fun setAutoPadding(autoPadding: Boolean): KNodeCryptoCipher {
            engine.setAutoPadding(autoPadding)
            return this
        }

        override fun update(data: KNodeBuffer): KNodeBuffer = engine.update(data)
        override fun final(): KNodeBuffer = engine.final()
        override fun getAuthTag(): KNodeBuffer = engine.getAuthTag()
    }

    private class LinuxDecipher(private val engine: LinuxCipherEngine) : KNodeCryptoDecipher {
        override fun setAAD(buffer: KNodeBuffer): KNodeCryptoDecipher {
            engine.setAAD(buffer)
            return this
        }

        override fun setAuthTag(tag: KNodeBuffer): KNodeCryptoDecipher {
            engine.setAuthTag(tag)
            return this
        }

        override fun setAutoPadding(autoPadding: Boolean): KNodeCryptoDecipher {
            engine.setAutoPadding(autoPadding)
            return this
        }

        override fun update(data: KNodeBuffer): KNodeBuffer = engine.update(data)
        override fun final(): KNodeBuffer = engine.final()
    }

    private class CipherCtxHolder(var ptr: COpaquePointer?)

    private class LinuxCipherEngine(
        private val spec: CryptoAlgorithmParser.CipherSpec,
        private val encryptMode: Boolean,
        private val keyBytes: ByteArray,
        private val ivBytes: ByteArray,
        private val authTagLength: Int
    ) {
        private val ctxHolder = CipherCtxHolder(null)
        @Suppress("unused")
        private val cleaner = createCleaner(ctxHolder) { holder ->
            holder.ptr?.let { fnEvpCipherCtxFree(it) }
            holder.ptr = null
        }
        private var autoPadding = true
        private var initialized = false
        private var finalized = false
        private var aad: ByteArray? = null
        private var expectedAuthTag: ByteArray? = null
        private var generatedAuthTag: ByteArray? = null

        init {
            if (keyBytes.size != spec.keyBytes) {
                throw KNodeException("Invalid key length ${keyBytes.size}", code = "ERR_CRYPTO_INVALID_KEYLEN")
            }
        }

        private val isAead: Boolean
            get() = spec.mode == "gcm" || spec.mode == "poly1305"

        private fun ensureInitialized(): COpaquePointer {
            val existing = ctxHolder.ptr
            if (initialized && existing != null) return existing
            if (keyBytes.size != spec.keyBytes) {
                throw KNodeException("Invalid key length ${keyBytes.size}", code = "ERR_CRYPTO_INVALID_KEYLEN")
            }
            if ((spec.mode == "cbc" || spec.mode == "ctr") && ivBytes.size != 16) {
                throw KNodeException("Invalid initialization vector length ${ivBytes.size}", code = "ERR_CRYPTO_INVALID_IV")
            }
            if (spec.mode == "gcm" && ivBytes.isEmpty()) {
                throw KNodeException("Invalid initialization vector length 0", code = "ERR_CRYPTO_INVALID_IV")
            }
            val cipher = memScoped {
                fnEvpGetCipherByName(spec.canonicalName.cstr.ptr)
                    ?: throw KNodeException("Unknown cipher '${spec.canonicalName}'", code = "ERR_CRYPTO_UNKNOWN_CIPHER")
            }
            val c = fnEvpCipherCtxNew()!!
            val enc = if (encryptMode) 1 else 0
            if (fnEvpCipherInitEx(c, cipher, null, null, null, enc) != 1) {
                fnEvpCipherCtxFree(c)
                throw KNodeException("EVP_CipherInit_ex failed", code = "ERR_CRYPTO_CIPHER")
            }
            if (isAead) {
                // EVP_CTRL_AEAD_SET_IVLEN = 0x9
                fnEvpCipherCtxCtrl(c, 0x9, ivBytes.size, null)
            }
            val rc = keyBytes.usePinned { kPin ->
                ivBytes.usePinned { ivPin ->
                    fnEvpCipherInitEx(
                        c,
                        null,
                        null,
                        kPin.addressOf(0),
                        if (spec.mode == "ecb" || ivBytes.isEmpty()) null else ivPin.addressOf(0),
                        enc
                    )
                }
            }
            if (rc != 1) {
                fnEvpCipherCtxFree(c)
                throw KNodeException("EVP_CipherInit_ex key/iv failed", code = "ERR_CRYPTO_CIPHER")
            }
            if (!isAead) {
                fnEvpCipherCtxSetPadding(c, if (autoPadding) 1 else 0)
            }
            aad?.let { aadData ->
                if (aadData.isNotEmpty()) {
                    memScoped {
                        val lenVar = alloc<IntVar>()
                        aadData.usePinned { aPin ->
                            if (fnEvpCipherUpdate(c, null, lenVar.ptr, aPin.addressOf(0), aadData.size) != 1) {
                                fnEvpCipherCtxFree(c)
                                throw KNodeException("Failed to apply AAD", code = "ERR_CRYPTO_CIPHER")
                            }
                        }
                    }
                }
            }
            ctxHolder.ptr = c
            initialized = true
            return c
        }

        fun setAAD(buffer: KNodeBuffer) {
            aad = buffer.toByteArray()
        }

        fun setAuthTag(tag: KNodeBuffer) {
            if (encryptMode) throw KNodeException("setAuthTag only valid on decipher", code = "ERR_CRYPTO_INVALID_STATE")
            expectedAuthTag = tag.toByteArray()
        }

        fun setAutoPadding(autoPadding: Boolean) {
            this.autoPadding = autoPadding
        }

        fun update(data: KNodeBuffer): KNodeBuffer {
            if (finalized) throw KNodeException("Cipher already finalized", code = "ERR_CRYPTO_INVALID_STATE")
            val raw = data.toByteArray()
            if (raw.isEmpty()) return KNodeBuffer.EMPTY
            val c = ensureInitialized()
            val out = ByteArray(raw.size + 32)
            return memScoped {
                val outLenVar = alloc<IntVar>()
                val ok = raw.usePinned { inPin ->
                    out.usePinned { outPin ->
                        fnEvpCipherUpdate(c, outPin.addressOf(0), outLenVar.ptr, inPin.addressOf(0), raw.size)
                    }
                }
                if (ok != 1) throw KNodeException("EVP_CipherUpdate failed", code = "ERR_CRYPTO_CIPHER")
                KNodeBuffer.wrap(out.copyOf(outLenVar.value))
            }
        }

        fun final(): KNodeBuffer {
            if (finalized) throw KNodeException("Cipher already finalized", code = "ERR_CRYPTO_INVALID_STATE")
            finalized = true
            val c = ensureInitialized()
            try {
                if (!encryptMode && isAead) {
                    val tag = expectedAuthTag
                        ?: throw KNodeException("Auth tag required for AEAD decryption", code = "ERR_CRYPTO_INVALID_STATE")
                    tag.usePinned { tPin ->
                        // EVP_CTRL_AEAD_SET_TAG = 0x11
                        if (fnEvpCipherCtxCtrl(c, 0x11, tag.size, tPin.addressOf(0)) != 1) {
                            throw KNodeException("Failed to set AEAD tag", code = "ERR_OSSL_BAD_DECRYPT")
                        }
                    }
                }
                val out = ByteArray(32)
                return memScoped {
                    val outLenVar = alloc<IntVar>()
                    val ok = out.usePinned { oPin ->
                        fnEvpCipherFinalEx(c, oPin.addressOf(0), outLenVar.ptr)
                    }
                    if (ok != 1) {
                        throw KNodeException("Unsupported state or unable to authenticate data", code = "ERR_OSSL_BAD_DECRYPT")
                    }
                    if (encryptMode && isAead) {
                        val tag = ByteArray(authTagLength)
                        tag.usePinned { tPin ->
                            // EVP_CTRL_AEAD_GET_TAG = 0x10
                            if (fnEvpCipherCtxCtrl(c, 0x10, tag.size, tPin.addressOf(0)) != 1) {
                                throw KNodeException("Failed to read AEAD auth tag", code = "ERR_CRYPTO_CIPHER")
                            }
                        }
                        generatedAuthTag = tag
                    }
                    KNodeBuffer.wrap(out.copyOf(outLenVar.value))
                }
            } finally {
                ctxHolder.ptr?.let { fnEvpCipherCtxFree(it) }
                ctxHolder.ptr = null
            }
        }

        fun getAuthTag(): KNodeBuffer {
            if (!encryptMode || !finalized) {
                throw KNodeException("Invalid state for getAuthTag()", code = "ERR_CRYPTO_INVALID_STATE")
            }
            return KNodeBuffer.wrap(
                generatedAuthTag ?: throw KNodeException("No auth tag available", code = "ERR_CRYPTO_INVALID_STATE")
            )
        }
    }

    private val libcrypto: COpaquePointer by lazy {
            PosixDynamicLibraryLoader.openLibraryOrNull("libcrypto.so.3")
                ?: PosixDynamicLibraryLoader.openLibraryOrNull("libcrypto.so.1.1")
                ?: PosixDynamicLibraryLoader.openLibrary("libcrypto.so")
        }

        private fun sym(name: String): COpaquePointer =
            PosixDynamicLibraryLoader.findSymbol(libcrypto, name)
                ?: throw KNodeSystemException(code = "ENOSYS", errno = -38, syscall = name, message = "Missing libcrypto symbol $name")

        private val fnEvpGetDigestByName: CPointer<CFunction<(COpaquePointer) -> COpaquePointer?>> by lazy { sym("EVP_get_digestbyname").reinterpret() }
        private val fnEvpGetCipherByName: CPointer<CFunction<(COpaquePointer) -> COpaquePointer?>> by lazy { sym("EVP_get_cipherbyname").reinterpret() }
        private val fnEvpMdCtxNew: CPointer<CFunction<() -> COpaquePointer?>> by lazy { sym("EVP_MD_CTX_new").reinterpret() }
        private val fnEvpMdCtxFree: CPointer<CFunction<(COpaquePointer) -> Unit>> by lazy { sym("EVP_MD_CTX_free").reinterpret() }
        private val fnEvpMdCtxCopyEx: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Int>> by lazy { sym("EVP_MD_CTX_copy_ex").reinterpret() }
        private val fnEvpDigestInitEx: CPointer<CFunction<(COpaquePointer, COpaquePointer, COpaquePointer?) -> Int>> by lazy { sym("EVP_DigestInit_ex").reinterpret() }
        private val fnEvpDigestUpdate: CPointer<CFunction<(COpaquePointer, COpaquePointer, ULong) -> Int>> by lazy { sym("EVP_DigestUpdate").reinterpret() }
        private val fnEvpDigestFinalEx: CPointer<CFunction<(COpaquePointer, COpaquePointer, CPointer<IntVar>?) -> Int>> by lazy { sym("EVP_DigestFinal_ex").reinterpret() }
        private val fnEvpCipherCtxNew: CPointer<CFunction<() -> COpaquePointer?>> by lazy { sym("EVP_CIPHER_CTX_new").reinterpret() }
        private val fnEvpCipherCtxFree: CPointer<CFunction<(COpaquePointer) -> Unit>> by lazy { sym("EVP_CIPHER_CTX_free").reinterpret() }
        private val fnEvpCipherInitEx: CPointer<CFunction<(COpaquePointer, COpaquePointer?, COpaquePointer?, COpaquePointer?, COpaquePointer?, Int) -> Int>> by lazy { sym("EVP_CipherInit_ex").reinterpret() }
        private val fnEvpCipherUpdate: CPointer<CFunction<(COpaquePointer, COpaquePointer?, CPointer<IntVar>, COpaquePointer, Int) -> Int>> by lazy { sym("EVP_CipherUpdate").reinterpret() }
        private val fnEvpCipherFinalEx: CPointer<CFunction<(COpaquePointer, COpaquePointer, CPointer<IntVar>) -> Int>> by lazy { sym("EVP_CipherFinal_ex").reinterpret() }
        private val fnEvpCipherCtxCtrl: CPointer<CFunction<(COpaquePointer, Int, Int, COpaquePointer?) -> Int>> by lazy { sym("EVP_CIPHER_CTX_ctrl").reinterpret() }
        private val fnEvpCipherCtxSetPadding: CPointer<CFunction<(COpaquePointer, Int) -> Int>> by lazy { sym("EVP_CIPHER_CTX_set_padding").reinterpret() }
        private val fnRandBytes: CPointer<CFunction<(COpaquePointer, Int) -> Int>>? by lazy { PosixDynamicLibraryLoader.findSymbol(libcrypto, "RAND_bytes")?.reinterpret() }
        private val fnPkcs5Pbkdf2Hmac: CPointer<CFunction<(COpaquePointer?, Int, COpaquePointer?, Int, Int, COpaquePointer, Int, COpaquePointer) -> Int>> by lazy { sym("PKCS5_PBKDF2_HMAC").reinterpret() }
        private val fnEvpPkeyCtxNewId: CPointer<CFunction<(Int, COpaquePointer?) -> COpaquePointer?>> by lazy { sym("EVP_PKEY_CTX_new_id").reinterpret() }
        private val fnEvpPkeyCtxFree: CPointer<CFunction<(COpaquePointer) -> Unit>> by lazy { sym("EVP_PKEY_CTX_free").reinterpret() }
        private val fnEvpPkeyCtxCtrl: CPointer<CFunction<(COpaquePointer, Int, Int, Int, Int, COpaquePointer?) -> Int>> by lazy { sym("EVP_PKEY_CTX_ctrl").reinterpret() }
        private val fnEvpPkeyKeygenInit: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { sym("EVP_PKEY_keygen_init").reinterpret() }
        private val fnEvpPkeyKeygen: CPointer<CFunction<(COpaquePointer, CPointer<COpaquePointerVar>) -> Int>> by lazy { sym("EVP_PKEY_keygen").reinterpret() }
        private val fnEvpPkeyFree: CPointer<CFunction<(COpaquePointer) -> Unit>> by lazy { sym("EVP_PKEY_free").reinterpret() }
        private val fnBioNew: CPointer<CFunction<(COpaquePointer) -> COpaquePointer?>> by lazy { sym("BIO_new").reinterpret() }
        private val fnBioSMem: CPointer<CFunction<() -> COpaquePointer>> by lazy { sym("BIO_s_mem").reinterpret() }
        private val fnBioFree: CPointer<CFunction<(COpaquePointer) -> Int>> by lazy { sym("BIO_free").reinterpret() }
        private val fnBioRead: CPointer<CFunction<(COpaquePointer, COpaquePointer, Int) -> Int>> by lazy { sym("BIO_read").reinterpret() }
        private val fnBioNewMemBuf: CPointer<CFunction<(COpaquePointer, Int) -> COpaquePointer?>> by lazy { sym("BIO_new_mem_buf").reinterpret() }
        private val fnPemWriteBioPubkey: CPointer<CFunction<(COpaquePointer, COpaquePointer) -> Int>> by lazy { sym("PEM_write_bio_PUBKEY").reinterpret() }
        private val fnPemWriteBioPkcs8PrivateKey: CPointer<CFunction<(COpaquePointer, COpaquePointer, COpaquePointer?, COpaquePointer?, Int, COpaquePointer?, COpaquePointer?) -> Int>> by lazy { sym("PEM_write_bio_PKCS8PrivateKey").reinterpret() }
        private val fnPemReadBioPrivateKey: CPointer<CFunction<(COpaquePointer, COpaquePointer?, COpaquePointer?, COpaquePointer?) -> COpaquePointer?>> by lazy { sym("PEM_read_bio_PrivateKey").reinterpret() }
        private val fnPemReadBioPubkey: CPointer<CFunction<(COpaquePointer, COpaquePointer?, COpaquePointer?, COpaquePointer?) -> COpaquePointer?>> by lazy { sym("PEM_read_bio_PUBKEY").reinterpret() }
        private val fnEvpDigestSignInit: CPointer<CFunction<(COpaquePointer, COpaquePointer?, COpaquePointer?, COpaquePointer?, COpaquePointer) -> Int>> by lazy { sym("EVP_DigestSignInit").reinterpret() }
        private val fnEvpDigestSign: CPointer<CFunction<(COpaquePointer, COpaquePointer?, CPointer<ULongVar>, COpaquePointer?, ULong) -> Int>> by lazy { sym("EVP_DigestSign").reinterpret() }
        private val fnEvpDigestSignUpdate: CPointer<CFunction<(COpaquePointer, COpaquePointer, ULong) -> Int>> by lazy { sym("EVP_DigestUpdate").reinterpret() }
        private val fnEvpDigestSignFinal: CPointer<CFunction<(COpaquePointer, COpaquePointer?, CPointer<ULongVar>) -> Int>> by lazy { sym("EVP_DigestSignFinal").reinterpret() }
        private val fnEvpDigestVerifyInit: CPointer<CFunction<(COpaquePointer, COpaquePointer?, COpaquePointer?, COpaquePointer?, COpaquePointer) -> Int>> by lazy { sym("EVP_DigestVerifyInit").reinterpret() }
        private val fnEvpDigestVerify: CPointer<CFunction<(COpaquePointer, COpaquePointer, ULong, COpaquePointer?, ULong) -> Int>> by lazy { sym("EVP_DigestVerify").reinterpret() }
        private val fnEvpDigestVerifyUpdate: CPointer<CFunction<(COpaquePointer, COpaquePointer, ULong) -> Int>> by lazy { sym("EVP_DigestUpdate").reinterpret() }
        private val fnEvpDigestVerifyFinal: CPointer<CFunction<(COpaquePointer, COpaquePointer, ULong) -> Int>> by lazy { sym("EVP_DigestVerifyFinal").reinterpret() }

        private fun resolveEvpDigest(algorithm: String): COpaquePointer {
            val norm = CryptoAlgorithmParser.normalizeDigest(algorithm)
            return memScoped {
                fnEvpGetDigestByName(norm.cstr.ptr)
                    ?: throw KNodeException("Unknown digest '$algorithm'", code = "ERR_CRYPTO_HASH_UNKNOWN")
            }
        }
}
